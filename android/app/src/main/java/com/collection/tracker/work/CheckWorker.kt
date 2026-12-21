package com.collection.tracker.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Chạy một lượt có hạn 60 giây; luôn Result.success để WorkManager không tự thử lại. */
class CheckWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        try {
            CheckCoordinator.run(applicationContext)
        } finally {
            try {
                CheckScheduler.scheduleNext(applicationContext)
            } catch (_: Exception) {
                // Không để lỗi hẹn lần sau biến thành yêu cầu WorkManager retry ngầm.
            }
        }
        return Result.success()
    }
}
