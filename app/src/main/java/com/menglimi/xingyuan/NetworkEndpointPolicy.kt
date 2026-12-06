package com.menglimi.xingyuan

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

data class EndpointValidation(
    val normalizedUrl: String = "",
    val message: String = "",
) {
    val valid: Boolean get() = normalizedUrl.isNotBlank() && message.isBlank()
}

object NetworkEndpointPolicy {
    private val unreachableRoomHosts = setOf("0.0.0.0", "127.0.0.1", "localhost", "::1", "[::1]")

    /**
     * Room services are local upstreams behind Reality Companion. Older server
     * versions may still return their loopback URL, which is unreachable from
     * Android. Reuse the gateway origin while preserving the issued room path.
     */
    fun rewriteLoopbackRoomUrl(roomUrl: String, gatewayBaseUrl: String): String = runCatching {
        val rawRoomUrl = roomUrl.trim()
        if (rawRoomUrl.isBlank()) return rawRoomUrl
        val room = java.net.URI(rawRoomUrl)
        val roomHost = room.host?.lowercase()?.trimEnd('.') ?: return rawRoomUrl
        if (roomHost !in unreachableRoomHosts) return rawRoomUrl

        val gateway = java.net.URI(gatewayBaseUrl.trim())
        val gatewayHost = gateway.host?.lowercase()?.trimEnd('.').orEmpty()
        if (
            gateway.scheme !in setOf("http", "https") ||
            gatewayHost.isBlank() ||
            gatewayHost in unreachableRoomHosts ||
            gateway.userInfo != null
        ) return rawRoomUrl

        java.net.URI(
            gateway.scheme,
            null,
            gateway.host,
            gateway.port,
            room.rawPath,
            room.rawQuery,
            null,
        ).toASCIIString()
    }.getOrDefault(roomUrl)

    fun validateGatewayBaseUrl(
        value: String,
        allowPrivateCleartext: Boolean = true,
    ): EndpointValidation = validate(
        value = value,
        secureScheme = "https",
        cleartextScheme = "http",
        label = "Reality Companion 移动网关",
        allowPath = false,
        allowPrivateCleartext = allowPrivateCleartext,
    )

    fun validateScreenWebSocketUrl(
        value: String,
        allowPrivateCleartext: Boolean = true,
    ): EndpointValidation = validate(
        value = value,
        secureScheme = "wss",
        cleartextScheme = "ws",
        label = "Screen Companion",
        allowPath = true,
        allowPrivateCleartext = allowPrivateCleartext,
    )

    fun validateRoomUrl(
        value: String,
        mode: String,
        allowPrivateCleartext: Boolean,
    ): EndpointValidation {
        val raw = value.trim()
        if (raw.isBlank()) return EndpointValidation(message = "房间链接为空")
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            return EndpointValidation(message = "房间链接格式无效")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (
            uri.host.isNullOrBlank() ||
            uri.userInfo != null ||
            uri.fragment != null ||
            (scheme != "https" && scheme != "http")
        ) {
            return EndpointValidation(message = "房间链接格式无效")
        }
        if (scheme == "http") {
            if (mode == "call") {
                return EndpointValidation(message = "视频通话房间必须使用 HTTPS")
            }
            if (!allowPrivateCleartext) {
                return EndpointValidation(message = "正式安全版房间必须使用 HTTPS")
            }
            val addresses = try {
                InetAddress.getAllByName(uri.host).toList()
            } catch (_: Exception) {
                return EndpointValidation(message = "无法解析房间地址；HTTP 仅允许私有网络")
            }
            if (addresses.isEmpty() || addresses.any { !it.isPrivateEndpoint() }) {
                return EndpointValidation(message = "HTTP 房间仅允许本机、局域网或组网私有地址")
            }
        }
        return EndpointValidation(normalizedUrl = raw)
    }

    private fun validate(
        value: String,
        secureScheme: String,
        cleartextScheme: String,
        label: String,
        allowPath: Boolean,
        allowPrivateCleartext: Boolean,
    ): EndpointValidation {
        val raw = value.trim().trimEnd('/')
        if (raw.isBlank()) return EndpointValidation(message = "请填写 $label 地址")
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            return EndpointValidation(message = "$label 地址格式无效")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != secureScheme && scheme != cleartextScheme) {
            return EndpointValidation(message = "$label 地址仅支持 $secureScheme:// 或 $cleartextScheme://")
        }
        if (
            uri.host.isNullOrBlank() ||
            uri.userInfo != null ||
            uri.query != null ||
            uri.fragment != null ||
            (!allowPath && uri.path.isNotBlank() && uri.path != "/")
        ) {
            return EndpointValidation(message = "$label 地址必须是完整服务地址，且不能包含账号、查询参数或片段")
        }
        if (scheme == cleartextScheme) {
            if (!allowPrivateCleartext) {
                return EndpointValidation(message = "$label 的正式安全版仅支持 $secureScheme://")
            }
            val addresses = try {
                InetAddress.getAllByName(uri.host).toList()
            } catch (_: Exception) {
                return EndpointValidation(message = "无法解析 $label 地址；明文连接仅允许本机、局域网或组网地址")
            }
            if (addresses.isEmpty() || addresses.any { !it.isPrivateEndpoint() }) {
                return EndpointValidation(message = "明文 $cleartextScheme:// 仅允许本机、局域网或组网私有地址；公网请使用 $secureScheme://")
            }
        }
        return EndpointValidation(normalizedUrl = raw)
    }

    private fun InetAddress.isPrivateEndpoint(): Boolean {
        if (isAnyLocalAddress || isMulticastAddress) return false
        if (isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress) return true
        val raw = address
        if (this is Inet4Address && raw.size == 4) {
            val first = raw[0].toInt() and 0xff
            val second = raw[1].toInt() and 0xff
            return first == 100 && second in 64..127
        }
        if (this is Inet6Address && raw.size == 16) {
            val first = raw[0].toInt() and 0xff
            return first and 0xfe == 0xfc
        }
        return false
    }
}
