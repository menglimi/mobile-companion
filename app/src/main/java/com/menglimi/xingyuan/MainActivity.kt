package com.menglimi.xingyuan

import android.annotation.SuppressLint
import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Build
import android.util.Log
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.SeekBar
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import android.net.Uri
import android.text.InputType
import java.util.Locale
import java.util.UUID
import kotlin.math.round

private data class GameCarouselItem(
    val type: String,
    val label: String,
    val description: String,
    val enabled: Boolean,
)

/** 牌堆中某一层的静止形态：缩放、下沉、微旋转与不透明度。 */
private data class GameSlot(
    val scale: Float,
    val translateY: Float,
    val rotation: Float,
    val alpha: Float,
)

@SuppressLint("SetTextI18n")
class MainActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    private lateinit var gateway: GatewayClient
    private lateinit var locationManager: LocationManager
    private lateinit var statusText: TextView
    private lateinit var connectionText: TextView
    private lateinit var roomText: TextView
    private lateinit var gameText: TextView
    private lateinit var gameList: FrameLayout
    private lateinit var gamePagerIndicator: TextView
    private lateinit var gamePagerCount: TextView
    private lateinit var gameDots: LinearLayout
    private lateinit var gamePagerControls: LinearLayout
    private var gamesLandscape = false
    private lateinit var locationText: TextView
    private lateinit var locationSwitch: Switch
    private lateinit var continuousLocationSwitch: Switch
    private lateinit var activityShareSwitch: Switch
    private lateinit var activityPrivacySwitch: Switch
    private lateinit var activityShareStatus: TextView
    private lateinit var foregroundLocationHint: TextView
    private lateinit var baseEdit: EditText
    private lateinit var pairingEdit: EditText
    private lateinit var userEdit: EditText
    private lateinit var locationLabelEdit: EditText
    private lateinit var sceneNameText: TextView
    private lateinit var sceneDetailText: TextView
    private lateinit var sceneMetaText: TextView
    private lateinit var placesChips: LinearLayout
    private lateinit var locationShareCard: View
    private lateinit var locationNoteSection: View
    private lateinit var locationNoteField: View
    private lateinit var screenUrlEdit: EditText
    private lateinit var screenTokenEdit: EditText
    private lateinit var screenText: TextView
    private lateinit var screenButton: android.widget.Button
    private lateinit var locationTimeline: LocationTimelineView
    private lateinit var locationRadar: LocationRadarView
    private var activityCollector: AppActivityCollector? = null
    private lateinit var timelineDistanceValue: TextView
    private lateinit var timelinePointsValue: TextView
    private lateinit var timelineStayValue: TextView
    private lateinit var diagLed: View
    private var locationLedActive = false
    private lateinit var locationEvents: LinearLayout
    private lateinit var locationDistances: LinearLayout
    private lateinit var diagFixValue: TextView
    private lateinit var diagUploadValue: TextView
    private lateinit var diagSourceValue: TextView
    private lateinit var diagErrorRow: View
    private lateinit var diagErrorValue: TextView
    private lateinit var pairButton: Button
    private lateinit var pageHost: PageHost
    private lateinit var connectionFields: LinearLayout
    private lateinit var backgroundView: View
    private lateinit var navIndicator: View
    private lateinit var themeRowLabel: TextView
    private lateinit var greetingText: TextView
    private var connectCard: ActionCard? = null
    private val appPages = mutableMapOf<String, View>()
    private val navButtons = mutableMapOf<String, NavItem>()
    private val roomButtons = mutableListOf<ActionCard>()
    private val roomButtonsByMode = mutableMapOf<String, ActionCard>()
    private val gameButtons = mutableListOf<View>()
    private val gameGhosts = mutableListOf<View>()
    private var gameCarouselItems: List<GameCarouselItem> = emptyList()
    private var gameCarouselIndex = 0
    private var gameDragNext: View? = null
    private var gameDragDirection = 0
    private var gameDragAnimating = false
    private var gameCardWidthPx = 0
    private var gameCardHeightPx = 0
    private lateinit var companionApplication: CompanionApplication
    private val locationRequestCode = 601
    private val screenRequestCode = 605
    private val avatarPickCode = 606
    private val avatarCropCode = 607
    private val backgroundPickCode = 608
    private val backgroundCropCode = 609
    private var pendingBackgroundMode: ThemeMode? = null
    private var companionAvatarView: ImageView? = null
    private val companionAvatarViews = mutableListOf<Pair<ImageView, CompanionAvatarFallback>>()
    private var companionNameView: TextView? = null
    private var companionSourceView: TextView? = null
    private var connectionStatusText: TextView? = null
    private var connectionFieldsExpanded = false
    private val notificationRequestCode = 603
    private var currentNavKey = "home"
    private var currentStatusTone: StatusTone = StatusTone.NEUTRAL
    private var homeConnectionIssue = ""
    private var lastLocationUploadAt = 0L
    private var waitingForNotificationPermission = false
    private var waitingForContinuousLocationStart = false
    private var syncingForegroundLocationSwitch = false
    private var syncingContinuousLocationSwitch = false
    private var waitingForLocationSettings = false
    private var locationUpdatesActive = false
    private var pairingInFlight = false
    private var roomRequestInFlight = false
    private var gameRequestInFlight = false
    private val requestIdPrefs by lazy { getSharedPreferences("companion_requests", MODE_PRIVATE) }
    private var hasRequestedLocationPermission = false
    private var waitingForDisclosureReview = false
    private var lastKnownLocation: Location? = null
    private var lastUploadedLatitude = Double.NaN
    private var lastUploadedLongitude = Double.NaN
    private val locationScenePrefs by lazy { getSharedPreferences("location_scenes", MODE_PRIVATE) }
    private val foregroundLocationRetry = Runnable {
        if (::locationSwitch.isInitialized && locationSwitch.isChecked &&
            ::companionApplication.isInitialized && companionApplication.isInForeground
        ) {
            startLocationUpdates()
        }
    }

    private val appForegroundListener: (Boolean) -> Unit = listener@{ foreground ->
        if (!BuildConfig.ENABLE_LOCATION_SHARING) return@listener
        if (!::locationSwitch.isInitialized) return@listener
        if (foreground) {
            if (locationSwitch.isChecked && !LocationShareService.isRunning()) startLocationUpdates()
        } else {
            if (!LocationShareService.isRunning()) {
                stopLocationUpdates("应用转入后台，位置上报已暂停")
                if (locationSwitch.isChecked && gateway.isPaired()) gateway.revokeLocation { }
            }
        }
    }

    private val locationShareStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != LocationShareService.ACTION_STATE) return
            val running = intent.getBooleanExtra(LocationShareService.EXTRA_RUNNING, false)
            if (::continuousLocationSwitch.isInitialized && continuousLocationSwitch.isChecked != running) {
                syncingContinuousLocationSwitch = true
                continuousLocationSwitch.isChecked = running
                syncingContinuousLocationSwitch = false
            }
            if (::locationText.isInitialized) {
                val message = intent.getStringExtra(LocationShareService.EXTRA_MESSAGE)
                    ?: if (running) LocationShareService.currentStatusMessage() else "持续位置共享已停止"
                locationText.text = if (running) message else locationStatusWithPlace(message)
            }
            if (::sceneNameText.isInitialized) refreshLocationSceneText()
            refreshLocationDiagnosticText()
            syncForegroundLocationAvailability()
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!::screenText.isInitialized || intent?.action != ScreenShareService.ACTION_STATE) return
            screenText.text = intent.getStringExtra(ScreenShareService.EXTRA_MESSAGE).orEmpty()
            val running = intent.getBooleanExtra(ScreenShareService.EXTRA_RUNNING, false)
            if (::screenButton.isInitialized) {
                screenButton.text = if (running) "停止屏幕共享" else "开始屏幕共享"
            }
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            uploadLocation(location)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            initializeApplication(savedInstanceState)
        } catch (error: Throwable) {
            Log.e("CompanionStartup", "MainActivity startup failed", error)
            showStartupRecovery(error)
        }
    }

    private fun initializeApplication(savedInstanceState: Bundle?) {
        enableGlassEdgeToEdge(window)
        currentNavKey = savedInstanceState?.getString("current_nav_key")
            ?.takeIf { it in navKeys }
            ?: currentNavKey
        gateway = GatewayClient(this)
        companionApplication = application as CompanionApplication
        hasRequestedLocationPermission = getSharedPreferences("companion_ui_state", MODE_PRIVATE)
            .booleanCompat("location_permission_requested", false)
        if (BuildConfig.ENABLE_LOCATION_SHARING) {
            locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        }
        val shell = buildContent()
        setContentView(shell)
        applyPendingFadeIn(shell)
        applyShellInsets(shell)
        companionApplication.addForegroundListener(appForegroundListener)
        showFirstRunDisclosureIfNeeded()
        if (BuildConfig.ENABLE_LOCATION_SHARING &&
            savedInstanceState?.getBoolean("location_sharing_requested", false) == true
        ) {
            locationSwitch.isChecked = true
        }
        if (intent.getBooleanExtra(LocationRestartReminderReceiver.EXTRA_RESUME_LOCATION, false)) {
            window.decorView.postDelayed({ confirmLocationShareRestore() }, 360)
        }
        if (gateway.isPaired()) {
            connectionText.text = "已保存配对 · ${gateway.userId}"
            refreshStatus()
        } else {
            window.decorView.postDelayed({ showConnectWizard() }, 420)
        }
    }

    /** 页面层与导航岛分别消费状态栏与导航栏内边距，背景保持全屏延展。 */
    private fun applyShellInsets(shell: FrameLayout) {
        shell.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            if (::pageHost.isInitialized) pageHost.setPadding(0, top, 0, 0)
            val island = shell.findViewWithTag<View>("nav_island")
            (island?.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                params.bottomMargin = dp(12) + bottom
                island.layoutParams = params
            }
            insets
        }
        shell.requestApplyInsets()
    }

    @SuppressLint("ApplySharedPref")
    private fun showStartupRecovery(error: Throwable) {
        val diagnostic = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(300)
        runCatching {
            openFileOutput("last_startup_error.txt", MODE_PRIVATE).bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(diagnostic)
                writer.newLine()
                error.stackTrace.take(12).forEach { writer.write(it.toString()); writer.newLine() }
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(ThemeSettings.strongSurfaceTint(this@MainActivity))
        }
        root.addView(TextView(this).apply {
            text = "手机陪伴终端需要恢复"
            textSize = 22f
            setTextColor(tokens.text.primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "检测到旧版本界面数据或当前设备环境不兼容。可以只重置界面和地点设置，不会删除已保存的连接令牌。\n\n诊断：$diagnostic"
            textSize = 13f
            setTextColor(tokens.text.secondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(20))
        })
        root.addView(Button(this).apply {
            text = "修复设置并重新打开"
            isAllCaps = false
            setOnClickListener {
            getSharedPreferences("companion_theme", MODE_PRIVATE).edit().clear().commit()
            getSharedPreferences("location_scenes", MODE_PRIVATE).edit().clear().commit()
            getSharedPreferences("companion_ui_state", MODE_PRIVATE).edit().clear().commit()
            recreate()
            }
        }, LinearLayout.LayoutParams(-1, dp(50)))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        reportDeviceStatus("foreground")
        reportRecentActivity()
        if (::greetingText.isInitialized) {
            greetingText.text = greetingForHour(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        }
        if (::sceneNameText.isInitialized) {
            refreshLocationSceneText()
        }
        refreshLocationDiagnosticText()
        renderPlacesChips()
        if (::continuousLocationSwitch.isInitialized) {
            syncingContinuousLocationSwitch = true
            continuousLocationSwitch.isChecked = LocationShareService.isRunning()
            syncingContinuousLocationSwitch = false
            syncForegroundLocationAvailability()
        }
        if (::locationSwitch.isInitialized && locationSwitch.isChecked && !locationUpdatesActive &&
            !LocationShareService.isRunning()
        ) {
            window.decorView.removeCallbacks(foregroundLocationRetry)
            window.decorView.postDelayed(foregroundLocationRetry, 250)
        }
        if (waitingForDisclosureReview) {
            waitingForDisclosureReview = false
            showFirstRunDisclosureIfNeeded()
        }
        // 从房间返回后清掉“正在进入/正在打开”等过场文案，重新拉取房间与游戏目录状态
        val transientGameText = ::gameText.isInitialized && gameText.text.toString().contains("正在")
        val transientRoomText = ::roomText.isInitialized && roomText.text.toString().contains("正在")
        if (transientGameText || transientRoomText) {
            refreshStatus()
        }
        if (waitingForLocationSettings) {
            waitingForLocationSettings = false
            if (hasLocationPermission()) {
                locationSwitch.isChecked = true
            } else {
                setLocationSwitchOff("位置权限仍未授予")
            }
        }
    }

    override fun onPause() {
        reportDeviceStatus("background")
        super.onPause()
    }

    private fun reportDeviceStatus(appState: String) {
        if (!::gateway.isInitialized || !gateway.isPaired()) return
        val battery = runCatching {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = battery?.getIntExtra("level", -1) ?: -1
        val scale = battery?.getIntExtra("scale", -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) {
            round((level * 100f / scale).coerceIn(0f, 100f)).toInt()
        } else {
            null
        }
        val status = battery?.getIntExtra("status", -1) ?: -1
        val charging = status == 2 || status == 5
        val deviceName = listOf(Build.MANUFACTURER.trim(), Build.MODEL.trim())
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
            .take(120)
        gateway.reportDeviceStatus(appState, batteryPercent, charging, deviceName, "android")
    }

    private fun reportRecentActivity() {
        if (!::activityShareSwitch.isInitialized || !activityShareSwitch.isChecked || !gateway.isPaired()) return
        val collector = runCatching {
            activityCollector ?: AppActivityCollector(this).also { activityCollector = it }
        }.getOrNull() ?: return
        val privacyMode = getSharedPreferences("companion_privacy", MODE_PRIVATE)
            .getBoolean("activity_privacy_mode", true)
        val summary = runCatching { collector.latestExternalApp(privacyMode) }.getOrNull()
        if (summary == null) {
            activityShareStatus.text = if (runCatching { collector.hasUsageAccess() }.getOrDefault(false)) {
                "暂时没有可用的最近应用摘要"
            } else {
                "需要在系统设置中允许“使用情况访问”"
            }
            return
        }
        gateway.reportDeviceActivity(
            summary.appId,
            summary.appLabel,
            summary.category,
            displayTitle = summary.appLabel,
            musicPlaying = summary.musicPlaying,
            musicSource = summary.musicSource,
            privacyMode = privacyMode,
        ) { result ->
            runOnUiThread {
                activityShareStatus.text = if (result.success) {
                    "已更新：${summary.appLabel} · 仅保留短期摘要"
                } else {
                    "活动摘要未上传：${result.message}"
                }
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onStart() {
        super.onStart()
        if (BuildConfig.ENABLE_LOCATION_SHARING) {
            val filter = IntentFilter(LocationShareService.ACTION_STATE)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(locationShareStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(locationShareStateReceiver, filter)
            }
        }
        if (BuildConfig.ENABLE_SCREEN_SHARE) {
            val filter = IntentFilter(ScreenShareService.ACTION_STATE)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenStateReceiver, filter)
            }
        }
    }

    override fun onStop() {
        if (BuildConfig.ENABLE_LOCATION_SHARING) {
            runCatching { unregisterReceiver(locationShareStateReceiver) }
        }
        if (BuildConfig.ENABLE_SCREEN_SHARE) {
            runCatching { unregisterReceiver(screenStateReceiver) }
        }
        super.onStop()
    }

    override fun onDestroy() {
        hideRoomPending()
        if (::companionApplication.isInitialized) {
            companionApplication.removeForegroundListener(appForegroundListener)
        }
        window.decorView.removeCallbacks(foregroundLocationRetry)
        if (!LocationShareService.isRunning()) stopLocationUpdates("")
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("location_sharing_requested", ::locationSwitch.isInitialized && locationSwitch.isChecked)
        outState.putString("current_nav_key", currentNavKey)
        super.onSaveInstanceState(outState)
    }

    // ------------------------------------------------------------------
    // 主壳：漂移背景 + PageHost + 悬浮玻璃导航岛
    // ------------------------------------------------------------------

    private val navKeys = listOf("home", "together", "games", "location", "settings")

    private fun buildContent(): FrameLayout {
        val shell = FrameLayout(this)

        backgroundView = View(this).apply {
            background = GlassBackgroundDrawable(this@MainActivity)
            scaleX = 1.12f
            scaleY = 1.12f
        }
        shell.addView(backgroundView, FrameLayout.LayoutParams(-1, -1))
        backgroundView.startBackgroundDrift()

        pageHost = PageHost(this)
        appPages["home"] = scrollPage(buildHomePage())
        appPages["together"] = scrollPage(buildTogetherPage())
        appPages["games"] = scrollPage(
            buildGamesPage(),
            if (resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            ) {
                1100
            } else {
                760
            },
        )
        appPages["location"] = scrollPage(buildLocationPage())
        appPages["settings"] = scrollPage(buildSettingsPage())
        appPages.values.forEach { pageHost.install(it) }
        shell.addView(pageHost, FrameLayout.LayoutParams(-1, -1))

        val island = buildNavigationIsland()
        // 横屏/大屏上导航岛不跟着拉满：限宽 560dp 居中，触控目标才不会被摊得太开。
        val islandWidth = minOf(resources.displayMetrics.widthPixels - dp(36), dp(560))
        shell.addView(
            island,
            FrameLayout.LayoutParams(islandWidth, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(12)
            },
        )

        showPage(currentNavKey, animated = false)
        return shell
    }

    private fun buildNavigationIsland(): View {
        val island = FrameLayout(this).apply {
            tag = "nav_island"
            background = GlassSurface(this@MainActivity).apply {
                configure(
                    Design.RADIUS_ISLAND_DP,
                    ThemeSettings.strongSurfaceTint(this@MainActivity),
                    withAlpha(tokens.glass.strokeRgb, 70),
                )
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        navIndicator = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(21).toFloat()
                setColor(withAlpha(tokens.accent.base, 36))
                setStroke(dp(1), withAlpha(tokens.accent.base, 60))
            }
        }
        island.addView(navIndicator, FrameLayout.LayoutParams(dp(52), dp(52)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            Triple("home", "陪伴", R.drawable.ic_nav_home),
            Triple("together", "一起", R.drawable.ic_nav_together),
            Triple("games", "游戏", R.drawable.ic_nav_game),
            Triple("location", "位置", R.drawable.ic_nav_location),
            Triple("settings", "设置", R.drawable.ic_nav_settings),
        ).forEach { (key, label, icon) ->
            val item = NavItem(this)
            item.bind(label, icon)
            item.setOnClickListener { showPage(key) }
            navButtons[key] = item
            row.addView(item, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        island.addView(row, FrameLayout.LayoutParams(-1, -2))
        island.post { moveNavIndicator(currentNavKey, animated = false) }
        return island
    }

    private fun moveNavIndicator(key: String, animated: Boolean) {
        val item = navButtons[key] ?: return
        val left = (item.left + (item.width - navIndicator.width) / 2).toFloat()
        val top = (item.top + (item.height - navIndicator.height) / 2).toFloat()
        navIndicator.translationY = top
        if (animated && !Design.isReducedMotion(this)) {
            navIndicator.animate()
                .translationX(left)
                .setDuration(Design.DURATION_SLOW_MS + 40L)
                .setInterpolator(Design.SpringInterpolator)
                .start()
        } else {
            navIndicator.animate().cancel()
            navIndicator.translationX = left
        }
    }

    private fun scrollPage(content: View, maxWidthDp: Int = 760): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        // 单列内容限宽并居中：竖屏几乎无感，横屏/平板不会把文字拉成一整行。
        // ScrollView 自身没有水平 gravity，需要外面再垫一层 FrameLayout。
        val frame = FrameLayout(this@MainActivity)
        val column = MaxWidthFrameLayout(this@MainActivity, maxWidthDp).apply {
            addView(content, FrameLayout.LayoutParams(-1, -2))
        }
        frame.addView(
            column,
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL),
        )
        addView(frame, FrameLayout.LayoutParams(-1, -2))
    }

    private fun pageScaffold(title: String, subtitle: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(24), dp(22), dp(132))
        addView(TextView(this@MainActivity).apply {
            text = title
            glassText(27f, tokens.text.primary, true)
            letterSpacing = 0.01f
        })
        addView(TextView(this@MainActivity).apply {
            text = subtitle
            glassText(13f, tokens.text.tertiary)
            setPadding(0, dp(5), 0, dp(16))
        })
    }

    private fun showPage(key: String, animated: Boolean = true) {
        val direction = (navKeys.indexOf(key) - navKeys.indexOf(currentNavKey)).coerceIn(-1, 1)
        currentNavKey = key
        appPages[key]?.let { pageHost.show(it, direction, animated) }
        navButtons.forEach { (navKey, item) -> item.setSelectedState(navKey == key, animated) }
        moveNavIndicator(key, animated)
    }

    // ------------------------------------------------------------------
    // 五个页面
    // ------------------------------------------------------------------

    private fun buildHomePage(): View = pageScaffold("", "").apply {
        // 标题位换成问候语，副标题位换成日期
        (getChildAt(0) as TextView).visibility = View.GONE
        (getChildAt(1) as TextView).visibility = View.GONE
        greetingText = TextView(this@MainActivity).apply {
            text = greetingForHour(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
            glassText(27f, tokens.text.primary, true)
            letterSpacing = 0.01f
        }
        val greetingRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        greetingRow.addView(greetingText, LinearLayout.LayoutParams(0, -2, 1f))
        greetingRow.addView(
            iconButton(this@MainActivity, R.drawable.ic_refresh, "刷新连接状态") {
                refreshFromHome()
            },
            LinearLayout.LayoutParams(dp(44), dp(44)),
        )
        addView(greetingRow, 0)
        addView(TextView(this@MainActivity).apply {
            text = homeDateCaption()
            glassText(12f, tokens.text.tertiary)
            setPadding(0, dp(4), 0, 0)
        }, 1)

        // 连接状态主卡：呼吸 logo + 状态药丸，点击直达连接向导
        val hero = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = glassPanel(this@MainActivity)
            isClickable = true
            setOnClickListener { showConnectWizard() }
        }
        val logoFrame = FrameLayout(this@MainActivity)
        val halo = View(this@MainActivity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), withAlpha(tokens.accent.base, 84))
            }
        }
        logoFrame.addView(halo, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        logoFrame.addView(ImageView(this@MainActivity).apply {
            background = glassPanel(this@MainActivity)
        }.also { view ->
            registerCompanionAvatar(view, CompanionAvatarFallback.APP_LOGO)
        }, FrameLayout.LayoutParams(dp(62), dp(62), Gravity.CENTER))
        halo.breathing(maxScale = 1.18f)
        hero.addView(logoFrame, LinearLayout.LayoutParams(dp(84), dp(78)))
        val heroColumn = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        heroColumn.addView(TextView(this@MainActivity).apply {
            text = "你的陪伴空间"
            glassText(18f, tokens.text.primary, true)
        })
        heroColumn.addView(TextView(this@MainActivity).apply {
            text = "和 Bot 保持连接 · 随时回来歇歇"
            glassText(12f, tokens.text.secondary)
            setPadding(0, dp(3), 0, 0)
        })
        statusText = TextView(this@MainActivity).apply {
            text = "未连接 · 前往设置配对"
            glassText(12f, tokens.status.neutralText, true)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = glassPanel(this@MainActivity, tokens.status.neutralBg)
            isClickable = true
            contentDescription = "连接状态，点按查看原因和解决方法"
            setOnClickListener { showConnectionHelp(homeConnectionIssue) }
        }
        heroColumn.addView(statusText, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        hero.addView(heroColumn, LinearLayout.LayoutParams(0, -2, 1f))
        addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        addView(sectionLabel(this@MainActivity, "快捷开始"))
        // 最高频的动作给整行强调卡，其余保持网格，形成主次层级
        val callCard = actionCard(
            this@MainActivity,
            ActionCardVariant.ROW,
            accentTint = ThemeSettings.palette(this@MainActivity).accent.base,
            chevron = true,
        ).apply {
            bind(R.drawable.ic_action_call, "视频通话", "和 Bot 面对面聊天，就像真的坐在一起")
            setOnClickListener { createRoom("call") }
        }
        addView(callCard, LinearLayout.LayoutParams(-1, -2))

        val pairRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val watchCard = actionCard(this@MainActivity).apply {
            bind(R.drawable.ic_action_watch, "一起看", "同步看同一个视频")
            setOnClickListener { createRoom("watch") }
        }
        val gameCard = actionCard(this@MainActivity).apply {
            bind(R.drawable.ic_nav_game, "玩游戏", "挑一局轻松的小游戏")
            setOnClickListener { showPage("games") }
        }
        pairRow.addView(watchCard, cardGridParams(start = true))
        pairRow.addView(gameCard, cardGridParams(start = false))
        addView(pairRow)

        val connectAction = actionCard(this@MainActivity, ActionCardVariant.ROW, chevron = true).apply {
            updateConnectCard()
            setOnClickListener { showConnectWizard() }
        }
        connectCard = connectAction
        addView(connectAction, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // 能力状态：死文本换成信息芯片；这里再放一个明确的“刷新”入口。
        val statusHeader = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusHeader.addView(
            sectionLabel(this@MainActivity, "当前状态"),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        statusHeader.addView(TextView(this@MainActivity).apply {
            text = "刷新"
            glassText(11f, tokens.accent.strong, true)
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(5), dp(11), dp(5))
            background = glassPanel(this@MainActivity, withAlpha(tokens.accent.base, 34))
            isClickable = true
            contentDescription = "刷新连接状态"
            setOnClickListener { refreshFromHome() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
        addView(statusHeader)
        val capabilityRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        capabilityRow.addView(
            capabilityChip(R.drawable.ic_nav_location, "位置识别", "GPS 与地点范围自动识别"),
            cardGridParams(start = true),
        )
        addView(capabilityRow)
    }

    /** 首页日期脚注：8月22日 · 星期六 */
    private fun homeDateCaption(): String {
        val calendar = java.util.Calendar.getInstance()
        val week = listOf("日", "一", "二", "三", "四", "五", "六")[calendar.get(java.util.Calendar.DAY_OF_WEEK) - 1]
        return "${calendar.get(java.util.Calendar.MONTH) + 1}月${calendar.get(java.util.Calendar.DAY_OF_MONTH)}日 · 星期$week"
    }

    /** 能力芯片：小图标 + 标题 + 说明，替代成段的静态文本。 */
    private fun capabilityChip(iconResource: Int, title: String, value: String): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = glassPanel(this@MainActivity)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconResource)
                setColorFilter(tokens.text.tertiary)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
            val column = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), 0, 0, 0)
            }
            column.addView(TextView(this@MainActivity).apply {
                text = title
                glassText(11.5f, tokens.text.primary, true)
            })
            column.addView(TextView(this@MainActivity).apply {
                text = value
                glassText(10.5f, tokens.text.tertiary)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
            addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        }

    private fun cardGridParams(start: Boolean): LinearLayout.LayoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
        if (start) marginEnd = dp(5) else marginStart = dp(5)
    }

    private fun ActionCard.updateConnectCard() {
        if (gateway.isPaired()) {
            bind(R.drawable.ic_action_link, "管理连接", "查看已保存的陪伴服务")
        } else {
            bind(R.drawable.ic_action_link, "连接服务", "配对我的陪伴服务")
        }
    }

    private fun buildTogetherPage(): View = pageScaffold("一起", "视频通话与共同观看").apply {
        roomText = TextView(this@MainActivity).apply {
            text = "配对后即可创建内置 Together 房间"
            glassText(12f, tokens.text.secondary)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addView(roomText)
        // 三种共处模式各配主题色，与游戏卡牌的配色语言一致
        val callCard = actionCard(
            this@MainActivity,
            ActionCardVariant.ROW,
            accentTint = tokens.accent.strong,
            chevron = true,
        ).apply {
            bind(R.drawable.ic_action_call, "视频通话", "内置通话页 · 摄像头和麦克风按需授权")
            setOnClickListener { createRoom("call") }
        }
        val watchCard = actionCard(
            this@MainActivity,
            ActionCardVariant.ROW,
            accentTint = Color.rgb(120, 170, 224),
            chevron = true,
        ).apply {
            bind(R.drawable.ic_action_watch, "一起看", "原生播放器 · 链接解析、进度同步与断线恢复")
            setOnClickListener { createRoom("watch") }
        }
        val readCard = actionCard(
            this@MainActivity,
            ActionCardVariant.ROW,
            accentTint = Color.rgb(158, 122, 196),
            chevron = true,
        ).apply {
            bind(R.drawable.ic_action_read, "一起读", "小说阅读器 · 左滑一起聊 · 无剧透护栏")
            setOnClickListener { createRoom("novel") }
        }
        val workCard = actionCard(
            this@MainActivity,
            ActionCardVariant.ROW,
            accentTint = Color.rgb(214, 158, 106),
            chevron = true,
        ).apply {
            bind(R.drawable.ic_action_work, "工作协同", "和 Bot 共处一室专注做事")
            setOnClickListener { createRoom("work") }
        }
        roomButtons.addAll(listOf(callCard, watchCard, readCard, workCard))
        roomButtonsByMode.putAll(
            mapOf(
                "call" to callCard,
                "watch" to watchCard,
                "novel" to readCard,
                "work" to workCard,
            ),
        )
        addView(callCard, LinearLayout.LayoutParams(-1, -2))
        addView(watchCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        addView(readCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        addView(workCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        addView(TextView(this@MainActivity).apply {
            text = "同一时间保持一个房间 · 关闭页面即离开"
            glassText(10.5f, withAlpha(tokens.text.tertiary, 190))
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
    }

    private fun buildGamesPage(): View = pageScaffold("一起玩", "左右拖动切牌 · 点按卡牌开局").apply {
        // 牌堆是这一页的主角：标题略收一号，把纵向空间留给卡面。
        (getChildAt(0) as TextView).apply {
            textSize = 24f
            letterSpacing = 0.01f
        }
        (getChildAt(1) as TextView).apply {
            textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        }

        // 卡牌同时受宽度与高度约束：横屏/矮屏不能把整副牌顶出屏幕。
        val landscape = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        gamesLandscape = landscape
        if (landscape) {
            // 横屏把纵向空间全部让给三张卡：标题缩成一行小字，副标题隐藏。
            (getChildAt(0) as TextView).apply {
                textSize = 18f
                setPadding(0, 0, 0, 0)
            }
            getChildAt(1).visibility = View.GONE
            setPadding(dp(22), dp(8), dp(22), dp(132))
        }

        // 卡牌同时受宽度与高度约束：横屏/矮屏不能把整副牌顶出屏幕。
        val metrics = resources.displayMetrics
        val maxWidth = (metrics.widthPixels * 0.72f).toInt().coerceIn(dp(230), dp(360))
        val maxHeight = if (landscape) {
            (metrics.heightPixels - dp(170)).coerceAtLeast(dp(240))
        } else {
            (metrics.heightPixels * 0.56f).toInt().coerceAtLeast(dp(280))
        }
        var width: Int
        var height: Int
        if (landscape) {
            // 横屏展示三张卡：左/中/右并排，卡宽按一屏三张反算。
            val contentWidth = minOf(metrics.widthPixels, dp(1100)) - dp(44)
            val gap = dp(14)
            width = ((contentWidth - gap * 2) / 3).coerceIn(dp(190), dp(300))
            height = (width * 1.42f).toInt().coerceAtMost(maxHeight)
            width = (height / 1.42f).toInt()
        } else {
            width = maxWidth
            height = (width * 1.42f).toInt()
            if (height > maxHeight) {
                height = maxHeight
                width = (height / 1.42f).toInt()
            }
        }
        gameCardWidthPx = width
        gameCardHeightPx = height

        gameList = FrameLayout(this@MainActivity).apply {
            clipChildren = false
            clipToPadding = false
        }
        addView(
            gameList,
            LinearLayout.LayoutParams(-1, gameCardHeightPx + dp(if (landscape) 24 else 50)),
        )

        gameDots = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        addView(gameDots, LinearLayout.LayoutParams(-1, dp(14)).apply { topMargin = dp(4) })

        val pagerControls = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val previous = iconButton(this@MainActivity, R.drawable.ic_arrow_back, "上一款游戏") {
            showGameCard(gameCarouselIndex - 1, direction = -1)
        }
        val next = iconButton(this@MainActivity, R.drawable.ic_arrow_back, "下一款游戏") {
            showGameCard(gameCarouselIndex + 1, direction = 1)
        }.apply { rotationY = 180f }
        val pagerText = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        gamePagerIndicator = TextView(this@MainActivity).apply {
            gravity = Gravity.CENTER
            glassText(13f, tokens.text.primary, true)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            contentDescription = "当前游戏"
        }
        gamePagerCount = TextView(this@MainActivity).apply {
            gravity = Gravity.CENTER
            glassText(10f, tokens.text.tertiary)
        }
        pagerText.addView(gamePagerIndicator, LinearLayout.LayoutParams(-1, -2))
        pagerText.addView(gamePagerCount, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        pagerControls.addView(previous, LinearLayout.LayoutParams(dp(44), dp(44)))
        pagerControls.addView(pagerText, LinearLayout.LayoutParams(0, -2, 1f))
        pagerControls.addView(next, LinearLayout.LayoutParams(dp(44), dp(44)))
        gamePagerControls = pagerControls
        // 大屏上别让左右箭头跑到页面边缘、离卡牌很远：整行宽度跟着卡牌走。
        val pagerWidth = minOf(
            resources.displayMetrics.widthPixels - dp(44),
            gameCardWidthPx + dp(104),
        )
        addView(
            pagerControls,
            LinearLayout.LayoutParams(pagerWidth, -2).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            },
        )
        // 横屏纵向空间只够卡牌 + 圆点：分页箭头和状态文字会压到悬浮导航岛，
        // 这里直接收起；切牌仍可左右拖动完成。
        pagerControls.visibility = if (gamesLandscape) View.GONE else View.VISIBLE

        gameText = TextView(this@MainActivity).apply {
            text = "配对后加载游戏目录"
            glassText(10.5f, tokens.text.tertiary)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addView(gameText, LinearLayout.LayoutParams(-1, -2))
        gameText.visibility = if (gamesLandscape) View.GONE else View.VISIBLE
        renderGameCatalog(null, false, "")
    }

    /** 底部小圆点：当前位置用拉长的胶囊表示，比“1 / 5”更快读懂。 */
    private fun updateGameDots() {
        if (!::gameDots.isInitialized) return
        gameDots.removeAllViews()
        val count = gameCarouselItems.size
        if (count <= 0) return
        for (index in 0 until count) {
            val active = index == gameCarouselIndex
            val dot = View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(if (active) tokens.accent.strong else withAlpha(tokens.text.tertiary, 90))
                }
            }
            gameDots.addView(
                dot,
                LinearLayout.LayoutParams(if (active) dp(16) else dp(6), dp(6)).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                },
            )
        }
    }

    private fun renderGameCatalog(
        games: org.json.JSONArray?,
        ready: Boolean,
        blocker: String,
    ) {
        if (!::gameList.isInitialized) return
        gameButtons.clear()
        val available = if (games == null) 0 else games.length()
        if (available == 0) {
            gameCarouselItems = emptyList()
            gameGhosts.clear()
            gameList.removeAllViews()
            gameList.addView(buildGameEmptyCard(), gameCardLayoutParams())
            if (::gamePagerIndicator.isInitialized) gamePagerIndicator.text = ""
            if (::gamePagerCount.isInitialized) gamePagerCount.text = ""
            if (::gamePagerControls.isInitialized) gamePagerControls.visibility = View.GONE
            if (::gameDots.isInitialized) gameDots.visibility = View.GONE
            updateGameDots()
            gameText.text = blocker.ifBlank { "暂无可用游戏，请检查游戏伴侣插件" }
            return
        }
        if (::gamePagerControls.isInitialized) {
            gamePagerControls.visibility = if (gamesLandscape) View.GONE else View.VISIBLE
        }
        if (::gameDots.isInitialized) gameDots.visibility = View.VISIBLE
        gameText.text = if (ready) "已连接 · 左右切牌，点按卡牌开局" else blocker.ifBlank { "游戏房间暂未就绪" }
        gameCarouselItems = buildList {
            for (index in 0 until available) {
            val item = games?.optJSONObject(index) ?: continue
            val type = item.optString("game_type").trim()
            val label = item.optString("label").trim().ifBlank { type }
            val enabled = ready && item.optBoolean("enabled", false)
            val description = item.optString("description").trim()
            add(GameCarouselItem(type, label, description, enabled))
            }
        }
        gameCarouselIndex = gameCarouselIndex.coerceIn(0, gameCarouselItems.lastIndex)
        showGameCard(gameCarouselIndex, direction = 0)
    }

    private fun wrapGameIndex(index: Int): Int =
        ((index % gameCarouselItems.size) + gameCarouselItems.size) % gameCarouselItems.size

    private fun gameCardLayoutParams(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(gameCardWidthPx, gameCardHeightPx, Gravity.CENTER)

    private fun gameSlot(depth: Int): GameSlot = when (depth) {
        0 -> GameSlot(1f, 0f, 0f, 1f)
        1 -> GameSlot(.96f, dp(16).toFloat(), -2.2f, .95f)
        2 -> GameSlot(.92f, dp(30).toFloat(), 1.6f, .8f)
        else -> GameSlot(.88f, dp(44).toFloat(), 0f, 0f)
    }

    private fun applyGameSlot(view: View, depth: Int) {
        val slot = gameSlot(depth)
        view.scaleX = slot.scale
        view.scaleY = slot.scale
        view.translationY = slot.translateY
        view.rotation = slot.rotation
        view.alpha = slot.alpha
    }

    /** 按当前索引重建整副牌堆：两张牌背垫底，当前牌在最上。 */
    private fun rebuildGameDeck(index: Int) {
        gameList.removeAllViews()
        gameGhosts.clear()
        gameButtons.clear()
        if (gameCarouselItems.isEmpty()) return
        val target = wrapGameIndex(index)
        gameCarouselIndex = target
        val ghostCount = if (gameCarouselItems.size > 2) 2 else gameCarouselItems.size - 1
        for (depth in ghostCount downTo 1) {
            val ghost = buildGameCardBack()
            applyGameSlot(ghost, depth)
            gameGhosts.add(0, ghost)
            gameList.addView(ghost, gameCardLayoutParams())
        }
        val active = buildGameCard(gameCarouselItems[target])
        gameButtons.add(active)
        gameList.addView(active, gameCardLayoutParams())
    }

    /** 横屏三卡视图：左、中、右并排，中间是当前牌，两侧点按切换。 */
    private fun rebuildLandscapeDeck(index: Int) {
        gameList.removeAllViews()
        gameGhosts.clear()
        gameButtons.clear()
        if (gameCarouselItems.isEmpty()) return
        val target = wrapGameIndex(index)
        gameCarouselIndex = target
        if (gameCarouselItems.size < 3) {
            val only = buildGameCard(gameCarouselItems[target])
            gameButtons.add(only)
            gameList.addView(only, gameCardLayoutParams())
            return
        }
        val gap = dp(14)
        val offset = gameCardWidthPx * 0.94f + gap
        fun addSide(sideIndex: Int, direction: Int) {
            val card = buildGameCard(gameCarouselItems[sideIndex])
            card.scaleX = 0.9f
            card.scaleY = 0.9f
            card.alpha = 0.72f
            card.elevation = dp(4).toFloat()
            card.translationX = direction * offset
            // 三张卡都直接可点开局；中间卡只是当前高亮，不需要先“选中”。
            gameList.addView(card, gameCardLayoutParams())
        }
        addSide(wrapGameIndex(target - 1), -1)
        addSide(wrapGameIndex(target + 1), 1)
        val active = buildGameCard(gameCarouselItems[target])
        gameButtons.add(active)
        gameList.addView(active, gameCardLayoutParams())
    }

    /** 候选牌插到当前牌之下、牌背之上，保证遮挡关系正确。 */
    private fun addGameCardBehindActive(view: View) {
        val index = gameButtons.firstOrNull()?.let { gameList.indexOfChild(it) } ?: -1
        if (index >= 0) {
            gameList.addView(view, index, gameCardLayoutParams())
        } else {
            gameList.addView(view, gameCardLayoutParams())
        }
    }

    private fun showGameCard(index: Int, direction: Int = 1) {
        if (!::gameList.isInitialized || gameCarouselItems.isEmpty()) return
        if (direction != 0 && gameDragAnimating) return
        cancelGameDrag(immediate = true)
        val target = wrapGameIndex(index)
        if (gamesLandscape) {
            gameDragAnimating = false
            rebuildLandscapeDeck(target)
            updateGamePager(target)
            return
        }
        if (direction == 0 || gameList.width == 0 || Design.isReducedMotion(this)) {
            gameDragAnimating = false
            rebuildGameDeck(target)
        } else {
            advanceGameDeck(target, direction)
        }
        updateGamePager(target)
    }

    /** 同步卡牌下方的游戏名、序号与圆点；空目录时由调用方单独处理。 */
    private fun updateGamePager(target: Int) {
        if (!::gamePagerIndicator.isInitialized || target !in gameCarouselItems.indices) return
        gamePagerIndicator.text = gameCarouselItems[target].label
        if (::gamePagerCount.isInitialized) {
            gamePagerCount.text = "${target + 1} / ${gameCarouselItems.size}"
        }
        updateGameDots()
    }

    /** 程序化切牌（按钮触发）：与手势结束共用同一套飞出/弹入动效。 */
    private fun advanceGameDeck(target: Int, direction: Int) {
        val active = gameButtons.firstOrNull()
        val incoming = buildGameCard(gameCarouselItems[target])
        applyGameSlot(incoming, 1)
        addGameCardBehindActive(incoming)
        gameButtons.clear()
        gameButtons.add(incoming)
        gameCarouselIndex = target
        deepenGameGhosts()
        launchGameTransition(active, incoming, direction)
    }

    /** 当前牌飞出、候选牌弹到台前；结束后重建牌堆收敛中间态。 */
    private fun launchGameTransition(active: View?, next: View, direction: Int) {
        gameDragAnimating = true
        val flyDistance = (gameList.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) * 1.35f
        if (active != null && active !== next) {
            active.animate().cancel()
            active.animate()
                .translationX(direction * flyDistance)
                .rotation(direction * 16f)
                .alpha(0f)
                .setDuration(240L)
                .setInterpolator(Design.ExitInterpolator)
                .withEndAction { (active.parent as? ViewGroup)?.removeView(active) }
                .start()
        }
        next.animate().cancel()
        next.isClickable = true
        next.animate()
            .scaleX(1f).scaleY(1f).translationY(0f).rotation(0f).alpha(1f)
            .setDuration(360L)
            .setInterpolator(Design.SpringInterpolator)
            .withEndAction { settleGameDeck() }
            .start()
    }

    private fun deepenGameGhosts() {
        gameGhosts.forEachIndexed { index, ghost ->
            val slot = gameSlot(index + 2)
            ghost.animate().cancel()
            ghost.animate()
                .scaleX(slot.scale).scaleY(slot.scale)
                .translationY(slot.translateY)
                .rotation(slot.rotation)
                .alpha(slot.alpha)
                .setDuration(240L)
                .setInterpolator(Design.EnterInterpolator)
                .start()
        }
    }

    private fun restoreGameGhosts() {
        gameGhosts.forEachIndexed { index, ghost ->
            val slot = gameSlot(index + 1)
            ghost.animate().cancel()
            ghost.animate()
                .scaleX(slot.scale).scaleY(slot.scale)
                .translationY(slot.translateY)
                .rotation(slot.rotation)
                .alpha(slot.alpha)
                .setDuration(260L)
                .setInterpolator(Design.EnterInterpolator)
                .start()
        }
    }

    private fun settleGameDeck() {
        gameDragAnimating = false
        // 用户已开始下一次切牌时保持现场，由新一轮手势自行收敛。
        if (gameDragNext != null) return
        if (::gameList.isInitialized && gameCarouselItems.isNotEmpty()) {
            rebuildGameDeck(gameCarouselIndex)
        }
    }

    private fun prepareGameDrag(direction: Int) {
        if (gamesLandscape) return
        if (gameCarouselItems.size < 2 || gameDragNext != null || gameDragAnimating) return
        if (!::gameList.isInitialized || gameCardWidthPx <= 0) return
        val incoming = buildGameCard(gameCarouselItems[wrapGameIndex(gameCarouselIndex + direction)])
        applyGameSlot(incoming, 1)
        incoming.isClickable = false
        addGameCardBehindActive(incoming)
        gameDragNext = incoming
        gameDragDirection = direction
        deepenGameGhosts()
    }

    private fun updateGameDrag(dx: Float) {
        val next = gameDragNext ?: return
        val active = gameButtons.firstOrNull() ?: return
        val width = gameCardWidthPx.toFloat()
        if (width <= 0f) return
        val progress = (kotlin.math.abs(dx) / (width * 0.95f)).coerceIn(0f, 1f)
        active.translationX = dx
        active.rotation = (dx / width).coerceIn(-0.3f, 0.3f) * 32f
        val squeeze = 1f - progress * 0.03f
        active.scaleX = squeeze
        active.scaleY = squeeze
        // 候选牌从牌背位置随进度抬升到台前。
        val base = gameSlot(1)
        next.scaleX = base.scale + (1f - base.scale) * progress
        next.scaleY = next.scaleX
        next.translationY = base.translateY * (1f - progress)
        next.rotation = base.rotation * (1f - progress)
        next.alpha = base.alpha + (1f - base.alpha) * progress
    }

    private fun finishGameDrag() {
        val next = gameDragNext ?: return
        val active = gameButtons.firstOrNull()
        val direction = gameDragDirection
        gameDragNext = null
        gameDragDirection = 0
        val target = wrapGameIndex(gameCarouselIndex + direction)
        gameCarouselIndex = target
        gameButtons.clear()
        gameButtons.add(next)
        launchGameTransition(active, next, direction)
        updateGamePager(target)
    }

    private fun cancelGameDrag(immediate: Boolean = false) {
        val next = gameDragNext ?: return
        val active = gameButtons.firstOrNull()
        gameDragNext = null
        gameDragDirection = 0
        if (immediate) {
            next.animate().cancel()
            gameList.removeView(next)
            active?.animate()?.cancel()
            active?.let {
                it.translationX = 0f
                it.rotation = 0f
                it.scaleX = 1f
                it.scaleY = 1f
                it.alpha = 1f
            }
            gameGhosts.forEachIndexed { index, ghost ->
                ghost.animate().cancel()
                applyGameSlot(ghost, index + 1)
            }
            gameDragAnimating = false
        } else {
            gameDragAnimating = true
            active?.animate()?.cancel()
            active?.animate()
                ?.translationX(0f)?.rotation(0f)?.scaleX(1f)?.scaleY(1f)?.alpha(1f)
                ?.setDuration(280L)
                ?.setInterpolator(Design.SpringInterpolator)
                ?.start()
            val slot = gameSlot(1)
            next.animate().cancel()
            next.animate()
                .scaleX(slot.scale).scaleY(slot.scale)
                .translationY(slot.translateY)
                .rotation(slot.rotation)
                .alpha(0f)
                .setDuration(220L)
                .setInterpolator(Design.EnterInterpolator)
                .withEndAction {
                    gameList.removeView(next)
                    gameDragAnimating = false
                }
                .start()
            restoreGameGhosts()
        }
    }

    /** 集换式卡牌：类别徽章、编号、画面区、铭牌与操作提示，配合拖拽切牌手势。 */
    private fun buildGameCard(item: GameCarouselItem): View {
        // V2 7.x 的游戏类型带 native_v2: 前缀，前缀只用于服务端路由，卡面按真实类型取图形。
        val typeKey = item.type.lowercase(Locale.US).removePrefix("native_v2:")
        val icon = when (typeKey) {
            "xiangqi", "gomoku", "tictactoe" -> R.drawable.ic_action_work
            "turtle_soup" -> R.drawable.ic_action_watch
            "pig_dice" -> R.drawable.ic_action_call
            "draw_guess" -> R.drawable.ic_action_work
            "blackjack" -> R.drawable.ic_action_link
            else -> R.drawable.ic_nav_game
        }
        val palette = when (typeKey) {
            "xiangqi" -> intArrayOf(Color.rgb(66, 52, 38), Color.rgb(150, 102, 58))
            "turtle_soup" -> intArrayOf(Color.rgb(30, 56, 70), Color.rgb(54, 112, 120))
            "pig_dice" -> intArrayOf(Color.rgb(70, 44, 64), Color.rgb(140, 72, 100))
            "draw_guess" -> intArrayOf(Color.rgb(42, 56, 80), Color.rgb(66, 112, 144))
            "tictactoe" -> intArrayOf(Color.rgb(54, 66, 44), Color.rgb(110, 138, 74))
            "blackjack" -> intArrayOf(Color.rgb(48, 34, 40), Color.rgb(126, 62, 70))
            else -> intArrayOf(Color.rgb(18, 58, 62), Color.rgb(32, 128, 118))
        }
        val category = when (typeKey) {
            "gomoku", "xiangqi", "tictactoe" -> "棋盘"
            "turtle_soup" -> "推理"
            "pig_dice" -> "骰子"
            "draw_guess" -> "创作"
            "blackjack" -> "牌局"
            else -> "游戏"
        }
        val ordinal = when (typeKey) {
            "xiangqi" -> "Nº 02"
            "tictactoe" -> "Nº 03"
            "turtle_soup" -> "Nº 04"
            "pig_dice" -> "Nº 05"
            "blackjack" -> "Nº 06"
            "draw_guess" -> "Nº 07"
            else -> "Nº 01"
        }
        val cardCornerRadius = dp(24).toFloat()
        val card = FrameLayout(this).apply {
            elevation = dp(12).toFloat()
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, palette).apply {
                cornerRadius = cardCornerRadius
                setStroke(dp(2), withAlpha(tokens.glass.strokeRgb, 150))
            }
            contentDescription = "${item.label}，${item.description.ifBlank { "和 Bot 开始一局游戏" }}"
            setOnClickListener { createGameRoom(item.type, item.label) }
        }
        var downX = 0f
        var downY = 0f
        var dragging = false
        var tracker: VelocityTracker? = null
        card.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    dragging = false
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain()
                    tracker?.addMovement(event)
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(event)
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!dragging && kotlin.math.abs(dx) > dp(8) && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        dragging = true
                        val direction = if (dx < 0f) 1 else -1
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        prepareGameDrag(direction)
                    }
                    if (dragging) {
                        updateGameDrag(dx)
                        true
                    } else false
                }
                MotionEvent.ACTION_UP -> {
                    tracker?.addMovement(event)
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    tracker?.recycle()
                    tracker = null
                    val dx = event.x - downX
                    if (dragging) {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        val width = gameCardWidthPx.takeIf { it > 0 } ?: view.width
                        val threshold = maxOf(dp(64).toFloat(), width * .3f)
                        val flingVelocity = dp(1000).toFloat()
                        if (kotlin.math.abs(dx) >= threshold || kotlin.math.abs(vx) >= flingVelocity) {
                            finishGameDrag()
                        } else {
                            cancelGameDrag()
                        }
                        true
                    } else {
                        view.performClick()
                        true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    tracker?.recycle()
                    tracker = null
                    if (dragging) {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        cancelGameDrag()
                    }
                    true
                }
                else -> false
            }
        }
        // 斜向高光扫过卡面，营造卡牌反光质感；不参与交互。
        val sheen = View(this).apply {
            isClickable = false
            background = GradientDrawable(GradientDrawable.Orientation.BL_TR, intArrayOf(
                withAlpha(tokens.glass.overlayRgb, 0),
                withAlpha(tokens.glass.overlayRgb, 14),
                withAlpha(tokens.glass.overlayRgb, 46),
                withAlpha(tokens.glass.overlayRgb, 8),
            )).apply { cornerRadius = cardCornerRadius }
        }
        card.addView(sheen, FrameLayout.LayoutParams(-1, -1))
        // 卡牌双描边内框
        val innerFrame = View(this).apply {
            isClickable = false
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), withAlpha(tokens.glass.strokeRgb, 72))
            }
        }
        card.addView(innerFrame, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(8), dp(8), dp(8), dp(8))
        })
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = false
            setPadding(dp(20), dp(14), dp(20), dp(16))
        }
        card.addView(content, FrameLayout.LayoutParams(-1, -1))
        // 顶部：类别徽章 + 编号
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
        }
        val categoryChip = TextView(this).apply {
            text = category
            glassText(10f, tokens.text.primary, true)
            letterSpacing = .1f
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(4), dp(11), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat()
                setColor(withAlpha(tokens.glass.overlayRgb, 52))
                setStroke(dp(1), withAlpha(tokens.glass.strokeRgb, 64))
            }
        }
        val ordinalTag = TextView(this).apply {
            text = ordinal
            glassText(10f, tokens.text.secondary, true)
            letterSpacing = .14f
            gravity = Gravity.END
        }
        header.addView(categoryChip, LinearLayout.LayoutParams(-2, -2))
        header.addView(ordinalTag, LinearLayout.LayoutParams(0, -2, 1f).apply { gravity = Gravity.END })
        content.addView(header, LinearLayout.LayoutParams(-1, -2))
        // 中央画面区：底纹水印 + 光环 + 主图标
        val art = FrameLayout(this).apply { isClickable = false }
        val watermark = ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(withAlpha(tokens.glass.overlayRgb, 26))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            isClickable = false
        }
        art.addView(watermark, FrameLayout.LayoutParams(dp(170), dp(170), Gravity.CENTER))
        val halo = View(this).apply {
            isClickable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(withAlpha(tokens.glass.overlayRgb, 24))
                setStroke(dp(1), withAlpha(tokens.glass.strokeRgb, 58))
            }
        }
        art.addView(halo, FrameLayout.LayoutParams(dp(146), dp(146), Gravity.CENTER))
        val iconView = ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(tokens.text.primary)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            isClickable = false
        }
        art.addView(iconView, FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER))
        content.addView(art, LinearLayout.LayoutParams(-1, 0, 1f))
        // 铭牌区：分隔线 + 名称 + 描述
        val divider = View(this).apply {
            isClickable = false
            setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 64))
        }
        content.addView(divider, LinearLayout.LayoutParams(dp(64), dp(1)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val title = TextView(this).apply {
            text = item.label
            glassText(22f, tokens.text.primary, true)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            letterSpacing = .02f
        }
        content.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(11) })
        val description = TextView(this).apply {
            text = item.description.ifBlank { "和 Bot 开始一局游戏" }
            glassText(12f, tokens.text.secondary)
            gravity = Gravity.CENTER
            maxLines = 2
            setLineSpacing(0f, 1.2f)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        content.addView(description, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        // 底部：状态指示 + 操作提示
        val statusDot = View(this).apply {
            isClickable = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (item.enabled) tokens.accent.strong else tokens.text.tertiary)
            }
        }
        val status = TextView(this).apply {
            text = if (item.enabled) "准备开始" else "暂不可用"
            glassText(10.5f, if (item.enabled) tokens.text.primary else tokens.text.tertiary, true)
        }
        val statusCluster = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
        }
        statusCluster.addView(statusDot, LinearLayout.LayoutParams(dp(6), dp(6)))
        statusCluster.addView(status, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        val action = TextView(this).apply {
            text = if (item.enabled) "开始 →" else "等待服务"
            if (item.enabled) {
                glassText(11f, tokens.text.onAccent, true)
                gravity = Gravity.CENTER
                setPadding(dp(11), dp(5), dp(11), dp(5))
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(tokens.accent.base)
                }
            } else {
                glassText(10.5f, tokens.text.tertiary, true)
            }
        }
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
        }
        footer.addView(statusCluster, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(action, LinearLayout.LayoutParams(-2, -2))
        content.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        if (!item.enabled) {
            // 不可用时整体压暗，配合“等待服务”文案
            val scrim = View(this).apply {
                isClickable = false
                background = GradientDrawable().apply {
                    cornerRadius = cardCornerRadius
                    setColor(ThemeSettings.strongSurfaceTint(this@MainActivity))
                }
            }
            card.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        }
        card.isEnabled = item.enabled
        return card
    }

    /** 牌背：堆叠在主卡之后，暗示牌堆中还有下一张。 */
    private fun buildGameCardBack(): View = FrameLayout(this).apply {
        isClickable = false
        isFocusable = false
        elevation = dp(5).toFloat()
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
            withAlpha(tokens.accent.base, 38), withAlpha(tokens.accent.base, 72),
        )).apply {
            cornerRadius = dp(24).toFloat()
            setStroke(dp(2), withAlpha(tokens.accent.base, 84))
        }
        val innerFrame = View(this@MainActivity).apply {
            isClickable = false
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), withAlpha(tokens.accent.base, 48))
            }
        }
        addView(innerFrame, FrameLayout.LayoutParams(-1, -1).apply {
            setMargins(dp(8), dp(8), dp(8), dp(8))
        })
        val emblem = ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_nav_game)
            setColorFilter(tokens.text.disabled)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            isClickable = false
        }
        addView(emblem, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
    }

    /** 牌堆为空时的占位卡：保持卡牌尺寸，让页面骨架不塌。 */
    private fun buildGameEmptyCard(): View = FrameLayout(this).apply {
        background = GlassSurface(this@MainActivity).apply {
            configure(Design.RADIUS_CARD_DP, ThemeSettings.surfaceTint(this@MainActivity))
        }
        elevation = dp(6).toFloat()
        contentDescription = "暂无可用游戏"
        val column = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        column.addView(ImageView(this@MainActivity).apply {
            setImageResource(R.drawable.ic_nav_game)
            setColorFilter(withAlpha(tokens.text.tertiary, 160))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        column.addView(TextView(this@MainActivity).apply {
            text = "还没有可用的游戏"
            glassText(17f, tokens.text.primary, true)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
        }, LinearLayout.LayoutParams(-1, -2))
        column.addView(TextView(this@MainActivity).apply {
            text = "在电脑上启用游戏伴侣插件后，\n这里会出现可以开的牌。"
            glassText(12f, tokens.text.secondary)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        }, LinearLayout.LayoutParams(-1, -2))
        addView(column, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildLocationPage(): View = pageScaffold("", "").apply {
        getChildAt(0).visibility = View.GONE
        getChildAt(1).visibility = View.GONE
        if (!BuildConfig.ENABLE_LOCATION_SHARING) {
            addView(TextView(this@MainActivity).apply { text = "当前安装版本未启用位置能力"; glassText(14f) })
            locationText = TextView(this@MainActivity)
            locationSwitch = Switch(this@MainActivity)
            foregroundLocationHint = TextView(this@MainActivity)
            locationLabelEdit = EditText(this@MainActivity)
            sceneNameText = TextView(this@MainActivity)
            sceneDetailText = TextView(this@MainActivity)
            sceneMetaText = TextView(this@MainActivity)
            placesChips = LinearLayout(this@MainActivity)
            diagFixValue = TextView(this@MainActivity)
            diagUploadValue = TextView(this@MainActivity)
            diagSourceValue = TextView(this@MainActivity)
            diagErrorRow = View(this@MainActivity)
            diagErrorValue = TextView(this@MainActivity)
            locationShareCard = View(this@MainActivity).apply { visibility = View.GONE }
            locationNoteSection = View(this@MainActivity).apply { visibility = View.GONE }
            locationNoteField = View(this@MainActivity).apply { visibility = View.GONE }
            locationTimeline = LocationTimelineView(this@MainActivity)
            locationRadar = LocationRadarView(this@MainActivity)
            timelineDistanceValue = TextView(this@MainActivity)
            timelinePointsValue = TextView(this@MainActivity)
            timelineStayValue = TextView(this@MainActivity)
            diagLed = View(this@MainActivity)
            locationDistances = LinearLayout(this@MainActivity)
            locationEvents = LinearLayout(this@MainActivity)
            return@apply
        }

        // 位置主信息采用居中排版，避免左侧图标和卡片式堆叠。
        val hero = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(8), dp(8), dp(10))
            background = null
        }
        val heroColumn = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        sceneNameText = TextView(this@MainActivity).apply {
            text = "等待定位"
            glassText(31f, tokens.text.primary, true)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        heroColumn.addView(sceneNameText)
        sceneDetailText = TextView(this@MainActivity).apply {
            text = "等待定位数据"
            glassText(12f, tokens.text.tertiary)
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        }
        heroColumn.addView(sceneDetailText)
        sceneMetaText = TextView(this@MainActivity).apply {
            glassText(11.5f, tokens.text.secondary)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(3), 0, 0)
        }
        heroColumn.addView(sceneMetaText)
        hero.addView(heroColumn, LinearLayout.LayoutParams(-1, -2))
        addView(hero)
        addView(View(this@MainActivity).apply {
            setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 42))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(16) })
        // 陪伴雷达：以自己为中心的本地方位图，不加载任何地图数据。
        locationRadar = LocationRadarView(this@MainActivity).apply {
            contentDescription = "陪伴雷达，以自己为中心显示已保存地点的方位与距离"
        }
        addView(locationRadar, LinearLayout.LayoutParams(-1, dp(258)))
        addView(TextView(this@MainActivity).apply {
            text = "本地绘制 · 不含地图数据"
            glassText(9.5f, withAlpha(tokens.text.tertiary, 170))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(4))
        })
        refreshLocationSceneText()

        val shareCard = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(14))
            background = glassPanel(this@MainActivity)
        }
        val switchRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val foregroundColumn = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        foregroundColumn.addView(TextView(this@MainActivity).apply {
            text = "前台共享位置"
            glassText(16f, tokens.text.primary, true)
        })
        foregroundLocationHint = TextView(this@MainActivity).apply {
            text = "应用打开期间向 Bot 上报当前位置"
            glassText(11.5f, tokens.text.secondary)
            setPadding(0, dp(3), 0, 0)
        }
        foregroundColumn.addView(foregroundLocationHint)
        switchRow.addView(foregroundColumn, LinearLayout.LayoutParams(0, -2, 1f))
        locationSwitch = Switch(this@MainActivity).apply {
            applyAccentTint()
            setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
                if (syncingForegroundLocationSwitch) return@setOnCheckedChangeListener
                if (checked) {
                    if (LocationShareService.isRunning()) {
                        // 持续共享已覆盖前台场景；开启前台开关只会降级断流，直接拒绝
                        syncingForegroundLocationSwitch = true
                        locationSwitch.isChecked = false
                        syncingForegroundLocationSwitch = false
                        toast("持续共享运行中，已包含前台场景")
                        return@setOnCheckedChangeListener
                    }
                    requestLocationPermission()
                } else {
                    stopLocationUpdates("位置共享已关闭")
                    if (!LocationShareService.isRunning()) gateway.revokeLocation { }
                }
            }
        }
        switchRow.addView(locationSwitch)
        shareCard.addView(switchRow)
        val divider = View(this@MainActivity).apply {
            setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 34))
        }
        shareCard.addView(divider, LinearLayout.LayoutParams(-1, dp(1)))
        val continuousRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val continuousColumn = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        continuousColumn.addView(TextView(this@MainActivity).apply {
            text = "持续共享位置"
            glassText(16f, tokens.text.primary, true)
        })
        continuousColumn.addView(TextView(this@MainActivity).apply {
            text = "开启后前台与后台都会上报，可随时停止"
            glassText(11.5f, tokens.text.secondary)
            setPadding(0, dp(3), 0, 0)
        })
        continuousRow.addView(continuousColumn, LinearLayout.LayoutParams(0, -2, 1f))
        continuousLocationSwitch = Switch(this@MainActivity).apply {
            isChecked = LocationShareService.isRunning()
            applyAccentTint()
            setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
                if (syncingContinuousLocationSwitch) return@setOnCheckedChangeListener
                if (checked) {
                    // 持续共享本身包含前台场景；如果前台开关原本是开的，保持它的选中态，
                    // 只停掉 Activity 自己的定位监听，避免同一位置重复上报。
                    stopLocationUpdates("")
                    requestContinuousLocationSharing()
                } else {
                    LocationShareService.stop(this@MainActivity)
                    window.decorView.postDelayed({ syncForegroundLocationAvailability() }, 400L)
                }
            }
        }
        continuousRow.addView(continuousLocationSwitch)
        shareCard.addView(continuousRow)
        // 共享开关属于隐私与权限设置，不在位置概览中重复展示。
        locationShareCard = shareCard
        syncForegroundLocationAvailability()

        val actions = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        actions.addView(primaryButton(this@MainActivity, "标记当前位置") { saveCurrentPlace() },
            LinearLayout.LayoutParams(0, dp(52), 1f))
        actions.addView(secondaryButton(this@MainActivity, "地点管理") {
            startActivity(Intent(this@MainActivity, PlaceManagerActivity::class.java))
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginStart = dp(10) })

        val chipsScroll = android.widget.HorizontalScrollView(this@MainActivity).apply {
            isHorizontalScrollBarEnabled = false
        }
        placesChips = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        chipsScroll.addView(placesChips)
        renderPlacesChips()

        addView(sectionLabel(this@MainActivity, "附近地点"))
        addView(placeVisibleRangeRow())
        val coordinateCard = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = null
        }
        locationDistances = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        coordinateCard.addView(locationDistances)
        addView(coordinateCard)
        refreshLocationDistances()
        addView(View(this@MainActivity).apply {
            setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 34))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10) })

        addView(sectionLabel(this@MainActivity, "今日轨迹"))
        // 当日摘要：里程 / 记录点 / 最近停留
        val statsCard = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10), dp(6), dp(10))
            background = glassPanel(this@MainActivity)
        }
        val distanceColumn = timelineStatColumn("移动距离")
        timelineDistanceValue = distanceColumn.second
        statsCard.addView(distanceColumn.first, LinearLayout.LayoutParams(0, -2, 1f))
        val pointsColumn = timelineStatColumn("记录点")
        timelinePointsValue = pointsColumn.second
        statsCard.addView(pointsColumn.first, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        val stayColumn = timelineStatColumn("最近停留")
        timelineStayValue = stayColumn.second
        statsCard.addView(stayColumn.first, LinearLayout.LayoutParams(0, -2, 1.3f).apply { marginStart = dp(8) })
        addView(statsCard)
        locationTimeline = LocationTimelineView(this@MainActivity).apply {
            contentDescription = "今日位置轨迹"
            background = null
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minimumHeight = dp(168)
        }
        addView(locationTimeline, LinearLayout.LayoutParams(-1, dp(206)))

        addView(sectionLabel(this@MainActivity, "地点事件"))
        locationEvents = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = null
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        addView(locationEvents)
        refreshLocationTimeline()
        addView(View(this@MainActivity).apply {
            setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 34))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(12) })

        locationNoteSection = sectionLabel(this@MainActivity, "活动备注")
        locationLabelEdit = glassEditText(this@MainActivity, "例如 开会中（不参与位置判断）")
        locationLabelEdit.setText(locationScenePrefs.stringCompat("custom_note"))
        locationNoteField = locationLabelEdit

        val detailCard = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(14))
            background = null
        }
        detailCard.addView(sectionLabel(this@MainActivity, "上报遥测"))
        locationText = TextView(this@MainActivity).apply {
            text = "关闭 · 前台共享或持续共享均可随时停止"
            glassText(12.5f, tokens.text.secondary)
            gravity = Gravity.END
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        // 状态行：LED 呼吸灯亮起表示正在上报
        val statusRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(7), dp(2), dp(7))
        }
        diagLed = View(this@MainActivity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(tokens.text.tertiary)
            }
        }
        statusRow.addView(diagLed, LinearLayout.LayoutParams(dp(8), dp(8)))
        statusRow.addView(TextView(this@MainActivity).apply {
            text = "状态"
            glassText(12.5f, tokens.text.secondary)
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        statusRow.addView(locationText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        detailCard.addView(statusRow)
        diagFixValue = detailValue()
        detailCard.addView(detailRow("最后定位", diagFixValue))
        diagUploadValue = detailValue()
        detailCard.addView(detailRow("最后上报", diagUploadValue))
        diagSourceValue = detailValue()
        detailCard.addView(detailRow("来源与精度", diagSourceValue))
        // 最近错误：警示条形态，平时隐藏
        diagErrorRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(tokens.status.errorBg)
                setStroke(dp(1), withAlpha(tokens.status.errorText, 60))
            }
            visibility = View.GONE
        }.also { strip ->
            strip.addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(tokens.status.errorText)
                }
            }, LinearLayout.LayoutParams(dp(3), dp(18)))
            strip.addView(TextView(this@MainActivity).apply {
                text = "最近错误"
                glassText(11f, tokens.status.errorText, true)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            diagErrorValue = TextView(this@MainActivity).apply {
                glassText(11.5f, tokens.status.errorText)
                typeface = android.graphics.Typeface.MONOSPACE
                gravity = Gravity.END
            }
            strip.addView(diagErrorValue, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        }
        detailCard.addView(diagErrorRow)
        addView(detailCard)
        refreshLocationDiagnosticText()

        // 页面底部只保留用户操作与地点入口，首屏信息保持干净。
        addView(sectionLabel(this@MainActivity, "操作"))
        addView(actions, LinearLayout.LayoutParams(-1, -2))
        addView(sectionLabel(this@MainActivity, "已保存地点"))
        addView(chipsScroll, LinearLayout.LayoutParams(-1, dp(44)))
    }

    private fun detailValue(): TextView = TextView(this).apply {
        glassText(12.5f, tokens.text.secondary)
        typeface = android.graphics.Typeface.MONOSPACE
        gravity = Gravity.END
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    /** 摘要统计列：小标签 + 等宽大数字。返回整列与数值 TextView。 */
    private fun timelineStatColumn(label: String): Pair<View, TextView> {
        val value = TextView(this).apply {
            glassText(15f, tokens.text.primary, true)
            typeface = android.graphics.Typeface.MONOSPACE
            text = "—"
            setPadding(0, dp(3), 0, 0)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(TextView(this@MainActivity).apply {
                text = label
                glassText(9.5f, tokens.text.tertiary, true)
            })
            addView(value)
        }
        return column to value
    }

    private fun detailRow(label: String, value: TextView): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(7), dp(2), dp(7))
        addView(TextView(this@MainActivity).apply {
            text = label
            glassText(12f, tokens.text.secondary)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(value, LinearLayout.LayoutParams(0, -2, 1.7f))
    }

    /** 已保存地点用轻量文字导航展示，避免把信息拆成一排卡片。 */
    private fun renderPlacesChips() {
        if (!::placesChips.isInitialized) return
        placesChips.removeAllViews()
        val places = savedPlaces()
        if (places.isEmpty()) {
            placesChips.addView(TextView(this).apply {
                text = "尚未标记 · 可在上方保存常用位置"
                glassText(12f, tokens.text.secondary)
                setPadding(dp(2), dp(8), 0, dp(8))
            })
            return
        }
        places.take(8).forEach { place ->
            val chip = TextView(this).apply {
                text = place.name
                glassText(12.5f, tokens.text.primary, true)
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(8), dp(18), dp(8))
            }
            placesChips.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
    }

    private fun buildSettingsPage(): View = pageScaffold(
        "设置",
        "星愿 v${BuildConfig.VERSION_NAME} · ${if (gateway.isPaired()) "已连接" else "尚未连接"}",
    ).apply {
        // 连接状态置顶：一眼看到连没连上，配对表单点开才展开
        addView(buildConnectionStatusCard())

        addView(settingsGroupLabel(this@MainActivity, "陪伴"))
        addView(buildCompanionCard())

        addView(settingsGroupLabel(this@MainActivity, "外观"))
        addView(buildAppearanceCard())

        addView(settingsGroupLabel(this@MainActivity, "功能"))
        if (BuildConfig.ENABLE_LOCATION_SHARING) {
            val locationCard = settingsCard(this@MainActivity)
            locationCard.addView(locationShareCard)
            // 备注随定位共享开关显隐，由 locationShareCard 自己控制
            locationCard.addView(locationNoteSection)
            locationCard.addView(
                locationNoteField,
                LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(10) },
            )
            locationCard.addView(
                settingsRow(
                    this@MainActivity,
                    title = "常用地点",
                    subtitle = "管理记住的地点与别名",
                    iconResource = R.drawable.ic_setting_location,
                    iconTint = Color.rgb(120, 170, 224),
                ) { startActivity(Intent(this@MainActivity, PlaceManagerActivity::class.java)) },
            )
            addView(locationCard)
        }
        val privacyCard = settingsCard(this@MainActivity)
        privacyCard.addView(buildActivitySummaryRow())
        privacyCard.addView(buildActivityPrivacyRow())
        addView(privacyCard)

        addView(settingsGroupLabel(this@MainActivity, "关于"))
        val aboutCard = settingsCard(this@MainActivity)
        aboutCard.addView(TextView(this@MainActivity).apply {
            text = "摄像头和麦克风仅由内置视频通话页按需申请；位置仅在前台手动共享。"
            glassText(11f, tokens.text.tertiary)
            setLineSpacing(0f, 1.2f)
            setPadding(dp(8), dp(4), dp(8), dp(8))
        })
        aboutCard.addView(
            settingsRow(
                this@MainActivity,
                title = "隐私与数据说明",
                subtitle = "查看收集了什么、存在哪里、保留多久",
                iconResource = R.drawable.ic_setting_activity,
                iconTint = tokens.accent.strong,
            ) { startActivity(Intent(this@MainActivity, PrivacyActivity::class.java)) },
        )
        aboutCard.addView(
            settingsRow(
                this@MainActivity,
                title = "版本",
                value = "${BuildConfig.VERSION_NAME} · 2026.08",
                chevron = false,
            ),
        )
        aboutCard.addView(
            settingsRow(
                this@MainActivity,
                title = "断开配对并清除数据",
                subtitle = "清除本机保存的连接与令牌，需要重新配对",
                danger = true,
                chevron = false,
            ) { confirmDisconnect() },
        )
        addView(aboutCard)
    }

    // ------------------------------------------------------------------
    // 设置页 · 连接状态（置顶 + 表单按需展开）
    // ------------------------------------------------------------------

    private fun buildConnectionStatusCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = GlassSurface(this@MainActivity).apply {
            configure(Design.RADIUS_CARD_DP, tokens.accent.soft, tokens.glass.strokeStrong)
        }

        val header = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(View(this@MainActivity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (gateway.isPaired()) tokens.status.okText else tokens.text.disabled)
            }
        }, LinearLayout.LayoutParams(dp(9), dp(9)))
        val column = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        connectionStatusText = TextView(this@MainActivity).apply {
            text = if (gateway.isPaired()) "已连接 · ${gateway.userId}" else "尚未连接"
            glassText(14.5f, tokens.text.primary, true)
            setPadding(dp(11), 0, 0, 0)
        }
        column.addView(connectionStatusText!!)
        column.addView(TextView(this@MainActivity).apply {
            text = gateway.baseUrl.ifBlank { "还没有填写网关地址" }
            glassText(11f, tokens.text.secondary)
            setPadding(dp(11), dp(2), 0, 0)
        })
        header.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(TextView(this@MainActivity).apply {
            text = "›"
            glassText(20f, tokens.text.secondary)
        })
        header.setOnClickListener { toggleConnectionFields() }
        header.pressScale(0.985f)
        addView(header)

        connectionFields = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        baseEdit = glassEditText(this@MainActivity, "例如 http://电脑组网 IP:6322").apply {
            setText(gateway.baseUrl)
        }
        connectionFields.addView(baseEdit, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
        pairingEdit = glassEditText(this@MainActivity, "重新配对时填写新令牌", password = true)
        connectionFields.addView(pairingEdit, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        userEdit = glassEditText(this@MainActivity, "AstrBot 用户 ID").apply { setText(gateway.userId) }
        connectionFields.addView(userEdit, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        connectionText = TextView(this@MainActivity).apply {
            text = if (gateway.isPaired()) "已配对 · ${gateway.userId}" else "尚未配对"
            glassText(12f, tokens.text.secondary)
            setPadding(0, dp(12), 0, dp(8))
        }
        connectionFields.addView(connectionText)
        pairButton = primaryButton(
            this@MainActivity,
            if (gateway.isPaired()) "使用新令牌重新配对" else "配对并同步",
        ) { pair() }
        connectionFields.addView(pairButton, LinearLayout.LayoutParams(-1, dp(50)))
        addView(connectionFields, LinearLayout.LayoutParams(-1, -2))

        addView(TextView(this@MainActivity).apply {
            text = "连不上？查看排查步骤"
            glassText(12f, tokens.accent.strong, true)
            setPadding(0, dp(12), 0, dp(2))
            setOnClickListener { showConnectionHelp() }
            pressScale(0.97f)
        })
    }

    private fun toggleConnectionFields() {
        connectionFieldsExpanded = !connectionFieldsExpanded
        animateExpand(connectionFields, connectionFieldsExpanded)
    }

    /** 带高度过渡的展开/收起，避免卡片高度突然跳变。 */
    private fun animateExpand(view: View, expand: Boolean) {
        val parent = view.parent as? View ?: return
        view.measure(
            View.MeasureSpec.makeMeasureSpec(parent.width.coerceAtLeast(1), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val target = view.measuredHeight
        if (Design.isReducedMotion(this)) {
            view.visibility = if (expand) View.VISIBLE else View.GONE
            return
        }
        if (expand) view.visibility = View.VISIBLE
        val animator = android.animation.ValueAnimator.ofInt(if (expand) 0 else view.height, target)
        animator.duration = Design.DURATION_NORMAL_MS
        animator.interpolator = if (expand) Design.EnterInterpolator else Design.ExitInterpolator
        animator.addUpdateListener { animation ->
            view.layoutParams.height = animation.animatedValue as Int
            view.requestLayout()
        }
        animator.addListener(object : android.animation.Animator.AnimatorListener {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                view.layoutParams.height = -2
                if (!expand) view.visibility = View.GONE
                view.requestLayout()
            }
            override fun onAnimationCancel(animation: android.animation.Animator) = Unit
            override fun onAnimationRepeat(animation: android.animation.Animator) = Unit
            override fun onAnimationStart(animation: android.animation.Animator) = Unit
        })
        animator.start()
    }

    /** 原来堆在网关卡里的一整篇连接教程，收进面板按需查看。 */
    private fun showConnectionHelp(detail: String = homeConnectionIssue) {
        GlassSheet(this).title("连接排查").apply {
            if (detail.isNotBlank()) {
                message("当前问题：$detail\n\n")
            }
            message(
                "同一局域网 / Tailscale、ZeroTier：填写电脑组网 IP，例如 http://100.x.x.x:6322。\n\n" +
                    "跨网络或公网：使用 HTTPS 反向代理或安全隧道。\n\n" +
                    "仅本机测试：127.0.0.1 只能电脑本机访问，手机不能填写；0.0.0.0 也不是手机连接地址。\n\n" +
                    "一起功能一直连接中：确认填写的是移动网关地址和端口（不是 Together 直连端口），" +
                    "服务端已开启统一房间代理，一起房间服务和实时共处模型正在运行。修改后重启网关并重新打开房间。",
            )
            neutralButton("立即刷新") { sheet ->
                refreshFromHome()
                sheet.requestDismiss()
            }
            negativeButton("关闭") { }
        }.show()
    }

    // ------------------------------------------------------------------
    // 设置页 · 外观
    // ------------------------------------------------------------------

    private fun buildAppearanceCard(): LinearLayout = settingsCard(this).apply {
        val swatch = View(this@MainActivity).apply {
            background = GradientDrawable().apply {
                val palette = ThemeSettings.palette(this@MainActivity)
                orientation = GradientDrawable.Orientation.TL_BR
                setColors(intArrayOf(palette.middle, palette.start, palette.accent.base))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), withAlpha(tokens.glass.strokeRgb, 60))
            }
        }
        val themeRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(52)
            background = settingsRowBackground(this@MainActivity)
        }
        themeRow.addView(swatch, LinearLayout.LayoutParams(dp(28), dp(28)))
        themeRowLabel = TextView(this@MainActivity).apply {
            text = "主题 · ${themeLabel()}"
            glassText(14.5f, tokens.text.primary)
            setPadding(dp(12), 0, 0, 0)
        }
        themeRow.addView(themeRowLabel, LinearLayout.LayoutParams(0, -2, 1f))
        themeRow.addView(TextView(this@MainActivity).apply {
            text = "›"
            glassText(20f, tokens.text.secondary)
        })
        themeRow.setOnClickListener { chooseTheme() }
        themeRow.pressScale(0.985f)
        addView(themeRow)

        val backgroundRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(52)
            background = settingsRowBackground(this@MainActivity)
            setOnClickListener { chooseBackgrounds() }
        }
        backgroundRow.addView(TextView(this@MainActivity).apply {
            text = "日间 / 夜间背景"
            glassText(14.5f, tokens.text.primary)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        backgroundRow.addView(TextView(this@MainActivity).apply {
            text = "${if (ThemeSettings.hasCustomBackground(this@MainActivity, ThemeMode.LIGHT)) "日间已设置" else "日间默认"} · ${if (ThemeSettings.hasCustomBackground(this@MainActivity, ThemeMode.DARK)) "夜间已设置" else "夜间默认"}"
            glassText(11.5f, tokens.text.secondary)
            setPadding(0, 0, dp(10), 0)
        })
        backgroundRow.addView(TextView(this@MainActivity).apply {
            text = "›"
            glassText(20f, tokens.text.secondary)
        })
        backgroundRow.pressScale(0.985f)
        addView(backgroundRow)

        val modeRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(52)
            background = settingsRowBackground(this@MainActivity)
        }
        modeRow.addView(TextView(this@MainActivity).apply {
            text = "明暗"
            glassText(14.5f, tokens.text.primary)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        modeRow.addView(modeSwitchRow(ThemeSettings.mode(this@MainActivity)) { mode ->
            if (ThemeSettings.mode(this@MainActivity) == mode) return@modeSwitchRow
            ThemeSettings.saveMode(this@MainActivity, mode)
            this@MainActivity.smoothRecreate()
        })
        addView(modeRow)

        val glassRow = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(52)
            background = settingsRowBackground(this@MainActivity)
        }
        glassRow.addView(TextView(this@MainActivity).apply {
            text = "玻璃质感"
            glassText(14.5f, tokens.text.primary)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val glassLabel = TextView(this@MainActivity).apply {
            text = "${ThemeSettings.glassStrength(this@MainActivity)}%"
            glassText(12.5f, tokens.text.secondary)
            setPadding(0, 0, dp(10), 0)
        }
        glassRow.addView(glassLabel)
        glassRow.addView(SeekBar(this@MainActivity).apply {
            max = 54
            progress = ThemeSettings.glassStrength(this@MainActivity) - 28
            contentDescription = "调节玻璃质感，同时影响磨砂模糊强度与面板通透度"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    glassLabel.text = "${progress + 28}%"
                    if (fromUser) ThemeSettings.saveGlassStrength(this@MainActivity, progress + 28)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    this@MainActivity.smoothRecreate()
                }
            })
        }, LinearLayout.LayoutParams(dp(96), -2))
        addView(glassRow)
    }

    // ------------------------------------------------------------------
    // 设置页 · 活动摘要开关
    // ------------------------------------------------------------------

    private fun buildActivitySummaryRow(): LinearLayout {
        val prefs = getSharedPreferences("companion_privacy", MODE_PRIVATE)
        val enabled = prefs.getBoolean("activity_share_enabled", false)
        activityShareStatus = TextView(this).apply {
            text = activityShareSummary(enabled)
            glassText(10.5f, tokens.text.tertiary)
            setPadding(0, dp(2), 0, 0)
        }
        activityShareSwitch = Switch(this).apply {
            isChecked = enabled
            applyAccentTint()
            setOnCheckedChangeListener { _, checked ->
                val collector = runCatching {
                    activityCollector ?: AppActivityCollector(this@MainActivity).also { activityCollector = it }
                }.getOrNull()
                if (checked && (collector == null || !runCatching { collector.hasUsageAccess() }.getOrDefault(false))) {
                    isChecked = false
                    activityShareStatus.text = "请在系统设置中允许“使用情况访问”后再开启"
                    runCatching { collector?.usageAccessIntent()?.let(::startActivity) }
                    return@setOnCheckedChangeListener
                }
                prefs.edit().putBoolean("activity_share_enabled", checked).apply()
                activityShareStatus.text = activityShareSummary(checked)
                if (checked) reportRecentActivity()
            }
        }
        return settingsRow(
            this,
            title = "手机活动摘要",
            subtitleView = activityShareStatus,
            iconResource = R.drawable.ic_setting_activity,
            iconTint = tokens.accent.strong,
            chevron = false,
            control = activityShareSwitch,
        )
    }

    private fun activityShareSummary(enabled: Boolean): String {
        if (!enabled) return "默认关闭；不读取截图、窗口标题或消息内容"
        val privacyMode = getSharedPreferences("companion_privacy", MODE_PRIVATE)
            .getBoolean("activity_privacy_mode", true)
        return if (privacyMode) "已开启：只上传应用类别和脱敏名称" else "已开启：上传完整应用元数据（短期保留）"
    }

    private fun buildActivityPrivacyRow(): LinearLayout {
        val prefs = getSharedPreferences("companion_privacy", MODE_PRIVATE)
        activityPrivacySwitch = Switch(this).apply {
            isChecked = prefs.getBoolean("activity_privacy_mode", true)
            applyAccentTint()
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("activity_privacy_mode", checked).apply()
                if (::activityShareSwitch.isInitialized && activityShareSwitch.isChecked) {
                    activityShareStatus.text = activityShareSummary(true)
                    reportRecentActivity()
                }
            }
        }
        return settingsRow(
            this,
            title = "活动摘要隐私模式",
            subtitle = "开启时敏感应用匿名；关闭后上报完整应用名称和标识",
            iconResource = R.drawable.ic_setting_activity,
            iconTint = withAlpha(tokens.accent.strong, 200),
            chevron = false,
            control = activityPrivacySwitch,
        )
    }

