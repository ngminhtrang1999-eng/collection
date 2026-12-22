package com.collection.tracker.core.source

import com.collection.tracker.core.progress.chapterNumFromUrl
import com.collection.tracker.core.progress.sameSite
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

private const val NUMBER_SRC = """(\d{1,3}(?:,\d{3})+|\d+)(?:[.,](\d{1,3}))?(?!\d)"""
private const val KEYWORD_SRC = """(?:chapter|chuong|chương|chap|episode|tap|tập|ep|ch)"""

// PC dùng cờ `iu` (Unicode + không phân biệt hoa thường) và `\s` khớp cả khoảng trắng Unicode.
private const val WS = """[\s\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF]"""
private val CHAPTER_RE = Regex("""(?iu)(?<![\p{L}])$KEYWORD_SRC$WS*[:.#_-]?$WS*$NUMBER_SRC""")
private val START_CHAPTER_RE = Regex("""(?iu)^$KEYWORD_SRC$WS*[:.#_-]?$WS*$NUMBER_SRC""")

private fun parseNumber(match: MatchResult): Double {
    val whole = match.groupValues[1].replace(",", "")
    val fraction = match.groups[2]?.value
    return if (fraction != null) "$whole.$fraction".toDoubleOrNull() ?: 0.0 else whole.toLongOrNull()?.toDouble() ?: 0.0
}

fun chapterNumbersFromText(text: String): List<Double> =
    CHAPTER_RE.findAll(text).map(::parseNumber).filter { it > 0.0 }.toList()

fun chapterNumberFromText(text: String): Double? = chapterNumbersFromText(text).firstOrNull()

private fun parentPath(path: String): String {
    val clean = path.trimEnd('/')
    val idx = clean.lastIndexOf('/')
    return if (idx <= 0) "/" else clean.substring(0, idx)
}

/** Cổng luật `latestFromAnchors` của PC sang Jsoup: chỉ xét thẻ `a`, không quét chữ trong body. */
fun latestFromAnchors(document: Document, seriesUrl: String): Double? {
    val slug = slugFromSeriesUrl(seriesUrl)
    var best: Double? = null
    for (anchor in document.select("a")) {
        val href = anchor.attr("href").takeIf { it.isNotBlank() } ?: continue
        val resolved = resolveUrl(seriesUrl, href) ?: continue
        if (!sameSite(resolved, seriesUrl)) continue
        val path = try {
            java.net.URI(resolved).path.orEmpty()
        } catch (_: Exception) {
            continue
        }
        if (!pathMatchesSlug(path, slug)) continue
        val fromText = chapterNumberFromText(anchor.text())
        val fromHref = chapterNumFromUrl(resolved)
        val n = if (fromText != null && fromText > 0.0) fromText else if (fromHref > 0.0) fromHref else null
        if (n != null && (best == null || n > best!!)) best = n
    }
    if (best != null) return best

    data class Group(var count: Int, var max: Double)
    val groups = LinkedHashMap<String, Group>()
    for (anchor in document.select("a")) {
        val href = anchor.attr("href").takeIf { it.isNotBlank() } ?: continue
        val match = START_CHAPTER_RE.find(anchor.text().trim()) ?: continue
        val resolved = resolveUrl(seriesUrl, href) ?: continue
        if (!sameSite(resolved, seriesUrl)) continue
        val n = parseNumber(match)
        if (!(n > 0.0)) continue
        val parent = try {
            parentPath(java.net.URI(resolved).path.orEmpty())
        } catch (_: Exception) {
            continue
        }
        val group = groups[parent]
        if (group != null) {
            group.count++
            if (n > group.max) group.max = n
        } else {
            groups[parent] = Group(1, n)
        }
    }
    var largest: Group? = null
    var tied = false
    for (group in groups.values) {
        val currentLargest = largest
        if (currentLargest == null || group.count > currentLargest.count) {
            largest = group
            tied = false
        } else if (group.count == currentLargest.count) {
            tied = true
        }
    }
    if (largest == null || tied || largest!!.count < 2) return null
    return largest!!.max.takeIf { it > 0.0 }
}

fun lastPageUrl(document: Document, seriesUrl: String): String? {
    var last = 0
    for (anchor in document.select("a[href*=\"page=\"]")) {
        val match = Regex("[?&]page=(\\d+)").find(anchor.attr("href")) ?: continue
        val n = match.groupValues[1].toIntOrNull() ?: continue
        if (n > last) last = n
    }
    if (last <= 1) return null
    return try {
        // Thay tham số page cũ như PC (searchParams.set), không nối thêm gây trùng `page=`.
        seriesUrl.toHttpUrlOrNull()?.newBuilder()
            ?.setQueryParameter("page", last.toString())
            ?.build()?.toString()
    } catch (_: Exception) {
        null
    }
}

fun parseLatestFromHtml(html: String, seriesUrl: String): Double? =
    latestFromAnchors(Jsoup.parse(html, seriesUrl), seriesUrl)
