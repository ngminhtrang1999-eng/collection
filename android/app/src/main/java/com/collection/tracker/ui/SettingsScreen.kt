package com.collection.tracker.ui

import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.collection.tracker.core.source.displayHost
import com.collection.tracker.core.text.formatBytes
import com.collection.tracker.core.text.shortDateTime
import com.collection.tracker.data.AppSettings
import com.collection.tracker.core.sync.PairingCodec
import com.collection.tracker.core.sync.PairingFormatException
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

@Composable
fun SettingsScreen(
    settings: AppSettings,
    cacheBytes: Long,
    loggedInNetTruyen: Boolean,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onBack: () -> Unit,
    onNotifications: (Boolean) -> Unit,
    onSetTime: (Int, Int) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onClearCache: () -> Unit,
    onNetTruyenLogin: () -> Unit,
    onNetTruyenLogout: () -> Unit,
    onNetTruyenAddress: (String) -> Unit,
    onXiaomiGuide: () -> Unit,
    paired: Boolean,
    syncRunning: Boolean,
    onSync: () -> Unit,
    onPairingRaw: (String) -> Unit,
    onUnpair: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var showAddressDialog by rememberSaveable { mutableStateOf(false) }
    var addressText by rememberSaveable { mutableStateOf("") }
    var showPairDialog by rememberSaveable { mutableStateOf(false) }
    var pairText by rememberSaveable { mutableStateOf("") }
    var showTimePicker by rememberSaveable { mutableStateOf(false) }

    fun scanPairingQr() {
        try {
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
            GmsBarcodeScanning.getClient(context, options).startScan()
                .addOnSuccessListener { barcode ->
                    val raw = barcode.rawValue
                    if (raw.isNullOrBlank()) {
                        onMessage("Mã QR không có nội dung")
                    } else {
                        try {
                            PairingCodec.parse(raw)
                            onPairingRaw(raw)
                        } catch (e: PairingFormatException) {
                            onMessage(e.message ?: "Mã QR không phải mã ghép đôi Collection")
                        }
                    }
                }
                .addOnCanceledListener { onMessage("Đã huỷ quét mã QR") }
                .addOnFailureListener { onMessage("Không mở được trình quét QR. Hãy nhập mã chữ.") }
        } catch (_: Exception) {
            onMessage("Không mở được trình quét QR. Hãy nhập mã chữ.")
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("← Quay lại") }
                Text("Cài đặt", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(48.dp))
            }
            HorizontalDivider()
        }
        item { SectionTitle("Thông báo và lịch kiểm tra") }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Bật thông báo chương mới", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Tắt vẫn xem và kiểm tra bình thường",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.notificationsEnabled,
                    onCheckedChange = onNotifications
                )
            }
        }
        item {
            Text(
                if (hasNotificationPermission) "Quyền thông báo: Đã cho phép"
                else "Quyền thông báo: Chưa cho phép",
                style = MaterialTheme.typography.bodyMedium,
                color = if (hasNotificationPermission) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
            )
            if (!hasNotificationPermission) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onRequestNotificationPermission,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Bật quyền thông báo") }
            }
        }
        item {
            val timeText = "%02d:%02d".format(settings.checkHour, settings.checkMinute)
            OutlinedButton(
                onClick = {
                    showTimePicker = true
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Giờ kiểm tra hằng ngày: $timeText") }
        }
        item { HorizontalDivider() }

        item { SectionTitle("Dữ liệu") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onImport, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("Nhập JSON")
                }
                OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text("Xuất JSON")
                }
            }
        }
        item {
            Text(
                "Tệp nhập/xuất dùng định dạng JSON phiên bản 2 giống bản máy tính.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item { HorizontalDivider() }

        item { SectionTitle("Cache ảnh bìa") }
        item {
            Text("Dung lượng cache: ${formatBytes(cacheBytes)} / tối đa 50 MB")
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = onClearCache,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Xoá cache ảnh bìa") }
        }
        item { HorizontalDivider() }

        item { SectionTitle("NetTruyen") }
        item {
            Text(if (loggedInNetTruyen) "Đã đăng nhập NetTruyen" else "Chưa đăng nhập NetTruyen")
            Spacer(Modifier.height(6.dp))
            if (loggedInNetTruyen) {
                OutlinedButton(
                    onClick = onNetTruyenLogout,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Đăng xuất NetTruyen") }
            } else {
                Button(
                    onClick = onNetTruyenLogin,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Đăng nhập NetTruyen") }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    addressText = displayHost(settings.nettruyen.current)
                    showAddressDialog = true
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Địa chỉ: ${displayHost(settings.nettruyen.current)}") }
        }
        item { HorizontalDivider() }

        item { SectionTitle("Hướng dẫn Xiaomi / HyperOS") }
        item {
            OutlinedButton(
                onClick = onXiaomiGuide,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Mở hướng dẫn Xiaomi") }
        }
        item { HorizontalDivider() }

        item { SectionTitle("Đồng bộ với máy tính") }
        item {
            Text(
                if (settings.lastSyncAt == null) "Chưa đồng bộ lần nào"
                else "Đồng bộ lần cuối: ${shortDateTime(settings.lastSyncAt)}",
                style = MaterialTheme.typography.bodyMedium
            )
            if (!settings.lastSyncMessage.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    settings.lastSyncMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (paired) "Trạng thái ghép đôi: Đã ghép đôi với máy tính"
                else "Trạng thái ghép đôi: Chưa ghép đôi. Hãy bật đồng bộ trên PC rồi quét mã QR hoặc nhập mã chữ.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = onSync,
                enabled = paired && !syncRunning,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(if (syncRunning) "Đang đồng bộ…" else "Đồng bộ ngay") }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = { scanPairingQr() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Quét mã QR ghép đôi") }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = { showPairDialog = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Nhập mã chữ ghép đôi") }
            if (paired) {
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = onUnpair,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Xoá ghép đôi trên điện thoại") }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }

    if (showTimePicker) {
        // Dialog gắn với composition: dismiss khi rời màn để không leak window lúc quay màn hình.
        DisposableEffect(Unit) {
            val dialog = TimePickerDialog(
                context,
                { _, hour, minute -> onSetTime(hour, minute); showTimePicker = false },
                settings.checkHour,
                settings.checkMinute,
                true
            )
            dialog.setOnDismissListener { showTimePicker = false }
            dialog.show()
            onDispose { dialog.dismiss() }
        }
    }

    if (showAddressDialog) {
        AlertDialog(
            onDismissRequest = { showAddressDialog = false },
            title = { Text("Địa chỉ NetTruyen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Ứng dụng tự hỏi khi trang chuyển địa chỉ. Chỉ nhập tay khi bạn biết địa chỉ mới mà ứng dụng chưa nhận ra; mọi truyện NetTruyen sẽ được đổi theo.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = { addressText = it },
                        label = { Text("Địa chỉ") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAddressDialog = false
                        onNetTruyenAddress(addressText)
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Đổi địa chỉ") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAddressDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Huỷ") }
            }
        )
    }

    if (showPairDialog) {
        AlertDialog(
            onDismissRequest = { showPairDialog = false },
            title = { Text("Nhập mã chữ ghép đôi") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Dán mã chữ hiển thị trong Cài đặt → Đồng bộ điện thoại trên PC. Mã chứa khoá ghép đôi, không chia sẻ cho người khác.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = pairText,
                        onValueChange = { pairText = it },
                        label = { Text("Mã ghép đôi") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        try {
                            PairingCodec.parse(pairText)
                            onPairingRaw(pairText)
                            showPairDialog = false
                            pairText = ""
                        } catch (e: PairingFormatException) {
                            onMessage(e.message ?: "Mã ghép đôi không hợp lệ")
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showPairDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Huỷ") }
            }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp)
    )
}
