package com.collection.tracker.data

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import com.collection.tracker.core.data.BackupExporter
import com.collection.tracker.core.data.BackupFormatException
import com.collection.tracker.core.data.BackupParser
import com.collection.tracker.core.data.ImportPlanner
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.notify.NotificationPlan
import com.collection.tracker.core.notify.NotificationPolicy
import com.collection.tracker.core.source.FailReasons
import com.collection.tracker.core.source.FollowedComic
import com.collection.tracker.core.source.HostBreaker
import com.collection.tracker.core.source.SourceError
import com.collection.tracker.core.source.SourceGateway
import com.collection.tracker.core.source.applyingSyncPatch
import com.collection.tracker.core.source.asHostFailure
import com.collection.tracker.core.source.chapterOfSameStory
import com.collection.tracker.core.source.hostOf
import com.collection.tracker.core.source.normalizeTitleKey
import com.collection.tracker.core.source.normalizeUrlKey
import com.collection.tracker.core.source.readingUpdate
import com.collection.tracker.core.source.syncPatch
import com.collection.tracker.core.source.toSourceError
import com.collection.tracker.core.source.withScanFailure
import com.collection.tracker.core.source.withScanSuccess
import com.collection.tracker.security.SecretStore
import com.collection.tracker.core.sync.SyncCoverData
import com.collection.tracker.core.sync.SyncItem
import com.collection.tracker.core.sync.SyncMerge
import com.collection.tracker.core.sync.toSyncItem
import com.collection.tracker.data.db.CollectionDatabase
import com.collection.tracker.data.db.toEntity
import com.collection.tracker.data.db.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

data class ImportSummary(
    val ok: Boolean,
    val added: Int,
    val skipped: Int,
    val invalid: Int,
    val error: String? = null
)

data class ExportSummary(
    val ok: Boolean,
    val count: Int,
    val error: String? = null
)

data class RefreshResult(
    val id: Long,
    val latest: Double,
    val changed: Boolean,
    val error: String? = null,
    val reason: String? = null,
    val movedTo: String? = null
)

data class ScanOutcome(
    val results: List<RefreshResult>,
    val added: Int,
    val freshCount: Int,
    val completed: Boolean = true,
    val networkFailure: Boolean = false,
    val loginFailure: Boolean = false
)

