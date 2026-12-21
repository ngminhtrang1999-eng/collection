package com.collection.tracker.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Base64

data class PairingInfo(
    val hosts: List<String>,
    val port: Int,
    val key: ByteArray
)

class PairingFormatException(message: String) : Exception(message)

@Serializable
private data class PairingWire(
    val v: Int = 0,
    val hosts: List<String> = emptyList(),
    val port: Int = 0,
    val key: String = ""
)

/** Mã QR / mã chữ PC tạo: JSON có danh sách IPv4, cổng và khoá 32 byte base64url. */
object PairingCodec {
    private val json = Json { ignoreUnknownKeys = true }
    private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun isValidIpv4(value: String): Boolean {
        val match = ipv4.matchEntire(value.trim()) ?: return false
        return match.groupValues.drop(1).all { part ->
            val n = part.toIntOrNull() ?: return@all false
            n in 0..255 && (part.length == 1 || !part.startsWith("0"))
        }
    }

    fun parse(raw: String): PairingInfo {
        val wire = try {
            json.decodeFromString(PairingWire.serializer(), raw.trim())
        } catch (_: Exception) {
            throw PairingFormatException("Mã ghép đôi không đúng định dạng")
        }
        if (wire.v != 1) throw PairingFormatException("Phiên bản mã ghép đôi không được hỗ trợ")
        if (wire.port !in 1..65535) throw PairingFormatException("Cổng trong mã ghép đôi không hợp lệ")
        val hosts = wire.hosts.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (hosts.isEmpty() || hosts.any { !isValidIpv4(it) }) {
            throw PairingFormatException("Địa chỉ IPv4 trong mã ghép đôi không hợp lệ")
        }
        val key = try {
            Base64.getUrlDecoder().decode(wire.key.trim())
        } catch (_: IllegalArgumentException) {
            throw PairingFormatException("Khoá trong mã ghép đôi không hợp lệ")
        }
        if (key.size != 32) throw PairingFormatException("Khoá ghép đôi phải đúng 32 byte")
        return PairingInfo(hosts, wire.port, key)
    }
}
