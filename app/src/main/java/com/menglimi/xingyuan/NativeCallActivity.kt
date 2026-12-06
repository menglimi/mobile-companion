package com.menglimi.xingyuan

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import androidx.transition.ChangeBounds
import androidx.transition.TransitionManager
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit

class NativeCallActivity : Activity(), TextToSpeech.OnInitListener {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    private lateinit var roomUrl: String
    private lateinit var statusText: TextView
    private lateinit var botNameText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var userLineText: TextView
    private lateinit var historyList: LinearLayout
    private lateinit var historyScroll: ScrollView
    private lateinit var historyCountText: TextView
    private lateinit var callPager: DualPagePager
    private lateinit var basePage: FrameLayout
    private lateinit var historyPage: LinearLayout
    private lateinit var pageDotBase: View
    private lateinit var pageDotHistory: View
    private lateinit var pageDotsRow: LinearLayout
    /** 全出血摄像头画框：始终铺满整屏，由 CallCameraController 接管。 */
    private lateinit var cameraPreviewFrame: FrameLayout
    private lateinit var idleIdentityLayer: LinearLayout
    private lateinit var idleHintText: TextView
    private lateinit var cameraGesture: CallCameraGestureLayer
    private lateinit var cameraBar: CallCameraControlBar
    private lateinit var cameraButton: Button
    private lateinit var switchCameraButton: Button
    private lateinit var talkButton: Button
    private lateinit var muteButton: Button
    private lateinit var hangupButton: Button
    private lateinit var messageInput: EditText
    private lateinit var consolePanel: LinearLayout
    private lateinit var consoleControls: LinearLayout
    private val consoleSpacers = mutableListOf<Space>()
    private lateinit var textInputBar: LinearLayout
    private lateinit var dialogueCard: LinearLayout
    private lateinit var bottomStack: LinearLayout
    private lateinit var bottomMixRow: LinearLayout
    private lateinit var callHeader: LinearLayout
    private lateinit var historyHint: LinearLayout
    private lateinit var headerLeft: LinearLayout
    private lateinit var headerRight: LinearLayout
    private lateinit var headerSpacer: Space
    private var headerShellBg: GlassSurface? = null
    private var headerLeftBg: GlassSurface? = null
    private var headerRightBg: GlassSurface? = null
    private var callBackground: GlassBackgroundDrawable? = null
    private val animatedGlassSurfaces = mutableListOf<GlassSurface>()
    private var orientationAnimator: android.animation.Animator? = null
    private var socket: WebSocket? = null
    private var resumeToken = ""
    private var connected = false
    private var callActive = false
    private var userLeaving = false
    private var reconnectAttempt = 0
    private var reconnectScheduled = false
    private var recording = false
    private var talkEnabled = false
    private var callTtsEnabled = true

    /** 当前说话方式（按住 / 持续聆听），随通话设置持久化。 */
    private var listenMode = ListenMode.default

    /** 用户在持续聆听里按下麦克风后的开/关意图；与「引擎是否真的在跑」分开。 */
    private var handsFreeEnabled = false
    private var handsFreeActive = false
    private var awaitingMicForHandsFree = false
    private val listenPolicy = CallListenPolicy()
    private lateinit var listenModeChip: TextView
    private lateinit var voiceLevel: VoiceLevelView
    private lateinit var statusDot: View
    private var cameraController: CallCameraController? = null
    private var cameraBarVisible = false
    private var cameraRunning = false
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var player: MediaPlayer? = null
    private var playerFile: File? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var initialized = false
    private var idleSeconds = 120L
    private var lastUserLine = ""
    private var lastBotLine = ""
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val cameraListener = object : CallCameraListener {
        override fun onCameraState(state: CallCameraState) = applyCameraState(state)
        override fun onCameraError(message: String) = showError(message)
        override fun onFocusSettled(success: Boolean) {
            if (::cameraGesture.isInitialized) cameraGesture.settleFocusRing(success)
        }
    }

    /** 周期性地把当前画面发给模型，让它知道你在做什么。 */
    private val cameraFrameTask = object : Runnable {
        override fun run() {
            val controller = cameraController
            if (!connected || !callActive || controller == null || !controller.currentState.running) return
            controller.captureFrame { frame ->
                if (frame != null && connected) {
                    send(JSONObject().put("type", "call_frame").put("active", true).put("image", frame))
                }
            }
            if (connected && callActive && controller.currentState.running) {
                handler.postDelayed(this, FRAME_INTERVAL_MS)
            }
        }
    }

    private val idleTask = object : Runnable {
        override fun run() {
            if (connected && callActive) {
                send(JSONObject().put("type", "call_idle").apply { putClientTime(this) })
                handler.postDelayed(this, idleSeconds.coerceIn(60L, 900L) * 1_000L)
            }
        }
    }

    private val reconnectTask = Runnable {
        reconnectScheduled = false
        if (!isFinishing && !isDestroyed && !userLeaving) connect()
    }

    private val hideCameraBarTask = Runnable { setCameraBarVisible(false) }

