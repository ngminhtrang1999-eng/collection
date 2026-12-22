package com.collection.tracker.core.source

import com.collection.tracker.core.progress.sameSite
import okhttp3.Call
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import java.io.IOException
import java.util.Collections

data class SourceResponse(
    val status: Int,
    val body: String,
    val finalUrl: String,
    val headers: Headers
)

/** OkHttp tối giản, chuyển hướng thủ công để phát hiện login/moved và không tự vượt Cloudflare. */
class SourceHttp(private val client: OkHttpClient) {
    // Các call ở đây chạy đồng bộ (.execute); dispatcher.cancelAll() chỉ huỷ call async
    // nên phải tự theo dõi và huỷ từng call để watchdog 60 giây thực sự có tác dụng.
    private val activeCalls: MutableSet<Call> = Collections.synchronizedSet(HashSet())

    /** Huỷ mọi lời gọi đang chạy khi hết hạn chung 60 giây của một lượt kiểm tra. */
    fun cancelActiveCalls() {
        val snapshot = synchronized(activeCalls) { activeCalls.toList() }
        for (call in snapshot) call.cancel()
        client.dispatcher.cancelAll()
    }

    fun get(
        url: String,
        cookie: String? = null,
        referer: String? = null,
        maxRedirects: Int = 5
    ): SourceResponse {
        var current = url
        var redirects = 0
        while (true) {
            val builder = Request.Builder()
                .url(current)
                .header("User-Agent", DEFAULT_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8")
            if (!referer.isNullOrBlank()) builder.header("Referer", referer)
            if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
            val call = client.newCall(builder.build())
            activeCalls.add(call)
            val response = try {
                call.execute()
            } catch (e: IOException) {
                throw e.toSourceError()
            } finally {
                activeCalls.remove(call)
            }
            var next: String? = null
            response.use { res ->
                if (res.code in 300..399) {
                    if (redirects >= maxRedirects) {
                        throw SourceError(FailReasons.HTTP, "Trang chuyển hướng quá nhiều lần")
                    }
                    val location = res.header("Location")
                        ?: throw SourceError(FailReasons.HTTP, "Trang trả về lỗi HTTP ${res.code}")
                    val target = current.toHttpUrlOrNull()?.resolve(location)?.toString()
                        ?: throw SourceError(FailReasons.UNKNOWN, "Địa chỉ chuyển hướng không hợp lệ")
                    if (!sameSite(current, target)) {
                        val host = hostOf(target) ?: target
                        throw SourceError(FailReasons.MOVED, "Trang đã chuyển sang $host", target)
                    }
                    if (isLoginPath(target)) throw SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen")
                    next = target
                    redirects++
                } else {
                    val declared = res.body?.contentLength() ?: -1L
                    if (declared > MAX_HTML_BYTES) {
                        throw SourceError(FailReasons.HTTP, "Trang nguồn quá lớn")
                    }
                    val body = try {
                        res.body?.string().orEmpty()
                    } catch (e: IOException) {
                        throw e.toSourceError()
                    }
                    if (isCloudflareChallenge(res.code, res.headers, body)) {
                        throw SourceError(FailReasons.BLOCKED, "Trang nguồn đang chặn truy cập")
                    }
                    return SourceResponse(res.code, body, current, res.headers)
                }
            }
            if (next != null) current = next
        }
    }

    /** Tải ảnh bìa; không lưu ảnh trang truyện và không log nội dung. */
    fun downloadImage(url: String, referer: String? = null, maxBytes: Int = 10 * 1024 * 1024): Pair<ByteArray, String>? {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .header("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
        if (!referer.isNullOrBlank()) builder.header("Referer", referer)
        val call = client.newCall(builder.build())
        activeCalls.add(call)
        return try {
            call.execute().use { res ->
                if (res.code != 200) return null
                val body = res.body ?: return null
                if (body.contentLength() > maxBytes) return null
                // Đọc stream có giới hạn, không nạp trọn body vào RAM trước khi kiểm tra cỡ.
                val source = body.source()
                val buffer = Buffer()
                var total = 0L
                while (true) {
                    val read = source.read(buffer, 8192L)
                    if (read == -1L) break
                    total += read
                    if (total > maxBytes) return null
                }
                val bytes = buffer.readByteArray()
                if (bytes.isEmpty()) return null
                val mime = res.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                    ?: "image/jpeg"
                bytes to mime
            }
        } catch (_: Exception) {
            null
        } finally {
            activeCalls.remove(call)
        }
    }

    private companion object {
        const val MAX_HTML_BYTES = 16L * 1024L * 1024L
    }
}

private fun isLoginPath(url: String): Boolean {
    val path = try {
        java.net.URI(url).path.orEmpty().lowercase()
    } catch (_: Exception) {
        return false
    }
    return Regex("(?:^|/)(?:login|signin|sign-in|dang-nhap|dangnhap)(?:[/.]|$)").containsMatchIn(path)
}

private fun isCloudflareChallenge(status: Int, headers: Headers, body: String): Boolean {
    if (headers["cf-mitigated"]?.equals("challenge", ignoreCase = true) == true) return true
    val lower = body.lowercase()
    val marker = lower.contains("just a moment") ||
        lower.contains("cf-chl") ||
        lower.contains("cf-browser-verification") ||
        lower.contains("challenge-platform") ||
        lower.contains("window._cf_chl_opt") ||
        lower.contains("cf-turnstile") ||
        lower.contains("attention required! | cloudflare")
    return marker && (status in listOf(200, 403, 429, 503) || status in 400..599)
}
