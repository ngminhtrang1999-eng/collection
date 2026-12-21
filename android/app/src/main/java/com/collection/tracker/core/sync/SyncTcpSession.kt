package com.collection.tracker.core.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.abs

data class SyncCoverData(val data: ByteArray, val mime: String)

data class PreviewResponse(
    val items: List<SyncItem>,
    val newDeletions: Int,
    val invalidItems: Int
)

sealed interface CommitResponse {
    data class Done(val items: List<SyncItem>, val invalidItems: Int) : CommitResponse
    data class ConfirmRequired(val newDeletions: Int) : CommitResponse
}

class SyncRemoteException(val code: String, override val message: String) : Exception(message)

/** Một phiên TCP đã bắt tay xong: mỗi khung đều mang challenge, chiều gửi và số thứ tự. */
class SyncSession(private val socket: Socket, private val key: ByteArray) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private val json = Json { encodeDefaults = true }
    private var challengeHex = ""
    private var nextPcSeq = 1
    private var nextPhoneSeq = 1

    fun handshake(): JsonObject {
        val challenge = readExactly(input, 16)
        challengeHex = SyncCrypto.bytesToHex(challenge)
        val first = readPc()
        when (first.stringField("type")) {
            "hello" -> {
                val protocol = first.intField("protocol")
                if (protocol != 1) throw SyncProtocolException("bad_protocol", "Máy tính dùng giao thức không hỗ trợ")
                val pcNow = first.longField("pc_now")
                    ?: throw SyncProtocolException("invalid_hello", "Máy tính thiếu thời gian hiện tại")
                if (abs(System.currentTimeMillis() - pcNow) > SyncCrypto.CLOCK_SKEW_LIMIT_MS) {
                    throw SyncRemoteException("clock_skew", SyncCrypto.CLOCK_SKEW_MESSAGE)
                }
                return first
            }
            "error" -> throw remoteError(first)
            else -> throw SyncProtocolException("invalid_hello", "Máy tính trả lời không đúng giao thức")
        }
    }

    fun preview(localItems: List<SyncItem>): PreviewResponse {
        sendSync("preview", localItems, confirmDeletions = false)
        while (true) {
            val message = readPc()
            when (message.stringField("type")) {
                "waiting" -> continue
                "error" -> throw remoteError(message)
                "preview" -> {
                    val parsed = SyncItemSanitizer.parseArray(message["items"])
                    return PreviewResponse(
                        items = parsed.items,
                        newDeletions = message.intField("new_deletions") ?: 0,
                        invalidItems = message.intField("invalid_items") ?: parsed.invalid
                    )
                }
                else -> throw SyncProtocolException("unexpected_message", "Máy tính trả về khung không mong đợi")
            }
        }
    }

    fun commit(localItems: List<SyncItem>, confirmDeletions: Boolean): CommitResponse {
        sendSync("commit", localItems, confirmDeletions)
        while (true) {
            val message = readPc()
            when (message.stringField("type")) {
                "waiting" -> continue
                "error" -> throw remoteError(message)
                "confirm_required" -> return CommitResponse.ConfirmRequired(message.intField("new_deletions") ?: 0)
                "sync_done" -> {
                    val parsed = SyncItemSanitizer.parseArray(message["items"])
                    return CommitResponse.Done(parsed.items, message.intField("invalid_items") ?: parsed.invalid)
                }
                else -> throw SyncProtocolException("unexpected_message", "Máy tính trả về khung không mong đợi")
            }
        }
    }

    fun sendAbort() {
        runCatching { sendPhone(buildJsonObject { put("type", "abort") }) }
    }

    fun sendBye() {
        runCatching { sendPhone(buildJsonObject { put("type", "bye") }) }
    }

    fun requestCover(syncId: String): SyncCoverData? {
        sendPhone(buildJsonObject { put("type", "cover"); put("sync_id", syncId) })
        while (true) {
            val message = readPc()
            when (message.stringField("type")) {
                "waiting" -> continue
                "error" -> throw remoteError(message)
                "cover" -> {
                    val returnedId = message.stringField("sync_id")
                    if (returnedId != null && returnedId != syncId) {
                        throw SyncProtocolException("bad_cover_id", "Bìa trả về không đúng truyện")
                    }
                    val encoded = message.stringField("data") ?: return null
                    val mime = message.stringField("mime")
                    if (mime !in setOf("image/jpeg", "image/png", "image/webp")) return null
                    val bytes = try {
                        Base64.getDecoder().decode(encoded)
                    } catch (_: Exception) {
                        return null
                    }
                    if (bytes.isEmpty() || bytes.size > 4 * 1024 * 1024) return null
                    return SyncCoverData(bytes, mime!!)
                }
                else -> throw SyncProtocolException("unexpected_message", "Máy tính trả về khung không mong đợi")
            }
        }
    }

    private fun sendSync(step: String, localItems: List<SyncItem>, confirmDeletions: Boolean) {
        val array = JsonArray(localItems.map { json.encodeToJsonElement(SyncItem.serializer(), it) })
        sendPhone(
            buildJsonObject {
                put("type", "sync")
                put("step", step)
                put("items", array)
                put("phone_now", System.currentTimeMillis())
                if (step == "commit") put("confirm_deletions", confirmDeletions)
            }
        )
    }

    private fun sendPhone(payload: JsonObject) {
        val frame = SyncCrypto.encryptRandom(key, challengeHex, "phone", nextPhoneSeq, payload)
        nextPhoneSeq++
        output.write(frame)
        output.flush()
    }

    private fun readPc(): JsonObject {
        val frame = readFrame(input)
        val payload = SyncCrypto.decrypt(key, frame)
        SyncCrypto.validateEnvelope(payload, challengeHex, "pc", nextPcSeq)
        nextPcSeq++
        return payload
    }

    private fun remoteError(message: JsonObject): SyncRemoteException {
        val code = message.stringField("code") ?: "remote_error"
        val text = message.stringField("message") ?: "Máy tính báo lỗi đồng bộ"
        return SyncRemoteException(code, text)
    }

    override fun close() {
        runCatching { socket.close() }
    }
}

