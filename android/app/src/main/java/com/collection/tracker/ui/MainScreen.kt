package com.collection.tracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collection.tracker.core.model.CollectionItem
import com.collection.tracker.core.query.CollectionFilter
import com.collection.tracker.core.source.NettruyenMove
import com.collection.tracker.core.source.displayHost
import com.collection.tracker.core.query.CollectionSort
import com.collection.tracker.core.query.ItemQuery
import com.collection.tracker.core.text.lastUpdatedText
import com.collection.tracker.core.text.sourceErrorText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    items: List<CollectionItem>?,
    isRefreshing: Boolean,
    scanStatus: String?,
    onRefresh: () -> Unit,
    onCheckNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onRead: (CollectionItem) -> Unit,
    onDetail: (CollectionItem) -> Unit,
    requestedFilter: String? = null,
    onFilterRequestHandled: () -> Unit = {},
    showFailureActions: Boolean = false,
    canOpenWarp: Boolean = false,
    onOpenWarp: () -> Unit = {},
    onRetry: () -> Unit = {},
    move: NettruyenMove? = null,
    changingAddress: Boolean = false,
    onAcceptMove: () -> Unit = {},
    onMoveLater: () -> Unit = {}
) {
    var filterName by rememberSaveable { mutableStateOf(CollectionFilter.ALL.name) }
    var sortName by rememberSaveable { mutableStateOf(CollectionSort.UPDATED.name) }
    var query by rememberSaveable { mutableStateOf("") }
    var sortMenuOpen by remember { mutableStateOf(false) }
    val filter = runCatching { CollectionFilter.valueOf(filterName) }.getOrDefault(CollectionFilter.ALL)
    val sort = runCatching { CollectionSort.valueOf(sortName) }.getOrDefault(CollectionSort.UPDATED)
    val gridState = rememberLazyGridState()
    val continueState = rememberLazyListState()

    LaunchedEffect(requestedFilter) {
        val requested = requestedFilter ?: return@LaunchedEffect
        runCatching { CollectionFilter.valueOf(requested) }.getOrNull()?.let { filterName = it.name }
        onFilterRequestHandled()
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "COLLECTION",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    color = MaterialTheme.colorScheme.primary
                )
                TextButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cài đặt") }
            }
            Button(
                onClick = onCheckNow,
                enabled = !isRefreshing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text(if (isRefreshing) "Đang kiểm tra…" else "Kiểm tra chương mới")
            }
            if (!scanStatus.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = scanStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            if (move != null) {
                Spacer(Modifier.height(8.dp))
                MoveCard(move, changingAddress, onAcceptMove, onMoveLater)
            }
            if (showFailureActions && move == null) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (canOpenWarp) {
                        Button(
                            onClick = onOpenWarp,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) { Text("Mở WARP") }
                    }
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text("Thử lại") }
                }
            }
        }

        if (items != null) {
            val continueItems = remember(items) { ItemQuery.continueItems(items) }
            val visible = remember(items, filter, query, sort) {
                ItemQuery.filteredAndSorted(items, filter, query, sort)
            }
            val errors = remember(items, move != null) {
                // thẻ đổi địa chỉ đã nói rõ, không lặp lại cho từng truyện
                items.filterNot { move != null && it.checkReason == "moved" }.mapNotNull { item ->
                    sourceErrorText(item.checkReason, item.checkError, item.sourceUrl)?.let { "${item.title}: $it" }
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Text(
                    text = lastUpdatedText(items.mapNotNull { it.lastChecked }.maxOrNull(), null),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Tìm kiếm") },
                    placeholder = { Text("Gõ tên không dấu hoặc có dấu…") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                )
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lazyRowItems(CollectionFilter.entries) { option ->
                        FilterChip(
                            selected = option == filter,
                            onClick = { filterName = option.name },
                            label = { Text(option.label) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize()
            ) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 148.dp),
                    state = gridState,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (errors.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            val extra = if (errors.size > 1) "\nVà ${errors.size - 1} mục khác cũng gặp lỗi nguồn." else ""
                            ErrorBanner(errors.first() + extra)
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        ContinueSection(
                            entries = continueItems,
                            onRead = onRead,
                            onDetail = onDetail
                        )
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${filter.label} · ${visible.size} mục",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Box {
                                TextButton(
                                    onClick = { sortMenuOpen = true },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text("Xếp: ${sort.label}") }
                                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                                    CollectionSort.entries.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(option.label) },
                                            onClick = {
                                                sortName = option.name
                                                sortMenuOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (visible.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 42.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = if (items.isEmpty()) "Bộ sưu tập đang trống" else "Không có mục phù hợp",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = if (items.isEmpty()) {
                                            "Hãy vào Cài đặt để nhập tệp JSON xuất từ máy tính."
                                        } else {
                                            "Hãy thử bộ lọc khác hoặc xoá nội dung tìm kiếm."
                                        },
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (items.isNotEmpty()) {
                                        Spacer(Modifier.height(10.dp))
                                        TextButton(
                                            onClick = {
                                                filterName = CollectionFilter.ALL.name
                                                query = ""
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) { Text("Xoá bộ lọc") }
                                    }
                                }
                            }
                        }
                    }
                    gridItems(visible, key = { it.id }) { item ->
                        CollectionCard(
                            item = item,
                            onClick = { onRead(item) },
                            onLongClick = { onDetail(item) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Đang tải bộ sưu tập…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** NetTruyen đổi tên miền: hỏi trước, đồng ý mới đổi liên kết rồi đăng nhập ở địa chỉ mới. */
@Composable
private fun MoveCard(move: NettruyenMove, busy: Boolean, onAccept: () -> Unit, onLater: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "NetTruyen đã chuyển sang ${displayHost(move.to)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (move.count > 0) {
                    "Đổi địa chỉ của ${move.count} truyện? Tiến độ đọc giữ nguyên, bạn cần đăng nhập lại ở địa chỉ mới."
                } else {
                    "Dùng địa chỉ mới? Bạn cần đăng nhập lại ở địa chỉ mới."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onAccept, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (busy) "Đang đổi…" else "Đổi địa chỉ")
                }
                TextButton(onClick = onLater, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Để sau")
                }
            }
        }
    }
}
