package com.menglimi.xingyuan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * 通话画面的手势层：双指缩放、点按对焦、双击复位变焦。
 *
 * 它挂在基础页的最底层（其他控件在它之上），所以只有画面空白处会落到这一层，
 * 顶栏、对话卡、控制坞照常接收自己的点击。
 *
 * 落到这里的手势一律消费掉，但**横向拖滑仍会先被外层 DualPagePager 判定并
 * 拦截**——ViewGroup 的拦截发生在子 view 的 onTouchEvent 之前，所以「左滑看
 * 聊天记录」与「点画面对焦」不会互相抢事件。
 */
internal class CallCameraGestureLayer(context: Context) : FrameLayout(context) {

    var controller: CallCameraController? = null

    /** 开始捏合缩放：上层借此把精确调节的控制条唤出来。 */
    var onZoomGesture: (() -> Unit)? = null

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val zoomLabel = TextView(context).apply {
        text = "1.0×"
        glassText(13f, ThemeSettings.tokens(context).text.primary, true)
        gravity = Gravity.CENTER
        setPadding(context.dp(12), context.dp(6), context.dp(12), context.dp(6))
        background = GradientDrawable().apply {
            cornerRadius = context.dp(Design.RADIUS_BUTTON_DP).toFloat()
            setColor(withAlpha(ThemeSettings.tokens(context).background.start, 170))
            setStroke(context.dp(1), withAlpha(ThemeSettings.tokens(context).glass.strokeRgb, 60))
        }
        alpha = 0f
        visibility = View.GONE
    }

