package com.collection.tracker.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.collection.tracker.core.progress.siteKey
import com.collection.tracker.core.progress.sameSite
import com.collection.tracker.core.source.AdBlockList
import com.collection.tracker.core.source.DEFAULT_USER_AGENT
import com.collection.tracker.core.source.NETTRUYEN_HOST
import com.collection.tracker.core.source.NETTRUYEN_LOGIN_PATH
import com.collection.tracker.core.source.hostOf
import com.collection.tracker.security.SecretStore

/**
 * Người dùng tự đăng nhập trên trang NetTruyen; app không đọc mật khẩu.
 * WebView chỉ tồn tại khi màn này mở và bị destroy ngay khi rời màn.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    secrets: SecretStore,
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
    onMessage: (String) -> Unit
) {
    val latestMessage by rememberUpdatedState(onMessage)
    val latestLoggedIn by rememberUpdatedState(onLoggedIn)
    val holder = remember { arrayOfNulls<WebView>(1) }
    val loginUrl = NETTRUYEN_HOST + NETTRUYEN_LOGIN_PATH

    fun saveLoginIfPresent() {
        val manager = CookieManager.getInstance()
        val cookie = manager.getCookie("$NETTRUYEN_HOST/").orEmpty().ifBlank { manager.getCookie(NETTRUYEN_HOST).orEmpty() }
        if (cookie.isBlank()) {
            latestMessage("Chưa thấy phiên đăng nhập. Hãy đăng nhập trên trang rồi bấm lại.")
        } else {
            secrets.saveNettruyenCookie(cookie)
            clearWebViewCookies()
            latestLoggedIn()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { view ->
                view.stopLoading()
                view.loadUrl("about:blank")
                view.removeAllViews()
                view.clearCache(true)
                view.destroy()
            }
            holder[0] = null
            clearWebViewCookies()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    holder[0] = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    @Suppress("DEPRECATION")
                    settings.allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    settings.allowUniversalAccessFromFileURLs = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.userAgentString = DEFAULT_USER_AGENT
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webChromeClient = object : WebChromeClient() {
                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: android.os.Message?
                        ): Boolean = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val target = request?.url?.toString() ?: return true
                            val scheme = request.url.scheme?.lowercase()
                            if (scheme != "http" && scheme != "https") return true
                            if (AdBlockList.isAdHost(request.url.host.orEmpty())) return true
                            val targetHost = hostOf(target)
                            if (targetHost != hostOf(NETTRUYEN_HOST) && !request.hasGesture()) return true
                            return false
                        }

                        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: android.net.http.SslError?) {
                            handler?.cancel()
                            latestMessage("Không kết nối an toàn tới trang. Đã dừng tải.")
                        }
                    }
                    loadUrl(loginUrl)
                }
            }
        )
        Surface(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Đóng") }
                Text(
                    text = "Đăng nhập NetTruyen",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                TextButton(
                    onClick = { saveLoginIfPresent() },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Đã đăng nhập xong") }
            }
        }
    }
}
