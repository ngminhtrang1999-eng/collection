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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.collection.tracker.core.progress.siteKey
import com.collection.tracker.core.progress.sameSite
import com.collection.tracker.core.source.AdBlockList
import com.collection.tracker.core.source.DEFAULT_USER_AGENT
import com.collection.tracker.core.source.NETTRUYEN_LOGIN_PATH
import com.collection.tracker.core.source.hostOf
import com.collection.tracker.core.source.movedOrigin
import com.collection.tracker.security.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Người dùng tự đăng nhập trên trang NetTruyen; app không đọc mật khẩu.
 * WebView chỉ tồn tại khi màn này mở và bị destroy ngay khi rời màn.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    secrets: SecretStore,
    host: String,
    onMoved: (String) -> Unit,
    onBack: () -> Unit,
    onLoggedIn: () -> Unit,
    onMessage: (String) -> Unit
) {
    val latestMessage by rememberUpdatedState(onMessage)
    val latestMoved by rememberUpdatedState(onMoved)
    val latestLoggedIn by rememberUpdatedState(onLoggedIn)
    val holder = remember { arrayOfNulls<WebView>(1) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val loginUrl = host + NETTRUYEN_LOGIN_PATH

    fun saveLoginIfPresent() {
        val manager = CookieManager.getInstance()
        val cookie = manager.getCookie("$host/").orEmpty().ifBlank { manager.getCookie(host).orEmpty() }
        if (cookie.isBlank()) {
            latestMessage("Chưa thấy phiên đăng nhập. Hãy đăng nhập trên trang rồi bấm lại.")
            return
        }
        // Keystore + commit() là IO, không chạy trên main thread; báo lỗi nếu không lưu được.
        scope.launch {
            val saved = withContext(Dispatchers.IO) { secrets.saveNettruyenCookie(cookie) }
            if (saved) {
                clearWebViewCookies()
                latestLoggedIn()
            } else {
                latestMessage("Không lưu được đăng nhập vào kho bảo mật của máy. Hãy thử lại.")
            }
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

    // App vào nền khi màn đăng nhập mở: pause WebView để JS/timer trang không ngốn pin.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> holder[0]?.onPause()
                Lifecycle.Event.ON_RESUME -> holder[0]?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            // chừa chỗ cho thanh trên để không che đầu trang đăng nhập
            modifier = Modifier.fillMaxSize().padding(top = 56.dp),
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
                            // trang chuyển tên miền: quay ra hỏi đổi địa chỉ, không đăng nhập ở nơi chưa đồng ý
                            val moved = if (request.isRedirect) movedOrigin(loginUrl, target) else null
                            if (moved != null) {
                                latestMoved(moved)
                                return true
                            }
                            if (targetHost != hostOf(host) && !request.hasGesture()) return true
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
