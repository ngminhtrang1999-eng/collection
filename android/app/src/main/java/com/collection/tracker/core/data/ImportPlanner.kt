package com.collection.tracker.core.data

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.isDeleted
import java.util.Locale

/** Kết quả lập kế hoạch nhập: danh sách mới cần ghi và số mục trùng được bỏ qua. */
data class ImportPlan(
    val fresh: List<CollectionItem>,
    val skipped: Int
)

/**
 * Khoá so trùng theo `source_url` đã chuẩn hoá trước, rồi tới loại + tên đã chuẩn hoá.
 * URL được so không phân biệt hoa thường và không tính dấu `/` cuối; tên gộp khoảng trắng.
 */
object ImportPlanner {
    fun plan(existing: List<CollectionItem>, incoming: List<CollectionItem>): ImportPlan {
        // Gồm cả dấu vết xoá: nhập lại không được làm mục đã xoá xuất hiện trở lại.
        val seenUrls = existing.mapNotNull { normalizeSourceUrl(it.sourceUrl) }.toMutableSet()
        val seenTitles = existing.map { titleKey(it) }.toMutableSet()
        val fresh = ArrayList<CollectionItem>()
        var skipped = 0
        for (item in incoming) {
            val urlKey = normalizeSourceUrl(item.sourceUrl)
            val titleKey = titleKey(item)
            val duplicate = (urlKey != null && urlKey in seenUrls) || titleKey in seenTitles
            if (duplicate) {
                skipped++
                continue
            }
            fresh += item
            if (urlKey != null) seenUrls += urlKey
            seenTitles += titleKey
        }
        return ImportPlan(fresh, skipped)
    }

    fun normalizeSourceUrl(value: String?): String? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return trimmed.trimEnd('/').lowercase(Locale.ROOT)
    }

    fun normalizeTitle(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    fun titleKey(item: CollectionItem): String =
        "${item.type.trim().lowercase(Locale.ROOT)}::${normalizeTitle(item.title)}"
}
