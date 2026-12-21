package com.collection.tracker.core

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.notify.NotificationPolicy
import com.collection.tracker.core.notify.newChapterDetailLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {
    private fun item(
        id: Long,
        status: String = ItemStatus.WATCHING,
        muted: Int = 0,
        current: Double = 120.0,
        latest: Double = 123.0,
        notified: Double? = 121.0,
        updatedAt: Long = id * 10,
        deletedAt: Long? = null
    ) = CollectionItem(
        id = id,
        type = "comic",
        title = "Truyện $id",
        status = status,
        muted = muted,
        current = current,
        latest = latest,
        notifiedLatest = notified,
        updatedAt = updatedAt,
        deletedAt = deletedAt
    )

    @Test
    fun onlyWatchingOrPlanUnmutedWithLatestAboveMaxAreNotified() {
        val items = listOf(
            item(1),
            item(2, status = ItemStatus.PLAN),
            item(3, status = ItemStatus.PAUSED),
            item(4, status = ItemStatus.COMPLETED),
            item(5, muted = 1),
            item(6, deletedAt = 999),
            item(7, current = 123.0, latest = 123.0, notified = 121.0),
            item(8, current = 120.0, latest = 121.0, notified = 121.0),
            item(9, current = 122.0, latest = 123.0, notified = 121.0)
        )
        val plan = NotificationPolicy.notificationsFor(items)
        assertEquals(listOf(9L, 2L, 1L), plan.all.map { it.item.id })
        assertEquals(3, plan.totalCount)
        assertFalse(plan.overflow)
        assertEquals("Có chương mới ở 3 truyện", plan.summaryText)
    }

    @Test
    fun detailLineUsesNotifiedLatestCurrentAndDecimalFormatting() {
        val candidate = NotificationPolicy.notificationsFor(
            listOf(item(1, current = 120.0, latest = 123.0, notified = 121.0))
        ).shown.single()
        assertEquals("Chương mới: 121 → 123 (bạn đang ở 120)", newChapterDetailLine(candidate))

        val decimal = NotificationPolicy.notificationsFor(
            listOf(item(2, current = 12.5, latest = 13.5, notified = 12.5))
        ).shown.single()
        assertEquals("Chương mới: 12.5 → 13.5 (bạn đang ở 12.5)", newChapterDetailLine(decimal))
    }

    @Test
    fun moreThanFiveShowsFiveIndividualAndTwelveStorySummary() {
        val items = (1L..12L).map { item(it) }
        val plan = NotificationPolicy.notificationsFor(items)
        assertEquals(12, plan.totalCount)
        assertEquals(5, plan.shown.size)
        assertTrue(plan.overflow)
        assertEquals("Có chương mới ở 12 truyện", plan.summaryText)
        assertEquals(listOf(12L, 11L, 10L, 9L, 8L), plan.shown.map { it.item.id })
    }

    @Test
    fun afterMarkingNotifiedSecondRunNeverNotifiesAgain() {
        val items = (1L..12L).map { item(it) }
        val first = NotificationPolicy.notificationsFor(items)
        val marked = NotificationPolicy.markNotified(items, first)
        assertEquals(123.0, marked.first().notifiedLatest!!, 0.0)
        val second = NotificationPolicy.notificationsFor(marked)
        assertEquals(0, second.totalCount)
        assertTrue(second.shown.isEmpty())
        assertNull(second.summaryText)
    }

    @Test
    fun itemsWithoutNotifiedUseCurrentAsStartingPoint() {
        val plan = NotificationPolicy.notificationsFor(
            listOf(item(1, current = 5.0, latest = 7.0, notified = null))
        )
        val candidate = plan.shown.single()
        assertEquals(5.0, candidate.from, 0.0)
        assertEquals("Chương mới: 5 → 7 (bạn đang ở 5)", newChapterDetailLine(candidate))
    }
}