// ------------------------------------------------------------------
    // 状态横幅：文案与色调一起过渡
    // ------------------------------------------------------------------

    enum class StatusTone { NEUTRAL, OK, BUSY, ERROR }

    private fun toneColors(tone: StatusTone): Pair<Int, Int> = when (tone) {
        StatusTone.OK -> tokens.status.okBg to tokens.status.okText
            StatusTone.BUSY -> tokens.status.busyBg to tokens.status.busyText
            StatusTone.ERROR -> tokens.status.errorBg to tokens.status.errorText
            StatusTone.NEUTRAL -> tokens.status.neutralBg to tokens.status.neutralText
    }

    private fun setHomeStatus(text: String, tone: StatusTone) {
        if (!::statusText.isInitialized) return
        // 异常状态在药丸上直接给出“点按查看”，比只显示“连接异常”更容易发现入口。
        val display = if (tone == StatusTone.ERROR) "$text · 点按查看" else text
        if (display == statusText.text.toString() && tone == currentStatusTone) return
        currentStatusTone = tone
        val (tint, textColor) = toneColors(tone)
        if (Design.isReducedMotion(this)) {
            statusText.text = display
            statusText.setTextColor(textColor)
            (statusText.background as? GlassSurface)?.animateTintTo(tint, 0L)
            return
        }
        statusText.animate().cancel()
        statusText.animate()
            .alpha(0.25f)
            .setDuration(90L)
            .withEndAction {
                statusText.text = display
                statusText.setTextColor(textColor)
                (statusText.background as? GlassSurface)?.animateTintTo(tint)
                statusText.animate().alpha(1f).setDuration(180L).start()
            }
            .start()
    }

    /** 首页手动刷新；未配对时直接引导去连接，避免“刷新了还是未连接”的困惑。 */
    private fun refreshFromHome() {
        if (!gateway.isPaired()) {
            setHomeStatus("未连接 · 前往设置配对", StatusTone.NEUTRAL)
            toast("尚未配对，请先完成连接")
            showConnectWizard()
            return
        }
        toast("正在刷新连接状态")
        setHomeStatus("正在刷新…", StatusTone.BUSY)
        refreshStatus()
    }

    // ------------------------------------------------------------------
    // 陪伴形象：头像与称呼
    // ------------------------------------------------------------------

    private fun buildCompanionCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(16))
        background = glassPanel(this@MainActivity)
        addView(sectionLabel(this@MainActivity, "陪伴形象"))

        val row = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            background = settingsRowBackground(this@MainActivity)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val avatar = ImageView(this@MainActivity).apply {
            contentDescription = "陪伴形象头像"
        }
        registerCompanionAvatar(avatar, CompanionAvatarFallback.ACCENT_CIRCLE)
        row.addView(avatar, LinearLayout.LayoutParams(dp(52), dp(52)))

        val column = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        val nameText = TextView(this@MainActivity).apply {
            text = CompanionProfile.name(this@MainActivity)
            glassText(15f, tokens.text.primary, true)
        }
        companionNameView = nameText
        column.addView(nameText)
        companionSourceView = TextView(this@MainActivity).apply {
            text = "点击修改称呼"
            glassText(11f, tokens.text.secondary)
            setPadding(0, dp(3), 0, 0)
        }
        column.addView(companionSourceView!!)
        row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
        row.addView(TextView(this@MainActivity).apply {
            text = "换头像"
            glassText(13f, tokens.accent.strong, true)
            setPadding(dp(11), dp(7), dp(11), dp(7))
            setOnClickListener { pickAvatar() }
            pressScale(0.96f)
        })
        row.setOnClickListener { editCompanionName() }
        row.pressScale(0.98f)
        addView(row)

        if (CompanionProfile.isCustomName(this@MainActivity) || CompanionProfile.hasAvatar(this@MainActivity)) {
            addView(
                secondaryButton(this@MainActivity, "清除本机设置") {
                    CompanionProfile.clearLocalName(this@MainActivity)
                    CompanionProfile.clearAvatar(this@MainActivity)
                    refreshCompanionCard()
                    syncCompanionFromPlugin()
                    toast("已清除本机设置，回到陪伴插件配置")
                },
                LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4) },
            )
        }
        syncCompanionFromPlugin()
    }

    private fun refreshCompanionCard() {
        companionNameView?.text = CompanionProfile.name(this)
        companionAvatarViews.forEach { (view, fallback) ->
            view.bindCompanionAvatar(this, fallback)
        }
    }

    /** 注册一个展示陪伴头像的视图，改完头像后统一刷新。 */
    private fun registerCompanionAvatar(view: ImageView, fallback: CompanionAvatarFallback) {
        view.bindCompanionAvatar(this, fallback)
        companionAvatarViews.add(view to fallback)
    }

    /** 打开设置时向陪伴插件取一次称呼，插件值优先于本机值。 */
    private fun syncCompanionFromPlugin() {
        if (!::gateway.isInitialized || !gateway.isPaired()) {
            companionSourceView?.text = "配对后可与陪伴插件同步"
            return
        }
        gateway.fetchPersona { result ->
            runOnUiThread {
                val name = result.body?.optString("bot_name").orEmpty().trim()
                when {
                    result.success && name.isNotBlank() -> {
                        CompanionProfile.applySyncedName(this@MainActivity, name)
                        refreshCompanionCard()
                        companionSourceView?.text = "来自陪伴插件 · Bot 对话里也是这个名字"
                    }
                    CompanionProfile.hasLocalOverride(this@MainActivity) -> {
                        companionSourceView?.text = "仅本机生效 · 连上后以插件配置为准"
                    }
                    else -> companionSourceView?.text = "点击修改称呼"
                }
            }
        }
    }

    private fun pickAvatar() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivityForResult(intent, avatarPickCode)
        }.onFailure {
            toast("这台设备上没有可用的相册")
        }
    }

    private fun chooseBackgrounds() {
        val sheet = GlassSheet(this).title("自定义背景")
        sheet.message("为日间和夜间模式分别选择图片。图片只保存在本机，失效或无法读取时会自动回到主题渐变。")
        listOf(ThemeMode.LIGHT to "日间背景", ThemeMode.DARK to "夜间背景").forEach { (mode, label) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(7), 0, dp(7))
            }
            val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textColumn.addView(TextView(this).apply {
                text = label
                glassText(14.5f, tokens.text.primary)
            })
            textColumn.addView(TextView(this).apply {
                text = if (ThemeSettings.hasCustomBackground(this@MainActivity, mode)) "已使用自定义图片" else "跟随主题渐变"
                glassText(11.5f, tokens.text.secondary)
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(secondaryButton(this, "选择") {
                pendingBackgroundMode = mode
                pickBackground(mode)
                sheet.requestDismiss()
            }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(6) })
            row.addView(secondaryButton(this, "恢复") {
                val previousUri = ThemeSettings.backgroundUri(this@MainActivity, mode)
                ThemeSettings.clearBackgroundUri(this@MainActivity, mode)
                if (previousUri.isNotBlank()) {
                    runCatching {
                        contentResolver.releasePersistableUriPermission(
                            Uri.parse(previousUri),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    }
                }
                sheet.requestDismiss()
                smoothRecreate()
            }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginStart = dp(6) })
            sheet.content(row)
        }
        sheet.negativeButton("完成") { }
        sheet.show()
    }

    private fun pickBackground(mode: ThemeMode) {
        pendingBackgroundMode = mode
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        runCatching {
            startActivityForResult(intent, backgroundPickCode)
        }.onFailure {
            pendingBackgroundMode = null
            toast("这台设备上没有可用的相册")
        }
    }

    private fun editCompanionName() {
        val input = glassEditText(this, "给 TA 起个名字").apply {
            setText(CompanionProfile.name(this@MainActivity))
        }
        val sheet = GlassSheet(this).title("修改称呼")
        sheet.content(input)
        sheet.positiveButton("保存") { target ->
            val value = input.text.toString().trim()
            if (value.isBlank()) {
                toast("名字不能为空")
                return@positiveButton
            }
            saveCompanionName(value)
            target.requestDismiss()
        }
        sheet.negativeButton("取消") { }
        sheet.show()
    }

    /** 称呼写回陪伴插件的 persona 配置；写不回去才落本机。 */
    private fun saveCompanionName(value: String) {
        if (!gateway.isPaired()) {
            CompanionProfile.saveLocalName(this, value)
            refreshCompanionCard()
            toast("还没配对，仅在本机生效")
            return
        }
        gateway.savePersona(value) { result ->
            runOnUiThread {
                if (result.success) {
                    CompanionProfile.applySyncedName(this, value)
                    refreshCompanionCard()
                    toast("已同步到陪伴插件")
                } else {
                    CompanionProfile.saveLocalName(this, value)
                    refreshCompanionCard()
                    toast(result.message.ifBlank { "同步失败，已只存在本机" })
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 主题
    // ------------------------------------------------------------------

    private fun themeLabel(): String {
        val style = when (ThemeSettings.style(this)) {
            "ocean" -> "深海蓝"
            "rose" -> "暮色玫瑰"
            "sunset" -> "日落珊瑚"
            "forest" -> "森林青绿"
            "lilac" -> "雾紫丁香"
            "silver" -> "月光银灰"
            else -> "极光薄荷"
        }
        val mode = if (ThemeSettings.isLight(this)) "浅色" else "深色"
        return "$style · $mode"
    }

    /** 主题色板：三点背景渐变 + 主题描边。 */
    private fun themeSwatchDrawable(palette: ThemeTokens): GradientDrawable =
        GradientDrawable().apply {
            orientation = GradientDrawable.Orientation.TL_BR
            setColors(intArrayOf(palette.background.start, palette.background.middle, palette.background.end))
            cornerRadius = dp(15).toFloat()
            setStroke(dp(1), withAlpha(palette.glass.strokeRgb, 90))
        }

    /** 分段胶囊的选中/未选中外观。 */
    private fun applyModeChip(chip: TextView, selected: Boolean) {
        chip.background = GradientDrawable().apply {
            cornerRadius = dp(Design.RADIUS_ISLAND_DP).toFloat()
            setColor(if (selected) tokens.accent.soft else tokens.glass.fillSubtle)
            setStroke(dp(1), if (selected) tokens.glass.strokeStrong else tokens.glass.stroke)
        }
        chip.setTextColor(if (selected) tokens.accent.strong else tokens.text.secondary)
        chip.textSize = 13f
        chip.setTypeface(
            chip.typeface,
            if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL,
        )
    }

    /** 深色/浅色分段控件。onChange 在点到不同值时回调。 */
    private fun modeSwitchRow(current: ThemeMode, onChange: (ThemeMode) -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val chips = mutableListOf<Pair<ThemeMode, TextView>>()
            listOf(ThemeMode.DARK to "深色", ThemeMode.LIGHT to "浅色").forEach { (mode, label) ->
                val chip = TextView(this@MainActivity).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setPadding(dp(18), dp(8), dp(18), dp(8))
                    applyModeChip(this, mode == current)
                    setOnClickListener {
                        chips.forEach { (m, v) -> applyModeChip(v, m == mode) }
                        onChange(mode)
                    }
                }
                chips.add(mode to chip)
                addView(chip, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            }
        }

    /** 主题面板顶部的明暗切换与色板刷新。 */
    private fun chooseTheme() {
        var pendingMode = ThemeSettings.mode(this)
        val originalMode = pendingMode
        val original = ThemeSettings.style(this)
        var pending = original
        val checks = mutableListOf<View>()
        val swatches = mutableListOf<View>()
        val hints = mutableListOf<TextView>()
        val sheet = GlassSheet(this).title("选择主题")
        sheet.content(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
            addView(TextView(this@MainActivity).apply {
                text = "明暗"
                glassText(13f, tokens.text.secondary, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(modeSwitchRow(pendingMode) { mode ->
                pendingMode = mode
                ThemeSettings.STYLE_KEYS.forEachIndexed { index, key ->
                    swatches[index].background = themeSwatchDrawable(ThemeSettings.tokensOf(key, mode))
                    hints[index].visibility =
                        if (mode == ThemeMode.LIGHT && !ThemeSettings.supportsLightMode(key)) View.VISIBLE else View.GONE
                }
            })
        })
        ThemeSettings.STYLE_KEYS.forEachIndexed { index, key ->
            val label = ThemeSettings.STYLE_LABELS[index]
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }
            val swatch = View(this).apply {
                background = themeSwatchDrawable(ThemeSettings.tokensOf(key, pendingMode))
            }
            swatches.add(swatch)
            row.addView(swatch, LinearLayout.LayoutParams(dp(30), dp(30)))
            val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            textColumn.addView(TextView(this).apply {
                text = label
                glassText(15f, null, key == original)
                setPadding(dp(14), 0, 0, 0)
            })
            val hint = TextView(this).apply {
                text = "该主题暂只有深色"
                glassText(11f, tokens.text.tertiary)
                setPadding(dp(14), dp(2), 0, 0)
                visibility = if (pendingMode == ThemeMode.LIGHT && !ThemeSettings.supportsLightMode(key)) View.VISIBLE else View.GONE
            }
            hints.add(hint)
            textColumn.addView(hint)
            row.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f))
            val check = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ThemeSettings.tokensOf(key, pendingMode).accent.base)
                }
                visibility = if (key == original) View.VISIBLE else View.INVISIBLE
            }
            checks.add(check)
            row.addView(check, LinearLayout.LayoutParams(dp(10), dp(10)))
            row.setOnClickListener {
                pending = key
                ThemeSettings.saveStyle(this@MainActivity, key)
                checks.forEachIndexed { i, dot ->
                    dot.visibility = if (ThemeSettings.STYLE_KEYS[i] == key) View.VISIBLE else View.INVISIBLE
                }
                themeRowLabel.text = "主题 · $label · ${if (ThemeSettings.isLight(this@MainActivity)) "浅色" else "深色"}"
                crossfadeBackground(backgroundView) { GlassBackgroundDrawable(this@MainActivity) }
            }
            sheet.content(row)
        }
        sheet.negativeButton("完成") { }
        sheet.onDismiss {
            if (pending != original || pendingMode != originalMode) this@MainActivity.smoothRecreate()
        }
        sheet.show()
    }

    // ------------------------------------------------------------------
    // 首次披露与配对向导（底部面板）
    // ------------------------------------------------------------------

    private fun showFirstRunDisclosureIfNeeded() {
        val preferences = getSharedPreferences("companion_ui_state", MODE_PRIVATE)
        if (preferences.intCompat("disclosure_version", 0) >= DISCLOSURE_VERSION) return
        val capabilityText = when {
            BuildConfig.ENABLE_LOCATION_SHARING ->
                "此位置 LAN 版只额外包含由你手动开启的前台位置，不包含屏幕采集能力。"
            else ->
                "此核心版只请求联网权限，不包含定位、摄像头、麦克风或屏幕录制能力。"
        }
        val mediaText = if (BuildConfig.ENABLE_LOCATION_SHARING) {
            "视频通话与一起看在应用内打开。摄像头和麦克风仅在你主动开启通话媒体时请求授权。"
        } else {
            "视频通话与一起看在应用内打开。此核心版不采集摄像头或麦克风。"
        }
        val sheet = GlassSheet(this)
            .title("连接你自己的陪伴服务")
            .message(
                "本应用只连接你自行部署的 AstrBot 服务，不提供支付、账号找回或远程控制。" +
                    "连接码只用于当前设备配对，不是账号密码或支付验证码。$capabilityText\n\n" +
                    mediaText,
            )
        sheet.cancelable = false
        sheet.negativeButton("查看说明") {
            waitingForDisclosureReview = true
            startActivity(Intent(this, PrivacyActivity::class.java))
        }
        sheet.positiveButton("了解并继续") {
            preferences.edit().putInt("disclosure_version", DISCLOSURE_VERSION).apply()
            sheet.requestDismiss()
        }
        sheet.show()
    }

    private fun showConnectWizard() {
        if (gateway.isPaired()) {
            showPage("settings")
            if (connectionFields.visibility != View.VISIBLE) {
                connectionFields.visibility = View.VISIBLE
                connectionFields.slideIn(MotionSide.BOTTOM, distanceDp = 18)
            }
            connectionText.text = "会话令牌已由 Android Keystore 加密保存，无需重复填写。只有更换服务或会话失效时才需要新配对令牌。"
            return
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(0), dp(2), dp(0), 0)
        }
        val gatewayInput = glassEditText(this, "网关地址，例如 http://电脑组网 IP:6322")
        gatewayInput.setText(gateway.baseUrl)
        content.addView(gatewayInput, LinearLayout.LayoutParams(-1, dp(48)))
        val tokenInput = glassEditText(this, "从 Reality Companion 配置页复制配对令牌", password = true)
        tokenInput.setText(gateway.pairingToken)
        content.addView(tokenInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val hint = TextView(this).apply {
            text = "用户 ID 会由网关确认。只需填写这两项，完成后应用会安全保存会话。"
            glassText(12.5f, tokens.text.secondary)
            setPadding(dp(2), dp(12), dp(2), 0)
            setLineSpacing(0f, 1.18f)
        }
        content.addView(hint)

        val sheet = GlassSheet(this)
            .title("连接陪伴服务")
            .content(content)
            .negativeButton("稍后") { }
            .positiveLoadingButton("连接") { panel, loading ->
                val base = gatewayInput.text.toString().trim()
                val token = tokenInput.text.toString().trim()
                if (base.isBlank() || token.isBlank()) {
                    toast("请填写网关地址和配对令牌")
                    return@positiveLoadingButton
                }
                loading.setLoading(true)
                panel.setDismissLocked(true)
                hint.text = "正在确认地址、网络和移动网关版本"
                gateway.health(base) health@{ health ->
                    if (!health.success) {
                        loading.setLoading(false)
                        panel.setDismissLocked(false)
                        hint.text = "网关检查失败：${health.message}"
                        return@health
                    }
                    hint.text = "网关已确认，正在换取本机加密会话"
                    gateway.pair(base, token, "", "手机陪伴终端 Android") wizardPair@{ result ->
                        loading.setLoading(false)
                        panel.setDismissLocked(false)
                        if (!result.success) {
                            hint.text = if (result.statusCode == 401) "配对令牌无效，请从 Reality Companion 配置页重新复制" else result.message
                            return@wizardPair
                        }
                        val data = result.body?.optJSONObject("data")
                        gateway.userId = data?.optString("user_id").orEmpty()
                        baseEdit.setText(gateway.baseUrl)
                        pairingEdit.setText("")
                        userEdit.setText(gateway.userId)
                        connectionText.text = "已连接 · ${gateway.userId}"
                        setHomeStatus("已连接 · 正在同步服务状态", StatusTone.OK)
                        connectCard?.updateConnectCard()
                        panel.requestDismiss()
                        refreshStatus()
                        gateway.prepareRooms { }
                    }
                }
            }
        sheet.show()
    }

    private fun pair() {
        if (pairingInFlight) return
        val base = baseEdit.text.toString().trim()
        val pairing = pairingEdit.text.toString().trim()
        if (base.isBlank() || pairing.isBlank()) {
            toast("请填写移动网关地址和配对令牌")
            return
        }
        pairingInFlight = true
        pairButton.isEnabled = false
        pairButton.text = "正在配对…"
        setHomeStatus("正在配对…", StatusTone.BUSY)
        gateway.pair(base, pairing, userEdit.text.toString(), "手机陪伴终端 Android") pairResult@{ result ->
            pairingInFlight = false
            pairButton.isEnabled = true
            pairButton.text = "配对并同步状态"
            if (!result.success) {
                setHomeStatus("配对失败", StatusTone.ERROR)
                connectionText.text = result.message
                toast(result.message)
                return@pairResult
            }
            val data = result.body?.optJSONObject("data")
            val session = data?.optString("session_token").orEmpty()
            if (session.isNotBlank()) gateway.sessionToken = session
            gateway.userId = data?.optString("user_id").orEmpty().ifBlank { userEdit.text.toString().trim() }
            pairingEdit.setText("")
            connectionText.text = "已配对 · ${gateway.userId}"
            setHomeStatus("已连接", StatusTone.OK)
            connectCard?.updateConnectCard()
            refreshStatus()
        }
    }

    private fun confirmDisconnect() {
        val sheet = GlassSheet(this)
        sheet.title("断开并清除？")
            .message("将停止位置共享，尝试关闭服务端会话，并清除本机令牌、地址、用户 ID 和设备标识。")
            .negativeButton("取消") { }
            .positiveButton("清除") {
                disconnectAndClear()
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun disconnectAndClear() {
        stopLocationUpdates("位置共享已关闭")
        if (::locationSwitch.isInitialized && locationSwitch.isChecked) {
            locationSwitch.isChecked = false
        }
        val finishClear = {
            gateway.clearLocalSession()
            getSharedPreferences("companion_privacy", MODE_PRIVATE).edit()
                .putBoolean("activity_share_enabled", false)
                .apply()
            if (::activityShareSwitch.isInitialized) activityShareSwitch.isChecked = false
            baseEdit.setText("")
            pairingEdit.setText("")
            userEdit.setText("")
            setHomeStatus("未连接", StatusTone.NEUTRAL)
            connectionText.text = "本机配对数据已清除"
            connectCard?.updateConnectCard()
        }
        if (gateway.isPaired()) gateway.closeSession { finishClear() } else finishClear()
    }

    private fun refreshStatus() {
        if (!gateway.isPaired()) {
            homeConnectionIssue = ""
            setHomeStatus("未连接 · 前往设置配对", StatusTone.NEUTRAL)
            if (::gameText.isInitialized) gameText.text = "配对后加载游戏目录"
            gameButtons.forEach { it.isEnabled = false }
            return
        }
        gateway.status statusResult@{ result ->
            if (!result.success) {
                if (result.statusCode == 401) {
                    gateway.clearExpiredSession()
                    homeConnectionIssue = "会话已失效（401）。网关地址已保留，请重新输入配对令牌。"
                    setHomeStatus("会话已失效", StatusTone.ERROR)
                    connectionText.text = "自动重连未成功；网关地址已保留，请输入新的配对令牌恢复连接"
                    roomButtons.forEach { it.isEnabled = false }
                    gameButtons.forEach { it.isEnabled = false }
                    connectCard?.updateConnectCard()
                    window.decorView.postDelayed({ showConnectWizard() }, 240)
                } else {
                    homeConnectionIssue = result.message.ifBlank { "网关没有返回具体错误" }
                    setHomeStatus("连接异常", StatusTone.ERROR)
                    connectionText.text = "网关暂时不可达：${result.message}"
                }
                return@statusResult
            }
            homeConnectionIssue = ""
            val data = result.body?.optJSONObject("data")
            val capabilities = data?.optJSONObject("capabilities")
            val roomReady = capabilities?.optBoolean("room", false) == true
            setHomeStatus(
                if (roomReady) "已连接 · 共同房间可用" else "已连接 · 位置联动可用",
                StatusTone.OK,
            )
            roomButtonsByMode.forEach { (mode, card) ->
                card.isEnabled = capabilities?.optBoolean(mode, false) == true
            }
            val together = data?.optJSONObject("together")
            if (!roomReady) {
                val blockers = together?.optJSONArray("blockers")
                val reason = buildList {
                    if (blockers != null) {
                        for (index in 0 until blockers.length()) {
                            blockers.optString(index).trim().takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }.joinToString("；")
                roomText.text = reason.ifBlank { "共同房间暂未就绪，请检查 Together Companion" }
            } else {
                roomText.text = "视频通话、一起看已就绪；工作协同按插件状态开放"
            }
            val gameStatus = data?.optJSONObject("games")
            val gameBlockers = buildList {
                val blockers = gameStatus?.optJSONArray("blockers")
                if (blockers != null) {
                    for (index in 0 until blockers.length()) {
                        blockers.optString(index).trim().takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }.joinToString("；")
            renderGameCatalog(
                gameStatus?.optJSONArray("games"),
                capabilities?.optBoolean("games", false) == true,
                gameBlockers,
            )
            val location = data?.optJSONObject("location")
            if (location?.optBoolean("available", false) == true) {
                val place = location.optJSONObject("place")
                val placeText = place?.optString("name").orEmpty().takeIf { it.isNotBlank() }?.let { name ->
                    if (place?.optBoolean("matched", false) == true) " · 在$name" else " · 接近$name"
                }.orEmpty()
                locationText.text = "已同步 · ${location.optDouble("latitude").formatCoord()}, ${location.optDouble("longitude").formatCoord()}$placeText"
            }
        }
    }

    /**
     * V2 7.x 要求同一动作的重试复用 request_id。编号持久化到本机，
     * 进程被杀、自动重配对或网络恢复后仍沿用原编号，避免重复建房。
     */
    private fun stableRequestId(kind: String, key: String): String {
        val prefKey = "$kind:$key"
        requestIdPrefs.getString(prefKey, "").orEmpty().takeIf { it.isNotBlank() }?.let { return it }
        val id = "android-$kind-" + UUID.randomUUID().toString().replace("-", "")
        requestIdPrefs.edit().putString(prefKey, id).apply()
        return id
    }

    private fun clearRequestId(kind: String, key: String) {
        requestIdPrefs.edit().remove("$kind:$key").apply()
    }

    /**
     * 建房最长可能要十几秒（服务端要开会话、等角色加入）。这段时间页面上只有一行
     * 小字，用户会以为点空了。这里盖一层带循环动画的等待层，结果回来后再淡出。
     */
    private var roomPendingOverlay: View? = null

    private fun showRoomPending(message: String) {
        hideRoomPending()
        val content = findViewById<ViewGroup>(android.R.id.content) ?: return
        val density = resources.displayMetrics.density
        fun px(value: Int) = (value * density).toInt()
        val spinner = android.widget.ProgressBar(this).apply { isIndeterminate = true }
        val label = TextView(this).apply {
            text = message
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#F2F6FA"))
            gravity = Gravity.CENTER
        }
        val stack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            addView(spinner, LinearLayout.LayoutParams(px(56), px(56)))
            addView(label, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(16) })
        }
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#B3000000"))
            isClickable = true
            alpha = 0f
            addView(stack, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        content.addView(overlay, ViewGroup.LayoutParams(-1, -1))
        overlay.animate().alpha(1f).setDuration(180L).start()
        roomPendingOverlay = overlay
    }

    private fun hideRoomPending() {
        val overlay = roomPendingOverlay ?: return
        roomPendingOverlay = null
        overlay.animate().alpha(0f).setDuration(160L).withEndAction {
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }.start()
    }

    private fun createRoom(mode: String) {
        if (roomRequestInFlight) return
        if (!gateway.isPaired()) {
            toast("请先完成配对")
            return
        }
        roomRequestInFlight = true
        roomButtons.forEach { it.isEnabled = false }
        roomText.text = if (mode == "call") "正在准备安全通话通道，首次连接可能需要一点时间…" else "正在准备房间…"
        showRoomPending(if (mode == "call") "正在呼叫…" else "正在准备房间…")
        val requestId = stableRequestId("room", mode)
        gateway.createRoom(mode, requestId) roomResult@{ result ->
            hideRoomPending()
            roomRequestInFlight = false
            roomButtons.forEach { it.isEnabled = true }
            if (!result.success) {
                // 网络中断/未知结果保留同一个 request_id；明确的参数错误才换新编号。
                val uncertain = result.body?.optBoolean("uncertain", false) == true
                if (!uncertain && result.statusCode in 400..499 &&
                    result.statusCode !in setOf(408, 409, 429)
                ) {
                    clearRequestId("room", mode)
                }
                roomText.text = result.message
                toast(result.message)
                return@roomResult
            }
            clearRequestId("room", mode)
            val url = result.body?.optJSONObject("data")?.optString("url").orEmpty()
            if (url.isBlank()) {
                roomText.text = "房间没有返回可用链接"
                return@roomResult
            }
            roomText.text = "房间已准备，正在打开 ${modeLabel(mode)}"
            val activity = when (mode) {
                "call" -> NativeCallActivity::class.java
                "watch" -> NativeWatchActivity::class.java
                "novel" -> NativeReadActivity::class.java
                else -> RoomActivity::class.java
            }
            startActivity(
                Intent(this, activity)
                    .putExtra("room_url", url)
                    .putExtra("room_mode", mode),
            )
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    private fun createGameRoom(gameType: String, label: String) {
        if (gameRequestInFlight) return
        if (!gateway.isPaired()) {
            toast("请先完成配对")
            return
        }
        gameRequestInFlight = true
        gameButtons.forEach { it.isEnabled = false }
        gameText.text = "正在准备 $label 房间…"
        // V2 7.x 的游戏建房协议强制要求稳定 request_id，旧客户端缺少它会直接 409。
        val requestId = stableRequestId("game", gameType)
        gateway.createGameRoom(gameType, requestId) gameResult@{ result ->
            gameRequestInFlight = false
            gameButtons.forEach { it.isEnabled = true }
            if (!result.success) {
                val uncertain = result.body?.optBoolean("uncertain", false) == true
                if (!uncertain && result.statusCode in 400..499 &&
                    result.statusCode !in setOf(408, 409, 429)
                ) {
                    clearRequestId("game", gameType)
                }
                gameText.text = result.message
                toast(result.message)
                refreshStatus()
                return@gameResult
            }
            clearRequestId("game", gameType)
            val url = result.body?.optJSONObject("data")?.optString("url").orEmpty()
            if (url.isBlank()) {
                gameText.text = "游戏房间没有返回可用链接"
                return@gameResult
            }
            gameText.text = "${label}房间已准备，正在进入"
            startActivity(
                Intent(this, RoomActivity::class.java)
                    .putExtra("room_url", url)
                    .putExtra("room_mode", "game"),
            )
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    private fun requestLocationPermission() {
        if (!BuildConfig.ENABLE_LOCATION_SHARING) return
        if (hasLocationPermission()) {
            startLocationUpdates()
            return
        }
        if (isLocationPermissionPermanentlyDenied()) {
            if (waitingForContinuousLocationStart) {
                setContinuousLocationSwitchOff("需要在系统设置中授予位置权限")
            } else {
                setLocationSwitchOff("需要在系统设置中授予位置权限")
            }
            showLocationPermissionSettings()
            return
        }
        hasRequestedLocationPermission = true
        getSharedPreferences("companion_ui_state", MODE_PRIVATE)
            .edit()
            .putBoolean("location_permission_requested", true)
            .apply()
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            locationRequestCode,
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == notificationRequestCode) {
            if (waitingForNotificationPermission) {
                waitingForNotificationPermission = false
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                    if (waitingForContinuousLocationStart) {
                        waitingForContinuousLocationStart = false
                        LocationShareService.start(this)
                    }
                } else {
                    waitingForContinuousLocationStart = false
                    if (::continuousLocationSwitch.isInitialized && continuousLocationSwitch.isChecked) {
                        syncingContinuousLocationSwitch = true
                        continuousLocationSwitch.isChecked = false
                        syncingContinuousLocationSwitch = false
                        locationText.text = "通知权限未授予，持续位置共享未启动"
                    }
                    toast("请允许通知，以确保共享期间始终可见并可停止")
                }
            }
            return
        }
        if (requestCode == locationRequestCode) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } && hasLocationPermission()) {
                if (waitingForContinuousLocationStart) {
                    startContinuousLocationSharing()
                } else {
                    startLocationUpdates()
                }
            } else {
                waitingForContinuousLocationStart = false
                val message = if (isLocationPermissionPermanentlyDenied()) {
                    "位置权限已关闭，再次开启可前往系统设置"
                } else {
                    "没有位置权限"
                }
                if (::continuousLocationSwitch.isInitialized && continuousLocationSwitch.isChecked) {
                    setContinuousLocationSwitchOff(message)
                } else {
                    setLocationSwitchOff(message)
                }
            }
        }
    }

    private fun requestContinuousLocationSharing() {
        if (!BuildConfig.ENABLE_LOCATION_SHARING) return
        if (!gateway.isPaired()) {
            setContinuousLocationSwitchOff("请先完成配对")
            toast("请先完成配对")
            return
        }
        waitingForContinuousLocationStart = true
        if (!hasLocationPermission()) {
            requestLocationPermission()
            return
        }
        startContinuousLocationSharing()
    }

    private fun startContinuousLocationSharing() {
        if (!waitingForContinuousLocationStart && LocationShareService.isRunning()) return
        waitingForContinuousLocationStart = false
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            waitingForNotificationPermission = true
            waitingForContinuousLocationStart = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationRequestCode)
            return
        }
        stopLocationUpdates("")
        LocationShareService.start(this)
        locationText.text = "正在启动持续位置共享…"
        window.decorView.postDelayed({ syncForegroundLocationAvailability() }, 400L)
    }

    /** 持续共享运行时前台开关被其覆盖：禁用并提示，避免误触造成降级断流。 */
    private fun syncForegroundLocationAvailability() {
        if (!::locationSwitch.isInitialized) return
        val covered = LocationShareService.isRunning()
        locationSwitch.isEnabled = !covered
        locationSwitch.animate().cancel()
        locationSwitch.animate()
            .alpha(if (covered) 0.45f else 1f)
            .setDuration(Design.DURATION_FAST_MS)
            .start()
        if (::foregroundLocationHint.isInitialized) {
            foregroundLocationHint.text = if (covered) {
                "持续共享运行中 · 前台与后台均在上报"
            } else {
                "应用打开期间向 Bot 上报当前位置"
            }
        }
        // 持续共享停止后，如果前台开关原本是开的，恢复 Activity 自己的定位监听。
        if (!covered && locationUpdatesActive.not() && locationSwitch.isChecked &&
            ::companionApplication.isInitialized && companionApplication.isInForeground
        ) {
            startLocationUpdates()
        }
    }

    private fun setContinuousLocationSwitchOff(message: String) {
        waitingForContinuousLocationStart = false
        if (::continuousLocationSwitch.isInitialized && continuousLocationSwitch.isChecked) {
            syncingContinuousLocationSwitch = true
            continuousLocationSwitch.isChecked = false
            syncingContinuousLocationSwitch = false
        }
        if (::locationText.isInitialized) locationText.text = message
        // 持续共享启动失败时把前台开关恢复为可用，避免两个开关都显示关闭后无人上报。
        syncForegroundLocationAvailability()
    }

    private fun startLocationUpdates() {
        if (locationUpdatesActive) return
        if (!companionApplication.isInForeground) {
            locationText.text = "等待应用进入前台…"
            return
        }
        if (!gateway.isPaired()) {
            setLocationSwitchOff("请先完成配对")
            toast("请先完成配对")
            return
        }
        try {
            val enabled = locationManager.getProviders(true)
            val fineGranted =
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarseGranted =
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            // 同时注册 GPS 与网络定位：室内外切换时谁先出结果用谁
            val selected = buildList {
                if (fineGranted && enabled.contains(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
                if ((coarseGranted || fineGranted) && enabled.contains(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
                if ((coarseGranted || fineGranted) && enabled.contains("fused")) add("fused")
                if (isEmpty() && (coarseGranted || fineGranted)) {
                    enabled.firstOrNull { it != LocationManager.PASSIVE_PROVIDER }?.let(::add)
                }
            }.distinct()
            if (selected.isEmpty()) {
                locationText.text = "系统定位服务暂不可用 · 保持开启并自动重试"
                window.decorView.removeCallbacks(foregroundLocationRetry)
                window.decorView.postDelayed(foregroundLocationRetry, LOCATION_RETRY_INTERVAL_MS)
                return
            }
            selected.forEach { provider ->
                locationManager.requestLocationUpdates(provider, 15_000L, 10f, locationListener, mainLooper)
            }
            locationUpdatesActive = true
            val cached = selected.mapNotNull { provider -> locationManager.getLastKnownLocation(provider) }
                .filter { System.currentTimeMillis() - it.time in 0..MAX_CACHED_LOCATION_AGE_MS }
                .maxWithOrNull(compareBy<Location> { it.time }.thenBy { -it.accuracy })
            if (cached != null) {
                uploadLocation(cached, force = true)
            } else {
                locationText.text = "等待新的定位结果…"
            }
        } catch (security: SecurityException) {
            locationUpdatesActive = false
            setLocationSwitchOff("位置权限未授予")
        } catch (error: Exception) {
            locationUpdatesActive = false
            locationText.text = "定位暂时无法启动：${error.message ?: "未知错误"} · 将自动重试"
            window.decorView.removeCallbacks(foregroundLocationRetry)
            window.decorView.postDelayed(foregroundLocationRetry, LOCATION_RETRY_INTERVAL_MS)
        }
    }

    private fun stopLocationUpdates(message: String) {
        if (!::locationManager.isInitialized) return
        runCatching { locationManager.removeUpdates(locationListener) }
        window.decorView.removeCallbacks(foregroundLocationRetry)
        locationUpdatesActive = false
        lastKnownLocation = null
        if (message.isNotBlank() && ::locationText.isInitialized) locationText.text = locationStatusWithPlace(message)
        if (::sceneNameText.isInitialized) refreshLocationSceneText()
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun isLocationPermissionPermanentlyDenied(): Boolean {
        if (!hasRequestedLocationPermission || hasLocationPermission()) return false
        val missing = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        return missing.isNotEmpty() && missing.all { !shouldShowRequestPermissionRationale(it) }
    }

    private fun setLocationSwitchOff(message: String) {
        if (::locationSwitch.isInitialized && locationSwitch.isChecked) {
            syncingForegroundLocationSwitch = true
            locationSwitch.isChecked = false
            syncingForegroundLocationSwitch = false
            stopLocationUpdates("")
            if (!LocationShareService.isRunning() && gateway.isPaired()) gateway.revokeLocation { }
        }
        if (::locationText.isInitialized) locationText.text = locationStatusWithPlace(message)
    }

    /** Keep the last short-lived local fix visible after sharing stops, without uploading it again. */
    private fun locationStatusWithPlace(message: String): String {
        val base = message.ifBlank { "位置共享已停止" }
        if (!BuildConfig.ENABLE_LOCATION_SHARING) return base
        val snapshot = PlaceStore(this).lastLocation() ?: return base
        val place = if (savedPlaces().isEmpty()) {
            null
        } else {
            currentPlacePayload(snapshot.latitude, snapshot.longitude, snapshot.accuracyMeters, updateStability = false)
        }
        val name = place?.optString("name").orEmpty().trim()
        if (name.isBlank()) return base
        val placeText = when {
            place?.optBoolean("matched", false) == true -> "在$name"
            place?.optString("confidence") == "departure_confirming" -> "正在离开$name"
            place?.optString("confidence") == "confirming" -> "正在进入$name"
            place?.optString("confidence") in setOf("uncertain", "boundary_uncertain") -> "接近${name}范围"
            else -> "范围外 · 最近$name"
        }
        return "$base · $placeText"
    }

    private fun showLocationPermissionSettings() {
        val sheet = GlassSheet(this)
        sheet.title("需要位置权限")
            .message("请在系统设置中允许位置访问，返回后即可继续前台共享。")
            .negativeButton("取消") { }
            .positiveButton("打开设置") {
                waitingForLocationSettings = true
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    },
                )
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun confirmLocationShareRestore() {
        if (!BuildConfig.ENABLE_LOCATION_SHARING || LocationShareService.isRunning()) return
        val sheet = GlassSheet(this)
        sheet.title("恢复持续位置共享？")
            .message("设备重启或应用更新前曾开启持续共享。恢复后会显示常驻通知，你可随时从通知或位置页停止。")
            .negativeButton("暂不恢复") {
                getSharedPreferences(LocationShareService.PREFS, MODE_PRIVATE)
                    .edit().putBoolean(LocationShareService.KEY_CONTINUATION_ENABLED, false).apply()
                refreshLocationDiagnosticText()
            }
            .positiveButton("恢复共享") {
                syncingContinuousLocationSwitch = true
                continuousLocationSwitch.isChecked = true
                syncingContinuousLocationSwitch = false
                requestContinuousLocationSharing()
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun refreshLocationDiagnosticText() {
        if (!BuildConfig.ENABLE_LOCATION_SHARING || !::diagFixValue.isInitialized) return
        val status = LocationShareService.diagnosticStatus(this)
        val now = System.currentTimeMillis()
        diagFixValue.text = status.capturedAt.takeIf { it > 0L }?.let { formatRelativeTime(now - it) } ?: "暂无"
        diagUploadValue.text = status.uploadedAt.takeIf { it > 0L }?.let { formatRelativeTime(now - it) } ?: "暂无"
        val provider = status.provider.ifBlank { "等待定位" }
        val accuracy = status.accuracyMeters.takeIf { it > 0f }?.let { String.format(Locale.US, "±%.0f 米", it) } ?: "暂无"
        diagSourceValue.text = "$provider · $accuracy"
        val error = status.lastError
        diagErrorRow.visibility = if (error.isNotBlank()) View.VISIBLE else View.GONE
        if (error.isNotBlank()) diagErrorValue.text = error
        // 遥测 LED：上报进行中亮绿灯并呼吸，闲置灰暗
        if (::diagLed.isInitialized) {
            val ledOn = LocationShareService.isRunning() || locationUpdatesActive
            (diagLed.background as? GradientDrawable)?.setColor(
                if (ledOn) tokens.accent.strong else tokens.text.tertiary,
            )
            if (ledOn && !locationLedActive && !Design.isReducedMotion(this)) diagLed.breathing(1.4f)
            if (!ledOn && locationLedActive) diagLed.stopBreathing()
            locationLedActive = ledOn
        }
    }

    private fun formatRelativeTime(ageMillis: Long): String = when {
        ageMillis < 60_000L -> "刚刚"
        ageMillis < 3_600_000L -> "${ageMillis / 60_000L} 分钟前"
        else -> "${ageMillis / 3_600_000L} 小时前"
    }

    private fun uploadLocation(location: Location, force: Boolean = false) {
        if (!locationUpdatesActive || !companionApplication.isInForeground || !locationSwitch.isChecked) return
        val now = System.currentTimeMillis()
        lastKnownLocation = location
        PlaceStore(this).saveLastLocation(
            location.latitude,
            location.longitude,
            location.accuracy,
            now,
            if (location.hasSpeed()) location.speed else 0f,
            if (location.hasBearing()) location.bearing else 0f,
        )
        recordLocationSample(location)
        if (::sceneNameText.isInitialized) refreshLocationSceneText()
        refreshLocationDiagnosticText()
        if (!force && !locationUploadDue(location, now)) return
        lastLocationUploadAt = now
        lastUploadedLatitude = location.latitude
        lastUploadedLongitude = location.longitude
        val note = locationLabelEdit.text.toString().trim()
        locationScenePrefs.edit().putString("custom_note", note).apply()
        val label = note.takeIf { it.isNotBlank() }?.let { "活动备注：$it" }.orEmpty()
        val latitude = round(location.latitude * 1000.0) / 1000.0
        val longitude = round(location.longitude * 1000.0) / 1000.0
        locationText.text = String.format(Locale.US, "已定位 · %.3f, %.3f · ±%.0fm", latitude, longitude, location.accuracy)
        gateway.uploadLocation(
            latitude,
            longitude,
            location.accuracy,
            if (location.hasAltitude()) location.altitude else null,
            if (location.hasSpeed()) location.speed else 0f,
            if (location.hasBearing()) location.bearing else 0f,
            location.time,
            label,
            currentPlacePayload(location.latitude, location.longitude, location.accuracy, updateStability = false),
        ) { result ->
            if (!companionApplication.isInForeground || !locationSwitch.isChecked) {
                if (gateway.isPaired()) gateway.revokeLocation { }
            } else if (!result.success) {
                locationText.text = "位置上报失败：${result.message}"
            } else {
                val synced = result.body?.optJSONObject("data")
                val syncedLatitude = synced?.optDouble("latitude", latitude) ?: latitude
                val syncedLongitude = synced?.optDouble("longitude", longitude) ?: longitude
                val syncedAccuracy = synced?.optDouble("accuracy_m", location.accuracy.toDouble())
                    ?: location.accuracy.toDouble()
                val place = synced?.optJSONObject("place")
                val placeText = place?.optString("name").orEmpty().takeIf { it.isNotBlank() }?.let { name ->
                    if (place?.optBoolean("matched", false) == true) " · 已在$name" else " · 接近$name"
                }.orEmpty()
                locationText.text = String.format(
                    Locale.US,
                    "Bot 已接收 · %.3f, %.3f · ±%.0fm%s",
                    syncedLatitude,
                    syncedLongitude,
                    syncedAccuracy,
                    placeText,
                )
                if (::locationRadar.isInitialized) locationRadar.flashUpload()
            }
            refreshLocationDiagnosticText()
        }
    }

    /** 前台共享的移动感知节流：移动时最快 15 秒一报，静止时 55 秒兜底。 */
    private fun locationUploadDue(location: Location, now: Long): Boolean {
        val sinceLast = now - lastLocationUploadAt
        if (sinceLast >= LOCATION_UPLOAD_MAX_INTERVAL_MS) return true
        if (sinceLast < LOCATION_UPLOAD_MIN_INTERVAL_MS) return false
        if (lastUploadedLatitude.isNaN()) return true
        val distance = FloatArray(1)
        Location.distanceBetween(lastUploadedLatitude, lastUploadedLongitude, location.latitude, location.longitude, distance)
        return distance[0] >= LOCATION_UPLOAD_MOVE_METERS
    }

    private fun refreshLocationSceneText() {
        if (!::sceneNameText.isInitialized) return
        if (!BuildConfig.ENABLE_LOCATION_SHARING) {
            sceneNameText.text = "位置未启用"
            sceneDetailText.text = "当前版本不包含定位能力"
            sceneMetaText.text = ""
            if (::locationRadar.isInitialized) locationRadar.update(null, emptyList(), "", false)
            return
        }
        val snapshot = PlaceStore(this).lastLocation()
        if (snapshot == null) {
            sceneNameText.text = "等待定位"
            sceneDetailText.text = "开启位置共享后显示坐标"
            sceneMetaText.text = ""
            if (::locationRadar.isInitialized) locationRadar.update(null, emptyList(), "", false)
            return
        }
        val place = if (savedPlaces().isEmpty()) null else currentPlacePayload(
            snapshot.latitude,
            snapshot.longitude,
            snapshot.accuracyMeters,
            updateStability = false,
        )
        if (place == null) {
            sceneNameText.text = "当前位置"
        } else {
            val matched = place.optBoolean("matched", false)
            val name = place.optString("name").trim()
            val confidence = place.optString("confidence")
            sceneNameText.text = when {
                matched -> name.ifBlank { "已进入范围" }
                confidence == "departure_confirming" -> "正在离开"
                confidence == "confirming" -> "正在进入"
                confidence == "uncertain" || confidence == "boundary_uncertain" -> "接近范围"
                snapshot.speedMetersPerSecond >= 1.2f -> "在路上"
                else -> "范围外"
            }
            if (name == "家" && matched &&
                locationScenePrefs.stringCompat("last_home_arrival_animation") !=
                locationScenePrefs.stringCompat("timeline_day")) {
                locationScenePrefs.edit().putString("last_home_arrival_animation", locationScenePrefs.stringCompat("timeline_day")).apply()
                if (!Design.isReducedMotion(this)) {
                    sceneNameText.animate().scaleX(1.08f).scaleY(1.08f).setDuration(180L).withEndAction {
                        sceneNameText.animate().scaleX(1f).scaleY(1f).setDuration(420L).start()
                    }.start()
                    toast("到家了")
                }
            }
        }
        sceneDetailText.text = String.format(
            Locale.US,
            "%.5f, %.5f · 精度 ±%.0f m",
            snapshot.latitude,
            snapshot.longitude,
            snapshot.accuracyMeters,
        )
        sceneMetaText.text = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
            .format(java.util.Date(snapshot.capturedAt))
        if (::locationRadar.isInitialized) {
            locationRadar.update(
                snapshot,
                visiblePlaces(snapshot).map {
                    LocationRadarView.RadarPlace(it.id, it.name, it.latitude, it.longitude)
                },
                place?.optString("id").orEmpty(),
                place?.optBoolean("matched", false) == true,
            )
        }
        refreshLocationDistances()
        refreshLocationTimeline()
    }

    private fun recordLocationSample(location: Location) {
        PlaceStore(this).recordTimelineSample(location)
    }

    private fun timelinePointsToday(): List<org.json.JSONObject> {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
        if (locationScenePrefs.stringCompat("timeline_day") != day) return emptyList()
        val points = runCatching { org.json.JSONArray(locationScenePrefs.stringCompat("timeline_points", "[]")) }.getOrNull()
            ?: return emptyList()
        return (0 until points.length()).mapNotNull { points.optJSONObject(it) }
    }

    private fun refreshLocationTimeline() {
        if (!::locationTimeline.isInitialized || !::locationEvents.isInitialized) return
        val rows = timelinePointsToday()
        if (rows.isEmpty()) {
            locationTimeline.setPoints(emptyList())
            if (::timelineDistanceValue.isInitialized) {
                timelineDistanceValue.text = "0 m"
                timelinePointsValue.text = "0"
                timelineStayValue.text = "—"
            }
            locationEvents.removeAllViews()
            locationEvents.addView(TextView(this).apply {
                text = "今天还没有记录到地点变化"
                glassText(12f, tokens.text.secondary)
                setPadding(0, dp(4), 0, dp(4))
            })
            return
        }
        val lats = rows.map { it.optDouble("lat") }
        val lons = rows.map { it.optDouble("lon") }
        val minLat = lats.minOrNull() ?: 0.0
        val maxLat = lats.maxOrNull() ?: minLat
        val minLon = lons.minOrNull() ?: 0.0
        val maxLon = lons.maxOrNull() ?: minLon
        val latSpan = (maxLat - minLat).coerceAtLeast(0.0001)
        val lonSpan = (maxLon - minLon).coerceAtLeast(0.0001)
        locationTimeline.setPoints(rows.map {
            TimelinePoint(
                ((it.optDouble("lon") - minLon) / lonSpan).toFloat(),
                (1.0 - (it.optDouble("lat") - minLat) / latSpan).toFloat(),
                it.optJSONObject("place")?.optString("name").orEmpty(),
                it.optLong("at", 0L),
                it.optDouble("speed_mps", 0.0).toFloat(),
            )
        })
        // 当日摘要：里程累计、记录点数、最近停留
        if (::timelineDistanceValue.isInitialized) {
            var totalMeters = 0.0
            for (index in 1 until rows.size) {
                totalMeters += distanceMeters(
                    rows[index - 1].optDouble("lat"), rows[index - 1].optDouble("lon"),
                    rows[index].optDouble("lat"), rows[index].optDouble("lon"),
                )
            }
            timelineDistanceValue.text = formatDistance(totalMeters)
            timelinePointsValue.text = rows.size.toString()
        }
        // 事件脊柱：最新在上，点击联动星轨高亮
        locationEvents.removeAllViews()
        val events = runCatching { org.json.JSONArray(locationScenePrefs.stringCompat("timeline_events", "[]")) }.getOrNull()
        if (events == null || events.length() == 0) {
            locationEvents.addView(TextView(this).apply {
                text = "移动到已保存地点后，这里会显示到达与离开事件"
                glassText(12f, tokens.text.secondary)
                setPadding(0, dp(4), 0, dp(4))
            })
            if (::timelineStayValue.isInitialized) timelineStayValue.text = "—"
        } else {
            var lastStay = "—"
            for (position in events.length() - 1 downTo 0) {
                val item = events.optJSONObject(position) ?: continue
                if (item.optString("event") == "进入") lastStay = item.optString("place").ifBlank { "—" }
                locationEvents.addView(
                    timelineEventRow(
                        item,
                        isFirst = position == events.length() - 1,
                        isLast = position == 0,
                    ),
                )
            }
            if (::timelineStayValue.isInitialized) timelineStayValue.text = lastStay
        }
    }

    /** 事件脊柱行：进入实心节点、离开空心节点，点击高亮对应轨迹点。 */
    private fun timelineEventRow(item: org.json.JSONObject, isFirst: Boolean, isLast: Boolean): View {
        val enter = item.optString("event", "进入") == "进入"
        val place = item.optString("place")
        val relation = when {
            !enter && item.optString("target").isNotBlank() -> "前往 ${item.optString("target")}"
            enter && item.optString("source").isNotBlank() -> "来自 ${item.optString("source")}"
            else -> ""
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setPadding(0, dp(7), 0, dp(7))
        }
        val spineColor = withAlpha(tokens.glass.strokeRgb, 40)
        val nodeColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        if (!isFirst) {
            nodeColumn.addView(View(this).apply { setBackgroundColor(spineColor) }, LinearLayout.LayoutParams(dp(2), 0, 1f))
        }
        nodeColumn.addView(FrameLayout(this@MainActivity).apply {
            addView(View(this@MainActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (enter) {
                        setColor(tokens.accent.strong)
                    } else {
                        setColor(Color.argb(0, 0, 0, 0))
                        setStroke(dp(2), tokens.text.tertiary)
                    }
                }
            }, FrameLayout.LayoutParams(dp(10), dp(10), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(16), dp(16)))
        if (!isLast) {
            nodeColumn.addView(View(this).apply { setBackgroundColor(spineColor) }, LinearLayout.LayoutParams(dp(2), 0, 1f))
        }
        row.addView(nodeColumn, LinearLayout.LayoutParams(dp(22), -1))
        val textColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textColumn.addView(TextView(this).apply {
            text = "${item.optString("event", "进入")} $place"
            glassText(13f, tokens.text.primary, true)
        })
        if (relation.isNotBlank()) {
            textColumn.addView(TextView(this).apply {
                text = relation
                glassText(10.5f, tokens.text.tertiary)
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(textColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        row.addView(TextView(this).apply {
            text = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
                .format(java.util.Date(item.optLong("at")))
            glassText(11f, tokens.text.secondary)
            typeface = android.graphics.Typeface.MONOSPACE
        })
        row.setOnClickListener { highlightNearestTimelinePoint(item.optLong("at", 0L)) }
        row.pressScale(0.985f)
        return row
    }

    /** 找到与事件时间最近的轨迹点并在星轨上高亮。 */
    private fun highlightNearestTimelinePoint(at: Long) {
        if (!::locationTimeline.isInitialized) return
        val rows = timelinePointsToday()
        if (rows.isEmpty()) {
            toast("今天还没有轨迹点")
            return
        }
        val index = rows.indices.minByOrNull { kotlin.math.abs(rows[it].optLong("at", 0L) - at) } ?: return
        if (kotlin.math.abs(rows[index].optLong("at", 0L) - at) > 45 * 60 * 1000L) {
            toast("该事件附近没有轨迹点")
            return
        }
        locationTimeline.highlight(index)
    }

    private fun refreshLocationDistances() {
        if (!::locationDistances.isInitialized) return
        locationDistances.removeAllViews()
        val snapshot = PlaceStore(this).lastLocation()
        if (snapshot == null) {
            locationDistances.addView(TextView(this).apply {
                text = "开启位置共享后显示附近地点"
                glassText(12f, tokens.text.secondary)
            })
            return
        }
        val places = visiblePlaces(snapshot)
        if (places.isEmpty()) {
            // 区分「根本没存地点」和「存了但都被距离上限挡住」，否则用户会以为地点丢了
            val hasAnyPlace = savedPlaces().isNotEmpty()
            locationDistances.addView(TextView(this).apply {
                text = if (hasAnyPlace) "附近没有在显示范围内的地点" else "尚未保存其他地点"
                glassText(12f, tokens.text.secondary)
            })
            return
        }
        val ranked = places.sortedBy { distanceMeters(snapshot.latitude, snapshot.longitude, it.latitude, it.longitude) }
            .take(5)
            .map { place -> place to distanceMeters(snapshot.latitude, snapshot.longitude, place.latitude, place.longitude) }
        val activePlaceId = currentPlacePayload(
            snapshot.latitude,
            snapshot.longitude,
            snapshot.accuracyMeters,
            updateStability = false,
        )?.takeIf { it.optBoolean("matched", false) }?.optString("id").orEmpty()
        val maxDistance = ranked.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
        ranked.forEachIndexed { index, (place, distance) ->
            val isActive = place.id == activePlaceId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, if (index == 0) dp(4) else dp(12), 0, dp(4))
            }
            val heading = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            heading.addView(TextView(this).apply {
                text = String.format(Locale.US, "%02d", index + 1)
                glassText(11f, if (index == 0) tokens.accent.strong else tokens.text.tertiary, true)
            }, LinearLayout.LayoutParams(dp(26), -2))
            // 方位箭头：真实指向该地点，随移动刷新
            heading.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_arrow_back)
                setColorFilter(if (isActive) tokens.status.neutralText else tokens.text.tertiary)
                rotation = 90f + bearingDegrees(snapshot.latitude, snapshot.longitude, place.latitude, place.longitude)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "${place.name}方位"
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
            heading.addView(TextView(this).apply {
                text = place.name
                glassText(if (index == 0) 18f else 16f, tokens.text.primary, index == 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(TextView(this).apply {
                text = when {
                    isActive -> "当前范围"
                    distance <= place.radiusMeters -> "范围内 · ${formatDistance(distance)}"
                    index == 0 -> "最近 · ${formatDistance(distance)}"
                    else -> formatDistance(distance)
                }
                glassText(11f, if (isActive) tokens.status.neutralText else tokens.text.secondary, isActive)
                gravity = Gravity.END
            })
            row.addView(heading)
            val rail = FrameLayout(this)
            rail.addView(View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(withAlpha(tokens.glass.strokeRgb, 38))
                }
            }, FrameLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(8) })
            rail.addView(View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(if (index == 0) tokens.accent.strong else tokens.text.tertiary)
                }
            }, FrameLayout.LayoutParams(((resources.displayMetrics.widthPixels - dp(80)) * (distance / maxDistance).coerceIn(.08, 1.0)).toInt().coerceAtLeast(dp(10)), dp(3)).apply {
                topMargin = dp(8)
            })
            row.addView(rail, LinearLayout.LayoutParams(-1, dp(14)))
            locationDistances.addView(row)
        }
    }

    private fun formatDistance(distanceMeters: Double): String = when {
        distanceMeters >= 1_000 -> String.format(Locale.US, "%.1f km", distanceMeters / 1_000.0)
        else -> String.format(Locale.US, "%.0f m", distanceMeters)
    }

    private fun savedPlaces(): MutableList<PlaceRecord> {
        return PlaceStore(this).places()
    }

    /**
     * 按「地点显示距离上限」过滤后的地点。
     *
     * 上限为 0（不限制）或拿不到当前位置时原样返回全部，
     * 避免在无法判断距离时把用户已保存的地点整片藏掉。
     */
    /** 当前「地点显示距离上限」的展示文案。 */
    private fun placeVisibleRangeLabel(): String {
        val meters = PlaceStore(this).visibleRadiusMeters()
        return when {
            meters <= 0 -> "不限"
            meters < 1000 -> "$meters 米"
            else -> String.format(Locale.US, "%.1f 公里", meters / 1000.0)
        }
    }

    /** 位置页「附近地点」上方的范围设置行。 */
    private fun placeVisibleRangeRow(): View {
        val valueText = TextView(this).apply {
            text = placeVisibleRangeLabel()
            glassText(12.5f, tokens.text.secondary)
            maxLines = 1
        }
        return settingsRow(
            this,
            title = "显示范围",
            subtitle = "超过该距离的已保存地点不显示在雷达与列表中",
            iconResource = R.drawable.ic_setting_location,
            chevron = true,
            control = valueText,
        ) {
            showPlaceVisibleRangeSheet { valueText.text = placeVisibleRangeLabel() }
        }
    }

    /** 设置地点显示距离上限：留空或填 0 表示不限，只影响本机显示，不删除地点。 */
    private fun showPlaceVisibleRangeSheet(onChanged: () -> Unit) {
        val store = PlaceStore(this)
        val current = store.visibleRadiusMeters()
        val input = glassEditText(this, "0 表示不限，单位米").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            if (current > 0) setText(current.toString())
        }
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(0 to "不限", 1_000 to "1 公里", 10_000 to "10 公里").forEachIndexed { index, (meters, label) ->
            presets.addView(
                secondaryButton(this, label) {
                    store.saveVisibleRadiusMeters(meters)
                    onChanged()
                    refreshLocationSceneText()
                    toast("地点显示范围：${placeVisibleRangeLabel()}")
                },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    if (index > 0) marginStart = dp(6)
                },
            )
        }
        val host = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        host.addView(fieldLabel(this, "距离上限（米）", input))
        host.addView(input, LinearLayout.LayoutParams(-1, dp(48)))
        host.addView(presets, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        GlassSheet(this)
            .title("地点显示范围")
            .message("按当前位置到地点中心的直线距离过滤，只影响这台手机上的显示，不会删除已保存的地点。")
            .content(host)
            .negativeButton("取消") { }
            .positiveButton("保存") { dialog ->
                val parsed = input.text.toString().trim().toIntOrNull() ?: 0
                store.saveVisibleRadiusMeters(parsed)
                dialog.requestDismiss()
                onChanged()
                refreshLocationSceneText()
                toast("地点显示范围：${placeVisibleRangeLabel()}")
            }
            .show()
    }

    private fun visiblePlaces(snapshot: LocationSnapshot?): List<PlaceRecord> {
        val limit = PlaceStore(this).visibleRadiusMeters()
        val all = savedPlaces()
        if (limit <= 0 || snapshot == null) return all
        return all.filter {
            distanceMeters(snapshot.latitude, snapshot.longitude, it.latitude, it.longitude) <= limit
        }
    }

    private fun savePlaces(values: List<PlaceRecord>) {
        PlaceStore(this).save(values)
        renderPlacesChips()
    }

    private fun saveCurrentPlace() {
        val current = lastKnownLocation
        if (current == null) {
            toast("请先开启前台位置共享，获取当前位置后再标记")
            return
        }
        val nameInput = glassEditText(this, "例如 家、公司、健身房")
        val radiusInput = glassEditText(this, "识别半径（米，建议 100 到 300）")
        radiusInput.inputType = InputType.TYPE_CLASS_NUMBER
        radiusInput.setText("150")
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.addView(nameInput, LinearLayout.LayoutParams(-1, dp(48)))
        form.addView(radiusInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val sheet = GlassSheet(this)
        sheet.title("标记当前位置")
            .content(form)
            .negativeButton("取消") { }
            .positiveButton("保存地点") {
                val name = nameInput.text.toString().trim().take(40)
                if (name.isBlank()) {
                    toast("请填写地点名称")
                    return@positiveButton
                }
                val kind = when (name) { "家" -> "home"; "公司" -> "work"; else -> "custom" }
                val radius = radiusInput.text.toString().toIntOrNull()?.coerceIn(20, 5_000) ?: 150
                val values = savedPlaces().filterNot { it.name == name }.toMutableList()
                values.add(PlaceRecord("place-${System.currentTimeMillis()}", name, kind, current.latitude, current.longitude, radius))
                savePlaces(values.takeLast(12))
                refreshLocationSceneText()
                toast("已标记 $name")
                uploadLocation(current, force = true)
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun currentPlacePayload(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        updateStability: Boolean = false,
    ): org.json.JSONObject? = PlaceStore(this).currentPlacePayload(
        latitude,
        longitude,
        accuracyMeters,
        updateStability,
    )

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val output = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, output)
        return output[0].toDouble()
    }

    @Deprecated("Android compatibility callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == backgroundPickCode) {
            val mode = pendingBackgroundMode
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && mode != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivityForResult(WallpaperCropActivity.intent(this, uri), backgroundCropCode)
            } else {
                pendingBackgroundMode = null
            }
            return
        }
        if (requestCode == backgroundCropCode) {
            val mode = pendingBackgroundMode
            pendingBackgroundMode = null
            val output = data?.getStringExtra(WallpaperCropActivity.EXTRA_RESULT_URI)
            if (resultCode == RESULT_OK && mode != null && !output.isNullOrBlank()) {
                val previousUri = ThemeSettings.backgroundUri(this, mode)
                ThemeSettings.saveBackgroundUri(this, mode, output)
                if (previousUri.startsWith("content://") && previousUri != output) {
                    runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(previousUri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
                if (previousUri.startsWith("file://") && previousUri != output) {
                    runCatching { java.io.File(Uri.parse(previousUri).path.orEmpty()).delete() }
                }
                toast("${if (mode == ThemeMode.LIGHT) "日间" else "夜间"}背景已更新")
                smoothRecreate()
            }
            return
        }
        if (requestCode == avatarPickCode) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                // 裁剪页要用同一个 Uri 再读一次，申请持久化读权限
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                startActivityForResult(AvatarCropActivity.intent(this, uri), avatarCropCode)
            }
            return
        }
        if (requestCode == avatarCropCode) {
            if (resultCode == RESULT_OK) {
                refreshCompanionCard()
                toast("头像已更新")
            }
            return
        }
        if (requestCode != screenRequestCode || resultCode != RESULT_OK || data == null) {
            if (requestCode == screenRequestCode) screenText.text = "屏幕录制授权已取消"
            return
        }
        ScreenShareService.start(this, resultCode, data)
    }


    // ------------------------------------------------------------------
    // 屏幕共享
    // ------------------------------------------------------------------

    private fun toggleScreenShare() {
        if (!BuildConfig.ENABLE_SCREEN_SHARE) return
        if (ScreenShareService.isRunning()) {
            ScreenShareService.stop(this)
            screenText.text = "屏幕共享已停止"
            screenButton.text = "开始屏幕共享"
            return
        }
        if (!gateway.isPaired()) {
            toast("请先完成配对")
            return
        }
        gateway.screenWebSocketUrl = screenUrlEdit.text.toString().trim()
        gateway.screenToken = screenTokenEdit.text.toString().trim()
        val endpoint = gateway.validateConfiguredWebSocketUrl(gateway.screenWebSocketUrl)
        if (!endpoint.valid) {
            toast(endpoint.message)
            return
        }
        if (gateway.screenToken.isBlank()) {
            toast("请填写 Screen Companion 授权令牌")
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            waitingForNotificationPermission = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationRequestCode)
            return
        }
        confirmScreenShare()
    }

    private fun confirmScreenShare() {
        val endpoint = gateway.validateConfiguredWebSocketUrl(gateway.screenWebSocketUrl)
        if (!endpoint.valid) {
            toast(endpoint.message)
            return
        }
        val sheet = GlassSheet(this)
        sheet.title("开始屏幕共享？")
            .message(
                "接收端：${Uri.parse(endpoint.normalizedUrl).host.orEmpty()}\n" +
                    "频率：每 8 秒最多一帧 JPEG\n" +
                    "画面不会在本机落盘，可随时从通知栏或本页停止。",
            )
            .negativeButton("取消") { }
            .positiveButton("继续") {
                requestScreenCapturePermission()
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun requestScreenCapturePermission() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(manager.createScreenCaptureIntent(), screenRequestCode)
    }

    /** 表单平时不挂在主页上，收进面板按需显示。 */
    private fun buildScreenShareViews() {
        screenUrlEdit = glassEditText(this, "Screen Companion 地址，例如 ws://电脑组网 IP:6315").apply {
            setText(gateway.screenWebSocketUrl)
        }
        screenTokenEdit = glassEditText(this, "请输入 remote_auth_token", password = true).apply {
            setText(gateway.screenToken)
        }
        screenText = TextView(this).apply {
            text = "点击后将先显示接收端和频率，再由系统确认录屏授权"
            glassText(12f, tokens.text.secondary)
            setPadding(0, dp(12), 0, dp(8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        screenButton = primaryButton(this, "开始屏幕共享") { toggleScreenShare() }
    }

    private fun screenShareSubtitle(): String = if (gateway.screenWebSocketUrl.isBlank()) {
        "未配置 · 点击填写 Screen Companion 地址"
    } else {
        "已配置 · ${gateway.screenWebSocketUrl}"
    }

    private fun showScreenShareSheet() {
        val host = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        host.addView(screenUrlEdit)
        host.addView(fieldLabel(this, "Screen Companion 授权令牌", screenTokenEdit))
        host.addView(screenTokenEdit)
        host.addView(screenText)
        GlassSheet(this).title("屏幕共享").apply {
            content(host)
            neutralButton("开始共享") { toggleScreenShare() }
            negativeButton("关闭") { }
        }.show()
    }

    private fun modeLabel(mode: String): String = when (mode) {
        "watch" -> "一起看"
        "novel" -> "一起读"
        "work" -> "工作协同"
        else -> "视频通话"
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private const val DISCLOSURE_VERSION = 4
        private const val MAX_CACHED_LOCATION_AGE_MS = 2 * 60 * 1000L
        private const val LOCATION_UPLOAD_MIN_INTERVAL_MS = 15_000L
        private const val LOCATION_UPLOAD_MAX_INTERVAL_MS = 55_000L
        private const val LOCATION_UPLOAD_MOVE_METERS = 25f
        private const val LOCATION_RETRY_INTERVAL_MS = 3_000L
        private const val LOCATION_MODE_SWITCH_DELAY_MS = 500L
    }
}

private fun Double.formatCoord(): String = String.format(Locale.US, "%.3f", this)