sealed interface SyncConnectOutcome {
    data class Connected(val session: SyncSession) : SyncConnectOutcome
    data object Skipped : SyncConnectOutcome
    data class Failed(val message: String, val code: String? = null) : SyncConnectOutcome
}

/** Thử lần lượt các IPv4; PC tắt thì mọi kết nối hỏng trong ngân sách ≤ 3 giây. */
object SyncTcpConnector {
    const val CONNECT_BUDGET_MS = 3000L
    private const val PER_HOST_CONNECT_MS = 650

    fun connect(
        pairing: PairingInfo,
        budgetMs: Long = CONNECT_BUDGET_MS
    ): SyncConnectOutcome {
        val deadlineNanos = System.nanoTime() + budgetMs * 1_000_000L
        var tcpConnected = false
        var lastMessage = "Không kết nối được tới máy tính"
        for (host in pairing.hosts) {
            val remaining = ((deadlineNanos - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L)
            if (remaining <= 0L) break
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                val connectTimeout = minOf(remaining, PER_HOST_CONNECT_MS.toLong()).coerceAtLeast(1L).toInt()
                socket.connect(InetSocketAddress(host, pairing.port), connectTimeout)
                tcpConnected = true
                val handshakeRemaining = ((deadlineNanos - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                socket.soTimeout = handshakeRemaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val session = SyncSession(socket, pairing.key)
                try {
                    session.handshake()
                    socket.soTimeout = 10_000
                    return SyncConnectOutcome.Connected(session)
                } catch (e: SyncRemoteException) {
                    session.close()
                    return SyncConnectOutcome.Failed(e.message, e.code)
                } catch (e: SyncProtocolException) {
                    session.close()
                    val message = when (e.code) {
                        "auth_failed" -> "Không xác thực được máy tính. Khoá ghép đôi có thể đã bị huỷ hoặc sai."
                        else -> "Máy tính trả lời không đúng giao thức đồng bộ"
                    }
                    return SyncConnectOutcome.Failed(message, e.code)
                } catch (_: SocketTimeoutException) {
                    session.close()
                    lastMessage = "Máy tính không phản hồi trong 3 giây"
                    continue
                } catch (_: EOFException) {
                    session.close()
                    lastMessage = "Máy tính đã đóng kết nối. Có thể đang có hai kết nối khác."
                    return SyncConnectOutcome.Failed(lastMessage)
                }
            } catch (_: IOException) {
                runCatching { socket.close() }
            } catch (_: Exception) {
                runCatching { socket.close() }
            }
        }
        return if (tcpConnected) SyncConnectOutcome.Failed(lastMessage) else SyncConnectOutcome.Skipped
    }
}

private fun readExactly(input: DataInputStream, size: Int): ByteArray {
    val out = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val read = input.read(out, offset, size - offset)
        if (read < 0) throw EOFException("Kết nối đã đóng")
        offset += read
    }
    return out
}

private fun readFrame(input: DataInputStream): ByteArray {
    val header = readExactly(input, 4)
    val length = ByteBuffer.wrap(header).int
    if (length < SyncCrypto.MIN_BODY_BYTES) throw SyncProtocolException("short_frame", "Khung quá ngắn")
    if (length > SyncCrypto.MAX_FRAME_BYTES) throw SyncProtocolException("frame_too_large", "Khung vượt quá 8 MB")
    val body = readExactly(input, length)
    val frame = ByteArray(4 + length)
    System.arraycopy(header, 0, frame, 0, 4)
    System.arraycopy(body, 0, frame, 4, length)
    return frame
}

private fun JsonObject.stringField(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return if (primitive.isString) primitive.content else null
}

private fun JsonObject.intField(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return if (primitive.isString) null else primitive.intOrNull
}

private fun JsonObject.longField(key: String): Long? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return if (primitive.isString) null else primitive.longOrNull
}
