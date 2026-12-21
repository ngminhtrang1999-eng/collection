package com.collection.tracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.collection.tracker.core.text.shortDateTime

@Composable
fun XiaomiGuideScreen(
    lastBackgroundCheckAt: Long?,
    onBack: () -> Unit,
    onOpenAutoStart: () -> Unit,
    onOpenBattery: () -> Unit,
    onSendTest: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("← Quay lại") }
            Text("Hướng dẫn Xiaomi", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Text(
            "Để kiểm tra chương mới lúc 12:00 đáng tin cậy trên HyperOS, hãy làm hai bước sau trong phần cài đặt của ứng dụng.",
            style = MaterialTheme.typography.bodyLarge
        )
        GuideStep(
            number = "1",
            title = "Bật “Tự khởi chạy”",
            body = "Mở thông tin ứng dụng Collection → Tự khởi chạy → bật cho phép. Việc này giúp HyperOS không chặn lịch kiểm tra sau khi khởi động lại máy."
        )
        OutlinedButton(
            onClick = onOpenAutoStart,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Mở cài đặt Tự khởi chạy") }
        GuideStep(
            number = "2",
            title = "Đặt pin “Không hạn chế”",
            body = "Mở thông tin ứng dụng Collection → Tiết kiệm pin → chọn Không hạn chế. Không cần tắt tối ưu pin cho toàn bộ điện thoại."
        )
        OutlinedButton(
            onClick = onOpenBattery,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Mở cài đặt Pin") }
        Text(
            "Nếu máy không có trang cài đặt riêng của Xiaomi, nút sẽ mở trang thông tin ứng dụng Collection.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Ứng dụng không tự bật WARP và không dùng foreground service. Khi máy tắt NetTruyen vì WARP tắt, ứng dụng sẽ nhắc bạn bật WARP rồi kiểm tra lại.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "Lần kiểm tra nền gần nhất: ${shortDateTime(lastBackgroundCheckAt)}",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary
        )
        Button(
            onClick = onSendTest,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Gửi thông báo thử") }
        TextButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Đã hiểu") }
    }
}

@Composable
private fun GuideStep(number: String, title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Bước $number · $title", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