    private val focusRing = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(withAlpha(ThemeSettings.tokens(context).accent.base, 26))
            setStroke(context.dp(2), ThemeSettings.tokens(context).accent.strong)
        }
        alpha = 0f
        visibility = View.GONE
    }

    private var zoomBaseRatio = 1f
    private var zooming = false
    private val hideZoomLabel = Runnable { fadeZoomLabel(false) }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                val state = controller?.currentState
                if (state == null || !state.zoomSupported) return false
                zoomBaseRatio = state.zoomRatio
                zooming = true
                showZoomLabel(state.zoomRatio)
                onZoomGesture?.invoke()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val range = controller?.currentState?.let { it.minZoomRatio..it.maxZoomRatio }
                    ?: return false
                val next = (zoomBaseRatio * detector.scaleFactor).coerceIn(range.start, range.endInclusive)
                controller?.setZoomRatio(next)
                showZoomLabel(next)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                zooming = false
                scheduleHideZoomLabel()
            }
        },
    )

    private val tapDetector = android.view.GestureDetector(
        context,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val controller = controller ?: return false
                if (!controller.currentState.running) return false
                showFocusRing(e.x, e.y)
                // 手势层在基础页里，基础页被系统栏 insets 内缩过；预览视图在它下一层
                // 全出血。取景点必须用预览自身的屏幕坐标，直接用本地坐标会整体偏移一个状态栏。
                val point = previewPoint(e.rawX, e.rawY) ?: return false
                return controller.focusAt(point.first, point.second)
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                controller?.resetZoom()
                return true
            }
        },
    )

    init {
        // 手势层自身不吃点击，但要能成为触摸目标；子 view（对焦环、倍率提示）同理。
        isClickable = false
        addView(
            focusRing,
            LayoutParams(context.dp(FOCUS_RING_DP), context.dp(FOCUS_RING_DP), Gravity.TOP or Gravity.START),
        )
        addView(zoomLabel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (controller?.currentState?.running != true) return false
        scaleDetector.onTouchEvent(event)
        tapDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            zooming = false
            fadeZoomLabel(false)
        }
        // 一律消费：DOWN 不吃的话后续 MOVE/UP 就拿不到了。
        // 横向拖滑由外层 pager 在拦截阶段先判走，不受影响。
        return true
    }

    /** 把屏幕坐标换算到预览视图坐标系。预览可能被缩放（翻页视差）与位移。 */
    private fun previewPoint(rawX: Float, rawY: Float): Pair<Float, Float>? {
        val target = controller?.previewView ?: return null
        val location = IntArray(2)
        target.getLocationOnScreen(location)
        return (rawX - location[0]) to (rawY - location[1])
    }

    /** 缩放倍率从外部（控制条滑块）变化时同步提示；正在捏合时不做自动隐藏。 */
    fun notifyZoomChanged(ratio: Float) {
        showZoomLabel(ratio)
        if (!zooming) scheduleHideZoomLabel()
    }

    private fun showZoomLabel(ratio: Float) {
        handler.removeCallbacks(hideZoomLabel)
        zoomLabel.text = formatZoom(ratio)
        if (zoomLabel.visibility != View.VISIBLE) {
            zoomLabel.visibility = View.VISIBLE
            zoomLabel.alpha = 0f
            zoomLabel.scaleX = 0.94f
            zoomLabel.scaleY = 0.94f
        }
        zoomLabel.animate().cancel()
        zoomLabel.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(Design.DURATION_FAST_MS)
            .setInterpolator(Design.EnterInterpolator)
            .start()
    }

    private fun scheduleHideZoomLabel() {
        handler.removeCallbacks(hideZoomLabel)
        handler.postDelayed(hideZoomLabel, ZOOM_LABEL_HOLD_MS)
    }

    private fun fadeZoomLabel(visible: Boolean) {
        handler.removeCallbacks(hideZoomLabel)
        zoomLabel.animate().cancel()
        zoomLabel.animate()
            .alpha(if (visible) 1f else 0f)
            .setDuration(Design.DURATION_FAST_MS)
            .setInterpolator(if (visible) Design.EnterInterpolator else Design.ExitInterpolator)
            .withEndAction { if (!visible) zoomLabel.visibility = View.GONE }
            .start()
    }

    private fun showFocusRing(x: Float, y: Float) {
        val size = context.dp(FOCUS_RING_DP)
        focusRing.x = (x - size / 2f).coerceIn(0f, (width - size).toFloat().coerceAtLeast(0f))
        focusRing.y = (y - size / 2f).coerceIn(0f, (height - size).toFloat().coerceAtLeast(0f))
        (focusRing.background as? GradientDrawable)?.setStroke(
            context.dp(2),
            ThemeSettings.tokens(context).accent.strong,
        )
        focusRing.animate().cancel()
        focusRing.visibility = View.VISIBLE
        focusRing.alpha = 0f
        focusRing.scaleX = FOCUS_RING_FROM_SCALE
        focusRing.scaleY = FOCUS_RING_FROM_SCALE
        focusRing.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(Design.DURATION_NORMAL_MS)
            .setInterpolator(Design.EnterInterpolator)
            .start()
    }

    /** 对焦结果回来后换色再淡出：合焦用「好」，未合焦保持强调色。 */
    fun settleFocusRing(success: Boolean) {
        if (focusRing.visibility != View.VISIBLE) return
        val tokens = ThemeSettings.tokens(context)
        (focusRing.background as? GradientDrawable)?.setStroke(
            context.dp(2),
            if (success) tokens.status.okText else tokens.accent.strong,
        )
        focusRing.animate().cancel()
        focusRing.animate()
            .alpha(0f)
            .setStartDelay(FOCUS_RING_HOLD_MS)
            .setDuration(Design.DURATION_NORMAL_MS)
            .setInterpolator(Design.ExitInterpolator)
            .withEndAction { focusRing.visibility = View.GONE }
            .start()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(hideZoomLabel)
        focusRing.animate().cancel()
        zoomLabel.animate().cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val FOCUS_RING_DP = 76
        const val FOCUS_RING_FROM_SCALE = 1.32f
        const val FOCUS_RING_HOLD_MS = 620L
        const val ZOOM_LABEL_HOLD_MS = 900L
    }
}

/** 变焦倍率文案：1 位小数，去掉多余的 .0。 */
internal fun formatZoom(ratio: Float): String {
    val rounded = (ratio * 10f).roundToInt() / 10f
    return if (rounded % 1f == 0f) "${rounded.toInt()}×" else "%.1f×".format(rounded)
}
