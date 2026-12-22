package com.collection.tracker.data

import android.content.Context
import com.collection.tracker.core.source.NettruyenAddress
import com.collection.tracker.core.source.NettruyenAddressBook
import com.collection.tracker.core.source.nettruyenOrigin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val notificationsEnabled: Boolean = true,
    val checkHour: Int = 12,
    val checkMinute: Int = 0,
    val lastBackgroundCheckAt: Long? = null,
    val lastReminderAt: Long? = null,
    val lastReminderDay: String? = null,
    val lastSyncAt: Long? = null,
    val lastSyncCheckAt: Long? = null,
    val lastSyncMessage: String? = null,
    val nettruyen: NettruyenAddress = NettruyenAddress()
)

/** Cài đặt cục bộ, không đồng bộ sang PC. */
class SettingsStore(context: Context) : NettruyenAddressBook {
    private val prefs = context.applicationContext.getSharedPreferences("collection_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override fun address(): NettruyenAddress = _settings.value.nettruyen

    /** Ghi địa chỉ trang tự chuyển tới để hỏi người dùng; không đổi địa chỉ đang dùng. */
    @Synchronized
    override fun setDetected(origin: String?) {
        if (origin == address().detected) return
        prefs.edit().putString(KEY_NT_DETECTED, origin).apply()
        _settings.value = read()
    }

    /** Chỉ gọi sau khi người dùng đồng ý và liên kết các truyện đã được đổi. */
    @Synchronized
    fun setNettruyenAddress(next: NettruyenAddress) {
        prefs.edit()
            .putString(KEY_NT_HOST, next.current)
            .putString(KEY_NT_PAST, next.past.joinToString(","))
            .putString(KEY_NT_DETECTED, next.detected)
            .apply()
        _settings.value = read()
    }

    @Synchronized
    fun setNotifications(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFICATIONS, enabled).apply()
        _settings.value = read()
    }

    @Synchronized
    fun setCheckTime(hour: Int, minute: Int) {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        prefs.edit().putInt(KEY_CHECK_HOUR, safeHour).putInt(KEY_CHECK_MINUTE, safeMinute).apply()
        _settings.value = read()
    }

    @Synchronized
    fun setLastBackgroundCheckAt(stamp: Long?) {
        if (stamp == null) prefs.edit().remove(KEY_LAST_BACKGROUND_CHECK).apply()
        else prefs.edit().putLong(KEY_LAST_BACKGROUND_CHECK, stamp).apply()
        _settings.value = read()
    }

    @Synchronized
    fun markReminder(stamp: Long, localDay: String) {
        prefs.edit().putLong(KEY_LAST_REMINDER_AT, stamp).putString(KEY_LAST_REMINDER_DAY, localDay).apply()
        _settings.value = read()
    }

    @Synchronized
    fun clearReminderDay() {
        prefs.edit().remove(KEY_LAST_REMINDER_DAY).apply()
        _settings.value = read()
    }

    @Synchronized
    fun setSyncState(at: Long?, checkAt: Long?, message: String?) {
        val edit = prefs.edit()
        if (at == null) edit.remove(KEY_LAST_SYNC_AT) else edit.putLong(KEY_LAST_SYNC_AT, at)
        if (checkAt == null) edit.remove(KEY_LAST_SYNC_CHECK) else edit.putLong(KEY_LAST_SYNC_CHECK, checkAt)
        if (message == null) edit.remove(KEY_LAST_SYNC_MESSAGE) else edit.putString(KEY_LAST_SYNC_MESSAGE, message)
        edit.apply()
        _settings.value = read()
    }

    /** Ghi một lần thử đồng bộ: luôn cập nhật mốc thử, chỉ đổi "lần cuối" khi thành công. */
    @Synchronized
    fun updateSyncAttempt(attemptAt: Long, successAt: Long?, message: String?) {
        val edit = prefs.edit().putLong(KEY_LAST_SYNC_CHECK, attemptAt)
        if (successAt != null) edit.putLong(KEY_LAST_SYNC_AT, successAt)
        if (message == null) edit.remove(KEY_LAST_SYNC_MESSAGE) else edit.putString(KEY_LAST_SYNC_MESSAGE, message)
        edit.apply()
        _settings.value = read()
    }

    private fun read(): AppSettings {
        val all = prefs.all
        return AppSettings(
            notificationsEnabled = prefs.getBoolean(KEY_NOTIFICATIONS, true),
            checkHour = prefs.getInt(KEY_CHECK_HOUR, 12).coerceIn(0, 23),
            checkMinute = prefs.getInt(KEY_CHECK_MINUTE, 0).coerceIn(0, 59),
            lastBackgroundCheckAt = (all[KEY_LAST_BACKGROUND_CHECK] as? Long),
            lastReminderAt = (all[KEY_LAST_REMINDER_AT] as? Long),
            lastReminderDay = all[KEY_LAST_REMINDER_DAY] as? String,
            lastSyncAt = (all[KEY_LAST_SYNC_AT] as? Long),
            lastSyncCheckAt = (all[KEY_LAST_SYNC_CHECK] as? Long),
            lastSyncMessage = all[KEY_LAST_SYNC_MESSAGE] as? String,
            nettruyen = NettruyenAddress(
                current = nettruyenOrigin(all[KEY_NT_HOST] as? String) ?: NettruyenAddress().current,
                past = (all[KEY_NT_PAST] as? String).orEmpty().split(',').filter { it.isNotBlank() }.toSet(),
                detected = nettruyenOrigin(all[KEY_NT_DETECTED] as? String)
            )
        )
    }

    private companion object {
        const val KEY_NT_HOST = "nettruyen_host"
        const val KEY_NT_PAST = "nettruyen_past_hosts"
        const val KEY_NT_DETECTED = "nettruyen_moved_to"
        const val KEY_NOTIFICATIONS = "notifications_enabled"
        const val KEY_CHECK_HOUR = "check_hour"
        const val KEY_CHECK_MINUTE = "check_minute"
        const val KEY_LAST_BACKGROUND_CHECK = "last_background_check_at"
        const val KEY_LAST_REMINDER_AT = "last_reminder_at"
        const val KEY_LAST_REMINDER_DAY = "last_reminder_day"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_LAST_SYNC_CHECK = "last_sync_check_at"
        const val KEY_LAST_SYNC_MESSAGE = "last_sync_message"
    }
}
