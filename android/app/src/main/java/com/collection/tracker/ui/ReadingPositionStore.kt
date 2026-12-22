package com.collection.tracker.ui

import android.content.Context

/** Lưu vị trí cuộn theo URL chương trong SharedPreferences nội bộ, không đồng bộ. */
class ReadingPositionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reader_positions", Context.MODE_PRIVATE)

    fun get(url: String): Int = prefs.getInt(url, 0).coerceAtLeast(0)

    fun save(url: String, y: Int, finished: Boolean) {
        if (url.isBlank()) return
        prefs.edit()
            .putInt(url, y.coerceAtLeast(0))
            .putBoolean(UNFINISHED + url, !finished)
            .apply()
    }

    /** Chương đã mở trong app nhưng chưa cuộn tới gần cuối. */
    fun isUnfinished(url: String): Boolean = prefs.getBoolean(UNFINISHED + url, false)

    private companion object {
        const val UNFINISHED = "unfinished:"
    }
}
