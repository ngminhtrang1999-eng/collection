package com.collection.tracker.work

import android.content.Context
import com.collection.tracker.CollectionApp
import com.collection.tracker.data.ScanOutcome
import com.collection.tracker.notifications.NotificationCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class CheckRunResult(
    val outcome: ScanOutcome?,
    val timedOut: Boolean = false,
    val unexpectedError: Boolean = false
) {
    val allClean: Boolean
        get() = outcome != null && !timedOut && !unexpectedError && outcome.results.all { it.error == null }
    val networkFailure: Boolean
        get() = timedOut || unexpectedError || outcome?.networkFailure == true
    val loginExpired: Boolean
        get() = outcome?.loginFailure == true
}

/** Mọi lối kiểm tra (thủ công, mở app, WorkManager) đi qua cùng thời hạn 60 giây và bộ đếm. */
object CheckCoordinator {
    const val DEADLINE_MS = 60_000L
    private val mutex = Mutex()

    suspend fun run(context: Context, onProgress: (Int, Int) -> Unit = { _, _ -> }): CheckRunResult {
        val app = context.applicationContext as CollectionApp
        return mutex.withLock {
            var outcome: ScanOutcome? = null
            var timedOut = false
            var unexpected = false
            coroutineScope {
                // withTimeout không tự ngắt lời gọi OkHttp đồng bộ; watchdog huỷ call đang chạy.
                val watchdog = launch(Dispatchers.Default) {
                    delay(DEADLINE_MS)
                    app.sourceGateway.cancelActiveCalls()
                }
                try {
                    outcome = withTimeout(DEADLINE_MS) {
                        app.repository.scanAll { done, total -> onProgress(done, total) }
                    }
                } catch (_: TimeoutCancellationException) {
                    timedOut = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unexpected = true
                } finally {
                    watchdog.cancel()
                }
            }
            val now = System.currentTimeMillis()
            app.settings.setLastBackgroundCheckAt(now)
            val result = CheckRunResult(outcome, timedOut, unexpected)
            try {
                NotificationCoordinator.afterCheck(context, result, now)
            } catch (_: Exception) {
                // Lỗi hệ thống thông báo không được phá kết quả kiểm tra đã ghi vào DB.
            }
            result
        }
    }
}
