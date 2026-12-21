package com.collection.tracker.ui

import android.webkit.CookieManager
import com.collection.tracker.core.source.NETTRUYEN_HOST
import com.collection.tracker.security.SecretStore

/** Đưa cookie đã giải mã từ Keystore vào CookieManager chỉ trong lúc dùng WebView. */
fun installStoredNetTruyenCookies(secrets: SecretStore) {
    val raw = secrets.loadNettruyenCookie() ?: return
    val manager = CookieManager.getInstance()
    raw.split(';').map { it.trim() }.filter { it.contains('=') }.forEach { pair ->
        manager.setCookie(NETTRUYEN_HOST, "$pair; Path=/; Secure")
    }
    manager.flush()
}

/** Không để WebView tự lưu cookie lâu dài; nguồn bền vững là SecretStore đã mã hoá AES-GCM. */
fun clearWebViewCookies() {
    val manager = CookieManager.getInstance()
    manager.removeAllCookies(null)
    manager.flush()
}
