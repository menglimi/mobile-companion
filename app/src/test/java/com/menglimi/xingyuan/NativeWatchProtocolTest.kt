package com.menglimi.xingyuan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeWatchProtocolTest {
    @Test
    fun relativeMediaUrlUsesRoomOrigin() {
        assertEquals(
            "https://room.example.com/media/token",
            NativeWatchProtocol.resolveRoomUrl(
                "https://room.example.com/join/ticket?mode=watch",
                "/media/token",
            ),
        )
    }

    @Test
    fun unsafeMediaSchemeIsRejected() {
        assertNull(NativeWatchProtocol.resolveRoomUrl("https://room.example.com/join/ticket", "file:///tmp/a.mp4"))
    }

    @Test
    fun clockUsesStableMinuteFormat() {
        assertEquals("02:05", NativeWatchProtocol.formatClock(125_000L))
    }
}
