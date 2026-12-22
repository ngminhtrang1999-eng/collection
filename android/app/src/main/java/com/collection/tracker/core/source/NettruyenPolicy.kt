package com.collection.tracker.core.source

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus

data class SyncPatch(
    val latest: Double? = null,
    val current: Double? = null,
    val readUrl: String? = null,
    val coverUrl: String? = null
) {
    fun isEmpty(): Boolean = latest == null && current == null && readUrl == null && coverUrl == null
}

/**
 * Các trường cần ghi lại cho truyện đã có cùng trang theo dõi. `latest` lấy đúng số trang báo, kể
 * cả khi nhỏ hơn, để số chương sai tự được sửa như bên PC. Tiến độ không lùi và
 * truyện đã hoàn thành không bị sửa thành tích hay tiến độ.
 */
fun syncPatch(hit: CollectionItem, comic: FollowedComic, downloadedCover: String?): SyncPatch {
    if (hit.status == ItemStatus.COMPLETED) return SyncPatch()
    var latest: Double? = null
    var current: Double? = null
    var readUrl: String? = null
    var coverUrl: String? = null
    if (comic.latest > 0.0 && comic.latest != hit.latest) latest = comic.latest
    if (hit.readUrl.isNullOrBlank() && comic.currentUrl != null) readUrl = comic.currentUrl
    if (hit.coverUrl.isNullOrBlank() && comic.cover != null) coverUrl = downloadedCover ?: comic.cover
    if (comic.current > hit.current) {
        current = comic.current
        if (comic.currentUrl != null) readUrl = comic.currentUrl
    }
    return SyncPatch(latest, current, readUrl, coverUrl)
}

/** Số chương vừa được sửa xuống thì mốc đã báo cũng xuống theo, nếu không chương mới sau đó bị im lặng. */
fun CollectionItem.cappingNotified(): CollectionItem {
    val notified = notifiedLatest ?: return this
    return if (notified > latest) copy(notifiedLatest = latest) else this
}

fun CollectionItem.applyingSyncPatch(patch: SyncPatch, now: Long, successful: Boolean = true): CollectionItem {
    if (patch.isEmpty()) return this
    return copy(
        latest = patch.latest ?: latest,
        current = patch.current ?: current,
        readUrl = patch.readUrl ?: readUrl,
        coverUrl = patch.coverUrl ?: coverUrl,
        lastChecked = if (successful) now else lastChecked,
        lastOk = if (successful) now else lastOk,
        checkError = if (successful) null else checkError,
        checkReason = if (successful) null else checkReason,
        movedTo = if (successful) null else movedTo,
        failCount = if (successful) 0 else failCount,
        // chỉ sửa số chương sai xuống thì không đẩy truyện lên đầu danh sách
        updatedAt = if (patch.copy(latest = patch.latest?.takeIf { it > latest }).isEmpty()) updatedAt else now
    ).cappingNotified()
}
