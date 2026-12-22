package com.collection.tracker.core.progress

import java.net.URI
import java.net.URLDecoder
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** +1 từ chương hiện tại, không vượt quá chương mới nhất; 12.5 → 13. */
fun nextProgress(current: Double, latest: Double): Double =
    min(latest, floor(current) + 1.0)

private const val WS = """[\s\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF]"""
private val CHAPTER_NUM_RE = Regex(
    """(?iu)(?<![\p{L}])(?:chapter|chap|episode|tập|tap|chương|chuong|ep|ch)$WS*[:.#_-]?$WS*(\d{1,3}(?:,\d{3})+|\d+)(?:[.,](\d{1,3}))?(?!\d)"""
)

/** Số chương trong URL; 0 nếu không tìm thấy. Cùng hình dạng số với PC. */
fun chapterNumFromUrl(url: String): Double {
    val rawPath = try {
        URI(url).path ?: url
    } catch (_: Exception) {
        url
    }
    val path = try {
        URLDecoder.decode(rawPath, "UTF-8")
    } catch (_: Exception) {
        rawPath
    }
    // PC lặp mọi match tới khi gặp số > 0, không chỉ match đầu.
    for (match in CHAPTER_NUM_RE.findAll(path)) {
        val whole = match.groupValues[1].replace(",", "")
        val fraction = match.groups[2]?.value
        val number = if (fraction != null) "$whole.$fraction".toDoubleOrNull() else whole.toLongOrNull()?.toDouble()
        if (number != null && number > 0.0) return number
    }
    val last = path.split('/', '?', '#').lastOrNull { it.isNotBlank() }
        ?.replace(Regex("\\.html?$", RegexOption.IGNORE_CASE), "").orEmpty()
    if (!Regex("""^\d+(?:[.,]\d+)?$""").matches(last)) return 0.0
    val grouped = Regex("""^\d{1,3}(?:,\d{3})+$""").matches(last)
    val normalised = if (grouped) last.replace(",", "") else last.replace(',', '.')
    return normalised.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
}

/** Chuẩn hoá tên miền giống `sameSite` của PC: bỏ www, bỏ cổng mặc định. */
fun siteKey(url: String): String? {
    return try {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        var host = uri.host?.lowercase() ?: return null
        if (host.startsWith("www.")) host = host.removePrefix("www.")
        val port = if (uri.port == 80 || uri.port == 443 || uri.port == -1) "" else ":${uri.port}"
        host + port
    } catch (_: Exception) {
        null
    }
}

fun sameSite(a: String, b: String): Boolean {
    val ka = siteKey(a) ?: return false
    val kb = siteKey(b) ?: return false
    return ka == kb
}

/** Chuỗi định danh một mục để hiển thị số chương gọn (5 thay vì 5.0, giữ 12.5). */
fun formatChapterNumber(value: Double): String =
    if (value.isFinite() && value == floor(value) && max(0.0, value) <= 9_000_000_000_000_000.0) {
        value.toLong().toString()
    } else {
        value.toString().trimEnd('0').trimEnd('.')
    }
