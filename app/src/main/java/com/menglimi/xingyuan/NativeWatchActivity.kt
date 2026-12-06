package com.menglimi.xingyuan

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 一起看：全屏视频 + 可收起的玻璃控制层。
 *
 * 旧版把「返回 / 标题 / 打开视频」和「字幕 / 进度 / 输入框」做成两条常驻实色条，
 * 视频被挤在中间，横屏时还会被拉伸。这里改成：
 * - 视频真正铺满整屏；
 * - 顶部浮岛与底部控制坞叠在画面上，播放时自动淡出，点屏幕再回来；
 * - Bot 的话以字幕卡形式浮在视频下方，不常驻、不挡画面；
 * - 没有视频时给一个明确的空状态，而不是一块黑屏。
 */
@OptIn(UnstableApi::class)
class NativeWatchActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    private lateinit var roomUrl: String
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView

    private lateinit var titleText: TextView
    private lateinit var statusText: TextView
    private lateinit var captionText: TextView
    private lateinit var captionCard: FrameLayout
    private lateinit var progressText: TextView
    private lateinit var durationText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var playButton: ImageButton
    private lateinit var messageInput: EditText
    private lateinit var openMediaButton: Button
    private lateinit var fullscreenChip: TextView
    private lateinit var topBar: FrameLayout
    private lateinit var topBarRow: LinearLayout
    private lateinit var bottomPanel: FrameLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var seekRow: LinearLayout
    private lateinit var messageRow: LinearLayout
    private lateinit var emptyState: View
    private lateinit var loading: ProgressBar
    private lateinit var contentRoot: FrameLayout

    private var chromeVisible = true
    private var mediaReady = false
    private var seekDragging = false
    private var immersive = false
    /** 软键盘顶起高度：控制坞要同时避开键盘与“收起”位移动画。 */
    private var keyboardInset = 0

    private var socket: WebSocket? = null
    private var resumeToken = ""
    private var connected = false
    private var userLeaving = false
    private var reconnectAttempt = 0
    private var reconnectScheduled = false
    private var currentTitle = ""
    private var currentSource = ""
    private var applyingRemoteState = false
    private var lastStateSentAt = 0L
    private var playerFile: File? = null
    private var audioPlayer: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val chromeHideTask = Runnable {
        val typing = ::messageInput.isInitialized && messageInput.hasFocus()
        if (::player.isInitialized && player.isPlaying && !typing) setChromeVisible(false)
    }

    private val captionHideTask = Runnable {
        if (!::captionCard.isInitialized) return@Runnable
        captionCard.animate().alpha(0f).setDuration(Design.DURATION_NORMAL_MS)
            .withEndAction { if (::captionCard.isInitialized) captionCard.visibility = View.GONE }
            .start()
    }

    private val heartbeatTask = object : Runnable {
        override fun run() {
            if (connected) {
                send(JSONObject().put("type", "ping"))
                sendPlayerState("")
            }
            handler.postDelayed(this, 30_000L)
        }
    }

    private val progressTask = object : Runnable {
        override fun run() {
            if (::player.isInitialized) {
                updateProgressUi()
            }
            handler.postDelayed(this, 500L)
        }
    }

    private val reconnectTask = Runnable {
        reconnectScheduled = false
        if (!isFinishing && !isDestroyed && !userLeaving) connect()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { initialize() }.onFailure { error ->
            showActivityFailure("一起看", error, ::initialize)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::player.isInitialized) updateChromeForPlayback()
    }

    private fun initialize() {
        roomUrl = NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
            intent.getStringExtra("room_url").orEmpty(),
            GatewayClient(this).baseUrl,
        )
        enableGlassEdgeToEdge(window)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player = ExoPlayer.Builder(this).build()
        val content = buildContent()
        setContentView(content)
        applyPendingFadeIn(content)
        applyWatchInsets(content)
        applyWatchLayout(resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!applyingRemoteState) sendPlayerState(if (isPlaying) "play" else "pause")
                updatePlaybackChrome()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (!applyingRemoteState && reason == Player.DISCONTINUITY_REASON_SEEK) sendPlayerState("seeked")
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> if (mediaReady) setLoading(true)
                    Player.STATE_READY -> {
                        setLoading(false)
                        updateProgressUi()
                    }
                    Player.STATE_ENDED -> {
                        sendPlayerState("ended")
                        updatePlaybackChrome()
                        setChromeVisible(true)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                setLoading(false)
                setStatus("视频加载失败")
                setSubtitle(error.message ?: "媒体源暂时不可用")
                showChrome()
            }
        })
        connect()
        handler.post(progressTask)
    }

    private fun buildContent(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        contentRoot = root

        playerView = PlayerView(this).apply {
            player = this@NativeWatchActivity.player
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            contentDescription = "一起看视频播放器"
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        // 点画面收起/唤回控制层。单独一层，避免依赖 PlayerView 的触摸分发。
        root.addView(View(this).apply {
            isClickable = true
            setOnClickListener { toggleChrome() }
        }, FrameLayout.LayoutParams(-1, -1))

        loading = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(tokens.accent.strong)
            visibility = View.GONE
        }
        root.addView(
            loading,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER),
        )

        emptyState = buildEmptyState()
        root.addView(emptyState, FrameLayout.LayoutParams(-1, -1))

        captionCard = MaxWidthFrameLayout(this, 960).apply {
            visibility = View.GONE
        }
        captionText = TextView(this).apply {
            glassText(14f, tokens.text.primary)
            maxLines = 3
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.24f)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GlassSurface(this@NativeWatchActivity).apply {
                configure(Design.RADIUS_CARD_DP, ThemeSettings.strongSurfaceTint(this@NativeWatchActivity))
            }
        }
        captionCard.addView(captionText, FrameLayout.LayoutParams(-1, -2))
        root.addView(
            captionCard,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            },
        )

        topBar = MaxWidthFrameLayout(this, 960).apply {
            addView(buildTopBar(), FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(
            topBar,
            FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            },
        )

        bottomPanel = MaxWidthFrameLayout(this, 960).apply {
            addView(buildBottomBar(), FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(
            bottomPanel,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
                bottomMargin = dp(10)
            },
        )
        // 字幕卡跟着控制坞的实际顶边定位：面板高度会随字体、横竖屏和 insets 变化，
        // 写死 150dp 会在某些设备上贴住面板，甚至被面板盖住一截。
        bottomPanel.addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ ->
            if (!::captionCard.isInitialized) return@addOnLayoutChangeListener
            val params = captionCard.layoutParams as? FrameLayout.LayoutParams
                ?: return@addOnLayoutChangeListener
            val margin = (root.height - top).coerceAtLeast(0) + dp(16)
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin
                captionCard.layoutParams = params
            }
        }
        return root
    }

    /** 顶部浮岛：返回、片名/状态、打开视频、全屏。 */
    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GlassSurface(this@NativeWatchActivity).apply {
                configure(Design.RADIUS_ISLAND_DP - 6, ThemeSettings.strongSurfaceTint(this@NativeWatchActivity))
            }
        }
        val back = iconButton(this, R.drawable.ic_arrow_back, "返回房间") {
            userLeaving = true
            finish()
        }
        bar.addView(back, LinearLayout.LayoutParams(dp(42), dp(42)))

        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleText = TextView(this).apply {
            text = "一起看"
            glassText(14.5f, tokens.text.primary, true)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        statusText = TextView(this).apply {
            text = "正在连接房间"
            glassText(10.5f, tokens.text.tertiary)
            maxLines = 1
        }
        heading.addView(titleText)
        heading.addView(statusText)
        bar.addView(heading, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(10)
            marginEnd = dp(8)
        })

        openMediaButton = secondaryButton(this, "打开视频") { showMediaDialog() }.apply {
            textSize = 12f
            isEnabled = false
        }
        bar.addView(openMediaButton, LinearLayout.LayoutParams(dp(86), dp(40)))

        fullscreenChip = TextView(this).apply {
            text = "全屏"
            glassText(11f, tokens.text.secondary, true)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(withAlpha(tokens.glass.strokeRgb, 28))
                setStroke(dp(1), withAlpha(tokens.glass.strokeRgb, 60))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { toggleImmersive() }
        }
        bar.addView(fullscreenChip, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(6) })
        topBarRow = bar
        return bar
    }

    /** 底部控制坞：播放/暂停、进度、跳转、输入。 */
    private fun buildBottomBar(): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GlassSurface(this@NativeWatchActivity).apply {
                configure(Design.RADIUS_SHEET_DP, ThemeSettings.strongSurfaceTint(this@NativeWatchActivity))
            }
        }
        bottomBar = panel
        val seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        playButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_media_play)
            setColorFilter(tokens.text.primary)
            background = null
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "播放"
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { togglePlayback() }
        }
        seekRow.addView(playButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        progressText = TextView(this).apply {
            text = "00:00"
            glassText(10.5f, tokens.text.tertiary)
            gravity = Gravity.CENTER
            minWidth = dp(44)
        }
        seekRow.addView(progressText, LinearLayout.LayoutParams(-2, -2))
        seekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(tokens.accent.strong)
            thumbTintList = ColorStateList.valueOf(tokens.accent.strong)
            progressBackgroundTintList = ColorStateList.valueOf(withAlpha(tokens.text.secondary, 70))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val duration = player.duration.coerceAtLeast(0L)
                    if (duration > 0) {
                        progressText.text = NativeWatchProtocol.formatClock(duration * progress / 1000L)
                    }
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {
                    seekDragging = true
                    showChrome(autoHide = false)
                }

                override fun onStopTrackingTouch(bar: SeekBar?) {
                    seekDragging = false
                    val duration = player.duration.coerceAtLeast(0L)
                    if (duration > 0) {
                        player.seekTo(duration * (bar?.progress ?: 0) / 1000L)
                    }
                    updateProgressUi()
                    showChrome()
                }
            })
        }
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        })
        durationText = TextView(this).apply {
            text = "00:00"
            glassText(10.5f, tokens.text.tertiary)
            gravity = Gravity.CENTER
            minWidth = dp(44)
        }
        seekRow.addView(durationText, LinearLayout.LayoutParams(-2, -2))
        this.seekRow = seekRow
        panel.addView(seekRow, LinearLayout.LayoutParams(-1, -2))

        val messageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        this.messageRow = messageRow
        messageInput = glassEditText(this, "和 Bot 说点什么")
        messageInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) showChrome(autoHide = false)
        }
        messageInput.setOnClickListener { showChrome(autoHide = false) }
        messageRow.addView(messageInput, LinearLayout.LayoutParams(0, dp(44), 1f))
        messageRow.addView(primaryButton(this, "发送") { sendText() }, LinearLayout.LayoutParams(dp(72), dp(44)).apply {
            marginStart = dp(8)
        })
        panel.addView(messageRow, LinearLayout.LayoutParams(-1, -2))
        return panel
    }

    private fun buildEmptyState(): View {
        val wrapper = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
            background = GlassSurface(this@NativeWatchActivity).apply {
                configure(Design.RADIUS_CARD_DP, ThemeSettings.strongSurfaceTint(this@NativeWatchActivity))
            }
        }
        card.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_action_watch)
            setColorFilter(tokens.accent.strong)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }, LinearLayout.LayoutParams(dp(46), dp(46)))
        card.addView(TextView(this).apply {
            text = "还没有视频"
            glassText(17f, tokens.text.primary, true)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(4))
        }, LinearLayout.LayoutParams(-1, -2))
        card.addView(TextView(this).apply {
            text = "打开 B 站链接、视频直链或本地文件，\nBot 会和你同步播放进度。"
            glassText(12f, tokens.text.secondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }, LinearLayout.LayoutParams(-1, -2))
        card.addView(primaryButton(this, "打开视频") { showMediaDialog() }, LinearLayout.LayoutParams(-1, dp(46)).apply {
            topMargin = dp(16)
        })
        wrapper.addView(card, FrameLayout.LayoutParams(dp(282), -2, Gravity.CENTER))
        return wrapper
    }

    /** 顶部/底部浮岛的 insets：视频仍然全屏出血，只给控件让位。 */
    private fun applyWatchInsets(root: View) {
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            val ime: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top
                bottom = bars.bottom
                ime = insets.getInsets(WindowInsets.Type.ime()).bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                ime = insets.systemWindowInsetBottom
            }
            topBar.setPadding(0, top, 0, 0)
            bottomPanel.setPadding(0, 0, 0, bottom)
            val keyboard = (ime - bottom).coerceAtLeast(0)
            keyboardInset = keyboard
            bottomPanel.translationY = -keyboard.toFloat() + if (chromeVisible) 0f else bottomPanel.height.toFloat()
            if (keyboard > 0) {
                captionCard.visibility = View.GONE
                showChrome(autoHide = false)
            }
            insets
        }
        root.requestApplyInsets()
    }

    /**
     * 横屏时把“进度条 + 输入框”合并成一行，底部控制坞只占约 56dp，
     * 把纵向空间还给视频；竖屏保持两行。
     */
    private fun applyWatchLayout(landscape: Boolean) {
        if (!::bottomBar.isInitialized || !::seekRow.isInitialized || !::messageRow.isInitialized) return
        bottomBar.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        bottomBar.gravity = if (landscape) Gravity.CENTER_VERTICAL else Gravity.NO_GRAVITY
        bottomBar.setPadding(
            dp(if (landscape) 12 else 14),
            dp(if (landscape) 6 else 10),
            dp(if (landscape) 12 else 14),
            dp(if (landscape) 6 else 10),
        )
        if (::topBarRow.isInitialized) {
            topBarRow.setPadding(
                dp(if (landscape) 6 else 8),
                dp(if (landscape) 6 else 8),
                dp(if (landscape) 6 else 8),
                dp(if (landscape) 6 else 8),
            )
        }
        if (landscape) {
            seekRow.layoutParams = LinearLayout.LayoutParams(0, -2, 1.5f)
            messageRow.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginStart = dp(10)
            }
            messageRow.setPadding(0, 0, 0, 0)
        } else {
            seekRow.layoutParams = LinearLayout.LayoutParams(-1, -2)
            messageRow.layoutParams = LinearLayout.LayoutParams(-1, -2)
            messageRow.setPadding(0, dp(6), 0, 0)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyWatchLayout(newConfig.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        if (::contentRoot.isInitialized) contentRoot.requestApplyInsets()
        showChrome()
    }

    // ------------------------------------------------------------------ 播放控制

    private fun togglePlayback() {
        if (!mediaReady) {
            showMediaDialog()
            return
        }
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.play()
        }
        updatePlaybackChrome()
        showChrome()
    }

    private fun updatePlaybackChrome() {
        if (!::playButton.isInitialized) return
        val playing = ::player.isInitialized && player.isPlaying
        playButton.setImageResource(if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play)
        playButton.contentDescription = if (playing) "暂停" else "播放"
        openMediaButton.isEnabled = connected
        if (playing) scheduleChromeHide() else setChromeVisible(true)
    }

    private fun updateProgressUi() {
        if (!::seekBar.isInitialized || !::player.isInitialized) return
        val duration = player.duration.coerceAtLeast(0L)
        val position = player.currentPosition.coerceAtLeast(0L)
        if (!seekDragging && duration > 0) {
            seekBar.progress = (position * 1000L / duration).toInt().coerceIn(0, 1000)
            progressText.text = NativeWatchProtocol.formatClock(position)
        }
        durationText.text = NativeWatchProtocol.formatClock(duration)
        if (player.isPlaying && System.currentTimeMillis() - lastStateSentAt >= 15_000L) sendPlayerState("")
    }

    private fun showChrome(autoHide: Boolean = true) {
        setChromeVisible(true)
        if (autoHide && ::player.isInitialized && player.isPlaying) scheduleChromeHide()
    }

    private fun scheduleChromeHide() {
        handler.removeCallbacks(chromeHideTask)
        handler.postDelayed(chromeHideTask, CHROME_HIDE_DELAY_MS)
    }

    private fun toggleChrome() {
        if (chromeVisible) {
            setChromeVisible(false)
        } else {
            showChrome()
        }
    }

    private fun setChromeVisible(visible: Boolean, animate: Boolean = true) {
        if (!::topBar.isInitialized || !::bottomPanel.isInitialized) return
        if (chromeVisible == visible && animate) return
        chromeVisible = visible
        handler.removeCallbacks(chromeHideTask)
        val offsetTop = if (visible) 0f else -topBar.height.toFloat()
        val baseBottom = -keyboardInset.toFloat()
        val offsetBottom = if (visible) baseBottom else baseBottom + bottomPanel.height
        val duration = if (animate && !Design.isReducedMotion(this)) Design.DURATION_NORMAL_MS else 0L
        topBar.animate().cancel()
        bottomPanel.animate().cancel()
        topBar.animate()
            .translationY(offsetTop)
            .alpha(if (visible) 1f else 0f)
            .setDuration(duration)
            .start()
        bottomPanel.animate()
            .translationY(offsetBottom)
            .alpha(if (visible) 1f else 0f)
            .setDuration(duration)
            .start()
        if (visible) {
            if (player.isPlaying) scheduleChromeHide()
        } else {
            captionCard.animate().alpha(1f).setDuration(Design.DURATION_FAST_MS).start()
        }
    }

    private fun updateChromeForPlayback() {
        if (player.isPlaying) scheduleChromeHide() else setChromeVisible(true, animate = false)
    }

    private fun setLoading(visible: Boolean) {
        if (!::loading.isInitialized) return
        loading.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun toggleImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController ?: return
            if (immersive) {
                controller.show(WindowInsetsController.BEHAVIOR_DEFAULT)
            } else {
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            run {
                if (immersive) {
                    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
                } else {
                    window.decorView.systemUiVisibility =
                        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                }
            }
        }
        immersive = !immersive
        fullscreenChip.text = if (immersive) "退出全屏" else "全屏"
        showChrome()
    }

    // ------------------------------------------------------------------ 文案

    /** 状态与字幕文案变化时做轻量淡换。 */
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

    private fun setStatus(value: String) = swapTextAnimated(statusText, value)

    /** Bot 的话浮在画面下方；6 秒后自动淡出，避免长期挡住视频。 */
    private fun setSubtitle(value: String) {
        if (value.isBlank()) return
        if (!::captionCard.isInitialized) return
        handler.removeCallbacks(captionHideTask)
        val appeared = captionCard.visibility == View.VISIBLE && captionCard.alpha > 0.9f
        captionText.text = value
        captionCard.visibility = View.VISIBLE
        if (!appeared) {
            captionCard.animate().cancel()
            captionCard.alpha = 0f
            captionCard.animate().alpha(1f).setDuration(Design.DURATION_NORMAL_MS).start()
        }
        handler.postDelayed(captionHideTask, CAPTION_HOLD_MS)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    // ------------------------------------------------------------------ 房间连接

    private fun connect() {
        if (userLeaving || isFinishing || isDestroyed) return
        reconnectScheduled = false
        val endpoint = NativeCallActivity.nativeEndpoint(roomUrl, resumeToken)
        if (endpoint == null) {
            showError("房间凭证无效，请返回后重新创建")
            return
        }
        setStatus(if (resumeToken.isBlank()) "正在连接房间" else "正在恢复房间")
        socket = client.newWebSocket(
            Request.Builder().url(endpoint.websocketUrl).header("Origin", endpoint.origin)
                .header("X-Together-Native-Client", "android-watch-v1").build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching { JSONObject(text) }.getOrNull()?.let { payload ->
                        runOnUiThread { handleMessage(payload) }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    runOnUiThread {
                        connected = false
                        updatePlaybackChrome()
                        scheduleReconnect(t.message ?: "网络连接中断")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    runOnUiThread {
                        connected = false
                        updatePlaybackChrome()
                        scheduleReconnect(reason.ifBlank { "房间连接已关闭" })
                    }
                }
            },
        )
    }

    private fun handleMessage(message: JSONObject) {
        when (message.optString("type")) {
            "ready" -> {
                connected = true
                reconnectAttempt = 0
                reconnectScheduled = false
                handler.removeCallbacks(reconnectTask)
                resumeToken = message.optString("resume_token")
                setStatus(if (message.optBoolean("resumed", false)) "房间已恢复" else "已连接")
                openMediaButton.isEnabled = true
                handler.removeCallbacks(heartbeatTask)
                handler.postDelayed(heartbeatTask, 30_000L)
            }
            "media_resolving" -> {
                setStatus("正在解析视频")
                setSubtitle(message.optString("message", "正在准备媒体"))
                setLoading(true)
            }
            "media_ready" -> loadMedia(message)
            "media_error" -> {
                setLoading(false)
                showError(message.optString("message", "视频解析失败"))
            }
            "bot_delta" -> setSubtitle(message.optString("text"))
            "bot_text" -> setSubtitle(NativeCallActivity.sanitizeDisplayText(message.optString("text")))
            "audio" -> playAudio(message)
            "tts_fallback" -> setSubtitle(
                NativeCallActivity.sanitizeDisplayText(
                    message.optString("display_text").ifBlank { message.optString("text") },
                ),
            )
            "status" -> setStatus(message.optString("text", "一起看"))
            "notice" -> toast(message.optString("message", "房间状态已更新"))
            "error" -> showError(message.optString("message", "房间处理失败"))
        }
    }

    private fun loadMedia(message: JSONObject) {
        val videoUrl = NativeWatchProtocol.resolveRoomUrl(roomUrl, message.optString("url"))
        if (videoUrl == null) {
            showError("媒体地址不符合安全要求")
            return
        }
        val audioUrl = message.optString("audio_url").takeIf { it.isNotBlank() }
            ?.let { NativeWatchProtocol.resolveRoomUrl(roomUrl, it) }
        currentTitle = message.optString("title", "视频")
        currentSource = videoUrl
        titleText.text = currentTitle
        setStatus(message.optString("quality_label").ifBlank { "视频已就绪" })
        mediaReady = true
        emptyState.visibility = View.GONE
        setLoading(true)
        val factory = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(this))
        val videoSource = factory.createMediaSource(MediaItem.fromUri(videoUrl))
        val mediaSource = if (audioUrl != null) {
            MergingMediaSource(videoSource, factory.createMediaSource(MediaItem.fromUri(audioUrl)))
        } else {
            videoSource
        }
        applyingRemoteState = true
        player.setMediaSource(mediaSource)
        player.prepare()
        val resumeTime = (message.optDouble("resume_time", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
        if (resumeTime > 0L) player.seekTo(resumeTime)
        applyingRemoteState = false
        sendPlayerState("loaded")
        showChrome()
    }

    private fun showMediaDialog() {
        val input = glassEditText(this, "B 站链接或可播放的 HTTPS/HTTP 视频地址")
        val sheet = GlassSheet(this)
        sheet.title("打开视频")
            .content(input)
            .neutralButton("本地文件") {
                openLocalVideo()
                sheet.requestDismiss()
            }
            .negativeButton("取消") { }
            .positiveButton("解析并打开") {
                val url = input.text.toString().trim()
                val validation = NetworkEndpointPolicy.validateRoomUrl(
                    url,
                    "watch",
                    BuildConfig.PRIVATE_CLEARTEXT_ENABLED,
                )
                if (!validation.valid) {
                    toast(validation.message)
                } else if (isBilibiliPageUrl(validation.normalizedUrl)) {
                    send(JSONObject().put("type", "resolve_media").put("url", url))
                    setStatus("正在解析视频")
                    setLoading(true)
                    sheet.requestDismiss()
                } else {
                    val title = runCatching {
                        java.net.URI(validation.normalizedUrl).path.substringAfterLast('/').ifBlank { "网络视频" }
                    }.getOrDefault("网络视频")
                    loadMedia(JSONObject().put("url", validation.normalizedUrl).put("title", title))
                    sheet.requestDismiss()
                }
            }
        sheet.show()
    }

    private fun openLocalVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        runCatching { startActivityForResult(intent, REQUEST_LOCAL_VIDEO) }
            .onFailure { toast("当前设备没有可用的文件选择器") }
    }

    @Deprecated("Android compatibility callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_LOCAL_VIDEO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        currentTitle = queryDisplayName(uri) ?: "本地视频"
        currentSource = "local:${uri.toString().takeLast(80)}"
        titleText.text = currentTitle
        setStatus("本地视频 · 原文件不会上传")
        mediaReady = true
        emptyState.visibility = View.GONE
        setLoading(true)
        applyingRemoteState = true
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        applyingRemoteState = false
        sendPlayerState("loaded")
        showChrome()
    }

    private fun queryDisplayName(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.trim()?.take(120) else null
            }
    }.getOrNull()

    private fun isBilibiliPageUrl(value: String): Boolean = runCatching {
        val host = java.net.URI(value).host.orEmpty().lowercase().trimEnd('.')
        host == "bilibili.com" || host.endsWith(".bilibili.com") || host == "b23.tv" || host.endsWith(".b23.tv")
    }.getOrDefault(false)

    private fun sendText() {
        val text = messageInput.text.toString().trim()
        if (text.isBlank() || !connected) return
        messageInput.setText("")
        send(JSONObject().put("type", "user_text").put("text", text).put("source", "android_native").put("state", playerState()))
        showChrome()
    }

    private fun playerState(): JSONObject = JSONObject()
        .put("title", currentTitle)
        .put("source", currentSource)
        .put("current_time", player.currentPosition.coerceAtLeast(0L) / 1000.0)
        .put("duration", player.duration.coerceAtLeast(0L) / 1000.0)
        .put("paused", !player.isPlaying)
        .put("playback_rate", player.playbackParameters.speed.toDouble())

    private fun sendPlayerState(event: String) {
        if (!connected || currentSource.isBlank()) return
        lastStateSentAt = System.currentTimeMillis()
        send(JSONObject().put("type", "player_state").put("state", playerState()).put("event", event))
    }

    private fun playAudio(message: JSONObject) {
        val bytes = runCatching { Base64.decode(message.optString("data"), Base64.DEFAULT) }.getOrNull() ?: return
        stopAudio()
        val target = File(cacheDir, "watch-reply-${System.currentTimeMillis()}.audio")
        runCatching { target.writeBytes(bytes) }.onFailure { return }
        audioPlayer = runCatching {
            MediaPlayer().apply {
                setDataSource(target.absolutePath)
                setOnCompletionListener { stopAudio() }
                setOnErrorListener { _, _, _ -> stopAudio(); true }
                prepare()
                start()
            }
        }.getOrElse {
            target.delete()
            return
        }
        playerFile = target
        setSubtitle(NativeCallActivity.sanitizeDisplayText(
            message.optString("display_text").ifBlank { message.optString("text") },
        ))
    }

    private fun stopAudio() {
        runCatching { audioPlayer?.stop() }
        audioPlayer?.release()
        audioPlayer = null
        playerFile?.delete()
        playerFile = null
    }

    private fun scheduleReconnect(reason: String) {
        if (reconnectScheduled || userLeaving || isFinishing || isDestroyed) return
        socket?.cancel()
        socket = null
        if (!CallReconnectPolicy.canRetry(reconnectAttempt, resumeToken.isNotBlank(), userLeaving)) {
            showError(if (resumeToken.isBlank()) reason else "房间恢复失败，请返回后重新进入")
            return
        }
        val delay = CallReconnectPolicy.delayMillis(reconnectAttempt++)
        reconnectScheduled = true
        setStatus("连接中断 · ${delay / 1000} 秒后恢复")
        handler.postDelayed(reconnectTask, delay)
    }

    private fun send(payload: JSONObject): Boolean = socket?.send(payload.toString()) == true

    private fun showError(message: String) {
        statusText.text = message
        toast(message)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        userLeaving = true
        handler.removeCallbacksAndMessages(null)
        if (connected) sendPlayerState("pause")
        socket?.close(1000, "用户离开一起看")
        socket = null
        stopAudio()
        if (::player.isInitialized) player.release()
        client.dispatcher.executorService.shutdown()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_LOCAL_VIDEO = 731
        private const val CHROME_HIDE_DELAY_MS = 3_500L
        private const val CAPTION_HOLD_MS = 6_000L
    }
}
