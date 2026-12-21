package com.collection.tracker.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {
    const val NEW_CHAPTERS = "new_chapters"
    const val CHECK_REMINDERS = "check_reminders"

    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val new = NotificationChannel(
            NEW_CHAPTERS,
            "Chương mới",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Thông báo các truyện đang xem hoặc dự định có chương mới"
        }
        val reminder = NotificationChannel(
            CHECK_REMINDERS,
            "Nhắc kiểm tra",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Nhắc bật WARP hoặc đăng nhập lại khi chưa kiểm tra được chương mới"
        }
        manager.createNotificationChannels(listOf(new, reminder))
    }

    fun isEnabled(context: Context, id: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(id) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }
}
