package com.collection.tracker.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.collection.tracker.core.model.CollectionItem

@Entity(
    tableName = "items",
    indices = [Index(value = ["sync_id"], unique = true)]
)
data class ItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    @ColumnInfo(name = "source_url") val sourceUrl: String? = null,
    @ColumnInfo(name = "read_url") val readUrl: String? = null,
    @ColumnInfo(name = "anilist_id") val anilistId: Long? = null,
    val adapter: String? = null,
    val status: String = "watching",
    val current: Double = 0.0,
    @ColumnInfo(name = "current_label") val currentLabel: String? = null,
    val latest: Double = 0.0,
    val total: Double? = null,
    val note: String? = null,
    val muted: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "last_checked") val lastChecked: Long? = null,
    @ColumnInfo(name = "check_error") val checkError: String? = null,
    @ColumnInfo(name = "check_reason") val checkReason: String? = null,
    @ColumnInfo(name = "moved_to") val movedTo: String? = null,
    @ColumnInfo(name = "fail_count") val failCount: Int = 0,
    @ColumnInfo(name = "last_ok") val lastOk: Long? = null,
    @ColumnInfo(name = "notified_latest") val notifiedLatest: Double? = null,
    @ColumnInfo(name = "sync_id") val syncId: String,
    @ColumnInfo(name = "progress_rev") val progressRev: Int = 0,
    @ColumnInfo(name = "meta_at") val metaAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null
)

fun ItemEntity.toModel(): CollectionItem = CollectionItem(
    type = type,
    title = title,
    id = id,
    coverUrl = coverUrl,
    sourceUrl = sourceUrl,
    readUrl = readUrl,
    anilistId = anilistId,
    adapter = adapter,
    status = status,
    current = current,
    currentLabel = currentLabel,
    latest = latest,
    total = total,
    note = note,
    muted = muted,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastChecked = lastChecked,
    checkError = checkError,
    checkReason = checkReason,
    movedTo = movedTo,
    failCount = failCount,
    lastOk = lastOk,
    notifiedLatest = notifiedLatest,
    syncId = syncId,
    progressRev = progressRev,
    metaAt = metaAt,
    deletedAt = deletedAt
)

fun CollectionItem.toEntity(): ItemEntity = ItemEntity(
    id = id,
    type = type,
    title = title,
    coverUrl = coverUrl,
    sourceUrl = sourceUrl,
    readUrl = readUrl,
    anilistId = anilistId,
    adapter = adapter,
    status = status,
    current = current,
    currentLabel = currentLabel,
    latest = latest,
    total = total,
    note = note,
    muted = muted,
    createdAt = createdAt,
    updatedAt = updatedAt,
    lastChecked = lastChecked,
    checkError = checkError,
    checkReason = checkReason,
    movedTo = movedTo,
    failCount = failCount,
    lastOk = lastOk,
    notifiedLatest = notifiedLatest,
    syncId = syncId,
    progressRev = progressRev,
    metaAt = metaAt,
    deletedAt = deletedAt
)
