package com.collection.tracker.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.progress.sameSite
import com.collection.tracker.core.progress.siteKey
import com.collection.tracker.core.source.AdBlockList
import com.collection.tracker.core.source.DEFAULT_USER_AGENT
import com.collection.tracker.core.source.hostOf
import com.collection.tracker.data.CollectionRepository
import com.collection.tracker.security.SecretStore
import org.json.JSONTokener

/** WebView con chỉ để báo hướng cuộn cho thanh điều khiển; không có cầu JavaScript. */
class ReaderWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : WebView(context, attrs) {
    var onScrollDirection: ((Int) -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        onScrollDirection?.invoke(t - oldt)
    }
}

/**
 * Trình đọc WebView toàn màn hình. Chặn popup, tên miền lạ không do người dùng chủ động,
 * tên miền quảng cáo và dừng tải nếu chứng chỉ lỗi. Không dùng addJavascriptInterface.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderScreen(
    item: CollectionItem,
    initialUrl: String,
    repository: CollectionRepository,
    secrets: SecretStore,
    onPageUrl: (String) -> Unit,
    onClose: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val positions = remember(context) { ReadingPositionStore(context.applicationContext) }
    val itemState = rememberUpdatedState(item)
    val pageUrlCallback = rememberUpdatedState(onPageUrl)
    val messageCallback = rememberUpdatedState(onMessage)
    val holder = remember { arrayOfNulls<ReaderWebView>(1) }
    var controlsVisible by rememberSaveable(item.id) { mutableStateOf(true) }
    var blockedUrl by rememberSaveable(item.id) { mutableStateOf<String?>(null) }
    var currentPageUrl by rememberSaveable(item.id) { mutableStateOf(initialUrl) }

    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { view ->
                runCatching { positions.save(view.url ?: currentPageUrl, view.scrollY) }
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

    fun navigateRelative(direction: String) {
        val view = holder[0] ?: return
        runCatching { positions.save(currentPageUrl, view.scrollY) }
        val selector = if (direction == "prev") {
            "#prev_chap, a[rel=\"prev\"], a.prev, .prev a, a[class*=\"prev\"]"
        } else {
            "#next_chap, a[rel=\"next\"], a.next, .next a, a[class*=\"next\"]"
        }
        val script = """
            (function(){
              var e=document.querySelector(${org.json.JSONObject.quote(selector)});
              if(!e||!e.href)return null;
              var raw=e.getAttribute('href')||'';
              if(raw==='#'||raw.endsWith('#')||e.href===location.href)return null;
              return e.href;
            })()
        """.trimIndent()
        view.evaluateJavascript(script) { raw ->
            val target = try {
                JSONTokener(raw ?: "null").nextValue() as? String
            } catch (_: Exception) {
                null
            }
            if (target.isNullOrBlank() || siteKey(target) == null || !sameSite(target, view.url.orEmpty())) {
                messageCallback.value(if (direction == "prev") "Chưa có chương trước đó" else "Chưa có chương tiếp theo")
            } else {
                view.loadUrl(target)
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0D0E11))) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                ReaderWebView(ctx).apply {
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
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.safeBrowsingEnabled = true
                    settings.userAgentString = DEFAULT_USER_AGENT
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    installStoredNetTruyenCookies(secrets)

                    onScrollDirection = { delta ->
                        if (delta > 8) controlsVisible = false
                        else if (delta < -8) controlsVisible = true
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: android.os.Message?
                        ): Boolean {
                            blockedUrl = currentPageUrl
                            return false
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val target = request?.url ?: return true
                            val scheme = target.scheme?.lowercase()
                            if (scheme != "http" && scheme != "https") return true
                            if (AdBlockList.isAdHost(target.host.orEmpty())) {
                                blockedUrl = target.toString()
                                return true
                            }
                            val allowedHost = hostOf(itemState.value.sourceUrl.orEmpty())
                            if (hostOf(target.toString()) != allowedHost && !request.hasGesture()) {
                                blockedUrl = target.toString()
                                return true
                            }
                            runCatching { positions.save(view?.url ?: currentPageUrl, view?.scrollY ?: 0) }
                            return false
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            if (url != null) {
                                if (url != currentPageUrl && view != null) {
                                    runCatching { positions.save(currentPageUrl, view.scrollY) }
                                }
                                currentPageUrl = url
                            }
                        }

                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            if (url != null) {
                                if (url != currentPageUrl && view != null) {
                                    runCatching { positions.save(currentPageUrl, view.scrollY) }
                                }
                                currentPageUrl = url
                                pageUrlCallback.value(url)
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            if (view != null && url != null) {
                                currentPageUrl = url
                                val y = runCatching { positions.get(url) }.getOrDefault(0)
                                view.post { if (y > 0) view.scrollTo(0, y) }
                                pageUrlCallback.value(url)
                            }
                        }

                        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: android.net.http.SslError?) {
                            handler?.cancel()
                            messageCallback.value("Không kết nối an toàn tới trang. Đã dừng tải.")
                        }
                    }
                    loadUrl(initialUrl)
                }
            }
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically { -it },
            exit = slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().statusBarsPadding(),
                color = Color(0xEE17191F)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Đóng") }
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
                color = Color(0xEE17191F)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { navigateRelative("prev") }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Chương trước", color = Color.White)
                    }
                    TextButton(onClick = { navigateRelative("next") }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Chương sau", color = Color.White)
                    }
                    TextButton(
                        onClick = { openExternalUrl(context, holder[0]?.url ?: currentPageUrl) { messageCallback.value(it) } },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Mở bằng Chrome", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        val blocked = blockedUrl
        if (blocked != null) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp, start = 14.dp, end = 14.dp),
                color = Color(0xF2282C36),
                shape = MaterialTheme.shapes.large,
                tonalElevation = 8.dp
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Đã chặn quảng cáo", color = Color.White, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { openExternalUrl(context, blocked) { messageCallback.value(it) }; blockedUrl = null },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Mở bằng Chrome") }
                    TextButton(
                        onClick = { blockedUrl = null },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Đóng", color = Color.White) }
                }
            }
        }
    }
}
