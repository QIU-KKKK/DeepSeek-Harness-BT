package com.qiukkkk.btsearch.ui.screens

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.ExperimentalGraphicsApi
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.FailedSourceInfo
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.ResultsExportUi
import com.qiukkkk.btsearch.data.failedSourceInfos
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.data.HistorySnapshot
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.CATEGORY_TYPES
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.LayoutPage
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.QUICK_FILTER_TAGS
import com.qiukkkk.btsearch.model.SavedFilter
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.model.TimeRange
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.ui.theme.LocalPanelGradient
import com.qiukkkk.btsearch.ui.theme.panelSurface
import com.qiukkkk.btsearch.ui.theme.panelStops
import com.qiukkkk.btsearch.ui.theme.panelFilterColors
import com.qiukkkk.btsearch.ui.theme.LocalBtStatusColors
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 列表滚动 / 拖拽状态快照，供 snapshotFlow + distinctUntilChanged 去重观察。
 * 目的：滚动每像素只让收集协程做一次轻量比较，绝不作为重组 key 重启整个 SearchScreen 的 effect。
 */
private data class ListScrollUiState(
    val index: Int,
    val offset: Int,
    val isScrolling: Boolean,
    val touched: Boolean,
)

/**
 * 「结果列表回顶」条件签名：覆盖所有会改变 [UiState.visibleResults] 内容或顺序的搜索/筛选/排序输入。
 *
 * 任一字段变化都会让 build/rebuild 产出另一批结果，因此列表必须回到顶部，避免停留在旧索引上。
 * 抽成纯函数便于 JVM 单元测试（见 SearchFilterSignatureTest），防止再次漏字段。
 *
 * 注意：`matchMode`（广泛/精准切换会重建结果）与 `filterTokens`（toggleFilterToken 维护的包含/排除词，
 * 和 filterText 一起参与过滤）都必须纳入；`grabbedKeys` 只影响「已取」徽标，不改变结果集，故不纳入。
 */
internal fun searchFilterSignature(
    activeQuery: String,
    selectedSources: Set<String>,
    sortField: SortField,
    sortOrder: SortOrder,
    typeFilter: String,
    fileType: FileType,
    sizeRange: SizeRange,
    timeRange: TimeRange,
    quickFilters: Set<String>,
    filterText: String,
    matchMode: MatchMode,
    filterTokens: Set<String>,
): Int = listOf(
    activeQuery,
    selectedSources,
    sortField,
    sortOrder,
    typeFilter,
    fileType,
    sizeRange,
    timeRange,
    quickFilters,
    filterText,
    matchMode,
    filterTokens,
).hashCode()

/**
 * 阶段 19：结果卡选中语义策略（纯 Kotlin，便于 JVM 测试）。
 *
 * - 普通浏览模式（inMultiSelect=false）不声明任何 selected/stateDescription 语义，
 *   避免每张结果卡都被 TalkBack 读成「未选中」（普通模式根本没有选中状态）；
 * - 仅多选模式（inMultiSelect=true）才声明 selected +「已选中/未选中」。
 */
internal data class ResultSelectionSemantics(
    val selected: Boolean,
    val stateDescription: String,
)

