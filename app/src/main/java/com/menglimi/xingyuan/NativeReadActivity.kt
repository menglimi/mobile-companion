package com.menglimi.xingyuan

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * 一起读：手机陪伴终端的小说阅读页。
 *
 * 与通话页共用 DualPagePager，左滑进入「一起聊」历史；
 * 正文、控件浮岛、设置面板、书架抽屉、划词浮层都走同一套
 * 语义色 token，因此深色与浅色主题共用这份布局。
 */
class NativeReadActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    private val progressScale = 1000

    // 阅读内容
    private var book: Book? = null
    private var chapter: Chapter? = null
    private var chapters: List<ChapterMeta> = emptyList()
    private var books: List<BookMeta> = emptyList()
    private var messages: MutableList<ChatMessage> = mutableListOf()
    private var spoilerGuard = true
    private var currentPage = 128
    private var totalPages = 412
    private var paragraphCursor = 0
    private var chapterIndex = 6
    private var pendingProgressParagraph = -1
    private var navigationSequence = 0
    private var progressSequence = 0
    private var readAloud = false

    // 视图
    private lateinit var root: FrameLayout
    private lateinit var pager: DualPagePager
    private lateinit var basePage: FrameLayout
    private lateinit var historyPage: LinearLayout
    private lateinit var pageDotBase: View
    private lateinit var pageDotHistory: View
    private lateinit var readerScroll: ScrollView
    private lateinit var readerColumn: LinearLayout
    private lateinit var chapterTitleText: TextView
    private lateinit var chapterIndexText: TextView
    private lateinit var progressText: TextView
    private lateinit var coReadText: TextView
    private var coReadTitle: TextView? = null
    private var coReadAvatar: ImageView? = null
    private lateinit var topChrome: LinearLayout
    private lateinit var bottomChrome: LinearLayout
    private lateinit var progressSeek: SeekBar
    private lateinit var selectionQuestionBar: LinearLayout
    private lateinit var selectionQuestionInput: EditText
    private lateinit var chatHint: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var historyScroll: ScrollView
    private lateinit var historyCountText: TextView
    private lateinit var messageInput: EditText
    private lateinit var overlayHost: FrameLayout
    private var chromeVisible = false
    private var selectedParagraph: TextView? = null
    private var selectedIndex = -1

    // 网络
    private lateinit var roomUrl: String
    private var socket: WebSocket? = null
    private var connected = false
    private var userLeaving = false
    private var reconnectAttempt = 0
    private var reconnectScheduled = false
    private var botBuffer = StringBuilder()
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val heartbeatTask = object : Runnable {
        override fun run() {
            if (connected) send(JSONObject().put("type", "ping"))
            handler.postDelayed(this, 30_000L)
        }
    }

    private val reconnectTask = Runnable {
        reconnectScheduled = false
        if (!isFinishing && !isDestroyed && !userLeaving) connect()
    }

    // ------------------------------------------------------------------
    // 数据
    // ------------------------------------------------------------------

    private data class BookMeta(val id: String, val title: String, val author: String, val chapterCount: Int)
    private data class Book(val id: String, val title: String, val chapterCount: Int)
    private data class ChapterMeta(val index: Int, val title: String)
    private data class Chapter(val title: String, val paragraphs: List<String>)
    private data class ChatMessage(
        val fromBot: Boolean,
        val text: String,
        val pageRef: String = "",
        val actions: List<String> = emptyList(),
    )

    private data class Paper(
        val key: String,
        val label: String,
        val background: Int,
        val text: Int,
        val muted: Int,
    )

    private val papers = listOf(
        Paper("ink", "夜墨", Color.rgb(18, 25, 28), Color.rgb(226, 236, 238), Color.rgb(160, 180, 188)),
        Paper("rice", "宣纸", Color.rgb(247, 244, 236), Color.rgb(38, 34, 30), Color.rgb(120, 112, 102)),
        Paper("apricot", "暖杏", Color.rgb(245, 235, 220), Color.rgb(52, 40, 28), Color.rgb(130, 112, 94)),
        Paper("pine", "松绿", Color.rgb(237, 242, 234), Color.rgb(30, 44, 34), Color.rgb(108, 124, 110)),
    )

    private val fontScales = floatArrayOf(15f, 16.5f, 18f, 19.5f, 21f)
    private val lineSpacings = floatArrayOf(1.6f, 1.9f, 2.2f)
    private val fontFamilies = listOf("serif" to "宋体", "sans" to "黑体", "system" to "系统")

    // ------------------------------------------------------------------
    // 阅读设置（本地持久化，纸色与明暗主题联动）
    // ------------------------------------------------------------------

    private object ReaderSettings {
        private const val PREFS = "companion_reader"

        fun scale(context: Context): Int =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("font_scale", 2).coerceIn(0, 4)

        fun lineSpacing(context: Context): Int =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("line_spacing", 1).coerceIn(0, 2)

        fun fontFamily(context: Context): String =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("font_family", "serif") ?: "serif"

        /** 未手动选过纸色时跟随明暗：深色落夜墨，浅色落宣纸。 */
        fun paper(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val explicit = prefs.getString("paper", null)
            if (!explicit.isNullOrBlank()) return explicit
            return if (ThemeSettings.isLight(context)) "rice" else "ink"
        }

        fun autoScroll(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("auto_scroll", false)

        fun eyeCare(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("eye_care", false)

        fun volumeKeys(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("volume_keys", true)

        fun save(context: Context, key: String, value: Any) {
            val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            when (value) {
                is Int -> editor.putInt(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
            }
            editor.apply()
        }
    }

    private fun currentPaper(): Paper {
        val key = ReaderSettings.paper(this)
        return papers.firstOrNull { it.key == key } ?: papers[0]
    }

    // ------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { initialize() }.onFailure { error ->
            showActivityFailure("一起读", error, ::initialize)
        }
    }

    private fun initialize() {
        roomUrl = NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
            intent.getStringExtra("room_url").orEmpty(),
            GatewayClient(this).baseUrl,
        )
        enableGlassEdgeToEdge(window)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = buildContent()
        applyGlassSystemInsets(root)
        setContentView(root)
        applyPendingFadeIn(root)
        connect()
    }

    override fun onResume() {
        super.onResume()
        // 从设置页返回时，称呼与头像可能刚被改过
        coReadTitle?.text = "${companionName()}正陪你读这一章"
        coReadAvatar?.bindCompanionAvatar(this)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { socket?.cancel() }
        socket = null
        super.onDestroy()
    }

    override fun onBackPressed() {
        when {
            ::overlayHost.isInitialized && overlayHost.childCount > 0 -> dismissOverlay()
            ::pager.isInitialized && pager.isHistoryShown -> showBasePage()
            else -> {
                userLeaving = true
                super.onBackPressed()
                @Suppress("DEPRECATION")
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }
    }

    // ------------------------------------------------------------------
    // 布局骨架
    // ------------------------------------------------------------------

    private fun buildContent(): FrameLayout = FrameLayout(this).apply {
        background = GlassBackgroundDrawable(this@NativeReadActivity)

        pager = DualPagePager(this@NativeReadActivity).apply {
            onPageSettled = { index -> updatePageDots(index == 1) }
        }
        addView(pager, FrameLayout.LayoutParams(-1, -1))

        basePage = FrameLayout(this@NativeReadActivity)
        pager.addView(basePage, FrameLayout.LayoutParams(-1, -1))
        pager.basePage = basePage
        buildReaderPage(basePage)

        historyPage = LinearLayout(this@NativeReadActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_SHEET_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        pager.addView(historyPage, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(12), dp(12), dp(12), dp(12))
        })
        pager.historyPage = historyPage
        buildHistoryPage(historyPage)

        val dotsRow = LinearLayout(this@NativeReadActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        pageDotBase = View(this@NativeReadActivity).apply { background = dotDrawable(true) }
        pageDotHistory = View(this@NativeReadActivity).apply { background = dotDrawable(false) }
        dotsRow.addView(pageDotBase, LinearLayout.LayoutParams(dp(18), dp(6)))
        dotsRow.addView(pageDotHistory, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(5) })
        addView(dotsRow, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(64)
        })

        overlayHost = FrameLayout(this@NativeReadActivity).apply { visibility = View.GONE }
        addView(overlayHost, FrameLayout.LayoutParams(-1, -1))
    }

    private fun dotDrawable(active: Boolean): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(3).toFloat()
        setColor(if (active) tokens.accent.base else tokens.text.tertiary)
    }

    private fun updatePageDots(historyActive: Boolean) {
        if (!::pageDotBase.isInitialized || !::pageDotHistory.isInitialized) return
        pageDotBase.background = dotDrawable(!historyActive)
        pageDotHistory.background = dotDrawable(historyActive)
        val active = if (historyActive) pageDotHistory else pageDotBase
        val idle = if (historyActive) pageDotBase else pageDotHistory
        if (Design.isReducedMotion(this)) {
            active.layoutParams.width = dp(18)
            idle.layoutParams.width = dp(6)
            return
        }
        val animator = android.animation.ValueAnimator.ofInt(dp(6), dp(18))
        animator.duration = Design.DURATION_FAST_MS
        animator.addUpdateListener { animation ->
            val value = animation.animatedValue as Int
            active.layoutParams.width = value
            idle.layoutParams.width = dp(24) - value
            (pageDotBase.parent as? View)?.requestLayout()
        }
        animator.start()
    }

    private fun showHistoryPage() {
        if (!::pager.isInitialized) return
        pager.setTarget(1f)
    }

    private fun showBasePage() {
        if (!::pager.isInitialized) return
        pager.setTarget(0f)
    }

    // ------------------------------------------------------------------
    // 阅读页
    // ------------------------------------------------------------------

    private fun buildReaderPage(host: FrameLayout) {
        val paper = currentPaper()

        readerScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setBackgroundColor(paper.background)
        }
        readerColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(84), dp(24), dp(180))
        }
        readerScroll.addView(readerColumn, FrameLayout.LayoutParams(-1, -2))
        host.addView(readerScroll, FrameLayout.LayoutParams(-1, -1))

        chapterIndexText = TextView(this).apply {
            text = "第七章"
            setTextColor(paper.muted)
            textSize = 12.5f
            letterSpacing = 0.08f
        }
        readerColumn.addView(chapterIndexText)
        chapterTitleText = TextView(this).apply {
            text = "雨落长街"
            setTextColor(paper.text)
            textSize = 21f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(18))
        }
        readerColumn.addView(chapterTitleText)

        readerScroll.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0f
            private var startY = 0f
            private var lastY = 0f
            private var edgePullDistance = 0f
            private var edgePullTriggered = false
            private var tapped = false

            override fun onTouch(view: View, event: android.view.MotionEvent): Boolean {
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        startX = event.x
                        startY = event.y
                        lastY = event.y
                        edgePullDistance = 0f
                        edgePullTriggered = false
                        tapped = true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (abs(event.x - startX) > dp(10) || abs(event.y - startY) > dp(10)) tapped = false
                        val delta = event.y - lastY
                        val childHeight = readerScroll.getChildAt(0)?.height ?: 0
                        val atTop = readerScroll.scrollY <= 0
                        val atBottom = readerScroll.scrollY + readerScroll.height >= childHeight - dp(2)
                        if ((atTop && delta > 0f) || (atBottom && delta < 0f)) {
                            edgePullDistance += abs(delta)
                            if (!edgePullTriggered && edgePullDistance >= dp(88)) {
                                edgePullTriggered = true
                                requestChapter(currentChapterIndex() + if (atBottom) 1 else -1)
                            }
                        } else if (abs(delta) > dp(4)) {
                            edgePullDistance = 0f
                        }
                        lastY = event.y
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        if (tapped) toggleChrome()
                        edgePullDistance = 0f
                    }
                }
                return false
            }
        })
        readerScroll.setOnScrollChangeListener { _, scrollY, _, _, _ ->
            if (::progressSeek.isInitialized && !progressSeek.isPressed) {
                val range = (readerScroll.getChildAt(0)?.height ?: 0) - readerScroll.height
                val count = chapter?.paragraphs?.size ?: 0
                if (range > 0 && count > 0) {
                    paragraphCursor = ((scrollY.toFloat() / range) * (count - 1)).toInt()
                    updateProgress(sendRemote = false)
                }
            }
        }

        renderChapter(sampleParagraphs())
        buildTopChrome(host)
        buildBottomChrome(host)
        buildChatHint(host)
        buildCoReadBar(host)
        buildSelectionQuestionBar(host)
    }

    private fun buildTopChrome(host: FrameLayout) {
        topChrome = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_ISLAND_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
            visibility = View.GONE
        }
        topChrome.addView(textAction("返回") {
            userLeaving = true
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        })
        val title = TextView(this).apply {
            text = book?.title ?: "长夜行舟"
            glassText(14.5f, tokens.text.primary, true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topChrome.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        topChrome.addView(textAction("目录") { showShelf() })
        topChrome.addView(textAction("设置") { showSettings() })
        host.addView(topChrome, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(12), dp(52), dp(12), 0)
        })
    }

    private fun buildBottomChrome(host: FrameLayout) {
        bottomChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_ISLAND_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
            visibility = View.GONE
        }
        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        progressRow.addView(TextView(this).apply {
            text = "进度"
            glassText(11.5f, tokens.text.secondary, true)
        })
        progressSeek = SeekBar(this).apply {
            max = progressScale
            contentDescription = "阅读进度"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onProgressChanged(seekBar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) updateProgressPreview(value)
                }
                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    jumpToProgress(seekBar.progress)
                }
            })
        }
        progressRow.addView(progressSeek, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        progressRow.addView(TextView(this).apply {
            text = "0%"
            glassText(11.5f, tokens.accent.strong, true)
            tag = "progress_label"
        }, LinearLayout.LayoutParams(dp(42), -2))
        bottomChrome.addView(progressRow)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionRow.addView(iconAction("上一章") { requestChapter(currentChapterIndex() - 1) })
        actionRow.addView(iconAction("亮度") { toast("亮度已交由系统调节") })
        actionRow.addView(iconAction("朗读") { toggleReadAloud() })
        actionRow.addView(iconAction("书签") { toggleBookmark() })
        actionRow.addView(iconAction("下一章") { requestChapter(currentChapterIndex() + 1) })
        bottomChrome.addView(actionRow)
        host.addView(bottomChrome, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })
    }

    private fun buildChatHint(host: FrameLayout) {
        chatHint = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(14), dp(9), dp(14))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_ISLAND_DP, tokens.glass.fillSubtle)
            }
            setOnClickListener { showHistoryPage() }
        }
        chatHint.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_call_chat)
            setColorFilter(tokens.accent.strong)
        }, LinearLayout.LayoutParams(dp(16), dp(16)))
        chatHint.addView(TextView(this).apply {
            text = "一\n起\n聊"
            glassText(10f, tokens.accent.strong, true)
            setLineSpacing(0f, 1.1f)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        host.addView(chatHint, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(6)
        })
    }

    private fun buildCoReadBar(host: FrameLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_CARD_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
        }
        coReadAvatar = ImageView(this).apply {
            bindCompanionAvatar(this@NativeReadActivity)
            contentDescription = "陪伴形象头像"
        }
        bar.addView(coReadAvatar!!, LinearLayout.LayoutParams(dp(28), dp(28)))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        coReadTitle = TextView(this).apply {
            text = "${companionName()}正陪你读这一章"
            glassText(13f, tokens.text.primary, true)
        }
        column.addView(coReadTitle!!)
        coReadText = TextView(this).apply {
            text = "已同步至 128 页 · 无剧透护栏已开启"
            glassText(11f, tokens.text.secondary)
        }
        column.addView(coReadText)
        bar.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        progressText = TextView(this).apply {
            text = "31%"
            glassText(13f, tokens.accent.strong, true)
        }
        bar.addView(progressText)
        host.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(84))
        })
    }

    private fun buildSelectionQuestionBar(host: FrameLayout) {
        selectionQuestionBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_CARD_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
            visibility = View.GONE
        }
        val selectedLabel = TextView(this).apply {
            tag = "selection_label"
            glassText(11f, tokens.accent.strong, true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        selectionQuestionBar.addView(selectedLabel)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selectionQuestionInput = glassEditText(this, "就这段问点什么")
        row.addView(selectionQuestionInput, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = "发送"
            glassText(13f, tokens.text.onAccent, true)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(Design.RADIUS_BUTTON_DP).toFloat()
                setColor(tokens.accent.base)
            }
            setOnClickListener {
                val selected = selectedParagraph?.text?.toString().orEmpty()
                sendQuestion(selectionQuestionInput.text.toString().trim(), selected)
                clearSelection()
            }
            pressScale(0.96f)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        row.addView(TextView(this).apply {
            text = "关闭"
            glassText(12f, tokens.text.secondary, true)
            setPadding(dp(10), dp(10), dp(4), dp(10))
            setOnClickListener { clearSelection() }
        })
        selectionQuestionBar.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        host.addView(selectionQuestionBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(12), 0, dp(12), dp(24))
        })
    }

    // ------------------------------------------------------------------
    // 历史页：一起聊
    // ------------------------------------------------------------------

    private fun buildHistoryPage(host: LinearLayout) {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(TextView(this).apply {
            text = "一起聊"
            glassText(17f, tokens.text.primary, true)
        })
        historyCountText = TextView(this).apply {
            text = "${messages.size} 条 · 右滑返回阅读"
            glassText(11f, tokens.text.secondary)
        }
        heading.addView(historyCountText)
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(textAction("返回") { showBasePage() })
        host.addView(header, LinearLayout.LayoutParams(-1, -2))

        // 无剧透护栏条
        host.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(8), dp(11), dp(8))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_BUTTON_DP, tokens.accent.soft)
            }
            addView(TextView(this@NativeReadActivity).apply {
                text = "无剧透"
                glassText(10.5f, tokens.accent.strong, true)
            })
            addView(TextView(this@NativeReadActivity).apply {
                text = "只聊你已经读到的 $currentPage 页"
                glassText(11.5f, tokens.text.secondary)
                setPadding(dp(8), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Switch(this@NativeReadActivity).apply {
                isChecked = spoilerGuard
                applyAccentTint()
                setOnCheckedChangeListener { _, checked ->
                    spoilerGuard = checked
                    updateCoReadText()
                }
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        historyScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        historyList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        historyScroll.addView(historyList, FrameLayout.LayoutParams(-1, -2))
        host.addView(historyScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        renderMessages()

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        messageInput = glassEditText(this, "问点什么，不剧透的那种")
        inputRow.addView(messageInput, LinearLayout.LayoutParams(0, -2, 1f))
        inputRow.addView(TextView(this).apply {
            text = "发送"
            glassText(13f, tokens.text.onAccent, true)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(Design.RADIUS_BUTTON_DP).toFloat()
                setColor(tokens.accent.base)
            }
            setOnClickListener { sendQuestion(messageInput.text.toString().trim(), "") }
            pressScale(0.96f)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        host.addView(inputRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun renderMessages() {
        historyList.removeAllViews()
        if (::historyCountText.isInitialized) {
            historyCountText.text = "${messages.size} 条 · 右滑返回阅读"
        }
        messages.forEach { message ->
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13), dp(10), dp(13), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(Design.RADIUS_CARD_DP).toFloat()
                    setColor(
                        if (message.fromBot) tokens.glass.fillSubtle
                        else withAlpha(tokens.accent.base, 36),
                    )
                }
            }
            if (message.pageRef.isNotBlank()) {
                bubble.addView(TextView(this).apply {
                    text = message.pageRef
                    glassText(10.5f, tokens.accent.strong, true)
                    setPadding(0, 0, 0, dp(5))
                })
            }
            bubble.addView(TextView(this).apply {
                this.text = message.text
                glassText(13.5f, tokens.text.primary)
                setLineSpacing(0f, 1.35f)
            })
            if (message.actions.isNotEmpty()) {
                val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                message.actions.forEach { label ->
                    actionRow.addView(TextView(this@NativeReadActivity).apply {
                        text = label
                        glassText(11.5f, tokens.accent.strong, true)
                        setPadding(0, dp(6), dp(16), 0)
                        setOnClickListener {
                            sendQuestion(
                                if (label == "展开说说") "就刚才这段，再展开讲讲" else "带我回到这一段",
                                "",
                            )
                        }
                    })
                }
                bubble.addView(actionRow)
            }
            val params = LinearLayout.LayoutParams(-1, -2).apply {
                val inset = dp(46)
                if (message.fromBot) marginEnd = inset else marginStart = inset
                bottomMargin = dp(9)
            }
            historyList.addView(bubble, params)
        }
        historyScroll.post { historyScroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ------------------------------------------------------------------
    // 正文渲染与交互
    // ------------------------------------------------------------------

    private fun renderChapter(paragraphs: List<String>) {
        val paper = currentPaper()
        val scale = fontScales[ReaderSettings.scale(this)]
        val spacing = lineSpacings[ReaderSettings.lineSpacing(this)]
        val face = when (ReaderSettings.fontFamily(this)) {
            "sans" -> Typeface.SANS_SERIF
            "system" -> Typeface.DEFAULT
            else -> Typeface.SERIF
        }
        // 保留章节头两行，只重建段落
        while (readerColumn.childCount > 2) readerColumn.removeViewAt(readerColumn.childCount - 1)
        paragraphs.forEachIndexed { index, text ->
            readerColumn.addView(TextView(this).apply {
                this.text = text
                setTextColor(paper.text)
                textSize = scale
                typeface = face
                setLineSpacing(0f, spacing)
                letterSpacing = 0.01f
                setPadding(0, 0, 0, dp(14))
                setOnLongClickListener {
                    showSelectionOverlay(this, index)
                    true
                }
            })
        }
        readerScroll.setBackgroundColor(
            if (ReaderSettings.eyeCare(this)) applyEyeCare(paper.background) else paper.background,
        )
        chapterIndexText.setTextColor(paper.muted)
        chapterTitleText.setTextColor(paper.text)
    }

    private fun applyEyeCare(color: Int): Int = Color.rgb(
        (Color.red(color) * 0.98f).toInt().coerceIn(0, 255),
        (Color.green(color) * 0.96f).toInt().coerceIn(0, 255),
        (Color.blue(color) * 0.90f).toInt().coerceIn(0, 255),
    )

    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        val reduced = Design.isReducedMotion(this)
        listOf(topChrome to -1, bottomChrome to 1).forEach { (view, direction) ->
            view.animate().cancel()
            if (chromeVisible) {
                view.visibility = View.VISIBLE
                view.alpha = 0f
                view.translationY = direction * dp(12).toFloat()
                view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(if (reduced) 0L else Design.DURATION_NORMAL_MS)
                    .setInterpolator(Design.EnterInterpolator)
                    .start()
            } else {
                view.animate()
                    .alpha(0f)
                    .translationY(direction * dp(12).toFloat())
                    .setDuration(if (reduced) 0L else Design.DURATION_FAST_MS)
                    .setInterpolator(Design.ExitInterpolator)
                    .withEndAction { view.visibility = View.GONE }
                    .start()
            }
        }
        chatHint.animate().cancel()
        chatHint.animate()
            .alpha(if (chromeVisible) 0f else 1f)
            .setDuration(if (reduced) 0L else Design.DURATION_FAST_MS)
            .start()
    }

    private fun toggleReadAloud() {
        readAloud = !readAloud
        toast(if (readAloud) "朗读已开始" else "朗读已暂停")
    }

    private fun toggleBookmark() {
        toast("已在这一页插上书签")
    }

    private fun updateCoReadText() {
        if (!::coReadText.isInitialized) return
        coReadText.text = if (spoilerGuard) {
            "已同步至 $currentPage 页 · 无剧透护栏已开启"
        } else {
            "已同步至 $currentPage 页 · 护栏已关闭，可能会剧透"
        }
    }

    private fun currentChapterIndex(): Int = chapterIndex

    private fun requestChapter(index: Int) {
        if (index < 0) {
            toast("已经是第一章了")
            return
        }
        val bookId = book?.id ?: run {
            toast("房间还没推送书库")
            return
        }
        navigationSequence += 1
        send(
            JSONObject()
                .put("type", "novel_chapter_request")
                .put("book_id", bookId)
                .put("chapter_index", index)
                .put("navigation_sequence", navigationSequence),
        )
    }

    private fun sendQuestion(text: String, selected: String) {
        if (text.isBlank()) return
        if (::messageInput.isInitialized) messageInput.setText("")
        messages.add(ChatMessage(fromBot = false, text = text))
        renderMessages()
        send(
            JSONObject()
                .put("type", "user_text")
                .put("text", text)
                .put("selected_text", selected)
                .put("source", "reader_input"),
        )
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    /** 陪伴形象的称呼，可在设置的「陪伴形象」里改。 */
    private fun companionName(): String = CompanionProfile.name(this)

    private fun textAction(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        glassText(13f, tokens.accent.strong, true)
        setPadding(dp(11), dp(7), dp(11), dp(7))
        setOnClickListener { onClick() }
        pressScale(0.96f)
    }

    private fun iconAction(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        glassText(11.5f, tokens.text.secondary)
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(8), dp(6), dp(8))
        setOnClickListener { onClick() }
        pressScale(0.96f)
        // 底部控件浮岛里五个入口等分宽度
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }

    /** 未连上房间时的占位正文，保证界面不是空的。 */
    private fun sampleParagraphs(): List<String> = listOf(
        "雨是从后半夜开始下的。他站在屋檐下，看着水面被打出一层细密的麻点，忽然想起很多年前也有人这样等过他。",
        "街对面的灯还亮着，昏黄的一团，照不穿这条巷子。他把伞往肩上挪了挪，听见远处有车碾过水洼的声音。",
        "「你还是来了。」身后有人说话，声音很轻，像是怕惊动什么。他没有回头，只是把手插进了口袋。",
        "有些话一旦说出口就收不回去，所以他选择沉默。雨声把沉默填得很满，反倒不显得尴尬。",
        "长街尽头传来更夫的梆子声，一下，两下，像在替谁数着剩下的时间。",
    )

    // ------------------------------------------------------------------
    // 网络
    // ------------------------------------------------------------------

    private fun connect() {
        if (roomUrl.isBlank()) return
        val request = Request.Builder().url(roomUrl).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connected = true
                reconnectAttempt = 0
                runOnUiThread { updateCoReadText() }
                send(JSONObject().put("type", "set_mode").put("mode", "novel"))
                send(JSONObject().put("type", "novel_library_request"))
                handler.post(heartbeatTask)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val payload = runCatching { JSONObject(text) }.getOrNull() ?: return
                runOnUiThread { handlePayload(payload) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected = false
                scheduleReconnect()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
            }
        })
    }

    private fun scheduleReconnect() {
        if (reconnectScheduled || userLeaving) return
        reconnectScheduled = true
        reconnectAttempt += 1
        handler.postDelayed(reconnectTask, (2000L * reconnectAttempt).coerceAtMost(15_000L))
    }

    private fun handlePayload(payload: JSONObject) {
        when (payload.optString("type")) {
            "novel_library" -> {
                val array = payload.optJSONArray("books") ?: return
                books = (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    BookMeta(
                        id = item.optString("id"),
                        title = item.optString("title"),
                        author = item.optString("author"),
                        chapterCount = item.optInt("chapter_count"),
                    )
                }
            }
            "novel_chapter" -> {
                val bookNode = payload.optJSONObject("book")
                if (bookNode != null) {
                    book = Book(
                        id = bookNode.optString("id"),
                        title = bookNode.optString("title"),
                        chapterCount = bookNode.optInt("chapter_count"),
                    )
                }
                val chapterNode = payload.optJSONObject("chapter") ?: return
                val array = chapterNode.optJSONArray("paragraphs")
                val paragraphs = (0 until (array?.length() ?: 0))
                    .mapNotNull { index ->
                        val item = array?.optJSONObject(index)
                        (item?.optString("content") ?: array?.optString(index))
                            ?.takeIf { text -> text.isNotBlank() && text != "null" }
                    }
                chapter = Chapter(chapterNode.optString("title"), paragraphs)
                val chapterArray = payload.optJSONArray("chapters")
                if (chapterArray != null) {
                    chapters = (0 until chapterArray.length()).mapNotNull { index ->
                        val item = chapterArray.optJSONObject(index) ?: return@mapNotNull null
                        ChapterMeta(item.optInt("index", index), item.optString("title"))
                    }
                }
                chapterIndex = chapterNode.optInt("chapter_index", payload.optJSONObject("state")?.optInt("chapter_index") ?: chapterIndex)
                paragraphCursor = payload.optJSONObject("state")?.optInt("paragraph_index") ?: 0
                if (pendingProgressParagraph >= 0) {
                    paragraphCursor = pendingProgressParagraph
                    pendingProgressParagraph = -1
                }
                chapterTitleText.text = chapter?.title.orEmpty().ifBlank { "雨落长街" }
                chapterIndexText.text = "第 ${chapterIndex + 1} 章"
                if (paragraphs.isNotEmpty()) {
                    renderChapter(paragraphs)
                    scrollToParagraph(paragraphCursor)
                }
                updateProgress()
            }
            "novel_state" -> {
                val state = payload.optJSONObject("state") ?: return
                chapterIndex = state.optInt("chapter_index", chapterIndex)
                paragraphCursor = state.optInt("paragraph_index")
                updateProgress()
            }
            "bot_delta" -> botBuffer.append(payload.optString("text"))
            "bot_text" -> {
                val text = payload.optString("text").ifBlank { botBuffer.toString() }
                botBuffer.setLength(0)
                if (text.isNotBlank()) {
                    messages.add(
                        ChatMessage(
                            fromBot = true,
                            text = text,
                            pageRef = "第 $currentPage 页 · 第 ${paragraphCursor + 1} 段",
                            actions = listOf("展开说说", "跳到这段"),
                        ),
                    )
                    renderMessages()
                }
            }
            "error" -> toast(payload.optString("message").ifBlank { "房间返回了一个错误" })
        }
    }

    private fun updateProgress(sendRemote: Boolean = true) {
        val chapterCount = chapters.size.takeIf { it > 0 } ?: (book?.chapterCount ?: 1)
        val paragraphCount = chapter?.paragraphs?.size ?: 1
        val chapterFraction = if (paragraphCount <= 1) 0f else paragraphCursor.toFloat() / (paragraphCount - 1)
        val percent = (((currentChapterIndex() + chapterFraction) / chapterCount.coerceAtLeast(1)) * 100f)
            .toInt().coerceIn(0, 100)
        if (::progressText.isInitialized) progressText.text = "$percent%"
        if (::progressSeek.isInitialized && !progressSeek.isPressed) progressSeek.progress = percent * progressScale / 100
        (bottomChrome.findViewWithTag<TextView>("progress_label"))?.text = "$percent%"
        updateCoReadText()
        if (!sendRemote) return
        val bookId = book?.id ?: return
        progressSequence += 1
        send(
            JSONObject()
                .put("type", "novel_progress")
                .put("book_id", bookId)
                .put("chapter_index", currentChapterIndex())
                .put("paragraph_index", paragraphCursor)
                .put("progress_sequence", progressSequence),
        )
    }

    private fun send(payload: JSONObject) {
        runCatching { socket?.send(payload.toString()) }
    }

    private fun updateProgressPreview(value: Int) {
        val percent = (value * 100f / progressScale).toInt().coerceIn(0, 100)
        (bottomChrome.findViewWithTag<TextView>("progress_label"))?.text = "$percent%"
    }

    private fun jumpToProgress(value: Int) {
        val chapterCount = chapters.size.takeIf { it > 0 } ?: (book?.chapterCount ?: 1)
        val position = (value.toFloat() / progressScale) * chapterCount
        val targetChapter = position.toInt().coerceIn(0, chapterCount - 1)
        val targetFraction = (position - targetChapter).coerceIn(0f, 0.999f)
        val targetParagraph = (targetFraction * ((chapter?.paragraphs?.size ?: 1) - 1)).toInt().coerceAtLeast(0)
        if (targetChapter == currentChapterIndex()) {
            paragraphCursor = targetParagraph
            scrollToParagraph(paragraphCursor)
            updateProgress()
        } else {
            pendingProgressParagraph = targetParagraph
            requestChapter(targetChapter)
        }
    }

    private fun scrollToParagraph(index: Int) {
        if (!::readerScroll.isInitialized || !::readerColumn.isInitialized) return
        val child = readerColumn.getChildAt((index.coerceAtLeast(0) + 2).coerceAtMost(readerColumn.childCount - 1))
            ?: return
        readerScroll.post { readerScroll.smoothScrollTo(0, (child.top - dp(18)).coerceAtLeast(0)) }
    }

    // ------------------------------------------------------------------
    // 覆盖层：设置面板 / 书架抽屉 / 划词浮层
    // ------------------------------------------------------------------

    private fun showOverlay(content: View, gravity: Int = Gravity.BOTTOM) {
        val scrim = View(this).apply {
            setBackgroundColor(tokens.background.scrim)
            alpha = 0f
            setOnClickListener { dismissOverlay() }
        }
        overlayHost.removeAllViews()
        overlayHost.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        overlayHost.addView(content, FrameLayout.LayoutParams(-1, -2, gravity))
        overlayHost.visibility = View.VISIBLE
        overlayHost.alpha = 1f
        scrim.animate().alpha(1f).setDuration(Design.DURATION_NORMAL_MS).start()
        if (Design.isReducedMotion(this)) return
        val offset = if (gravity == Gravity.BOTTOM) dp(60).toFloat() else -dp(60).toFloat()
        content.post {
            content.translationX = if (gravity == Gravity.BOTTOM) 0f else offset
            content.translationY = if (gravity == Gravity.BOTTOM) offset else 0f
            content.animate()
                .translationX(0f)
                .translationY(0f)
                .setDuration(Design.DURATION_SHEET_MS)
                .setInterpolator(Design.EnterInterpolator)
                .start()
        }
    }

    private fun dismissOverlay() {
        if (overlayHost.childCount == 0) return
        val reduced = Design.isReducedMotion(this)
        overlayHost.animate().cancel()
        overlayHost.animate()
            .alpha(0f)
            .setDuration(if (reduced) 0L else Design.DURATION_FAST_MS)
            .setInterpolator(Design.ExitInterpolator)
            .withEndAction {
                overlayHost.removeAllViews()
                overlayHost.visibility = View.GONE
                overlayHost.alpha = 1f
                clearSelection()
            }
            .start()
    }

    // ------------------------------------------------------------------
    // 阅读设置面板
    // ------------------------------------------------------------------

    private fun showSettings() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(18))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_SHEET_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
        }
        panel.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(withAlpha(tokens.text.secondary, 110))
            }
        }, LinearLayout.LayoutParams(dp(38), dp(5)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "阅读设置"
            glassText(17f, tokens.text.primary, true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(textAction("重置默认") {
            ReaderSettings.save(this@NativeReadActivity, "font_scale", 2)
            ReaderSettings.save(this@NativeReadActivity, "line_spacing", 1)
            ReaderSettings.save(this@NativeReadActivity, "font_family", "serif")
            ReaderSettings.save(this@NativeReadActivity, "paper", "")
            ReaderSettings.save(this@NativeReadActivity, "eye_care", false)
            ReaderSettings.save(this@NativeReadActivity, "auto_scroll", false)
            refreshBody()
            dismissOverlay()
            showSettings()
        })
        panel.addView(header, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // 实时预览卡
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_CARD_DP, currentPaper().background)
            }
            addView(TextView(this@NativeReadActivity).apply {
                text = "雨落长街"
                setTextColor(currentPaper().text)
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, 0, 0, dp(6))
            })
            addView(TextView(this@NativeReadActivity).apply {
                text = "雨是从后半夜开始下的，他站在屋檐下没有动。"
                setTextColor(currentPaper().text)
                textSize = fontScales[ReaderSettings.scale(this@NativeReadActivity)]
                setLineSpacing(0f, lineSpacings[ReaderSettings.lineSpacing(this@NativeReadActivity)])
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        panel.addView(sectionLabel(this, "字号"))
        panel.addView(fontSizeStepper())
        panel.addView(sectionLabel(this, "行距"))
        panel.addView(
            segmented(
                listOf("紧凑", "舒适", "宽松"),
                ReaderSettings.lineSpacing(this),
            ) { index ->
                ReaderSettings.save(this@NativeReadActivity, "line_spacing", index)
                refreshBody()
                dismissOverlay()
                showSettings()
            },
        )
        panel.addView(sectionLabel(this, "字体"))
        panel.addView(
            segmented(fontFamilies.map { it.second }, fontFamilies.indexOfFirst { it.first == ReaderSettings.fontFamily(this) }.coerceAtLeast(0)) { index ->
                ReaderSettings.save(this@NativeReadActivity, "font_family", fontFamilies[index].first)
                refreshBody()
                dismissOverlay()
                showSettings()
            },
        )
        panel.addView(sectionLabel(this, "纸色"))
        panel.addView(paperSwatches {
            refreshBody()
            dismissOverlay()
            showSettings()
        })
        panel.addView(
            switchRow("自动滚屏", ReaderSettings.autoScroll(this)) {
                ReaderSettings.save(this@NativeReadActivity, "auto_scroll", it)
            },
        )
        panel.addView(
            switchRow("护眼滤镜", ReaderSettings.eyeCare(this)) {
                ReaderSettings.save(this@NativeReadActivity, "eye_care", it)
                refreshBody()
            },
        )
        panel.addView(
            switchRow("音量键翻页", ReaderSettings.volumeKeys(this)) {
                ReaderSettings.save(this@NativeReadActivity, "volume_keys", it)
            },
        )
        panel.addView(secondaryButton(this, "完成") { dismissOverlay() })

        showOverlay(panel, Gravity.BOTTOM)
    }

    private fun refreshBody() {
        renderChapter(chapter?.paragraphs?.takeIf { it.isNotEmpty() } ?: sampleParagraphs())
    }

    private fun fontSizeStepper(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val current = ReaderSettings.scale(this@NativeReadActivity)
        addView(TextView(this@NativeReadActivity).apply {
            text = "A-"
            glassText(13f, tokens.text.secondary, true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_BUTTON_DP, tokens.glass.fillSubtle)
            }
            setOnClickListener {
                val next = (ReaderSettings.scale(this@NativeReadActivity) - 1).coerceAtLeast(0)
                ReaderSettings.save(this@NativeReadActivity, "font_scale", next)
                refreshBody()
                dismissOverlay()
                showSettings()
            }
        })
        val ruler = LinearLayout(this@NativeReadActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fontScales.indices.forEach { index ->
            ruler.addView(View(this@NativeReadActivity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(
                        if (index == current) tokens.accent.base
                        else withAlpha(tokens.text.secondary, 70),
                    )
                }
            }, LinearLayout.LayoutParams(dp(26), dp(if (index == current) 6 else 3)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        addView(ruler, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(this@NativeReadActivity).apply {
            text = "A+"
            glassText(13f, tokens.text.secondary, true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_BUTTON_DP, tokens.glass.fillSubtle)
            }
            setOnClickListener {
                val next = (ReaderSettings.scale(this@NativeReadActivity) + 1).coerceAtMost(fontScales.lastIndex)
                ReaderSettings.save(this@NativeReadActivity, "font_scale", next)
                refreshBody()
                dismissOverlay()
                showSettings()
            }
        })
    }

    private fun paperSwatches(onChanged: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        val currentKey = ReaderSettings.paper(this@NativeReadActivity)
        papers.forEach { paper ->
            addView(TextView(this@NativeReadActivity).apply {
                text = paper.label
                setTextColor(paper.text)
                textSize = 11.5f
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = dp(Design.RADIUS_BUTTON_DP).toFloat()
                    setColor(paper.background)
                    if (paper.key == currentKey) {
                        setStroke(dp(2), tokens.accent.strong)
                    }
                }
                setOnClickListener {
                    ReaderSettings.save(this@NativeReadActivity, "paper", paper.key)
                    onChanged()
                }
                pressScale(0.97f)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        }
    }

    private fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            options.forEachIndexed { index, label ->
                val chosen = index == selected
                addView(TextView(this@NativeReadActivity).apply {
                    text = label
                    glassText(12.5f, if (chosen) tokens.accent.strong else tokens.text.secondary, chosen)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(10), 0, dp(10))
                    background = GlassSurface(this@NativeReadActivity).apply {
                        configure(
                            Design.RADIUS_BUTTON_DP,
                            if (chosen) tokens.accent.soft else tokens.glass.fillSubtle,
                            if (chosen) tokens.glass.strokeStrong else tokens.glass.stroke,
                        )
                    }
                    setOnClickListener { if (!chosen) onSelect(index) }
                    pressScale(0.97f)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = if (index == options.lastIndex) 0 else dp(8) })
            }
        }

    private fun switchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            addView(TextView(this@NativeReadActivity).apply {
                text = label
                glassText(14f, tokens.text.primary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(Switch(this@NativeReadActivity).apply {
                isChecked = checked
                applyAccentTint()
                setOnCheckedChangeListener { _, value -> onToggle(value) }
            })
        }

    // ------------------------------------------------------------------
    // 书架与章节目录
    // ------------------------------------------------------------------

    private fun showShelf() {
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_SHEET_DP, ThemeSettings.strongSurfaceTint(this@NativeReadActivity))
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "书架"
            glassText(18f, tokens.text.primary, true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(textAction("导入") {
            toast("请在「我会和你在一起」网页端导入小说")
        })
        drawer.addView(header)

        val search = glassEditText(this, "搜索书名或作者")
        drawer.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // 继续阅读
        drawer.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GlassSurface(this@NativeReadActivity).apply {
                configure(Design.RADIUS_CARD_DP, tokens.accent.soft)
            }
            addView(TextView(this@NativeReadActivity).apply {
                text = "继续阅读"
                glassText(11f, tokens.accent.strong, true)
            })
            addView(TextView(this@NativeReadActivity).apply {
                text = book?.title ?: "长夜行舟"
                glassText(16f, tokens.text.primary, true)
                setPadding(0, dp(5), 0, dp(3))
            })
            addView(TextView(this@NativeReadActivity).apply {
                text = "第 $currentPage 页 · ${progressText.text}"
                glassText(11.5f, tokens.text.secondary)
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list, FrameLayout.LayoutParams(-1, -2))

        val availableBooks = books.takeIf { it.isNotEmpty() } ?: listOf(
            BookMeta("sample-1", "长夜行舟", "未署名", 24),
            BookMeta("sample-2", "春日迟迟", "未署名", 18),
            BookMeta("sample-3", "山雨欲来", "未署名", 32),
            BookMeta("sample-4", "白鸟渡", "未署名", 12),
        )
        list.addView(TextView(this).apply {
            text = "全部 ${availableBooks.size} 本"
            glassText(11f, tokens.text.secondary, true)
            setPadding(dp(4), dp(14), 0, dp(8))
        })
        availableBooks.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = GlassSurface(this@NativeReadActivity).apply {
                    configure(Design.RADIUS_BUTTON_DP, tokens.glass.fillSubtle)
                }
            }
            row.addView(TextView(this).apply {
                text = item.title
                glassText(14.5f, tokens.text.primary, true)
            })
            row.addView(TextView(this).apply {
                text = "${item.author} · 共 ${item.chapterCount} 章"
                glassText(11.5f, tokens.text.secondary)
                setPadding(0, dp(3), 0, 0)
            })
            row.setOnClickListener {
                book = Book(item.id, item.title, item.chapterCount)
                navigationSequence += 1
                send(
                    JSONObject()
                        .put("type", "novel_open")
                        .put("book_id", item.id)
                        .put("chapter_index", 0)
                        .put("navigation_sequence", navigationSequence),
                )
                dismissOverlay()
            }
            row.pressScale(0.98f)
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }

        val availableChapters = chapters.takeIf { it.isNotEmpty() }
            ?: listOf(
                ChapterMeta(3, "第四章 · 灯下"),
                ChapterMeta(4, "第五章 · 旧信"),
                ChapterMeta(5, "第六章 · 渡口"),
                ChapterMeta(6, "第七章 · 雨落长街"),
                ChapterMeta(7, "第八章 · 未寄"),
            )
        list.addView(TextView(this).apply {
            text = "章节目录"
            glassText(11f, tokens.text.secondary, true)
            setPadding(dp(4), dp(14), 0, dp(8))
        })
        availableChapters.forEach { item ->
            val active = item.index == currentChapterIndex()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GlassSurface(this@NativeReadActivity).apply {
                    configure(
                        Design.RADIUS_BUTTON_DP,
                        if (active) tokens.accent.soft else tokens.glass.fillSubtle,
                        if (active) tokens.glass.strokeStrong else tokens.glass.stroke,
                    )
                }
            }
            row.addView(TextView(this).apply {
                text = item.title
                glassText(13.5f, if (active) tokens.accent.strong else tokens.text.primary, active)
            })
            row.setOnClickListener {
                requestChapter(item.index)
                dismissOverlay()
            }
            row.pressScale(0.98f)
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }

        drawer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        showOverlay(drawer, Gravity.START)
    }

    // ------------------------------------------------------------------
    // 划词提问
    // ------------------------------------------------------------------

    private fun showSelectionOverlay(paragraph: TextView, index: Int) {
        clearSelection()
        selectedParagraph = paragraph
        selectedIndex = index
        paragraph.setBackgroundColor(withAlpha(tokens.accent.base, 34))
        paragraph.setTextColor(tokens.accent.strong)
        val text = paragraph.text.toString()
        selectionQuestionBar.findViewWithTag<TextView>("selection_label")?.text = "已选段落：${text.replace(Regex("\\s+"), " ").take(42)}"
        selectionQuestionInput.setText("")
        selectionQuestionBar.visibility = View.VISIBLE
        bottomChrome.visibility = View.GONE
        selectionQuestionInput.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.showSoftInput(selectionQuestionInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }

    private fun clearSelection() {
        selectedParagraph?.let { paragraph ->
            paragraph.setBackgroundColor(Color.TRANSPARENT)
            paragraph.setTextColor(currentPaper().text)
        }
        selectedParagraph = null
        selectedIndex = -1
        if (::selectionQuestionBar.isInitialized) selectionQuestionBar.visibility = View.GONE
        if (::selectionQuestionInput.isInitialized) {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.hideSoftInputFromWindow(selectionQuestionInput.windowToken, 0)
        }
    }
}
