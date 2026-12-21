package com.collection.tracker.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Chỉ nhận đổi giờ/đổi múi giờ để tính lại 12:00; không phải receiver khởi động máy. */
class TimeChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_TIME_CHANGED || intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
            CheckScheduler.scheduleNext(context.applicationContext)
        }
    }
}
