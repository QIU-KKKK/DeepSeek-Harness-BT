package com.qiukkkk.btsearch.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState
import java.text.Collator
import java.util.Locale

/**
 * 收藏排序方式，顺序 / 文案 / 持久化取值均与插件、桌面端一致：
 * 最近收藏 / 标题 A→Z / 大小 ↓ / 做种数 ↓（对应本地存储的 recent / title / size / seeders）。
 */
internal enum class FavoriteSort(val label: String, val prefValue: String) {
    RECENT("最近收藏", "recent"),
    TITLE_ASC("标题 A→Z", "title"),
    SIZE_DESC("大小 ↓", "size"),
    SEEDERS_DESC("做种数 ↓", "seeders"),
    ;

    companion object {
        /** 解析持久化取值；缺失、非法或旧版本枚举名之外的未知值一律回退默认「最近收藏」。 */
        fun fromPref(raw: String?): FavoriteSort {
            val value = raw?.trim()?.lowercase().orEmpty()
            if (value.isEmpty()) return RECENT
            return entries.firstOrNull { it.prefValue == value || it.name.lowercase() == value } ?: RECENT
        }
    }
}

/**
 * 收藏排序纯函数（internal，便于 JVM 单测），与插件/桌面 sortFavorites 行为对齐：
 * - [FavoriteSort.RECENT]：保持传入顺序（收藏存储顺序，最近收藏在前），返回副本不修改入参；
 * - [FavoriteSort.TITLE_ASC]：`zh-CN` Collator（PRIMARY 强度）比较标题，忽略大小写/重音，中文按拼音；
 * - [FavoriteSort.SIZE_DESC] / [FavoriteSort.SEEDERS_DESC]：数值降序，`null`（缺失）永远沉底，
 *   0 是有效值排在 null 之前；并列保持原相对顺序（Kotlin 的 sortedWith 为稳定排序）。
 */
internal fun sortFavorites(list: List<BtItem>, mode: FavoriteSort): List<BtItem> = when (mode) {
    FavoriteSort.RECENT -> list.toList()
    FavoriteSort.TITLE_ASC -> {
        // Collator 不是线程安全的：每次排序新建实例，避免跨线程共享；PRIMARY 对齐插件 sensitivity: 'base'。
        val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
        list.sortedWith(Comparator { a, b -> collator.compare(a.title, b.title) })
    }
    FavoriteSort.SIZE_DESC ->
        list.sortedWith(Comparator { a, b -> compareNullableNumberDesc(a.size?.toDouble(), b.size?.toDouble()) })
    FavoriteSort.SEEDERS_DESC ->
        list.sortedWith(Comparator { a, b -> compareNullableNumberDesc(a.seeders?.toDouble(), b.seeders?.toDouble()) })
}

/**
 * 数值降序比较器：null / NaN 永远排在有效数值之后（两者并列返回 0，由调用方稳定排序保持原顺序）；
 * 0 / 负数均视为有效数值，不沉底。Infinity 在模型字段（Long? / Int?）中不可表示，此处按有效值处理。
 */
