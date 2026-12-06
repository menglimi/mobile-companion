package com.menglimi.xingyuan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

class LocationRestartReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!BuildConfig.ENABLE_LOCATION_SHARING ||
            intent?.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
        ) return
        val prefs = context.getSharedPreferences(LocationShareService.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(LocationShareService.KEY_CONTINUATION_ENABLED, false)) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "位置共享恢复提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "设备重启或应用更新后，提醒用户确认恢复持续位置共享"
            },
        )
        val openApp = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_RESUME_LOCATION, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_location)
                .setContentTitle("持续位置共享等待恢复")
                .setContentText("设备已重启或应用已更新，点按确认后继续共享")
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .build(),
        )
    }

    companion object {
        const val EXTRA_RESUME_LOCATION = "resume_continuous_location"
        private const val CHANNEL_ID = "xingyuan_location_resume"
        private const val NOTIFICATION_ID = 7721
        private const val REQUEST_CODE = 7722
    }
}
