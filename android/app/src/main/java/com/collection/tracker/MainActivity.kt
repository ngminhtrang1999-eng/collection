package com.collection.tracker

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.ui.DetailSheet
import com.collection.tracker.ui.LoginScreen
import com.collection.tracker.ui.MainScreen
import com.collection.tracker.ui.ReaderScreen
import com.collection.tracker.ui.SettingsScreen
import com.collection.tracker.ui.XiaomiGuideScreen
import com.collection.tracker.ui.theme.CollectionTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Destination { MAIN, SETTINGS, LOGIN, READER, XIAOMI }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as CollectionApp
        setContent {
            CollectionTheme { CollectionRoot(app) }
        }
    }
}

@Composable
private fun CollectionRoot(app: CollectionApp) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val hostState = remember { SnackbarHostState() }
    var message by remember { mutableStateOf<String?>(null) }
    var destinationName by rememberSaveable { mutableStateOf(Destination.MAIN.name) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var readerId by rememberSaveable { mutableStateOf<Long?>(null) }
    var readerUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var cacheRefresh by remember { mutableLongStateOf(0L) }
    var loggedInNetTruyen by remember { mutableStateOf(false) }
    var scanRunning by remember { mutableStateOf(false) }
    var scanStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var readerOpening by remember { mutableStateOf(false) }
    val destination = runCatching { Destination.valueOf(destinationName) }.getOrDefault(Destination.MAIN)
    val items by app.repository.observeItems().collectAsStateWithLifecycle(initialValue = null)
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val selectedItem = items?.firstOrNull { it.id == selectedId }
    val readerItem = items?.firstOrNull { it.id == readerId }

    fun closeReader() {
        readerId = null
        readerUrl = null
        destinationName = Destination.MAIN.name
    }

    LaunchedEffect(message) {
        val current = message ?: return@LaunchedEffect
        hostState.showSnackbar(current)
        message = null
    }
    LaunchedEffect(destination, cacheRefresh) {
        if (destination == Destination.SETTINGS) {
            cacheBytes = withContext(Dispatchers.IO) { app.cacheManager.sizeBytes() }
            loggedInNetTruyen = withContext(Dispatchers.IO) { app.secrets.loadNettruyenCookie() != null }
        }
    }
    LaunchedEffect(readerId, items) {
        val current = items
        if (readerId != null && current != null && current.none { it.id == readerId }) closeReader()
    }
    LaunchedEffect(selectedId, items) {
        val current = items
        if (selectedId != null && current != null && current.none { it.id == selectedId }) selectedId = null
    }
    BackHandler(enabled = destination != Destination.MAIN || selectedId != null) {
        when {
            selectedId != null -> selectedId = null
            destination == Destination.READER -> closeReader()
            destination == Destination.LOGIN || destination == Destination.XIAOMI ->
                destinationName = Destination.SETTINGS.name
            destination == Destination.SETTINGS -> destinationName = Destination.MAIN.name
        }
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = app.repository.importFromUri(resolver, uri)
                message = if (result.ok) {
                    "Đã nhập ${result.added} mục, bỏ qua ${result.skipped} mục trùng và ${result.invalid} mục lỗi"
                } else {
                    result.error ?: "Không nhập được bộ sưu tập"
                }
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = app.repository.exportToUri(resolver, uri)
                message = if (result.ok) "Đã xuất ${result.count} mục" else result.error ?: "Không xuất được bộ sưu tập"
            }
        }
    }

    fun runScan() {
        if (scanRunning) return
        scanRunning = true
        scanStatus = "Đang kiểm tra…"
        scope.launch {
            try {
                val outcome = app.repository.scanAll { done, total ->
                    mainHandler.post { scanStatus = "Đang kiểm tra $done/$total…" }
                }
                val fresh = outcome.freshCount
                val failed = outcome.results.count { it.error != null }
                val netFailure = outcome.results.any {
                    it.error != null && it.reason in setOf("unreachable", "timeout", "login", "blocked")
                }
                val text = when {
                    fresh > 0 -> "$fresh truyện có chương mới"
                    failed > 0 && netFailure -> "Chưa kiểm tra được chương mới. Hãy bật WARP rồi bấm Kiểm tra."
                    failed > 0 -> "Chưa kiểm tra được chương mới. Có $failed mục gặp lỗi nguồn."
                    else -> "Không có chương mới"
                } + if (outcome.added > 0) " · Đã thêm ${outcome.added} truyện theo dõi" else ""
                scanStatus = text
                message = text
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scanStatus = "Chưa kiểm tra được chương mới. Hãy thử lại."
                message = scanStatus
            } finally {
                scanRunning = false
            }
        }
    }

    fun openReader(item: CollectionItem) {
        if (readerOpening || scanRunning) return
        readerOpening = true
        scope.launch {
            try {
                val url = app.repository.openUrlFor(item)
                if (url == null) {
                    message = "Truyện chưa có liên kết để đọc"
                } else {
                    readerId = item.id
                    readerUrl = url
                    destinationName = Destination.READER.name
                }
            } finally {
                readerOpening = false
            }
        }
    }

    val visibleStatus = when {
        readerOpening -> "Đang mở chương…"
        scanRunning && scanStatus.isNullOrBlank() -> "Đang kiểm tra…"
        else -> scanStatus
    }

    Box(Modifier.fillMaxSize()) {
        when (destination) {
            Destination.MAIN -> MainScreen(
                items = items,
                isRefreshing = scanRunning,
                scanStatus = visibleStatus,
                onRefresh = { runScan() },
                onCheckNow = { runScan() },
                onOpenSettings = { destinationName = Destination.SETTINGS.name },
                onRead = { openReader(it) },
                onDetail = { selectedId = it.id }
            )

            Destination.SETTINGS -> SettingsScreen(
                settings = settings,
                cacheBytes = cacheBytes,
                loggedInNetTruyen = loggedInNetTruyen,
                onBack = { destinationName = Destination.MAIN.name },
                onNotifications = { app.settings.setNotifications(it) },
                onSetTime = { hour, minute ->
                    app.settings.setCheckTime(hour, minute)
                    message = "Đã đặt giờ kiểm tra lúc %02d:%02d".format(hour, minute)
                },
                onImport = { openLauncher.launch(arrayOf("application/json", "text/plain")) },
                onExport = { exportLauncher.launch("collection-backup.json") },
                onClearCache = {
                    scope.launch {
                        withContext(Dispatchers.IO) { app.cacheManager.clear() }
                        cacheRefresh = System.nanoTime()
                        message = "Đã xoá cache ảnh bìa"
                    }
                },
                onNetTruyenLogin = { destinationName = Destination.LOGIN.name },
                onNetTruyenLogout = {
                    scope.launch {
                        withContext(Dispatchers.IO) { app.secrets.clearNettruyenCookie() }
                        CookieManager.getInstance().removeAllCookies(null)
                        CookieManager.getInstance().flush()
                        loggedInNetTruyen = false
                        message = "Đã đăng xuất NetTruyen"
                    }
                },
                onXiaomiGuide = { destinationName = Destination.XIAOMI.name },
                onSync = { message = "Đồng bộ trực tiếp sẽ có ở mốc M5." }
            )

            Destination.LOGIN -> LoginScreen(
                secrets = app.secrets,
                onBack = { destinationName = Destination.SETTINGS.name },
                onLoggedIn = {
                    loggedInNetTruyen = true
                    destinationName = Destination.SETTINGS.name
                    message = "Đã lưu đăng nhập NetTruyen"
                },
                onMessage = { message = it }
            )

            Destination.READER -> {
                val url = readerUrl
                if (readerItem != null && url != null) {
                    ReaderScreen(
                        item = readerItem,
                        initialUrl = url,
                        repository = app.repository,
                        secrets = app.secrets,
                        onPageUrl = { pageUrl ->
                            readerUrl = pageUrl
                            scope.launch { app.repository.onReaderUrlChanged(readerItem.id, pageUrl) }
                        },
                        onClose = { closeReader() },
                        onMessage = { message = it }
                    )
                } else {
                    MainScreen(
                        items = items,
                        isRefreshing = false,
                        scanStatus = visibleStatus,
                        onRefresh = { runScan() },
                        onCheckNow = { runScan() },
                        onOpenSettings = { destinationName = Destination.SETTINGS.name },
                        onRead = { openReader(it) },
                        onDetail = { selectedId = it.id }
                    )
                }
            }

            Destination.XIAOMI -> XiaomiGuideScreen(onBack = { destinationName = Destination.SETTINGS.name })
        }
        SnackbarHost(
            hostState = hostState,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
        )
    }

    if (selectedItem != null) {
        DetailSheet(
            item = selectedItem,
            repository = app.repository,
            onDismiss = { selectedId = null },
            onMessage = { message = it }
        )
    }
}
