package com.collection.tracker.core.source

import org.jsoup.Jsoup

const val NETTRUYEN_HOST = "https://nettruyen.gg"
const val NETTRUYEN_FOLLOWED_PATH = "/Secure/ComicFollowed.aspx"
const val NETTRUYEN_LOGIN_PATH = "/Secure/Login.aspx"

data class FollowedComic(
    val title: String,
    val url: String,
    val cover: String?,
    val unread: Boolean,
    val current: Double,
    val currentUrl: String?,
    val latest: Double,
    val latestUrl: String?
)

data class FollowedPage(
    val comics: List<FollowedComic>,
    val totalPages: Int
)

private val FOLLOWED_CHAPTER_RE = Regex(
    """(?:chapter|chuong|chương|chap|ch)[\s.:#_-]*(\d{1,5}(?:[.,]\d{1,3})?)""",
    RegexOption.IGNORE_CASE
)

private fun num(text: String?): Double {
    val raw = text.orEmpty().replace(',', '.')
    return raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
}

private fun chapterNum(text: String, href: String?): Double {
    val fromText = FOLLOWED_CHAPTER_RE.find(text)?.groupValues?.getOrNull(1)
    val fromHref = FOLLOWED_CHAPTER_RE.find(href.orEmpty())?.groupValues?.getOrNull(1)
    val fromTextValue = num(fromText)
    return if (fromTextValue > 0.0) fromTextValue else num(fromHref)
}

/**
 * Chuyển `parseFollowedPage` của PC: các dòng `tr` trong `.comics-followed tbody`.
 * Ưu tiên số chương ở chữ, nếu không có mới đọc href như bản PC.
 */
fun parseFollowedPage(html: String, baseUrl: String = NETTRUYEN_HOST): FollowedPage {
    val document = Jsoup.parse(html, baseUrl)
    val comics = ArrayList<FollowedComic>()
    for (row in document.select(".comics-followed tbody tr")) {
        val nameLink = row.select("a.comic-name").firstOrNull()
        val imageLink = row.select("a.image").firstOrNull()
        val title = nameLink?.text()?.trim().orEmpty()
        val rawUrl = nameLink?.attr("href").orEmpty().ifBlank { imageLink?.attr("href").orEmpty() }
        if (title.isEmpty() || rawUrl.isBlank()) continue
        val url = resolveUrl(baseUrl, rawUrl) ?: rawUrl
        val img = row.select("a.image img").firstOrNull()
        val rawCover = img?.attr("data-original").orEmpty().ifBlank { img?.attr("src").orEmpty() }
        val cover = rawCover.takeIf { it.isNotBlank() && it != "/assets/images/thumb-default.jpg" }
            ?.let { resolveUrl(baseUrl, it) ?: it }
        val cells = row.select("td.nowrap.chapter")
        val last = cells.getOrNull(0)?.select("a")?.firstOrNull()
        val newest = cells.getOrNull(1)?.select("a")?.firstOrNull()
        val current = chapterNum(last?.text().orEmpty(), last?.attr("href"))
        val latest = chapterNum(newest?.text().orEmpty(), newest?.attr("href"))
        comics += FollowedComic(
            title = title,
            url = url,
            cover = cover,
            unread = row.hasClass("unread"),
            current = current,
            currentUrl = last?.attr("href")?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) ?: it },
            latest = maxOf(latest, current),
            latestUrl = newest?.attr("href")?.takeIf { it.isNotBlank() }?.let { resolveUrl(baseUrl, it) ?: it }
        )
    }
    val pageNumbers = Regex("ComicFollowed\\.aspx\\?page=(\\d+)", RegexOption.IGNORE_CASE)
        .findAll(html).mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }.toList()
    val totalPages = if (pageNumbers.isNotEmpty()) pageNumbers.max() else 1
    return FollowedPage(comics, totalPages)
}
