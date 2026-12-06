package com.menglimi.xingyuan

internal object LocationReliabilityPolicy {
    private const val SIGNIFICANT_TIME_MS = 2 * 60 * 1000L
    private const val SIGNIFICANT_ACCURACY_METERS = 200f

    fun shouldReplace(
        currentCapturedAt: Long,
        currentAccuracyMeters: Float,
        currentProvider: String,
        candidateCapturedAt: Long,
        candidateAccuracyMeters: Float,
        candidateProvider: String,
    ): Boolean {
        if (currentCapturedAt <= 0L) return true
        val timeDelta = candidateCapturedAt - currentCapturedAt
        if (timeDelta > SIGNIFICANT_TIME_MS) return true
        if (timeDelta < -SIGNIFICANT_TIME_MS) return false

        val accuracyDelta = candidateAccuracyMeters - currentAccuracyMeters
        val moreAccurate = accuracyDelta < 0f
        val significantlyLessAccurate = accuracyDelta > SIGNIFICANT_ACCURACY_METERS
        val newer = timeDelta >= 0L
        val sameProvider = currentProvider == candidateProvider
        return moreAccurate || (newer && !significantlyLessAccurate) ||
            (newer && sameProvider && accuracyDelta <= SIGNIFICANT_ACCURACY_METERS)
    }

    fun retryDelayMillis(attempt: Int): Long = when (attempt.coerceAtLeast(0)) {
        0 -> 10_000L
        1 -> 30_000L
        2 -> 60_000L
        3 -> 120_000L
        else -> 300_000L
    }
}
