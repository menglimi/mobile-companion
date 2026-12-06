package com.menglimi.xingyuan

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class ScreenShareController(
    context: Context,
    private val gateway: GatewayClient,
    private val webSocketUrl: String,
    private val token: String,
    private val clientId: String,
    private val onState: (message: String, running: Boolean) -> Unit,
) {
    private val appContext = context.applicationContext
    private val projectionManager = appContext.getSystemService(MediaProjectionManager::class.java)
    private val sending = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var webSocket: WebSocket? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    @Volatile private var running = false
    @Volatile private var transportReady = false
    private var resultCode = 0
    private var resultData: Intent? = null
    private var width = 720
    private var height = 1280
    private var density = 1
    private var lastCaptureAt = 0L

    private val authTimeout = Runnable {
        if (running && !transportReady) finish("屏幕接收端鉴权超时")
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (!running || !transportReady) return
            gateway.screenHeartbeat(true, clientId)
            handler?.postDelayed(this, HEARTBEAT_INTERVAL_MS)
        }
    }

    fun start(resultCode: Int, data: Intent) {
        if (running || stopping.get()) return
        running = true
        this.resultCode = resultCode
        resultData = Intent(data)
        thread = HandlerThread("xingyuan-screen-capture").also { it.start() }
        handler = Handler(thread!!.looper)
        onState("正在连接屏幕接收端", true)
        handler?.post { connectWebSocket() }
    }

    fun stop() {
        finish("屏幕共享已停止")
    }

    fun isRunning(): Boolean = running

    private fun connectWebSocket() {
        if (!running || stopping.get()) return
        val validation = gateway.validateConfiguredWebSocketUrl(webSocketUrl)
        if (!validation.valid) {
            finish(validation.message)
            return
        }
        val request = try {
            Request.Builder().url(validation.normalizedUrl).build()
        } catch (_: IllegalArgumentException) {
            finish("Screen Companion WebSocket 地址格式无效")
            return
        }
        webSocket = HTTP_CLIENT.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (token.isNotBlank() && !webSocket.send(JSONObject().put("token", token).toString())) {
                    finish("无法向屏幕接收端发送鉴权信息")
                    return
                }
                onState("屏幕接收端已连接，正在验证授权", true)
                // The receiver replies with either `authenticated` or `ready`.
                // Do not create the capture surface before that handshake, even
                // when the receiver is intentionally configured without a token.
                handler?.postDelayed(authTimeout, AUTH_TIMEOUT_MS)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val payload = runCatching { JSONObject(text) }.getOrNull() ?: return
                val status = payload.optString("status")
                if (status == "authenticated" || status == "ready") {
                    handler?.removeCallbacks(authTimeout)
                    handler?.post { beginProjection() }
                    return
                }
                val error = payload.optString("error")
                if (error.isNotBlank()) finish("屏幕接收端拒绝画面：$error")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finish("屏幕连接失败：${t.message ?: "网络错误"}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!stopping.get()) {
                    val detail = reason.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
                    finish("屏幕连接已关闭$detail")
                }
            }
        })
    }

    private fun beginProjection() {
        if (!running || stopping.get() || transportReady) return
        try {
            val data = resultData ?: throw IllegalStateException("屏幕录制授权数据已失效")
            resultData = null
            projection = projectionManager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("系统没有返回屏幕录制授权")
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    finish("系统已停止屏幕共享")
                }
            }, handler)

            val metrics = appContext.resources.displayMetrics
            val scale = minOf(
                1f,
                MAX_CAPTURE_WIDTH.toFloat() / metrics.widthPixels.coerceAtLeast(1),
                MAX_CAPTURE_HEIGHT.toFloat() / metrics.heightPixels.coerceAtLeast(1),
            )
            width = (metrics.widthPixels * scale).roundToInt().coerceAtLeast(1)
            height = (metrics.heightPixels * scale).roundToInt().coerceAtLeast(1)
            density = metrics.densityDpi
            imageReader = ImageReader.newInstance(width, height, android.graphics.PixelFormat.RGBA_8888, 2)
            imageReader?.setOnImageAvailableListener(::onImageAvailable, handler)
            virtualDisplay = projection?.createVirtualDisplay(
                "手机陪伴终端屏幕共享",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                null,
                handler,
            ) ?: throw IllegalStateException("无法创建屏幕采集画面")
            transportReady = true
            lastCaptureAt = 0L
            gateway.screenHeartbeat(true, clientId)
            handler?.postDelayed(heartbeat, HEARTBEAT_INTERVAL_MS)
            onState("手机屏幕已连接，每 8 秒最多上报一帧", true)
        } catch (error: Exception) {
            finish("屏幕录制启动失败：${error.message ?: "未知错误"}")
        }
    }

    private fun onImageAvailable(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        if (
            !running ||
            !transportReady ||
            now - lastCaptureAt < CAPTURE_INTERVAL_MS ||
            !sending.compareAndSet(false, true)
        ) {
            image.close()
            return
        }
        lastCaptureAt = now
        var raw: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            val plane = image.planes.firstOrNull() ?: return
            val buffer: ByteBuffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride
            raw = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            raw.copyPixelsFromBuffer(buffer)
            cropped = Bitmap.createBitmap(raw, 0, 0, image.width, image.height)
            val output = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            val json = JSONObject()
                .put("type", "screenshot_bundle")
                .put("image", Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP))
                .put("window_title", "Android 手机屏幕")
                .put("system_stats", JSONObject().put("client_kind", "android"))
                .put("timestamp", System.currentTimeMillis() / 1000.0)
                .put("client_id", clientId)
            if (webSocket?.send(json.toString()) != true) {
                finish("屏幕连接已不可用")
            }
        } catch (error: Exception) {
            onState("屏幕帧处理失败：${error.message ?: "未知错误"}", true)
        } finally {
            if (cropped !== raw) cropped?.recycle()
            raw?.recycle()
            image.close()
            sending.set(false)
        }
    }

    private fun finish(message: String) {
        if (!stopping.compareAndSet(false, true)) return
        running = false
        transportReady = false
        resultData = null
        handler?.removeCallbacksAndMessages(null)
        val socket = webSocket
        webSocket = null
        socket?.close(1000, "capture_stopped")
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        val currentProjection = projection
        projection = null
        currentProjection?.stop()
        thread?.quitSafely()
        thread = null
        handler = null
        gateway.screenHeartbeat(false, clientId)
        onState(message, false)
    }

    companion object {
        private const val MAX_CAPTURE_WIDTH = 1080
        private const val MAX_CAPTURE_HEIGHT = 1920
        private const val JPEG_QUALITY = 62
        private const val CAPTURE_INTERVAL_MS = 8_000L
        private const val HEARTBEAT_INTERVAL_MS = 30_000L
        private const val AUTH_TIMEOUT_MS = 12_000L
        private val HTTP_CLIENT = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
    }
}
