package com.collection.tracker.data

import android.content.Context
import com.collection.tracker.CollectionApp
import com.collection.tracker.core.sync.CommitResponse
import com.collection.tracker.core.sync.SyncAttemptPolicy
import com.collection.tracker.core.sync.SyncConnectOutcome
import com.collection.tracker.core.sync.SyncCrypto
import com.collection.tracker.core.sync.SyncItem
import com.collection.tracker.core.sync.SyncItemSanitizer
import com.collection.tracker.core.sync.SyncMerge
import com.collection.tracker.core.sync.SyncProtocolException
import com.collection.tracker.core.sync.SyncRemoteException
import com.collection.tracker.core.sync.SyncSession
import com.collection.tracker.core.sync.SyncTcpConnector
import com.collection.tracker.core.sync.PairingInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

sealed interface SyncAttemptOutcome {
    data class Success(val mergedCount: Int, val added: Int, val coverCount: Int) : SyncAttemptOutcome
    data object Skipped : SyncAttemptOutcome
    data object Declined : SyncAttemptOutcome
    data class Failure(val message: String) : SyncAttemptOutcome
}

private class SyncSkippedSignal : Exception()
private class SyncFailureSignal(override val message: String) : Exception(message)

/** Điện thoại là bên gọi PC; chỉ chạy khi mở app (≤1 lần/5 phút), bấm Đồng bộ ngay, rời màn đọc. */
object SyncManager {
    const val AUTO_SYNC_INTERVAL_MS = 5L * 60L * 1000L
    private val mutex = Mutex()

    suspend fun maybeAutoSync(
        context: Context,
        confirmDeletions: suspend (Int) -> Boolean
    ): SyncAttemptOutcome? {
        val app = context.applicationContext as CollectionApp
        val paired = withContext(Dispatchers.IO) { app.pairingStore.isPaired() }
        if (!paired) return null
        val last = app.settings.settings.value.lastSyncCheckAt
        if (last != null && System.currentTimeMillis() - last < AUTO_SYNC_INTERVAL_MS) return null
        return syncNow(context, manual = false, confirmDeletions)
    }

