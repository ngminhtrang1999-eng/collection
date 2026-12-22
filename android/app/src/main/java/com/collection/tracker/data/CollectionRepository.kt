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
import com.collection.tracker.core.progress.siteKey
import com.collection.tracker.core.notify.NotificationPlan
import com.collection.tracker.core.notify.NotificationPolicy
import com.collection.tracker.core.source.FailReasons
import com.collection.tracker.core.source.FollowedComic
import com.collection.tracker.core.source.HostBreaker
import com.collection.tracker.core.source.SourceError
import com.collection.tracker.core.source.SourceGateway
import com.collection.tracker.core.source.NettruyenAddress
import com.collection.tracker.core.source.applyingSyncPatch
import com.collection.tracker.core.source.cappingNotified
import com.collection.tracker.core.source.displayHost
import com.collection.tracker.core.source.nettruyenOrigin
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
import com.collection.tracker.core.sync.SyncItem
import com.collection.tracker.core.sync.SyncMerge
import com.collection.tracker.core.sync.nextProgressRev
import com.collection.tracker.core.sync.toSyncItem
import com.collection.tracker.data.db.CollectionDatabase
import com.collection.tracker.data.db.toEntity
import com.collection.tracker.data.db.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    val loginFailure: Boolean = false,
    val nettruyenMoved: Boolean = false
)

data class AddressChange(val ok: Boolean, val count: Int = 0, val error: String? = null)

