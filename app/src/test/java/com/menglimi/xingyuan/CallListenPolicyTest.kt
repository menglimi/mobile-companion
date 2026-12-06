package com.menglimi.xingyuan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallListenPolicyTest {

    private val tuning = ListenTuning(
        minThreshold = 2_200,
        maxThreshold = 9_500,
        attackSamples = 2,
        releaseMs = 900L,
        minSpeechMs = 380L,
        maxSegmentMs = 20_000L,
        bargeInMs = 420L,
    )

    private val loud = 12_000
    private val quiet = 120

    @Test
    fun silenceNeverProducesUtterance() {
        val policy = CallListenPolicy(tuning)
        policy.beginSegment(0L)
        var action = ListenAction.NONE
        for (step in 1..40) {
            action = policy.onSample(step * 120L, quiet, false)
            if (action != ListenAction.NONE) break
        }
        assertEquals(ListenAction.NONE, action)
        assertFalse(policy.hasSpeech)
    }

    @Test
    fun speechBurstIsSentAfterRelease() {
        val policy = CallListenPolicy(tuning)
        policy.beginSegment(0L)
        assertEquals(ListenAction.NONE, policy.onSample(120L, loud, false))
        assertEquals(ListenAction.SPEECH_STARTED, policy.onSample(240L, loud, false))
        assertEquals(ListenAction.NONE, policy.onSample(360L, loud, false))
        assertEquals(ListenAction.NONE, policy.onSample(480L, loud, false))
        assertEquals(ListenAction.NONE, policy.onSample(600L, loud, false))
        assertEquals(ListenAction.NONE, policy.onSample(720L, loud, false))
        assertEquals(ListenAction.NONE, policy.onSample(840L, quiet, false))
        assertEquals(ListenAction.NONE, policy.onSample(1_500L, quiet, false))
        // 最后一个人声在 720ms，静音超过 900ms 才收尾
        assertEquals(ListenAction.UTTERANCE_READY, policy.onSample(1_680L, quiet, false))
    }

    @Test
    fun tooShortBlipIsDiscarded() {
        val policy = CallListenPolicy(tuning)
        policy.beginSegment(0L)
        assertEquals(ListenAction.NONE, policy.onSample(120L, loud, false))
        assertEquals(ListenAction.SPEECH_STARTED, policy.onSample(240L, loud, false))
        // 只持续一个采样（120ms）就安静，短于 minSpeechMs
        assertEquals(ListenAction.NONE, policy.onSample(360L, quiet, false))
        assertEquals(ListenAction.DISCARD, policy.onSample(1_320L, quiet, false))
    }

    @Test
    fun bargeInFiresOnceWhileBotSpeaking() {
        val policy = CallListenPolicy(tuning)
        policy.beginSegment(0L)
        assertEquals(ListenAction.NONE, policy.onSample(120L, loud, true))
        assertEquals(ListenAction.SPEECH_STARTED, policy.onSample(240L, loud, true))
        assertEquals(ListenAction.NONE, policy.onSample(360L, loud, true))
        assertEquals(ListenAction.NONE, policy.onSample(520L, loud, true))
        assertEquals(ListenAction.BARGE_IN, policy.onSample(700L, loud, true))
        assertEquals(ListenAction.NONE, policy.onSample(820L, loud, true))
    }

    @Test
    fun quietEchoDoesNotBargeIn() {
        val policy = CallListenPolicy(tuning)
        val echo = 2_600
        policy.beginSegment(0L)
        assertEquals(ListenAction.NONE, policy.onSample(120L, echo, true))
        assertEquals(ListenAction.SPEECH_STARTED, policy.onSample(240L, echo, true))
        for (now in 360L..1_800L step 120L) {
            assertEquals(ListenAction.NONE, policy.onSample(now, echo, true))
        }
    }

    @Test
    fun longSpeechIsFlushedAtSegmentLimit() {
        val policy = CallListenPolicy(tuning.copy(maxSegmentMs = 1_000L))
        policy.beginSegment(0L)
        assertEquals(ListenAction.NONE, policy.onSample(100L, loud, false))
        assertEquals(ListenAction.SPEECH_STARTED, policy.onSample(200L, loud, false))
        var action = ListenAction.NONE
        var now = 300L
        while (now <= 1_000L) {
            action = policy.onSample(now, loud, false)
            now += 100L
        }
        assertEquals(ListenAction.UTTERANCE_READY, action)
    }

    @Test
    fun discardWhenSegmentFillsWithoutSpeech() {
        val policy = CallListenPolicy(tuning.copy(maxSegmentMs = 1_000L))
        policy.beginSegment(0L)
        var action = ListenAction.NONE
        for (now in 100L..1_100L step 100L) {
            action = policy.onSample(now, quiet, false)
        }
        assertEquals(ListenAction.DISCARD, action)
        assertFalse(policy.hasSpeech)
    }

    @Test
    fun resetReturnsToIdle() {
        val policy = CallListenPolicy(tuning)
        policy.beginSegment(0L)
        policy.onSample(120L, loud, false)
        policy.onSample(240L, loud, false)
        assertTrue(policy.hasSpeech)
        policy.reset()
        assertEquals(CallListenPolicy.State.IDLE, policy.state)
        assertEquals(ListenAction.NONE, policy.onSample(360L, loud, false))
    }
}
