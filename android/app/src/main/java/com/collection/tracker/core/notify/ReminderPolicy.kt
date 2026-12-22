package com.collection.tracker.core.notify

import java.time.Instant
import java.time.ZoneId

data class ReminderState(val lastReminderDay: String? = null)

data class ReminderDecision(
    val state: ReminderState,
    val shouldNotify: Boolean,
    val shouldCancel: Boolean
)

data class ReminderMessage(val title: String, val text: String)

/** Luật lịch và nhắc kiểm tra; tất cả là hàm thuần để test trước/sau 12h và đổi múi giờ. */
object ReminderPolicy {
    const val OPEN_CHECK_INTERVAL_MS = 30L * 60L * 1000L

    fun nextNoon(nowMillis: Long, zone: ZoneId): Long {
        return nextCheck(nowMillis, zone, 12, 0)
    }

    /** Giờ kiểm tra do người dùng chọn (mặc định 12:00) tại địa phương, luôn sau thời điểm hiện tại. */
    fun nextCheck(nowMillis: Long, zone: ZoneId, hour: Int, minute: Int): Long {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val instant = Instant.ofEpochMilli(nowMillis)
        val date = instant.atZone(zone).toLocalDate()
        val today = date.atTime(safeHour, safeMinute).atZone(zone).toInstant().toEpochMilli()
        return if (today > nowMillis) {
            today
        } else {
            date.plusDays(1).atTime(safeHour, safeMinute).atZone(zone).toInstant().toEpochMilli()
        }
    }

    fun localDay(stamp: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(stamp).atZone(zone).toLocalDate().toString()

    fun shouldCheckOnOpen(
        lastCheckAt: Long?,
        now: Long,
        intervalMs: Long = OPEN_CHECK_INTERVAL_MS
    ): Boolean = lastCheckAt == null || now - lastCheckAt >= intervalMs

    fun afterCheck(state: ReminderState, succeeded: Boolean, now: Long, zone: ZoneId): ReminderDecision {
        if (succeeded) {
            return ReminderDecision(state, shouldNotify = false, shouldCancel = true)
        }
        val today = localDay(now, zone)
        return if (state.lastReminderDay == today) {
            ReminderDecision(state, shouldNotify = false, shouldCancel = false)
        } else {
            ReminderDecision(ReminderState(today), shouldNotify = true, shouldCancel = false)
        }
    }

    fun messageFor(networkFailure: Boolean, loginExpired: Boolean, moved: Boolean = false): ReminderMessage = when {
        moved -> ReminderMessage(
            "NetTruyen đã chuyển địa chỉ",
            "Mở ứng dụng rồi bấm Đổi địa chỉ để tiếp tục theo dõi truyện."
        )
        loginExpired -> ReminderMessage(
            "Cần đăng nhập lại NetTruyen",
            "Mở ứng dụng để đăng nhập lại rồi bấm Kiểm tra."
        )
        networkFailure -> ReminderMessage(
            "Chưa kiểm tra được chương mới",
            "Bật WARP rồi bấm Kiểm tra"
        )
        else -> ReminderMessage(
            "Chưa kiểm tra được chương mới",
            "Mở ứng dụng rồi bấm Kiểm tra"
        )
    }
}
