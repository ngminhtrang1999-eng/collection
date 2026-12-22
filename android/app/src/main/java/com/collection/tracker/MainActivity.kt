package com.collection.tracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.ExistingWorkPolicy
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.source.resumeUrl
import com.collection.tracker.ui.ReadingPositionStore
import com.collection.tracker.core.notify.ReminderPolicy
import com.collection.tracker.core.sync.PairingFormatException
import com.collection.tracker.data.SyncAttemptOutcome
import com.collection.tracker.data.SyncManager
import com.collection.tracker.notifications.NotificationPublisher
import com.collection.tracker.ui.DetailSheet
import com.collection.tracker.ui.LoginScreen
import com.collection.tracker.ui.MainScreen
import com.collection.tracker.ui.ReaderScreen
import com.collection.tracker.ui.SettingsScreen
import com.collection.tracker.ui.XiaomiGuideScreen
import com.collection.tracker.ui.isWarpInstalled
import com.collection.tracker.ui.openWarpApp
import com.collection.tracker.ui.openXiaomiAutoStart
import com.collection.tracker.ui.openXiaomiBattery
import com.collection.tracker.ui.theme.CollectionTheme
import com.collection.tracker.work.CheckCoordinator
import com.collection.tracker.work.CheckScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Destination { MAIN, SETTINGS, LOGIN, READER, XIAOMI }

private data class AppNavigation(
    val readerId: Long? = null,
    val openNewFilter: Boolean = false,
    val checkNow: Boolean = false
)

private fun parseNavigation(intent: Intent?): AppNavigation? {
    if (intent == null) return null
    val readerId = if (intent.hasExtra(NotificationPublisher.EXTRA_READER_ID)) {
        intent.getLongExtra(NotificationPublisher.EXTRA_READER_ID, -1L).takeIf { it >= 0 }
    } else null
    val newFilter = intent.getStringExtra(NotificationPublisher.EXTRA_OPEN_FILTER) == "new"
    val checkNow = intent.getBooleanExtra(NotificationPublisher.EXTRA_CHECK_NOW, false)
    return if (readerId == null && !newFilter && !checkNow) null else AppNavigation(readerId, newFilter, checkNow)
}

