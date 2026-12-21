package com.collection.tracker.core

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.query.CollectionFilter
import com.collection.tracker.core.query.CollectionSort
import com.collection.tracker.core.query.ItemQuery
import com.collection.tracker.core.query.matchesSearch
import com.collection.tracker.core.query.normalizeSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemQueryTest {
    private fun item(id: Long, title: String, updated: Long, status: String = ItemStatus.WATCHING, current: Double = 0.0, latest: Double = 0.0, error: String? = null) =
        CollectionItem(
            id = id,
            type = "comic",
            title = title,
            updatedAt = updated,
            status = status,
            current = current,
            latest = latest,
            checkReason = error
        )

    private val items = listOf(
        item(1, "Đấu Trí Với Thần Linh", 100, current = 12.5, latest = 20.0),
        item(2, "Dự Định Mới", 300, ItemStatus.PLAN, 0.0, 5.0),
        item(3, "Tạm Dừng Rồi", 200, ItemStatus.PAUSED, 2.0, 10.0),
        item(4, "Đã Hoàn Thành", 50, ItemStatus.COMPLETED, 10.0, 10.0),
        item(5, "Truyện Lỗi", 400, current = 1.0, latest = 1.0, error = "unreachable"),
        item(6, "Đang Xem Không Mới", 500, current = 8.0, latest = 8.0)
    )

    @Test
    fun filtersCoverEverySpecifiedTab() {
        fun titles(filter: CollectionFilter) =
            ItemQuery.filteredAndSorted(items, filter, "", CollectionSort.UPDATED).map { it.title }
        assertEquals(6, titles(CollectionFilter.ALL).size)
        assertEquals(listOf("Dự Định Mới", "Tạm Dừng Rồi", "Đấu Trí Với Thần Linh"), titles(CollectionFilter.NEW))
        assertEquals(listOf("Đang Xem Không Mới", "Truyện Lỗi", "Đấu Trí Với Thần Linh"), titles(CollectionFilter.WATCHING))
        assertEquals(listOf("Dự Định Mới"), titles(CollectionFilter.PLAN))
        assertEquals(listOf("Tạm Dừng Rồi"), titles(CollectionFilter.PAUSED))
        assertEquals(listOf("Đã Hoàn Thành"), titles(CollectionFilter.COMPLETED))
        assertEquals(listOf("Truyện Lỗi"), titles(CollectionFilter.ERROR))
    }

    @Test
    fun searchIgnoresCaseAndVietnameseAccents() {
        assertEquals("dau tri voi than linh", normalizeSearch("ĐẤU TRÍ VỚI THẦN LINH"))
        assertTrue(matchesSearch("Đấu Trí Với Thần Linh", "dau tri"))
        assertTrue(matchesSearch("Đấu Trí Với Thần Linh", "THẦN linh"))
        assertTrue(matchesSearch("Dự Định Mới", "du dinh"))
        assertFalse(matchesSearch("Đấu Trí Với Thần Linh", "hoan thanh"))
        val result = ItemQuery.filteredAndSorted(items, CollectionFilter.ALL, "dang xem khong", CollectionSort.TITLE)
        assertEquals(listOf("Đang Xem Không Mới"), result.map { it.title })
    }

    @Test
    fun sortingUsesUpdatedUnreadTitleAndLatest() {
        val updated = ItemQuery.filteredAndSorted(items, CollectionFilter.ALL, "", CollectionSort.UPDATED)
        assertEquals(listOf(6L, 5L, 2L, 3L, 1L, 4L), updated.map { it.id })

        val unread = ItemQuery.filteredAndSorted(items, CollectionFilter.ALL, "", CollectionSort.UNREAD)
        assertEquals(3L, unread.first().id)
        assertEquals(1L, unread[1].id)
        assertEquals(4L, unread.last().id)

        val latest = ItemQuery.filteredAndSorted(items, CollectionFilter.ALL, "", CollectionSort.LATEST)
        assertEquals(1L, latest.first().id)
        assertEquals(5L, latest.last().id)

        val title = ItemQuery.filteredAndSorted(items, CollectionFilter.ALL, "", CollectionSort.TITLE)
        assertEquals("Dự Định Mới", title.first().title)
        assertEquals("Truyện Lỗi", title.last().title)
    }

    @Test
    fun continueSectionOnlyWatchingItemsWithNewChapters() {
        val result = ItemQuery.continueItems(items)
        assertEquals(listOf(1L), result.map { it.id })
        assertEquals(7.5, result.first().latest - result.first().current, 0.0)
    }
}
