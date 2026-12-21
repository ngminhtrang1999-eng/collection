package com.collection.tracker.core.source

/** Lấy toàn bộ danh sách đang theo dõi theo trang, tối đa 50 lượt tải. */
class NettruyenSource(
    private val http: SourceHttp,
    private val baseUrl: String = NETTRUYEN_HOST,
    private val maxPages: Int = 50
) {
    private fun endpoint(path: String): String =
        baseUrl.trimEnd('/') + "/" + path.trimStart('/')

    fun fetchFollowed(cookie: String?): List<FollowedComic> {
        if (cookie.isNullOrBlank()) {
            throw SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen")
        }
        val all = ArrayList<FollowedComic>()
        var totalPages = 1
        var page = 1
        val referer = endpoint("/trang-chu")
        while (page <= totalPages && page <= maxPages) {
            val response = http.get(
                endpoint("$NETTRUYEN_FOLLOWED_PATH?page=$page"),
                cookie = cookie,
                referer = referer
            )
            if (response.status == 401) throw SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen")
            if (response.status != 200) {
                throw SourceError(FailReasons.HTTP, "Trang trả về lỗi HTTP ${response.status}")
            }
            val parsed = parseFollowedPage(response.body, baseUrl)
            if (page == 1) {
                if (parsed.comics.isEmpty() && !response.body.contains("comics-followed")) {
                    throw SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen")
                }
                totalPages = parsed.totalPages
            }
            if (parsed.comics.isEmpty()) break
            all += parsed.comics
            page++
        }
        return all
    }

    fun followedMap(cookie: String?): Map<String, FollowedComic> =
        fetchFollowed(cookie).associateBy { normalizeUrlKey(it.url) }
}
