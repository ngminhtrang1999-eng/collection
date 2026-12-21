package com.collection.tracker.core.notify

import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.model.isDeleted
import com.collection.tracker.core.progress.formatChapterNumber

data class NotificationCandidate(
    val item: CollectionItem,
    val from: Double,
    val to: Double
)

data class NotificationPlan(
    val all: List<NotificationCandidate>,
    val shown: List<NotificationCandidate>,
    val totalCount: Int,
    val overflow: Boolean,
    val summaryText: String?
)

fun newChapterDetailLine(candidate: NotificationCandidate): String {
    val item = candidate.item
    return "Chương mới: ${formatChapterNumber(candidate.from)} → ${formatChapterNumber(candidate.to)} " +
        "(bạn đang ở ${formatChapterNumber(item.current)})"
}

/** Luật thông báo chương mới thuần Kotlin, không phụ thuộc Android. */
object NotificationPolicy {
    const val MAX_INDIVIDUAL = 5

    fun notificationsFor(items: List<CollectionItem>): NotificationPlan {
        val candidates = items
            .asSequence()
            .filter { !it.isDeleted() }
            .filter { it.status == ItemStatus.WATCHING || it.status == ItemStatus.PLAN }
            .filter { it.muted == 0 }
            .mapNotNull { item ->
                val notified = item.notifiedLatest ?: 0.0
                if (item.latest > maxOf(notified, item.current)) {
                    NotificationCandidate(
                        item = item,
                        from = item.notifiedLatest ?: item.current,
                        to = item.latest
                    )
                } else {
                    null
                }
            }
            .sortedWith(
                compareByDescending<NotificationCandidate> { it.item.updatedAt }
                    .thenBy { it.item.title }
            )
            .toList()
        val shown = candidates.take(MAX_INDIVIDUAL)
        return NotificationPlan(
            all = candidates,
            shown = shown,
            totalCount = candidates.size,
            overflow = candidates.size > MAX_INDIVIDUAL,
            summaryText = if (candidates.isEmpty()) null else "Có chương mới ở ${candidates.size} truyện"
        )
    }

    /** Chỉ gọi sau khi đã đăng thông báo thành công; mọi mục trong bản kế hoạch đã được báo. */
    fun markNotified(items: List<CollectionItem>, plan: NotificationPlan): List<CollectionItem> {
        val targets = plan.all.associate { it.item.id to it.to }
        return items.map { item ->
            val target = targets[item.id]
            if (target != null && item.deletedAt == null) item.copy(notifiedLatest = target) else item
        }
    }
}
