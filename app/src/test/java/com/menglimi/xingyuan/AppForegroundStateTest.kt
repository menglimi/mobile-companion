package com.menglimi.xingyuan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppForegroundStateTest {
    @Test
    fun switchingBetweenActivitiesDoesNotReportBackground() {
        val changes = mutableListOf<Boolean>()
        val state = AppForegroundState(changes::add)

        state.onActivityStarted()
        state.onActivityStarted()
        state.onActivityStopped(isChangingConfigurations = false)

        assertTrue(state.isForeground)
        assertEquals(listOf(true), changes)

        state.onActivityStopped(isChangingConfigurations = false)
        assertFalse(state.isForeground)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun configurationReplacementDoesNotReportBackground() {
        val changes = mutableListOf<Boolean>()
        val state = AppForegroundState(changes::add)

        state.onActivityStarted()
        state.onActivityStopped(isChangingConfigurations = true)
        state.onActivityStarted()

        assertTrue(state.isForeground)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun duplicateStopsCannotUnderflowOrRepeatBackground() {
        val changes = mutableListOf<Boolean>()
        val state = AppForegroundState(changes::add)

        state.onActivityStarted()
        state.onActivityStopped(isChangingConfigurations = false)
        state.onActivityStopped(isChangingConfigurations = false)

        assertFalse(state.isForeground)
        assertEquals(listOf(true, false), changes)
    }
}
