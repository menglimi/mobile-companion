package com.menglimi.xingyuan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationReliabilityPolicyTest {
    @Test
    fun newerAccurateLocationReplacesCurrentValue() {
        assertTrue(
            LocationReliabilityPolicy.shouldReplace(
                currentCapturedAt = 1_000L,
                currentAccuracyMeters = 80f,
                currentProvider = "network",
                candidateCapturedAt = 2_000L,
                candidateAccuracyMeters = 15f,
                candidateProvider = "gps",
            ),
        )
    }

    @Test
    fun oldInaccurateLocationDoesNotReplaceFreshFix() {
        assertFalse(
            LocationReliabilityPolicy.shouldReplace(
                currentCapturedAt = 300_000L,
                currentAccuracyMeters = 12f,
                currentProvider = "gps",
                candidateCapturedAt = 1_000L,
                candidateAccuracyMeters = 900f,
                candidateProvider = "network",
            ),
        )
    }

    @Test
    fun retryBackoffIsBounded() {
        assertEquals(10_000L, LocationReliabilityPolicy.retryDelayMillis(0))
        assertEquals(120_000L, LocationReliabilityPolicy.retryDelayMillis(3))
        assertEquals(300_000L, LocationReliabilityPolicy.retryDelayMillis(99))
    }
}
