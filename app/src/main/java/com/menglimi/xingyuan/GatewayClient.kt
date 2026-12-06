package com.menglimi.xingyuan

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

data class GatewayResult(
    val success: Boolean,
    val statusCode: Int,
    val body: JSONObject?,
    val message: String,
)

class GatewayClient(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("companion_mobile", Context.MODE_PRIVATE)
    private val secureTokens = SecureTokenStore(context.applicationContext)
    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val repairLock = Any()
    private var lastRepairAttemptAt = 0L

    var baseUrl: String
        get() = prefs.stringCompat("base_url")
        set(value) = prefs.edit().putString("base_url", normalizeBaseUrl(value)).apply()

    var pairingToken: String
        get() = secureTokens.get("pairing_token")
        set(value) = secureTokens.put("pairing_token", value)

    var sessionToken: String
        get() = secureTokens.get("session_token")
        set(value) = secureTokens.put("session_token", value)

    var userId: String
        get() = prefs.stringCompat("user_id")
        set(value) = prefs.edit().putString("user_id", value.trim()).apply()

    var screenWebSocketUrl: String
        get() = prefs.stringCompat("screen_ws_url")
        set(value) = prefs.edit().putString("screen_ws_url", value.trim()).apply()

    var screenToken: String
        get() = secureTokens.get("screen_token")
        set(value) = secureTokens.put("screen_token", value)

    val clientId: String
        get() = synchronized(prefs) {
            prefs.stringCompat("client_id").ifBlank {
                "android-${UUID.randomUUID()}".also { generated ->
                    prefs.edit().putString("client_id", generated).commit()
                }
            }
        }

    fun isPaired(): Boolean = sessionToken.isNotBlank() && baseUrl.isNotBlank() && userId.isNotBlank()

    fun health(base: String, callback: (GatewayResult) -> Unit) {
        request(mobilePath("health"), "GET", null, "", targetBase = normalizeBaseUrl(base)) { result ->
            val service = result.body?.optJSONObject("data")?.optString("service").orEmpty()
            if (result.success && service != "reality_companion_mobile") {
                callback(GatewayResult(false, result.statusCode, result.body, "该地址不是 Reality Companion 移动网关"))
            } else {
                callback(result)
            }
        }
    }

    fun pair(
        base: String,
        pairing: String,
        requestedUserId: String,
        deviceName: String,
        callback: (GatewayResult) -> Unit,
    ) {
        val candidateBase = normalizeBaseUrl(base)
        val storedPairing = pairingToken
        // 配对成功后保留配对令牌（Keystore 加密），服务端重启导致会话失效时
        // 可自动重新配对；只有用户主动断开才清除。
        val effectivePairing = pairing.ifBlank { storedPairing }
        if (effectivePairing.isBlank()) {
            deliver(callback, GatewayResult(false, 0, null, "请填写配对令牌"))
            return
        }
        executor.execute {
            val result = pairSync(candidateBase, effectivePairing, requestedUserId, deviceName)
            deliver(callback, result)
        }
    }

    /**
     * 同步配对：网络请求在调用线程执行（executor 后台线程）。
     * 成功时落盘会话并返回新会话令牌，失败返回 null。
     */
    private fun pairSync(
        base: String,
        pairing: String,
        requestedUserId: String,
        deviceName: String,
    ): GatewayResult {
        val candidateBase = normalizeBaseUrl(base)
        if (candidateBase.isBlank()) return GatewayResult(false, 0, null, "请先填写 Reality Companion 移动网关地址")
        val payload = JSONObject()
            .put("user_id", requestedUserId.trim())
            .put("device_name", deviceName)
        val result = executeRequest(mobilePath("pair"), "POST", payload, pairing, candidateBase, DEFAULT_READ_TIMEOUT_MILLIS)
        if (!result.success) {
            return result
        }
        val data = result.body?.optJSONObject("data")
        val issuedSession = data?.optString("session_token").orEmpty().trim()
        val pairedUserId = data?.optString("user_id").orEmpty().trim()
        if (issuedSession.isBlank() || pairedUserId.isBlank()) {
            return GatewayResult(false, 502, result.body, "配对响应缺少会话令牌或用户 ID")
        }
        baseUrl = candidateBase
        // 配对令牌必须落盘（Keystore 加密）：服务端重启清空会话时，
        // 自动重配对依赖它，否则每次都要手动重新输入。
        pairingToken = pairing
        sessionToken = issuedSession
        userId = pairedUserId
        return result
    }

    /**
     * 会话失效自动修复：任何带会话令牌的请求收到 401 时，用保存的
     * 配对令牌透明重新配对并重试一次原请求。单飞 + 10 秒限频，
     * 避免并发请求重复配对或对网关限速造成压力。
     */
    private fun repairSession(target: String): String? = synchronized(repairLock) {
        val now = System.currentTimeMillis()
        if (now - lastRepairAttemptAt < REPAIR_MIN_INTERVAL_MS) return null
        lastRepairAttemptAt = now
        val pairing = pairingToken
        val user = userId
        if (pairing.isBlank() || user.isBlank()) return null
        val result = pairSync(target, pairing, user, "手机陪伴终端 Android")
        if (!result.success) return null
        return sessionToken.ifBlank { null }
    }

    fun status(callback: (GatewayResult) -> Unit) {
        request(mobilePath("status"), "GET", null, sessionToken, callback = callback)
    }

    fun reportDeviceStatus(
        appState: String,
        batteryPercent: Int?,
        charging: Boolean,
        deviceName: String = "",
        platform: String = "android",
        capturedAtMillis: Long = System.currentTimeMillis(),
        callback: ((GatewayResult) -> Unit)? = null,
    ) {
        val payload = JSONObject()
            .put("app_state", appState.trim().lowercase(Locale.ROOT))
            .put("charging", charging)
            .put("device_name", deviceName.trim().take(120))
            .put("platform", platform.trim().lowercase(Locale.ROOT).take(24))
            .put("captured_at", capturedAtMillis)
        if (batteryPercent != null) payload.put("battery_percent", batteryPercent)
        request(
            mobilePath("device/status"),
            "POST",
            payload,
            sessionToken,
        ) { result -> callback?.invoke(result) }
    }

    fun reportDeviceActivity(
        appId: String,
        appLabel: String,
        category: String,
        displayTitle: String = appLabel,
        musicPlaying: Boolean = false,
        musicSource: String = "",
        privacyMode: Boolean = true,
        consent: Boolean = true,
        capturedAtMillis: Long = System.currentTimeMillis(),
        callback: ((GatewayResult) -> Unit)? = null,
    ) {
        val payload = JSONObject()
            .put("app_id", appId.trim())
            .put("app_label", appLabel.trim())
            .put("display_title", displayTitle.trim())
            .put("category", category.trim().lowercase(Locale.ROOT))
            .put("music_playing", musicPlaying)
            .put("music_source", musicSource.trim())
            .put("privacy_mode", privacyMode)
            .put("consent", consent)
            .put("app_state", "foreground")
            .put("captured_at", capturedAtMillis)
        request(
            mobilePath("device/activity"),
            "POST",
            payload,
            sessionToken,
        ) { result -> callback?.invoke(result) }
    }

    /**
     * 读取陪伴形象：Bot 称呼以陪伴插件的 persona 配置为准。
     * bot_name 为空表示插件不可用，终端回落到本地值。
     */
    fun fetchPersona(callback: (GatewayResult) -> Unit) {
        request(mobilePath("persona"), "GET", null, sessionToken, callback = callback)
    }

    /** 写入 Bot 称呼，实际落在陪伴插件的 persona 配置上。 */
    fun savePersona(botName: String, callback: ((GatewayResult) -> Unit)? = null) {
        val payload = JSONObject().put("bot_name", botName.trim().take(12))
        request(mobilePath("persona"), "POST", payload, sessionToken) { result ->
            callback?.invoke(result)
        }
    }

    fun createRoom(mode: String, requestId: String = "", callback: (GatewayResult) -> Unit) {
        val payload = JSONObject()
            .put("mode", mode)
            // 原生客户端标记：网关据此允许统一代理下的 LAN 明文通话
            .put("client", "android_native")
        if (requestId.isNotBlank()) payload.put("request_id", requestId)
        request(
            mobilePath("room/create"),
            "POST",
            payload,
            sessionToken,
            readTimeoutMillis = ROOM_CREATE_READ_TIMEOUT_MILLIS,
            callback = callback,
        )
    }

    fun createGameRoom(gameType: String, requestId: String, callback: (GatewayResult) -> Unit) {
        request(
            mobilePath("game/room/create"),
            "POST",
            JSONObject()
                .put("game_type", gameType)
                .put("request_id", requestId),
            sessionToken,
            readTimeoutMillis = ROOM_CREATE_READ_TIMEOUT_MILLIS,
            callback = callback,
        )
    }

    fun prepareRooms(callback: ((GatewayResult) -> Unit)? = null) {
        request(mobilePath("room/prepare"), "POST", JSONObject(), sessionToken) { result -> callback?.invoke(result) }
    }

    fun uploadLocation(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        altitudeMeters: Double?,
        speedMetersPerSecond: Float,
        bearing: Float,
        capturedAtMillis: Long,
        label: String = "",
        place: JSONObject? = null,
        callback: ((GatewayResult) -> Unit)? = null,
    ) {
        val payload = JSONObject()
            .put("latitude", latitude)
            .put("longitude", longitude)
            .put("accuracy_m", accuracyMeters.toDouble())
            .put("speed_mps", speedMetersPerSecond.toDouble())
            .put("bearing", bearing.toDouble())
            .put("captured_at", capturedAtMillis)
            .put("label", label)
        if (altitudeMeters != null) payload.put("altitude_m", altitudeMeters)
        if (place != null) payload.put("place", place)
        request(
            mobilePath("location"),
            "POST",
            payload,
            sessionToken,
        ) { result -> callback?.invoke(result) }
    }

    fun revokeLocation(callback: (GatewayResult) -> Unit) {
        request(mobilePath("location/revoke"), "POST", JSONObject(), sessionToken, callback = callback)
    }

    fun heartbeatLocation(callback: (GatewayResult) -> Unit) {
        request(mobilePath("location/heartbeat"), "POST", JSONObject(), sessionToken, callback = callback)
    }

    fun screenHeartbeat(streaming: Boolean, clientId: String, callback: ((GatewayResult) -> Unit)? = null) {
        request(
            mobilePath("screen/heartbeat"),
            "POST",
            JSONObject().put("streaming", streaming).put("client_id", clientId),
            sessionToken,
        ) { result -> callback?.invoke(result) }
    }

    fun closeSession(callback: ((GatewayResult) -> Unit)? = null) {
        // 断开连接不应触发自动重配对复活会话
        request(mobilePath("session/close"), "POST", JSONObject(), sessionToken, allowRepair = false) { result ->
            if (result.success) {
                clearLocalSession()
            }
            callback?.invoke(result)
        }
    }

    fun clearLocalSession() {
        pairingToken = ""
        sessionToken = ""
        userId = ""
        baseUrl = ""
        prefs.edit().remove("client_id").apply()
    }

    fun clearExpiredSession() {
        // 保留配对令牌：会话失效可能是服务端重启等临时原因，
        // 自动重配对仍需它；只有用户主动断开才全量清除。
        sessionToken = ""
        userId = ""
    }

    private fun request(
        path: String,
        method: String,
        payload: JSONObject?,
        token: String,
        targetBase: String = baseUrl,
        readTimeoutMillis: Int = DEFAULT_READ_TIMEOUT_MILLIS,
        allowRepair: Boolean = true,
        callback: (GatewayResult) -> Unit,
    ) {
        val target = normalizeBaseUrl(targetBase)
        if (target.isBlank()) {
            deliver(callback, GatewayResult(false, 0, null, "请先填写 Reality Companion 移动网关地址"))
            return
        }
        executor.execute {
            var result = executeRequest(path, method, payload, token, target, readTimeoutMillis)
            val legacyPath = legacyMobilePath(path)
            if (result.statusCode == HttpURLConnection.HTTP_NOT_FOUND && legacyPath != path) {
                result = executeRequest(legacyPath, method, payload, token, target, readTimeoutMillis)
            }
            // 会话令牌被服务端拒绝（AstrBot 重启清空内存会话、TTL 过期）时，
            // 用保存的配对令牌透明重配对并重试一次原请求。
            if (!result.success &&
                result.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED &&
                allowRepair &&
                token == sessionToken &&
                pairingToken.isNotBlank()
            ) {
                val repaired = repairSession(target)
                if (!repaired.isNullOrBlank() && repaired != token) {
                    result = executeRequest(path, method, payload, repaired, target, readTimeoutMillis)
                }
            }
            deliver(callback, result)
        }
    }

    /** 在当前线程执行一次 HTTP 请求；网络异常返回失败结果而非抛出。 */
    private fun executeRequest(
        path: String,
        method: String,
        payload: JSONObject?,
        token: String,
        target: String,
        readTimeoutMillis: Int,
    ): GatewayResult {
        var connection: HttpURLConnection? = null
        return try {
            val validation = NetworkEndpointPolicy.validateGatewayBaseUrl(
                target,
                allowPrivateCleartext = cleartextPermitted(),
            )
            if (!validation.valid) {
                return GatewayResult(false, 0, null, validation.message)
            }
            connection = (URL(validation.normalizedUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 8000
                readTimeout = readTimeoutMillis
                useCaches = false
                instanceFollowRedirects = false
                doInput = true
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) setRequestProperty("X-Companion-Mobile-Token", token)
                if (payload != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    outputStream.use { stream ->
                        stream.write(payload.toString().toByteArray(StandardCharsets.UTF_8))
                    }
                }
            }
            val code = connection.responseCode
            val stream = if (code in 200..399) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).readText()
            }.orEmpty()
            val body = runCatching { JSONObject(text) }.getOrNull()
            val success = code in 200..299 && body?.optBoolean("ok", false) == true
            val message = body?.optString("message").orEmpty().ifBlank {
                if (success) "" else "请求失败（HTTP $code）"
            }
            GatewayResult(success, code, body, message)
        } catch (error: Exception) {
            GatewayResult(false, 0, null, error.message ?: "网络连接失败")
        } finally {
            connection?.disconnect()
        }
    }

    private fun deliver(callback: (GatewayResult) -> Unit, result: GatewayResult) {
        mainHandler.post { callback(result) }
    }

    companion object {
        // The phone connects to Reality Companion's dedicated port, so the
        // canonical API is rooted at that listener rather than AstrBot's
        // Dashboard extension namespace.
        private const val MOBILE_GATEWAY_PREFIX = ""
        private const val DEFAULT_READ_TIMEOUT_MILLIS = 15_000
        private const val ROOM_CREATE_READ_TIMEOUT_MILLIS = 90_000
        private const val REPAIR_MIN_INTERVAL_MS = 10_000L

        fun normalizeBaseUrl(value: String): String = value.trim().trimEnd('/')

        fun validateWebSocketUrl(value: String): EndpointValidation =
            NetworkEndpointPolicy.validateScreenWebSocketUrl(value)

        private fun mobilePath(endpoint: String): String =
            "${MOBILE_GATEWAY_PREFIX}/${endpoint.trim('/')}"

        private fun legacyMobilePath(path: String): String {
            if (path.startsWith("/astrbot_plugin_reality_companion/mobile/")) return path
            return "/astrbot_plugin_reality_companion/mobile$path"
        }
    }

    fun validateConfiguredWebSocketUrl(value: String): EndpointValidation =
        NetworkEndpointPolicy.validateScreenWebSocketUrl(
            value,
            allowPrivateCleartext = cleartextPermitted(),
        )

    private fun cleartextPermitted(): Boolean = BuildConfig.PRIVATE_CLEARTEXT_ENABLED
}
