package com.collection.tracker.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.model.ItemStatus
import com.collection.tracker.core.progress.formatChapterNumber
import com.collection.tracker.core.progress.nextProgress
import com.collection.tracker.core.text.statusLabel
import com.collection.tracker.data.CollectionRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailSheet(
    item: CollectionItem,
    repository: CollectionRepository,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var chapterText by rememberSaveable(item.id, item.current) { mutableStateOf(formatChapterNumber(item.current)) }
    var note by rememberSaveable(item.id, item.note) { mutableStateOf(item.note.orEmpty()) }
    var confirmDelete by rememberSaveable(item.id) { mutableStateOf(false) }
    val parsedChapter = chapterText.trim().replace(',', '.').toDoubleOrNull()
    val readLink = item.readUrl ?: item.sourceUrl

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                androidx.compose.foundation.layout.Box(Modifier.width(94.dp).aspectRatio(0.70f)) {
                    CoverImage(item, Modifier.fillMaxWidth().aspectRatio(0.70f))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Text(statusLabel(item.status), color = MaterialTheme.colorScheme.secondary)
                    if (item.checkError != null || item.checkReason != null) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = com.collection.tracker.core.text.sourceErrorText(
                                item.checkReason, item.checkError, item.sourceUrl
                            ).orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Đóng") }
            }

            Text("Tiến độ", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Đang ở chương ${formatChapterNumber(item.current)} / ${formatChapterNumber(item.latest)}" +
                    (item.total?.let { " · Tổng ${formatChapterNumber(it)}" } ?: ""),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = chapterText,
                onValueChange = { chapterText = it },
                label = { Text("Số chương hiện tại") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        val value = parsedChapter
                        if (value == null || !value.isFinite() || value < 0.0) {
                            onMessage("Số chương phải là một số không âm")
                        } else {
                            scope.launch {
                                repository.setProgress(item.id, value)
                                onMessage("Đã lưu số chương")
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text("Lưu số chương") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val next = nextProgress(item.current, item.latest)
                            if (next > item.current) {
                                repository.setProgress(item.id, next)
                                onMessage("Đã tăng lên chương ${formatChapterNumber(next)}")
                            }
                        }
                    },
                    enabled = item.current < item.latest,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("+1 chương") }
            }

            Text("Trạng thái", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ItemStatus.ALL.forEach { status ->
                    FilterChip(
                        selected = item.status == status,
                        onClick = {
                            scope.launch {
                                repository.setStatus(item.id, status)
                                onMessage("Đã đổi trạng thái thành ${statusLabel(status)}")
                            }
                        },
                        label = { Text(statusLabel(status)) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Text("Ghi chú", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Ghi chú riêng") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        repository.setNote(item.id, note.trim().takeIf { it.isNotEmpty() })
                        onMessage("Đã lưu ghi chú")
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Lưu ghi chú") }

            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Tắt thông báo riêng", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Không báo chương mới của truyện này",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = item.muted != 0,
                    onCheckedChange = { checked ->
                        scope.launch {
                            repository.setMuted(item.id, checked)
                            onMessage(if (checked) "Đã tắt thông báo riêng" else "Đã bật thông báo riêng")
                        }
                    }
                )
            }

            OutlinedButton(
                onClick = {
                    if (!openExternalUrl(context, readLink) { onMessage(it) }) {
                        onMessage("Truyện chưa có liên kết để mở")
                    }
                },
                enabled = readLink != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text("Mở bằng Chrome") }

            TextButton(
                onClick = { confirmDelete = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Xoá truyện", color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Xoá truyện?") },
            text = { Text("Truyện sẽ biến mất khỏi bộ sưu tập, bộ lọc, thông báo và bản xuất. Dấu vết xoá được giữ 180 ngày để đồng bộ.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            repository.deleteItem(item.id)
                            onMessage("Đã xoá truyện")
                            onDismiss()
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Xoá", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmDelete = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Huỷ") }
            }
        )
    }
}
