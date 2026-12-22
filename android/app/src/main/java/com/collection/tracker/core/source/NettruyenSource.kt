package com.collection.tracker.core.source

import java.util.concurrent.CancellationException

/** Lấy toàn bộ danh sách đang theo dõi theo trang, tối đa 50 lượt tải. */
class NettruyenSource(
    private val http: SourceHttp,
    private val book: NettruyenAddressBook,
    private val maxPages: Int = 50
) {
    /**
     * Chưa có cookie vẫn hỏi trang một lần, để biết trang đã chuyển địa chỉ thay vì chỉ báo
     * "cần đăng nhập". Trang chuyển đi thì ghi đề xuất và dừng; cookie không gửi sang nơi mới.
     */
    fun fetchFollowed(cookie: String?, isActive: () -> Boolean = { true }): List<FollowedComic> {
        val address = book.address()
        val base = address.current
        val all = ArrayList<FollowedComic>()
        var totalPages = 1
        var page = 1
        while (page <= totalPages && page <= maxPages) {
            if (!isActive()) throw CancellationException("Hết thời gian kiểm tra")
            val url = "$base$NETTRUYEN_FOLLOWED_PATH?page=$page"
            val response = try {
                http.get(url, cookie = cookie, referer = "$base/trang-chu")
            } catch (e: SourceError) {
                if (e.reason == FailReasons.LOGIN) book.setDetected(null)
                throw classifyMove(e, url)
            }
            if (response.status < 400) book.setDetected(null)
            if (response.status == 401) throw SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen")
            if (response.status != 200) {
                throw SourceError(FailReasons.HTTP, "Trang trả về lỗi HTTP ${response.status}")
            }
            val parsed = parseFollowedPage(response.body, base)
            if (page == 1) {
                if (parsed.comics.isEmpty() && !response.body.contains("comics-followed")) {
                    throw SourceError(FailReasons.LOGIN, "Cần đăng nhập lại NetTruyen")
                }
                totalPages = parsed.totalPages
            }
            if (parsed.comics.isEmpty()) break
            // liên kết còn ghi tên miền cũ cũng được đưa về địa chỉ đang dùng
            all += parsed.comics.map {
                it.copy(
                    url = address.rebase(it.url) ?: it.url,
                    currentUrl = address.rebase(it.currentUrl),
                    latestUrl = address.rebase(it.latestUrl)
                )
            }
            page++
        }
        return all
    }

    private fun classifyMove(error: SourceError, requested: String): SourceError {
        if (error.reason != FailReasons.MOVED) return error
        val origin = error.movedTo?.let { movedOrigin(requested, it) }
            ?: return SourceError(FailReasons.BLOCKED, "Trang bị chuyển hướng tới nơi khác")
        book.setDetected(origin)
        return SourceError(FailReasons.MOVED, "Trang đã chuyển sang ${displayHost(origin)}", "$origin/")
    }

    /** Hỏi trang có đúng là NetTruyen không, không gửi cookie; theo tối đa 3 lần chuyển tên miền. */
    fun probe(origin: String): String {
        var host = origin
        repeat(4) {
            val url = host + NETTRUYEN_FOLLOWED_PATH
            try {
                val response = http.get(url)
                val body = response.body
                if (response.status == 200 &&
                    (body.contains("comics-followed") || body.contains("Login.aspx", ignoreCase = true))
                ) return host
                throw SourceError(FailReasons.UNKNOWN, "${displayHost(host)} không phải trang NetTruyen")
            } catch (e: SourceError) {
                when (e.reason) {
                    // chuyển tới trang đăng nhập, hoặc đang bật lớp chống bot: vẫn đúng là trang thật
                    FailReasons.LOGIN, FailReasons.BLOCKED -> return host
                    FailReasons.MOVED -> host = e.movedTo?.let { movedOrigin(url, it) }
                        ?: throw SourceError(FailReasons.UNKNOWN, "${displayHost(host)} không phải trang NetTruyen")
                    else -> throw e
                }
            }
        }
        throw SourceError(FailReasons.UNKNOWN, "Trang chuyển hướng quá nhiều lần")
    }
}
