package com.menglimi.xingyuan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.round

class LocationShareService : Service() {
    private lateinit var gateway: GatewayClient
    private lateinit var locationManager: LocationManager
    private var provider = ""
    private var lastUploadAt = 0L
    private var lastSuccessfulUploadAt = 0L
    private var latestLocation: Location? = null
    private var lastUploadedLocation: Location? = null
    private var uploadInFlight = false
    private var retryAttempt = 0
    private var nextNetworkAttemptAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val placeStore by lazy { PlaceStore(this) }
    private val activityCollector by lazy { AppActivityCollector(this) }
    private val sharePrefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val privacyPrefs by lazy { getSharedPreferences("companion_privacy", MODE_PRIVATE) }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (shouldUseLocation(location)) {
                latestLocation = location
                provider = location.provider.orEmpty()
                uploadLocation(location)
            }
        }
    }

    private val reliabilityTask = object : Runnable {
        override fun run() {
            if (!active.get()) return
            val now = System.currentTimeMillis()
            if (!uploadInFlight && now >= nextNetworkAttemptAt &&
                lastSuccessfulUploadAt > 0L && now - lastSuccessfulUploadAt >= HEARTBEAT_INTERVAL_MS
            ) {
                heartbeatLocation()
            }
            handler.postDelayed(this, RELIABILITY_CHECK_INTERVAL_MS)
        }
    }

    private val retryTask = Runnable {
        if (!active.get() || uploadInFlight) return@Runnable
        val latest = latestLocation
        if (latest != null && System.currentTimeMillis() - latest.time in 0..MAX_RETRY_LOCATION_AGE_MS) {
            uploadLocation(latest, force = true)
        } else {
            heartbeatLocation()
        }
    }

    private val activityTask = object : Runnable {
        override fun run() {
            if (!active.get()) return
            reportRecentActivity()
            handler.postDelayed(this, ACTIVITY_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        gateway = GatewayClient(applicationContext)
        locationManager = getSystemService(LocationManager::class.java)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSharing()
            ACTION_STOP -> stopSharing(revoke = true, message = "持续位置共享已关闭")
            null -> if (sharePrefs.getBoolean(KEY_CONTINUATION_ENABLED, false)) startSharing() else stopSelf(startId)
            else -> stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        runCatching { locationManager.removeUpdates(locationListener) }
        handler.removeCallbacksAndMessages(null)
        active.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun startSharing() {
        if (!BuildConfig.ENABLE_LOCATION_SHARING || !gateway.isPaired() || !hasLocationPermission()) {
            stopSharing(revoke = false, message = "位置共享无法启动：缺少配对或位置权限")
            return
        }
        val selectedProviders = availableProviders()
        if (selectedProviders.isEmpty()) {
            stopSharing(revoke = false, message = "位置共享无法启动：系统定位服务不可用")
            return
        }
        try {
            startForegroundCompat("正在共享位置")
            provider = selectedProviders.joinToString("+")
            selectedProviders.forEach { selectedProvider ->
                locationManager.requestLocationUpdates(
                    selectedProvider,
                    UPDATE_INTERVAL_MS,
                    UPDATE_DISTANCE_METERS,
                    locationListener,
                    mainLooper,
                )
            }
            sharePrefs.edit().putBoolean(KEY_CONTINUATION_ENABLED, true).apply()
            active.set(true)
            reportRecentActivity()
            handler.removeCallbacks(activityTask)
            handler.postDelayed(activityTask, ACTIVITY_INTERVAL_MS)
            lastSuccessfulUploadAt = sharePrefs.getLong(KEY_LAST_SUCCESSFUL_UPLOAD_AT, 0L)
            publish("正在共享位置 · 等待新定位")
            handler.removeCallbacks(reliabilityTask)
            handler.postDelayed(reliabilityTask, RELIABILITY_CHECK_INTERVAL_MS)
            selectedProviders.mapNotNull { selectedProvider ->
                locationManager.getLastKnownLocation(selectedProvider)
            }.filter { System.currentTimeMillis() - it.time in 0..MAX_CACHED_LOCATION_AGE_MS }
                .maxWithOrNull(compareBy<Location> { it.time }.thenBy { -it.accuracy })
                ?.let { cached ->
                    latestLocation = cached
                    uploadLocation(cached, force = true)
                }
            if (latestLocation == null && lastSuccessfulUploadAt > 0L) {
                heartbeatLocation()
            }
        } catch (_: SecurityException) {
            stopSharing(revoke = false, message = "位置共享已停止：位置权限不可用")
        } catch (error: Exception) {
            stopSharing(revoke = false, message = "位置共享已停止：${error.message ?: "系统拒绝前台服务"}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun uploadLocation(location: Location, force: Boolean = false) {
        if (!active.get() || !gateway.isPaired() || uploadInFlight) return
        val now = System.currentTimeMillis()
        placeStore.saveLastLocation(
            location.latitude,
            location.longitude,
            location.accuracy,
            location.time,
            if (location.hasSpeed()) location.speed else 0f,
            if (location.hasBearing()) location.bearing else 0f,
        )
        placeStore.recordTimelineSample(location, now)
        if (!force && !uploadDue(location, now)) return
        lastUploadAt = now
        lastUploadedLocation = location
        uploadInFlight = true
        val latitude = round(location.latitude * 1000.0) / 1000.0
        val longitude = round(location.longitude * 1000.0) / 1000.0
        gateway.uploadLocation(
            latitude,
            longitude,
            location.accuracy,
            if (location.hasAltitude()) location.altitude else null,
            if (location.hasSpeed()) location.speed else 0f,
            if (location.hasBearing()) location.bearing else 0f,
            location.time,
            placeStore.locationLabel(),
            placeStore.currentPlacePayload(
                location.latitude,
                location.longitude,
                location.accuracy,
                updateStability = false,
            ),
        ) callback@{ result ->
            uploadInFlight = false
            if (!active.get()) return@callback
            if (result.success) {
                retryAttempt = 0
                nextNetworkAttemptAt = 0L
                lastSuccessfulUploadAt = System.currentTimeMillis()
                sharePrefs.edit()
                    .putLong(KEY_LAST_LOCATION_AT, location.time)
                    .putLong(KEY_LAST_SUCCESSFUL_UPLOAD_AT, lastSuccessfulUploadAt)
                    .putFloat(KEY_LAST_ACCURACY_METERS, location.accuracy)
                    .putString(KEY_LAST_PROVIDER, location.provider.orEmpty())
                    .remove(KEY_LAST_ERROR)
                    .apply()
                publish(statusMessage("已上报", location.accuracy, location.time))
            } else {
                sharePrefs.edit().putString(KEY_LAST_ERROR, result.message.take(160)).apply()
                publish("位置上报失败 · ${result.message.take(80)} · 将自动重试")
                scheduleRetry()
            }
        }
    }

    private fun reportRecentActivity() {
        if (!privacyPrefs.getBoolean(KEY_ACTIVITY_SHARE_ENABLED, false) || !gateway.isPaired()) return
        val privacyMode = privacyPrefs.getBoolean(KEY_ACTIVITY_PRIVACY_MODE, true)
        val summary = runCatching { activityCollector.latestExternalApp(privacyMode) }.getOrNull() ?: return
        runCatching {
            gateway.reportDeviceActivity(
                summary.appId,
                summary.appLabel,
                summary.category,
                displayTitle = summary.appLabel,
                musicPlaying = summary.musicPlaying,
                musicSource = summary.musicSource,
                privacyMode = privacyMode,
            )
        }
    }

    /**
     * 移动感知节流：移动时最快 15 秒一报（位移 ≥25 米即可），
     * 静止时保持长周期兜底，兼顾及时性与流量/电量。
     */
    private fun uploadDue(location: Location, now: Long): Boolean {
        val sinceLast = now - lastUploadAt
        if (sinceLast >= UPLOAD_INTERVAL_MS) return true
        if (sinceLast < MIN_UPLOAD_INTERVAL_MS) return false
        val last = lastUploadedLocation ?: return true
        val distance = FloatArray(1)
        Location.distanceBetween(last.latitude, last.longitude, location.latitude, location.longitude, distance)
        return distance[0] >= UPLOAD_MOVE_METERS
    }

    private fun heartbeatLocation() {
        if (!active.get() || !gateway.isPaired() || uploadInFlight) return
        uploadInFlight = true
        gateway.heartbeatLocation heartbeat@{ result ->
            uploadInFlight = false
            if (!active.get()) return@heartbeat
            if (result.success) {
                retryAttempt = 0
                nextNetworkAttemptAt = 0L
                lastSuccessfulUploadAt = System.currentTimeMillis()
                sharePrefs.edit().putLong(KEY_LAST_SUCCESSFUL_UPLOAD_AT, lastSuccessfulUploadAt).remove(KEY_LAST_ERROR).apply()
                val latest = latestLocation
                publish(if (latest != null) statusMessage("已保活", latest.accuracy, latest.time) else "位置共享在线 · 等待新定位")
            } else {
                sharePrefs.edit().putString(KEY_LAST_ERROR, result.message.take(160)).apply()
                publish("位置保活失败 · ${result.message.take(80)} · 将自动重试")
                if (result.statusCode == 409) {
                    latestLocation = null
                    publish("服务端位置已失效 · 正在等待新定位")
                }
                scheduleRetry()
            }
        }
    }

    private fun scheduleRetry() {
        handler.removeCallbacks(retryTask)
        val delay = LocationReliabilityPolicy.retryDelayMillis(retryAttempt++)
        nextNetworkAttemptAt = System.currentTimeMillis() + delay
        handler.postDelayed(retryTask, delay)
    }

    private fun shouldUseLocation(candidate: Location): Boolean {
        val current = latestLocation ?: return true
        return LocationReliabilityPolicy.shouldReplace(
            current.time,
            current.accuracy,
            current.provider.orEmpty(),
            candidate.time,
            candidate.accuracy,
            candidate.provider.orEmpty(),
        )
    }

    private fun statusMessage(action: String, accuracy: Float, capturedAt: Long): String {
        val ageSeconds = ((System.currentTimeMillis() - capturedAt).coerceAtLeast(0L) / 1000L)
        val age = if (ageSeconds < 60L) "刚刚定位" else "定位于 ${ageSeconds / 60L} 分钟前"
        return String.format(Locale.US, "%s · %s · ±%.0f 米", action, age, accuracy)
    }

    private fun stopSharing(revoke: Boolean, message: String) {
        runCatching { locationManager.removeUpdates(locationListener) }
        handler.removeCallbacksAndMessages(null)
        sharePrefs.edit().putBoolean(KEY_CONTINUATION_ENABLED, false).apply()
        active.set(false)
        if (revoke && gateway.isPaired()) gateway.revokeLocation { }
        sendBroadcast(
            Intent(ACTION_STATE)
                .setPackage(packageName)
                .putExtra(EXTRA_RUNNING, false)
                .putExtra(EXTRA_MESSAGE, message),
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun availableProviders(): List<String> {
        val providers = locationManager.getProviders(true)
        val fineGranted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return buildList {
            if (fineGranted && providers.contains(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
            if ((coarseGranted || fineGranted) && providers.contains(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
        }.distinct()
    }

    @SuppressLint("NotificationPermission", "ForegroundServiceType")
    private fun startForegroundCompat(message: String) {
        val notification = buildNotification(message)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @SuppressLint("NotificationPermission")
    private fun publish(message: String) {
        currentMessage = message
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(message))
        sendBroadcast(
            Intent(ACTION_STATE)
                .setPackage(packageName)
                .putExtra(EXTRA_RUNNING, true)
                .putExtra(EXTRA_MESSAGE, message),
        )
    }

    private fun buildNotification(message: String): Notification = Notification.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_location)
        .setContentTitle("手机陪伴终端正在共享位置")
        .setContentText(message)
        .setCategory(Notification.CATEGORY_SERVICE)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(
            PendingIntent.getActivity(this, CONTENT_REQUEST_CODE, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
        )
        .addAction(
            Notification.Action.Builder(
                null,
                "停止共享",
                PendingIntent.getService(this, STOP_REQUEST_CODE, Intent(this, LocationShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            ).build(),
        )
        .build()

    private fun createNotificationChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "持续位置共享", NotificationManager.IMPORTANCE_LOW).apply {
                description = "持续位置共享运行时显示；可从这里立即停止"
                setShowBadge(false)
            },
        )
    }

    companion object {
        const val ACTION_START = "com.menglimi.xingyuan.action.START_LOCATION_SHARE"
        const val ACTION_STOP = "com.menglimi.xingyuan.action.STOP_LOCATION_SHARE"
        const val ACTION_STATE = "com.menglimi.xingyuan.action.LOCATION_SHARE_STATE"
        const val EXTRA_RUNNING = "running"
        const val EXTRA_MESSAGE = "message"

        private const val CHANNEL_ID = "xingyuan_location_share"
        internal const val PREFS = "location_share_service"
        internal const val KEY_CONTINUATION_ENABLED = "continuation_enabled"
        internal const val KEY_ACTIVITY_SHARE_ENABLED = "activity_share_enabled"
        internal const val KEY_ACTIVITY_PRIVACY_MODE = "activity_privacy_mode"
        internal const val KEY_LAST_LOCATION_AT = "last_location_at"
        internal const val KEY_LAST_SUCCESSFUL_UPLOAD_AT = "last_successful_upload_at"
        internal const val KEY_LAST_ACCURACY_METERS = "last_accuracy_meters"
        internal const val KEY_LAST_PROVIDER = "last_provider"
        internal const val KEY_LAST_ERROR = "last_error"
        private const val NOTIFICATION_ID = 7711
        private const val CONTENT_REQUEST_CODE = 7712
        private const val STOP_REQUEST_CODE = 7713
        private const val UPDATE_INTERVAL_MS = 20_000L
        private const val UPDATE_DISTANCE_METERS = 15f
        private const val UPLOAD_INTERVAL_MS = 55_000L
        private const val MIN_UPLOAD_INTERVAL_MS = 15_000L
        private const val UPLOAD_MOVE_METERS = 25f
        private const val MAX_CACHED_LOCATION_AGE_MS = 2 * 60 * 1000L
        private const val MAX_RETRY_LOCATION_AGE_MS = 10 * 60 * 1000L
        private const val HEARTBEAT_INTERVAL_MS = 5 * 60 * 1000L
        private const val ACTIVITY_INTERVAL_MS = 60_000L
        private const val RELIABILITY_CHECK_INTERVAL_MS = 30_000L
        private val active = AtomicBoolean(false)
        @Volatile private var currentMessage = "持续位置共享未运行"

        fun isRunning(): Boolean = active.get()
        fun currentStatusMessage(): String = currentMessage

        fun diagnosticStatus(context: Context): LocationShareDiagnosticStatus {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return LocationShareDiagnosticStatus(
                enabled = prefs.getBoolean(KEY_CONTINUATION_ENABLED, false),
                capturedAt = prefs.getLong(KEY_LAST_LOCATION_AT, 0L),
                uploadedAt = prefs.getLong(KEY_LAST_SUCCESSFUL_UPLOAD_AT, 0L),
                accuracyMeters = prefs.getFloat(KEY_LAST_ACCURACY_METERS, 0f),
                provider = prefs.stringCompat(KEY_LAST_PROVIDER),
                lastError = prefs.stringCompat(KEY_LAST_ERROR),
            )
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LocationShareService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LocationShareService::class.java).setAction(ACTION_STOP))
        }
    }
}

data class LocationShareDiagnosticStatus(
    val enabled: Boolean,
    val capturedAt: Long,
    val uploadedAt: Long,
    val accuracyMeters: Float,
    val provider: String,
    val lastError: String,
)
