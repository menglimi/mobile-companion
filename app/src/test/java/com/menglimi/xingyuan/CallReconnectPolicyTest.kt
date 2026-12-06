package com.menglimi.xingyuan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallReconnectPolicyTest {
    @Test
    fun reconnectBackoffIsFastThenBounded() {
        assertEquals(1_000L, CallReconnectPolicy.delayMillis(0))
        assertEquals(10_000L, CallReconnectPolicy.delayMillis(3))
        assertEquals(30_000L, CallReconnectPolicy.delayMillis(99))
    }

    @Test
    fun retryRequiresResumeTokenAndStopsForUserHangup() {
        assertTrue(CallReconnectPolicy.canRetry(0, hasResumeToken = true, userLeaving = false))
        assertFalse(CallReconnectPolicy.canRetry(0, hasResumeToken = false, userLeaving = false))
        assertFalse(CallReconnectPolicy.canRetry(0, hasResumeToken = true, userLeaving = true))
        assertFalse(CallReconnectPolicy.canRetry(CallReconnectPolicy.MAX_ATTEMPTS, true, false))
    }
}
