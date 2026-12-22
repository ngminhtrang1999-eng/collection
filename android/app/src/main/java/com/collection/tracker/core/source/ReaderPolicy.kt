package com.collection.tracker.core.source

import com.collection.tracker.core.model.CollectionItem

data class ReadingProgress(val current: Double, val readUrl: String)

/**
 * Chương đang đọc dở thì chạm thẻ phải mở lại chính nó, không nhảy sang chương sau.
 * Null = không có gì đọc dở (hoặc người dùng đã tự đổi số chương), cứ mở chương kế như thường.
 */
fun resumeUrl(item: CollectionItem, isUnfinished: (String) -> Boolean): String? {
    val url = item.readUrl ?: return null
    if (chapterOfSameStory(item.sourceUrl, url) != item.current) return null
    return url.takeIf(isUnfinished)
}

/**
 * URL WebView vừa đổi → tiến độ mới, hoặc null để giữ nguyên.
 * Khác truyện/khác host/tệ hơn chương hiện tại đều không làm thay đổi gì.
 */
fun readingUpdate(item: CollectionItem, pageUrl: String): ReadingProgress? {
    val chapter = chapterOfSameStory(item.sourceUrl, pageUrl) ?: return null
    if (chapter < item.current) return null
    val nextCurrent = if (chapter > item.current) chapter else item.current
    if (nextCurrent == item.current && pageUrl == item.readUrl) return null
    return ReadingProgress(nextCurrent, pageUrl)
}
