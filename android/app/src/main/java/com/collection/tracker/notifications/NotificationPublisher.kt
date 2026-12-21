package com.collection.tracker.notifications

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.collection.tracker.CollectionApp
import com.collection.tracker.MainActivity
import com.collection.tracker.R
import com.collection.tracker.core.notify.NotificationPlan
import com.collection.tracker.core.notify.ReminderMessage
import com.collection.tracker.core.notify.newChapterDetailLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Đăng thông báo Android: một nhóm chương mới, một kênh nhắc kiểm tra riêng. */
object NotificationPublisher {
    const val EXTRA_READER_ID = "com.collection.tracker.READER_ID"
    const val EXTRA_CHECK_NOW = "com.collection.tracker.CHECK_NOW"
    const val EXTRA_OPEN_FILTER = "com.collection.tracker.OPEN_FILTER"

    private const val TAG_NEW_ITEM = "collection_new_item"
    private const val TAG_NEW_SUMMARY = "collection_new_summary"
    private const val TAG_REMINDER = "collection_check_reminder"
    private const val GROUP_NEW = "com.collection.tracker.NEW_CHAPTERS"
    private const val REMINDER_ID = 1
    private const val TEST_ID = 2
    private const val SUMMARY_ID = 1

    @SuppressLint("MissingPermission")
    suspend fun postNewChapters(context: Context, plan: NotificationPlan): Boolean =
        withContext(Dispatchers.IO) {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return@withContext false
            if (!NotificationChannels.isEnabled(context, NotificationChannels.NEW_CHAPTERS)) return@withContext false
            if (plan.shown.isEmpty()) return@withContext false
            // Nhóm mới thay thế các thông báo chương mới cũ, không để tồn đọng nhiều nhóm.
            manager.cancelAll()
            for (candidate in plan.shown) {
                val item = candidate.item
                val line = newChapterDetailLine(candidate)
                val readerIntent = PendingIntent.getActivity(
                    context,
                    1000 + (item.id and 0x7FFFFFFF).toInt().mod(1_000_000),
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra(EXTRA_READER_ID, item.id)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val builder = NotificationCompat.Builder(context, NotificationChannels.NEW_CHAPTERS)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(item.title)
                    .setContentText(line)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(line))
                    .setAutoCancel(true)
                    .setGroup(GROUP_NEW)
                    .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setContentIntent(readerIntent)
                    .addAction(0, "Đọc tiếp", readerIntent)
                val cover = loadCoverBitmap(context, item.coverUrl)
                if (cover != null) builder.setLargeIcon(cover)
                manager.notify(TAG_NEW_ITEM, (item.id and 0x7FFFFFFF).toInt(), builder.build())
            }

            val summaryIntent = PendingIntent.getActivity(
                context,
                9002,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_OPEN_FILTER, "new")
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val summaryText = plan.summaryText ?: "Có chương mới"
            val summary = NotificationCompat.Builder(context, NotificationChannels.NEW_CHAPTERS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(if (plan.overflow) summaryText else "Chương mới")
                .setContentText(if (plan.overflow) "Chạm để xem các truyện có chương mới" else summaryText)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summaryText))
                .setAutoCancel(true)
                .setGroup(GROUP_NEW)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(summaryIntent)
                .build()
            manager.notify(TAG_NEW_SUMMARY, SUMMARY_ID, summary)
            true
        }

    @SuppressLint("MissingPermission")
    fun postReminder(context: Context, message: ReminderMessage): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (!NotificationChannels.isEnabled(context, NotificationChannels.CHECK_REMINDERS)) return false
        val checkIntent = PendingIntent.getActivity(
            context,
            9001,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_CHECK_NOW, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, NotificationChannels.CHECK_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(message.title)
            .setContentText(message.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(checkIntent)
            .addAction(0, "Kiểm tra", checkIntent)
            .build()
        manager.notify(TAG_REMINDER, REMINDER_ID, notification)
        return true
    }

    fun cancelReminder(context: Context) {
        NotificationManagerCompat.from(context).cancel(TAG_REMINDER, REMINDER_ID)
    }

    @SuppressLint("MissingPermission")
    fun postTest(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        if (!NotificationChannels.isEnabled(context, NotificationChannels.CHECK_REMINDERS)) return false
        val openIntent = PendingIntent.getActivity(
            context,
            9003,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, NotificationChannels.CHECK_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Thông báo thử")
            .setContentText("Collection đã được phép gửi thông báo trên điện thoại này.")
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        manager.notify(TAG_REMINDER, TEST_ID, notification)
        return true
    }

    private fun loadCoverBitmap(context: Context, coverUrl: String?): Bitmap? {
        if (coverUrl.isNullOrBlank()) return null
        return try {
            if (coverUrl.startsWith("file:")) {
                val path = Uri.parse(coverUrl).path ?: return null
                val file = File(path)
                if (!file.isFile) return null
                decodeFileSampled(file, 128, 192)
            } else if (coverUrl.startsWith("http://") || coverUrl.startsWith("https://")) {
                val app = context.applicationContext as CollectionApp
                val data = app.sourceGateway.http.downloadImage(coverUrl) ?: return null
                decodeBytesSampled(data.first, 128, 192)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun decodeFileSampled(file: File, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight) }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun decodeBytesSampled(bytes: ByteArray, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxWidth, maxHeight) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun sampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
        var sample = 1
        if (width <= 0 || height <= 0) return sample
        while (width / (sample * 2) >= maxWidth && height / (sample * 2) >= maxHeight) sample *= 2
        return sample
    }
}
