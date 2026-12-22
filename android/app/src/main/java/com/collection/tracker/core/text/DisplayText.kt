package com.collection.tracker.core.text

import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.progress.siteKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun statusLabel(status: String): String = when (status) {
    ItemStatus.WATCHING -> "Đang xem"
    ItemStatus.PLAN -> "Dự định"
    ItemStatus.PAUSED -> "Tạm dừng"
    ItemStatus.COMPLETED -> "Hoàn thành"
    else -> "Đang xem"
}

fun isNetTruyen(url: String?): Boolean {
    val host = url?.let(::siteKey) ?: return false
    // tên miền hay đổi nhưng luôn mang tên trang; chỉ dùng để chọn câu gợi ý
    return host.contains("nettruyen")
}

/** Câu lỗi nguồn dễ hiểu cho người dùng; không bao giờ biến lỗi thành "không có chương mới". */
fun sourceErrorText(reason: String?, error: String?, sourceUrl: String?): String? {
    if (reason.isNullOrBlank() && error.isNullOrBlank()) return null
    val warpHint = "Không vào được NetTruyen. Hãy bật WARP rồi thử lại."
    return when (reason) {
        "offline", "unreachable", "timeout" -> if (isNetTruyen(sourceUrl)) warpHint else "Không kết nối được trang nguồn. Hãy thử lại sau."
        "blocked" -> if (isNetTruyen(sourceUrl)) "NetTruyen đang chặn truy cập. Hãy bật WARP rồi thử lại." else "Trang nguồn đang chặn truy cập. Hãy thử lại sau."
        "login" -> "Cần đăng nhập lại NetTruyen"
        "moved" -> if (isNetTruyen(sourceUrl)) "NetTruyen đã chuyển sang địa chỉ mới. Hãy bấm Đổi địa chỉ ở màn hình chính." else "Trang nguồn đã chuyển sang địa chỉ mới. Hãy cập nhật liên kết trong chi tiết."
        "gone" -> "Trang truyện không còn tồn tại."
        "no_data" -> "Không tìm thấy chương nào trên trang nguồn."
        "http" -> "Trang nguồn đang gặp lỗi. Hãy thử lại sau."
        else -> "Không kiểm tra được nguồn. Hãy thử lại sau."
    }
}

fun lastUpdatedText(lastChecked: Long?, updatedAt: Long?): String {
    val stamp = lastChecked ?: updatedAt ?: return "Chưa có lần cập nhật"
    val format = SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
    return "Cập nhật lần cuối: ${format.format(Date(stamp))}"
}

fun shortDateTime(stamp: Long?): String {
    if (stamp == null) return "Chưa kiểm tra"
    return SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.forLanguageTag("vi-VN")).format(Date(stamp))
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.forLanguageTag("vi-VN"), "%.1f KB", kb)
    return String.format(Locale.forLanguageTag("vi-VN"), "%.1f MB", kb / 1024.0)
}
