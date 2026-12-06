package com.menglimi.xingyuan

import java.net.URI

internal object NativeWatchProtocol {
    fun resolveRoomUrl(roomUrl: String, mediaUrl: String): String? = runCatching {
        val room = URI(roomUrl)
        val resolved = room.resolve(mediaUrl)
        if (resolved.scheme !in setOf("http", "https") || resolved.host.isNullOrBlank()) null else resolved.toString()
    }.getOrNull()

    fun formatClock(milliseconds: Long): String {
        val seconds = (milliseconds.coerceAtLeast(0L) / 1000L)
        return "%02d:%02d".format(seconds / 60L, seconds % 60L)
    }
}
