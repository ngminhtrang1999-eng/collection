package com.collection.tracker.core.sync

/** Lời báo sau một lần thử đồng bộ. Tự chạy mà máy tính đang tắt thì im lặng; người dùng bấm thì phải báo. */
object SyncAttemptPolicy {
    const val UNREACHABLE =
        "Không tới được máy tính. Hãy mở app Collection trên máy tính, rồi cho hai máy dùng chung Wi-Fi " +
            "hoặc cùng bật Tailscale."

    fun message(failure: String?, unreachable: Boolean, manual: Boolean, previous: String?): String? = when {
        failure != null -> failure
        unreachable && manual -> UNREACHABLE
        // lần tự chạy không tới được máy tính không được xoá lời báo người dùng chưa kịp đọc
        unreachable -> previous
        else -> null
    }
}
