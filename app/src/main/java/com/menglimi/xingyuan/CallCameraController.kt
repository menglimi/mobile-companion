package com.menglimi.xingyuan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.Observer
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/** 通话镜头朝向。与 Camera2 的 int 常量解耦，UI 层不必再 import camera2。 */
internal enum class CallCameraFacing { FRONT, BACK }

/**
 * 摄像头的一次可渲染快照。UI（控制条、按钮启用态）只消费这个结构体，
 * 不直接摸 CameraX 对象，避免把生命周期细节漏进布局代码。
 */
internal data class CallCameraState(
    val running: Boolean = false,
    val facing: CallCameraFacing = CallCameraFacing.FRONT,
    /** 开关镜头 / 翻转镜头的过渡进行中：此时忽略新的操作，避免动画叠加。 */
    val busy: Boolean = false,
    val zoomRatio: Float = 1f,
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 1f,
    val exposureIndex: Int = 0,
    val minExposure: Int = 0,
    val maxExposure: Int = 0,
    val exposureStep: Float = 0f,
    val exposureSupported: Boolean = false,
    val torchAvailable: Boolean = false,
    val torchEnabled: Boolean = false,
) {
    val zoomSupported: Boolean get() = maxZoomRatio - minZoomRatio > 0.01f
}

internal interface CallCameraListener {
    fun onCameraState(state: CallCameraState)
    fun onCameraError(message: String)
    /** 点按对焦结束；success 为这次对焦是否合焦。 */
    fun onFocusSettled(success: Boolean)
}

/**
 * 视频通话摄像头控制器（CameraX）。
 *
 * 设计要点：
 * - **永远铺满**：预览挂在调用方给的全出血画框里，PreviewView 用 FILL_CENTER
 *   等比裁切填充。旋转、切镜头都不改画框尺寸，因此不会出现「竖屏画幅残留到
 *   横屏」——那正是旧 Camera2 实现里最难修的一类错位。
 * - **旋转不重开会话**：画框用 TextureView（COMPATIBLE）。TextureView 只需换
 *   SurfaceTexture 变换矩阵就能跟上显示方向，不必重建 Surface，所以竖转横是
 *   「同一路流重新裁切」而不是黑屏重连。
 * - **前后摄切换**：画框整体 3D 翻转。转到 90°（侧对观众、看不见内容）时才换
 *   CameraSelector，翻回来时新画面已在出帧，不会露出黑底。
 * - **镜像只在显示层**：前置画面在 PreviewView 上水平镜像；抓帧走 ImageCapture，
 *   保持传感器原始朝向，避免发给模型的图变成反字。
 *
 * 控制器自己实现 LifecycleOwner：通话页是普通 Activity，没有可用的
 * LifecycleOwner，而 CameraX 的 bindToLifecycle 必须要一个。
 */
