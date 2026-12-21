package com.collection.tracker.core.source

import com.collection.tracker.core.progress.siteKey
import com.collection.tracker.core.progress.sameSite
import org.jsoup.Jsoup

/** Đọc trang truyện TruyenQQ / NovelFull (và trang generic) bằng OkHttp + Jsoup. */
class SeriesSource(private val http: SourceHttp) {
    private val nextSelector = "#next_chap, a[rel=\"next\"], a.next, .next a, a[class*=\"next\"]"
    private val prevSelector = "#prev_chap, a[rel=\"prev\"], a.prev, .prev a, a[class*=\"prev\"]"

    fun scanSeriesLatest(seriesUrl: String): Double {
        val first = http.get(seriesUrl)
        if (first.status != 200) throw SourceError(FailReasons.HTTP, "Trang trả về lỗi HTTP ${first.status}")
        checkLanding(seriesUrl, first.finalUrl)
        val document = Jsoup.parse(first.body, first.finalUrl)
        var latest = latestFromAnchors(document, seriesUrl) ?: 0.0
        val last = lastPageUrl(document, seriesUrl)
        if (last != null) {
            val response = http.get(last)
            if (response.status != 200) {
                throw SourceError(FailReasons.HTTP, "Trang trả về lỗi HTTP ${response.status}")
            }
            val more = parseLatestFromHtml(response.body, seriesUrl) ?: 0.0
            if (more > latest) latest = more
        }
        if (!(latest > 0.0)) throw SourceError(FailReasons.NO_DATA, "Không tìm thấy chương nào")
        return latest
    }

    /** Trả link chương trước/sau trên trang hiện tại; chỉ nhận link http/https cùng tên miền. */
    fun adjacentChapterUrl(chapterUrl: String, direction: String): String? {
        val response = http.get(chapterUrl)
        if (response.status != 200) {
            throw SourceError(FailReasons.HTTP, "Trang trả về lỗi HTTP ${response.status}")
        }
        val document = Jsoup.parse(response.body, response.finalUrl)
        val selector = if (direction == "prev") prevSelector else nextSelector
        val anchor = document.select(selector).firstOrNull() ?: return null
        val raw = anchor.attr("href").trim()
        if (raw.isBlank() || raw == "#" || raw.endsWith("#")) return null
        val resolved = resolveUrl(response.finalUrl, raw) ?: return null
        if (!sameSite(resolved, chapterUrl)) return null
        if (resolved == response.finalUrl || resolved == chapterUrl) return null
        return resolved
    }

    private fun checkLanding(requested: String, finalUrl: String) {
        if (!sameSite(requested, finalUrl)) {
            val host = siteKey(finalUrl) ?: finalUrl
            throw SourceError(FailReasons.MOVED, "Trang đã chuyển sang ${host.substringBefore(':')}", finalUrl)
        }
        val requestedPath = try {
            java.net.URI(requested).path.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val finalPath = try {
            java.net.URI(finalUrl).path.orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (requestedPath.isNotEmpty() && requestedPath != "/" && finalPath == "/") {
            throw SourceError(FailReasons.GONE, "Trang truyện không còn tồn tại")
        }
    }
}