    suspend fun syncNow(
        context: Context,
        manual: Boolean,
        confirmDeletions: suspend (Int) -> Boolean
    ): SyncAttemptOutcome {
        val app = context.applicationContext as CollectionApp
        val pairing = app.pairingStore.load()
            ?: return SyncAttemptOutcome.Failure("Chưa ghép đôi với máy tính")
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val attemptAt = System.currentTimeMillis()
                val local = app.repository.syncItemsIncludingDeleted()
                val outcome = try {
                    performSync(app, pairing, local, confirmDeletions)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    SyncAttemptOutcome.Failure(friendlyError(e))
                }
                val successAt = if (outcome is SyncAttemptOutcome.Success) System.currentTimeMillis() else null
                val message = SyncAttemptPolicy.message(
                    failure = (outcome as? SyncAttemptOutcome.Failure)?.message,
                    unreachable = outcome is SyncAttemptOutcome.Skipped,
                    manual = manual,
                    previous = app.settings.settings.value.lastSyncMessage
                )
                app.settings.updateSyncAttempt(attemptAt, successAt, message)
                if (manual && outcome is SyncAttemptOutcome.Skipped && message != null) {
                    SyncAttemptOutcome.Failure(message)
                } else {
                    outcome
                }
            }
        }
    }

    private fun openSession(pairing: PairingInfo): SyncSession {
        return when (val result = SyncTcpConnector.connect(pairing)) {
            is SyncConnectOutcome.Connected -> result.session
            SyncConnectOutcome.Skipped -> throw SyncSkippedSignal()
            is SyncConnectOutcome.Failed -> throw SyncFailureSignal(result.message)
        }
    }

    private suspend fun performSync(
        app: CollectionApp,
        pairing: PairingInfo,
        localItems: List<SyncItem>,
        confirmDeletions: suspend (Int) -> Boolean
    ): SyncAttemptOutcome {
        // openSession phải nằm TRONG try: PC tắt trả Skipped, nếu ném ngoài try sẽ bị
        // catch chung biến thành Failure và hiện thông báo, trái luật "bỏ qua lặng lẽ".
        var session: SyncSession? = null
        try {
            var current = openSession(pairing)
            session = current
            val preview = current.preview(localItems)
            val phonePreview = SyncMerge.mergeCollections(localItems, preview.items, false)
            val largestSideDeletions = maxOf(preview.newDeletions, phonePreview.newDeletions)
            var confirmed = false
            if (largestSideDeletions > 10) {
                current.sendAbort()
                current.close()
                if (!confirmDeletions(largestSideDeletions)) return SyncAttemptOutcome.Declined
                confirmed = true
                current = openSession(pairing)
                session = current
            }

            while (true) {
                when (val reply = current.commit(localItems, confirmed)) {
                    is CommitResponse.Done -> {
                        val outcome = applyDone(app, current, localItems, reply.items)
                        current.sendBye()
                        return outcome
                    }
                    is CommitResponse.ConfirmRequired -> {
                        current.close()
                        if (confirmed) {
                            return SyncAttemptOutcome.Failure("Máy tính vẫn yêu cầu xác nhận xoá. Hãy thử lại.")
                        }
                        if (!confirmDeletions(reply.newDeletions)) return SyncAttemptOutcome.Declined
                        confirmed = true
                        current = openSession(pairing)
                        session = current
                    }
                }
            }
        } catch (e: SyncSkippedSignal) {
            return SyncAttemptOutcome.Skipped
        } catch (e: SyncFailureSignal) {
            return SyncAttemptOutcome.Failure(e.message)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return SyncAttemptOutcome.Failure(friendlyError(e))
        } finally {
            runCatching { session?.close() }
        }
    }

    private suspend fun applyDone(
        app: CollectionApp,
        session: SyncSession,
        localItems: List<SyncItem>,
        merged: List<SyncItem>
    ): SyncAttemptOutcome {
        try {
            backupLocalSyncState(app, localItems)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return SyncAttemptOutcome.Failure("Không tạo được bản sao lưu trước khi gộp. Dữ liệu chưa bị thay đổi.")
        }

        val existingCoverIds = app.repository.liveItems()
            .filter { !it.coverUrl.isNullOrBlank() }
            .map { it.syncId }
            .toSet()
        // Ghi từng ảnh ra đĩa ngay, chỉ giữ đường dẫn trong RAM thay vì toàn bộ bytes.
        val covers = HashMap<String, String?>()
        for (item in merged) {
            currentCoroutineContext().ensureActive()
            if (item.deletedAt != null || item.syncId in existingCoverIds) continue
            try {
                val cover = session.requestCover(item.syncId) ?: continue
                val path = app.repository.storeSyncCover(cover.data, cover.mime)
                if (path != null) covers[item.syncId] = path
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Bìa là phần phụ: mất kết nối khi xin bìa không được làm mất kết quả gộp đã nhận.
                break
            }
        }

        return try {
            val added = app.repository.applySyncMerged(merged, covers)
            SyncAttemptOutcome.Success(merged.size, added, covers.size)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SyncAttemptOutcome.Failure("Không ghi được kết quả đồng bộ. Dữ liệu cũ trên điện thoại vẫn được giữ nguyên.")
        }
    }

    private fun backupLocalSyncState(app: CollectionApp, localItems: List<SyncItem>) {
        val dir = File(app.filesDir, "sync-backups")
        if (!dir.exists() && !dir.mkdirs()) throw IOException("không tạo được thư mục sao lưu")
        val name = "sync-${System.currentTimeMillis()}.json"
        val target = File(dir, name)
        val tmp = File(dir, "$name.tmp")
        val json = Json { encodeDefaults = true; prettyPrint = true }
        val payload = buildJsonObject {
            put("version", 1)
            put("created_at", System.currentTimeMillis())
            put("items", JsonArray(localItems.map { json.encodeToJsonElement(SyncItem.serializer(), it) }))
        }
        try {
            tmp.writeText(json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), payload))
            if (!tmp.renameTo(target)) {
                tmp.delete()
                throw IOException("không đổi được tên bản sao lưu")
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun friendlyError(error: Exception): String = when (error) {
        is SyncRemoteException -> error.message
        is SyncProtocolException -> when (error.code) {
            "auth_failed" -> "Máy tính từ chối khoá ghép đôi. Hãy huỷ ghép đôi và quét mã mới."
            "frame_too_large" -> "Dữ liệu đồng bộ vượt quá giới hạn 8 MB."
            else -> "Phản hồi đồng bộ không hợp lệ. Dữ liệu chưa bị thay đổi."
        }
        is SocketTimeoutException -> "Máy tính không phản hồi trong 10 giây. Hãy thử lại."
        is EOFException -> "Máy tính đóng kết nối giữa chừng. Dữ liệu trên điện thoại chưa bị thay đổi."
        is IOException -> "Mất kết nối với máy tính. Dữ liệu trên điện thoại chưa bị thay đổi."
        else -> "Không đồng bộ được với máy tính. Hãy thử lại."
    }
}