    /**
     * 持续聆听的采样循环：读 MediaRecorder 的电平、交给策略判断，
     * 再决定「继续听 / 发送这一句 / 丢弃噪声 / 打断 Bot 播放」。
     */
    private val listenPollTask = object : Runnable {
        override fun run() {
            if (!handsFreeActive || !recording) return
            val amplitude = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
            if (::voiceLevel.isInitialized) voiceLevel.setAmplitude(amplitude)
            when (listenPolicy.onSample(SystemClock.uptimeMillis(), amplitude, botAudioPlaying())) {
                ListenAction.SPEECH_STARTED -> {
                    setStatus("正在听你说")
                    updateTalkButtonLook()
                }
                ListenAction.BARGE_IN -> {
                    // 用户开口就停掉本机播放，避免「两个声音一起说」
                    stopPlayback()
                    setStatus("正在听你说")
                    setSubtitle("我在听")
                }
                ListenAction.UTTERANCE_READY -> {
                    finishHandsFreeSegment(sendAudio = true)
                    return
                }
                ListenAction.DISCARD -> {
                    finishHandsFreeSegment(sendAudio = false)
                    return
                }
                ListenAction.NONE -> Unit
            }
            if (handsFreeActive && recording) handler.postDelayed(this, LISTEN_POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializeCall()
    }

    override fun onResume() {
        super.onResume()
        callBackground?.startLightDrift()
        animatedGlassSurfaces.forEach { it.startLightSweep() }
        if (listenMode == ListenMode.HANDS_FREE && handsFreeEnabled && connected && callActive) {
            startHandsFree()
        }
    }

    override fun onPause() {
        // 离开页面时停掉麦克风，回到前台再按用户意图恢复；避免后台常驻录音。
        stopHandsFreeEngine()
        callBackground?.stopLightDrift()
        animatedGlassSurfaces.forEach { it.stopLightSweep() }
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 画幅与预览方向由 CameraX / PreviewView 自己跟随屏幕，这里只重排交互控件，
        // 并给画面一段明暗过渡，让重新裁切的那一帧读起来是有意的动作而不是闪一下。
        applyOrientationLayout(animated = true)
        cameraController?.onConfigurationChanged()
        if (::callPager.isInitialized) callPager.layoutPages()
    }

    private fun initializeCall() {
        initialized = false
        runCatching { initializeCallContent() }.onFailure { error ->
            showActivityFailure("视频通话", error, ::initializeCall)
        }
    }

    private fun initializeCallContent() {
        roomUrl = NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
            intent.getStringExtra("room_url").orEmpty(),
            GatewayClient(this).baseUrl,
        )
        listenMode = ListenMode.of(
            getSharedPreferences(CALL_PREFS, MODE_PRIVATE).getString(KEY_LISTEN_MODE, null),
        )
        handsFreeEnabled = listenMode == ListenMode.HANDS_FREE
        enableGlassEdgeToEdge(window)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val content = buildContent()
        setContentView(content)
        applyPendingFadeIn(content)
        updateListenModeUi()
        updateTalkButtonLook()
        tts = TextToSpeech(this, this)
        connect()
        initialized = true
    }

    private fun buildContent(): View = FrameLayout(this).apply {
        callBackground = GlassBackgroundDrawable(this@NativeCallActivity)
        background = callBackground

        // 半透明底色：不能盖死背后的光斑，否则玻璃面板透过去只有一片纯色
        val stage = FrameLayout(this@NativeCallActivity).apply {
            setBackgroundColor(withAlpha(tokens.background.start, 150))
        }
        addView(stage, FrameLayout.LayoutParams(-1, -1))

        // 摄像头画框：全出血铺满整屏，且永远是满屏——不为底部对话或右侧控制栏让位。
        // 预览的裁切填充、方向跟随、翻转动画全部由 CallCameraController 负责，
        // 画框本身只提供一个稳定不变的满屏容器。
        cameraPreviewFrame = FrameLayout(this@NativeCallActivity).apply {
            visibility = View.GONE
            setBackgroundColor(Color.TRANSPARENT)
        }
        stage.addView(cameraPreviewFrame, FrameLayout.LayoutParams(-1, -1))
        cameraController = CallCameraController(this@NativeCallActivity, cameraPreviewFrame, cameraListener)

        idleIdentityLayer = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(30), dp(28), dp(176))
        }
        val logoStage = FrameLayout(this@NativeCallActivity)
        val halo = View(this@NativeCallActivity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setStroke(dp(2), withAlpha(tokens.accent.base, 76))
            }
        }
        logoStage.addView(halo, FrameLayout.LayoutParams(dp(156), dp(156), Gravity.CENTER))
        logoStage.addView(ImageView(this@NativeCallActivity).apply {
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_CARD_DP, ThemeSettings.surfaceTint(this@NativeCallActivity))
            }
            bindCompanionAvatar(this@NativeCallActivity, CompanionAvatarFallback.APP_LOGO)
        }, FrameLayout.LayoutParams(dp(122), dp(122), Gravity.CENTER))
        halo.breathing(maxScale = 1.16f, period = 3200L)
        idleIdentityLayer.addView(logoStage, LinearLayout.LayoutParams(dp(156), dp(156)))
        idleHintText = TextView(this@NativeCallActivity).apply {
            text = "正在建立通话"
            glassText(14f, tokens.text.secondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(2))
        }
        idleIdentityLayer.addView(idleHintText)
        idleIdentityLayer.addView(TextView(this@NativeCallActivity).apply {
            text = "点下方「镜头」可以打开视频"
            glassText(11.5f, tokens.text.tertiary)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        stage.addView(idleIdentityLayer, FrameLayout.LayoutParams(-1, -1))

        // 双页滑动层：基础页（按钮 + 最近一轮对话）与聊天历史页
        callPager = DualPagePager(this@NativeCallActivity)
        callPager.onPageSettled = { index -> updatePageDots(index == 1) }
        addView(callPager, FrameLayout.LayoutParams(-1, -1))
        // 状态栏/导航栏的 insets 只约束 UI 控件层；视频画框与主题背景在
        // 下一层全屏出血——通话画面必须铺满整屏，不能被安全区压缩。
        applyGlassSystemInsets(callPager)
        basePage = FrameLayout(this@NativeCallActivity)
        callPager.addView(basePage, FrameLayout.LayoutParams(-1, -1))
        callPager.basePage = basePage

        // 手势层垫在基础页最底：只有画面空白处会落到这一层，
        // 顶栏 / 对话卡 / 控制坞在它之上，照常收自己的点击。
        cameraGesture = CallCameraGestureLayer(this@NativeCallActivity).apply {
            controller = cameraController
            onZoomGesture = { revealCameraBar(CAMERA_BAR_GESTURE_HOLD_MS) }
        }
        basePage.addView(cameraGesture, FrameLayout.LayoutParams(-1, -1))

        // 顶栏：竖屏是一条整玻璃条；横屏拆成左右两块浮岛，中间留空让画面透出来。
        // 三套背景预先建好，旋转时互换引用，避免每次都新建 GlassSurface。
        val headerRadius = Design.RADIUS_ISLAND_DP - 4
        val headerTint = ThemeSettings.strongSurfaceTint(this@NativeCallActivity)
        headerShellBg = GlassSurface(this@NativeCallActivity).apply { configure(headerRadius, headerTint) }
        headerLeftBg = GlassSurface(this@NativeCallActivity).apply { configure(headerRadius, headerTint) }
        headerRightBg = GlassSurface(this@NativeCallActivity).apply { configure(headerRadius, headerTint) }
        callHeader = LinearLayout(this@NativeCallActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        headerLeft = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerLeft.addView(ImageView(this@NativeCallActivity).apply {
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_FIELD_DP, ThemeSettings.surfaceTint(this@NativeCallActivity))
            }
            bindCompanionAvatar(this@NativeCallActivity, CompanionAvatarFallback.APP_LOGO)
        }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(8) })
        val headerTitle = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
        }
        headerTitle.addView(TextView(this@NativeCallActivity).apply {
            text = "视频通话"
            glassText(14f, tokens.text.primary, true)
        })
        statusText = TextView(this@NativeCallActivity).apply {
            text = "正在建立原生通话"
            glassText(10.5f, tokens.text.tertiary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        statusDot = View(this@NativeCallActivity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(tokens.accent.strong)
            }
            contentDescription = "连接状态"
        }
        val statusRow = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(5), dp(5)).apply { marginEnd = dp(5) })
        statusRow.addView(statusText, LinearLayout.LayoutParams(0, -2, 1f))
        headerTitle.addView(statusRow, LinearLayout.LayoutParams(-1, -2))
        headerLeft.addView(headerTitle, LinearLayout.LayoutParams(0, -2, 1f))

        headerRight = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        botNameText = TextView(this@NativeCallActivity).apply {
            text = "正在连接…"
            glassText(14f, tokens.text.primary, true)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            maxLines = 1
            setPadding(0, 0, dp(10), 0)
        }
        headerRight.addView(botNameText, LinearLayout.LayoutParams(0, -2, 1f))
        headerRight.addView(
            secondaryButton(this@NativeCallActivity, "结束") { finish() },
            LinearLayout.LayoutParams(dp(66), dp(42)).apply { marginEnd = dp(4) },
        )

        callHeader.addView(headerLeft, LinearLayout.LayoutParams(0, -2, 1f))
        headerSpacer = Space(this@NativeCallActivity)
        callHeader.addView(headerSpacer, LinearLayout.LayoutParams(0, 0, 0f))
        callHeader.addView(headerRight, LinearLayout.LayoutParams(0, -2, 1.1f))
        basePage.addView(callHeader, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            topMargin = dp(14)
            marginStart = dp(14)
            marginEnd = dp(14)
        })

        // 摄像头控制条：变焦 / 曝光 / 手电。镜头打开时才出现，横屏固定宽度靠左。
        cameraBar = CallCameraControlBar(this@NativeCallActivity).apply {
            visibility = View.GONE
            onZoomRatio = { ratio ->
                cameraController?.setZoomRatio(ratio)
                cameraGesture.notifyZoomChanged(ratio)
            }
            onExposureStep = { delta -> cameraController?.stepExposure(delta) }
            onTorchToggle = { enabled -> cameraController?.setTorch(enabled) }
            // 手指还在条上就别自动退场，否则拖滑块拖到一半条会消失
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> handler.removeCallbacks(hideCameraBarTask)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        handler.postDelayed(hideCameraBarTask, CAMERA_BAR_GESTURE_HOLD_MS)
                }
                false
            }
        }
        basePage.addView(cameraBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.START))

        // 最近一轮对话卡：你的上一句 + Bot 的实时回应
        dialogueCard = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_CARD_DP, ThemeSettings.strongSurfaceTint(this@NativeCallActivity))
            }
        }
        userLineText = TextView(this@NativeCallActivity).apply {
            glassText(11.5f, tokens.text.tertiary)
            gravity = Gravity.END
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.2f)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(6))
        }
        // 对话卡头：左侧是“实时对话”，右侧是音量条与说话方式切换入口。
        // 把模式切换放在这里而不是再加一个控制键，横屏控制坞就不会被挤爆。
        voiceLevel = VoiceLevelView(this@NativeCallActivity)
        voiceLevel.visibility = View.INVISIBLE
        listenModeChip = TextView(this@NativeCallActivity).apply {
            glassText(10f, tokens.text.secondary, true)
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(withAlpha(tokens.accent.base, if (tokens.isLight) 30 else 40))
                setStroke(dp(1), withAlpha(tokens.accent.base, 78))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { showListenModeSheet() }
        }
        val dialogueHeader = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dialogueHeader.addView(TextView(this@NativeCallActivity).apply {
            text = "实时对话"
            glassText(10f, tokens.text.tertiary, true)
            letterSpacing = 0.08f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        dialogueHeader.addView(voiceLevel, LinearLayout.LayoutParams(dp(30), dp(14)).apply { marginEnd = dp(8) })
        dialogueHeader.addView(listenModeChip, LinearLayout.LayoutParams(-2, -2))
        dialogueCard.addView(dialogueHeader, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
        dialogueCard.addView(userLineText, LinearLayout.LayoutParams(-1, -2))

        subtitleText = TextView(this@NativeCallActivity).apply {
            text = if (listenMode == ListenMode.PUSH_TO_TALK) {
                "按住下方麦克风说话"
            } else {
                "直接开口就好，我在听"
            }
            glassText(15f, tokens.text.primary, true)
            maxLines = 4
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.22f)
        }
        dialogueCard.addView(subtitleText, LinearLayout.LayoutParams(-1, -2))

        // 文字输入条：横屏时缩到左下角，给右侧控制条留空
        textInputBar = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_SHEET_DP - 2, ThemeSettings.strongSurfaceTint(this@NativeCallActivity))
            }
        }
        messageInput = glassEditText(this@NativeCallActivity, "也可以输入文字")
        textInputBar.addView(messageInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        textInputBar.addView(primaryButton(this@NativeCallActivity, "发送") { sendText() }, LinearLayout.LayoutParams(dp(68), dp(44)).apply {
            marginStart = dp(8)
        })

        // 控制台：只放圆形控制键；竖屏底部横排，横屏收进右侧竖向控制坞。
        consolePanel = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_SHEET_DP - 2, ThemeSettings.strongSurfaceTint(this@NativeCallActivity))
            }
        }

        consoleControls = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 0)
        }
        // 横向 LinearLayout 的 gravity 不会沿主轴居中子项；用 6 个等权重 Space
        // 把 5 个按钮均匀摊在整条控制坞里，而不是挤在中间一小段。
        cameraButton = callControlButton(
            R.drawable.ic_call_camera, "镜头",
            withAlpha(tokens.glass.strokeRgb, 38), withAlpha(tokens.glass.strokeRgb, 70), tokens.text.secondary,
        ) { toggleCamera() }
        switchCameraButton = callControlButton(
            R.drawable.ic_call_flip, "切换",
            withAlpha(tokens.glass.strokeRgb, 30), withAlpha(tokens.glass.strokeRgb, 54), tokens.text.secondary,
        ) { switchCamera() }.apply { isEnabled = false; alpha = 0.45f }
        talkButton = callControlButton(
            R.drawable.ic_call_mic, "按住说话",
            withAlpha(tokens.accent.base, 52), withAlpha(tokens.accent.base, 150), tokens.text.primary,
        ) { }.apply {
            setOnTouchListener { view, event ->
                // 持续聆听模式下不再使用按住手势，交给 click 开关引擎
                if (listenMode != ListenMode.PUSH_TO_TALK) return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(Design.DURATION_TAP_MS).start()
                        startRecording(); true
                    }
                    MotionEvent.ACTION_UP -> {
                        view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(Design.DURATION_SLOW_MS)
                            .setInterpolator(Design.SpringInterpolator)
                            .start()
                        stopRecording(sendAudio = true); performClick(); true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(Design.DURATION_SLOW_MS)
                            .setInterpolator(Design.SpringInterpolator)
                            .start()
                        stopRecording(sendAudio = false); true
                    }
                    else -> true
                }
            }
            setOnClickListener {
                if (listenMode == ListenMode.HANDS_FREE) toggleHandsFree()
            }
            isEnabled = false
            alpha = 0.45f
        }
        muteButton = callControlButton(
            R.drawable.ic_call_volume, "静音",
            withAlpha(tokens.glass.strokeRgb, 38), withAlpha(tokens.glass.strokeRgb, 70), tokens.text.secondary,
        ) { toggleCallTts() }.apply {
            isEnabled = false
            alpha = 0.45f
        }
        hangupButton = callControlButton(
            R.drawable.ic_call_end, "挂断",
            tokens.status.errorBg, withAlpha(tokens.status.errorText, 140), tokens.status.errorText,
        ) {
            userLeaving = true
            finish()
        }
        val consoleButtons = listOf(
            cameraButton,
            switchCameraButton,
            talkButton,
            muteButton,
            hangupButton,
        )
        consoleControls.removeAllViews()
        consoleSpacers.clear()
        consoleButtons.forEach { button ->
            val spacer = Space(this@NativeCallActivity)
            consoleSpacers += spacer
            consoleControls.addView(spacer, LinearLayout.LayoutParams(0, 0, 1f))
            consoleControls.addView(button, LinearLayout.LayoutParams(dp(56), dp(58)))
        }
        val trailingSpacer = Space(this@NativeCallActivity)
        consoleSpacers += trailingSpacer
        consoleControls.addView(trailingSpacer, LinearLayout.LayoutParams(0, 0, 1f))
        consolePanel.addView(consoleControls, LinearLayout.LayoutParams(-2, -2))

        // 底部栈：对话卡与输入条装在 bottomMixRow 里，竖屏上下堆叠、横屏并为一行。
        bottomStack = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
        }
        bottomMixRow = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
        }
        bottomMixRow.addView(dialogueCard, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        })
        bottomMixRow.addView(textInputBar, LinearLayout.LayoutParams(-1, -2))
        bottomStack.addView(bottomMixRow, LinearLayout.LayoutParams(-1, -2))
        basePage.addView(bottomStack, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
            bottomMargin = dp(10)
        })
        // 控制坞单独挂在 basePage 上，横竖屏都落在底部，便于稳定避让。
        // 不放进 bottomStack 是为了能独立改 gravity，横竖屏切换时不用反复 reparent。
        basePage.addView(consolePanel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
            bottomMargin = dp(10)
        })

        // 输入法弹出时把输入条与控制坞一起抬起，避免键盘盖住输入框。
        // 这个页面是 edge-to-edge，单靠 adjustResize 不会改变布局高度，必须自己处理 IME insets。
        window.decorView.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val ime = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
                if (bottomStack.translationY != -ime.toFloat()) {
                    bottomStack.translationY = -ime.toFloat()
                }
                if (consolePanel.translationY != -ime.toFloat()) {
                    consolePanel.translationY = -ime.toFloat()
                }
            }
            view.onApplyWindowInsets(insets)
        }

        // 聊天记录入口胶囊：点按或左滑进入历史页
        historyHint = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_BUTTON_DP, ThemeSettings.strongSurfaceTint(this@NativeCallActivity))
            }
            isClickable = true
            contentDescription = "查看聊天记录"
            setOnClickListener { showHistoryPage() }
        }
        historyHint.addView(ImageView(this@NativeCallActivity).apply {
            setImageResource(R.drawable.ic_call_chat)
            setColorFilter(tokens.accent.strong)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) })
        historyHint.addView(TextView(this@NativeCallActivity).apply {
            text = "记录"
            glassText(11f, tokens.text.secondary, true)
        })
        basePage.addView(historyHint, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(80)
            marginEnd = dp(14)
        })

        // 聊天历史页：整页玻璃面板，右滑或点按标题返回通话
        historyPage = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, dp(10))
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(Design.RADIUS_SHEET_DP, ThemeSettings.strongSurfaceTint(this@NativeCallActivity))
            }
            elevation = dp(16).toFloat()
            isClickable = true
        }
        val historyHeader = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), dp(8))
            isClickable = true
            contentDescription = "返回通话"
            setOnClickListener { showBasePage() }
        }
        historyHeader.addView(TextView(this@NativeCallActivity).apply {
            text = "聊天记录"
            glassText(15f, tokens.text.primary, true)
        })
        historyCountText = TextView(this@NativeCallActivity).apply {
            text = "0 条"
            glassText(10.5f, tokens.text.tertiary)
            setPadding(dp(8), 0, 0, 0)
        }
        historyHeader.addView(historyCountText)
        historyHeader.addView(TextView(this@NativeCallActivity).apply {
            text = "右滑返回通话"
            glassText(10.5f, tokens.text.tertiary)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        historyPage.addView(historyHeader, LinearLayout.LayoutParams(-1, -2))
        historyPage.addView(View(this@NativeCallActivity).apply {
            setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 36))
        }, LinearLayout.LayoutParams(-1, dp(1)))
        historyScroll = ScrollView(this@NativeCallActivity).apply {
            isVerticalScrollBarEnabled = false
        }
        historyList = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(14))
        }
        historyScroll.addView(historyList)
        historyPage.addView(historyScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        callPager.addView(historyPage, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(12), dp(12), dp(12), dp(12))
        })
        callPager.historyPage = historyPage

        // 只在关键浮岛上启用低频流光，背景和摄像头预览不参与这组动画。
        // 之前 8 块面板同时流光：每块都要 60fps 重绘整块玻璃，中端机上纯属浪费。
        animatedGlassSurfaces.clear()
        listOfNotNull(
            headerShellBg,
            dialogueCard.background as? GlassSurface,
            consolePanel.background as? GlassSurface,
        ).distinct().forEach { surface ->
            animatedGlassSurfaces += surface
        }
        callBackground?.startLightDrift()
        animatedGlassSurfaces.forEach { it.startLightSweep() }

        // 页面点标：当前页拉长为胶囊
        pageDotsRow = LinearLayout(this@NativeCallActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        pageDotBase = View(this@NativeCallActivity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(tokens.accent.strong)
            }
        }
        pageDotHistory = View(this@NativeCallActivity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(withAlpha(tokens.accent.base, 120))
            }
        }
        pageDotsRow.addView(pageDotBase, LinearLayout.LayoutParams(dp(18), dp(6)))
        pageDotsRow.addView(pageDotHistory, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(5) })
        // 挂在 basePage 而不是内容根：basePage 带系统栏 insets，控制条也在这一层，
        // 两者共用同一个 top 基准，避让才算得准。挂在内容根上会与 basePage 里的
        // 控件差一个状态栏高度，控制条一出现就压在点上。
        basePage.addView(pageDotsRow, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(80)
        })
        applyOrientationLayout(animated = false)
    }

    /**
     * 方向自适应。
     *
     * 竖屏：顶栏一整条；底部是「对话卡 / 输入条」两行，控制坞横排在更下方。
     * 横屏：顶栏拆成左右两块浮岛、中间留空露画面；右侧为竖向控制坞，
     *       对话卡和输入条在左下方并排，所有区域互不覆盖。
     *
     * 摄像头画框不参与这里的重排：它始终是全屏出血的满屏容器，铺满由
     * PreviewView 的 FILL_CENTER 保证，与控件怎么摆无关。
     */
    private fun applyOrientationLayout(animated: Boolean = false) {
        if (!::bottomStack.isInitialized || !::consoleControls.isInitialized) return
        val landscape =
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val compact = !landscape && resources.configuration.screenWidthDp < 380

        // 控制坞挂在 basePage 而不是 bottomStack 上，过渡动画必须把 basePage 作为
        // scene root，否则右侧竖列与底部之间的位置切换会瞬间跳变。
        if (animated && !Design.isReducedMotion(this) && ::basePage.isInitialized) {
            val transition = ChangeBounds().apply {
                duration = Design.DURATION_SLOW_MS
                interpolator = Design.SpringInterpolator
            }
            TransitionManager.beginDelayedTransition(basePage, transition)
        }

        applyHeaderOrientation(landscape)
        // 横屏右侧有竖向控制坞，顶栏和记录入口必须一起让出完整坞宽，
        // 否则它们会在小屏/高密度设备上伸入第一个控制键的点击区域。
        val landscapeDockInset = dockColumnWidthDp() + 24
        // 大屏上把底部对话/输入/控制坞收进固定宽度，避免一行字幕横跨整块平板。
        val maxContent = dp(if (landscape) 1000 else 560)
        val contentAvailable = resources.displayMetrics.widthPixels - dp(20) -
            dp(if (landscape) landscapeDockInset else 0)
        val capped = contentAvailable > maxContent
        (callHeader.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            params.marginStart = dp(14)
            params.marginEnd = dp(if (landscape) landscapeDockInset else 14)
            callHeader.layoutParams = params
        }
        // 摄像头控制条：wrap_content 收成左上角一小条，不横跨整屏。
        // 平时是 GONE，只在镜头刚开或刚做过手势时短暂浮现，不长期压住画面。
        val barVisible = cameraBarVisible
        if (::cameraBar.isInitialized) {
            (cameraBar.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                params.width = -2
                params.topMargin = dp(80)
                params.marginStart = dp(14)
                params.marginEnd = dp(if (landscape) landscapeDockInset else 14)
                cameraBar.layoutParams = params
            }
        }
        // 控制条浮现时，记录胶囊与页面点标一起下移一行避让（同层同基准，算得准）
        val barReserve = if (barVisible) CAMERA_BAR_RESERVE_DP else 0
        (historyHint.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            params.topMargin = dp(80 + barReserve)
            params.marginEnd = dp(if (landscape) landscapeDockInset else 14)
            historyHint.layoutParams = params
        }
        if (::pageDotsRow.isInitialized) {
            (pageDotsRow.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                params.topMargin = dp(80 + barReserve)
                pageDotsRow.layoutParams = params
            }
        }

        bottomStack.orientation = LinearLayout.VERTICAL

        // 对话卡与输入条：竖屏上下堆叠，横屏左右并排
        bottomMixRow.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL

        dialogueCard.layoutParams = LinearLayout.LayoutParams(
            if (landscape) 0 else -1,
            -2,
            if (landscape) 1f else 0f,
        ).apply {
            marginStart = 0
            marginEnd = if (landscape) dp(8) else 0
            bottomMargin = if (landscape) 0 else dp(8)
        }
        dialogueCard.gravity = if (landscape) Gravity.CENTER_VERTICAL else Gravity.TOP
        // 横屏纵向空间紧张，对话卡内边距收紧，把高度让给画面
        dialogueCard.setPadding(
            dp(16),
            dp(if (landscape) 8 else 12),
            dp(16),
            dp(if (landscape) 8 else 12),
        )

        textInputBar.layoutParams = LinearLayout.LayoutParams(
            if (landscape) 0 else -1,
            -2,
            if (landscape) 1.2f else 0f,
        ).apply {
            marginStart = 0
            marginEnd = 0
        }

        // 控制坞：竖屏底部横排；横屏改为右侧竖列，避免压住底部对话面板。
        val dockPadding = when {
            landscape -> DOCK_PADDING_LANDSCAPE
            compact -> 8
            else -> DOCK_PADDING_PORTRAIT
        }
        consolePanel.orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        consolePanel.gravity = Gravity.CENTER
        consolePanel.setPadding(dp(dockPadding), dp(dockPadding), dp(dockPadding), dp(dockPadding))
        consoleControls.orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        consoleControls.gravity = Gravity.CENTER_HORIZONTAL
        consoleSpacers.forEach { spacer ->
            spacer.visibility = if (landscape) View.GONE else View.VISIBLE
        }
        consoleControls.layoutParams = LinearLayout.LayoutParams(
            if (landscape) -2 else -1,
            -2,
        )
        // 竖屏控制坞与上方对话卡/输入条同宽，按钮组在坞内居中。
        val dockWidth = if (landscape) {
            -2
        } else if (capped) {
            maxContent
        } else {
            resources.displayMetrics.widthPixels - dp(20)
        }
        consolePanel.layoutParams = FrameLayout.LayoutParams(
            dockWidth,
            -2,
            if (landscape) {
                Gravity.BOTTOM or Gravity.END
            } else {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            },
        ).apply {
            marginStart = dp(10)
            marginEnd = dp(if (landscape) 14 else 10)
            bottomMargin = dp(if (landscape) 12 else 10)
        }

        // 底部栈占据左侧整块区域；横屏右侧为竖向控制坞预留固定宽度。
        bottomStack.layoutParams = FrameLayout.LayoutParams(
            if (capped) maxContent else -1,
            -2,
            if (capped) {
                if (landscape) Gravity.BOTTOM or Gravity.START else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.BOTTOM
            },
        ).apply {
            marginStart = dp(10)
            marginEnd = dp(if (landscape) landscapeDockInset else 10)
            bottomMargin = dp(
                if (landscape) {
                    10
                } else {
                    (if (compact) 68 + 16 else dockRowHeightDp(false)) + 18
                },
            )
        }

        textInputBar.setPadding(
            dp(14),
            dp(if (landscape) 8 else 10),
            dp(14),
            dp(if (landscape) 8 else 10),
        )

        updateControlButtonSizes(landscape, compact)

        if (::subtitleText.isInitialized) subtitleText.maxLines = if (landscape) 2 else 4
        if (::userLineText.isInitialized) userLineText.maxLines = if (landscape) 1 else 2
        if (::idleIdentityLayer.isInitialized) {
            // 横屏按钮在右侧，身份层底部留出输入面板空间即可。
            idleIdentityLayer.setPadding(dp(28), dp(30), dp(28), dp(if (landscape) 95 else 280))
        }
    }

    /** 顶栏：竖屏一条整玻璃；横屏拆成左右两块浮岛，中间留空让画面透出来。 */
    private fun applyHeaderOrientation(landscape: Boolean) {
        if (!::callHeader.isInitialized || !::headerSpacer.isInitialized) return
        if (landscape) {
            callHeader.background = null
            callHeader.setPadding(0, 0, 0, 0)
            headerLeft.background = headerLeftBg
            headerRight.background = headerRightBg
            headerLeft.setPadding(dp(6), dp(6), dp(6), dp(6))
            headerRight.setPadding(dp(6), dp(6), dp(6), dp(6))
        } else {
            callHeader.background = headerShellBg
            callHeader.setPadding(dp(6), dp(6), dp(6), dp(6))
            headerLeft.background = null
            headerRight.background = null
            headerLeft.setPadding(0, 0, 0, 0)
            headerRight.setPadding(0, 0, 0, 0)
        }
        // 横屏用 spacer 把左右两块推开，竖屏收回成一条
        headerSpacer.layoutParams = LinearLayout.LayoutParams(0, 0, if (landscape) 1.6f else 0f)
    }

    private fun updateControlButtonSizes(landscape: Boolean, compact: Boolean) {
        // 窄屏（<380dp）五个圆键按原尺寸会顶出控制坞，整体缩一档。
        val talkSize = dp(
            if (landscape) DOCK_BUTTON_TALK_LANDSCAPE else if (compact) 68 else DOCK_BUTTON_TALK_PORTRAIT,
        )
        val normalSize = dp(if (landscape) 48 else if (compact) 50 else 56)
        val smallSize = dp(if (landscape) 44 else if (compact) 44 else 50)
        val spacing = dp(if (landscape) 8 else if (compact) 4 else 6)
        val buttons = listOf(cameraButton, switchCameraButton, talkButton, muteButton, hangupButton)
        val sizes = listOf(normalSize, smallSize, talkSize, normalSize, normalSize)
        buttons.forEachIndexed { index, button ->
            val size = sizes[index]
            button.layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (landscape && index > 0) {
                    topMargin = spacing
                }
            }
        }
    }

    /** 横屏右侧竖向控制栏的宽度（dp），底部面板据此让出右边空位。 */
    private fun dockColumnWidthDp(): Int =
        maxOf(48, 44, DOCK_BUTTON_TALK_LANDSCAPE) + DOCK_PADDING_LANDSCAPE * 2

    /** 底部横排控制坞的高度（dp），底部栈据此抬高避让。 */
    private fun dockRowHeightDp(landscape: Boolean): Int =
        (if (landscape) DOCK_BUTTON_TALK_LANDSCAPE else DOCK_BUTTON_TALK_PORTRAIT) +
            (if (landscape) DOCK_PADDING_LANDSCAPE else DOCK_PADDING_PORTRAIT) * 2

    /** 圆形通话控制键：图标在上、状态小字在下，玻璃圆底 + 涟漪反馈。 */
    private fun callControlButton(
        iconResource: Int,
        label: String,
        backgroundTint: Int,
        strokeColor: Int,
        iconTint: Int,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        text = label
        glassText(9.5f, iconTint, true)
        gravity = Gravity.CENTER
        minWidth = 0
        minHeight = 0
        transformationMethod = null
        stateListAnimator = null
        elevation = 0f
        val icon = resources.getDrawable(iconResource, theme).mutate().apply {
            setBounds(0, 0, dp(22), dp(22))
            setColorFilter(iconTint, android.graphics.PorterDuff.Mode.SRC_ATOP)
        }
        setCompoundDrawables(null, icon, null, null)
        compoundDrawablePadding = dp(2)
        setPadding(0, dp(8), 0, dp(5))
        background = ovalControlBackground(backgroundTint, strokeColor)
        setOnClickListener { onClick() }
    }

    /** 圆形控制键的玻璃/强调底：状态变化时只换这个 drawable，不重建按钮。 */
    private fun ovalControlBackground(fill: Int, stroke: Int): android.graphics.drawable.RippleDrawable =
        android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(withAlpha(tokens.glass.overlayRgb, 52)),
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
                setStroke(dp(1), stroke)
            },
            null,
        )

    /**
     * 控制键的“开/关”视觉：开启时用强调色填充，关闭时回到中性玻璃；
     * 静音这类危险态用错误色，避免用户误以为只是普通开关。
     */
    private fun styleControlButton(
        button: android.widget.Button,
        active: Boolean,
        danger: Boolean = false,
    ) {
        val fill = when {
            danger -> tokens.status.errorBg
            active -> withAlpha(tokens.accent.base, if (tokens.isLight) 58 else 70)
            else -> withAlpha(tokens.glass.strokeRgb, 38)
        }
        val stroke = when {
            danger -> withAlpha(tokens.status.errorText, 140)
            active -> withAlpha(tokens.accent.base, 160)
            else -> withAlpha(tokens.glass.strokeRgb, 70)
        }
        button.background = ovalControlBackground(fill, stroke)
    }

    // ------------------------------------------------------------------ 摄像头

    private fun toggleCamera() {
        val controller = cameraController ?: return
        if (controller.currentState.running) {
            controller.stop()
            return
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            return
        }
        controller.start()
    }

    private fun switchCamera() {
        val controller = cameraController ?: return
        if (!controller.currentState.running) return
        if (!controller.hasAlternateLens()) {
            toast("没有检测到另一枚摄像头")
            return
        }
        controller.flip()
    }

    /** 摄像头状态落地到 UI：按钮文案、控制条、身份层、服务端画面开关。 */
    private fun applyCameraState(state: CallCameraState) {
        val running = state.running
        if (::cameraBar.isInitialized) cameraBar.render(state)
        if (::switchCameraButton.isInitialized) {
            val canFlip = running && !state.busy && (cameraController?.hasAlternateLens() == true)
            switchCameraButton.isEnabled = canFlip
            switchCameraButton.alpha = if (canFlip) 1f else 0.45f
        }
        if (::cameraButton.isInitialized) {
            cameraButton.text = if (running) "关闭镜头" else "镜头"
            styleControlButton(cameraButton, active = running)
        }
        if (running) {
            // 镜头刚开：让控制条露一下告诉用户有这些能力，随后自行退场。
            revealCameraBar(CAMERA_BAR_REVEAL_HOLD_MS)
        } else {
            dismissCameraBar()
        }
        if (::idleIdentityLayer.isInitialized) {
            if (running && idleIdentityLayer.visibility == View.VISIBLE) {
                idleIdentityLayer.fadeOut { idleIdentityLayer.visibility = View.GONE }
            } else if (!running && idleIdentityLayer.visibility != View.VISIBLE) {
                idleIdentityLayer.visibility = View.VISIBLE
                idleIdentityLayer.alpha = 0f
                idleIdentityLayer.fadeIn(duration = Design.DURATION_SLOW_MS)
            }
        }
        if (running == cameraRunning) return
        cameraRunning = running
        handler.removeCallbacks(cameraFrameTask)
        if (connected) {
            send(JSONObject().put("type", "call_frame").put("active", running))
            if (running && callActive) {
                setStatus(if (listenMode == ListenMode.HANDS_FREE && handsFreeEnabled) "持续聆听中" else "正在听")
            }
        }
        if (running && connected && callActive) handler.post(cameraFrameTask)
    }

    private fun setCameraBarVisible(visible: Boolean) {
        if (!::cameraBar.isInitialized || cameraBarVisible == visible) return
        cameraBarVisible = visible
        if (visible) {
            cameraBar.visibility = View.VISIBLE
            cameraBar.glassReveal(duration = Design.DURATION_NORMAL_MS)
        } else {
            cameraBar.fadeOut { cameraBar.visibility = View.GONE }
        }
        // 控制条占掉顶栏下方一行：记录胶囊与页面点标下移，用一次过渡完成。
        applyOrientationLayout(animated = true)
    }

    /**
     * 控制条短暂浮现，holdMs 后自行退场。
     *
     * 默认不常驻：它浮在画面上，长期显示既压画面又容易和顶栏元素打架。
     * 变焦/对焦这些主路径本来就走手势，条只是给需要精确调节的时刻用的。
     */
    private fun revealCameraBar(holdMs: Long) {
        if (cameraController?.currentState?.running != true) return
        handler.removeCallbacks(hideCameraBarTask)
        setCameraBarVisible(true)
        handler.postDelayed(hideCameraBarTask, holdMs)
    }

    private fun dismissCameraBar() {
        handler.removeCallbacks(hideCameraBarTask)
        setCameraBarVisible(false)
    }

    // ------------------------------------------------------------------ 其余通话逻辑

    private fun setTalkEnabled(enabled: Boolean) {
        if (!::talkButton.isInitialized) return
        talkEnabled = enabled
        updateTalkButtonLook()
        talkButton.animate().cancel()
        talkButton.animate()
            .alpha(if (enabled) 1f else 0.45f)
            .setDuration(Design.DURATION_FAST_MS)
            .start()
    }

    private fun setMuteEnabled(enabled: Boolean) {
        if (!::muteButton.isInitialized) return
        muteButton.isEnabled = enabled
        muteButton.animate().cancel()
        muteButton.animate()
            .alpha(if (enabled) 1f else 0.45f)
            .setDuration(Design.DURATION_FAST_MS)
            .start()
    }

    private fun updateMuteButton() {
        if (!::muteButton.isInitialized) return
        val muted = !callTtsEnabled
        muteButton.text = if (muted) "已静音" else "静音"
        muteButton.contentDescription = if (muted) "开启 Bot 语音" else "关闭 Bot 语音"
        val icon = resources.getDrawable(
            if (muted) R.drawable.ic_call_volume_off else R.drawable.ic_call_volume,
            theme,
        ).mutate().apply {
            setBounds(0, 0, dp(22), dp(22))
            setColorFilter(
                if (muted) tokens.status.errorText else tokens.text.secondary,
                android.graphics.PorterDuff.Mode.SRC_ATOP,
            )
        }
        muteButton.setCompoundDrawables(null, icon, null, null)
        muteButton.setTextColor(if (muted) tokens.status.errorText else tokens.text.secondary)
        styleControlButton(muteButton, active = muted, danger = muted)
    }

    private fun toggleCallTts() {
        if (!connected || !callActive) return
        val enabled = !callTtsEnabled
        if (!send(JSONObject().put("type", "set_call_tts").put("enabled", enabled))) {
            toast("静音状态发送失败，请稍后重试")
            return
        }
        callTtsEnabled = enabled
        updateMuteButton()
        if (!enabled) stopPlayback()
        toast(if (enabled) "已开启 Bot 语音" else "已静音，后续仅显示文字")
    }

    // ------------------------------------------------------------------ 说话方式

    /** 打开「说话方式」面板：两种模式各自说明，选中立即生效并记住。 */
    private fun showListenModeSheet() {
        val sheet = GlassSheet(this)
        sheet.title("说话方式")
        sheet.message("切换会立即生效，并记住到下一次通话。持续聆听需要麦克风权限。")
        sheet.content(listenModeOption(ListenMode.PUSH_TO_TALK) {
            setListenMode(ListenMode.PUSH_TO_TALK)
            sheet.requestDismiss()
        })
        sheet.content(listenModeOption(ListenMode.HANDS_FREE) {
            setListenMode(ListenMode.HANDS_FREE)
            sheet.requestDismiss()
        })
        sheet.content(TextView(this).apply {
            text = "持续聆听用手机自己的录音电平判断说话起止；嘈杂环境可能把背景声当成一句话，可以随时切回按住说话。"
            glassText(11.5f, tokens.text.tertiary)
            setLineSpacing(0f, 1.25f)
            setPadding(dp(4), dp(8), dp(4), 0)
        })
        sheet.negativeButton("关闭") { }
        sheet.show()
    }

    private fun listenModeOption(mode: ListenMode, onPick: () -> Unit): View {
        val selected = listenMode == mode
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GlassSurface(this@NativeCallActivity).apply {
                configure(
                    Design.RADIUS_BUTTON_DP,
                    if (selected) withAlpha(tokens.accent.base, if (tokens.isLight) 32 else 44) else tokens.glass.fillSubtle,
                    if (selected) withAlpha(tokens.accent.base, 150) else tokens.glass.stroke,
                )
            }
            isClickable = true
            isFocusable = true
            contentDescription = mode.label
            setOnClickListener { onPick() }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = mode.label
            glassText(14.5f, tokens.text.primary, true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val radio = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (selected) {
                    setColor(withAlpha(tokens.accent.base, 70))
                    setStroke(dp(1), withAlpha(tokens.accent.base, 190))
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(1), withAlpha(tokens.text.secondary, 120))
                }
            }
        }
        titleRow.addView(radio, LinearLayout.LayoutParams(dp(16), dp(16)))
        card.addView(titleRow, LinearLayout.LayoutParams(-1, -2))
        card.addView(TextView(this).apply {
            text = mode.summary
            glassText(11.5f, tokens.text.secondary)
            setLineSpacing(0f, 1.22f)
            setPadding(0, dp(5), 0, 0)
        }, LinearLayout.LayoutParams(-1, -2))
        return FrameLayout(this).apply {
            setPadding(0, 0, 0, dp(8))
            addView(card, FrameLayout.LayoutParams(-1, -2))
        }
    }

    /** 用户主动切换说话方式：写偏好、启停引擎，并刷新所有相关文案。 */
    private fun setListenMode(mode: ListenMode) {
        if (mode == listenMode) {
            if (mode == ListenMode.HANDS_FREE && !handsFreeEnabled) setHandsFreeEnabled(true)
            return
        }
        if (recording) stopRecording(sendAudio = false)
        listenMode = mode
        getSharedPreferences(CALL_PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_LISTEN_MODE, mode.key)
            .apply()
        if (mode == ListenMode.HANDS_FREE) {
            handsFreeEnabled = true
            startHandsFree()
            setSubtitle("直接开口就好，我在听")
        } else {
            handsFreeEnabled = false
            stopHandsFreeEngine()
            setSubtitle("按住下方麦克风说话")
            setStatus("我在听")
        }
        updateListenModeUi()
        toast(if (mode == ListenMode.HANDS_FREE) "持续聆听已开启：直接开口即可" else "已切回按住说话")
    }

    private fun toggleHandsFree() {
        setHandsFreeEnabled(!handsFreeEnabled)
    }

    private fun setHandsFreeEnabled(enabled: Boolean) {
        if (listenMode != ListenMode.HANDS_FREE) return
        handsFreeEnabled = enabled
        if (enabled) {
            startHandsFree()
        } else {
            stopHandsFreeEngine()
            setStatus("已暂停聆听")
            setSubtitle("点麦克风继续聆听")
        }
        updateListenModeUi()
    }

    /** 启动持续聆听引擎；麦克风未授权时先请求，授权回调里再真正开始。 */
    private fun startHandsFree() {
        if (!connected || !callActive) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            awaitingMicForHandsFree = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
            return
        }
        if (handsFreeActive) return
        handsFreeActive = true
        startHandsFreeSegment()
    }

    private fun startHandsFreeSegment() {
        if (!handsFreeActive || recording || !connected || !callActive || isFinishing || isDestroyed) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            handsFreeActive = false
            awaitingMicForHandsFree = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
            updateListenModeUi()
            return
        }
        // 优先用 VOICE_COMMUNICATION：系统会顺带做回声消除，外放时不容易把自己的 TTS 当成用户开口。
        // 个别机型不支持这个音源，失败后退回普通 MIC。
        if (beginHandsFreeRecording(MediaRecorder.AudioSource.VOICE_COMMUNICATION)) return
        if (beginHandsFreeRecording(MediaRecorder.AudioSource.MIC)) return
        handsFreeActive = false
        updateListenModeUi()
        toast("无法开始持续聆听，请检查麦克风是否被其他应用占用")
    }

    private fun beginHandsFreeRecording(source: Int): Boolean {
        val target = File(cacheDir, "native-call-hf-${System.currentTimeMillis()}-$source.m4a")
        val next = newRecorder(target, source)
        return try {
            next.prepare()
            next.start()
            recorder = next
            recordingFile = target
            recording = true
            listenPolicy.beginSegment(SystemClock.uptimeMillis())
            if (::voiceLevel.isInitialized) {
                voiceLevel.visibility = View.VISIBLE
                voiceLevel.setVisible(true)
            }
            updateTalkButtonLook()
            setStatus("持续聆听中")
            send(JSONObject().put("type", "call_activity"))
            handler.postDelayed(listenPollTask, LISTEN_POLL_MS)
            true
        } catch (_: Exception) {
            runCatching { next.release() }
            target.delete()
            false
        }
    }

    /** 一句话结束：停录音、按需发送，然后立刻开始下一段（保持“一直在听”）。 */
    private fun finishHandsFreeSegment(sendAudio: Boolean) {
        handler.removeCallbacks(listenPollTask)
        if (::voiceLevel.isInitialized) voiceLevel.setAmplitude(0)
        val restart = handsFreeActive
        stopRecording(sendAudio, restartHandsFree = restart)
    }

    /** 只停引擎与录音，不清除用户的开关意图。 */
    private fun stopHandsFreeEngine() {
        handsFreeActive = false
        handler.removeCallbacks(listenPollTask)
        listenPolicy.reset()
        if (recording) stopRecording(sendAudio = false)
        if (::voiceLevel.isInitialized) {
            voiceLevel.setAmplitude(0)
            voiceLevel.setVisible(false)
            voiceLevel.visibility = View.INVISIBLE
        }
        updateTalkButtonLook()
    }

    private fun updateListenModeUi() {
        if (::listenModeChip.isInitialized) {
            listenModeChip.text = when {
                listenMode == ListenMode.PUSH_TO_TALK -> "按住说话 · 切换"
                handsFreeEnabled -> "持续聆听 · 切换"
                else -> "聆听已暂停 · 切换"
            }
            listenModeChip.contentDescription = "当前说话方式：${listenMode.label}，点按切换"
        }
        if (::voiceLevel.isInitialized) {
            if (listenMode == ListenMode.HANDS_FREE) {
                voiceLevel.visibility = View.VISIBLE
                voiceLevel.setVisible(handsFreeEnabled)
            } else {
                voiceLevel.setVisible(false)
                voiceLevel.visibility = View.INVISIBLE
            }
        }
        updateTalkButtonLook()
    }

    /** 麦克风键的文案与底色：按住模式是“按住/松开”，聆听模式是“聆听中/已暂停”。 */
    private fun updateTalkButtonLook() {
        if (!::talkButton.isInitialized) return
        val label = when {
            listenMode == ListenMode.PUSH_TO_TALK -> if (recording) "松开发送" else "按住说话"
            !handsFreeEnabled -> "继续聆听"
            listenPolicy.state == CallListenPolicy.State.SPEECH -> "正在听你说"
            else -> "聆听中"
        }
        talkButton.text = label
        talkButton.contentDescription = when {
            listenMode == ListenMode.PUSH_TO_TALK -> "按住说话，松开发送"
            handsFreeEnabled -> "持续聆听已开启，点按暂停"
            else -> "点按继续持续聆听"
        }
        talkButton.isEnabled = talkEnabled
        val active = listenMode == ListenMode.HANDS_FREE && handsFreeEnabled
        val fill = if (active) {
            withAlpha(tokens.accent.base, if (tokens.isLight) 72 else 92)
        } else {
            withAlpha(tokens.accent.base, 52)
        }
        val stroke = if (active) withAlpha(tokens.accent.base, 200) else withAlpha(tokens.accent.base, 150)
        talkButton.background = ovalControlBackground(fill, stroke)
    }

    private fun botAudioPlaying(): Boolean = player != null || tts?.isSpeaking == true

    private fun newRecorder(
        target: File,
        source: Int = MediaRecorder.AudioSource.MIC,
    ): MediaRecorder = MediaRecorder().apply {
        setAudioSource(source)
        setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        setAudioEncodingBitRate(96_000)
        setAudioSamplingRate(44_100)
        setOutputFile(target.absolutePath)
    }

    private fun showHistoryPage() {
        if (!::callPager.isInitialized) return
        callPager.setTarget(1f)
    }

    private fun showBasePage() {
        if (!::callPager.isInitialized) return
        callPager.setTarget(0f)
    }

    private fun updatePageDots(historyActive: Boolean) {
        if (!::pageDotBase.isInitialized || !::pageDotHistory.isInitialized) return
        val active = if (historyActive) pageDotHistory else pageDotBase
        val idle = if (historyActive) pageDotBase else pageDotHistory
        active.layoutParams.width = dp(18)
        active.layoutParams = active.layoutParams
        idle.layoutParams.width = dp(6)
        idle.layoutParams = idle.layoutParams
        active.animate().alpha(1f).setDuration(Design.DURATION_FAST_MS).start()
        idle.animate().alpha(0.55f).setDuration(Design.DURATION_FAST_MS).start()
    }

    /** 状态与字幕文案变化时做轻量淡换，避免文字跳变。 */
    private fun swapTextAnimated(view: TextView, value: String) {
        if (view.text.toString() == value) return
        if (Design.isReducedMotion(this)) {
            view.text = value
            return
        }
        view.animate().cancel()
        view.animate()
            .alpha(0.35f)
            .setDuration(100L)
            .withEndAction {
                view.text = value
                view.animate().alpha(1f).setDuration(160L).start()
            }
            .start()
    }

    private fun setStatus(value: String) {
        swapTextAnimated(statusText, value)
        setStatusDot(tokens.accent.strong)
    }

    private fun setStatusDot(color: Int) {
        if (!::statusDot.isInitialized) return
        (statusDot.background as? GradientDrawable)?.setColor(color)
    }

    private fun setSubtitle(value: String) = swapTextAnimated(subtitleText, value)

    /**
     * 流式字幕不做淡入淡出：bot_delta 每秒可能来十几次，
     * 每次都先淡出再淡入会看起来像闪屏，直接换字更稳。
     */
    private fun setSubtitleStreaming(value: String) {
        if (!::subtitleText.isInitialized || subtitleText.text.toString() == value) return
        subtitleText.animate().cancel()
        subtitleText.alpha = 1f
        subtitleText.text = value
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun connect() {
        if (userLeaving || isFinishing || isDestroyed) return
        reconnectScheduled = false
        val endpoint = nativeEndpoint(roomUrl, resumeToken)
        if (endpoint == null) {
            showError("房间凭证无效，请返回后重新创建通话")
            return
        }
        setStatus(if (resumeToken.isBlank()) "正在接通" else "正在恢复通话")
        val request = Request.Builder()
            .url(endpoint.websocketUrl)
            .header("Origin", endpoint.origin)
            .header("X-Together-Native-Client", "android-v1")
            .build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = Unit

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { JSONObject(text) }.getOrNull()?.let { payload ->
                    runOnUiThread { handleMessage(payload) }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runOnUiThread {
                    connected = false
                    callActive = false
                    stopHandsFreeEngine()
                    setTalkEnabled(false)
                    setMuteEnabled(false)
                    scheduleReconnect(t.message ?: "网络连接中断")
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                runOnUiThread {
                    connected = false
                    callActive = false
                    stopHandsFreeEngine()
                    setTalkEnabled(false)
                    setMuteEnabled(false)
                    if (!isFinishing) scheduleReconnect(reason.ifBlank { "通话连接已关闭" })
                }
            }
        })
    }

    private fun handleMessage(message: JSONObject) {
        when (message.optString("type")) {
            "ready" -> {
                connected = true
                reconnectAttempt = 0
                reconnectScheduled = false
                handler.removeCallbacks(reconnectTask)
                resumeToken = message.optString("resume_token")
                val room = message.optJSONObject("room") ?: JSONObject()
                botNameText.text = room.optString("bot_name", "Bot")
                val call = room.optJSONObject("call")
                idleSeconds = call?.optLong("idle_seconds", 120L) ?: 120L
                callTtsEnabled = call?.optBoolean("tts_enabled", true) ?: true
                updateMuteButton()
                setStatus("已接通")
                setSubtitle(if (listenMode == ListenMode.HANDS_FREE) "直接开口就好，我在听" else "我在听")
                callActive = true
                setTalkEnabled(true)
                setMuteEnabled(true)
                if (::idleHintText.isInitialized) {
                    idleHintText.text = "镜头关闭 · 只发送语音与字幕"
                }
                if (listenMode == ListenMode.HANDS_FREE && handsFreeEnabled) startHandsFree()
                send(JSONObject().put("type", "call_state").put("active", true))
                cameraController?.let { controller ->
                    val running = controller.currentState.running
                    send(JSONObject().put("type", "call_frame").put("active", running))
                    if (running) {
                        handler.removeCallbacks(cameraFrameTask)
                        handler.post(cameraFrameTask)
                    }
                }
                resetIdleTimer()
            }
            "status" -> setStatus(message.optString("text", "通话中"))
            "user_text" -> addTranscript("你", message.optString("text"), false)
            "bot_delta" -> setSubtitleStreaming(message.optString("text"))
            "bot_text" -> {
                val text = sanitizeDisplayText(message.optString("text"))
                if (text.isNotBlank()) {
                    setSubtitle(text)
                    addTranscript(botNameText.text.toString(), text, true)
                }
                resetIdleTimer()
            }
            "audio" -> if (callTtsEnabled) playAudio(message) else showMutedReply(message)
            "tts_fallback" -> if (callTtsEnabled) speakFallback(message) else showMutedReply(message)
            "call_tts" -> {
                callTtsEnabled = message.optBoolean("enabled", true)
                updateMuteButton()
                if (!callTtsEnabled) stopPlayback()
            }
            "stop_audio" -> stopPlayback()
            "notice" -> toast(message.optString("message", "通话状态发生变化"))
            "error" -> showError(message.optString("message", "房间处理失败"))
        }
    }

    private fun scheduleReconnect(reason: String) {
        if (reconnectScheduled || userLeaving || isFinishing || isDestroyed) return
        socket?.cancel()
        socket = null
        if (!CallReconnectPolicy.canRetry(reconnectAttempt, resumeToken.isNotBlank(), userLeaving)) {
            callActive = false
            showError(if (resumeToken.isBlank()) reason else "通话恢复失败，请返回后重新进入")
            return
        }
        val delay = CallReconnectPolicy.delayMillis(reconnectAttempt)
        reconnectAttempt += 1
        reconnectScheduled = true
        setStatus("连接中断 · ${delay / 1000} 秒后自动恢复")
        setSubtitle(reason.take(80))
        handler.postDelayed(reconnectTask, delay)
    }

    private fun sendText() {
        val text = messageInput.text.toString().trim()
        if (text.isBlank() || !connected) return
        messageInput.setText("")
        stopPlayback()
        val payload = JSONObject().put("type", "user_text").put("text", text).put("source", "android_native")
        putClientTime(payload)
        // 立刻把文字发出去：抓帧是异步的，等它会让消息迟迟不出现。
        // 镜头画面本来就通过 call_frame 持续推流，用户这轮文字不需要再带一张图。
        send(payload)
        resetIdleTimer()
    }

    private fun startRecording() {
        if (listenMode != ListenMode.PUSH_TO_TALK) return
        if (!connected || !callActive || recording) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
            return
        }
        stopPlayback()
        val target = File(cacheDir, "native-call-${System.currentTimeMillis()}.m4a")
        val next = newRecorder(target)
        try {
            next.prepare()
            next.start()
            recorder = next
            recordingFile = target
            recording = true
            updateTalkButtonLook()
            setStatus("正在听你说")
            send(JSONObject().put("type", "call_activity"))
        } catch (error: Exception) {
            next.release()
            target.delete()
            toast(error.message ?: "无法开始录音")
        }
    }

    private fun stopRecording(sendAudio: Boolean, restartHandsFree: Boolean = false) {
        if (!recording) return
        recording = false
        val current = recorder
        recorder = null
        val target = recordingFile
        recordingFile = null
        val stopped = runCatching { current?.stop(); true }.getOrDefault(false)
        current?.release()
        listenPolicy.endSegment()
        updateTalkButtonLook()
        setStatus(if (listenMode == ListenMode.HANDS_FREE && handsFreeEnabled) "持续聆听中" else "正在听")
        if (!sendAudio || !stopped || target == null || !target.isFile || target.length() < 256) {
            target?.delete()
            scheduleHandsFreeRestart(restartHandsFree)
            return
        }
        val data = runCatching { Base64.encodeToString(target.readBytes(), Base64.NO_WRAP) }.getOrNull()
        target.delete()
        if (data.isNullOrBlank()) {
            scheduleHandsFreeRestart(restartHandsFree)
            return
        }
        val payload = JSONObject()
            .put("type", "audio_utterance")
            .put("utterance_id", UUID.randomUUID().toString())
            .put("mime", "audio/mp4")
            .put("data", data)
        putClientTime(payload)
        val controller = cameraController
        if (controller?.currentState?.running == true) {
            controller.captureFrame { frame ->
                if (frame != null) payload.put("frame", frame)
                send(payload)
            }
        } else {
            send(payload)
        }
        resetIdleTimer()
        scheduleHandsFreeRestart(restartHandsFree)
    }

    /** 一段结束后立刻接上下一段，保持“一直在听”的体感。 */
    private fun scheduleHandsFreeRestart(restart: Boolean) {
        if (!restart || !handsFreeActive || !handsFreeEnabled) return
        handler.postDelayed({
            if (handsFreeActive && handsFreeEnabled && !recording && !isFinishing && !isDestroyed) {
                startHandsFreeSegment()
            }
        }, LISTEN_RESTART_MS)
    }

    private fun playAudio(message: JSONObject) {
        val bytes = runCatching { Base64.decode(message.optString("data"), Base64.DEFAULT) }.getOrNull() ?: return
        stopPlayback()
        val extension = when {
            message.optString("mime").contains("mpeg") -> ".mp3"
            message.optString("mime").contains("wav") -> ".wav"
            message.optString("mime").contains("mp4") -> ".m4a"
            message.optString("mime").contains("ogg") -> ".ogg"
            else -> ".audio"
        }
        val target = File(cacheDir, "native-reply-${System.currentTimeMillis()}$extension")
        runCatching { target.writeBytes(bytes) }.onFailure { return }
        val next = runCatching {
            MediaPlayer().apply {
                setDataSource(target.absolutePath)
                setOnCompletionListener {
                    val hangup = message.optString("after_playback_action") == "hangup"
                    stopPlayback()
                    if (hangup) finish()
                }
                setOnErrorListener { _, _, _ -> stopPlayback(); true }
                prepare()
                start()
            }
        }.getOrElse {
            target.delete()
            showError("Bot 音频播放失败")
            return
        }
        playerFile = target
        player = next
        val text = sanitizeDisplayText(message.optString("display_text").ifBlank { message.optString("text") })
        if (text.isNotBlank()) {
            setSubtitle(text)
            addTranscript(botNameText.text.toString(), text, true)
        }
    }

    private fun speakFallback(message: JSONObject) {
        val spoken = message.optString("text")
        val visible = sanitizeDisplayText(message.optString("display_text").ifBlank { spoken })
        if (visible.isNotBlank()) {
            setSubtitle(visible)
            addTranscript(botNameText.text.toString(), visible, true)
        }
        if (ttsReady && spoken.isNotBlank()) {
            tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "native-call-${System.currentTimeMillis()}")
        }
    }

    private fun showMutedReply(message: JSONObject) {
        val visible = sanitizeDisplayText(
            message.optString("display_text").ifBlank { message.optString("text") },
        )
        if (visible.isNotBlank()) {
            setSubtitle(visible)
            addTranscript(botNameText.text.toString(), visible, true)
        }
        resetIdleTimer()
    }

    private fun stopPlayback() {
        runCatching { player?.stop() }
        player?.release()
        player = null
        playerFile?.delete()
        playerFile = null
        tts?.stop()
    }

    private fun addTranscript(label: String, text: String, bot: Boolean) {
        val visibleText = sanitizeDisplayText(text)
        if (visibleText.isBlank()) return
        if (bot) lastBotLine = visibleText else lastUserLine = visibleText
        // 基础页对话卡：保留你的上一句，Bot 实时行由字幕通道驱动
        if (::userLineText.isInitialized && lastUserLine.isNotBlank()) {
            userLineText.text = lastUserLine
            userLineText.visibility = View.VISIBLE
        }
        if (!::historyList.isInitialized) return
        val bubble = TextView(this).apply {
            this.text = visibleText
            glassText(13.5f, if (bot) tokens.text.primary else tokens.text.secondary, bot)
            setLineSpacing(0f, 1.2f)
            setPadding(dp(13), dp(8), dp(13), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(15).toFloat()
                setColor(
                    if (bot) withAlpha(tokens.glass.strokeRgb, 32)
                    else withAlpha(tokens.accent.base, if (tokens.isLight) 44 else 52),
                )
                if (bot) setStroke(dp(1), withAlpha(tokens.glass.strokeRgb, 40))
            }
        }
        // 气泡上方补一条说话人标签：长对话里只靠左右对齐不够好认。
        val speaker = TextView(this).apply {
            this.text = if (bot) botNameText.text.toString().ifBlank { "Bot" } else "你"
            glassText(9.5f, tokens.text.tertiary, true)
            letterSpacing = 0.04f
            setPadding(dp(4), 0, dp(4), dp(3))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (bot) Gravity.START else Gravity.END
        }
        column.addView(speaker)
        column.addView(bubble)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (bot) Gravity.START else Gravity.END
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(column, LinearLayout.LayoutParams(-2, -2).apply {
            if (bot) marginEnd = dp(56) else marginStart = dp(56)
        })
        historyList.addView(row)
        column.slideIn(MotionSide.BOTTOM, distanceDp = 8, duration = 180L)
        while (historyList.childCount > 40) historyList.removeViewAt(0)
        if (::historyCountText.isInitialized) {
            historyCountText.text = "${historyList.childCount} 条"
        }
        if (::historyScroll.isInitialized) {
            historyScroll.post { historyScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun showError(message: String) {
        if (::statusText.isInitialized) statusText.text = message
        setStatusDot(tokens.status.errorText)
        toast(message)
    }

    private fun send(payload: JSONObject): Boolean = socket?.send(payload.toString()) == true

    private fun resetIdleTimer() {
        handler.removeCallbacks(idleTask)
        if (connected && callActive) handler.postDelayed(idleTask, idleSeconds.coerceIn(60L, 900L) * 1_000L)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQUEST_CAMERA -> if (granted) cameraController?.start() else toast("未授予摄像头权限")
            REQUEST_MICROPHONE -> {
                if (granted) {
                    if (awaitingMicForHandsFree) {
                        awaitingMicForHandsFree = false
                        if (listenMode == ListenMode.HANDS_FREE && handsFreeEnabled) startHandsFree()
                    }
                } else {
                    awaitingMicForHandsFree = false
                    if (listenMode == ListenMode.HANDS_FREE) {
                        handsFreeEnabled = false
                        updateListenModeUi()
                    }
                    toast("未授予麦克风权限，已暂停持续聆听")
                }
            }
        }
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) tts?.language = java.util.Locale.SIMPLIFIED_CHINESE
    }

    override fun onDestroy() {
        userLeaving = true
        handsFreeEnabled = false
        stopHandsFreeEngine()
        callBackground?.stopLightDrift()
        animatedGlassSurfaces.forEach { it.stopLightSweep() }
        handler.removeCallbacksAndMessages(null)
        if (connected) send(JSONObject().put("type", "call_state").put("active", false))
        stopRecording(sendAudio = false)
        cameraController?.release()
        cameraController = null
        stopPlayback()
        socket?.close(1000, "用户结束通话")
        socket = null
        client.dispatcher.executorService.shutdown()
        tts?.shutdown()
        tts = null
        initialized = false
        super.onDestroy()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQUEST_CAMERA = 711
        private const val REQUEST_MICROPHONE = 712

        /** 说话方式偏好：只存本机，通话页读取。 */
        private const val CALL_PREFS = "companion_call"
        private const val KEY_LISTEN_MODE = "listen_mode"

        /** 持续聆听的采样周期与段间停顿（毫秒）。 */
        private const val LISTEN_POLL_MS = 120L
        private const val LISTEN_RESTART_MS = 240L

        /** 周期抓帧间隔：足够模型跟上场景，又不至于刷爆上行。 */
        private const val FRAME_INTERVAL_MS = 5_000L

        // 摄像头控制条：默认隐藏，浮现后停留时长；出现时顶栏下方让出的高度
        private const val CAMERA_BAR_REVEAL_HOLD_MS = 2_600L
        private const val CAMERA_BAR_GESTURE_HOLD_MS = 1_800L
        private const val CAMERA_BAR_RESERVE_DP = 44

        data class NativeEndpoint(val websocketUrl: String, val origin: String)
        fun nativeEndpoint(roomUrl: String, resumeToken: String = ""): NativeEndpoint? {
            val uri = runCatching { URI(roomUrl.trim()) }.getOrNull() ?: return null
            if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank() || uri.userInfo != null) return null
            val origin = "${uri.scheme}://${uri.rawAuthority}"
            val ticket = Regex("^/join/([A-Za-z0-9_-]{16,128})/?$").find(uri.path.orEmpty())?.groupValues?.get(1).orEmpty()
            val credential = if (resumeToken.isNotBlank()) "resume=${java.net.URLEncoder.encode(resumeToken, "UTF-8")}" else {
                if (ticket.isBlank()) return null
                "ticket=${java.net.URLEncoder.encode(ticket, "UTF-8")}"
            }
            val wsScheme = if (uri.scheme == "https") "wss" else "ws"
            return NativeEndpoint("$wsScheme://${uri.rawAuthority}/ws?$credential", origin)
        }

        fun putClientTime(payload: JSONObject) {
            payload.put("client_local_time", OffsetDateTime.now().toString())
            payload.put("client_timezone", ZoneId.systemDefault().id)
        }

        fun sanitizeDisplayText(value: String): String {
            val cleaned = value
                .replace(Regex("<(?:pc[_-]?tts|t{2,}s)\\b[^>]*>[\\s\\S]*?</(?:pc[_-]?tts|t{2,}s)\\s*>", RegexOption.IGNORE_CASE), "")
                .replace(Regex("</?(?:pc[_-]?tts|t{2,}s)\\b[^>]*>", RegexOption.IGNORE_CASE), "")
            return cleaned
                .lineSequence()
                .filterNot { line ->
                    val compact = line.replace(Regex("[\\s。.!！?？,，；;:：、~～\\\"'“”‘’（）()【】\\[\\]<>]+"), "").lowercase()
                    compact.contains("主动承接占位") ||
                        compact.contains("下一条是bot主动发出的内容") ||
                        compact.contains("用户还没发来新消息")
                }
                .joinToString(" ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        // 控制坞尺寸（dp，未做密度换算）。竖列/横排切换时用它给底部栈让位。
        private const val DOCK_PADDING_LANDSCAPE = 8
        private const val DOCK_PADDING_PORTRAIT = 12
        private const val DOCK_BUTTON_TALK_LANDSCAPE = 58
        private const val DOCK_BUTTON_TALK_PORTRAIT = 74
    }
}
