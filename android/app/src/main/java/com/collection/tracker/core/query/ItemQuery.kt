package com.collection.tracker.core.query

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.model.isDeleted
import java.text.Collator
import java.util.Locale

enum class CollectionFilter(val label: String) {
    ALL("Tất cả"),
    NEW("Chương mới"),
    WATCHING("Đang xem"),
    PLAN("Dự định"),
    PAUSED("Tạm dừng"),
    COMPLETED("Hoàn thành"),
    ERROR("Lỗi nguồn")
}

enum class CollectionSort(val label: String) {
    UPDATED("Mới cập nhật"),
    UNREAD("Nhiều chương mới"),
    TITLE("Tên A–Z"),
    LATEST("Chương mới nhất")
}

object ItemQuery {
    private val vietnamese = Collator.getInstance(Locale.forLanguageTag("vi-VN")).apply {
        strength = Collator.SECONDARY
    }
    private val titleOrder = Comparator<CollectionItem> { a, b -> vietnamese.compare(a.title, b.title) }

    fun matches(item: CollectionItem, filter: CollectionFilter, query: String): Boolean {
        if (item.isDeleted()) return false
        val rightFilter = when (filter) {
            CollectionFilter.ALL -> true
            CollectionFilter.NEW -> item.latest > item.current
            CollectionFilter.WATCHING -> item.status == ItemStatus.WATCHING
            CollectionFilter.PLAN -> item.status == ItemStatus.PLAN
            CollectionFilter.PAUSED -> item.status == ItemStatus.PAUSED
            CollectionFilter.COMPLETED -> item.status == ItemStatus.COMPLETED
            CollectionFilter.ERROR -> !item.checkReason.isNullOrBlank() || !item.checkError.isNullOrBlank()
        }
        return rightFilter && matchesSearch(item.title, query)
    }

    fun filteredAndSorted(
        items: List<CollectionItem>,
        filter: CollectionFilter,
        query: String,
        sort: CollectionSort
    ): List<CollectionItem> {
        val filtered = items.filter { matches(it, filter, query) }
        val comparator = when (sort) {
            CollectionSort.UPDATED -> compareByDescending<CollectionItem> { it.updatedAt }
                .then(titleOrder)
            CollectionSort.UNREAD -> compareByDescending<CollectionItem> { it.latest - it.current }
                .thenByDescending { it.updatedAt }
            CollectionSort.TITLE -> titleOrder
                .thenByDescending { it.updatedAt }
            CollectionSort.LATEST -> compareByDescending<CollectionItem> { it.latest }
                .thenByDescending { it.updatedAt }
        }
        return filtered.sortedWith(comparator)
    }

    fun continueItems(items: List<CollectionItem>): List<CollectionItem> =
        items.filter { !it.isDeleted() && it.status == ItemStatus.WATCHING && it.latest > it.current }
            .sortedWith(
                compareByDescending<CollectionItem> { it.latest - it.current }
                    .thenByDescending { it.updatedAt }
            )
}
