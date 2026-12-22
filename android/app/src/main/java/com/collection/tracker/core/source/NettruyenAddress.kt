package com.collection.tracker.core.source

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.progress.siteKey
import java.net.URI

const val NETTRUYEN_DEFAULT = "https://hinettruyen.com"
private const val NETTRUYEN_FIRST = "https://nettruyen.gg"
private val BUILT_IN = setOf("hinettruyen.com", "nettruyen.gg")

/** Đề xuất đổi địa chỉ để hỏi người dùng. */
data class NettruyenMove(val to: String, val count: Int)

/**
 * Địa chỉ NetTruyen có thể đổi bất cứ lúc nào nên không cố định trong mã.
 * Cùng luật với `nt-address.ts` bên PC; toàn bộ là tính toán thuần.
 */
data class NettruyenAddress(
    /** Địa chỉ đang dùng, dạng https://ten-mien */
    val current: String = NETTRUYEN_DEFAULT,
    /** Các tên miền từng dùng (dạng khoá của `siteKey`) */
    val past: Set<String> = emptySet(),
    /** Địa chỉ mới mà chính trang chuyển hướng tới, chờ người dùng đồng ý */
    val detected: String? = null
) {
    fun owns(url: String?): Boolean {
        val key = url?.let(::siteKey) ?: return false
        return key == siteKey(current) || key in BUILT_IN || key in past
    }

    /** Liên kết NetTruyen ở bất kỳ tên miền đã biết nào → cùng liên kết ở `to`; liên kết khác giữ nguyên. */
    fun rebase(url: String?, to: String = current): String? =
        if (url != null && owns(url)) withOrigin(url, to) else url

    /** Đề xuất đổi địa chỉ, hoặc null nếu mọi thứ đã khớp. */
    fun proposal(items: List<CollectionItem>): NettruyenMove? {
        val currentKey = siteKey(current)
        val known = NETTRUYEN_DEFAULT.takeIf { currentKey == siteKey(NETTRUYEN_FIRST) && siteKey(it) !in past }
        val to = detected?.takeIf { siteKey(it) != currentKey } ?: unknownMajority(items) ?: known ?: current
        val toKey = siteKey(to)
        val count = items.count { item ->
            listOf(item.sourceUrl, item.readUrl).any { owns(it) && siteKey(it!!) != toKey }
        }
        return if (toKey != currentKey || count > 0) NettruyenMove(to, count) else null
    }

    /** Tên miền lạ mà phần lớn truyện NetTruyen đang dùng: máy tính đã đổi địa chỉ rồi đồng bộ sang. */
    private fun unknownMajority(items: List<CollectionItem>): String? {
        val all = items.filter { it.adapter == "nettruyen" }.mapNotNull { it.sourceUrl }.filter { siteKey(it) != null }
        val group = all.filterNot(::owns).groupBy { siteKey(it) }.values.maxByOrNull { it.size } ?: return null
        return if (group.size * 2 > all.size) nettruyenOrigin(group.first()) else null
    }
}

/** Nơi giữ địa chỉ; nguồn mạng chỉ được ghi đề xuất, không tự đổi địa chỉ đang dùng. */
interface NettruyenAddressBook {
    fun address(): NettruyenAddress
    fun setDetected(origin: String?)
}

/** "tenmien.com", "https://tenmien.com/abc" → "https://tenmien.com". Chỉ localhost được dùng http. */
fun nettruyenOrigin(input: String?): String? {
    val raw = input.orEmpty().trim()
    if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
    return try {
        val uri = URI(if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(raw)) raw else "https://$raw")
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if ((scheme != "http" && scheme != "https") || host == null || uri.userInfo != null) return null
        val port = if (uri.port == -1) "" else ":${uri.port}"
        when {
            host == "localhost" || host == "127.0.0.1" -> "$scheme://$host$port"
            '.' !in host -> null
            else -> "https://$host$port"
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * Trang chuyển tên miền thật thì giữ nguyên đường dẫn (hoặc về trang chủ). Đích khác đường dẫn
 * thường là trang chặn của nhà mạng hoặc quảng cáo, không được coi là địa chỉ mới.
 */
fun movedOrigin(requested: String, target: String, allowHome: Boolean = true): String? {
    val from = siteKey(requested) ?: return null
    val to = siteKey(target) ?: return null
    if (from == to) return null
    fun path(url: String): String = runCatching { URI(url).path }.getOrNull().orEmpty().ifEmpty { "/" }.lowercase()
    val targetPath = path(target)
    if (targetPath != path(requested) && !(allowHome && targetPath == "/")) return null
    return nettruyenOrigin(target)
}

fun displayHost(origin: String): String = siteKey(origin) ?: origin

private fun withOrigin(url: String, origin: String): String {
    val start = url.indexOf("://") + 3
    val end = url.indexOfAny(charArrayOf('/', '?', '#'), start).let { if (it < 0) url.length else it }
    return origin + url.substring(end)
}