/** 普通模式返回 null（调用方不追加选中语义）；多选模式返回应写入的 selected/stateDescription。 */
internal fun resultSelectionSemantics(
    inMultiSelect: Boolean,
    isSelected: Boolean,
): ResultSelectionSemantics? = if (!inMultiSelect) {
    null
} else {
    ResultSelectionSemantics(
        selected = isSelected,
        stateDescription = if (isSelected) "已选中" else "未选中",
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class,
    ExperimentalGraphicsApi::class,
)
@Composable
fun SearchScreen(
    state: UiState,
    viewModel: MainViewModel,
    onOpenMagnet: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onExportResults: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val searchFocusRequester = remember { FocusRequester() }
    // 底部留白由 BtSearchApp 按胶囊/批量岛的实测高度下发（1.0x 下为 74dp/150dp，大字体下随实际高度增长）。
    val bottomBarClearance = LocalBottomBarClearance.current
    val batchIslandClearance = LocalBatchIslandClearance.current
    // 系统关闭动画时，回顶按钮/批量岛不执行缩放、滑入与淡入淡出过渡，直接挂载或卸载。
    val animationsEnabled = rememberAnimationsEnabled()
    var showFilterSheet by remember { mutableStateOf(false) }
    var showSourcePickerSheet by remember { mutableStateOf(false) }
    var detailItem by remember { mutableStateOf<BtItem?>(null) }
    var isPullRefreshing by remember { mutableStateOf(false) }
    // 这两个标志必须可保存：切到其它 Tab 再回来时若被重置为 false，
    // 恢复出来的列表位置会被「未主动下滑时自动回顶」逻辑拉回顶部，滚动位置就丢了。
    var userTouchedList by rememberSaveable { mutableStateOf(false) }
    var userHasScrolledDown by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(isPullRefreshing, state.isSearching) {
        if (!isPullRefreshing) return@LaunchedEffect
        // 刷新圈跟随真实搜索状态：只有所有来源完成（成功/失败/取消）后才收起，并保留短暂收尾动画。
        if (!state.isSearching) {
            delay(240)
            if (!state.isSearching) isPullRefreshing = false
        }
    }

    // 仅追踪用户真实手指拖拽，避免把 LazyColumn 因 key 锚点产生的布局偏移误判为用户下滑
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> userTouchedList = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> Unit
            }
        }
    }

    // 滚动监听只观察 snapshotFlow，并把去重后的快照交给协程比较：
    // - 滚动偏移不再作为 LaunchedEffect key → 滚动期间 SearchScreen 不重组、effect 不重启；
    // - 只有 userTouchedList / userHasScrolledDown 两个布尔状态真正变化时才写入；
    // - 仍是「用户真实拖动 + 离顶超过 48px」才判定为下滑，回顶归零行为不变。
    LaunchedEffect(listState) {
        snapshotFlow {
            ListScrollUiState(
                index = listState.firstVisibleItemIndex,
                offset = listState.firstVisibleItemScrollOffset,
                isScrolling = listState.isScrollInProgress,
                touched = userTouchedList,
            )
        }
            .distinctUntilChanged()
            .collect { snap ->
                val scrolledDown = userHasScrolledDown ||
                    (snap.touched && (snap.index > 0 || snap.offset > 48))
                if (scrolledDown != userHasScrolledDown) {
                    userHasScrolledDown = scrolledDown
                }
                if (!snap.isScrolling && snap.index == 0 && snap.offset == 0) {
                    if (userTouchedList) userTouchedList = false
                    if (userHasScrolledDown) userHasScrolledDown = false
                }
            }
    }

    val showBackToTop by remember {
        derivedStateOf {
            userHasScrolledDown && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 180)
        }
    }

    // 滑动列表自动收起软键盘
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }

    // 搜索条件或筛选排序变化时回到顶部。
    // 用 rememberSaveable 记录「已生效的条件签名」：Tab 切走再回来（SaveableStateProvider 恢复列表位置）时，
    // 条件未变则跳过，避免每次重新进入组合都强制滚回顶部；只有条件真正变化才回顶并重置下滑标志。
    val filterSignature = remember(
        state.activeQuery,
        state.selectedSources,
        state.sortField,
        state.sortOrder,
        state.typeFilter,
        state.fileType,
        state.sizeRange,
        state.timeRange,
        state.quickFilters,
        state.filterText,
        state.matchMode,
        state.filterTokens,
    ) {
        searchFilterSignature(
            state.activeQuery,
            state.selectedSources,
            state.sortField,
            state.sortOrder,
            state.typeFilter,
            state.fileType,
            state.sizeRange,
            state.timeRange,
            state.quickFilters,
            state.filterText,
            state.matchMode,
            state.filterTokens,
        )
    }
    var appliedFilterSignature by rememberSaveable { mutableStateOf(filterSignature) }
    LaunchedEffect(filterSignature) {
        if (appliedFilterSignature != filterSignature) {
            appliedFilterSignature = filterSignature
            userTouchedList = false
            userHasScrolledDown = false
            listState.scrollToItem(0, 0)
        }
    }

    // 阶段107：流式期间 VM 把新来源批次追加在 visibleResults 末尾（不再冻结、不再显示点击置顶胶囊），
    // 已有首卡与滚动位置不被挤动；整轮完成后 VM 应用最终排序结果。
    // 本 effect 兜底：用户尚未主动拖动离开顶部时，若因同步重建/完成时最终排序等原因列表锚点离开 (0, 0)，
    // 无感拉回最顶部。仅在结果身份/数量或用户交互状态变化时启动；滚动偏移由 snapshotFlow 在协程内观察，
    // 不作为 key，避免滚动每像素重启 effect。用户正在拖动/惯性滑动时不干预。
    LaunchedEffect(
        listState,
        state.visibleResults.firstOrNull()?.canonicalKey(),
        state.visibleResults.size,
        userTouchedList,
        userHasScrolledDown,
    ) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress,
            )
        }
            .distinctUntilChanged()
            .collect { (index, offset, scrolling) ->
                if (!userHasScrolledDown && !userTouchedList && !scrolling &&
                    state.visibleResults.isNotEmpty() &&
                    (index > 0 || offset > 0)
                ) {
                    listState.scrollToItem(0, 0)
                }
            }
    }

    val activeFilterCount = remember(
        state.typeFilter,
        state.fileType,
        state.sizeRange,
        state.timeRange,
        state.matchMode,
        state.quickFilters,
        state.filterText,
    ) {
        var c = 0
        if (state.typeFilter.isNotBlank() && state.typeFilter != "全部") c++
        if (state.fileType != FileType.ALL) c++
        if (state.sizeRange != SizeRange.ALL) c++
        if (state.timeRange != TimeRange.ALL) c++
        if (state.matchMode != MatchMode.BROAD) c++
        if (state.quickFilters.isNotEmpty()) c += state.quickFilters.size
        if (state.filterText.isNotBlank()) c++
        c
    }

    val hasResultsState = state.activeQuery.isNotBlank() ||
        state.isSearching ||
        state.visibleResults.isNotEmpty()

    val favKeys = remember(state.favorites) {
        HashAndFormat.isolateHybrids(state.favorites).filterNot { it.identity.conflict }
            .mapTo(HashSet()) { it.canonicalKey() }
    }
    val highlightKeywords = remember(state.activeQuery, state.filterText) {
        buildList {
            state.activeQuery.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { add(it) }
            state.filterText.trim().split(Regex("\\s+")).filter { it.isNotBlank() && !it.startsWith("-") }.forEach { add(it) }
        }.distinctBy { it.lowercase() }
    }

    // 阶段 48：页面内玻璃浮层（回顶/新结果胶囊、多选批量岛）使用一份「仅主内容」的录制层。
    // 主内容层只包含欢迎页 / 结果列表 / 筛选条，浮层自身位于该层之外的兄弟节点，因此浮层玻璃
    // 引用此层不会形成 RenderNode 自引用循环（曾经引用整页导航层导致 RenderThread 栈溢出）。
    val hasPendingNew = state.pendingNewCount > 0
    val pendingPillVisible = hasResultsState && hasPendingNew && state.selectedKeys.isEmpty()
    val backToTopVisible = hasResultsState && showBackToTop && state.selectedKeys.isEmpty() && !hasPendingNew
    val floatingTopVisible = pendingPillVisible || backToTopVisible
    val batchIslandVisible = state.selectedKeys.isNotEmpty()
    val screenBackdropLayer = rememberGraphicsLayer()
    val screenOrigin = remember { mutableStateOf(Offset.Zero) }
    val needScreenBackdrop = floatingTopVisible || batchIslandVisible

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { screenOrigin.value = it.positionInRoot() }
                .drawWithContent {
                    if (needScreenBackdrop) {
                        screenBackdropLayer.record { this@drawWithContent.drawContent() }
                        drawLayer(screenBackdropLayer)
                    } else {
                        drawContent()
                    }
                },
        ) {
        if (!hasResultsState) {
            WelcomeHomeContent(
                state = state,
                onQueryChange = viewModel::onQueryChange,
                onSearch = {
                    keyboard?.hide()
                    focusManager.clearFocus()
                    viewModel.startSearch()
                },
                onHistoryClick = { h ->
                    keyboard?.hide()
                    focusManager.clearFocus()
                    viewModel.startSearch(h)
                },
                onRemoveHistory = viewModel::removeHistory,
                onClearHistory = viewModel::clearHistory,
                onSetHistoryPinned = viewModel::setHistoryPinned,
                onRetryHistory = viewModel::retryHistoryRead,
                onRetryFavoriteTags = viewModel::retryFavoriteTagsRead,
                onAddFavoriteTag = viewModel::addFavoriteTag,
                onRemoveFavoriteTag = viewModel::removeFavoriteTag,
                onOpenFilters = { showFilterSheet = true },
                activeFilterCount = activeFilterCount,
            )
        } else {
            // 阶段 18：失败源改为「id + 中文名 + 具体错误原因」展示；映射规则见 data/FailedSources.kt。
            val failedInfos = remember(state.sourceStatuses) {
                failedSourceInfos(state.sourceStatuses)
            }

            val bars = LocalBrowseBars.current
            Column(modifier = Modifier.fillMaxSize()) {
                BrowseTopBar(visible = !bars.hidden, animations = animationsEnabled) {
                    // ===== 第 1 行 (~52dp)：极简胶囊搜索框 =====
                    CompactSearchTopRow(
                        query = state.query,
                        isSearching = state.isSearching,
                        activeFilterCount = activeFilterCount,
                        filtersCollapsed = state.filtersCollapsed,
                        resultCount = state.visibleResults.size,
                        failedCount = failedInfos.size,
                        onToggleFilterBar = viewModel::toggleFilterBar,
                        focusRequester = searchFocusRequester,
                        onBackHome = {
                            keyboard?.hide()
                            focusManager.clearFocus()
                            viewModel.goHome()
                        },
                        onQueryChange = viewModel::onQueryChange,
                        onSearch = {
                            keyboard?.hide()
                            focusManager.clearFocus()
                            viewModel.startSearch()
                        },
                        onCancel = viewModel::cancelSearch,
                        onClear = {
                            viewModel.onQueryChange("")
                            runCatching { searchFocusRequester.requestFocus() }
                            keyboard?.show()
                        },
                        onOpenFilters = { showFilterSheet = true },
                    )

                    if (state.activeQuery.isNotBlank() && state.query.trim() != state.activeQuery) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "当前搜索 · " + state.activeQuery,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { viewModel.onQueryChange(state.activeQuery) }) {
                                Text("恢复原词")
                            }
                        }
                    }

                    // 第 1 行正下方紧贴 2dp 进度条（仅搜索中显示，平时不占高度）；
                    // 阶段 39：已有结果时在进度条下补一行「已完成 N/M 个来源…」，不再只有进度条 / 「停止搜索」。
                    if (state.isSearching) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.Transparent,
                            )
                            if (state.visibleResults.isNotEmpty()) {
                                Text(
                                    text = SearchProgressPolicy.progressText(
                                        state.sourceStatuses,
                                        retryingIds = state.retryFallbacks.keys,
                                        activeRetryIds = state.activeRetryIds,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }

                    // ===== 第 2 行 (~38dp)：单行横向可滚极简控制条 =====
                    if (!state.filtersCollapsed) {
                        SlimControlBar(
                            state = state,
                            failedInfos = failedInfos,
                            onSelectSort = { field -> viewModel.selectSort(field) },
                            onSelectFileType = { ft -> viewModel.setFileType(ft) },
                            onOpenSourcePicker = { showSourcePickerSheet = true },
                            onClearSelectedSources = { viewModel.clearSelectedSources() },
                            onToggleMatchMode = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.setMatchMode(
                                    if (state.matchMode == MatchMode.BROAD) MatchMode.PRECISE else MatchMode.BROAD,
                                )
                            },
                            onRetrySource = { id -> viewModel.retrySource(id) },
                            onRetryAllFailed = { viewModel.retryFailedSources() },
                            onClearSecondary = { viewModel.clearSecondaryFilters() },
                            onExportResults = onExportResults,
                        )
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                    )
                }

                // ===== 结果列表 =====
                PullToRefreshBox(
                    isRefreshing = isPullRefreshing,
                    onRefresh = {
                        isPullRefreshing = true
                        userTouchedList = false
                        userHasScrolledDown = false
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.refreshCurrentSearch()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    if (state.visibleResults.isEmpty() && !state.isSearching) {
                        // 阶段 29：统一 EZTV 空态提示条件 —— 搜索正常完成 + EZTV 在实际来源范围内 +
                        // 本轮所有已拉取来源的原始结果总数（state.totalPoolCount，不受二次筛选/精准模式影响）为 0。
                        // 取消（LOADING→IDLE）、全部源失败/请求级失败（无 OK）与无启用源（sourceStatuses 为空）均不显示。
                        val searchCompletedNormally = SearchEmptyHintPolicy.completedWithEmptyEztv(state.sourceStatuses)
                        EmptyResultsPlaceholder(
                            allFailed = SearchEmptyHintPolicy.allSourcesFailed(state.sourceStatuses),
                            failedCount = failedInfos.size,
                            partialCount = failedInfos.count { it.partial },
                            hasStoppedSources = state.sourceStatuses.any { it.state == SourceLoadState.IDLE },
                            onRetry = { viewModel.retryFailedSources() },
                            hasFilters = activeFilterCount > 0,
                            isPreciseMode = state.matchMode == MatchMode.PRECISE,
                            hasSelectedSources = state.selectedSources.isNotEmpty(),
                            totalPoolCount = state.otherSourcesTotalCount,
                            showEztvHint = SearchEmptyHintPolicy.shouldShowEztvHint(
                                selectedSources = state.selectedSources,
                                enabledSources = state.prefs.enabledSources,
                                totalPoolCount = state.totalPoolCount,
                                searchCompletedNormally = searchCompletedNormally,
                            ),
                            onClearFilters = { viewModel.clearSecondaryFilters() },
                            removableFilters = {
                                if (state.totalPoolCount > 0) {
                                    val actions = buildList<Pair<String, () -> Unit>> {
                                        if (state.filterText.isNotBlank()) add("关键词 · " + state.filterText.trim() to { viewModel.setFilterText("") })
                                        QUICK_FILTER_TAGS.forEach { (id, label) ->
                                            if (id in state.quickFilters) add(label to { viewModel.toggleQuickFilter(id) })
                                        }
                                        if (state.sizeRange != SizeRange.ALL) add(state.sizeRange.label to { viewModel.setSizeRange(SizeRange.ALL) })
                                        if (state.timeRange != TimeRange.ALL) add(state.timeRange.label to { viewModel.setTimeRange(TimeRange.ALL) })
                                        if (state.fileType != FileType.ALL) add(state.fileType.label to { viewModel.setFileType(FileType.ALL) })
                                    }
                                    if (actions.isNotEmpty()) {
                                        Spacer(Modifier.height(12.dp))
                                        Text("点击移除单个条件", style = MaterialTheme.typography.labelMedium)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                                            actions.forEach { (label, remove) ->
                                                FilterChip(
                                                    colors = panelFilterColors(),
                                                    selected = true,
                                                    onClick = remove,
                                                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                    trailingIcon = {
                                                        Icon(Icons.Rounded.Close, contentDescription = "移除条件", modifier = Modifier.size(16.dp))
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            onSwitchToBroad = { viewModel.setMatchMode(MatchMode.BROAD) },
                            onClearSelectedSources = { viewModel.clearSelectedSources() },
                        )
                    } else if (state.visibleResults.isEmpty() && state.isSearching) {
                        SearchSkeletonList(
                            progressText = SearchProgressPolicy.progressText(
                                state.sourceStatuses,
                                fallbackTotal = state.prefs.enabledSources.size,
                                retryingIds = state.retryFallbacks.keys,
                                activeRetryIds = state.activeRetryIds,
                            ),
                            density = state.prefs.cardDensity,
                        )
                    } else {
                        // 根内容区已让出系统导航条/IME；这里只需再让出悬浮胶囊（或批量操作岛）的高度。
                        val bottomPad = if (state.selectedKeys.isNotEmpty()) batchIslandClearance else bottomBarClearance
                        val visibleKeys = remember(state.visibleResults) {
                            HashAndFormat.stableItemKeys(state.visibleResults)
                        }
                        // 使用同一个按条目索引的可保存滚动状态。变化的是列数，不把条目重新分块为行。
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val page = LayoutPage.SEARCH
                            val grid = page.usesGrid(state.prefs)
                            val columns = page.visibleColumns(state.prefs, maxWidth.value, LocalDensity.current.fontScale)
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(columns),
                                state = listState,
                                modifier = Modifier.fillMaxSize().browseScroll(listState),
                                contentPadding = PaddingValues(
                                    start = LayoutPage.SIDE_DP.dp,
                                    end = LayoutPage.SIDE_DP.dp,
                                    top = 8.dp,
                                    bottom = bottomPad,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(LayoutPage.GAP_DP.dp),
                                verticalArrangement = Arrangement.spacedBy(
                                    if (state.prefs.cardDensity == CardDensity.COMPACT) 6.dp else 8.dp,
                                ),
                            ) {
                                itemsIndexed(
                                    items = state.visibleResults,
                                    key = { idx, _ -> visibleKeys[idx] },
                                    contentType = { _, _ -> if (grid) "result-grid" else "result" },
                                ) { _, item ->
                                    val key = item.canonicalKey()
                                    val isSelected = key in state.selectedKeys
                                    val isGrabbed = !item.identity.conflict && key in state.grabbedKeys
                                    val inMultiSelect = state.selectedKeys.isNotEmpty()
                                    val copyMagnet: () -> Unit = {
                                        val mag = viewModel.actionMagnet(item)
                                        if (!mag.isNullOrBlank()) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onCopy(mag, "已复制磁力链接")
                                            viewModel.markGrabbed(item)
                                        }
                                    }
                                    if (grid) {
                                        ResourceGridCard(
                                            item = item,
                                            density = state.prefs.cardDensity,
                                            isFavorite = key in favKeys,
                                            favoritesReady = state.canEditFavorites && !item.identity.conflict,
                                            isGrabbed = isGrabbed,
                                            canCopy = item.identity.magnet != null,
                                            onDetails = { detailItem = item },
                                            onToggleFavorite = { viewModel.toggleFavorite(item, state.favoritesSnapshot) },
                                            onCopyMagnet = copyMagnet,
                                            isSelected = isSelected,
                                            inMultiSelect = inMultiSelect,
                                            onToggleSelection = { viewModel.toggleSelect(key) },
                                            highlightKeywords = highlightKeywords,
                                        )
                                    } else {
                                        ResultItemRow(
                                            item = item,
                                            density = state.prefs.cardDensity,
                                            highlightKeywords = highlightKeywords,
                                            isSelected = isSelected,
                                            isGrabbed = isGrabbed,
                                            inMultiSelect = inMultiSelect,
                                            onClick = {
                                                if (inMultiSelect) viewModel.toggleSelect(key) else detailItem = item
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                viewModel.toggleSelect(key)
                                            },
                                            onCopyMagnet = copyMagnet,
                                        )
                                    }
                                }
                            }
                        }
                    }

                }
            }
        }
        }

        CompositionLocalProvider(
            LocalGlassBackdrop provides GlassBackdropState(screenBackdropLayer, screenOrigin),
        ) {
        // 屏幕中下方悬浮胶囊：阶段 39 起「回顶按钮」与「↑ 有 N 条新结果 · 点击置顶」胶囊复用同一位置，
        // 同一时刻只渲染一个（多选模式自动隐藏），不会出现两个胶囊或重复提示。
        // 底部偏移 = 胶囊导航栏实际留白 + 24dp（1.0x 下 74+24=98dp，与原布局一致；大字体下胶囊变高则同步上移）。
        val floatingTopModifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = backToTopClearanceFor(bottomBarClearance))
        val onApplyPendingClick: () -> Unit = {
            // 只有用户点击置顶胶囊才应用 pending 的新结果并滚动到顶部。
            userTouchedList = false
            userHasScrolledDown = false
            viewModel.applyPendingResults()
            scope.launch {
                if (animationsEnabled) listState.animateScrollToItem(0) else listState.scrollToItem(0)
            }
        }
        val onBackToTopClick: () -> Unit = {
            userTouchedList = false
            userHasScrolledDown = false
            scope.launch {
                // 系统关闭动画时直接跳转，不执行滚动动画。
                if (animationsEnabled) listState.animateScrollToItem(0) else listState.scrollToItem(0)
            }
        }
        if (animationsEnabled) {
            AnimatedVisibility(
                visible = floatingTopVisible,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
                modifier = floatingTopModifier,
            ) {
                if (pendingPillVisible) {
                    NewResultsPill(count = state.pendingNewCount, onClick = onApplyPendingClick)
                } else {
                    BackToTopButton(onClick = onBackToTopClick)
                }
            }
        } else if (floatingTopVisible) {
            // 系统关闭动画：直接挂载，不做缩放/淡入淡出。
            if (pendingPillVisible) {
                Box(modifier = floatingTopModifier) {
                    NewResultsPill(count = state.pendingNewCount, onClick = onApplyPendingClick)
                }
            } else {
                BackToTopButton(onClick = onBackToTopClick, modifier = floatingTopModifier)
            }
        }

        // 底部悬浮多选批量操作岛（可见性已提前到主内容层之前计算）
        val batchIslandModifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = BatchIslandBottomMargin)
        val batchIslandContent: @Composable () -> Unit = {
            BatchActionIsland(
                selectedCount = state.selectedKeys.size,
                onSelectAll = { viewModel.toggleSelectAllVisible() },
                onBatchCopy = {
                    val chosen = state.visibleResults.filter { it.canonicalKey() in state.selectedKeys }
                    if (viewModel.copyMagnetBatch(chosen, "暂无可复制的磁力链接", onCopy)) {
                        viewModel.clearSelection()
                    }
                },
                onBatchFavorite = {
                    if (viewModel.requireFavoritesReady()) {
                        val chosen = state.visibleResults.filter { it.canonicalKey() in state.selectedKeys }
                        viewModel.addFavoritesBatch(chosen)
                    }
                },
                onExit = { viewModel.clearSelection() },
            )
        }
        if (animationsEnabled) {
            AnimatedVisibility(
                visible = batchIslandVisible,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = batchIslandModifier,
            ) {
                batchIslandContent()
            }
        } else if (batchIslandVisible) {
            // 系统关闭动画：直接挂载，不做滑入/淡入淡出。
            Box(modifier = batchIslandModifier) {
                batchIslandContent()
            }
        }
        }
    }

    // 筛选抽屉
    if (showFilterSheet) {
        FilterBottomSheet(
            state = state,
            onDismiss = { showFilterSheet = false },
            onFilterTextChange = viewModel::setFilterText,
            onSaveFilter = viewModel::saveCurrentFilter,
            onDeleteFilter = viewModel::deleteSavedFilter,
            onApplyFilter = { filter ->
                if (viewModel.applySavedFilter(filter)) {
                    showFilterSheet = false
                    userTouchedList = false
                    userHasScrolledDown = false
                    // 重新选择同一方案时条件签名不变，也要主动回到列表开头。
                    if (state.visibleResults.isNotEmpty()) scope.launch { listState.scrollToItem(0, 0) }
                }
            },
            onToggleQuickFilter = viewModel::toggleQuickFilter,
            onSetSize = viewModel::setSizeRange,
            onSetTime = viewModel::setTimeRange,
            onSetType = viewModel::setTypeFilter,
            onSetFileType = viewModel::setFileType,
            onSetMatchMode = viewModel::setMatchMode,
            onClearAll = { viewModel.clearSecondaryFilters() },
        )
    }

    // 多选搜索源抽屉
    if (showSourcePickerSheet) {
        SourcePickerBottomSheet(
            state = state,
            onDismiss = { showSourcePickerSheet = false },
            onToggleSource = { id -> viewModel.toggleSelectedSource(id) },
            onSelectOnlySource = { id -> viewModel.selectOnlySource(id) },
            onSelectWithResults = { viewModel.selectSourcesWithResults() },
            onClearSelected = { viewModel.clearSelectedSources() },
        )
    }

    // 详情抽屉
    detailItem?.let { opened ->
        val item = remember(opened, state.visibleResults) {
            HashAndFormat.detailProjection(opened, state.visibleResults)
        }
        val isFav = item.canonicalKey() in favKeys
        DetailBottomSheet(
            item = item,
            isFavorite = isFav,
            favoritesReady = state.canEditFavorites && !item.identity.conflict,
            favoritesReadFailed = state.favoritesReadStatus.canRetry,
            onDismiss = { detailItem = null },
            onToggleFavorite = { viewModel.toggleFavorite(item, state.favoritesSnapshot) },
            onCopyMagnet = {
                val mag = viewModel.actionMagnet(item)
                if (!mag.isNullOrBlank()) {
                    onCopy(mag, "已复制磁力链接")
                    viewModel.markGrabbed(item)
                }
            },
            onOpenMagnet = {
                val mag = viewModel.actionMagnet(item)
                if (!mag.isNullOrBlank()) {
                    viewModel.markGrabbed(item)
                    onOpenMagnet(mag)
                }
            },
            onCopyHash = { hash -> onCopy(hash, "已复制资源标识") },
            onCopyTitle = { title ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCopy(title, "已复制标题")
            },
            onShare = {
                val mag = viewModel.actionMagnet(item)
                val shareContent = buildString {
                    append(item.title)
                    if (item.size != null) {
                        val sz = HashAndFormat.fmtSize(item.size)
                        if (sz.isNotBlank()) append("\n大小：$sz")
                    }
                    if (!mag.isNullOrBlank()) append("\n$mag")
                }
                onShare(shareContent)
            },
            onOpenUrl = onOpenUrl,
            onTagClick = { tag ->
                detailItem = null
                viewModel.setFilterText(tag)
            },
            onPublisherClick = { pub ->
                detailItem = null
                viewModel.startSearch(pub)
            },
        )
    }
}

