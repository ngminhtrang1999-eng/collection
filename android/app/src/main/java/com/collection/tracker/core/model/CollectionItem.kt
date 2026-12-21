package com.collection.tracker.core.model

/** Một mục trong bộ sưu tập. Các trường trùng tên với bảng `items` của bản PC. */
data class CollectionItem(
    val type: String,
    val title: String,
    val id: Long = 0,
    val coverUrl: String? = null,
    val sourceUrl: String? = null,
    val readUrl: String? = null,
    val anilistId: Long? = null,
    val adapter: String? = null,
    val status: String = ItemStatus.WATCHING,
    val current: Double = 0.0,
    val currentLabel: String? = null,
    val latest: Double = 0.0,
    val total: Double? = null,
    val note: String? = null,
    val muted: Int = 0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val lastChecked: Long? = null,
    val checkError: String? = null,
    val checkReason: String? = null,
    val movedTo: String? = null,
    val failCount: Int = 0,
    val lastOk: Long? = null,
    val notifiedLatest: Double? = null,
    val syncId: String = "",
    val progressRev: Int = 0,
    val metaAt: Long = 0,
    val deletedAt: Long? = null
)

object ItemTypes {
    const val MOVIE = "movie"
    const val LIGHT_NOVEL = "ln"
    const val COMIC = "comic"
    val ALL = setOf(MOVIE, LIGHT_NOVEL, COMIC)
}

object ItemStatus {
    const val WATCHING = "watching"
    const val COMPLETED = "completed"
    const val PAUSED = "paused"
    const val PLAN = "plan"
    val ALL = setOf(WATCHING, COMPLETED, PAUSED, PLAN)
}

fun CollectionItem.isDeleted(): Boolean = deletedAt != null

fun CollectionItem.hasNewChapters(): Boolean = latest > current
