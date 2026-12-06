package com.menglimi.xingyuan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkEndpointPolicyTest {
    @Test
    fun loopbackRoomUsesTheConfiguredGatewayOrigin() {
        assertEquals(
            "http://100.64.0.10:6322/join/abcdefghijklmnop?mode=call",
            NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
                "http://127.0.0.1:6321/join/abcdefghijklmnop?mode=call",
                "http://100.64.0.10:6322",
            ),
        )
        assertEquals(
            "http://100.64.0.10:6322/room/token?visitor_token=player",
            NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
                "http://0.0.0.0:6331/room/token?visitor_token=player",
                "http://100.64.0.10:6322",
            ),
        )
    }

    @Test
    fun externallyReachableRoomUrlIsNotChanged() {
        assertEquals(
            "https://rooms.example.com/join/abcdefghijklmnop?mode=call",
            NetworkEndpointPolicy.rewriteLoopbackRoomUrl(
                "https://rooms.example.com/join/abcdefghijklmnop?mode=call",
                "http://100.64.0.10:6322",
            ),
        )
    }

    @Test
    fun gatewayAllowsEncryptedAndPrivateCleartextEndpoints() {
        assertTrue(NetworkEndpointPolicy.validateGatewayBaseUrl("https://companion.example.com").valid)
        assertTrue(NetworkEndpointPolicy.validateGatewayBaseUrl("http://192.168.10.5:6322/").valid)
        assertTrue(NetworkEndpointPolicy.validateGatewayBaseUrl("http://100.64.0.10:6322").valid)
        assertTrue(NetworkEndpointPolicy.validateGatewayBaseUrl("http://127.0.0.1:6322").valid)
    }

    @Test
    fun gatewayRejectsPublicCleartextAndUnsafeUrlParts() {
        assertFalse(NetworkEndpointPolicy.validateGatewayBaseUrl("http://8.8.8.8:6322").valid)
        assertFalse(NetworkEndpointPolicy.validateGatewayBaseUrl("ftp://192.168.10.5:6322").valid)
        assertFalse(NetworkEndpointPolicy.validateGatewayBaseUrl("http://user@192.168.10.5:6322").valid)
        assertFalse(NetworkEndpointPolicy.validateGatewayBaseUrl("http://192.168.10.5:6322?token=x").valid)
        assertFalse(NetworkEndpointPolicy.validateGatewayBaseUrl("http://192.168.10.5:6322/dashboard").valid)
    }

    @Test
    fun screenSocketUsesTheSameCleartextBoundary() {
        assertTrue(NetworkEndpointPolicy.validateScreenWebSocketUrl("wss://screen.example.com/socket").valid)
        assertTrue(NetworkEndpointPolicy.validateScreenWebSocketUrl("ws://100.100.100.100:6315").valid)
        assertFalse(NetworkEndpointPolicy.validateScreenWebSocketUrl("ws://8.8.8.8:6315").valid)
        assertFalse(NetworkEndpointPolicy.validateScreenWebSocketUrl("http://100.64.0.10:6315").valid)
    }

    @Test
    fun secureReleasePolicyRejectsPrivateCleartext() {
        assertFalse(
            NetworkEndpointPolicy.validateGatewayBaseUrl(
                "http://100.64.0.10:6322",
                allowPrivateCleartext = false,
            ).valid,
        )
        assertFalse(
            NetworkEndpointPolicy.validateScreenWebSocketUrl(
                "ws://192.168.10.5:6315",
                allowPrivateCleartext = false,
            ).valid,
        )
        assertTrue(
            NetworkEndpointPolicy.validateGatewayBaseUrl(
                "https://companion.example.com",
                allowPrivateCleartext = false,
            ).valid,
        )
    }

    @Test
    fun roomPolicyKeepsCallsOnHttpsAndAllowsPrivateLanCollaboration() {
        assertTrue(
            NetworkEndpointPolicy.validateRoomUrl(
                "https://rooms.example.com/join/ticket?mode=call",
                "call",
                allowPrivateCleartext = false,
            ).valid,
        )
        assertFalse(
            NetworkEndpointPolicy.validateRoomUrl(
                "http://100.64.0.10:6321/join/ticket?mode=call",
                "call",
                allowPrivateCleartext = true,
            ).valid,
        )
        assertTrue(
            NetworkEndpointPolicy.validateRoomUrl(
                "http://100.64.0.10:6321/join/ticket?mode=watch",
                "watch",
                allowPrivateCleartext = true,
            ).valid,
        )
        assertFalse(
            NetworkEndpointPolicy.validateRoomUrl(
                "http://8.8.8.8:6321/join/ticket?mode=work",
                "work",
                allowPrivateCleartext = true,
            ).valid,
        )
        assertFalse(
            NetworkEndpointPolicy.validateRoomUrl(
                "http://192.168.10.5:6321/join/ticket?mode=watch",
                "watch",
                allowPrivateCleartext = false,
            ).valid,
        )
    }
}
