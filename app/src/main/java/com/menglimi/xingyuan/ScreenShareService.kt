package com.menglimi.xingyuan

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ScreenShareService : Service() {
    private lateinit var gateway: GatewayClient
    private var controller: ScreenShareController? = null
    private var generation = 0L

    override fun onCreate() {
        super.onCreate()
        gateway = GatewayClient(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopCapture("屏幕共享已停止")
            ACTION_START -> startCapture(intent, startId)
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        generation += 1
        val current = controller
        controller = null
        current?.stop()
        if (active.get()) publish("屏幕共享已停止", false) else active.set(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startCapture(intent: Intent, startId: Int) {
        val data = readProjectionIntent(intent)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
        if (data == null || resultCode < 0) {
            publish("屏幕录制授权数据无效", false)
            stopSelf(startId)
            return
        }

        try {
            startForegroundCompat("正在准备屏幕共享")
        } catch (error: Exception) {
            publish("无法启动屏幕共享通知：${error.message ?: "系统拒绝前台服务"}", false)
            stopSelf(startId)
            return
        }

        generation += 1
        val currentGeneration = generation
        val old = controller
        controller = null
        old?.stop()
        val next = ScreenShareController(
            this,
            gateway,
            gateway.screenWebSocketUrl,
            gateway.screenToken,
            gateway.clientId,
        ) { message, running ->
            if (currentGeneration != generation) return@ScreenShareController
            publish(message, running)
            if (!running) {
                controller = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        controller = next
        publish("正在连接屏幕接收端", true)
        next.start(resultCode, data)
    }

    private fun stopCapture(message: String) {
        generation += 1
        val current = controller
        controller = null
        current?.stop()
        publish(message, false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    @SuppressLint("NotificationPermission")
    private fun publish(message: String, running: Boolean) {
        active.set(running)
        currentMessage.set(message)
        if (running) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(message))
        }
        sendBroadcast(
            Intent(ACTION_STATE)
                .setPackage(packageName)
                .putExtra(EXTRA_MESSAGE, message)
                .putExtra(EXTRA_RUNNING, running),
        )
    }

    @SuppressLint("ForegroundServiceType")
    private fun startForegroundCompat(message: String) {
        val notification = buildNotification(message)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(message: String): Notification = Notification.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_screen_share)
        .setContentTitle("手机陪伴终端屏幕共享")
        .setContentText(message)
        .setCategory(Notification.CATEGORY_SERVICE)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                CONTENT_REQUEST_CODE,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .addAction(
            Notification.Action.Builder(
                null,
                "停止共享",
                PendingIntent.getService(
                    this,
                    STOP_REQUEST_CODE,
                    Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            ).build(),
        )
        .build()

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "手机屏幕共享",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "屏幕共享运行时显示；可从这里立即停止"
                setShowBadge(false)
            },
        )
    }

    private fun readProjectionIntent(intent: Intent): Intent? = if (Build.VERSION.SDK_INT >= 33) {
        intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(EXTRA_RESULT_DATA)
    }

    companion object {
        const val ACTION_START = "com.menglimi.xingyuan.action.START_SCREEN_SHARE"
        const val ACTION_STOP = "com.menglimi.xingyuan.action.STOP_SCREEN_SHARE"
        const val ACTION_STATE = "com.menglimi.xingyuan.action.SCREEN_SHARE_STATE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_RUNNING = "running"

        private const val CHANNEL_ID = "xingyuan_screen_share"
        private const val NOTIFICATION_ID = 7701
        private const val CONTENT_REQUEST_CODE = 7702
        private const val STOP_REQUEST_CODE = 7703
        private val active = AtomicBoolean(false)
        private val currentMessage = AtomicReference("屏幕共享未运行")

        fun isRunning(): Boolean = active.get()

        fun currentStatusMessage(): String = currentMessage.get()

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP))
        }
    }
}