class MainActivity : ComponentActivity() {
    private val navigation = mutableStateOf<AppNavigation?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 15+ luôn vẽ tràn viền; khai báo rõ để mọi máy giống nhau và biểu tượng hệ thống màu sáng.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        // Chỉ tiêu thụ intent điều hướng khi tạo mới. Quay màn hình (savedInstanceState != null)
        // không được mở lại trình đọc đã Đóng hay chạy lại lượt kiểm tra từ intent thông báo cũ.
        if (savedInstanceState == null) {
            navigation.value = parseNavigation(intent)
            consumeNavigationExtras(intent)
        }
        // Mở app dùng KEEP để không huỷ lượt Worker 12:00 đang chạy; chỉ REPLACE khi đổi giờ/múi giờ.
        CheckScheduler.scheduleNext(this, policy = ExistingWorkPolicy.KEEP)
        val app = application as CollectionApp
        setContent {
            CollectionTheme {
                CollectionRoot(
                    app = app,
                    navigationRequest = navigation.value,
                    onNavigationConsumed = { navigation.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        navigation.value = parseNavigation(intent)
        consumeNavigationExtras(intent)
    }

    private fun consumeNavigationExtras(intent: Intent?) {
        intent?.removeExtra(NotificationPublisher.EXTRA_READER_ID)
        intent?.removeExtra(NotificationPublisher.EXTRA_OPEN_FILTER)
        intent?.removeExtra(NotificationPublisher.EXTRA_CHECK_NOW)
    }
}

@Composable
private fun CollectionRoot(
    app: CollectionApp,
    navigationRequest: AppNavigation?,
    onNavigationConsumed: () -> Unit
) {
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
    var requestedFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var cacheBytes by remember { mutableLongStateOf(0L) }
    var cacheRefresh by remember { mutableLongStateOf(0L) }
    var loggedInNetTruyen by remember { mutableStateOf(false) }
    var scanRunning by remember { mutableStateOf(false) }
    var scanStatus by rememberSaveable { mutableStateOf<String?>(null) }
    // tiến trình đang chạy thì không lưu lại: màn hình tạo lại là lượt kiểm tra đã dừng
    var scanProgress by remember { mutableStateOf<String?>(null) }
    var lastScanFailed by rememberSaveable { mutableStateOf(false) }
    var readerOpening by remember { mutableStateOf(false) }
    var paired by remember { mutableStateOf(false) }
    var syncRunning by remember { mutableStateOf(false) }
    var syncAfterReader by remember { mutableStateOf(false) }
    var syncConfirmRequest by remember {
        mutableStateOf<Pair<Int, CompletableDeferred<Boolean>>?>(null)
    }
    var showNotificationRationale by rememberSaveable { mutableStateOf(false) }
    var hasNotificationPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var warpInstalled by remember { mutableStateOf(isWarpInstalled(context)) }
    val destination = runCatching { Destination.valueOf(destinationName) }.getOrDefault(Destination.MAIN)
    val itemsFlow = remember { app.repository.observeItems() }
    val items by itemsFlow.collectAsStateWithLifecycle(initialValue = null)
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val selectedItem = items?.firstOrNull { it.id == selectedId }
    val readerItem = items?.firstOrNull { it.id == readerId }

    var hiddenMove by rememberSaveable { mutableStateOf<String?>(null) }
    var changingAddress by remember { mutableStateOf(false) }
    val ntMove = remember(items, settings.nettruyen) { items?.let { settings.nettruyen.proposal(it) } }
        ?.takeIf { it.to != hiddenMove }

    suspend fun changeAddress(input: String): Boolean {
        if (changingAddress) return false
        if (scanRunning || syncRunning) {
            message = "Đang có thao tác khác. Hãy thử lại sau ít giây."
            return false
        }
        changingAddress = true
        try {
            val result = app.repository.changeNettruyenAddress(input)
            message = if (result.ok) "Đã đổi địa chỉ của ${result.count} truyện" else result.error
            if (result.ok) {
                loggedInNetTruyen = withContext(Dispatchers.IO) { app.secrets.loadNettruyenCookie() != null }
                lastScanFailed = false
                scanStatus = if (loggedInNetTruyen) null else "Đã đổi địa chỉ. Hãy đăng nhập lại NetTruyen trong Cài đặt."
            }
            return result.ok
        } finally {
            changingAddress = false
        }
    }

    fun acceptMove(to: String) {
        scope.launch {
            if (!changeAddress(to)) return@launch
            if (!loggedInNetTruyen) destinationName = Destination.LOGIN.name
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        showNotificationRationale = false
        message = if (granted) "Đã bật quyền thông báo" else "Quyền thông báo bị từ chối. Ứng dụng vẫn dùng bình thường."
    }

    fun closeReader() {
        readerId = null
        readerUrl = null
        destinationName = Destination.MAIN.name
        syncAfterReader = true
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
            paired = withContext(Dispatchers.IO) { app.pairingStore.isPaired() }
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
        if (scanRunning || syncRunning) return
        scanRunning = true
        scanStatus = null
        scanProgress = "Đang kiểm tra…"
        scope.launch {
            try {
                val result = CheckCoordinator.run(context) { done, total ->
                    mainHandler.post {
                        scanProgress = if (total > 0) "Đang kiểm tra $done/$total…" else "Đang kiểm tra…"
                    }
                }
                lastScanFailed = !result.allClean
                val outcome = result.outcome
                val fresh = outcome?.freshCount ?: 0
                val failed = outcome?.results?.count { it.error != null } ?: 0
                val added = outcome?.added ?: 0
                val text = when {
                    result.timedOut -> "Chưa kiểm tra được chương mới. Đã hết thời gian 60 giây. Hãy thử lại."
                    outcome == null -> "Chưa kiểm tra được chương mới. Hãy thử lại."
                    result.nettruyenMoved -> "NetTruyen đã chuyển địa chỉ. Hãy bấm Đổi địa chỉ."
                    result.loginExpired -> "Cần đăng nhập lại NetTruyen"
                    fresh > 0 -> "$fresh truyện có chương mới"
                    failed > 0 && result.networkFailure ->
                        "Chưa kiểm tra được chương mới. Hãy bật WARP rồi bấm Kiểm tra."
                    failed > 0 -> "Chưa kiểm tra được chương mới. Có $failed mục gặp lỗi nguồn."
                    else -> "Không có chương mới"
                } + if (added > 0) " · Đã thêm $added truyện theo dõi" else ""
                scanStatus = text
                message = text
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                lastScanFailed = true
                scanStatus = "Chưa kiểm tra được chương mới. Hãy thử lại."
                message = scanStatus
            } finally {
                scanRunning = false
            }
        }
    }

    fun maybeAutoCheck() {
        if (scanRunning || syncRunning) return
        val last = app.settings.settings.value.lastBackgroundCheckAt
        if (ReminderPolicy.shouldCheckOnOpen(last, System.currentTimeMillis())) runScan()
    }

    fun openReader(item: CollectionItem) {
        if (readerOpening) return
        readerOpening = true
        scope.launch {
            try {
                val positions = ReadingPositionStore(context)
                val url = resumeUrl(item, positions::isUnfinished) ?: app.repository.openUrlFor(item)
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

    suspend fun askSyncConfirm(count: Int): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) { syncConfirmRequest = count to deferred }
        return deferred.await()
    }

    fun triggerSync(manual: Boolean, auto: Boolean = false) {
        if (syncRunning || scanRunning) {
            if (manual) message = "Đang có thao tác khác. Hãy thử đồng bộ lại sau."
            return
        }
        syncRunning = true
        scope.launch {
            try {
                // Kiểm tra ghép đôi trên IO (Keystore), không chặn main thread.
                val isPaired = withContext(Dispatchers.IO) { app.pairingStore.isPaired() }
                if (!isPaired) {
                    paired = false
                    if (manual) message = "Chưa ghép đôi. Hãy quét mã QR trên máy tính hoặc nhập mã chữ."
                    return@launch
                }
                val outcome = if (auto) {
                    SyncManager.maybeAutoSync(context) { count -> askSyncConfirm(count) }
                } else {
                    SyncManager.syncNow(context, manual) { count -> askSyncConfirm(count) }
                }
                when (outcome) {
                    null -> Unit
                    is SyncAttemptOutcome.Success -> {
                        paired = true
                        if (manual) message = "Đã đồng bộ với máy tính"
                    }
                    SyncAttemptOutcome.Skipped -> Unit
                    SyncAttemptOutcome.Declined -> Unit
                    is SyncAttemptOutcome.Failure -> {
                        paired = withContext(Dispatchers.IO) { app.pairingStore.isPaired() }
                        message = outcome.message
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) message = "Không đồng bộ được với máy tính"
            } finally {
                syncRunning = false
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationPermission = Build.VERSION.SDK_INT < 33 ||
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                warpInstalled = isWarpInstalled(context)
                scope.launch { paired = withContext(Dispatchers.IO) { app.pairingStore.isPaired() } }
                // Chỉ tự kiểm tra/đồng bộ khi ở màn chính, không chạy giữa lúc đang đọc.
                if (destination == Destination.MAIN) {
                    maybeAutoCheck()
                    triggerSync(manual = false, auto = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(items) {
        if (items != null && destination == Destination.MAIN) {
            maybeAutoCheck()
            triggerSync(manual = false, auto = true)
        }
    }
    LaunchedEffect(scanRunning) {
        if (!scanRunning && items != null && destination == Destination.MAIN) triggerSync(manual = false, auto = true)
    }
    LaunchedEffect(syncRunning) {
        if (!syncRunning && items != null && destination == Destination.MAIN) maybeAutoCheck()
    }
    LaunchedEffect(syncAfterReader) {
        if (syncAfterReader) {
            syncAfterReader = false
            triggerSync(manual = false, auto = false)
        }
    }
    LaunchedEffect(navigationRequest, items) {
        val request = navigationRequest ?: return@LaunchedEffect
        if (request.readerId != null && items == null) return@LaunchedEffect
        if (request.checkNow) runScan()
        if (request.openNewFilter) requestedFilter = "NEW"
        val targetId = request.readerId
        if (targetId != null) {
            val target = items?.firstOrNull { it.id == targetId }
            if (target != null) openReader(target)
        }
        onNavigationConsumed()
    }

    val visibleStatus = when {
        readerOpening -> "Đang mở chương…"
        scanRunning -> scanProgress
        else -> scanStatus
    }
    val showRetry = lastScanFailed && !scanRunning
    val openWarp = {
        if (!openWarpApp(context)) message = "Không tìm thấy ứng dụng WARP trên máy"
    }

    // Surface đặt màu chữ mặc định sáng cho mọi màn; trình đọc tự xử lý vùng thanh hệ thống.
    val reading = destination == Destination.READER && readerItem != null && readerUrl != null
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
    Box(if (reading) Modifier.fillMaxSize() else Modifier.fillMaxSize().safeDrawingPadding()) {
        when (destination) {
            Destination.MAIN -> MainScreen(
                items = items,
                isRefreshing = scanRunning,
                scanStatus = visibleStatus,
                onRefresh = { runScan() },
                onCheckNow = { runScan() },
                onOpenSettings = { destinationName = Destination.SETTINGS.name },
                onRead = { openReader(it) },
                onDetail = { selectedId = it.id },
                requestedFilter = requestedFilter,
                onFilterRequestHandled = { requestedFilter = null },
                showFailureActions = showRetry,
                canOpenWarp = warpInstalled,
                onOpenWarp = openWarp,
                onRetry = { runScan() },
                move = ntMove,
                changingAddress = changingAddress,
                onAcceptMove = { ntMove?.let { acceptMove(it.to) } },
                onMoveLater = { hiddenMove = ntMove?.to }
            )

            Destination.SETTINGS -> SettingsScreen(
                settings = settings,
                cacheBytes = cacheBytes,
                loggedInNetTruyen = loggedInNetTruyen,
                hasNotificationPermission = hasNotificationPermission,
                onRequestNotificationPermission = { showNotificationRationale = true },
                onBack = { destinationName = Destination.MAIN.name },
                onNotifications = { app.settings.setNotifications(it) },
                onSetTime = { hour, minute ->
                    app.settings.setCheckTime(hour, minute)
                    CheckScheduler.scheduleNext(context)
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
                onNetTruyenAddress = { input -> scope.launch { changeAddress(input) } },
                onXiaomiGuide = { destinationName = Destination.XIAOMI.name },
                paired = paired,
                syncRunning = syncRunning,
                onSync = { triggerSync(manual = true) },
                onPairingRaw = { raw ->
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { app.pairingStore.save(raw) }
                            paired = true
                            message = "Đã ghép đôi. Hãy bấm Đồng bộ ngay để lấy truyện về."
                        } catch (e: PairingFormatException) {
                            message = e.message ?: "Mã ghép đôi không hợp lệ"
                        } catch (_: Exception) {
                            message = "Không lưu được mã ghép đôi vào kho bảo mật của máy"
                        }
                    }
                },
                onUnpair = {
                    app.pairingStore.clear()
                    paired = false
                    message = "Đã xoá ghép đôi trên điện thoại"
                },
                onMessage = { message = it }
            )

            Destination.LOGIN -> LoginScreen(
                secrets = app.secrets,
                host = settings.nettruyen.current,
                onMoved = { origin ->
                    app.settings.setDetected(origin)
                    hiddenMove = null
                    destinationName = Destination.MAIN.name
                    message = "NetTruyen đã chuyển địa chỉ. Hãy bấm Đổi địa chỉ rồi đăng nhập."
                },
                onBack = { destinationName = Destination.SETTINGS.name },
                onLoggedIn = {
                    loggedInNetTruyen = true
                    // Có cookie chưa chắc đã đăng nhập: kiểm tra ngay để báo đúng thành công hay chưa.
                    destinationName = Destination.MAIN.name
                    runScan()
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
                        address = settings.nettruyen,
                        onMoved = { app.settings.setDetected(it) },
                        onAcceptMove = { changeAddress(it) },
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
                        isRefreshing = scanRunning,
                        scanStatus = visibleStatus,
                        onRefresh = { runScan() },
                        onCheckNow = { runScan() },
                        onOpenSettings = { destinationName = Destination.SETTINGS.name },
                        onRead = { openReader(it) },
                        onDetail = { selectedId = it.id },
                        requestedFilter = requestedFilter,
                        onFilterRequestHandled = { requestedFilter = null },
                        showFailureActions = showRetry,
                        canOpenWarp = warpInstalled,
                        onOpenWarp = openWarp,
                        onRetry = { runScan() },
                        move = ntMove,
                        changingAddress = changingAddress,
                        onAcceptMove = { ntMove?.let { acceptMove(it.to) } },
                        onMoveLater = { hiddenMove = ntMove?.to }
                    )
                }
            }

            Destination.XIAOMI -> XiaomiGuideScreen(
                lastBackgroundCheckAt = settings.lastBackgroundCheckAt,
                onBack = { destinationName = Destination.SETTINGS.name },
                onOpenAutoStart = {
                    if (!openXiaomiAutoStart(context)) {
                        message = "Không mở được cài đặt. Hãy mở Cài đặt điện thoại → Ứng dụng → Collection."
                    }
                },
                onOpenBattery = {
                    if (!openXiaomiBattery(context)) {
                        message = "Không mở được cài đặt Pin. Hãy mở Cài đặt điện thoại → Ứng dụng → Collection."
                    }
                },
                onSendTest = {
                    message = if (NotificationPublisher.postTest(context)) {
                        "Đã gửi thông báo thử"
                    } else {
                        "Chưa gửi được thông báo thử. Hãy kiểm tra quyền thông báo."
                    }
                }
            )
        }
        SnackbarHost(
            hostState = hostState,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
        )
    }
    }

    if (showNotificationRationale) {
        AlertDialog(
            onDismissRequest = { showNotificationRationale = false },
            title = { Text("Bật thông báo?") },
            text = {
                Text(
                    "Collection cần quyền gửi thông báo để báo chương mới và nhắc bạn kiểm tra khi ứng dụng đang đóng. " +
                        "Bạn có thể từ chối; ứng dụng vẫn dùng bình thường. Hãy chọn Cho phép ở hộp thoại tiếp theo."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNotificationRationale = false
                        if (Build.VERSION.SDK_INT >= 33) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            message = "Hãy bật thông báo trong Cài đặt hệ thống nếu đang tắt."
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Tiếp tục") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNotificationRationale = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Để sau") }
            }
        )
    }

    val confirmRequest = syncConfirmRequest
    if (confirmRequest != null) {
        AlertDialog(
            onDismissRequest = {
                if (!confirmRequest.second.isCompleted) confirmRequest.second.complete(false)
                syncConfirmRequest = null
            },
            title = { Text("Xoá hơn 10 mục khi đồng bộ?") },
            text = {
                Text(
                    "Lần gộp này sẽ xoá ${confirmRequest.first} mục trên một thiết bị. " +
                        "Hãy kiểm tra kỹ trước khi tiếp tục. Bạn có thể huỷ để giữ nguyên dữ liệu cả hai bên."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!confirmRequest.second.isCompleted) confirmRequest.second.complete(true)
                        syncConfirmRequest = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Vẫn đồng bộ", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        if (!confirmRequest.second.isCompleted) confirmRequest.second.complete(false)
                        syncConfirmRequest = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Huỷ") }
            }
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
