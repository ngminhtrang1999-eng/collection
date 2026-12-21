package com.collection.tracker.core.source

import com.collection.tracker.core.progress.chapterNumFromUrl
import com.collection.tracker.core.progress.siteKey
import java.net.URI

const val DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/155.0.0.0 Safari/537.36 Edg/155.0.0.0"

fun normalizeUrlKey(value: String?): String =
    value.orEmpty().trim().trimEnd('/').lowercase()

fun normalizeTitleKey(value: String): String =
    value.trim().lowercase().replace(Regex("\\s+"), " ")

fun resolveUrl(base: String, href: String): String? = try {
    val b = URI(base)
    b.resolve(href.trim()).toString().takeIf { siteKey(it) != null }
} catch (_: Exception) {
    null
}

fun hostOf(url: String): String? = try {
    URI(url).host?.lowercase()?.removePrefix("www.")
} catch (_: Exception) {
    null
}

fun slugFromSeriesUrl(seriesUrl: String): String {
    val path = try {
        URI(seriesUrl).path.orEmpty()
    } catch (_: Exception) {
        seriesUrl.substringBefore('?').substringBefore('#')
    }
    return path.split('/').lastOrNull { it.isNotBlank() }.orEmpty()
        .replace(Regex("\\.html?$", RegexOption.IGNORE_CASE), "")
}

private fun tailAfterSlugMatches(tail: String): Boolean {
    if (tail.isEmpty()) return true
    if (Regex("^\\.html?$", RegexOption.IGNORE_CASE).matches(tail)) return true
    if (tail.startsWith("/")) return true
    if (!tail.startsWith("-") && !tail.startsWith("_")) return false
    val rest = tail.drop(1)
    if (Regex("^(?:\\d+[-_])?(?:chapter|chuong|chương|chap|episode|tap|tập|ep|ch)(?![a-z])", RegexOption.IGNORE_CASE).containsMatchIn(rest)) {
        return true
    }
    return Regex("^\\d+(?:\\.html?)?$", RegexOption.IGNORE_CASE).matches(rest)
}

/** Cùng luật PC: slug phải đứng trọn đoạn, không khớp tên truyện khác chỉ vì có tiền tố giống. */
fun pathMatchesSlug(pathname: String, slug: String): Boolean {
    if (slug.isBlank()) return false
    val path = pathname.lowercase()
    val needle = slug.lowercase()
    var from = 0
    while (from <= path.length) {
        val index = path.indexOf(needle, from)
        if (index < 0) return false
        val leftOk = index == 0 || path[index - 1] == '/'
        if (leftOk && tailAfterSlugMatches(path.substring(index + needle.length))) return true
        from = index + 1
    }
    return false
}

/**
 * Số chương nếu URL vừa đổi là một chương của đúng truyện `sourceUrl`;
 * khác tên miền hoặc khác slug trả null để không đổi tiến độ.
 */
fun chapterOfSameStory(sourceUrl: String?, pageUrl: String): Double? {
    if (sourceUrl.isNullOrBlank() || !com.collection.tracker.core.progress.sameSite(sourceUrl, pageUrl)) return null
    val path = try {
        URI(pageUrl).path ?: return null
    } catch (_: Exception) {
        return null
    }
    if (!pathMatchesSlug(path, slugFromSeriesUrl(sourceUrl))) return null
    return chapterNumFromUrl(pageUrl).takeIf { it > 0.0 }
}
