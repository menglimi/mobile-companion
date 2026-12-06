package com.menglimi.xingyuan

import android.app.AppOpsManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.app.usage.UsageEvents
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Process
import android.os.Build
import android.provider.Settings
import java.util.Locale

data class ActivitySummary(
    val appId: String,
    val appLabel: String,
    val category: String,
    val musicPlaying: Boolean,
    val musicSource: String,
)

/**
 * Coarse foreground-app summary for the opt-in pseudo-peek feature.
 * It deliberately avoids Accessibility/window-title data and never reads
 * screen pixels or notification contents.
 */
class AppActivityCollector(private val context: Context) {
    private val packageManager = context.packageManager

    fun hasUsageAccess(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun usageAccessIntent(): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)

    fun latestExternalApp(privacyMode: Boolean = true): ActivitySummary? {
        if (!hasUsageAccess()) return null
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val now = System.currentTimeMillis()
        val candidatePackage = latestPackageFromStats(manager, now)
            ?: latestPackageFromEvents(manager, now)
            ?: return null
        val appInfo = runCatching { packageManager.getApplicationInfo(candidatePackage, 0) }.getOrNull()
            ?: return null
        val rawLabel = runCatching { packageManager.getApplicationLabel(appInfo).toString() }.getOrDefault("")
        val markerText = "$candidatePackage $rawLabel".lowercase(Locale.ROOT)
        val musicPlaying = runCatching {
            (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.isMusicActive == true
        }.getOrDefault(false)
        if (privacyMode && PRIVATE_MARKERS.any(markerText::contains)) {
            return ActivitySummary("", "私密应用", "private", musicPlaying, "")
        }
        val category = categorize(candidatePackage, rawLabel)
        return ActivitySummary(
            appId = candidatePackage.take(160),
            appLabel = rawLabel.replace(Regex("[\\r\\n\\t]+"), " ").trim().take(80).ifBlank { "其他应用" },
            category = category,
            musicPlaying = musicPlaying,
            musicSource = if (musicPlaying && category == "music") rawLabel.take(80) else "",
        )
    }

    private fun latestPackageFromStats(manager: UsageStatsManager, now: Long): String? {
        val stats = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 6 * 60 * 60 * 1000L, now)
        }.getOrNull().orEmpty()
        return stats.asSequence()
            .filter { it.packageName != context.packageName && it.lastTimeUsed > 0L }
            .maxByOrNull { it.lastTimeUsed }
            ?.packageName
    }

    private fun latestPackageFromEvents(manager: UsageStatsManager, now: Long): String? {
        val events = runCatching {
            manager.queryEvents(now - 6 * 60 * 60 * 1000L, now)
        }.getOrNull() ?: return null
        val event = UsageEvents.Event()
        var latestPackage = ""
        var latestTimestamp = 0L
        while (runCatching { events.hasNextEvent() }.getOrDefault(false)) {
            if (!runCatching { events.getNextEvent(event) }.getOrDefault(false)) break
            val isForeground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            val packageName = event.packageName.orEmpty()
            if (isForeground && packageName.isNotBlank() && packageName != context.packageName && event.timeStamp > latestTimestamp) {
                latestPackage = packageName
                latestTimestamp = event.timeStamp
            }
        }
        return latestPackage.ifBlank { null }
    }

    private fun categorize(packageName: String, label: String): String {
        val text = "$packageName $label".lowercase(Locale.ROOT)
        return when {
            VIDEO_MARKERS.any(text::contains) -> "video"
            MUSIC_MARKERS.any(text::contains) -> "music"
            BROWSER_MARKERS.any(text::contains) -> "browser"
            GAME_MARKERS.any(text::contains) -> "game"
            WORK_MARKERS.any(text::contains) -> "work"
            READING_MARKERS.any(text::contains) -> "reading"
            SOCIAL_MARKERS.any(text::contains) -> "social"
            else -> "other"
        }
    }

    companion object {
        private val PRIVATE_MARKERS = listOf(
            "bank", "finance", "wallet", "password", "authenticator", "otp", "mail", "email",
            "message", "sms", "chat", "wechat", "qq", "telegram", "signal", "whatsapp", "gov", "health",
        )
        private val VIDEO_MARKERS = listOf("youtube", "bilibili", "douyin", "tiktok", "video", "视频")
        private val MUSIC_MARKERS = listOf("music", "spotify", "netease", "qqmusic", "音乐")
        private val BROWSER_MARKERS = listOf("browser", "chrome", "firefox", "edge", "浏览器")
        private val GAME_MARKERS = listOf("game", "steam", "genshin", "游戏")
        private val WORK_MARKERS = listOf("office", "docs", "slack", "notion", "工作")
        private val READING_MARKERS = listOf("reader", "kindle", "novel", "阅读", "小说")
        private val SOCIAL_MARKERS = listOf("social", "微博", "小红书", "instagram", "facebook")
    }
}
