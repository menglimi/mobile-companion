package com.menglimi.xingyuan

import android.annotation.SuppressLint
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class RoomActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var loadingText: TextView
    private lateinit var errorPanel: LinearLayout
    private lateinit var errorMessage: TextView
    private var roomUrl = ""
    private var roomMode = "call"
    private var roomLoaded = false
    private var pendingMediaRequest: PermissionRequest? = null
    private var pendingMediaResources = emptyArray<String>()
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var initialized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializeRoom()
    }

    private fun initializeRoom() {
        initialized = false
        runCatching { initializeRoomContent() }.onFailure { error ->
            showActivityFailure(modeLabel(roomMode), error, ::initializeRoom)
        }
    }

    private fun initializeRoomContent() {
        roomUrl = NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
            intent.getStringExtra("room_url").orEmpty(),
            GatewayClient(this).baseUrl,
        )
        roomMode = intent.getStringExtra("room_mode").orEmpty().ifBlank { "call" }
        enableGlassEdgeToEdge(window)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassBackgroundDrawable(this@RoomActivity)
        }
        val roomContainer = FrameLayout(this)
        webView = buildWebView()
        roomContainer.addView(webView, FrameLayout.LayoutParams(-1, -1))

        progress = ProgressBar(this).apply {
            isIndeterminate = true
            contentDescription = getString(R.string.room_loading)
        }
        roomContainer.addView(
            progress,
            FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER),
        )
        loadingText = TextView(this).apply {
                text = when (roomMode) {
                    "call" -> "正在建立安全通话…"
                    "game" -> "正在进入游戏房间…"
                    else -> "正在进入共同房间…"
                }
                glassText(13f, tokens.text.secondary)
                gravity = Gravity.CENTER
            }
        roomContainer.addView(
            loadingText,
            FrameLayout.LayoutParams(-1, dp(28), Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL).apply {
                topMargin = dp(62)
            },
        )

        errorPanel = buildErrorPanel()
        roomContainer.addView(
            errorPanel,
            FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                marginStart = dp(24)
                marginEnd = dp(24)
            },
        )
        root.addView(roomContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        applyGlassSystemInsets(root)
        setContentView(root)
        applyPendingFadeIn(root)

        if (!validRoomUrl(roomUrl)) {
            showRoomError(
                if (roomUrl.isBlank()) getString(R.string.room_link_empty)
                else getString(R.string.room_link_invalid),
            )
        } else {
            loadRoom()
        }
        initialized = true
    }

    private fun buildErrorPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = glassPanel(this@RoomActivity, withAlpha(tokens.status.errorText, 78))

        errorMessage = TextView(this@RoomActivity).apply {
            text = getString(R.string.room_load_failed)
            glassText(14f, tokens.status.errorText, true)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE
        }
        addView(errorMessage, LinearLayout.LayoutParams(-1, -2))
        addView(secondaryButton(this@RoomActivity, getString(R.string.room_retry)) {
            loadRoom()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
            topMargin = dp(12)
        })
        visibility = View.GONE
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView = WebView(this).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setBackgroundColor(Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.setSupportZoom(false)
        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                errorPanel.visibility = View.GONE
                setRoomLoadingVisible(true)
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                setRoomLoadingVisible(false)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    showRoomError(
                        getString(R.string.room_load_failed) + "（${request.url.host ?: "房间"} · ${error.description ?: "网络错误"}）",
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse,
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                    showRoomError(getString(R.string.room_http_error, errorResponse.statusCode))
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (sameOrigin(request.url, Uri.parse(roomUrl))) return false
                android.widget.Toast.makeText(
                    this@RoomActivity,
                    getString(R.string.room_external_navigation_blocked),
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            // 房间页面连接失败（如轮询接口不可达）时，控制台日志是定位依据
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                android.util.Log.d(
                    "RoomConsole",
                    "[${message.lineNumber()}] ${message.message()}",
                )
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { handleMediaPermissionRequest(request) }
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                val intent = fileChooserParams.createIntent().apply {
                    type = "video/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                return try {
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST_CODE)
                    true
                } catch (_: Exception) {
                    fileChooserCallback = null
                    false
                }
            }
        }
    }

    private fun handleMediaPermissionRequest(request: PermissionRequest) {
        if (!sameOrigin(request.origin, Uri.parse(roomUrl))) {
            request.deny()
            return
        }
        val allowed = request.resources.filter { resource ->
            resource == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                (resource == PermissionRequest.RESOURCE_VIDEO_CAPTURE && roomMode == "call")
        }.toTypedArray()
        if (allowed.isEmpty()) {
            request.deny()
            return
        }
        val permissions = buildList {
            if (allowed.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.RECORD_AUDIO)
            if (allowed.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
                checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.CAMERA)
        }
        if (permissions.isEmpty()) {
            request.grant(allowed)
        } else {
            pendingMediaRequest?.deny()
            pendingMediaRequest = request
            pendingMediaResources = allowed
            requestPermissions(permissions.toTypedArray(), MEDIA_PERMISSION_REQUEST_CODE)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != MEDIA_PERMISSION_REQUEST_CODE) return
        val request = pendingMediaRequest ?: return
        val grantedResources = pendingMediaResources.filter { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                    checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                else -> false
            }
        }.toTypedArray()
        if (grantedResources.isEmpty()) request.deny() else request.grant(grantedResources)
        pendingMediaRequest = null
        pendingMediaResources = emptyArray()
    }

    @Deprecated("Android compatibility callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_CHOOSER_REQUEST_CODE) return
        val result = if (resultCode == RESULT_OK) {
            WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        } else null
        fileChooserCallback?.onReceiveValue(result)
        fileChooserCallback = null
    }

    private fun loadRoom() {
        if (!validRoomUrl(roomUrl)) {
            showRoomError(
                if (roomUrl.isBlank()) getString(R.string.room_link_empty)
                else getString(R.string.room_link_invalid),
            )
            return
        }
        roomLoaded = true
        errorPanel.visibility = View.GONE
        errorPanel.alpha = 1f
        setRoomLoadingVisible(true)
        webView.loadUrl(roomUrl)
    }

    private fun showRoomError(message: String = getString(R.string.room_load_failed)) {
        errorMessage.text = message
        setRoomLoadingVisible(false)
        if (errorPanel.visibility != View.VISIBLE) {
            errorPanel.visibility = View.VISIBLE
            errorPanel.alpha = 0f
            errorPanel.slideIn(MotionSide.BOTTOM, distanceDp = 16, duration = Design.DURATION_SLOW_MS)
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        pendingMediaRequest?.deny()
        pendingMediaRequest = null
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        if (::webView.isInitialized) {
            runCatching { webView.stopLoading() }
            runCatching { webView.loadUrl("about:blank") }
            runCatching { webView.clearHistory() }
            runCatching { webView.removeAllViews() }
            runCatching { webView.destroy() }
        }
        initialized = false
        super.onDestroy()
    }

    private fun modeLabel(mode: String): String = when (mode) {
        "watch" -> getString(R.string.room_mode_watch)
        "work" -> getString(R.string.room_mode_work)
        "game" -> getString(R.string.room_mode_game)
        else -> getString(R.string.room_mode_call)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun sameOrigin(left: Uri, right: Uri): Boolean {
        val leftPort = if (left.port > 0) left.port else if (left.scheme == "https") 443 else 80
        val rightPort = if (right.port > 0) right.port else if (right.scheme == "https") 443 else 80
        return left.scheme.equals(right.scheme, ignoreCase = true) &&
            left.host.equals(right.host, ignoreCase = true) &&
            leftPort == rightPort
    }

    private fun setRoomLoadingVisible(visible: Boolean) {
        val target = if (visible) View.VISIBLE else View.GONE
        progress.visibility = target
        loadingText.visibility = target
        if (visible) {
            progress.alpha = 1f
            loadingText.alpha = 1f
        }
    }

    private fun validRoomUrl(value: String): Boolean {
        return NetworkEndpointPolicy.validateRoomUrl(
            value,
            roomMode,
            BuildConfig.PRIVATE_CLEARTEXT_ENABLED,
        ).valid
    }

    companion object {
        private const val MEDIA_PERMISSION_REQUEST_CODE = 701
        private const val FILE_CHOOSER_REQUEST_CODE = 702
    }
}
