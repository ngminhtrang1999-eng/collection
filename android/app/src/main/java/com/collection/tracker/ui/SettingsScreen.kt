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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.collection.tracker.core.text.formatBytes
import com.collection.tracker.core.text.shortDateTime
import com.collection.tracker.data.AppSettings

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
    onXiaomiGuide: () -> Unit,
    onSync: () -> Unit
) {
    val context = LocalContext.current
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
                    TimePickerDialog(
                        context,
                        { _, hour, minute -> onSetTime(hour, minute) },
                        settings.checkHour,
                        settings.checkMinute,
                        true
                    ).show()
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
                "Đồng bộ lần cuối: ${shortDateTime(settings.lastSyncAt)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = onSync,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Đồng bộ ngay") }
        }
        item { Spacer(Modifier.height(32.dp)) }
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