/** Cầu nối giữa logic thuần trong `core` và Room/tệp của Android. */
class CollectionRepository(
    private val db: CollectionDatabase,
    private val covers: CoverFiles,
    private val gateway: SourceGateway,
    private val settings: SettingsStore,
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

    /** Ghi một ảnh bìa đồng bộ ra tệp ngay, trả URI tệp; tránh giữ toàn bộ ảnh trong RAM. */
    suspend fun storeSyncCover(data: ByteArray, mime: String): String? = withContext(Dispatchers.IO) {
        covers.storeBytes(data, mime)
    }

    /**
     * Đọc-ghi trong cùng một transaction: đọc lại dòng mới nhất ngay trước khi ghi để không
     * đè mất thay đổi đồng thời (ví dụ người dùng đọc chương trong lúc quét nền đang chạy).
     */
    private suspend fun updateFresh(id: Long, compute: (CollectionItem) -> CollectionItem): CollectionItem? =
        db.withTransaction {
            val entity = dao.liveById(id) ?: return@withTransaction null
            val fresh = entity.toModel()
            val next = compute(fresh)
            if (next != fresh) dao.replace(next.toEntity())
            next
        }

    /** Dấu vết xoá được giữ 180 ngày rồi mới xoá vật lý, giống PC. */
    suspend fun purgeExpiredTombstones(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val cutoff = now - 180L * 24L * 60L * 60L * 1000L
        dao.purgeExpiredTombstones(cutoff)
    }

    /**
     * Ghi toàn bộ kết quả gộp trong một transaction. Giữ bìa/notified_latest/lỗi nguồn cục bộ
     * của dòng cũ; mục mới từ PC nhận notified_latest = latest để không báo dồn chương cũ.
     * Gộp lại với DB hiện tại ngay trong transaction để không đè mất sửa đổi vừa phát sinh.
     */
    suspend fun applySyncMerged(merged: List<SyncItem>, preparedCovers: Map<String, String?>): Int =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            var added = 0
            db.withTransaction {
                val all = dao.allIncludingDeleted().map { it.toModel() }
                val outcome = SyncMerge.mergeCollections(all.map { it.toSyncItem() }, merged, false)
                val bySyncId = all.associateBy { it.syncId }
                val address = settings.address()
                for (raw in outcome.items) {
                    // máy tính có thể còn ở tên miền cũ: đưa liên kết về địa chỉ máy này đang dùng
                    val item = raw.copy(sourceUrl = address.rebase(raw.sourceUrl), readUrl = address.rebase(raw.readUrl))
                    val old = outcome.localMatches[item.syncId]?.let { bySyncId[it] }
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
                            lastOk = item.latestAt,
                            total = item.total,
                            note = item.note,
                            muted = item.muted,
                            createdAt = item.createdAt,
                            updatedAt = item.updatedAt,
                            syncId = item.syncId,
                            progressRev = item.progressRev,
                            metaAt = item.metaAt,
                            deletedAt = item.deletedAt
                        ).cappingNotified()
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
                            lastOk = item.latestAt,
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

    /**
     * Người dùng đã đồng ý đổi địa chỉ: kiểm tra trang, đổi tên miền của mọi truyện NetTruyen (kể
     * cả dấu vết xoá) rồi xoá phiên cũ, vì cookie của tên miền cũ không được gửi sang nơi khác.
     * Không đổi meta_at: đổi tên miền không phải là người dùng sửa truyện.
     */
    suspend fun changeNettruyenAddress(input: String): AddressChange = withContext(Dispatchers.IO) {
        val wanted = nettruyenOrigin(input) ?: return@withContext AddressChange(false, error = "Địa chỉ không hợp lệ")
        val to = try {
            gateway.nettruyen.probe(wanted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val err = e.toSourceError()
            return@withContext AddressChange(
                false,
                error = if (err.reason == FailReasons.UNKNOWN) err.message
                else "Không vào được ${displayHost(wanted)}. Hãy bật WARP rồi thử lại."
            )
        }
        val address = settings.address()
        var count = 0
        db.withTransaction {
            for (item in dao.allIncludingDeleted().map { it.toModel() }) {
                val next = item.copy(
                    sourceUrl = address.rebase(item.sourceUrl, to),
                    readUrl = address.rebase(item.readUrl, to)
                )
                if (next == item) continue
                dao.replace(next.copy(checkError = null, checkReason = null, movedTo = null, failCount = 0).toEntity())
                if (item.deletedAt == null) count++
            }
        }
        val toKey = siteKey(to)
        if (siteKey(address.current) != toKey) secrets?.clearNettruyenCookie()
        val past = (address.past + listOfNotNull(siteKey(address.current))).filter { it != toKey }.toSet()
        settings.setNettruyenAddress(NettruyenAddress(to, past))
        AddressChange(true, count)
    }

    suspend fun importFromUri(resolver: ContentResolver, uri: Uri): ImportSummary {
        val raw = try {
            withContext(Dispatchers.IO) {
                resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("Không đọc được tệp đã chọn")
            }
        } catch (e: Exception) {
            return ImportSummary(false, 0, 0, 0, e.message ?: "Không đọc được tệp đã chọn")
        } catch (_: OutOfMemoryError) {
            return ImportSummary(false, 0, 0, 0, "File quá lớn so với bộ nhớ máy. Hãy tách nhỏ file rồi nhập lại.")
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
        } catch (_: OutOfMemoryError) {
            return ImportSummary(false, 0, 0, 0, "File quá lớn so với bộ nhớ máy. Hãy tách nhỏ file rồi nhập lại.")
        } catch (_: StackOverflowError) {
            return ImportSummary(false, 0, 0, 0, "File backup quá phức tạp, không đọc được.")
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
            val count = withContext(Dispatchers.IO) {
                val live = dao.live().map { it.toModel() }
                val payload = withContext(Dispatchers.Default) {
                    BackupExporter.export(live, System.currentTimeMillis(), covers::inlineCover)
                }
                resolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                    it.write(payload)
                } ?: throw IllegalStateException("Không ghi được tệp đã chọn")
                live.size
            }
            ExportSummary(true, count)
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
    suspend fun onReaderUrlChanged(id: Long, pageUrl: String): CollectionItem? =
        updateFresh(id) { fresh ->
            val update = readingUpdate(fresh, pageUrl) ?: return@updateFresh fresh
            fresh.copy(
                current = update.current,
                readUrl = update.readUrl,
                updatedAt = System.currentTimeMillis()
            )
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
            var otherNetworkFailure = false
            fun step() {
                done++
                onProgress(done, total)
            }

            val address = settings.address()
            var nettruyenMoved = false
            val (netItems, otherItems) = candidates.partition { it.adapter == "nettruyen" || address.owns(it.sourceUrl) }

            if (netItems.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val checkJob = currentCoroutineContext()[Job]
                val fetched = try {
                    val cookie = secrets?.loadNettruyenCookie()
                    gateway.nettruyen.fetchFollowed(cookie) { checkJob?.isActive != false }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val err = e.toSourceError()
                    if (err.reason == FailReasons.LOGIN) loginFailure = true
                    if (err.reason == FailReasons.MOVED) nettruyenMoved = true
                    if (err.reason in setOf(FailReasons.UNREACHABLE, FailReasons.TIMEOUT, FailReasons.BLOCKED, FailReasons.OFFLINE)) {
                        networkFailure = true
                    }
                    for (item in netItems) {
                        updateFresh(item.id) { it.withScanFailure(err.asHostFailure(), now) }
                        results += RefreshResult(item.id, item.latest, false, err.message, err.reason, err.movedTo)
                        step()
                    }
                    null
                }

                if (fetched != null) {
                    val comicsByUrl = fetched.associateBy { normalizeUrlKey(it.url) }
                    for (item in netItems) {
                        currentCoroutineContext().ensureActive()
                        val comic = comicsByUrl[normalizeUrlKey(address.rebase(item.sourceUrl))]
                        if (comic == null) {
                            val err = SourceError(FailReasons.NO_DATA, "Không tìm thấy chương nào")
                            updateFresh(item.id) { it.withScanFailure(err.asHostFailure(), now) }
                            results += RefreshResult(item.id, item.latest, false, err.message, err.reason)
                            step()
                            continue
                        }
                        val updated = updateFresh(item.id) { fresh ->
                            val patch = syncPatch(fresh, comic, null)
                            if (patch.isEmpty()) {
                                fresh.copy(
                                    lastChecked = now, lastOk = now, checkError = null,
                                    checkReason = null, movedTo = null, failCount = 0
                                )
                            } else {
                                fresh.applyingSyncPatch(patch, now)
                            }
                        }
                        val newLatest = updated?.latest ?: item.latest
                        results += RefreshResult(item.id, newLatest, newLatest > item.latest)
                        step()
                    }

                    // Chống trùng phải kể cả mục đã xoá mềm (tombstone), nếu không truyện đã xoá
                    // nhưng còn trong danh sách theo dõi sẽ bị thêm lại mỗi lần quét.
                    val allNow = dao.allIncludingDeleted().map { it.toModel() }
                    val urls = allNow.mapNotNull { normalizeUrlKey(address.rebase(it.sourceUrl)).takeIf { v -> v.isNotBlank() } }.toMutableSet()
                    val titles = allNow.filter { it.type == "comic" }.map { normalizeTitleKey(it.title) }.toMutableSet()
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
                    updateFresh(item.id) { it.withScanFailure(open, now) }
                    results += RefreshResult(item.id, item.latest, false, open.message, open.reason, open.movedTo)
                    step()
                    continue
                }
                try {
                    currentCoroutineContext().ensureActive()
                    val latest = gateway.series.scanSeriesLatest(source)
                    val updated = updateFresh(item.id) { fresh ->
                        fresh.withScanSuccess(maxOf(fresh.latest, latest), now)
                    }
                    breaker.recordSuccess(host)
                    val newLatest = updated?.latest ?: item.latest
                    results += RefreshResult(item.id, newLatest, newLatest > item.latest)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val err = e.toSourceError()
                    if (err.reason == FailReasons.LOGIN) loginFailure = true
                    if (err.reason in setOf(FailReasons.UNREACHABLE, FailReasons.TIMEOUT, FailReasons.BLOCKED, FailReasons.OFFLINE)) {
                        otherNetworkFailure = true
                    }
                    updateFresh(item.id) { it.withScanFailure(err.asHostFailure(), now) }
                    breaker.recordFailure(host, err)
                    results += RefreshResult(item.id, item.latest, false, err.message, err.reason, err.movedTo)
                }
                step()
            }

            // Một nguồn phụ hỏng không có nghĩa là mất mạng/WARP: chỉ tính khi không mục nào kiểm tra được.
            if (otherNetworkFailure && results.all { it.error != null }) networkFailure = true

            ScanOutcome(
                results = results,
                added = added,
                freshCount = results.count { it.changed },
                networkFailure = networkFailure,
                loginFailure = loginFailure,
                nettruyenMoved = nettruyenMoved
            )
        }

    /** Chỉ ghi notified_latest sau khi thông báo đã được đăng thành công. */
    suspend fun markNotified(plan: NotificationPlan): Int {
        if (plan.all.isEmpty()) return 0
        val targets = plan.all.associate { it.item.id to it.to }
        var count = 0
        db.withTransaction {
            for ((id, target) in targets) {
                val fresh = dao.liveById(id)?.toModel() ?: continue
                if (fresh.notifiedLatest == target) continue
                dao.replace(fresh.copy(notifiedLatest = target).toEntity())
                count++
            }
        }
        return count
    }

    /** Người dùng tự sửa số chương: chỉ khi hạ số chương mới tăng progress_rev để lần hạ đó thắng khi gộp. */
    suspend fun setProgress(id: Long, value: Double): CollectionItem? {
        if (!value.isFinite() || value < 0.0) return null
        return updateFresh(id) { entity ->
            if (entity.current == value) entity
            else entity.copy(
                current = value,
                progressRev = nextProgressRev(entity.progressRev, entity.current, value),
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    /**
     * Cập nhật tiến độ do đọc trong app. Chỉ tiến, không lùi; `meta_at` không đổi.
     * Không tăng progress_rev: khi gộp, bên đọc xa hơn thắng.
     */
    suspend fun advanceReading(id: Long, chapter: Double, readUrl: String): CollectionItem? =
        updateFresh(id) { entity ->
            if (!chapter.isFinite() || chapter <= 0.0) return@updateFresh entity
            val nextChapter = if (chapter >= entity.current) chapter else entity.current
            val nextUrl = if (chapter >= entity.current) readUrl else entity.readUrl
            if (nextChapter == entity.current && nextUrl == entity.readUrl) return@updateFresh entity
            entity.copy(
                current = nextChapter,
                readUrl = nextUrl,
                updatedAt = System.currentTimeMillis()
            )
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
    suspend fun deleteItem(id: Long): Boolean {
        val now = System.currentTimeMillis()
        return updateFresh(id) { it.copy(deletedAt = now, updatedAt = now) } != null
    }

    suspend fun markNotifiedLatest(id: Long, latest: Double): CollectionItem? =
        updateFresh(id) { entity ->
            val previous = entity.notifiedLatest
            if (previous != null && previous >= latest) entity else entity.copy(notifiedLatest = latest)
        }

    suspend fun updateCoverFromSource(id: Long, cover: String?): CollectionItem? {
        val stored = withContext(Dispatchers.IO) { covers.storeCover(cover) } ?: return liveItem(id)
        return updateFresh(id) { entity ->
            if (entity.coverUrl == stored) entity else entity.copy(coverUrl = stored, updatedAt = System.currentTimeMillis())
        }
    }

    private suspend fun mutateMetadata(
        id: Long,
        transform: (CollectionItem) -> CollectionItem
    ): CollectionItem? = updateFresh(id) { entity ->
        val transformed = transform(entity)
        if (transformed == entity) entity
        else transformed.copy(metaAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
    }
}
