package com.collection.tracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.collection.tracker.data.CollectionRepository
import com.collection.tracker.ui.theme.CollectionTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = (application as CollectionApp).repository
        setContent {
            CollectionTheme { CollectionRoot(repository) }
        }
    }
}

@Composable
private fun CollectionRoot(repository: CollectionRepository) {
    val items by repository.observeItems().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var message by remember { mutableStateOf("") }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = repository.importFromUri(resolver, uri)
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
                val result = repository.exportToUri(resolver, uri)
                message = if (result.ok) "Đã xuất ${result.count} mục" else result.error ?: "Không xuất được"
            }
        }
    }

    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Collection", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("Bộ sưu tập trên điện thoại", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { openLauncher.launch(arrayOf("application/json", "text/plain")) }) {
                        Text("Nhập JSON")
                    }
                    OutlinedButton(onClick = { exportLauncher.launch("collection-backup.json") }) {
                        Text("Xuất JSON")
                    }
                }
                if (message.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(message, color = MaterialTheme.colorScheme.secondary)
                }
                Spacer(Modifier.height(18.dp))
                Text("Có ${items.size} mục", style = MaterialTheme.typography.titleMedium)
            }
            if (items.isEmpty()) {
                item { Text("Bộ sưu tập đang trống. Hãy nhập tệp JSON xuất từ máy tính.") }
            }
            items(items, key = { it.id }) { item ->
                Column(Modifier.fillMaxWidth()) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Chương ${item.current} / ${item.latest}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) { Text("Giao diện đầy đủ sẽ có ở mốc tiếp theo.", color = MaterialTheme.colorScheme.outline) }
            }
        }
    }
}
