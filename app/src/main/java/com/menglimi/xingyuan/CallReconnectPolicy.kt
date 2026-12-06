package com.menglimi.xingyuan

internal object CallReconnectPolicy {
    const val MAX_ATTEMPTS = 6

    fun delayMillis(attempt: Int): Long = when (attempt.coerceAtLeast(0)) {
        0 -> 1_000L
        1 -> 2_000L
        2 -> 5_000L
        3 -> 10_000L
        4 -> 20_000L
        else -> 30_000L
    }

    fun canRetry(attempt: Int, hasResumeToken: Boolean, userLeaving: Boolean): Boolean =
        hasResumeToken && !userLeaving && attempt < MAX_ATTEMPTS
}