/** Cầu nối giữa logic thuần trong `core` và Room/tệp của Android. */
class CollectionRepository(
    private val db: CollectionDatabase,
    private val covers: CoverFiles,
    private val gateway: SourceGateway = SourceGateway.default(),
    private val secrets: SecretStore? = null
) {
    private val dao = db.itemDao()

    fun observeItems(): Flow<List<CollectionItem>> =
        dao.observeLive().map { list -> list.map { it.toModel() } }

    suspend fun liveItems(): List<CollectionItem> = withContext(Dispatchers.IO) {
        dao.live().map { it.toModel() }
    }

    suspend fun liveItem(id: Long): CollectionItem? = withContext(Dispatchers.IO) {
        dao.liveById(id)?.toModel()
    }

    suspend fun syncItemsIncludingDeleted(): List<SyncItem> = withContext(Dispatchers.IO) {
        dao.allIncludingDeleted().map { it.toModel().toSyncItem() }
    }

    /** Dấu vết xoá được giữ 180 ngày rồi mới xoá vật lý, giống PC. */
    suspend fun purgeExpiredTombstones(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val cutoff = now - 180L * 24L * 60L * 60L * 1000L
        dao.purgeExpiredTombstones(cutoff)
    }

    /**
     * Ghi toàn bộ kết quả gộp trong một transaction. Giữ bìa/notified_latest/lỗi nguồn cục bộ
     * của dòng cũ; mục mới từ PC nhận notified_latest = latest để không báo dồn chương cũ.
     */
    suspend fun applySyncMerged(merged: List<SyncItem>, syncCovers: Map<String, SyncCoverData>): Int =
        withContext(Dispatchers.IO) {
            val preparedCovers = HashMap<String, String?>()
            for ((syncId, cover) in syncCovers) {
                preparedCovers[syncId] = covers.storeBytes(cover.data, cover.mime)
            }
            val now = System.currentTimeMillis()
            var added = 0
            db.withTransaction {
                val all = dao.allIncludingDeleted().map { it.toModel() }
                val mapping = SyncMerge.mergeCollections(all.map { it.toSyncItem() }, merged, false).localMatches
                val bySyncId = all.associateBy { it.syncId }
                for (item in merged) {
                    val old = mapping[item.syncId]?.let { bySyncId[it] }
                    if (old != null) {
                        val next = old.copy(
                            type = item.type,
                            title = item.title,
                            coverUrl = old.coverUrl?.takeIf { it.isNotBlank() } ?: preparedCovers[item.syncId],
                            sourceUrl = item.sourceUrl,
                            readUrl = item.readUrl,
                            anilistId = item.anilistId,
                            adapter = item.adapter,
                            status = item.status,
                            current = item.current,
                            currentLabel = item.currentLabel,
                            latest = item.latest,
                            total = item.total,
                            note = item.note,
                            muted = item.muted,
                            createdAt = item.createdAt,
                            updatedAt = item.updatedAt,
                            syncId = item.syncId,
                            progressRev = item.progressRev,
                            metaAt = item.metaAt,
                            deletedAt = item.deletedAt
                        )
                        if (next != old) dao.replace(next.toEntity())
                    } else {
                        val fresh = CollectionItem(
                            type = item.type,
                            title = item.title,
                            coverUrl = preparedCovers[item.syncId],
                            sourceUrl = item.sourceUrl,
                            readUrl = item.readUrl,
                            anilistId = item.anilistId,
                            adapter = item.adapter,
                            status = item.status,
                            current = item.current,
                            currentLabel = item.currentLabel,
                            latest = item.latest,
                            total = item.total,
                            note = item.note,
                            muted = item.muted,
                            createdAt = item.createdAt.takeIf { it > 0 } ?: now,
                            updatedAt = item.updatedAt.takeIf { it > 0 } ?: now,
                            notifiedLatest = item.latest,
                            syncId = item.syncId,
                            progressRev = item.progressRev,
                            metaAt = item.metaAt,
                            deletedAt = item.deletedAt
                        )
                        dao.insertAll(listOf(fresh.toEntity()))
                        added++
                    }
                }
            }
            added
        }

    suspend fun importFromUri(resolver: ContentResolver, uri: Uri): ImportSummary {
        val raw = try {
            withContext(Dispatchers.IO) {
                resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("Không đọc được tệp đã chọn")
            }
        } catch (e: Exception) {
            return ImportSummary(false, 0, 0, 0, e.message ?: "Không đọc được tệp đã chọn")
        }
        return importText(raw)
    }

    suspend fun importText(raw: String): ImportSummary {
        val parsed = try {
            withContext(Dispatchers.Default) { BackupParser.parse(raw) }
        } catch (e: BackupFormatException) {
            return ImportSummary(false, 0, 0, 0, e.message)
        } catch (_: Exception) {
            return ImportSummary(false, 0, 0, 0, "File backup không đúng định dạng")
        }
        return try {
            withContext(Dispatchers.IO) {
                val existing = dao.allIncludingDeleted().map { it.toModel() }
                val plan = ImportPlanner.plan(existing, parsed.items)
                val now = System.currentTimeMillis()
                val entities = plan.fresh.map { original ->
                    val created = if (original.createdAt > 0) original.createdAt else now
                    val updated = if (original.updatedAt > 0) original.updatedAt else now
                    original.copy(
                        coverUrl = covers.storeCover(original.coverUrl),
                        createdAt = created,
                        updatedAt = updated,
                        notifiedLatest = original.latest,
                        syncId = UUID.randomUUID().toString(),
                        progressRev = 0,
                        metaAt = updated,
                        deletedAt = null
                    ).toEntity()
                }
                if (entities.isNotEmpty()) {
                    db.withTransaction { dao.insertAll(entities) }
                }
                ImportSummary(
                    ok = true,
                    added = entities.size,
                    skipped = plan.skipped,
                    invalid = parsed.invalid
                )
            }
        } catch (e: Exception) {
            ImportSummary(false, 0, 0, parsed.invalid, e.message ?: "Không ghi được vào cơ sở dữ liệu")
        }
    }

    suspend fun exportToUri(resolver: ContentResolver, uri: Uri): ExportSummary {
        return try {
            val text = withContext(Dispatchers.IO) {
                val live = dao.live().map { it.toModel() }
                val payload = withContext(Dispatchers.Default) {
                    BackupExporter.export(live, System.currentTimeMillis(), covers::inlineCover)
                }
                resolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(payload)
                } ?: throw IllegalStateException("Không ghi được tệp đã chọn")
                payload
            }
            ExportSummary(true, runCatching { BackupParser.parse(text).items.size }.getOrDefault(0))
        } catch (e: Exception) {
            ExportSummary(false, 0, e.message ?: "Không xuất được bộ sưu tập")
        }
    }

    /** URL mở khi chạm thẻ: tìm chương sau nếu còn chương mới, không được thì về link đã lưu. */
    suspend fun openUrlFor(item: CollectionItem): String? = withContext(Dispatchers.IO) {
        val read = item.readUrl?.takeIf { com.collection.tracker.core.progress.siteKey(it) != null }
        if (item.latest > item.current && read != null) {
            try {
                val next = gateway.series.adjacentChapterUrl(read, "next")
                if (next != null) return@withContext next
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Không tìm được link chương sau thì vẫn mở đúng read_url, không chặn người đọc.
            }
        }
        read ?: item.sourceUrl?.takeIf { com.collection.tracker.core.progress.siteKey(it) != null }
    }

    suspend fun adjacentChapterUrl(chapterUrl: String, direction: String): String? =
        withContext(Dispatchers.IO) {
            try {
                gateway.series.adjacentChapterUrl(chapterUrl, direction)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    /** URL đổi trong trình đọc: chỉ cập nhật nếu cùng host, cùng slug và không lùi chương. */
    suspend fun onReaderUrlChanged(id: Long, pageUrl: String): CollectionItem? = withContext(Dispatchers.IO) {
        val entity = dao.liveById(id) ?: return@withContext null
        val fresh = entity.toModel()
        val update = readingUpdate(fresh, pageUrl) ?: return@withContext fresh
        val next = fresh.copy(
            current = update.current,
            readUrl = update.readUrl,
            updatedAt = System.currentTimeMillis()
        )
        if (next != fresh) dao.replace(next.toEntity())
        dao.liveById(id)?.toModel()
    }

    /**
     * Một lượt kiểm tra tất cả mục đang xem/dự định. NetTruyen đọc danh sách theo dõi một lần;
     * lỗi tầng host mở cầu dao để bỏ qua các mục còn lại của nguồn đó, không sửa `latest` khi lỗi.
     */
    suspend fun scanAll(onProgress: (Int, Int) -> Unit = { _, _ -> }): ScanOutcome =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val candidates = dao.live().map { it.toModel() }.filter {
                (it.status == ItemStatus.WATCHING || it.status == ItemStatus.PLAN) && !it.sourceUrl.isNullOrBlank()
            }
            val total = candidates.size
            onProgress(0, total)
            val results = ArrayList<RefreshResult>()
            var done = 0
            var added = 0
            var networkFailure = false
            var loginFailure = false
            fun step() {
                done++
                onProgress(done, total)
            }

            val netItems = candidates.filter { isNetTruyenItem(it) }
            val otherItems = candidates.filter { !isNetTruyenItem(it) }

            if (netItems.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val fetched = try {
                    val cookie = secrets?.loadNettruyenCookie()
                    gateway.nettruyen.fetchFollowed(cookie)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val err = e.toSourceError()
                    if (err.reason == FailReasons.LOGIN) loginFailure = true
                    if (err.reason in setOf(FailReasons.UNREACHABLE, FailReasons.TIMEOUT, FailReasons.BLOCKED, FailReasons.OFFLINE)) {
                        networkFailure = true
                    }
                    for (item in netItems) {
                        val next = item.withScanFailure(err.asHostFailure(), now)
                        dao.replace(next.toEntity())
                        results += RefreshResult(item.id, item.latest, false, err.message, err.reason, err.movedTo)
                        step()
                    }
                    null
                }

                if (fetched != null) {
                    val comicsByUrl = fetched.associateBy { normalizeUrlKey(it.url) }
                    for (item in netItems) {
                        currentCoroutineContext().ensureActive()
                        val comic = comicsByUrl[normalizeUrlKey(item.sourceUrl)]
                        if (comic == null) {
                            val err = SourceError(FailReasons.NO_DATA, "Không tìm thấy chương nào")
                            val next = item.withScanFailure(err.asHostFailure(), now)
                            dao.replace(next.toEntity())
                            results += RefreshResult(item.id, item.latest, false, err.message, err.reason)
                            step()
                            continue
                        }
                        val patch = syncPatch(item, comic, null)
                        val next = if (patch.isEmpty()) {
                            item.copy(
                                lastChecked = now, lastOk = now, checkError = null,
                                checkReason = null, movedTo = null, failCount = 0
                            )
                        } else {
                            item.applyingSyncPatch(patch, now)
                        }
                        if (next != item) dao.replace(next.toEntity())
                        val changed = next.latest > item.latest
                        results += RefreshResult(item.id, next.latest, changed)
                        step()
                    }

                    val liveNow = dao.live().map { it.toModel() }
                    val urls = liveNow.mapNotNull { normalizeUrlKey(it.sourceUrl).takeIf { v -> v.isNotBlank() } }.toMutableSet()
                    val titles = liveNow.filter { it.type == "comic" }.map { normalizeTitleKey(it.title) }.toMutableSet()
                    for (comic in fetched) {
                        currentCoroutineContext().ensureActive()
                        val urlKey = normalizeUrlKey(comic.url)
                        val titleKey = normalizeTitleKey(comic.title)
                        if (urlKey in urls || titleKey in titles) continue
                        val cover = comic.cover?.let { coverUrl ->
                            val remote = gateway.http.downloadImage(coverUrl, referer = "${comic.url}/")
                            remote?.let { (bytes, mime) -> covers.storeBytes(bytes, mime) } ?: coverUrl
                        }
                        val item = CollectionItem(
                            type = "comic",
                            title = comic.title,
                            coverUrl = cover,
                            sourceUrl = comic.url,
                            readUrl = comic.currentUrl ?: comic.latestUrl,
                            adapter = "nettruyen",
                            status = ItemStatus.WATCHING,
                            current = comic.current,
                            latest = comic.latest,
                            createdAt = now,
                            updatedAt = now,
                            notifiedLatest = comic.latest,
                            syncId = UUID.randomUUID().toString(),
                            progressRev = 0,
                            metaAt = now
                        )
                        try {
                            dao.insertAll(listOf(item.toEntity()))
                            urls += urlKey
                            titles += titleKey
                            added++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Một truyện mới lỗi không làm hỏng cả lượt kiểm tra.
                        }
                    }
                }
            }

            val breaker = HostBreaker()
            for (item in otherItems) {
                currentCoroutineContext().ensureActive()
                val source = item.sourceUrl ?: continue
                val host = hostOf(source).orEmpty()
                val open = breaker.failureFor(host)
                if (open != null) {
                    val next = item.withScanFailure(open, now)
                    dao.replace(next.toEntity())
                    results += RefreshResult(item.id, item.latest, false, open.message, open.reason, open.movedTo)
                    step()
                    continue
                }
                try {
                    currentCoroutineContext().ensureActive()
                    val latest = gateway.series.scanSeriesLatest(source)
                    val safeLatest = maxOf(item.latest, latest)
                    val next = item.withScanSuccess(safeLatest, now)
                    if (next != item) dao.replace(next.toEntity())
                    breaker.recordSuccess(host)
                    results += RefreshResult(item.id, safeLatest, safeLatest > item.latest)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val err = e.toSourceError()
                    if (err.reason == FailReasons.LOGIN) loginFailure = true
                    if (err.reason in setOf(FailReasons.UNREACHABLE, FailReasons.TIMEOUT, FailReasons.BLOCKED, FailReasons.OFFLINE)) {
                        networkFailure = true
                    }
                    val next = item.withScanFailure(err.asHostFailure(), now)
                    dao.replace(next.toEntity())
                    breaker.recordFailure(host, err)
                    results += RefreshResult(item.id, item.latest, false, err.message, err.reason, err.movedTo)
                }
                step()
            }

            ScanOutcome(
                results = results,
                added = added,
                freshCount = results.count { it.changed },
                networkFailure = networkFailure,
                loginFailure = loginFailure
            )
        }

    /** Chỉ ghi notified_latest sau khi thông báo đã được đăng thành công. */
    suspend fun markNotified(plan: NotificationPlan): Int = withContext(Dispatchers.IO) {
        if (plan.all.isEmpty()) return@withContext 0
        val live = dao.live().map { it.toModel() }
        val marked = NotificationPolicy.markNotified(live, plan)
        val targets = plan.all.associate { it.item.id to it.to }
        var count = 0
        db.withTransaction {
            for (item in marked) {
                val target = targets[item.id] ?: continue
                if (item.notifiedLatest == target) continue
                dao.replace(item.toEntity())
                count++
            }
        }
        count
    }

    private fun isNetTruyenItem(item: CollectionItem): Boolean {
        val host = hostOf(item.sourceUrl.orEmpty()).orEmpty()
        return item.adapter == "nettruyen" || host.endsWith("nettruyen.gg")
    }

    /** Người dùng tự sửa số chương: luôn tăng progress_rev để thay đổi thắng khi gộp. */
    suspend fun setProgress(id: Long, value: Double): CollectionItem? = withContext(Dispatchers.IO) {
        if (!value.isFinite() || value < 0.0) return@withContext null
        val entity = dao.liveById(id) ?: return@withContext null
        if (entity.current == value) return@withContext entity.toModel()
        val now = System.currentTimeMillis()
        val next = entity.copy(
            current = value,
            progressRev = entity.progressRev + 1,
            updatedAt = now
        )
        dao.replace(next)
        next.toModel()
    }

    /**
     * Cập nhật tiến độ do đọc trong app. Chỉ tiến, không lùi; `meta_at` không đổi.
     * Việc kiểm tra URL thuộc đúng truyện được làm trước ở lớp đọc.
     */
    suspend fun advanceReading(id: Long, chapter: Double, readUrl: String): CollectionItem? =
        withContext(Dispatchers.IO) {
            val entity = dao.liveById(id) ?: return@withContext null
            if (!chapter.isFinite() || chapter <= 0.0) return@withContext entity.toModel()
            val nextChapter = if (chapter >= entity.current) chapter else entity.current
            val nextUrl = if (chapter >= entity.current) readUrl else entity.readUrl
            if (nextChapter == entity.current && nextUrl == entity.readUrl) return@withContext entity.toModel()
            val next = entity.copy(
                current = nextChapter,
                readUrl = nextUrl,
                updatedAt = System.currentTimeMillis()
            )
            dao.replace(next)
            next.toModel()
        }

    suspend fun setStatus(id: Long, status: String): CollectionItem? =
        mutateMetadata(id) { if (it.status == status) it else it.copy(status = status) }

    suspend fun setNote(id: Long, note: String?): CollectionItem? =
        mutateMetadata(id) { if (it.note == note) it else it.copy(note = note) }

    suspend fun setMuted(id: Long, muted: Boolean): CollectionItem? =
        mutateMetadata(id) { if (it.muted == (if (muted) 1 else 0)) it else it.copy(muted = if (muted) 1 else 0) }

    suspend fun setTitle(id: Long, title: String): CollectionItem? {
        val clean = title.trim()
        if (clean.isEmpty()) return null
        return mutateMetadata(id) { if (it.title == clean) it else it.copy(title = clean) }
    }

    suspend fun setTotal(id: Long, total: Double?): CollectionItem? {
        val clean = total?.takeIf { it.isFinite() && it >= 0.0 }
        return mutateMetadata(id) { if (it.total == clean) it else it.copy(total = clean) }
    }

    suspend fun setSourceUrl(id: Long, url: String?): CollectionItem? {
        val clean = url?.trim()?.takeIf { it.isNotEmpty() }
        return mutateMetadata(id) { if (it.sourceUrl == clean) it else it.copy(sourceUrl = clean) }
    }

    /** Xoá mềm: giữ dấu vết 180 ngày để đồng bộ, giao diện không còn thấy. */
    suspend fun deleteItem(id: Long): Boolean = withContext(Dispatchers.IO) {
        val entity = dao.liveById(id) ?: return@withContext false
        val now = System.currentTimeMillis()
        dao.replace(entity.copy(deletedAt = now, updatedAt = now))
        true
    }

    suspend fun markNotifiedLatest(id: Long, latest: Double): CollectionItem? = withContext(Dispatchers.IO) {
        val entity = dao.liveById(id) ?: return@withContext null
        val previous = entity.notifiedLatest
        if (previous != null && previous >= latest) return@withContext entity.toModel()
        val next = entity.copy(notifiedLatest = latest)
        dao.replace(next)
        next.toModel()
    }

    suspend fun updateCoverFromSource(id: Long, cover: String?): CollectionItem? = withContext(Dispatchers.IO) {
        val entity = dao.liveById(id) ?: return@withContext null
        val stored = covers.storeCover(cover) ?: return@withContext entity.toModel()
        if (entity.coverUrl == stored) return@withContext entity.toModel()
        val next = entity.copy(coverUrl = stored, updatedAt = System.currentTimeMillis())
        dao.replace(next)
        next.toModel()
    }

    private suspend fun mutateMetadata(
        id: Long,
        transform: (com.collection.tracker.data.db.ItemEntity) -> com.collection.tracker.data.db.ItemEntity
    ): CollectionItem? = withContext(Dispatchers.IO) {
        val entity = dao.liveById(id) ?: return@withContext null
        val transformed = transform(entity)
        if (transformed == entity) return@withContext entity.toModel()
        val now = System.currentTimeMillis()
        val next = transformed.copy(metaAt = now, updatedAt = now)
        dao.replace(next)
        next.toModel()
    }
}