/** 只绘制背景色，保留原有裁剪、触控、滚动、聚焦和无障碍语义。 */
@Composable
private fun Modifier.themedPanel(): Modifier {
    val scheme = MaterialTheme.colorScheme
    val gradient = LocalPanelGradient.current
    val brush = remember(scheme.surface, scheme.primary, gradient) {
        val stops = scheme.panelStops(gradient)
        if (stops.size == 1) SolidColor(stops.single()) else Brush.horizontalGradient(stops)
    }
    return background(brush)
}

@Composable
private fun CompactSearchTopRow(
    query: String,
    isSearching: Boolean,
    activeFilterCount: Int,
    filtersCollapsed: Boolean,
    resultCount: Int,
    failedCount: Int,
    onToggleFilterBar: () -> Unit,
    focusRequester: FocusRequester,
    onBackHome: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onCancel: () -> Unit,
    onClear: () -> Unit,
    onOpenFilters: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 最小 52dp 而非固定高度：字体放大时允许搜索胶囊随内容长高，不再裁切单行输入/占位文本。
            .heightIn(min = 52.dp)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.panelSurface(),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .themedPanel()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onBackHome,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回欢迎页",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "搜索资源…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            // 输入框本身没有可见标签（占位 Text 是兄弟节点，不算标签）：
                            // 固定 contentDescription，输入后 TalkBack 仍能播报「搜索资源」。
                            .semantics { contentDescription = "搜索资源" },
                    )
                }

                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = onClear,
                        modifier = Modifier.size(48.dp),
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
                    onClick = { if (isSearching) onCancel() else onSearch() },
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (isSearching) Icons.Rounded.Stop else Icons.Rounded.Search,
                        contentDescription = if (isSearching) "停止搜索" else "搜索",
                        tint = if (isSearching) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(2.dp))

        IconButton(
            onClick = onOpenFilters,
            modifier = Modifier.size(48.dp),
        ) {
            if (activeFilterCount > 0) {
                BadgedBox(
                    badge = {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Text(
                                text = activeFilterCount.toString(),
                                fontSize = 10.sp,
                            )
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FilterList,
                        contentDescription = "筛选",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Rounded.FilterList,
                    contentDescription = "筛选",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        val action = if (filtersCollapsed) "展开筛选栏" else "折叠筛选栏"
        val warnings = if (failedCount == 0) "" else "，$failedCount 个来源异常"
        IconButton(
            onClick = onToggleFilterBar,
            modifier = Modifier.size(48.dp).semantics {
                stateDescription = if (filtersCollapsed) "已折叠，$resultCount 条$warnings" else "已展开"
            },
        ) {
            if (filtersCollapsed && failedCount > 0) {
                BadgedBox(badge = { Badge(containerColor = LocalBtStatusColors.current.warning) }) {
                    Icon(Icons.Rounded.ArrowDropDown, action)
                }
            } else {
                Icon(if (filtersCollapsed) Icons.Rounded.ArrowDropDown else Icons.Rounded.KeyboardArrowUp, action)
            }
        }
    }
}

internal enum class ToolbarStep(val label: String) {
    MORE("显示后续筛选项"), START("返回筛选栏开头");

    fun target(offset: Int, maximum: Int, viewport: Int): Int = when (this) {
        START -> 0
        MORE -> (offset + (viewport * 2 / 3).coerceAtLeast(1)).coerceAtMost(maximum)
    }

    companion object {
        fun at(offset: Int, maximum: Int, viewport: Int): ToolbarStep? = when {
            viewport <= 0 || maximum <= 0 || maximum == Int.MAX_VALUE -> null
            offset < maximum -> MORE
            else -> START
        }
    }
}

@Composable
private fun SlimControlBar(
    state: UiState,
    failedInfos: List<FailedSourceInfo>,
    onSelectSort: (SortField) -> Unit,
    onSelectFileType: (FileType) -> Unit,
    onOpenSourcePicker: () -> Unit,
    onClearSelectedSources: () -> Unit,
    onToggleMatchMode: () -> Unit,
    onRetrySource: (String) -> Unit,
    onRetryAllFailed: () -> Unit,
    onClearSecondary: () -> Unit,
    onExportResults: () -> Unit,
) {
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var fileTypeMenuExpanded by remember { mutableStateOf(false) }
    var failedMenuExpanded by remember { mutableStateOf(false) }
    val showExport = ResultsExportUi.isVisible(state.visibleResults.size)
    // 兼容既有重试回调/计数文案：失败源 id 列表由展示列表派生，保证入口与菜单始终同源。
    val failedSources = remember(failedInfos) { failedInfos.map { it.id } }
    val partialCount = failedInfos.count { it.partial }
    val toolbarScroll = rememberScrollState()
    val toolbarScope = rememberCoroutineScope()
    val step by remember(toolbarScroll) {
        derivedStateOf { ToolbarStep.at(toolbarScroll.value, toolbarScroll.maxValue, toolbarScroll.viewportSize) }
    }

    // 外层 Row 不滚动：左侧原有筛选/排序控件放进 weight(1f) 的横向滚动区；
    // 右侧固定区域放置结果计数与导出按钮，不参与滚动，任何字号下都固定可见。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .themedPanel()
            // 最小 48dp：所有筛选/排序胶囊拥有至少 48dp 触控高度，字体放大时可继续随内容长高。
            .heightIn(min = ResultsExportUi.BAR_MIN_HEIGHT_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = ResultsExportUi.BAR_MIN_HEIGHT_DP.dp)
                .horizontalScroll(toolbarScroll)
                .focusGroup()
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        // 0) 失败源入口（阶段 18）：固定在横向滚动区最前（排序胶囊之前），
        // 1.0x / 2.0x 下初始视口无需横滑就能看到完整「⚠ N源失败」。
        // 没有失败源时不渲染、不占位，排序/来源等原有顺序保持不变。
        if (failedSources.isNotEmpty()) {
            val statusColors = LocalBtStatusColors.current
            Box {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColors.warning.copy(alpha = 0.16f),
                    modifier = Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = if (partialCount > 0) "查看未完整返回的来源及原因" else "查看失败源及原因",
                    ) { failedMenuExpanded = true },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .padding(start = 8.dp, end = 2.dp),
                    ) {
                        Text(
                            text = when {
                                partialCount == 0 -> "⚠ ${failedSources.size}源失败"
                                partialCount == failedSources.size -> "⚠ ${partialCount}源部分返回"
                                else -> "⚠ ${failedSources.size - partialCount}源失败 · ${partialCount}源部分返回"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = statusColors.warning,
                            maxLines = 1,
                        )
                        // 向下箭头表示可点开查看失败原因与重试。
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = statusColors.warning,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                DropdownMenu(
                    expanded = failedMenuExpanded,
                    onDismissRequest = { failedMenuExpanded = false },
                    // 限制菜单最大宽度，超长错误原因不会把菜单撑出屏幕。
                    modifier = Modifier.widthIn(max = 320.dp),
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (partialCount > 0) "重试全部异常来源 (${failedSources.size})"
                                    else "一键重试全部失败源 (${failedSources.size})",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        onClick = {
                            failedMenuExpanded = false
                            onRetryAllFailed()
                        },
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                    failedInfos.forEach { info ->
                        DropdownMenuItem(
                            text = {
                                Column(
                                    modifier = Modifier
                                        .widthIn(max = 256.dp)
                                        // 读屏直接朗读「<label>：<error>，点击重试」，不重复朗读子文本。
                                        .clearAndSetSemantics {
                                            contentDescription = "${info.label}：${info.error}，点击重试"
                                        },
                                ) {
                                    // 重试图标与源名同一行：不占 DropdownMenuItem 的 leadingIcon 槽
                                    // （该槽固定约 36dp），2.0x 字号下错误原因能多出约 36dp 宽度，
                                    // 使「服务限流（HTTP 429），请稍后重试」这类短原因两行内完整可读。
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = info.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = info.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            },
                            onClick = {
                                failedMenuExpanded = false
                                onRetrySource(info.id)
                            },
                        )
                    }
                }
            }
        }

        // 1) 排序直选胶囊（原地 DropdownMenu，零二级菜单）
        Box {
            val arrow = if (state.sortOrder == SortOrder.DESC) "↓" else "↑"
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.clickable(role = Role.Button, onClickLabel = "选择排序方式") { sortMenuExpanded = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .padding(start = 10.dp, end = 4.dp),
                ) {
                    Text(
                        text = "${state.sortField.label} $arrow",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            DropdownMenu(
                expanded = sortMenuExpanded,
                onDismissRequest = { sortMenuExpanded = false },
            ) {
                SortField.entries.forEach { field ->
                    val isCurrent = field == state.sortField
                    val hintText = if (isCurrent) {
                        when (field) {
                            SortField.DATE -> if (state.sortOrder == SortOrder.DESC) "↓ 最新" else "↑ 最旧"
                            SortField.SEEDERS -> if (state.sortOrder == SortOrder.DESC) "↓ 最多" else "↑ 最少"
                            SortField.SIZE -> if (state.sortOrder == SortOrder.DESC) "↓ 最大" else "↑ 最小"
                            SortField.NAME -> if (state.sortOrder == SortOrder.ASC) "↑ A→Z" else "↓ Z→A"
                        }
                    } else {
                        null
                    }
                    DropdownMenuItem(
                        text = {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = field.label,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                                if (hintText != null) {
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = hintText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        },
                        onClick = {
                            sortMenuExpanded = false
                            onSelectSort(field)
                        },
                    )
                }
            }
        }

        // 2) 多选来源胶囊（点主体打开 SourcePickerBottomSheet；选中源后右侧是独立的 48dp 清除按钮）
        val hasSourceFilter = state.selectedSources.isNotEmpty()
        val singleSelectedId = if (state.selectedSources.size == 1) state.selectedSources.first() else null
        val singleSelectedStatus = remember(state.sourceStatuses, singleSelectedId) {
            if (singleSelectedId != null) state.sourceStatuses.firstOrNull { it.id == singleSelectedId } else null
        }
        val srcLabel = when (state.selectedSources.size) {
            0 -> "全部源"
            1 -> ALL_SOURCES.find { it.id == singleSelectedId }?.label ?: singleSelectedId.orEmpty()
            else -> "已选 ${state.selectedSources.size} 源"
        }
        val statusColors = LocalBtStatusColors.current
        val dotColor = when {
            !hasSourceFilter -> MaterialTheme.colorScheme.primary
            singleSelectedStatus?.state == SourceLoadState.ERROR -> statusColors.danger
            singleSelectedStatus?.state == SourceLoadState.PARTIAL -> statusColors.warning
            singleSelectedStatus?.state == SourceLoadState.LOADING -> statusColors.warning
            singleSelectedId != null -> sourceColor(singleSelectedId)
            else -> MaterialTheme.colorScheme.primary
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (hasSourceFilter) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = if (hasSourceFilter) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
            } else {
                null
            },
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 主体点击区：只负责打开来源选择器，与右侧清除按钮分开，避免点到边缘误清除。
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "选择搜索源", onClick = onOpenSourcePicker)
                        .padding(start = 9.dp, end = if (hasSourceFilter) 2.dp else 6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = srcLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (hasSourceFilter) FontWeight.Bold else FontWeight.Medium,
                        color = if (hasSourceFilter) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                    )
                    if (!hasSourceFilter) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (hasSourceFilter) {
                    // 独立的 48dp IconButton：视觉仍是 16dp ×，不再嵌套在父点击区里。
                    IconButton(
                        onClick = onClearSelectedSources,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清除所选源",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // 2.5) 广泛 / 精准一键切换单胶囊按钮
        val isPrecise = state.matchMode == MatchMode.PRECISE
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (isPrecise) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            border = if (isPrecise) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
            } else {
                null
            },
            modifier = Modifier.clickable(role = Role.Button, onClickLabel = "切换匹配模式", onClick = onToggleMatchMode),
        ) {
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (isPrecise) "精准" else "广泛",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isPrecise) FontWeight.Bold else FontWeight.Medium,
                    color = if (isPrecise) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                )
            }
        }

        // 2.8) 文件类型直选胶囊（全部/视频/图片/音频/压缩包/文档/软件/游戏）
        Box {
            val hasFileType = state.fileType != FileType.ALL
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (hasFileType) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = if (hasFileType) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                } else {
                    null
                },
                modifier = Modifier
                    .clickable(role = Role.Button, onClickLabel = "选择文件类型") { fileTypeMenuExpanded = true }
                    .semantics { contentDescription = "文件类型，${state.fileType.label}" },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .padding(start = 10.dp, end = 4.dp),
                ) {
                    Text(
                        text = if (hasFileType) state.fileType.label else "类型",
                        modifier = Modifier.clearAndSetSemantics { },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (hasFileType) FontWeight.Bold else FontWeight.Medium,
                        color = if (hasFileType) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ArrowDropDown,
                        contentDescription = null,
                        tint = if (hasFileType) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            DropdownMenu(
                expanded = fileTypeMenuExpanded,
                onDismissRequest = { fileTypeMenuExpanded = false },
            ) {
                FileType.entries.forEach { ft ->
                    val isCur = state.fileType == ft
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = ft.label,
                                fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        },
                        onClick = {
                            fileTypeMenuExpanded = false
                            onSelectFileType(ft)
                        },
                    )
                }
            }
        }

        // 二次筛选清空迷你红色胶囊（阶段 27：仍留在左侧滚动区末尾，不随计数移到右侧）
        if (state.secondaryFilterCount > 0) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                modifier = Modifier.clickable(role = Role.Button, onClick = onClearSecondary),
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "清空 (${state.secondaryFilterCount})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 1,
                    )
                }
            }
        }
        }

        // 右侧固定区域：结果计数 + 导出按钮（在横向滚动区之外，2.0x 字号下计数也固定可见）
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 3) 紧凑结果计数：固定右侧、单行不折行；数字完整显示，不压缩右侧 48dp 导出按钮。
            // 计数区宽度不随箭头出现而变化，避免临界宽度反复触发布局。图标与数字上下排布。
            val direction = step
            val navigation = if (direction == null) Modifier else Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                .clickable(role = Role.Button, onClickLabel = direction.label) {
                    toolbarScope.launch {
                        val target = direction.target(toolbarScroll.value, toolbarScroll.maxValue, toolbarScroll.viewportSize)
                        toolbarScroll.animateScrollTo(target, tween(220))
                    }
                }
            Column(
                modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).then(navigation),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (direction != null) {
                    Icon(
                        imageVector = if (direction == ToolbarStep.MORE) Icons.AutoMirrored.Rounded.ArrowForward
                            else Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "${state.visibleResults.size} 条，${direction.label}",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = "${state.visibleResults.size} 条",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 6.dp, end = 2.dp),
                )
            }

            // 右侧固定导出按钮：仅当有结果时显示，48dp 触控；不随左侧控件横向滚走。
            if (showExport) {
                IconButton(
                    onClick = onExportResults,
                    modifier = Modifier.size(ResultsExportUi.BUTTON_SIZE_DP.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = ResultsExportUi.CONTENT_DESCRIPTION,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ConflictWarning(item: BtItem) {
    if (item.identity.conflict) {
        Text(
            text = HashAndFormat.IDENTITY_CONFLICT,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** 两页共用的网格卡。条目主体与三个 48dp 操作区分离，点击复制或收藏不会触发详情或多选。 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ResourceGridCard(
    item: BtItem,
    density: CardDensity,
    isFavorite: Boolean,
    isGrabbed: Boolean,
    canCopy: Boolean,
    onDetails: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCopyMagnet: () -> Unit,
    favoritesReady: Boolean = true,
    isSelected: Boolean = false,
    inMultiSelect: Boolean = false,
    onToggleSelection: (() -> Unit)? = null,
    highlightKeywords: List<String> = emptyList(),
    favoriteActionModifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val compact = density == CardDensity.COMPACT && LocalDensity.current.fontScale < 1.5f
    val titleLines = if (compact) 2 else 3
    val source = remember(item.source) { ALL_SOURCES.firstOrNull { it.id == item.source } }
    val size = remember(item.size) { HashAndFormat.fmtSize(item.size).ifBlank { "大小未知" } }
    val heading = remember(item.title, highlightKeywords, colors.primary) {
        buildHighlightedTitle(item.title, highlightKeywords, colors.primary.copy(alpha = 0.16f), colors.primary)
    }
    val selection = resultSelectionSemantics(inMultiSelect, isSelected)
    val tapLabel = when {
        !inMultiSelect -> "查看详情"
        isSelected -> "取消选择"
        else -> "选择"
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LocalCornerStyle.current.cardDp.dp),
        color = if (isSelected) colors.primaryContainer.copy(alpha = 0.42f) else colors.surfaceContainerLow,
        border = if (isSelected) BorderStroke(1.5.dp, colors.primary)
            else BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .combinedClickable(
                        role = Role.Button,
                        onClickLabel = tapLabel,
                        onClick = if (inMultiSelect && onToggleSelection != null) onToggleSelection else onDetails,
                        onLongClickLabel = if (onToggleSelection != null) "多选" else null,
                        onLongClick = onToggleSelection?.let { toggle ->
                            {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                toggle()
                            }
                        },
                    )
                    .then(
                        if (selection == null) Modifier else Modifier.semantics {
                            selected = selection.selected
                            stateDescription = selection.stateDescription
                        },
                    )
                    .padding(horizontal = 12.dp)
                    .padding(top = if (compact) 8.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(7.dp).background(Color(source?.colorHex ?: 0xFF64748B), CircleShape))
                    Text(
                        source?.label ?: item.source,
                        modifier = Modifier.weight(1f),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isSelected) {
                        Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp), tint = colors.primary)
                    }
                }
                Text(
                    text = heading,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    minLines = titleLines,
                    maxLines = titleLines,
                    overflow = TextOverflow.Ellipsis,
                )
                ConflictWarning(item)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = size,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isGrabbed) {
                        Text("已取", style = MaterialTheme.typography.labelSmall, color = LocalBtStatusColors.current.success)
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                IconButton(onClick = onToggleFavorite, enabled = favoritesReady, modifier = favoriteActionModifier.size(48.dp)) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = if (!favoritesReady) "暂时无法修改收藏" else if (isFavorite) "取消收藏" else "收藏",
                        tint = if (!favoritesReady) colors.onSurface.copy(alpha = 0.38f)
                            else if (isFavorite) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
                IconButton(onClick = onCopyMagnet, enabled = canCopy, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.ContentCopy, "复制磁力", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDetails, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.MoreVert, "查看详情与更多操作", modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ResultItemRow(
    item: BtItem,
    density: CardDensity,
    highlightKeywords: List<String>,
    isSelected: Boolean,
    isGrabbed: Boolean,
    inMultiSelect: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopyMagnet: () -> Unit,
) {
    val cornerStyle = LocalCornerStyle.current
    val shape = RoundedCornerShape(cornerStyle.cardDp)
    val statusColors = LocalBtStatusColors.current
    val accentColor = sourceColor(item.source)
    val isCompact = density == CardDensity.COMPACT
    // 已生效字号倍率（系统 × 应用，封顶 2.0x）：大字体下紧凑卡也允许标题占两行，避免只看到半行标题。
    val fontScale = LocalDensity.current.fontScale
    val titleMaxLines = if (!isCompact || fontScale >= 1.5f) 2 else 1
    var copiedFlash by remember { mutableStateOf(false) }

    LaunchedEffect(copiedFlash) {
        if (copiedFlash) {
            delay(1500)
            copiedFlash = false
        }
    }

    val specTags = remember(item.title, isCompact) {
        HashAndFormat.extractSpecTags(item.title).take(if (isCompact) 1 else 2)
    }
    val sourceLabel = remember(item.source) {
        ALL_SOURCES.firstOrNull { it.id == item.source }?.label ?: item.source
    }
    val sizeText = remember(item.size) {
        if (item.size != null) HashAndFormat.fmtSize(item.size) else ""
    }
    val dateShort = remember(item.createdAt) {
        if (!item.createdAt.isNullOrBlank()) HashAndFormat.fmtShortDate(item.createdAt) else ""
    }
    val hasMagnet = item.identity.magnet != null
    val highlightBg = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val highlightTextColor = MaterialTheme.colorScheme.primary
    val annotatedTitle = remember(item.title, highlightKeywords, highlightBg, highlightTextColor) {
        buildHighlightedTitle(
            title = item.title,
            keywords = highlightKeywords,
            highlightBg = highlightBg,
            highlightColor = highlightTextColor,
        )
    }
    val clickLabel = if (inMultiSelect) {
        if (isSelected) "取消选择" else "选择"
    } else {
        "查看详情"
    }
    // 阶段 19：仅多选模式声明选中语义；普通浏览模式 selectionSemantics == null，不追加任何选中状态。
    val selectionSemantics = resultSelectionSemantics(inMultiSelect, isSelected)

    Surface(
        shape = shape,
        // 选中：主色容器底 + 主色描边 + 右侧 ✓ 徽标（不只靠颜色）；
        // 已取：不再对整行做 alpha 降透明度（避免次要文字对比度跌破 4.5:1），
        // 改为 1dp 中性描边 + 实心「✓已取」徽标表达状态，正文保持完整不透明度。
        color = when {
            isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = when {
            isSelected -> BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary)
            isGrabbed -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            else -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // 左侧 3dp 来源色细条用绘制而非子节点：跟随卡片实际高度（字体放大换行时也铺满），
                // 同时避免 IntrinsicSize.Min 固有高度测量把多行标题裁成单行。
                .drawBehind {
                    drawRect(
                        color = accentColor,
                        topLeft = Offset.Zero,
                        size = Size(width = 3.dp.toPx(), height = size.height),
                    )
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 卡片主体点击区（仅标题 + 元信息）：右侧复制按钮是独立兄弟节点，
            // 点复制只触发复制，不会落到父级「查看详情 / 多选」上。
            // 多选模式下补充 onClickLabel / onLongClickLabel 与 selected + stateDescription 语义。
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .combinedClickable(
                        onClickLabel = clickLabel,
                        onLongClickLabel = "多选",
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                    .then(
                        if (selectionSemantics != null) {
                            Modifier.semantics {
                                selected = selectionSemantics.selected
                                stateDescription = selectionSemantics.stateDescription
                            }
                        } else {
                            Modifier
                        }
                    )
                    .padding(
                        start = 13.dp,
                        end = 6.dp,
                        top = if (isCompact) 7.dp else 10.dp,
                        bottom = if (isCompact) 7.dp else 10.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(if (isCompact) 4.dp else 5.dp),
                ) {
                    Text(
                        text = annotatedTitle,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = titleMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ConflictWarning(item)

                    // 元信息自适应换行：旧实现把所有字段塞进一个 Row，2.0x 字号 / 360dp 窄屏下
                    // 靠后的规格字标与「✓已取」会被挤出屏幕，来源/日期也可能被截成 0 宽。
                    // 改用 FlowRow：1.0x 下所有字段仍排在同一行（间距与旧 Row 一致，布局不变）；
                    // 字号放大或来源名较长时按可用宽度自动折到下一行，不重叠、不挤出、不删减任何信息。
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        // 来源色点 + 来源名（来源名是单 token，超宽时在可用宽度内省略）
                        // 当前 Compose BOM 的 FlowRow 没有 itemVerticalAlignment 参数，
                        // 改为每个字段用 FlowRowScope.align(CenterVertically) 行内垂直居中。
                        Row(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(accentColor),
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = sourceLabel,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // 大小
                        if (sizeText.isNotBlank()) {
                            Text(
                                text = sizeText,
                                modifier = Modifier.align(Alignment.CenterVertically),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }

                        // 三色做种数
                        if (item.seeders != null && item.seeders > 0) {
                            Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                                SeederBadge(seeders = item.seeders)
                            }
                        }

                        // 日期
                        if (dateShort.isNotBlank()) {
                            Text(
                                text = dateShort,
                                modifier = Modifier.align(Alignment.CenterVertically),
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                maxLines = 1,
                            )
                        }

                        // 极简无边框规格字标（最多 2 个）
                        specTags.forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    text = tag,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }

                        if (isGrabbed) {
                            // 实心语义色徽标：浅色主题下近白字 ≥ 4.5:1，深色主题下深色字高对比；
                            // 不再依赖整行降透明度来表达「已取」。
                            Surface(
                                modifier = Modifier.align(Alignment.CenterVertically),
                                shape = RoundedCornerShape(4.dp),
                                color = statusColors.success,
                                contentColor = MaterialTheme.colorScheme.surface,
                            ) {
                                Text(
                                    text = "✓已取",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.surface,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 右侧：多选选中时显示形状徽标（✓ 圆点）；复制按钮独立 48dp 命中容器（视觉 38dp 圆底）。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 4.dp),
            ) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(2.dp))
                }
                if (hasMagnet) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = "复制磁力链接",
                                onClick = {
                                    copiedFlash = true
                                    onCopyMagnet()
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (copiedFlash) {
                                statusColors.success.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (copiedFlash) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = "复制磁力",
                                    tint = if (copiedFlash) statusColors.success else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeederBadge(seeders: Int) {
    val statusColors = LocalBtStatusColors.current
    val color = when {
        seeders >= 50 -> statusColors.success
        seeders >= 10 -> statusColors.warning
        else -> statusColors.danger
    }
    Text(
        text = "↑$seeders",
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        maxLines = 1,
    )
}

/**
 * 来源身份色：统一取自 [ALL_SOURCES] 的 `SourceMeta.colorHex`（唯一数据源），
 * 不再在 UI 层维护第二套 22 色表；未知来源回退中性蓝。
 */
private fun sourceColor(sourceId: String): Color =
    ALL_SOURCES.firstOrNull { it.id.equals(sourceId, ignoreCase = true) }
        ?.let { Color(it.colorHex) }
        ?: Color(0xFF3B82F6)

private fun formatCompactDate(raw: String): String {
    val s = raw.trim()
    if (s.isBlank()) return ""
    // 2025-12-20... -> 12-20 或 YYYY-MM-DD
    if (s.length >= 10 && s[4] == '-' && s[7] == '-') {
        return s.substring(5, 10)
    }
    return s.take(10)
}

/**
 * 阶段 44：欢迎页「悬浮底部导航覆盖滚动内容」布局策略（纯逻辑、无 Android 依赖，便于 JVM 单测）。
 *
 * 交互期望（按用户反馈修正阶段 38 的实现）：底部导航栏是悬浮胶囊，应当像常见的 floating nav 一样
 * 直接「盖在」滚动内容之上——内容从胶囊下方滚过、由胶囊自然覆盖即可。阶段 38 把 clearance 作为
 * `verticalScroll` 外侧的底部 padding，缩小了滚动视口本身：最近搜索 chips 还没滚到胶囊位置就被视口
 * 提前裁掉（视觉上像「还没碰到导航栏就被遮挡」），因此阶段 44 撤销视口内缩：
 *  - 滚动视口铺满 Scaffold 内容区底部（视口底边 = 内容区高），内容可延伸到胶囊区域被其覆盖；
 *  - 滚动内容末尾保留 `clearance + 36dp` 让位（clearance = 胶囊高 + 14dp 底部外边距 + 8dp 呼吸间距），
 *    滚到底时最后一项完整露在胶囊上方：最后一项底边与胶囊顶边之间恒有 8 + 36 = 44dp。
 *
 * 坐标系：除注明 px 的函数外均为 dp，y 轴以「Scaffold 内容区顶部」（已扣除状态栏等系统 insets）为 0。
 */
internal object WelcomeViewportPolicy {
    /** 滚动内容末尾在 clearance 之上额外保留的呼吸间距。 */
    val ContentBottomBreath: Dp = 36.dp

    /** 胶囊与滚动内容底边之间的呼吸间距，已包含在 [pillBarClearanceFor] 的 clearance 中。 */
    val BarBreathGap: Dp = 8.dp

    /**
     * 滚动视口底部内缩量恒为 0：视口必须铺满到内容区底部，内容才能从悬浮导航栏下方滚过、
     * 由导航栏覆盖（阶段 38 的非零内缩会让内容在碰到胶囊前就被视口裁掉）。
     */
    fun viewportBottomInset(): Dp = 0.dp

    /** 滚动内容末尾 padding = clearance + 36dp 呼吸间距（负 clearance 钳制到 0）。 */
    fun contentBottomPadding(clearance: Dp): Dp = clearance.coerceAtLeast(0.dp) + ContentBottomBreath

    /** 滚动视口底边 y（dp）= 内容区高（视口不再因胶囊而缩小）。 */
    fun viewportBottomDp(contentHeightDp: Float): Float = contentHeightDp.coerceAtLeast(0f)

    /**
     * 胶囊顶边 y（dp）。
     * clearance = 胶囊高 + PillBottomMargin(14dp) + BarBreathGap(8dp)，
     * 因此胶囊顶边 = 内容区高 - (clearance - BarBreathGap)。
     */
    fun pillTopDp(contentHeightDp: Float, clearanceDp: Float): Float =
        (contentHeightDp - (clearanceDp.coerceAtLeast(BarBreathGap.value) - BarBreathGap.value)).coerceAtLeast(0f)

    /**
     * 视口底边是否进入胶囊区域（同一坐标系 px）：进入即表示内容从悬浮导航栏下方滚过、被导航栏覆盖，
     * 这是阶段 44 期望的悬浮覆盖效果（而不是视口提前裁切）。
     */
    fun viewportExtendsBehindPill(viewportBottomPx: Float, pillTopPx: Float): Boolean =
        viewportBottomPx > pillTopPx

    /**
     * 滚到底时最后一项的底边 y（dp）= 内容区高 - (clearance + 36dp 末尾让位)。
     * 它必须小于 [pillTopDp]，差额恒为 BarBreathGap + ContentBottomBreath = 44dp。
     */
    fun lastItemBottomAtScrollEndDp(contentHeightDp: Float, clearanceDp: Float): Float =
        (contentHeightDp - contentBottomPadding(clearanceDp.dp).value).coerceAtLeast(0f)
}

/** 将数量与允许清空的版本绑定到打开弹窗时的同一个快照。 */
@Composable
internal fun HistoryClearDialog(
    confirmed: HistorySnapshot,
    onDismiss: () -> Unit,
    onConfirm: (HistorySnapshot) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("清空最近搜索？") },
        text = { Text("将删除 ${confirmed.clearCount} 条非置顶记录。置顶搜索和收藏标签会保留。") },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm(confirmed)
            }) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomeHomeContent(
    state: UiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onHistoryClick: (String) -> Unit,
    onRemoveHistory: (String) -> Unit,
    onClearHistory: (HistorySnapshot) -> Unit,
    onSetHistoryPinned: (String, Boolean) -> Unit,
    onRetryHistory: () -> Unit,
    onRetryFavoriteTags: () -> Unit,
    onAddFavoriteTag: (String) -> Unit,
    onRemoveFavoriteTag: (String, Long) -> Unit,
    onOpenFilters: () -> Unit,
    activeFilterCount: Int,
) {
    var clearHistorySnapshot by remember { mutableStateOf<HistorySnapshot?>(null) }
    clearHistorySnapshot?.let { confirmed ->
        HistoryClearDialog(confirmed, onDismiss = { clearHistorySnapshot = null }, onConfirm = onClearHistory)
    }
    val history = state.historySnapshot
    val orderedHistory = remember(history) { history.visible }
    val queryFocus = remember { FocusRequester() }
    val menuFocus = remember(orderedHistory) { orderedHistory.associateWith { FocusRequester() } }
    val tagFocus = remember(state.favoriteTags) { state.favoriteTags.associateWith { FocusRequester() } }
    var afterTagDelete by remember { mutableStateOf<Pair<String, String?>?>(null) }
    LaunchedEffect(state.favoriteTags, afterTagDelete, state.favoriteTagsReadFailed) {
        val (removed, neighbor) = afterTagDelete ?: return@LaunchedEffect
        if (state.favoriteTagsReadFailed) {
            afterTagDelete = null
        } else if (removed !in state.favoriteTags) {
            (neighbor?.let(tagFocus::get) ?: tagFocus.values.firstOrNull() ?: queryFocus).requestFocus()
            afterTagDelete = null
        }
    }
    var focusAfterDelete by remember { mutableStateOf<Pair<String, String?>?>(null) }
    LaunchedEffect(orderedHistory, focusAfterDelete, state.historyReadFailed) {
        val (removed, neighbor) = focusAfterDelete ?: return@LaunchedEffect
        if (state.historyReadFailed) {
            focusAfterDelete = null
        } else if (removed !in orderedHistory) {
            // 操作成功后聚焦原来的下一项，删除末项时退到上一项。列表已空时回到搜索框。
            val request = neighbor?.let(menuFocus::get) ?: menuFocus.values.firstOrNull() ?: queryFocus
            request.requestFocus()
            focusAfterDelete = null
        }
    }
    val gradientColors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.tertiary,
        MaterialTheme.colorScheme.secondary,
    )
    // 欢迎页底部避让跟随胶囊实际高度：1.0x 下内容末尾让位 = clearance 74dp（胶囊高 + 14dp 外边距 +
    // 8dp 呼吸）+ 36dp 呼吸间距 = 110dp；大字体下胶囊变高时让位同步增大。
    val bottomBarClearance = LocalBottomBarClearance.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 阶段 44：视口铺满到内容区底部（不做视口内缩）——最近搜索等内容从悬浮底部导航栏下方滚过、
            // 由导航栏覆盖；不会在还没碰到导航栏时就被滚动视口提前裁掉。
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            // 末尾让位 = clearance + 36dp 呼吸：滚到底时最后一项完整露在悬浮胶囊上方（间隙 8 + 36 = 44dp）。
            .padding(bottom = WelcomeViewportPolicy.contentBottomPadding(bottomBarClearance)),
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

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.panelSurface(),
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .themedPanel()
                    // 最小 52dp；字体放大时随输入行长高；所有图标按钮均为 48dp 命中目标。
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (state.query.isEmpty()) {
                        Text(
                            text = "搜索影视、动画、游戏、软件…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(queryFocus),
                    )
                }
                if (state.query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "清空",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(onClick = onOpenFilters, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "筛选",
                        tint = if (activeFilterCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
                // 外层 48dp 命中容器承担 clickable 与涟漪，内层保持 36dp 视觉圆钮。
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "搜索",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }

        val goldColor = LocalBtStatusColors.current.star
        if (state.favoriteTagsReadFailed) {
            TextButton(onClick = onRetryFavoriteTags) { Text("收藏标签暂不可用，重新读取") }
        } else if (state.favoriteTags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(28.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = goldColor,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "收藏标签",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.favoriteTags.forEachIndexed { index, tag ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(0.8.dp, goldColor.copy(alpha = 0.45f)),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 主体点击区：只负责用该收藏标签发起搜索；右侧移出按钮独立 48dp，不再嵌套。
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .heightIn(min = 48.dp)
                                    .clickable(role = Role.Button, onClickLabel = "搜索该收藏标签") { onHistoryClick(tag) }
                                    .padding(start = 12.dp, end = 4.dp),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = {
                                    val neighbor = state.favoriteTags.getOrNull(index + 1) ?: state.favoriteTags.getOrNull(index - 1)
                                    afterTagDelete = tag to neighbor
                                    onRemoveFavoriteTag(tag, state.favoriteTagsAddedAt[tag] ?: 0L)
                                },
                                modifier = Modifier.size(48.dp).focusRequester(tagFocus.getValue(tag)),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "移出收藏标签 $tag",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (state.historyReadFailed) {
            TextButton(onClick = onRetryHistory) { Text("最近搜索暂不可用，重新读取") }
        } else if (orderedHistory.isNotEmpty()) {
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
                Spacer(modifier = Modifier.weight(1f))
                // 48dp 触控容器：文字保持原字号，点击区向上/向下扩展。
                if (history.clearCount > 0) {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button, onClickLabel = "清空最近搜索") { clearHistorySnapshot = history }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "清空",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                orderedHistory.forEachIndexed { index, kw ->
                    val isPinned = kw in history.pinned
                    val favoriteTag = state.favoriteTags.firstOrNull { it.equals(kw, true) }
                    val isFavorite = favoriteTag != null
                    var menuExpanded by remember(kw) { mutableStateOf(false) }

                    Box {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (isPinned) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // 主体点击区：用该关键词发起搜索；「更多操作」是独立 48dp IconButton。
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .heightIn(min = 48.dp)
                                        .clickable(role = Role.Button, onClickLabel = "搜索该关键词") { onHistoryClick(kw) }
                                        .padding(start = if (isPinned) 10.dp else 14.dp, end = 2.dp),
                                ) {
                                    if (isPinned) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = "已置顶",
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                    }
                                    Text(
                                        text = kw,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isPinned) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier.size(48.dp).focusRequester(menuFocus.getValue(kw)),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "更多操作，$kw",
                                        tint = if (isPinned) {
                                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (isPinned) "取消置顶" else "置顶") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.PushPin,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onSetHistoryPinned(kw, !isPinned)
                                },
                            )
                            DropdownMenuItem(
                                enabled = !state.favoriteTagsReadFailed,
                                text = { Text(if (isFavorite) "移出收藏标签" else "收藏到标签") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    if (favoriteTag != null) {
                                        onRemoveFavoriteTag(favoriteTag, state.favoriteTagsAddedAt[favoriteTag] ?: 0L)
                                    } else onAddFavoriteTag(kw)
                                },
                            )
                            if (!isPinned) {
                                DropdownMenuItem(
                                    text = { Text("删除") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        val neighbor = orderedHistory.getOrNull(index + 1) ?: orderedHistory.getOrNull(index - 1)
                                        focusAfterDelete = kw to neighbor
                                        onRemoveHistory(kw)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 回到顶部悬浮按钮。外层 48dp 命中容器承担 clickable 与涟漪，内层保持 42dp 视觉圆钮。
 * 单独抽成 Composable，供「有动画（AnimatedVisibility）」与「系统关闭动画（直接挂载）」两条分支共用。
 */
@Composable
private fun BackToTopButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlassFloatingContainer(
            modifier = Modifier.size(42.dp),
            shape = CircleShape,
            cornerRadius = 21.dp,
            elevation = 6.dp,
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = "回到顶部",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
    }
}

/**
 * 阶段 39：「↑ 有 N 条新结果 · 点击置顶」胶囊（复用原回顶悬浮位置，替代回顶圆钮渲染，不新增第二个胶囊）。
 * 流式期间 visibleItems 被冻结、新结果只累计到 pendingNewCount；只有点击本胶囊才应用新结果并滚回顶部。
 */
@Composable
private fun NewResultsPill(
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClickLabel = "置顶并查看新结果", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlassFloatingContainer(
            shape = RoundedCornerShape(24.dp),
            cornerRadius = 24.dp,
            elevation = 8.dp,
        ) {
            Text(
                text = "↑ 有 $count 条新结果 · 点击置顶",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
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
    val metrics = LocalBottomBarMetrics.current
    val fontScale = LocalDensity.current.fontScale
    // 两侧外边距只收窄可用宽度（单行岛体仍按内容包宽居中，1.0x 外观不变），
    // 保证 2.0x 下即使切换排布也离屏幕边缘至少 12dp。
    BoxWithConstraints(
        modifier = Modifier.padding(horizontal = BatchIslandHorizontalMarginDp.dp),
    ) {
        val stacked = batchIslandNeedsStackedLayout(
            availableWidthDp = maxWidth.value,
            selectedCount = selectedCount,
            fontScale = fontScale,
        )
        GlassFloatingContainer(
            // 上报岛体实测高度（含内置 padding，不含外层 86dp 定位偏移与横向外边距），
            // 单行 → 两行切换导致岛体变高时，BtSearchApp 推导的底部留白同步增大。
            modifier = Modifier.onSizeChanged { metrics.batchIslandHeightPx = it.height },
            shape = RoundedCornerShape(28.dp),
            cornerRadius = 28.dp,
            elevation = 14.dp,
        ) {
            if (stacked) {
                // 两行排布：计数独占首行（单行省略，不挤占操作按钮），四个操作按钮居中排在第二行。
                // 360dp / 2.0x 下计数约 127dp、按钮行 48×4+6×3=210dp，岛体包宽约 234dp，不会贴边或超出屏幕。
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "已选 $selectedCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                    BatchActionButtons(
                        onSelectAll = onSelectAll,
                        onBatchCopy = onBatchCopy,
                        onBatchFavorite = onBatchFavorite,
                        onExit = onExit,
                    )
                }
            } else {
                Row(
                    // 48dp 图标按钮 + 上下各 4dp = 1.0x 下岛体 56dp（56 + 86 + 8 = 150dp，与基准常量匹配）。
                    // 大字体下「已选 N」行高可能超过 48dp，岛体实际变高由 onSizeChanged 上报，页面底部留白同步增大。
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 计数单行省略并参与剩余宽度分配：即使极端情况下仍走单行，也不会把操作按钮挤出屏幕。
                    Text(
                        text = "已选 $selectedCount",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(horizontal = 6.dp),
                    )
                    BatchActionButtons(
                        onSelectAll = onSelectAll,
                        onBatchCopy = onBatchCopy,
                        onBatchFavorite = onBatchFavorite,
                        onExit = onExit,
                    )
                }
            }
        }
    }
}

/** 批量岛的四个操作按钮；单行/两行排布共用，间距与触控尺寸保持一致。 */
@Composable
private fun BatchActionButtons(
    onSelectAll: () -> Unit,
    onBatchCopy: () -> Unit,
    onBatchFavorite: () -> Unit,
    onExit: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(onClick = onSelectAll, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.SelectAll, contentDescription = "全选")
        }
        IconButton(onClick = onBatchCopy, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "批量复制磁力")
        }
        IconButton(onClick = onBatchFavorite, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Bookmark, contentDescription = "批量收藏")
        }
        IconButton(onClick = onExit, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Close, contentDescription = "退出多选")
        }
    }
}

@Composable
private fun EmptyResultsPlaceholder(
    allFailed: Boolean,
    failedCount: Int,
    partialCount: Int,
    hasStoppedSources: Boolean,
    onRetry: () -> Unit,
    hasFilters: Boolean,
    isPreciseMode: Boolean,
    hasSelectedSources: Boolean,
    totalPoolCount: Int,
    showEztvHint: Boolean,
    removableFilters: @Composable () -> Unit,
    onClearFilters: () -> Unit,
    onSwitchToBroad: () -> Unit,
    onClearSelectedSources: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        // 阶段 28：不设固定高度；2.0x 字号或小屏下内容超出时改为可纵向滚动，避免提示/按钮被裁剪。
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = if (allFailed) Icons.Rounded.Refresh else Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.size(48.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            val emptyText = when {
                allFailed -> "所有搜索源均请求失败"
                hasStoppedSources -> "有来源已停止，暂无可显示的结果"
                hasSelectedSources && totalPoolCount > 0 -> "当前所选源暂无结果，其他源共有 $totalPoolCount 条"
                hasSelectedSources -> "当前所选源暂无结果"
                hasFilters -> "当前筛选条件下暂无结果"
                failedCount > 0 -> "已响应的来源暂未找到相关资源"
                else -> "未找到相关资源"
            }
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (failedCount > 0) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (partialCount > 0) "$failedCount 个来源未完整返回，点按上方提示可查看原因"
                        else "$failedCount 个来源请求失败，点按上方失败提示可查看原因",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(onClick = onRetry) { Text(if (partialCount > 0) "重试异常来源" else "重试失败源") }
                if (allFailed) return@Column
            }
            // 阶段 28：与插件/桌面端统一文案；仅正常空结果且 EZTV 参与时显示，允许换行、居中、全文可读。
            if (showEztvHint) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "提示：EZTV 只收录最新 100 条，旧剧集可能不在列表中；可切换其他来源或稍后重试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                )
            }
            if (hasSelectedSources) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onClearSelectedSources) {
                    Text("查看全部源")
                }
            }
            if (isPreciseMode) {
                Spacer(modifier = Modifier.height(10.dp))
                FilledTonalButton(onClick = onSwitchToBroad) {
                    Text("切到广泛模式")
                }
            }
            removableFilters()
            if (hasFilters) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onClearFilters) {
                    Text("清空所有筛选")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SourcePickerBottomSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onToggleSource: (String) -> Unit,
    onSelectOnlySource: (String) -> Unit,
    onSelectWithResults: () -> Unit,
    onClearSelected: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptic = LocalHapticFeedback.current
    val statusColors = LocalBtStatusColors.current
    val isAllMode = state.selectedSources.isEmpty()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.panelSurface(),
        modifier = Modifier.statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .themedPanel()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            // 顶部标题行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "选择搜索源",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onSelectWithResults,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("仅看有结果", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onClearSelected,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("全部源", style = MaterialTheme.typography.labelMedium)
                }
            }

            // 副提示小字
            Text(
                text = "单击多选实时生效 · 长按仅看该源",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(12.dp))

            // 主体 2 列网格（支持滚动适配 22 个搜索源）
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                ALL_SOURCES.chunked(2).forEach { rowSources ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowSources.forEach { src ->
                            val status: SourceStatus? = state.sourceStatuses.firstOrNull { it.id == src.id }
                            val isPicked = isAllMode || src.id in state.selectedSources
                            val isZeroOk = status?.state == SourceLoadState.OK && status.count == 0
                            val bgColor = when {
                                isAllMode -> MaterialTheme.colorScheme.surfaceContainerLow
                                isPicked -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerLow
                            }
                            val borderStroke = when {
                                isAllMode -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                                isPicked -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                else -> BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                            }
                            val labelColor = when {
                                !isAllMode && isPicked -> MaterialTheme.colorScheme.onPrimaryContainer
                                isZeroOk -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            val shape = RoundedCornerShape(12.dp)

                            Surface(
                                shape = shape,
                                color = bgColor,
                                border = borderStroke,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(shape),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        // 最小 48dp 命中高度；字体放大时随内容长高。
                                        .heightIn(min = 48.dp)
                                        .combinedClickable(
                                            onClickLabel = if (isAllMode) {
                                                "仅看该来源"
                                            } else if (isPicked) {
                                                "取消选择该来源"
                                            } else {
                                                "选择该来源"
                                            },
                                            onLongClickLabel = "仅看该来源",
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onToggleSource(src.id)
                                            },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onSelectOnlySource(src.id)
                                                onDismiss()
                                            },
                                        )
                                        // 选中态不只靠底色/描边：同时提供 selected + stateDescription 语义，
                                        // 并在下方显示 ✓ 形状标记，确保 TalkBack 与色弱用户都能分辨。
                                        .semantics {
                                            selected = isPicked
                                            stateDescription = if (isPicked) "已选中" else "未选中"
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(sourceColor(src.id)),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = src.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (!isAllMode && isPicked) FontWeight.Bold else FontWeight.Medium,
                                        color = labelColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    if (isPicked) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = if (isAllMode) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            },
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                    }
                                    when (status?.state) {
                                        SourceLoadState.LOADING -> if (status.id in state.retryFallbacks && status.id !in state.activeRetryIds) {
                                            Text("排队", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        } else CircularProgressIndicator(
                                            modifier = Modifier.size(10.dp),
                                            strokeWidth = 1.5.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        SourceLoadState.PARTIAL -> Text(
                                            text = "${status.count} 条 · 缺页",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColors.warning,
                                            maxLines = 1,
                                        )
                                        SourceLoadState.ERROR -> Text(
                                            text = "失败",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColors.danger,
                                            maxLines = 1,
                                        )
                                        SourceLoadState.OK -> Text(
                                            text = "${status.count}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isZeroOk) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                            } else if (!isAllMode && isPicked) {
                                                MaterialTheme.colorScheme.onPrimaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                        )
                                        else -> Unit
                                    }
                                }
                            }
                        }
                        if (rowSources.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("完成")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterBottomSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onFilterTextChange: (String) -> Unit,
    onSaveFilter: () -> Unit,
    onDeleteFilter: (SavedFilter) -> Unit,
    onApplyFilter: (SavedFilter) -> Unit,
    onToggleQuickFilter: (String) -> Unit,
    onSetSize: (SizeRange) -> Unit,
    onSetTime: (TimeRange) -> Unit,
    onSetType: (String) -> Unit,
    onSetFileType: (FileType) -> Unit,
    onSetMatchMode: (MatchMode) -> Unit,
    onClearAll: () -> Unit,
) {
    var showSaved by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.panelSurface(),
        modifier = Modifier.statusBarsPadding(),
        // 显式声明底部安全区（safeDrawing 已包含 IME 高度）：键盘弹出时 sheet 随键盘上移，
        // 底部快捷标签/清空/完成按钮始终在键盘上方，内容区仍可垂直滚动。
        contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .themedPanel()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .padding(bottom = 28.dp),
        ) {
            val focus = LocalFocusManager.current
            val keyboard = LocalSoftwareKeyboardController.current
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "筛选条件",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                TextButton(onClick = {
                    focus.clearFocus()
                    keyboard?.hide()
                    showSaved = true
                }) {
                    Icon(Icons.Rounded.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("常用筛选")
                }
            }
            Spacer(Modifier.height(4.dp))

            OutlinedTextField(
                value = state.filterText,
                onValueChange = onFilterTextChange,
                label = { Text("结果内关键词（空格 AND / -排除词）") },
                singleLine = true,
                trailingIcon = {
                    if (state.filterText.isNotEmpty()) {
                        IconButton(onClick = { onFilterTextChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text("快捷标签", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QUICK_FILTER_TAGS.forEach { (id, label) ->
                    FilterChip(
                        colors = panelFilterColors(),
                        selected = id in state.quickFilters,
                        onClick = { onToggleQuickFilter(id) },
                        label = { Text(label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("文件类型", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FileType.entries.forEach { ft ->
                    FilterChip(
                        colors = panelFilterColors(),
                        selected = state.fileType == ft,
                        onClick = { onSetFileType(ft) },
                        label = { Text(ft.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("体积区间", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SizeRange.entries.forEach { r ->
                    FilterChip(
                        colors = panelFilterColors(),
                        selected = state.sizeRange == r,
                        onClick = { onSetSize(r) },
                        label = { Text(r.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("发布时间", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TimeRange.entries.forEach { t ->
                    FilterChip(
                        colors = panelFilterColors(),
                        selected = state.timeRange == t,
                        onClick = { onSetTime(t) },
                        label = { Text(t.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("分类类型", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CATEGORY_TYPES.distinct().forEach { cat ->
                    FilterChip(
                        colors = panelFilterColors(),
                        selected = state.typeFilter == cat,
                        onClick = { onSetType(cat) },
                        label = { Text(cat) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("匹配模式", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MatchMode.entries.forEach { m ->
                    FilterChip(
                        colors = panelFilterColors(),
                        selected = state.matchMode == m,
                        onClick = { onSetMatchMode(m) },
                        label = { Text(m.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onClearAll,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("清空全部筛选")
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("完成")
                }
            }
        }
    }
    if (showSaved) {
        SavedFiltersDialog(
            state = state,
            onSave = onSaveFilter,
            onApply = onApplyFilter,
            onDelete = onDeleteFilter,
            onDismiss = { showSaved = false },
        )
    }
}

@Composable
private fun SavedFiltersDialog(
    state: UiState,
    onSave: () -> Unit,
    onApply: (SavedFilter) -> Unit,
    onDelete: (SavedFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    val enabled = state.initialLoadDone && !state.savedFilterBusy
    var pendingDelete by remember { mutableStateOf<SavedFilter?>(null) }
    val removing = pendingDelete
    if (removing != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "移除这组常用筛选？",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(removing.summary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Text("当前使用的筛选条件会保留。")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = enabled,
                    onClick = {
                        pendingDelete = null
                        onDelete(removing)
                    },
                ) { Text("确认移除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
        return
    }

    val current = state.currentFilter()
    val reason = current.saveDisabledReason(state.savedFilters)
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 标题与内容共用滚动区域，大字号横屏也要留下可操作的内容。
                Text(
                    "常用筛选 · ${state.savedFilters.size}/${SavedFilter.LIMIT}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    "仅在本机保存结果内关键词、快捷标签、文件类型、体积和发布时间。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = onSave,
                    enabled = enabled && reason == null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.BookmarkBorder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("保存当前筛选")
                }
                val status = when {
                    !state.initialLoadDone -> "正在读取…"
                    state.savedFilterBusy -> "正在更新…"
                    else -> state.savedFilterError ?: reason
                }
                if (status == null) {
                    Text(current.summary, fontWeight = FontWeight.Medium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.savedFilterError != null) colors.error else colors.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (state.savedFilters.isNotEmpty()) {
                    Text("点击方案即可应用", style = MaterialTheme.typography.labelLarge, color = colors.primary)
                }
                state.savedFilters.forEach { item ->
                    val active = item.matches(current)
                    val summary = item.summary
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (active) colors.secondaryContainer else colors.surfaceContainerLowest,
                        contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .semantics { selected = active }
                                    .clickable(enabled = enabled, role = Role.Button, onClickLabel = "应用筛选") {
                                        onApply(item)
                                    }
                                    .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                if (active) Text("当前使用", style = MaterialTheme.typography.labelSmall)
                                Text(summary, style = MaterialTheme.typography.bodyMedium)
                            }
                            IconButton(
                                onClick = { pendingDelete = item },
                                enabled = enabled,
                                modifier = Modifier.align(Alignment.Top).size(48.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "移除常用筛选，$summary",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DetailBottomSheet(
    item: BtItem,
    isFavorite: Boolean,
    favoritesReady: Boolean,
    favoritesReadFailed: Boolean,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCopyMagnet: () -> Unit,
    onOpenMagnet: () -> Unit,
    onCopyHash: (String) -> Unit,
    onCopyTitle: (String) -> Unit,
    onShare: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onTagClick: ((String) -> Unit)? = null,
    onPublisherClick: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val specTags = remember(item.title) { HashAndFormat.extractSpecTags(item.title) }
    val statusColors = LocalBtStatusColors.current
    var titleCopiedFlash by remember { mutableStateOf(false) }

    LaunchedEffect(titleCopiedFlash) {
        if (titleCopiedFlash) {
            delay(1500)
            titleCopiedFlash = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(onClick = onToggleFavorite, enabled = favoritesReady) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = if (!favoritesReady) "暂时无法修改收藏" else if (isFavorite) "取消收藏" else "收藏",
                        tint = if (!favoritesReady) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            else if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ConflictWarning(item)
            if (favoritesReadFailed) {
                Text(
                    text = "收藏暂不可修改，请到收藏页重新读取",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 外层 48dp 命中容器，内层保留原视觉药丸尺寸。
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            onCopyTitle(item.title)
                            titleCopiedFlash = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (titleCopiedFlash) {
                            statusColors.success.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                imageVector = if (titleCopiedFlash) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                tint = if (titleCopiedFlash) statusColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (titleCopiedFlash) "已复制标题" else "复制标题",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (titleCopiedFlash) statusColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !item.identity.conflict, role = Role.Button, onClick = onShare),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "分享",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (specTags.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    specTags.forEach { tag ->
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .then(
                                    if (onTagClick == null) Modifier
                                    else Modifier.clickable(role = Role.Button, onClickLabel = "按标签筛选") { onTagClick(tag) },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            val detailSourceLabel = remember(item.source) {
                ALL_SOURCES.firstOrNull { it.id == item.source }?.label ?: item.source
            }
            val detailSize = remember(item.size) {
                if (item.size != null) HashAndFormat.fmtSize(item.size) else ""
            }
            val detailDate = remember(item.createdAt) {
                if (!item.createdAt.isNullOrBlank()) HashAndFormat.fmtDate(item.createdAt) else ""
            }
            DetailRow("来源", detailSourceLabel)
            if (detailSize.isNotBlank()) DetailRow("大小", detailSize)
            if (detailDate.isNotBlank()) DetailRow("时间", detailDate)
            if (item.seeders != null) DetailRow("做种 / 下载", "${item.seeders} / ${item.leechers ?: "-"}")
            if (item.publisher.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .then(
                            if (onPublisherClick == null) Modifier
                            else Modifier.clickable(role = Role.Button, onClickLabel = "搜索该发布者") { onPublisherClick(item.publisher) },
                        )
                        .padding(vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("发布者", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = item.publisher,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (onPublisherClick == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            val displayHash = item.identity.hash ?: item.identity.v2
            if (displayHash != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "复制资源标识") { onCopyHash(displayHash) },
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(
                            text = if (item.identity.hash != null) "InfoHash（点击复制）" else "BTMH（点击复制）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = displayHash,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (!item.torrent.isNullOrBlank() || !item.href.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!item.torrent.isNullOrBlank()) {
                        FilledTonalButton(
                            onClick = { onOpenUrl(item.torrent) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(".torrent 下载")
                        }
                    }
                    if (!item.href.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = { onOpenUrl(item.href) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("打开原页")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenMagnet,
                    enabled = item.identity.magnet != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("直接打开磁力")
                }
                Button(
                    onClick = onCopyMagnet,
                    enabled = item.identity.magnet != null,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("复制磁力链接")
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
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun buildHighlightedTitle(
    title: String,
    keywords: List<String>,
    highlightBg: Color,
    highlightColor: Color,
): AnnotatedString {
    if (title.isEmpty() || keywords.isEmpty()) return AnnotatedString(title)
    val lower = title.lowercase()
    val matched = BooleanArray(title.length)
    var hasMatch = false

    for (rawKw in keywords) {
        val kw = rawKw.lowercase()
        if (kw.isEmpty()) continue
        var startIndex = 0
        while (startIndex < lower.length) {
            val idx = lower.indexOf(kw, startIndex)
            if (idx < 0) break
            val end = (idx + kw.length).coerceAtMost(title.length)
            for (i in idx until end) {
                matched[i] = true
            }
            hasMatch = true
            startIndex = idx + kw.length
        }
    }

    if (!hasMatch) return AnnotatedString(title)

    return buildAnnotatedString {
        append(title)
        var i = 0
        while (i < matched.size) {
            if (matched[i]) {
                val start = i
                while (i < matched.size && matched[i]) i++
                addStyle(
                    style = SpanStyle(
                        background = highlightBg,
                        color = highlightColor,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    start = start,
                    end = i,
                )
            } else {
                i++
            }
        }
    }
}

@Composable
private fun SearchSkeletonList(
    progressText: String,
    density: CardDensity,
) {
    val cornerStyle = LocalCornerStyle.current
    val shape = RoundedCornerShape(cornerStyle.cardDp)
    val isCompact = density == CardDensity.COMPACT
    // 系统关闭动画（开发者选项「动画时长缩放 = 关闭」/ 移除动画）时只画静态两色骨架，
    // 不启动无限过渡。当前 Compose BOM（2024.09.03）尚无 LocalMotionDurationScale，
    // 因此改为读取 Android 系统动画开关。
    val shiftState: State<Float>? = if (ValueAnimator.areAnimatorsEnabled()) {
        val transition = rememberInfiniteTransition(label = "search_skeleton")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 900f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "shimmer_shift",
        )
    } else {
        null
    }
    val baseColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val highlightColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.95f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 8.dp),
    ) {
        Text(
            text = progressText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )

        val titleWidths = listOf(0.92f, 0.78f, 0.86f, 0.72f, 0.88f)
        repeat(5) { idx ->
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(if (isCompact) 54.dp else 72.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(
                                start = 10.dp,
                                end = 8.dp,
                                top = if (isCompact) 8.dp else 12.dp,
                                bottom = if (isCompact) 8.dp else 12.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(titleWidths[idx % titleWidths.size])
                                .height(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .shimmer(baseColor, highlightColor, shiftState),
                        )
                        if (!isCompact) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.52f)
                                    .height(12.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .shimmer(baseColor, highlightColor, shiftState),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(
                                modifier = Modifier
                                    .width(44.dp)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .shimmer(baseColor, highlightColor, shiftState),
                            )
                            Box(
                                modifier = Modifier
                                    .width(54.dp)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .shimmer(baseColor, highlightColor, shiftState),
                            )
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .shimmer(baseColor, highlightColor, shiftState),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .size(38.dp)
                            .clip(CircleShape)
                            .shimmer(baseColor, highlightColor, shiftState),
                    )
                }
            }
        }
    }
}

/**
 * 骨架屏 shimmer：在 draw 阶段读取动画进度并构造渐变，每帧只让骨架块失效重绘（draw phase），
 * 不会触发 [SearchSkeletonList] 重组；[shiftState] 为 null（系统关闭动画）时绘制静态两色渐变。
 */
private fun Modifier.shimmer(
    baseColor: Color,
    highlightColor: Color,
    shiftState: State<Float>?,
): Modifier = drawBehind {
    val shift = shiftState?.value
    val brush = if (shift != null) {
        Brush.linearGradient(
            colors = listOf(baseColor, highlightColor, baseColor),
            start = Offset(shift - 300f, 0f),
            end = Offset(shift, 0f),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(baseColor, highlightColor, baseColor),
            start = Offset(0f, 0f),
            end = Offset(900f, 0f),
        )
    }
    drawRect(brush)
}
