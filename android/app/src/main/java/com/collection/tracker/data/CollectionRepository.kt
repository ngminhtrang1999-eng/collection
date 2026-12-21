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
}
