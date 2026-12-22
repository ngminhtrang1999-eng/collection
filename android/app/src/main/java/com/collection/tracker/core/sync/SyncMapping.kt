package com.collection.tracker.core.sync

import com.collection.tracker.core.model.CollectionItem

/** Chỉ lấy các trường được đồng bộ; bìa, notified_latest, lỗi nguồn, cookie, cài đặt ở lại cục bộ. */
fun CollectionItem.toSyncItem(): SyncItem = SyncItem(
    syncId = syncId,
    type = type,
    title = title,
    sourceUrl = sourceUrl,
    readUrl = readUrl,
    anilistId = anilistId,
    adapter = adapter,
    status = status,
    current = current,
    currentLabel = currentLabel,
    latest = latest,
    latestAt = lastOk,
    total = total,
    note = note,
    muted = muted,
    createdAt = createdAt,
    updatedAt = updatedAt,
    progressRev = progressRev,
    metaAt = metaAt,
    deletedAt = deletedAt
)
