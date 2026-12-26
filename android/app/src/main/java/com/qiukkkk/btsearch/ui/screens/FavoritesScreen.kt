package com.qiukkkk.btsearch.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState

private enum class FavoriteSort(val label: String) {
    RECENT("最近收藏"),
    SIZE_DESC("体积大到小"),
    TITLE_ASC("标题 A-Z"),
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class,
)
@Composable
fun FavoritesScreen(
    state: UiState,
    viewModel: MainViewModel,
    onOpenMagnet: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onExportFavorites: () -> Unit,
    onImportFavorites: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(FavoriteSort.RECENT) }
    var showClearDialog by remember { mutableStateOf(false) }

    val filtered = remember(state.favorites, searchQuery, sortMode) {
        val q = searchQuery.trim().lowercase()
        val base = if (q.isEmpty()) state.favorites
        else state.favorites.filter {
            it.title.lowercase().contains(q) ||
                it.publisher.lowercase().contains(q) ||
                (it.infoHash?.lowercase()?.contains(q) == true)
        }
        when (sortMode) {
            FavoriteSort.RECENT -> base
            FavoriteSort.SIZE_DESC -> base.sortedByDescending { it.size ?: -1L }
            FavoriteSort.TITLE_ASC -> base.sortedBy { it.title.lowercase() }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 标题栏
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "收藏夹",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${state.favorites.size} 条",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 搜索框
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "在收藏中搜索标题、发布者或 Hash…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(16.dp)
                                .clickable { searchQuery = "" },
                        )
                    }
                }
            }

            if (state.favorites.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FavoriteSort.entries.forEach { mode ->
                        FilterChip(
                            selected = sortMode == mode,
                            onClick = { sortMode = mode },
                            label = { Text(mode.label, fontSize = 12.sp) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 操作按钮行（空收藏时也始终显示「导入 JSON」）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onImportFavorites,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导入 JSON", fontSize = 12.sp)
                }

                if (state.favorites.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onExportFavorites,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("备份 JSON", fontSize = 12.sp)
                    }

                    IconButton(
                        onClick = {
                            val magnets = filtered.mapNotNull { item ->
                                val raw = item.magnet?.takeIf { it.isNotBlank() }
                                    ?: HashAndFormat.magnetOf(item.infoHash, item.title)
                                viewModel.enrichMagnet(raw)?.takeIf { it.isNotBlank() }
                            }
                            if (magnets.isNotEmpty()) {
                                onCopy(magnets.joinToString("\n"), "已复制 ${magnets.size} 条磁力链接")
                                viewModel.markGrabbed(filtered)
                            } else {
                                viewModel.showMessage("当前收藏暂无磁力链接")
                            }
                        },
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "批量复制磁力")
                    }

                    IconButton(onClick = { showClearDialog = true }) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = "清空收藏",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 90.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (state.favorites.isEmpty()) "暂无收藏资源" else "没有匹配的收藏",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (state.favorites.isEmpty()) {
                            "可在搜索结果中点击书签图标收藏，或点击上方「导入 JSON」恢复备份"
                        } else {
                            "尝试更换关键词"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
            }
        } else {
            val favoriteKeys = remember(filtered) {
                HashAndFormat.stableItemKeys(filtered)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = filtered,
                    key = { idx, _ -> favoriteKeys[idx] },
                    contentType = { _, _ -> "favorite" },
                ) { _, item ->
                    FavoriteItemCard(
                        item = item,
                        onOpenMagnet = {
                            val raw = item.magnet?.takeIf { it.isNotBlank() }
                                ?: HashAndFormat.magnetOf(item.infoHash, item.title)
                            val m = viewModel.enrichMagnet(raw)
                            if (!m.isNullOrBlank()) {
                                viewModel.markGrabbed(item)
                                onOpenMagnet(m)
                            } else {
                                viewModel.showMessage("暂无磁力链接")
                            }
                        },
                        onCopyMagnet = {
                            val raw = item.magnet?.takeIf { it.isNotBlank() }
                                ?: HashAndFormat.magnetOf(item.infoHash, item.title)
                            val m = viewModel.enrichMagnet(raw)
                            if (!m.isNullOrBlank()) {
                                viewModel.markGrabbed(item)
                                onCopy(m, "已复制磁力链接")
                            } else {
                                viewModel.showMessage("暂无磁力链接")
                            }
                        },
                        onOpenTorrent = {
                            item.torrent?.takeIf { it.isNotBlank() }?.let {
                                viewModel.markGrabbed(item)
                                onOpenUrl(it)
                            }
                        },
                        onShare = {
                            val shareMagnet = viewModel.enrichMagnet(
                                item.magnet?.takeIf { it.isNotBlank() }
                                    ?: HashAndFormat.magnetOf(item.infoHash, item.title),
                            ) ?: item.magnet
                            val shareContent = buildString {
                                append(item.title)
                                if (item.size != null) {
                                    val sz = HashAndFormat.fmtSize(item.size)
                                    if (sz.isNotBlank()) append("\n大小：$sz")
                                }
                                if (!shareMagnet.isNullOrBlank()) {
                                    append("\n${shareMagnet}")
                                }
                            }
                            onShare(shareContent)
                        },
                        onRemove = { viewModel.toggleFavorite(item) },
                    )
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空全部收藏？") },
            text = { Text("将移除全部 ${state.favorites.size} 条收藏记录，建议先使用「备份 JSON」导出保存。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearFavorites()
                        showClearDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun FavoriteItemCard(
    item: BtItem,
    onOpenMagnet: () -> Unit,
    onCopyMagnet: () -> Unit,
    onOpenTorrent: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
) {
    val corner = LocalCornerStyle.current.cardDp.dp
    val sourceMeta = remember(item.source) { ALL_SOURCES.firstOrNull { it.id == item.source } }
    val sourceColor = Color(sourceMeta?.colorHex ?: 0xFF64748B)
    val dateShort = remember(item.createdAt) {
        if (!item.createdAt.isNullOrBlank()) HashAndFormat.fmtShortDate(item.createdAt) else ""
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(corner),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(sourceColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = sourceMeta?.label ?: item.source,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = sourceColor,
                            maxLines = 1,
                        )
                        Text(
                            text = HashAndFormat.fmtSize(item.size),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        if (dateShort.isNotBlank()) {
                            Text(
                                text = dateShort,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onOpenMagnet, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Rounded.Link, contentDescription = "打开磁力", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onCopyMagnet, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "复制磁力", modifier = Modifier.size(17.dp))
                        }
                        IconButton(onClick = onShare, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Rounded.Share, contentDescription = "分享", modifier = Modifier.size(17.dp))
                        }
                        if (!item.torrent.isNullOrBlank()) {
                            IconButton(onClick = onOpenTorrent, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Rounded.Download, contentDescription = "下载种子", modifier = Modifier.size(17.dp))
                            }
                        }
                        IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Rounded.BookmarkRemove, contentDescription = "取消收藏", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }
    }
}
