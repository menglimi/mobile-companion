package com.menglimi.xingyuan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCallActivityTest {
    @Test
    fun roomTicketBecomesNativeWebSocketEndpoint() {
        val endpoint = NativeCallActivity.nativeEndpoint(
            "https://room.example.com/join/abcdefghijklmnop?mode=call",
        )

        assertEquals("https://room.example.com", endpoint?.origin)
        assertEquals("wss://room.example.com/ws?ticket=abcdefghijklmnop", endpoint?.websocketUrl)
    }

    @Test
    fun resumeTokenTakesPrecedenceOverRoomTicket() {
        val endpoint = NativeCallActivity.nativeEndpoint(
            "http://10.0.0.10:6321/join/abcdefghijklmnop?mode=call",
            "resume-token",
        )

        assertEquals("ws://10.0.0.10:6321/ws?resume=resume-token", endpoint?.websocketUrl)
    }

    @Test
    fun invalidRoomPathIsRejected() {
        assertNull(NativeCallActivity.nativeEndpoint("https://room.example.com/not-a-room"))
    }

    @Test
    fun hiddenTtsBlocksAreNotShownAsSubtitle() {
        assertEquals(
            "看见你了",
            NativeCallActivity.sanitizeDisplayText("看见你了 <pc_tts>我在说话</pc_tts>"),
        )
    }

    @Test
    fun internalProactivePlaceholderIsNotDisplayable() {
        assertEquals(
            "真实消息",
            NativeCallActivity.sanitizeDisplayText(
                "【主动承接占位】用户还没发来新消息；下一条是 Bot 主动发出的内容。\n真实消息",
            ),
        )
    }
}

class CallCameraFormatTest {
    @Test
    fun wholeZoomRatiosDropTheDecimalPoint() {
        assertEquals("1×", formatZoom(1f))
        assertEquals("2×", formatZoom(2.0f))
        assertEquals("5×", formatZoom(4.98f))
    }

    @Test
    fun fractionalZoomRatiosKeepOneDecimal() {
        assertEquals("1.5×", formatZoom(1.5f))
        assertEquals("0.6×", formatZoom(0.6f))
        assertEquals("3.2×", formatZoom(3.24f))
    }

    @Test
    fun zoomSupportIsDerivedFromTheReportedRange() {
        assertFalse(CallCameraState(minZoomRatio = 1f, maxZoomRatio = 1f).zoomSupported)
        assertTrue(CallCameraState(minZoomRatio = 1f, maxZoomRatio = 4f).zoomSupported)
        assertTrue(CallCameraState(minZoomRatio = 0.5f, maxZoomRatio = 1f).zoomSupported)
    }
}