internal fun compareNullableNumberDesc(a: Double?, b: Double?): Int {
    val av = a?.takeUnless { it.isNaN() }
    val bv = b?.takeUnless { it.isNaN() }
    return when {
        av == null && bv == null -> 0
        av == null -> 1
        bv == null -> -1
        else -> bv.compareTo(av)
    }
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
    onGoSearch: () -> Unit,
) {
    // 通过 BtSearchApp 的 SaveableStateProvider 在 Tab 切换后保留收藏搜索词。
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // 排序方式持久化在 AppPrefs.favSort（取值与插件/桌面 bt-fav-sort 一致），Tab 切换、配置变更、
    // 重启/重开 App 都保留；旧数据缺失该字段时 AppPrefs 默认 "recent"，不改变默认的最近收藏顺序。
    val sortMode = FavoriteSort.fromPref(state.prefs.favSort)
    var showClearDialog by remember { mutableStateOf(false) }
    // 底部留白由 BtSearchApp 按胶囊导航栏实测高度下发（1.0x 下 74dp；大字体下胶囊变高时同步增大）。
    val bottomBarClearance = LocalBottomBarClearance.current

    val filtered = remember(state.favorites, searchQuery, sortMode) {
        val q = searchQuery.trim().lowercase()
        val base = if (q.isEmpty()) state.favorites
        else state.favorites.filter {
            it.title.lowercase().contains(q) ||
                it.publisher.lowercase().contains(q) ||
                (it.infoHash?.lowercase()?.contains(q) == true)
        }
        sortFavorites(base, sortMode)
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(start = 14.dp, end = 2.dp),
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
                                // 2.0x 下占位提示只显示单行，避免在胶囊搜索框里折行把输入框撑高。
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
                        // 48dp 触控容器，图标保持 18dp：避免 16dp 裸 clickable 难以点中。
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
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
                            onClick = {
                                // 写入 AppPrefs 后由 DataStore 持久化；只改 favSort 不触发默认排序/来源等重建逻辑。
                                if (sortMode != mode) {
                                    viewModel.updatePrefs { it.copy(favSort = mode.prefValue) }
                                }
                            },
                            label = { Text(mode.label, fontSize = 12.sp) },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 操作按钮区（空收藏时也始终显示「导入 JSON」）。
            // 改用 FlowRow：1.0x / 360dp 下四个按钮仍排在同一行（尺寸与原布局基本一致）；
            // 2.0x 下文字按钮自然变宽，放不下时自动折到下一行，按钮文字不再被挤压/截断，
            // 操作区高度随内容增长，头部 Column 自动让出高度，不会被固定高度裁切。
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onImportFavorites,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导入 JSON", fontSize = 12.sp)
                }

                if (state.favorites.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onExportFavorites,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.align(Alignment.CenterVertically),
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
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "批量复制磁力")
                    }

                    IconButton(
                        onClick = { showClearDialog = true },
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) {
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
            val noFavorites = state.favorites.isEmpty()
            // 空态位于列表区域并居中；2.0x 大字体或小屏下「标题 + 说明 + 按钮」可能高于剩余可视区，
            // 因此用 verticalScroll + heightIn(min = 可用高度) 兜底：未溢出时保持居中，溢出时可滚动，
            // 文字与按钮不会被裁切；底部仍按胶囊导航栏实测高度留白（LocalBottomBarClearance）。
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = bottomBarClearance),
            ) {
                val emptyViewportHeight = maxHeight
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = emptyViewportHeight)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = if (noFavorites) "暂无收藏资源" else "没有匹配的收藏",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (noFavorites) {
                            "可在搜索结果中点击书签图标收藏，或点击上方「导入 JSON」恢复备份"
                        } else {
                            "尝试更换关键词"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    if (noFavorites) {
                        // 主按钮：一键切到搜索 Tab（由 BtSearchApp 只切 Tab，不调用 goHome，
                        // 因此已有的搜索词 / 结果状态保持不变）。contentDescription 放在图标上，
                        // 并把可见文字从语义树中屏蔽，读屏只播报一次「去搜索」且点击动作仍由按钮提供。
                        FilledTonalButton(
                            onClick = onGoSearch,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "去搜索",
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "去搜索",
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    } else {
                        // 有收藏但当前关键词无匹配：提供「清除筛选」一键回到完整收藏列表。
                        OutlinedButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除筛选",
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "清除筛选",
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                }
            }
        } else {
            val favoriteKeys = remember(filtered) {
                HashAndFormat.stableItemKeys(filtered)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                // 根内容区已让出系统导航条/IME，这里只需让出悬浮胶囊导航栏的实际高度（LocalBottomBarClearance）。
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 4.dp,
                    bottom = bottomBarClearance,
                ),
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

@OptIn(ExperimentalLayoutApi::class)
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
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(corner),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        // IntrinsicSize.Min 让左侧 4dp 来源色条拿到内容高度。
        // 之前色条位于无界高度的普通 Row 中，fillMaxHeight() 实际高度为 0，色条完全不可见。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(sourceColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Spacer(modifier = Modifier.height(6.dp))
                // 元信息自适应换行：来源身份 = 6dp 色点 + 中性色文字，大小/日期同级中性色。
                // 改用 FlowRow：1.0x 下三个字段仍排在同一行（间距与旧 Row 一致，布局不变）；
                // 2.0x 字号 / 360dp 窄屏下字段按可用宽度折到下一行，来源名、大小、日期全部保留，
                // 不再出现单 Row 里来源被压成 0 宽或日期被挤出屏幕的问题。来源名仍可单行省略。
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.align(Alignment.CenterVertically),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(sourceColor),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = sourceMeta?.label ?: item.source,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = HashAndFormat.fmtSize(item.size),
                        modifier = Modifier.align(Alignment.CenterVertically),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    if (dateShort.isNotBlank()) {
                        Text(
                            text = dateShort,
                            modifier = Modifier.align(Alignment.CenterVertically),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                // 操作区独立成行靠右：2 个高频直接按钮（48dp 触达）+ 1 个「更多操作」溢出菜单。
                // 低频道操作（分享 / 下载种子 / 取消收藏）收进 DropdownMenu，释放元信息行的横向空间。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onOpenMagnet, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = "打开磁力",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onCopyMagnet, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制磁力",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "更多操作",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("分享") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onShare()
                                },
                            )
                            if (!item.torrent.isNullOrBlank()) {
                                DropdownMenuItem(
                                    text = { Text("下载种子") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenTorrent()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "取消收藏",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.BookmarkRemove,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRemove()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
