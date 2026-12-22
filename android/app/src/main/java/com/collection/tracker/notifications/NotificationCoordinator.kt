package com.collection.tracker.notifications

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.collection.tracker.CollectionApp
import com.collection.tracker.core.notify.NotificationPolicy
import com.collection.tracker.core.notify.ReminderPolicy
import com.collection.tracker.core.notify.ReminderState
import com.collection.tracker.work.CheckRunResult
import java.time.ZoneId

/** Quyết định sau một lượt kiểm tra: đăng nhóm chương mới, nhắc một lần/ngày, hoặc gỡ nhắc. */
object NotificationCoordinator {
    suspend fun afterCheck(context: Context, result: CheckRunResult, now: Long = System.currentTimeMillis()) {
        val app = context.applicationContext as CollectionApp
        val settings = app.settings.settings.value
        val foreground = AppForeground.isForeground
        val zone = ZoneId.systemDefault()
        val decision = ReminderPolicy.afterCheck(
            ReminderState(settings.lastReminderDay),
            !result.needsReminder,
            now,
            zone
        )
        if (decision.shouldCancel) NotificationPublisher.cancelReminder(context)

        val enabled = settings.notificationsEnabled &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!enabled || foreground) return

        if (NotificationChannels.isEnabled(context, NotificationChannels.NEW_CHAPTERS)) {
            val plan = NotificationPolicy.notificationsFor(app.repository.liveItems())
            if (plan.totalCount > 0) {
                if (NotificationPublisher.postNewChapters(context, plan)) {
                    app.repository.markNotified(plan)
                }
            }
        }

        if (result.needsReminder && decision.shouldNotify &&
            NotificationChannels.isEnabled(context, NotificationChannels.CHECK_REMINDERS)
        ) {
            val message = ReminderPolicy.messageFor(result.networkFailure, result.loginExpired, result.nettruyenMoved)
            if (NotificationPublisher.postReminder(context, message)) {
                app.settings.markReminder(now, ReminderPolicy.localDay(now, zone))
            }
        }
    }
}