internal class CallCameraController(
    private val context: Context,
    /** 全出血画框：控制器持有它的动画权（揭示 / 收起 / 翻转）。 */
    private val host: FrameLayout,
    private val listener: CallCameraListener,
) : LifecycleOwner {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val registry = LifecycleRegistry(this)

    override val lifecycle: Lifecycle get() = registry

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var previewUseCase: Preview? = null
    private var captureUseCase: ImageCapture? = null

    private val streamObserver = Observer<PreviewView.StreamState> { value ->
        streamState = value
        if (value == PreviewView.StreamState.STREAMING) {
            firstFrameAction?.let { action ->
                firstFrameAction = null
                mainHandler.postDelayed(action, FLIP_FIRST_FRAME_GRACE_MS)
            }
        }
    }
    private var zoomObserver: Observer<ZoomState>? = null
    private var torchObserver: Observer<Int>? = null

    private var state = CallCameraState()
    private var flipping = false
    private var firstFrameAction: (() -> Unit)? = null
    private var streamState: PreviewView.StreamState? = null

    /** 预览视图。COMPATIBLE = TextureView，是翻转与旋转动画能落地的前提。 */
    val previewView: PreviewView = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
        setBackgroundColor(Color.TRANSPARENT)
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER,
        )
    }

    /** 当前状态。布局完成后先拿一次做首帧渲染，之后靠 onCameraState 增量更新。 */
    val currentState: CallCameraState get() = state

    init {
        host.addView(previewView, 0)
        previewView.getPreviewStreamState().observeForever(streamObserver)
        registry.currentState = Lifecycle.State.STARTED
    }

    // ---------------------------------------------------------------- 生命周期

    /** 打开镜头。权限由调用方保证；provider 未就绪时会在拿到后自动续上。 */
    fun start() {
        if (state.running || state.busy) return
        update { copy(busy = true) }
        obtainProvider { bind(reveal = true) }
    }

    /** 关闭镜头：画框淡出后解绑，镜头资源真正释放。 */
    fun stop() {
        if (!state.running && !state.busy) {
            unbind()
            return
        }
        if (flipping) {
            // 翻转中途收起：先撤掉翻转动画，再走常规收起流程。
            host.animate().cancel()
            resetHostTransform()
            flipping = false
        }
        update { copy(busy = true) }
        concealHost {
            unbind()
            update { copy(running = false, busy = false) }
        }
    }

    /** 页面销毁：解绑 + 收线程，之后控制器不可再用。 */
    fun release() {
        host.animate().cancel()
        mainHandler.removeCallbacksAndMessages(null)
        firstFrameAction = null
        unbind()
        previewUseCase = null
        previewView.getPreviewStreamState().removeObserver(streamObserver)
        registry.currentState = Lifecycle.State.DESTROYED
        cameraExecutor.shutdown()
    }

    // ------------------------------------------------------------------ 镜头切换

    fun hasAlternateLens(): Boolean =
        provider?.hasCamera(selectorFor(state.facing.flip())) ?: false

    /**
     * 前后摄切换：画框 3D 翻转，侧对观众时换 CameraSelector。
     *
     * @return 是否启动了翻转。镜头未开、正在过渡、或只有一枚镜头时返回 false。
     */
    fun flip(): Boolean {
        if (!state.running || state.busy || flipping) return false
        val provider = provider ?: return false
        val next = state.facing.flip()
        if (!provider.hasCamera(selectorFor(next))) {
            listener.onCameraError("没有检测到另一枚摄像头")
            return false
        }
        if (Design.isReducedMotion(context)) {
            swapLens(next)
            return true
        }
        flipping = true
        update { copy(busy = true) }
        val toBack = next == CallCameraFacing.BACK
        // 视觉上「翻过去」：前→后从一侧转走，后→前反向，保持方向连续。
        val exitDegrees = if (toBack) -FLIP_DEGREES else FLIP_DEGREES
        host.animate().cancel()
        host.cameraDistance = context.resources.displayMetrics.density * FLIP_CAMERA_DISTANCE_DP
        host.animate()
            .rotationY(exitDegrees)
            .scaleX(FLIP_MID_SCALE)
            .scaleY(FLIP_MID_SCALE)
            .alpha(FLIP_MID_ALPHA)
            .setDuration(FLIP_HALF_MS)
            .setInterpolator(Design.ExitInterpolator)
            .withEndAction {
                if (!flipping) return@withEndAction
                // 换边：此时画面侧对观众，切换过程不可见。
                host.rotationY = -exitDegrees
                swapLens(next)
                waitForFirstFrame {
                    if (!flipping) return@waitForFirstFrame
                    host.animate()
                        .rotationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(FLIP_RETURN_MS)
                        .setInterpolator(Design.EnterInterpolator)
                        .withEndAction {
                            flipping = false
                            resetHostTransform()
                            update { copy(busy = false) }
                        }
                        .start()
                }
            }
            .start()
        return true
    }

    private fun swapLens(next: CallCameraFacing) {
        state = state.copy(facing = next)
        applyMirror()
        bind(reveal = false)
    }

    // -------------------------------------------------------------- 摄像头控制

    /** 抓一帧发给模型；结果一律回主线程。镜头未开时回调 null。 */
    fun captureFrame(callback: (String?) -> Unit) {
        val capture = captureUseCase
        if (!state.running || capture == null) {
            callback(null)
            return
        }
        // 抓帧方向跟随当前屏幕方向。预览方向由 PreviewView 自行维护，
        // 这里只补 ImageCapture——它的 targetRotation 不会自动跟随旋转。
        runCatching { capture.targetRotation = currentDisplayRotation() }
        // 页面销毁后若仍有在途抓帧，线程池已关闭会直接拒绝任务。抓帧是尽力而为
        // 的旁路，失败就当这一帧没有，不能让它把通话页带崩。
        runCatching {
            capture.takePicture(cameraExecutor, object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val value = runCatching { image.toDataUri() }.getOrNull()
                    image.close()
                    mainHandler.post { callback(value) }
                }

                override fun onError(exception: ImageCaptureException) {
                    mainHandler.post { callback(null) }
                }
            })
        }.onFailure { callback(null) }
    }

    fun setZoomRatio(ratio: Float) {
        val control = camera?.cameraControl ?: return
        control.setZoomRatio(ratio.coerceIn(state.minZoomRatio, state.maxZoomRatio))
    }

    fun resetZoom() = setZoomRatio(1f)

    fun stepExposure(delta: Int) {
        val control = camera?.cameraControl ?: return
        if (!state.exposureSupported) return
        val next = (state.exposureIndex + delta).coerceIn(state.minExposure, state.maxExposure)
        if (next == state.exposureIndex) return
        control.setExposureCompensationIndex(next).addListener(
            { mainHandler.post { refreshExposure() } },
            mainExecutor,
        )
    }

    fun setTorch(enabled: Boolean) {
        val control = camera?.cameraControl ?: return
        if (!state.torchAvailable) return
        control.enableTorch(enabled).addListener(
            { mainHandler.post { refreshTorch() } },
            mainExecutor,
        )
    }

    fun toggleTorch() = setTorch(!state.torchEnabled)

    /** 点按对焦 + 测光。x/y 为画框内坐标（前置会自动换算镜像后的取景点）。 */
    fun focusAt(x: Float, y: Float): Boolean {
        val control = camera?.cameraControl ?: return false
        val width = previewView.width.takeIf { it > 0 } ?: return false
        val height = previewView.height.takeIf { it > 0 } ?: return false
        // 显示层若镜像过，取景点要跟着翻回来才能对上用户点到的位置。
        val pointX = (if (mirrorsFrontPreview()) width - x else x).coerceIn(0f, width.toFloat())
        val pointY = y.coerceIn(0f, height.toFloat())
        val point = previewView.meteringPointFactory.createPoint(pointX, pointY)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE or FocusMeteringAction.FLAG_AWB,
        )
            .setAutoCancelDuration(FOCUS_AUTO_CANCEL_SECONDS, TimeUnit.SECONDS)
            .build()
        val future = control.startFocusAndMetering(action)
        future.addListener(
            {
                val ok = runCatching { future.get()?.isFocusSuccessful ?: false }.getOrDefault(false)
                mainHandler.post { listener.onFocusSettled(ok) }
            },
            mainExecutor,
        )
        return true
    }

    /**
     * 屏幕方向变化：抓帧方向跟着更新；预览由 PreviewView 自己处理。
     * 这里补一段轻微的明暗过渡，把重新裁切的那一帧包装成有意的动作。
     */
    fun onConfigurationChanged() {
        runCatching { captureUseCase?.targetRotation = currentDisplayRotation() }
        if (!state.running || flipping) return
        if (Design.isReducedMotion(context)) return
        host.animate().cancel()
        host.alpha = ROTATION_DIP_ALPHA
        host.animate()
            .alpha(1f)
            .setDuration(Design.DURATION_SLOW_MS)
            .setInterpolator(Design.EnterInterpolator)
            .start()
    }

    // ------------------------------------------------------------------ 内部实现

    private fun selectorFor(value: CallCameraFacing): CameraSelector =
        if (value == CallCameraFacing.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA

    private fun obtainProvider(onReady: () -> Unit) {
        provider?.let { onReady(); return }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                val resolved = runCatching { future.get() }.getOrNull()
                if (resolved == null) {
                    update { copy(running = false, busy = false) }
                    listener.onCameraError("摄像头服务不可用")
                    return@addListener
                }
                provider = resolved
                onReady()
            },
            mainExecutor,
        )
    }

    private fun bind(reveal: Boolean) {
        val provider = provider ?: run { update { copy(busy = false) }; return }
        if (!provider.hasCamera(selectorFor(state.facing))) {
            // 首选镜头不存在（多见于没有前摄的盒子/平板）：退回另一枚再试一次。
            val fallback = state.facing.flip()
            if (provider.hasCamera(selectorFor(fallback))) {
                state = state.copy(facing = fallback)
                applyMirror()
                bind(reveal)
                return
            }
            update { copy(running = false, busy = false) }
            listener.onCameraError("没有检测到可用摄像头")
            return
        }

        val preview = Preview.Builder().build().apply {
            setSurfaceProvider(previewView.surfaceProvider)
        }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(FRAME_WIDTH, FRAME_HEIGHT),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build(),
            )
            .setTargetRotation(currentDisplayRotation())
            .build()

        provider.unbindAll()
        val bound = runCatching {
            provider.bindToLifecycle(this, selectorFor(state.facing), preview, capture)
        }.getOrElse {
            update { copy(running = false, busy = false) }
            listener.onCameraError("摄像头启动失败")
            return
        }

        camera = bound
        previewUseCase = preview
        captureUseCase = capture
        applyMirror()
        observeCameraInfo(bound)
        refreshExposure()
        refreshTorch()

        update { copy(running = true, busy = false) }
        if (reveal) {
            host.visibility = View.VISIBLE
            revealHost()
        }
        // 画框刚从 GONE 转 VISIBLE 时尺寸还没量出来，pivot 会算成 0；
        // 排一帧再补一次，保证镜像（若开启）的翻转轴落在画面中心。
        previewView.post { applyMirror() }
    }

    private fun unbind() {
        detachCameraInfo()
        runCatching { provider?.unbindAll() }
        camera = null
        previewUseCase = null
        captureUseCase = null
    }

    /**
     * 前摄显示层镜像。
     *
     * **默认关闭**：CameraX 输出的前摄原始朝向就是这里要的效果，再翻一次反而
     * 是错的（实测竖屏、横屏的左右都会被翻反）。抓帧走 ImageCapture，永远保持
     * 传感器原始朝向，不受这个开关影响。
     *
     * 若将来确实要「照镜子」效果，把 MIRROR_FRONT_PREVIEW 改成 true 即可，
     * 取景点的换算会跟着一起翻，不需要另行改动。
     */
    private fun applyMirror() {
        previewView.scaleX = if (mirrorsFrontPreview()) -1f else 1f
        previewView.pivotX = previewView.width / 2f
        previewView.pivotY = previewView.height / 2f
    }

    /** 当前是否需要在显示层镜像（开关 + 真实镜头朝向共同决定）。 */
    private fun mirrorsFrontPreview(): Boolean = MIRROR_FRONT_PREVIEW && isFrontCamera()

    /**
     * 以实际绑定的镜头朝向为准，而不是只信自己记的 facing：
     * 首选镜头缺失时会静默回退到另一枚，此时 state.facing 已改写但万一漏同步，
     * 朝向判断就会跟着错。
     */
    private fun isFrontCamera(): Boolean {
        val lens = runCatching { camera?.cameraInfo?.lensFacing }.getOrNull()
        if (lens != null) return lens == CameraSelector.LENS_FACING_FRONT
        return state.facing == CallCameraFacing.FRONT
    }

    private fun observeCameraInfo(bound: Camera) {
        detachCameraInfo()
        val zoom = Observer<ZoomState> { value ->
            update {
                copy(
                    zoomRatio = value.zoomRatio,
                    minZoomRatio = value.minZoomRatio,
                    maxZoomRatio = value.maxZoomRatio,
                )
            }
        }
        val torch = Observer<Int> { value -> update { copy(torchEnabled = value == TORCH_ON) } }
        bound.cameraInfo.zoomState.observeForever(zoom)
        bound.cameraInfo.torchState.observeForever(torch)
        zoomObserver = zoom
        torchObserver = torch
    }

    private fun detachCameraInfo() {
        val info = camera?.cameraInfo
        zoomObserver?.let { info?.zoomState?.removeObserver(it) }
        torchObserver?.let { info?.torchState?.removeObserver(it) }
        zoomObserver = null
        torchObserver = null
    }

    private fun refreshExposure() {
        val info = camera?.cameraInfo
        if (info == null) {
            update { copy(exposureSupported = false, torchAvailable = false, torchEnabled = false) }
            return
        }
        val exposure = info.exposureState
        val supported = exposure.isExposureCompensationSupported
        val range = exposure.exposureCompensationRange
        update {
            copy(
                exposureSupported = supported,
                exposureIndex = if (supported) exposure.exposureCompensationIndex else 0,
                minExposure = if (supported) range.lower else 0,
                maxExposure = if (supported) range.upper else 0,
                exposureStep = if (supported) exposure.exposureCompensationStep.toFloat() else 0f,
                torchAvailable = info.hasFlashUnit(),
            )
        }
    }

    private fun refreshTorch() {
        val info = camera?.cameraInfo ?: return
        update {
            copy(
                torchAvailable = info.hasFlashUnit(),
                torchEnabled = info.torchState.value == TORCH_ON,
            )
        }
    }

    private fun revealHost() {
        if (Design.isReducedMotion(context)) {
            resetHostTransform()
            return
        }
        host.alpha = 0f
        host.scaleX = REVEAL_FROM_SCALE
        host.scaleY = REVEAL_FROM_SCALE
        host.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(Design.DURATION_SLOW_MS)
            .setInterpolator(Design.EnterInterpolator)
            .start()
    }

    private fun concealHost(onEnd: () -> Unit) {
        if (Design.isReducedMotion(context)) {
            host.visibility = View.GONE
            resetHostTransform()
            onEnd()
            return
        }
        host.animate().cancel()
        host.animate()
            .alpha(0f)
            .scaleX(CONCEAL_TO_SCALE)
            .scaleY(CONCEAL_TO_SCALE)
            .setDuration(Design.DURATION_NORMAL_MS)
            .setInterpolator(Design.ExitInterpolator)
            .withEndAction {
                host.visibility = View.GONE
                resetHostTransform()
                onEnd()
            }
            .start()
    }

    private fun resetHostTransform() {
        host.rotationY = 0f
        host.scaleX = 1f
        host.scaleY = 1f
        host.alpha = 1f
    }

    /** 等新镜头出首帧再翻回来；超时也要翻，避免卡在侧对状态。 */
    private fun waitForFirstFrame(action: () -> Unit) {
        streamState = null
        firstFrameAction = action
        mainHandler.postDelayed({
            if (firstFrameAction === action) {
                firstFrameAction = null
                action()
            }
        }, FLIP_FIRST_FRAME_TIMEOUT_MS)
    }

    @Suppress("DEPRECATION")
    private fun currentDisplayRotation(): Int {
        val fromWindowManager = (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.defaultDisplay
            ?.rotation
        return fromWindowManager
            ?: runCatching { context.display.rotation }.getOrNull()
            ?: Surface.ROTATION_0
    }

    private fun update(mutate: CallCameraState.() -> CallCameraState) {
        val next = state.mutate()
        if (next == state) return
        state = next
        listener.onCameraState(next)
    }

    private fun ImageProxy.toDataUri(): String? {
        val source = toBitmap()
        val longestEdge = max(source.width, source.height).coerceAtLeast(1)
        val scale = (FRAME_WIDTH.toFloat() / longestEdge).coerceAtMost(1f)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(1),
                (source.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        } else {
            source
        }
        val output = ByteArrayOutputStream()
        val encoded = scaled.compress(Bitmap.CompressFormat.JPEG, FRAME_JPEG_QUALITY, output)
        if (scaled !== source) scaled.recycle()
        source.recycle()
        if (!encoded) return null
        return "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    private fun CallCameraFacing.flip(): CallCameraFacing =
        if (this == CallCameraFacing.FRONT) CallCameraFacing.BACK else CallCameraFacing.FRONT

    private companion object {
        /**
         * 前摄是否在显示层水平镜像。
         *
         * **false（默认）**：直接呈现 CameraX 的原始朝向——视频通话里这就是正确
         * 效果，再翻一次会让左右反过来。抓帧始终走 ImageCapture，与这个开关无关。
         * **true**：前摄变成「照镜子」效果，取景点换算会同步跟着翻。
         */
        const val MIRROR_FRONT_PREVIEW = false

        /** 抓帧目标：长边 720 足够模型看清，远小于原始分辨率，省流量与编码时间。 */
        const val FRAME_WIDTH = 720
        const val FRAME_HEIGHT = 1280
        const val FRAME_JPEG_QUALITY = 72

        // 翻转：半程 150ms 转走、半程 240ms 转回，中间留给出帧时间
        const val FLIP_HALF_MS = 150L
        const val FLIP_RETURN_MS = 240L
        const val FLIP_DEGREES = 90f
        const val FLIP_MID_SCALE = 0.90f
        const val FLIP_MID_ALPHA = 0.55f
        const val FLIP_CAMERA_DISTANCE_DP = 2600f
        const val FLIP_FIRST_FRAME_TIMEOUT_MS = 420L
        const val FLIP_FIRST_FRAME_GRACE_MS = 40L

        const val REVEAL_FROM_SCALE = 1.04f
        const val CONCEAL_TO_SCALE = 0.96f
        const val ROTATION_DIP_ALPHA = 0.62f

        const val FOCUS_AUTO_CANCEL_SECONDS = 5L
        const val TORCH_ON = 1
    }
}
