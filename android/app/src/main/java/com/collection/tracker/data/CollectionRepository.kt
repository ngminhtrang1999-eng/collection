package com.collection.tracker.data

import android.content.ContentResolver
import android.net.Uri
import androidx.room.withTransaction
import com.collection.tracker.core.data.BackupExporter
import com.collection.tracker.core.data.BackupFormatException
import com.collection.tracker.core.data.BackupParser
import com.collection.tracker.core.data.ImportPlanner
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.data.db.CollectionDatabase
import com.collection.tracker.data.db.toEntity
import com.collection.tracker.data.db.toModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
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

/** Cầu nối giữa logic thuần trong `core` và Room/tệp của Android. */
class CollectionRepository(
    private val db: CollectionDatabase,
    private val covers: CoverFiles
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
                val existing = dao.live().map { it.toModel() }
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
