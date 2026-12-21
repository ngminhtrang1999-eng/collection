package com.collection.tracker

import android.os.Bundle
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
import com.collection.tracker.ui.MainScreen
import com.collection.tracker.ui.SettingsScreen
import com.collection.tracker.ui.XiaomiGuideScreen
import com.collection.tracker.ui.openExternalUrl
import com.collection.tracker.ui.theme.CollectionTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Destination { MAIN, SETTINGS, XIAOMI }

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
    val hostState = remember { SnackbarHostState() }
    var message by remember { mutableStateOf<String?>(null) }
    var destinationName by rememberSaveable { mutableStateOf(Destination.MAIN.name) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var cacheRefresh by remember { mutableLongStateOf(0L) }
    val destination = runCatching { Destination.valueOf(destinationName) }.getOrDefault(Destination.MAIN)
    val items by app.repository.observeItems().collectAsStateWithLifecycle(initialValue = null)
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val selectedItem = items?.firstOrNull { it.id == selectedId }
    val recentMessage = "Tính năng kiểm tra chương mới sẽ hoạt động khi nguồn truyện được thêm ở mốc M3."

    LaunchedEffect(message) {
        val current = message ?: return@LaunchedEffect
        hostState.showSnackbar(current)
        message = null
    }
    LaunchedEffect(destination, cacheRefresh) {
        if (destination == Destination.SETTINGS) {
            cacheBytes = withContext(Dispatchers.IO) { app.cacheManager.sizeBytes() }
        }
    }
    BackHandler(enabled = destination != Destination.MAIN || selectedId != null) {
        when {
            selectedId != null -> selectedId = null
            destination == Destination.XIAOMI -> destinationName = Destination.SETTINGS.name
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

    fun openReader(item: CollectionItem) {
        val link = item.readUrl ?: item.sourceUrl
        if (link == null) {
            message = "Truyện chưa có liên kết để đọc"
        } else if (!openExternalUrl(context, link) { message = it }) {
            message = "Truyện chưa có liên kết để đọc"
        }
    }

    Box(Modifier.fillMaxSize()) {
        when (destination) {
            Destination.MAIN -> MainScreen(
                items = items,
                isRefreshing = false,
                scanStatus = null,
                onRefresh = { message = recentMessage },
                onCheckNow = { message = recentMessage },
                onOpenSettings = { destinationName = Destination.SETTINGS.name },
                onRead = ::openReader,
                onDetail = { selectedId = it.id }
            )

            Destination.SETTINGS -> SettingsScreen(
                settings = settings,
                cacheBytes = cacheBytes,
                loggedInNetTruyen = false,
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
                onNetTruyenLogin = { message = "Đăng nhập NetTruyen sẽ có ở mốc M3." },
                onNetTruyenLogout = { message = "Đăng xuất NetTruyen sẽ có ở mốc M3." },
                onXiaomiGuide = { destinationName = Destination.XIAOMI.name },
                onSync = { message = "Đồng bộ trực tiếp sẽ có ở mốc M5." }
            )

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
    } else if (selectedId != null && items != null) {
        LaunchedEffect(selectedId, items) { selectedId = null }
    }
}
