package com.collection.tracker.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.collection.tracker.CollectionApp
import com.collection.tracker.core.notify.ReminderPolicy
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Một công việc unique hẹn tới 12:00 kế tiếp; chạy xong hoặc lỗi đều tự hẹn lượt kế, không retry ngầm. */
object CheckScheduler {
    const val UNIQUE_NAME = "collection_daily_check"
    const val TAG = "collection_daily_check"

    fun scheduleNext(
        context: Context,
        now: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        hour: Int? = null,
        minute: Int? = null,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE
    ) {
        val settings = (context.applicationContext as? CollectionApp)?.settings?.settings?.value
        val selectedHour = hour ?: settings?.checkHour ?: 12
        val selectedMinute = minute ?: settings?.checkMinute ?: 0
        val delay = (ReminderPolicy.nextCheck(now, zone, selectedHour, selectedMinute) - now).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<CheckWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_NAME, policy, request)
    }
}
