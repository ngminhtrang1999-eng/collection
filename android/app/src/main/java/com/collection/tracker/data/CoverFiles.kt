package com.collection.tracker.data

import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/** Lưu ảnh bìa dạng data URL thành tệp theo nội dung; không bao giờ ghi data URL vào DB. */
class CoverFiles(filesDir: File) {
    private val dir = File(filesDir, "covers")
    private val extByMime = mapOf(
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/avif" to "avif"
    )

    fun storeCover(value: String?): String? {
        if (value == null) return null
        if (!value.lowercase(Locale.ROOT).startsWith("data:image/")) return value
        val parsed = parseDataImage(value) ?: return null
        val (mime, bytes) = parsed
        return storeBytes(bytes, mime)
    }

    /** Ghi bytes ảnh bìa đã tải về thành tệp nội bộ; trả URI tệp hoặc null. */
    fun storeBytes(bytes: ByteArray, mime: String): String? {
        val cleanMime = mime.lowercase(Locale.ROOT).substringBefore(';').trim()
        if (cleanMime !in extByMime || bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        val selectedMime = cleanMime
        return try {
            if (!dir.exists() && !dir.mkdirs()) return null
            val name = coverFileName(selectedMime, bytes)
            val file = File(dir, name)
            if (!file.exists()) {
                val tmp = File(dir, "$name.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) {
                    tmp.delete()
                    if (!file.exists()) return null
                }
            }
            Uri.fromFile(file).toString()
        } catch (_: Exception) {
            null
        }
    }

    fun inlineCover(value: String?): String? {
        if (value == null) return null
        val uri = try {
            Uri.parse(value)
        } catch (_: Exception) {
            return value
        }
        if (uri.scheme != "file") return value
        val rawPath = uri.path ?: return null
        return try {
            val file = File(rawPath).canonicalFile
            val root = dir.canonicalFile
            if (file.parentFile != root || !file.isFile) return null
            val ext = file.extension.lowercase(Locale.ROOT)
            val mime = extByMime.entries.firstOrNull { it.value == ext }?.key ?: return null
            val bytes = file.readBytes()
            if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
            "data:$mime;base64,${Base64.getEncoder().encodeToString(bytes)}"
        } catch (_: Exception) {
            null
        }
    }

    private fun parseDataImage(value: String): Pair<String, ByteArray>? {
        val s = value.trim()
        val comma = s.indexOf(',')
        if (comma < 0) return null
        val header = s.substring(0, comma)
        val match = Regex("^data:(image/[a-z0-9.+-]+);base64$", RegexOption.IGNORE_CASE).matchEntire(header) ?: return null
        val mime = match.groupValues[1].lowercase(Locale.ROOT)
        if (mime !in extByMime) return null
        val payload = s.substring(comma + 1)
        if (!Regex("^[A-Za-z0-9+/]+={0,2}$").matches(payload) || payload.length % 4 != 0) return null
        val bytes = try {
            Base64.getDecoder().decode(payload)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
        return mime to bytes
    }

    private fun coverFileName(mime: String, bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val hash = digest.joinToString("") { "%02x".format(it) }.take(32)
        return "$hash.${extByMime[mime] ?: "jpg"}"
    }

    private companion object {
        const val MAX_BYTES = 10 * 1024 * 1024
    }
}
