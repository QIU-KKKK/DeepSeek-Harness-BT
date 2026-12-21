package com.qiukkkk.btsearch.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.CATEGORY_TYPES
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.model.TimeRange
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState
import kotlinx.coroutines.launch

private val QUICK_FILTER_TAGS = listOf(
    "1080p" to "1080p",
    "4k" to "4K",
    "hevc" to "HEVC",
    "batch" to "合集",
    "seeded" to "有种",
    "ungrabbed" to "未取用",
)

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class,
)
@Composable
fun SearchScreen(
    state: UiState,
    viewModel: MainViewModel,
    onOpenMagnet: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showFilterSheet by remember { mutableStateOf(false) }
    var detailItem by remember { mutableStateOf<BtItem?>(null) }
    var userScrolled by remember(state.activeQuery, state.selectedSource) { mutableStateOf(false) }

    val showBackToTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 180
        }
    }

    // 系统返回键退出多选模式
    BackHandler(enabled = state.selectedKeys.isNotEmpty()) {
        viewModel.clearSelection()
    }

    // 滚动时收起软键盘并记录用户是否已手动下滑
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            keyboard?.hide()
            focusManager.clearFocus()
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 60) {
                userScrolled = true
            }
        }
    }

    // 搜索条件或筛选排序变化时回到顶部
    LaunchedEffect(
        state.activeQuery,
        state.selectedSource,
        state.sortField,
        state.sortOrder,
        state.typeFilter,
        state.sizeRange,
        state.timeRange,
        state.quickFilters,
        state.filterText,
    ) {
        userScrolled = false
        listState.scrollToItem(0)
    }

    // 流式并发防漂移：用户未手动下滑时始终锚定第 1 条结果顶部
    LaunchedEffect(state.visibleResults.firstOrNull()?.canonicalKey(), state.isSearching) {
        if (!userScrolled && state.visibleResults.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }

    val activeFilterCount = remember(
        state.filterText,
        state.quickFilters,
        state.filterTokens,
        state.sizeRange,
        state.timeRange,
        state.typeFilter,
        state.matchMode,
    ) {
        var c = 0
        if (state.filterText.isNotBlank()) c++
        c += state.quickFilters.size
        c += state.filterTokens.size
        if (state.sizeRange != SizeRange.ALL) c++
        if (state.timeRange != TimeRange.ALL) c++
        if (state.typeFilter != "全部") c++
        if (state.matchMode != MatchMode.BROAD) c++
        c
    }

    val isWelcomeMode = !state.hasSearched && !state.isSearching && state.allResults.isEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        if (isWelcomeMode) {
            WelcomeHomeContent(
                state = state,
                onQueryChange = viewModel::onQueryChange,
                onSearch = {
                    keyboard?.hide()
                    viewModel.startSearch()
                },
                onHistoryClick = { h ->
                    viewModel.onQueryChange(h)
                    keyboard?.hide()
                    viewModel.startSearch()
                },
                onRemoveHistory = viewModel::removeHistory,
                onOpenFilters = { showFilterSheet = true },
                activeFilterCount = activeFilterCount,
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                // 顶部悬浮胶囊搜索框
                FloatingSearchBar(
                    query = state.query,
                    isSearching = state.isSearching,
                    activeFilterCount = activeFilterCount,
                    onQueryChange = viewModel::onQueryChange,
                    onSearch = {
                        keyboard?.hide()
                        viewModel.startSearch()
                    },
                    onCancel = viewModel::cancelSearch,
                    onClear = {
                        viewModel.onQueryChange("")
                    },
                    onHome = {
                        keyboard?.hide()
                        viewModel.goHome()
                    },
                    onOpenFilters = { showFilterSheet = true },
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )

                // 横向滚动紧凑来源芯片
                SourceChipRow(
                    selectedSource = state.selectedSource,
                    sourceStatuses = state.sourceStatuses.associateBy { it.id },
                    enabledSources = state.prefs.enabledSources,
                    totalCount = state.mergedPool.size,
                    onSelectSource = viewModel::selectSource,
                )

                // 失败源一键重试条
                val failedSources = state.sourceStatuses.filter { it.state == SourceLoadState.ERROR }
                if (failedSources.isNotEmpty()) {
                    FailedSourcesBanner(
                        failed = failedSources,
                        onRetry = viewModel::retrySource,
                    )
                }

                // 二次筛选行（过滤输入框 + 快捷标签 + 一键清空）
                SecondaryFilterRow(
                    filterText = state.filterText,
                    quickFilters = state.quickFilters,
                    activeFilterCount = activeFilterCount,
                    onFilterTextChange = viewModel::setFilterText,
                    onToggleQuickFilter = viewModel::toggleQuickFilter,
                    onClearAll = viewModel::clearSecondaryFilters,
                )

                // 结果统计与排序速览行
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val statusText = when {
                        state.isSearching -> "正在搜索… 已获取 ${state.visibleResults.size} 条"
                        else -> "共 ${state.visibleResults.size} 条结果"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.isSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.8.dp,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.toggleSortOrder() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "${state.sortField.label} ",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(
                            imageVector = if (state.sortOrder == SortOrder.DESC) {
                                Icons.Rounded.ArrowDownward
                            } else {
                                Icons.Rounded.ArrowUpward
                            },
                            contentDescription = state.sortOrder.label,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )

                // 列表内容
                if (state.visibleResults.isEmpty() && !state.isSearching) {
                    EmptyResultsPlaceholder(
                        hasFilters = activeFilterCount > 0,
                        onClearFilters = viewModel::clearSecondaryFilters,
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clipToBounds(),
                        contentPadding = PaddingValues(
                            start = 12.dp,
                            end = 12.dp,
                            top = 8.dp,
                            bottom = if (state.selectedKeys.isNotEmpty()) 110.dp else 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(
                            if (state.prefs.cardDensity == CardDensity.COMPACT) 6.dp else 10.dp
                        ),
                    ) {
                        items(
                            items = state.visibleResults,
                            key = { it.canonicalKey() },
                        ) { item ->
                            val key = item.canonicalKey()
                            val isSelected = state.selectedKeys.contains(key)
                            val isFav = state.favorites.any { it.canonicalKey() == key }
                            val isGrabbed = state.grabbedKeys.contains(key)
                            val inSelectionMode = state.selectedKeys.isNotEmpty()

                            ResultItemCard(
                                item = item,
                                density = state.prefs.cardDensity,
                                isSelected = isSelected,
                                isFavorite = isFav,
                                isGrabbed = isGrabbed,
                                onClick = {
                                    if (inSelectionMode) {
                                        viewModel.toggleSelect(key)
                                    } else {
                                        detailItem = item
                                    }
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    viewModel.toggleSelect(key)
                                },
                                onTagClick = { tag -> viewModel.toggleFilterToken(tag) },
                                onPublisherClick = { pub -> viewModel.toggleFilterToken(pub) },
                                onCopyHash = { hash ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCopy(hash, "已复制 Hash：${hash.take(8)}")
                                },
                                onOpenMagnet = {
                                    val magnet = viewModel.enrichMagnet(item.magnet) ?: item.magnet
                                    if (!magnet.isNullOrBlank()) {
                                        viewModel.markGrabbed(item)
                                        onOpenMagnet(magnet)
                                    } else {
                                        viewModel.showMessage("暂无磁力链接")
                                    }
                                },
                                onCopyMagnet = {
                                    val magnet = viewModel.enrichMagnet(item.magnet) ?: item.magnet
                                    if (!magnet.isNullOrBlank()) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        viewModel.markGrabbed(item)
                                        onCopy(magnet, "已复制磁力链接")
                                    } else {
                                        viewModel.showMessage("暂无磁力链接，可点击磁力按钮补全")
                                    }
                                },
                                onOpenTorrent = {
                                    item.torrent?.takeIf { it.isNotBlank() }?.let {
                                        viewModel.markGrabbed(item)
                                        onOpenUrl(it)
                                    }
                                },
                                onToggleFavorite = { viewModel.toggleFavorite(item) },
                            )
                        }
                    }
                }
            }
        }

        // 屏幕中下方「一键回到顶部」悬浮按键
        AnimatedVisibility(
            visible = !isWelcomeMode && showBackToTop && state.visibleResults.isNotEmpty() && state.selectedKeys.isEmpty(),
            enter = fadeIn() + scaleIn(initialScale = 0.85f) + slideInVertically { it / 2 },
            exit = fadeOut() + scaleOut(targetScale = 0.85f) + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 86.dp),
        ) {
            Surface(
                onClick = {
                    scope.launch {
                        if (listState.firstVisibleItemIndex > 15) listState.scrollToItem(10)
                        listState.animateScrollToItem(0)
                        userScrolled = false
                    }
                },
                shape = RoundedCornerShape(50),
                shadowElevation = 6.dp,
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.96f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "回到顶部",
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "回到顶部",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        // 底部悬浮批量操作岛（多选模式）
        AnimatedVisibility(
            visible = state.selectedKeys.isNotEmpty(),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            BatchActionIsland(
                selectedCount = state.selectedKeys.size,
                onSelectAll = viewModel::toggleSelectAllVisible,
                onBatchCopy = {
                    val magnets = state.visibleResults
                        .filter { state.selectedKeys.contains(it.canonicalKey()) }
                        .mapNotNull { it.magnet?.takeIf { m -> m.isNotBlank() } }
                    if (magnets.isNotEmpty()) {
                        onCopy(magnets.joinToString("\n"), "已复制 ${magnets.size} 条磁力链接")
                    } else {
                        viewModel.showMessage("所选项暂无磁力链接")
                    }
                },
                onBatchFavorite = {
                    val items = state.visibleResults
                        .filter { state.selectedKeys.contains(it.canonicalKey()) }
                    viewModel.addFavoritesBatch(items)
                    viewModel.clearSelection()
                },
                onExit = viewModel::clearSelection,
            )
        }
    }

    // 筛选抽屉 ModalBottomSheet
    if (showFilterSheet) {
        FilterBottomSheet(
            state = state,
            onDismiss = { showFilterSheet = false },
            onSetSort = viewModel::setSort,
            onToggleOrder = viewModel::toggleSortOrder,
            onSetSize = viewModel::setSizeRange,
            onSetTime = viewModel::setTimeRange,
            onSetType = viewModel::setTypeFilter,
            onSetMatchMode = viewModel::setMatchMode,
            onClearAll = viewModel::clearSecondaryFilters,
        )
    }

    // 详情抽屉 ModalBottomSheet
    detailItem?.let { item ->
        DetailBottomSheet(
            item = item,
            isFavorite = state.favorites.any { it.canonicalKey() == item.canonicalKey() },
            onDismiss = { detailItem = null },
            onOpenMagnet = {
                val m = viewModel.enrichMagnet(item.magnet) ?: item.magnet
                if (!m.isNullOrBlank()) {
                    viewModel.markGrabbed(item)
                    onOpenMagnet(m)
                } else {
                    viewModel.showMessage("暂无磁力链接")
                }
            },
            onCopyMagnet = {
                val m = viewModel.enrichMagnet(item.magnet) ?: item.magnet
                if (!m.isNullOrBlank()) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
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
            onOpenHref = {
                item.href?.takeIf { it.isNotBlank() }?.let(onOpenUrl)
            },
            onCopyHash = { hash ->
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCopy(hash, "已复制完整 InfoHash")
            },
            onToggleFavorite = { viewModel.toggleFavorite(item) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeHomeContent(
    state: UiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onHistoryClick: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onOpenFilters: () -> Unit,
    activeFilterCount: Int,
) {
    val gradientColors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 110.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(60.dp))

        Text(
            text = "BT 资源搜索",
            style = TextStyle(
                brush = Brush.linearGradient(colors = gradientColors),
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
            ),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "聚合 ${state.prefs.enabledSources.size} 个启用源 · 毫秒级去重检索",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(34.dp))

        // 居中悬浮胶囊搜索框
        FloatingSearchBar(
            query = state.query,
            isSearching = false,
            activeFilterCount = activeFilterCount,
            onQueryChange = onQueryChange,
            onSearch = onSearch,
            onCancel = {},
            onClear = { onQueryChange("") },
            onHome = {},
            onOpenFilters = onOpenFilters,
            modifier = Modifier.fillMaxWidth(),
        )

        if (state.history.isNotEmpty()) {
            Spacer(modifier = Modifier.height(28.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "最近搜索",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.history.take(12).forEach { h ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable { onHistoryClick(h) },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        ) {
                            Text(
                                text = h,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "删除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable { onRemoveHistory(h) }
                                    .padding(2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingSearchBar(
    query: String,
    isSearching: Boolean,
    activeFilterCount: Int,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
    onHome: () -> Unit,
    onOpenFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onHome,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "搜索",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索电影、番剧、游戏、资源…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (query.isNotEmpty()) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清空",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            IconButton(
                onClick = onOpenFilters,
                modifier = Modifier.size(36.dp),
            ) {
                if (activeFilterCount > 0) {
                    BadgedBox(
                        badge = {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ) {
                                Text(activeFilterCount.toString(), fontSize = 10.sp)
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "筛选",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "筛选",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            if (isSearching) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .size(36.dp)
                        .clickable(onClick = onCancel),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "取消",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .size(36.dp)
                        .clickable(onClick = onSearch),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "执行搜索",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceChipRow(
    selectedSource: String,
    sourceStatuses: Map<String, SourceStatus>,
    enabledSources: Set<String>,
    totalCount: Int,
    onSelectSource: (String) -> Unit,
) {
    val corner = LocalCornerStyle.current.chipDp.dp

    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "all") {
            val selected = selectedSource == "all"
            FilterChip(
                selected = selected,
                onClick = { onSelectSource("all") },
                shape = RoundedCornerShape(corner),
                label = {
                    Text(
                        text = if (totalCount > 0) "全部 $totalCount" else "全部",
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                },
            )
        }

        items(ALL_SOURCES.filter { enabledSources.contains(it.id) || sourceStatuses.containsKey(it.id) }, key = { it.id }) { src ->
            val st = sourceStatuses[src.id]
            val selected = selectedSource == src.id
            val dotColor = when (st?.state) {
                SourceLoadState.OK -> Color(0xFF10B981)
                SourceLoadState.LOADING -> Color(0xFFF59E0B)
                SourceLoadState.ERROR -> Color(0xFFEF4444)
                else -> Color(0xFF94A3B8)
            }
            FilterChip(
                selected = selected,
                onClick = { onSelectSource(src.id) },
                shape = RoundedCornerShape(corner),
                leadingIcon = {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                },
                label = {
                    val countSuffix = if ((st?.count ?: 0) > 0) " ${st?.count}" else ""
                    Text(
                        text = "${src.label}$countSuffix",
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                },
            )
        }
    }
}

@Composable
private fun FailedSourcesBanner(
    failed: List<SourceStatus>,
    onRetry: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        failed.forEach { st ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                modifier = Modifier.clickable { onRetry(st.id) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重试",
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = "${st.label} 失败 · 点击重试",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun SecondaryFilterRow(
    filterText: String,
    quickFilters: Set<String>,
    activeFilterCount: Int,
    onFilterTextChange: (String) -> Unit,
    onToggleQuickFilter: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 紧凑过滤输入框
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.width(126.dp).height(32.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FilterList,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (filterText.isEmpty()) {
                        Text(
                            text = "结果内筛选",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    }
                    BasicTextField(
                        value = filterText,
                        onValueChange = onFilterTextChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (filterText.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { onFilterTextChange("") },
                    )
                }
            }
        }

        QUICK_FILTER_TAGS.forEach { (id, label) ->
            val active = quickFilters.contains(id)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (active) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                modifier = Modifier
                    .height(32.dp)
                    .clickable { onToggleQuickFilter(id) },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 10.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }

        if (activeFilterCount > 0) {
            TextButton(
                onClick = onClearAll,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(
                    text = "清空筛选 ($activeFilterCount)",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ResultItemCard(
    item: BtItem,
    density: CardDensity,
    isSelected: Boolean,
    isFavorite: Boolean,
    isGrabbed: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onTagClick: (String) -> Unit,
    onPublisherClick: (String) -> Unit,
    onCopyHash: (String) -> Unit,
    onOpenMagnet: () -> Unit,
    onCopyMagnet: () -> Unit,
    onOpenTorrent: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val corner = LocalCornerStyle.current.cardDp.dp
    val isCompact = density == CardDensity.COMPACT
    val sourceMeta = remember(item.source) { ALL_SOURCES.firstOrNull { it.id == item.source } }
    val sourceColor = Color(sourceMeta?.colorHex ?: 0xFF64748B)
    val specTags = remember(item.title) { HashAndFormat.extractSpecTags(item.title).take(5) }
    val sizeText = remember(item.size) { HashAndFormat.fmtSize(item.size) }
    val dateText = remember(item.createdAt) { HashAndFormat.fmtDate(item.createdAt) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(corner))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        shape = RoundedCornerShape(corner),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = if (isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        tonalElevation = if (isCompact) 0.dp else 1.dp,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            // 左侧来源色条
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(sourceColor),
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        horizontal = if (isCompact) 10.dp else 12.dp,
                        vertical = if (isCompact) 8.dp else 11.dp,
                    ),
            ) {
                // 标题行
                Row(verticalAlignment = Alignment.Top) {
                    if (isGrabbed) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.padding(end = 6.dp, top = 2.dp),
                        ) {
                            Text(
                                text = "✓ 已取",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = item.title,
                        style = if (isCompact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (isCompact) 2 else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .alpha(if (isGrabbed) 0.65f else 1f),
                    )
                }

                Spacer(modifier = Modifier.height(if (isCompact) 4.dp else 6.dp))

                // 规格微标签 + 发布者
                if (!isCompact && (specTags.isNotEmpty() || item.publisher.isNotBlank())) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(bottom = 6.dp),
                    ) {
                        specTags.forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.clickable { onTagClick(tag) },
                            ) {
                                Text(
                                    text = tag,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (item.publisher.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = sourceColor.copy(alpha = 0.14f),
                                modifier = Modifier.clickable { onPublisherClick(item.publisher) },
                            ) {
                                Text(
                                    text = item.publisher,
                                    fontSize = 10.sp,
                                    color = sourceColor,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }

                // 元信息行 + 快捷操作
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = sourceMeta?.label ?: item.source,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = sourceColor,
                        )
                        Text(
                            text = sizeText,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (dateText.isNotBlank() && dateText != "—") {
                            Text(
                                text = dateText,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        item.seeders?.let { s ->
                            SeederBadge(seeders = s)
                        }
                        item.infoHash?.takeIf { it.length >= 8 && !isCompact }?.let { hash ->
                            Text(
                                text = "#${hash.take(8)}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onCopyHash(hash) }
                                    .padding(horizontal = 3.dp, vertical = 1.dp),
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        IconButton(
                            onClick = onOpenMagnet,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Link,
                                contentDescription = "打开磁力",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = onCopyMagnet,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "复制磁力",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        if (!item.torrent.isNullOrBlank()) {
                            IconButton(
                                onClick = onOpenTorrent,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "下载种子",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                contentDescription = "收藏",
                                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeederBadge(seeders: Int) {
    val (bg, fg) = when {
        seeders >= 20 -> Color(0xFF10B981).copy(alpha = 0.16f) to Color(0xFF059669)
        seeders >= 5 -> Color(0xFFF59E0B).copy(alpha = 0.16f) to Color(0xFFD97706)
        else -> Color(0xFFEF4444).copy(alpha = 0.16f) to Color(0xFFDC2626)
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
    ) {
        Text(
            text = "↑$seeders",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun BatchActionIsland(
    selectedCount: Int,
    onSelectAll: () -> Unit,
    onBatchCopy: () -> Unit,
    onBatchFavorite: () -> Unit,
    onExit: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "已选 $selectedCount",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            IconButton(onClick = onSelectAll, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.SelectAll, contentDescription = "全选")
            }
            IconButton(onClick = onBatchCopy, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "批量复制磁力")
            }
            IconButton(onClick = onBatchFavorite, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Bookmark, contentDescription = "批量收藏")
            }
            IconButton(onClick = onExit, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "退出多选")
            }
        }
    }
}

@Composable
private fun EmptyResultsPlaceholder(
    hasFilters: Boolean,
    onClearFilters: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(48.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (hasFilters) "当前筛选条件下暂无结果" else "未找到相关资源",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hasFilters) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onClearFilters) {
                    Text("清空所有筛选")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterBottomSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onSetSort: (SortField) -> Unit,
    onToggleOrder: () -> Unit,
    onSetSize: (SizeRange) -> Unit,
    onSetTime: (TimeRange) -> Unit,
    onSetType: (String) -> Unit,
    onSetMatchMode: (MatchMode) -> Unit,
    onClearAll: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "筛选与排序",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onClearAll) {
                    Text("一键清空")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("排序方式", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SortField.entries.forEach { field ->
                    FilterChip(
                        selected = state.sortField == field,
                        onClick = { onSetSort(field) },
                        label = { Text(field.label) },
                    )
                }
                FilterChip(
                    selected = true,
                    onClick = onToggleOrder,
                    label = { Text(if (state.sortOrder == SortOrder.DESC) "↓ 降序" else "↑ 升序") },
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("体积范围", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SizeRange.entries.forEach { sr ->
                    FilterChip(
                        selected = state.sizeRange == sr,
                        onClick = { onSetSize(sr) },
                        label = { Text(sr.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("发布时间", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeRange.entries.forEach { tr ->
                    FilterChip(
                        selected = state.timeRange == tr,
                        onClick = { onSetTime(tr) },
                        label = { Text(tr.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("资源类型", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CATEGORY_TYPES.forEach { t ->
                    FilterChip(
                        selected = state.typeFilter == t,
                        onClick = { onSetType(t) },
                        label = { Text(t) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("匹配模式", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MatchMode.entries.forEach { mm ->
                    FilterChip(
                        selected = state.matchMode == mm,
                        onClick = { onSetMatchMode(mm) },
                        label = { Text(mm.label) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailBottomSheet(
    item: BtItem,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onOpenMagnet: () -> Unit,
    onCopyMagnet: () -> Unit,
    onOpenTorrent: () -> Unit,
    onOpenHref: () -> Unit,
    onCopyHash: (String) -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            DetailRow("来源", ALL_SOURCES.firstOrNull { it.id == item.source }?.label ?: item.source)
            DetailRow("体积", HashAndFormat.fmtSize(item.size))
            DetailRow("时间", HashAndFormat.fmtDate(item.createdAt))
            if (item.publisher.isNotBlank()) DetailRow("发布者", item.publisher)
            item.seeders?.let { DetailRow("做种 / 下载", "$it / ${item.leechers ?: "—"}") }
            item.infoHash?.takeIf { it.isNotBlank() }?.let { hash ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onCopyHash(hash) }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("InfoHash", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = hash.take(16) + "…",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onOpenMagnet,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("打开磁力")
                }
                FilledTonalButton(
                    onClick = onCopyMagnet,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("复制磁力")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.CheckCircle else Icons.Rounded.BookmarkBorder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isFavorite) "已收藏" else "收藏")
                }
                if (!item.torrent.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onOpenTorrent,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("种子文件")
                    }
                }
                if (!item.href.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onOpenHref,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("原网页")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}
