package com.collection.tracker.core.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SyncProtocolException(val code: String, override val message: String) : Exception(message)

/** Mã hoá khung AES-256-GCM tương thích byte với Node: 4 byte độ dài + nonce 12 + bản mã + thẻ 16. */
object SyncCrypto {
    const val MAX_FRAME_BYTES = 8 * 1024 * 1024
    const val NONCE_BYTES = 12
    const val TAG_BYTES = 16
    const val MIN_BODY_BYTES = NONCE_BYTES + TAG_BYTES
    const val CLOCK_SKEW_LIMIT_MS = 5L * 60L * 1000L
    const val CLOCK_SKEW_MESSAGE =
        "Đồng hồ hai máy lệch quá 5 phút. Hãy bật tự động đặt giờ rồi thử lại."

    private val random = SecureRandom()

    fun encrypt(
        key: ByteArray,
        nonce: ByteArray,
        challengeHex: String,
        direction: String,
        seq: Int,
        payload: JsonObject
    ): ByteArray {
        if (key.size != 32) throw SyncProtocolException("bad_key", "Khoá phải đủ 32 byte")
        if (nonce.size != NONCE_BYTES) throw SyncProtocolException("bad_nonce", "Nonce phải đủ 12 byte")
        val fields = payload.toMutableMap()
        fields["challenge"] = JsonPrimitive(challengeHex)
        fields["direction"] = JsonPrimitive(direction)
        fields["seq"] = JsonPrimitive(seq)
        val plain = JsonObject(fields).toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        val ciphertextAndTag = cipher.doFinal(plain)
        val bodySize = NONCE_BYTES + ciphertextAndTag.size
        if (bodySize > MAX_FRAME_BYTES) throw SyncProtocolException("frame_too_large", "Khung quá lớn")
        val out = ByteArray(4 + bodySize)
        ByteBuffer.wrap(out, 0, 4).putInt(bodySize)
        System.arraycopy(nonce, 0, out, 4, NONCE_BYTES)
        System.arraycopy(ciphertextAndTag, 0, out, 4 + NONCE_BYTES, ciphertextAndTag.size)
        return out
    }

    fun encryptRandom(
        key: ByteArray,
        challengeHex: String,
        direction: String,
        seq: Int,
        payload: JsonObject
    ): ByteArray {
        val nonce = ByteArray(NONCE_BYTES)
        random.nextBytes(nonce)
        return encrypt(key, nonce, challengeHex, direction, seq, payload)
    }

    fun decrypt(key: ByteArray, frame: ByteArray): JsonObject {
        if (key.size != 32) throw SyncProtocolException("bad_key", "Khoá phải đủ 32 byte")
        if (frame.size < 4) throw SyncProtocolException("short_frame", "Thiếu độ dài khung")
        val declared = ByteBuffer.wrap(frame, 0, 4).int
        if (declared != frame.size - 4) throw SyncProtocolException("length_mismatch", "Độ dài khung không khớp")
        if (declared < MIN_BODY_BYTES) throw SyncProtocolException("short_frame", "Khung quá ngắn")
        if (declared > MAX_FRAME_BYTES) throw SyncProtocolException("frame_too_large", "Khung quá lớn")
        return try {
            val nonce = frame.copyOfRange(4, 4 + NONCE_BYTES)
            val ciphertextAndTag = frame.copyOfRange(4 + NONCE_BYTES, frame.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val plain = cipher.doFinal(ciphertextAndTag)
            val element = Json.parseToJsonElement(String(plain, Charsets.UTF_8))
            element as? JsonObject ?: throw SyncProtocolException("invalid_json", "Khung không phải đối tượng JSON")
        } catch (e: SyncProtocolException) {
            throw e
        } catch (_: Exception) {
            throw SyncProtocolException("auth_failed", "Không xác thực được khung")
        }
    }

    fun validateEnvelope(payload: JsonObject, challengeHex: String, direction: String, seq: Int) {
        val challenge = (payload["challenge"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (challenge != challengeHex) throw SyncProtocolException("bad_challenge", "Sai thử thách")
        val sentDirection = (payload["direction"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (sentDirection != direction) throw SyncProtocolException("bad_direction", "Sai chiều gửi")
        val sentSeq = (payload["seq"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        if (sentSeq != seq) throw SyncProtocolException("bad_sequence", "Sai hoặc thiếu số thứ tự")
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
}
