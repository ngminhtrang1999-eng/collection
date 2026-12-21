package com.collection.tracker.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.collection.tracker.core.progress.siteKey

/** Chỉ mở liên kết http/https bằng trình duyệt bên ngoài. */
fun openExternalUrl(context: Context, url: String?, onError: (String) -> Unit): Boolean {
    if (url.isNullOrBlank() || siteKey(url) == null) return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        onError("Không tìm thấy ứng dụng trình duyệt")
        false
    } catch (_: Exception) {
        onError("Không mở được liên kết")
        false
    }
}
