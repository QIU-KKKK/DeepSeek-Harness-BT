package com.qiukkkk.btsearch.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.FavoritesReadStatus
import com.qiukkkk.btsearch.data.FavoritesSnapshot
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.LayoutPage
import com.qiukkkk.btsearch.ui.theme.LocalBtStatusColors
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        // Collator 不是线程安全的：用 ThreadLocal 让每个线程持有自己的实例（过滤/排序可能在线程池线程执行），
        // 避免每次排序都新建 Collator，也避免跨线程共享；PRIMARY 对齐插件 sensitivity: 'base'。
        val collator = titleCollator.get()!!
        list.sortedWith(Comparator { a, b -> collator.compare(a.title, b.title) })
    }
    FavoriteSort.SIZE_DESC ->
        list.sortedWith(Comparator { a, b -> compareNullableNumberDesc(a.size?.toDouble(), b.size?.toDouble()) })
    FavoriteSort.SEEDERS_DESC ->
        list.sortedWith(Comparator { a, b ->
            compareNullableNumberDesc(
                favoritePeerDisplay(a).seeders?.toDouble(),
                favoritePeerDisplay(b).seeders?.toDouble(),
            )
        })
}

/** 收藏条目只读归一后的做种/下载数（旧收藏里的 >10_000_000 / 负数 / 缺失 → null）。 */
internal data class FavoritePeerDisplay(val seeders: Int?, val leechers: Int?)

/**
 * 旧收藏只读归一：历史版本可能把 >10_000_000 或负数的做种/下载数写进收藏本身，
 * 排序与卡片展示前统一按 [HashAndFormat.sanitizePeers] 处理，**不改写**已持久化的旧收藏。
 */
internal fun favoritePeerDisplay(item: BtItem): FavoritePeerDisplay = FavoritePeerDisplay(
    seeders = HashAndFormat.sanitizePeers(item.seeders),
    leechers = HashAndFormat.sanitizePeers(item.leechers),
)

/**
 * 收藏卡做种徽标文本：仅合法且 > 0 的做种数展示（`↑N`）；溢出/负数/0/缺失返回 null（不显示徽标）。
 */
internal fun favoriteSeederBadgeText(item: BtItem): String? =
    favoritePeerDisplay(item).seeders?.takeIf { it > 0 }?.let { "↑$it" }

/** 标题排序用的 zh-CN Collator（PRIMARY）：每线程一份实例，兼顾性能与线程安全。 */
private val titleCollator: ThreadLocal<Collator> = ThreadLocal.withInitial {
    Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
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

/** 收藏数量不超过该阈值时在组合内同步过滤/排序（首帧即正确）；超过则去抖后放到后台线程计算。 */
internal const val FAVORITES_SYNC_FILTER_THRESHOLD = 400

/** 大列表过滤/排序前的去抖时间，避免逐字输入时连续重算。 */
private const val FAVORITES_FILTER_DEBOUNCE_MS = 120L

/** 过滤 + 排序的纯函数：标题 / 发布者 / infoHash 忽略大小写包含匹配，空关键词不过滤。 */
internal fun filterAndSortFavorites(
    favorites: List<BtItem>,
    rawQuery: String,
    sortMode: FavoriteSort,
): List<BtItem> {
    val q = rawQuery.trim().lowercase()
    val base = if (q.isEmpty()) {
        favorites
    } else {
        favorites.filter {
            it.title.lowercase().contains(q) ||
                it.publisher.lowercase().contains(q) ||
                (it.infoHash?.lowercase()?.contains(q) == true) ||
                (it.identity.hash?.contains(q) == true) ||
                (it.identity.v2?.contains(q) == true)
        }
    }
    return sortFavorites(base, sortMode)
}

/** 批量复制没有可复制磁力时的提示：筛选无结果与「收藏本身为空 / 条目均无链接」区分开。 */
internal fun batchCopyEmptyMessage(filteredIsEmpty: Boolean): String =
    if (filteredIsEmpty) "当前筛选结果暂无磁力链接" else "当前收藏暂无磁力链接"

/** 排序/筛选词签名变化时应执行的滚动动作。 */
internal enum class FavoritesScrollAction { RECORD_ONLY, SCROLL_TO_TOP }

/**
 * 收藏列表滚动签名的纯决策：
 * - 首次组合（尚未记录签名）或 Tab 切回 / 进程恢复后签名与上次相同 → 只记录、不滚动（保留恢复的滚动位置）；
 * - 排序或筛选词真正变化 → 跳回列表顶部（头部即第 0 项）。
 */
internal fun favoritesScrollAction(appliedSignature: String, currentSignature: String): FavoritesScrollAction = when {
    appliedSignature.isEmpty() -> FavoritesScrollAction.RECORD_ONLY
    appliedSignature == currentSignature -> FavoritesScrollAction.RECORD_ONLY
    else -> FavoritesScrollAction.SCROLL_TO_TOP
}

/** 当前排序 / 筛选词组合的滚动签名（筛选词按实际过滤口径 trim + lowercase）。 */
internal fun favoritesScrollSignature(sortMode: FavoriteSort, rawQuery: String): String =
    "${sortMode.prefValue}|${rawQuery.trim().lowercase()}"

/**
 * 空态区域的最小高度：视口高度减去已测量的头部高度与列表项间距，永不为负。
 * 2.0x 字号 + 横屏 / 小窗下头部高于视口时返回 0，空态按内容自然高度排布，可随整页 LazyColumn 滚动到达。
 */
internal fun favoritesEmptyMinHeightDp(viewportDp: Float, headerDp: Float, spacingDp: Float): Float =
    (viewportDp - headerDp - spacingDp).coerceAtLeast(0f)

/** 大列表后台过滤/排序的结果快照：带输入签名，只有与当前输入完全一致时才会被采用（不展示旧结果）。 */
private data class FavoritesFilterResult(
    val favorites: List<BtItem>,
    val query: String,
    val sortMode: FavoriteSort,
    val items: List<BtItem>,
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
    onExportOriginalFavorites: () -> Unit,
    onImportFavorites: () -> Unit,
    onGoSearch: () -> Unit,
) {
    // 通过 BtSearchApp 的 SaveableStateProvider 在 Tab 切换后保留收藏搜索词。
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // 排序方式持久化在 AppPrefs.favSort（取值与插件/桌面 bt-fav-sort 一致），Tab 切换、配置变更、
    // 重启/重开 App 都保留；旧数据缺失该字段时 AppPrefs 默认 "recent"，不改变默认的最近收藏顺序。
    val sortMode = FavoriteSort.fromPref(state.prefs.favSort)
    // 确认数量与原件绑定，别的窗口改动后必须重新发起。拒写期间继续保留原确认。
    var clearSnapshot by remember(state.favoritesReadStatus) { mutableStateOf<FavoritesSnapshot?>(null) }
    LaunchedEffect(clearSnapshot, state.favoritesSnapshot, state.canEditFavorites) {
        val opened = clearSnapshot ?: return@LaunchedEffect
        if (state.canEditFavorites && opened != state.favoritesSnapshot) {
            clearSnapshot = null
            if (state.favorites.isNotEmpty()) viewModel.showMessage("收藏已变化，请重新确认清空")
        }
    }
    // 底部留白由 BtSearchApp 按胶囊导航栏实测高度下发（1.0x 下 74dp；大字体下胶囊变高时同步增大）。
    val bottomBarClearance = LocalBottomBarClearance.current

    // 按资源索引保存位置，切换列数时不重新分行编号。整理大集合时的占位项不能截断恢复的索引。
    val listState = rememberLazyGridState()
    val filteringState = rememberLazyGridState()
    val normalizedQuery = searchQuery.trim().lowercase()

    // 用 rememberSaveable 记录「已应用到当前滚动位置」的排序/筛选签名：
    // - 首次组合（冷启动 / 进程恢复）只记录不滚动；
    // - Tab 切回时签名随 SaveableStateProvider 恢复且与当前一致 → 不滚动，保留 LazyGridState 恢复的位置；
    // - 排序或筛选词真正变化 → scrollToItem(0) 回到头部（第 0 项）。
    val scrollSignature = favoritesScrollSignature(sortMode, normalizedQuery)
    val appliedScrollSignature = rememberSaveable { mutableStateOf("") }
    LaunchedEffect(scrollSignature) {
        val previous = appliedScrollSignature.value
        appliedScrollSignature.value = scrollSignature
        if (favoritesScrollAction(previous, scrollSignature) == FavoritesScrollAction.SCROLL_TO_TOP) {
            listState.scrollToItem(0)
        }
    }

    // 收藏数量由非空变空时清空筛选词：避免清空收藏后残留关键词，导入备份后立刻显示「没有匹配的收藏」。
    // - hadFavoritesOnScreen 可保存：Tab 切走期间收藏被清空，切回时仍能识别「曾经非空」；
    // - 等待可信的收藏列表，冷启动和读取故障都不能据临时空列表清掉恢复出来的搜索词。
    var hadFavoritesOnScreen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.favoritesReady, state.favorites.isEmpty()) {
        if (!state.favoritesReady) return@LaunchedEffect
        if (state.favorites.isNotEmpty()) {
            hadFavoritesOnScreen = true
        } else if (hadFavoritesOnScreen) {
            hadFavoritesOnScreen = false
            searchQuery = ""
        }
    }

    if (!state.favoritesReady) {
        FavoritesReadNotice(state, viewModel::retryReadFavorites, onExportOriginalFavorites)
        return
    }

    val favorites = state.favorites
    // 过滤/排序：小列表在组合内同步计算（首帧即正确，无闪烁）；大列表先去抖再放到 Dispatchers.Default，
    // 期间显示「正在整理收藏…」占位；结果带输入签名，只有与当前收藏/关键词/排序完全一致才会展示，绝不显示旧结果。
    val syncFiltered = remember(favorites, normalizedQuery, sortMode) {
        if (favorites.size <= FAVORITES_SYNC_FILTER_THRESHOLD) {
            filterAndSortFavorites(favorites, normalizedQuery, sortMode)
        } else {
            null
        }
    }
    val deferredFiltered by produceState<FavoritesFilterResult?>(
        initialValue = null,
        favorites,
        normalizedQuery,
        sortMode,
    ) {
        value = null
        if (favorites.size > FAVORITES_SYNC_FILTER_THRESHOLD) {
            delay(FAVORITES_FILTER_DEBOUNCE_MS)
            value = withContext(Dispatchers.Default) {
                FavoritesFilterResult(
                    favorites = favorites,
                    query = normalizedQuery,
                    sortMode = sortMode,
                    items = filterAndSortFavorites(favorites, normalizedQuery, sortMode),
                )
            }
        }
    }
    val computedFiltered: List<BtItem>? = syncFiltered ?: deferredFiltered
        ?.takeIf { it.favorites === favorites && it.query == normalizedQuery && it.sortMode == sortMode }
        ?.items
    val isFiltering = computedFiltered == null
    val originalRows = computedFiltered.orEmpty()
    val conflicts = remember(favorites) { HashAndFormat.conflictingHybrids(favorites) }
    // 预览和取用只使用校验后的副本，备份与删除定位保留原件。过滤不可让另一条矛盾记录恢复可用。
    val filtered = remember(originalRows, conflicts) {
        originalRows.map { it.checked(forceConflict = it in conflicts) }
    }
    val favoriteKeys = remember(filtered) {
        if (filtered.isEmpty()) emptyList() else HashAndFormat.stableItemKeys(filtered)
    }

    // 焦点跟随实际可见顺序（含排序、筛选和网格），不为整张收藏表分配 FocusRequester。
    var afterDelete by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var focusTarget by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(favoriteKeys, afterDelete, state.canEditFavorites, isFiltering) {
        val (removed, neighbor) = afterDelete ?: return@LaunchedEffect
        if (!state.canEditFavorites || isFiltering || removed in favoriteKeys) return@LaunchedEffect
        afterDelete = null
        focusTarget = neighbor?.takeIf { it in favoriteKeys } ?: favoriteKeys.firstOrNull() ?: "fav-header"
    }
    LaunchedEffect(focusTarget, favoriteKeys) {
        val target = focusTarget ?: return@LaunchedEffect
        val index = if (target == "fav-header") 0 else favoriteKeys.indexOf(target) + 1
        if (listState.layoutInfo.visibleItemsInfo.none { it.key == target }) listState.scrollToItem(index)
    }

    val onBatchCopy: () -> Unit = {
        if (isFiltering) {
            viewModel.showMessage("正在整理收藏，请稍候")
        } else {
            viewModel.copyMagnetBatch(filtered, batchCopyEmptyMessage(filtered.isEmpty()), onCopy)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val viewportHeight = maxHeight
        val density = LocalDensity.current
        var headerHeightPx by remember { mutableStateOf(0) }
        val headerHeightDp = with(density) { headerHeightPx.toDp() }
        // 空态实际可见区域 = 视口 - 底部留白（胶囊导航栏 + 4dp） - 头部 - 8dp 列表间距：
        // 内容放得下时刚好占满剩余空间并居中、无多余滚动；放不下时退回内容自然高度，随整页滚动，不裁切。
        val emptyVisibleHeight = (viewportHeight - bottomBarClearance - 4.dp).coerceAtLeast(0.dp)
        val emptyMinHeight = favoritesEmptyMinHeightDp(
            viewportDp = emptyVisibleHeight.value,
            headerDp = headerHeightDp.value,
            spacingDp = 8f,
        ).dp

        val page = LayoutPage.FAVORITES
        val grid = page.usesGrid(state.prefs)
        val columns = page.visibleColumns(state.prefs, maxWidth.value, density.fontScale)
        val sidePadding = if (grid) LayoutPage.SIDE_DP.dp else 0.dp
        val bars = LocalBrowseBars.current
        val scope = rememberCoroutineScope()
        val headerOffscreen by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
        Column(modifier = Modifier.fillMaxSize()) {
            // 原头部仍可整体滚出屏幕。上滑时仅显示紧凑入口，不复制搜索框或移动滚动锚点。
            BrowseTopBar(
                visible = bars.enabled && !bars.hidden && !isFiltering && headerOffscreen,
                animations = bars.enabled && rememberAnimationsEnabled(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "收藏夹 · ${filtered.size} 条",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(
                        onClick = { scope.launch { listState.scrollToItem(0) } },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowUp, null, modifier = Modifier.size(18.dp))
                        Text("搜索与排序")
                    }
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = if (isFiltering) filteringState else listState,
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .browseScroll(if (isFiltering) filteringState else listState),
                // 根内容区已让出系统导航条/IME（Scaffold safeDrawing），这里只需再让出悬浮胶囊导航栏的实测高度，
                // 并留 4dp 呼吸间距；头部与空态/卡片都在同一个可滚动列表里。
                contentPadding = PaddingValues(start = sidePadding, end = sidePadding, bottom = bottomBarClearance + 4.dp),
                horizontalArrangement = Arrangement.spacedBy(LayoutPage.GAP_DP.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "fav-header", span = { GridItemSpan(maxLineSpan) }, contentType = "fav-header") {
                    FavoritesHeader(
                        favoritesCount = favorites.size,
                        horizontalPadding = 16.dp - sidePadding,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        sortMode = sortMode,
                        onSortSelected = { mode ->
                            // 写入 AppPrefs 后由 DataStore 持久化；只改 favSort 不触发默认排序/来源等重建逻辑。
                            if (sortMode != mode) {
                                viewModel.updatePrefs { it.copy(favSort = mode.prefValue) }
                            }
                        },
                        onImportFavorites = onImportFavorites,
                        onExportFavorites = onExportFavorites,
                        transferEnabled = state.canEditFavorites,
                        onBatchCopy = onBatchCopy,
                        onRequestClearFavorites = { clearSnapshot = state.favoritesSnapshot },
                        importModifier = favoriteFocusModifier(focusTarget == "fav-header") { focusTarget = null },
                        modifier = Modifier.onSizeChanged { headerHeightPx = it.height },
                    )
                }

                when {
                    isFiltering -> item(key = "fav-computing", span = { GridItemSpan(maxLineSpan) }, contentType = "fav-status") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "正在整理收藏…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    filtered.isEmpty() -> item(key = "fav-empty", span = { GridItemSpan(maxLineSpan) }, contentType = "fav-status") {
                        FavoritesEmptyState(
                            noFavorites = favorites.isEmpty(),
                            minHeight = emptyMinHeight,
                            onGoSearch = onGoSearch,
                            onClearFilter = { searchQuery = "" },
                        )
                    }

                    else -> gridItemsIndexed(
                        items = filtered,
                        key = { idx, _ -> favoriteKeys[idx] },
                        contentType = { _, _ -> if (grid) "favorite-grid" else "favorite" },
                    ) { index, item ->
                        val original = originalRows[index]
                        FavoriteItemCard(
                            item = item,
                            grid = grid,
                            canEdit = state.canEditFavorites,
                            actionModifier = favoriteFocusModifier(focusTarget == favoriteKeys[index]) { focusTarget = null },
                            density = state.prefs.cardDensity,
                            isGrabbed = !item.identity.conflict && item.canonicalKey() in state.grabbedKeys,
                            onCopyHash = { onCopy(it, "已复制资源标识") },
                            onCopyTitle = { onCopy(it, "已复制标题") },
                            modifier = Modifier.padding(horizontal = 12.dp),
                            onOpenMagnet = {
                                val m = viewModel.actionMagnet(item)
                                if (!m.isNullOrBlank()) {
                                    viewModel.markGrabbed(item)
                                    onOpenMagnet(m)
                                } else {
                                    viewModel.showMessage("暂无磁力链接")
                                }
                            },
                            onCopyMagnet = {
                                val m = viewModel.actionMagnet(item)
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
                                val shareMagnet = viewModel.actionMagnet(item)
                                val shareContent = buildString {
                                    append(item.title)
                                    if (item.size != null) {
                                        val sz = HashAndFormat.fmtSize(item.size)
                                        if (sz.isNotBlank()) append("\n大小：$sz")
                                    }
                                    if (!shareMagnet.isNullOrBlank()) {
                                        append("\n$shareMagnet")
                                    }
                                }
                                onShare(shareContent)
                            },
                            onRemove = {
                                val neighbor = favoriteKeys.getOrNull(index + 1) ?: favoriteKeys.getOrNull(index - 1)
                                afterDelete = favoriteKeys[index] to neighbor
                                viewModel.removeFavorite(original)
                            },
                        )
                    }
                }
            }
        }
    }

    clearSnapshot?.let { confirmed ->
        AlertDialog(
            onDismissRequest = { if (state.canEditFavorites) clearSnapshot = null },
            title = { Text("清空全部收藏？") },
            text = { Text("将移除全部 ${confirmed.items.size} 条收藏记录，建议先使用「备份 JSON」导出保存。") },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.clearFavorites(confirmed) },
                    enabled = state.canEditFavorites,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(enabled = state.canEditFavorites, onClick = { clearSnapshot = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun favoriteFocusModifier(restore: Boolean, onFocused: () -> Unit): Modifier {
    if (!restore) return Modifier
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) {
        requester.requestFocus()
        onFocused()
    }
    return Modifier.focusRequester(requester)
}

/** 与真空库分开显示。可读记录仅供核对，不提供修改或备份子集的入口。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavoritesReadNotice(
    state: UiState,
    onRetry: () -> Unit,
    onExportOriginal: () -> Unit,
) {
    val status = state.favoritesReadStatus
    val failed = state.initialLoadDone && status.canRetry
    val partial = failed && status == FavoritesReadStatus.PARTIAL
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp, top = 14.dp, bottom = LocalBottomBarClearance.current + 8.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                "收藏夹",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
        }
        item {
            GlassFloatingContainer(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                cornerRadius = 20.dp,
                elevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val message = when {
                        !failed -> "正在读取本机收藏…"
                        status == FavoritesReadStatus.CHANGED -> "本机收藏已变动，请重新读取后再操作。"
                        partial -> "有 ${state.invalidFavoritesCount} 条记录无法读取，下方 ${state.favorites.size} 条仅供查看。"
                        status.damaged -> "收藏内容损坏，暂时无法显示。"
                        else -> "暂时无法读取本机收藏，请稍后重试。"
                    }
                    Text(
                        text = message,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (!failed) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            text = "原有收藏未被覆盖。重新读取成功后，才能修改、导入或备份收藏。" +
                                if (state.hasOriginalFavorites) "另存原件会保留损坏记录，方便后续修复。" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(onClick = onRetry) { Text("重新读取") }
                            if (state.hasOriginalFavorites) {
                                OutlinedButton(onClick = onExportOriginal) { Text("另存原件") }
                            }
                        }
                    }
                }
            }
        }
        if (partial) {
            itemsIndexed(state.favorites) { _, item ->
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

/**
 * 收藏页头部：标题 / 搜索框 / 排序 chips / 操作按钮（FlowRow）。
 * 作为整页网格中跨所有列的第 0 项，随页面一起滚动；内部不持有会随滚动丢失的业务状态。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavoritesHeader(
    favoritesCount: Int,
    horizontalPadding: Dp,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    sortMode: FavoriteSort,
    onSortSelected: (FavoriteSort) -> Unit,
    onImportFavorites: () -> Unit,
    onExportFavorites: () -> Unit,
    transferEnabled: Boolean,
    onBatchCopy: () -> Unit,
    onRequestClearFavorites: () -> Unit,
    importModifier: Modifier,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 14.dp),
    ) {
        // 标题栏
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
                text = "$favoritesCount 条",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 搜索框（阶段 55：升级为与设置页分组卡同一套静态玻璃材质——24dp 圆角、surface 半透明染色 +
        // 主/第三色折射光晕 + 斜向扫光 + 渐变描边。收藏页不在 LocalGlassBackdrop 提供范围内，容器只画
        // 玻璃背板、不录制不模糊，无 RenderNode 自引用风险；内部 48dp 最小高度、图标、占位符与清除按钮不变。）
        GlassFloatingContainer(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            cornerRadius = 24.dp,
            elevation = 4.dp,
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
                            // 阶段 55：玻璃底更亮更透，占位符从 onSurfaceVariant 70% 提升到 85%（仍弱于已输入文字）；
                            // 真实模拟器截图像素采样对比度从浅 3.72/深 4.46:1 提升到 ≥4.5:1。
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            // 2.0x 下占位提示只显示单行，避免在胶囊搜索框里折行把输入框撑高。
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            // 占位 Text 只是兄弟节点、不算输入框标签：固定 contentDescription，输入后仍可播报。
                            .semantics { contentDescription = "在收藏中搜索标题、发布者或 Hash" },
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    // 48dp 触控容器，图标保持 18dp：避免 16dp 裸 clickable 难以点中。
                    IconButton(
                        onClick = { onSearchQueryChange("") },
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

        if (favoritesCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            // 可见分组标签 + selectableGroup：每项是 role=RadioButton 的四选一单选项（见 FavoriteSortChip）。
            Text(
                text = "排序：",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FavoriteSort.entries.forEach { mode ->
                    FavoriteSortChip(
                        mode = mode,
                        selected = sortMode == mode,
                        onClick = { onSortSelected(mode) },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 操作按钮区（空收藏时也始终显示「导入 JSON」）。
        // 改用 FlowRow：1.0x / 360dp 下四个按钮仍排在同一行（尺寸与原布局基本一致）；
        // 2.0x 下文字按钮自然变宽，放不下时自动折到下一行，按钮文字不再被挤压/截断。
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = onImportFavorites,
                enabled = transferEnabled,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = importModifier.align(Alignment.CenterVertically),
            ) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("导入 JSON", fontSize = 12.sp)
            }

            if (favoritesCount > 0) {
                OutlinedButton(
                    onClick = onExportFavorites,
                    enabled = transferEnabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("备份 JSON", fontSize = 12.sp)
                }

                IconButton(
                    onClick = onBatchCopy,
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "批量复制磁力")
                }

                IconButton(
                    onClick = onRequestClearFavorites,
                    enabled = transferEnabled,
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
}

/**
 * 收藏排序单选 chip：视觉沿用 M3 FilterChip 风格（8dp 圆角、选中 secondaryContainer、未选中描边），
 * 但语义用 selectable(role = Role.RadioButton)——收藏排序是四选一单选项，读屏播报「收藏排序：xxx，单选按钮，已选中」。
 * （FilterChip 内部固定按 Checkbox 语义暴露，外部 semantics 无法覆盖。）
 * 外层 48dp 触控高度，内层 chip 约 32dp 高。
 */
@Composable
private fun FavoriteSortChip(
    mode: FavoriteSort,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .semantics { contentDescription = "收藏排序：${mode.label}" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clip(shape)
                .background(containerColor)
                .border(width = 1.dp, color = borderColor, shape = shape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = mode.label,
                fontSize = 12.sp,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * 收藏空态 / 无匹配提示。作为 LazyColumn 的普通 item（不再自带固定视口）：
 * 正常尺寸下用 minHeight 占满头部下方的剩余高度并居中；大字体 + 横屏 / 小窗下按内容自然高度排布，
 * 文字与按钮完整显示、不裁切，可随整页滚动到达。
 */
@Composable
private fun FavoritesEmptyState(
    noFavorites: Boolean,
    minHeight: Dp,
    onGoSearch: () -> Unit,
    onClearFilter: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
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
                onClick = onClearFilter,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FavoriteItemCard(
    item: BtItem,
    grid: Boolean,
    canEdit: Boolean,
    density: CardDensity,
    isGrabbed: Boolean,
    onCopyHash: (String) -> Unit,
    onCopyTitle: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenMagnet: () -> Unit,
    onCopyMagnet: () -> Unit,
    onOpenTorrent: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit,
    actionModifier: Modifier,
) {
    if (grid) {
        var showDetails by remember(item) { mutableStateOf(false) }
        val magnet = item.identity.magnet
        ResourceGridCard(
            item = item,
            density = density,
            isFavorite = true,
            favoritesReady = canEdit,
            isGrabbed = isGrabbed,
            canCopy = !magnet.isNullOrBlank(),
            onDetails = { showDetails = true },
            onToggleFavorite = onRemove,
            favoriteActionModifier = actionModifier,
            onCopyMagnet = onCopyMagnet,
        )
        if (showDetails) {
            // 保留原收藏页可用操作，不额外暴露导入记录的来源网址。历史做种数只归一显示。
            val detail = remember(item, magnet) {
                val peers = favoritePeerDisplay(item)
                item.copy(magnet = magnet, href = null, seeders = peers.seeders, leechers = peers.leechers)
            }
            DetailBottomSheet(
                item = detail,
                isFavorite = true,
                favoritesReady = canEdit,
                favoritesReadFailed = false,
                onDismiss = { showDetails = false },
                onToggleFavorite = onRemove,
                onCopyMagnet = onCopyMagnet,
                onOpenMagnet = onOpenMagnet,
                onCopyHash = onCopyHash,
                onCopyTitle = onCopyTitle,
                onShare = onShare,
                onOpenUrl = { onOpenTorrent() },
            )
        }
        return
    }
    val corner = LocalCornerStyle.current.cardDp.dp
    val sourceMeta = remember(item.source) { ALL_SOURCES.firstOrNull { it.id == item.source } }
    val sourceColor = Color(sourceMeta?.colorHex ?: 0xFF64748B)
    val dateShort = remember(item.createdAt) {
        if (!item.createdAt.isNullOrBlank()) HashAndFormat.fmtShortDate(item.createdAt) else ""
    }
    // 旧收藏可能残留溢出/负数做种数：展示只用只读归一后的值，不回写持久化数据。
    val peerDisplay = remember(item.seeders, item.leechers) { favoritePeerDisplay(item) }
    val seederBadge = remember(item.seeders) { favoriteSeederBadgeText(item) }
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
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
                ConflictWarning(item)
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
                    // 做种徽标与搜索卡一致：只展示合法且 > 0 的做种数（旧收藏的溢出/负数值已归一为 null，不显示）。
                    val badgeSeeders = peerDisplay.seeders
                    if (seederBadge != null && badgeSeeders != null) {
                        val statusColors = LocalBtStatusColors.current
                        val badgeColor = when {
                            badgeSeeders >= 50 -> statusColors.success
                            badgeSeeders >= 10 -> statusColors.warning
                            else -> statusColors.danger
                        }
                        Text(
                            text = seederBadge,
                            modifier = Modifier.align(Alignment.CenterVertically),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            maxLines = 1,
                        )
                    }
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
                    IconButton(onClick = onOpenMagnet, enabled = item.identity.magnet != null, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Link,
                            contentDescription = "打开磁力",
                            tint = if (item.identity.magnet == null) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onCopyMagnet, enabled = item.identity.magnet != null, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制磁力",
                            tint = if (item.identity.magnet == null) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = actionModifier.size(48.dp),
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
                                enabled = !item.identity.conflict,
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
                                enabled = canEdit,
                                onClick = { menuExpanded = false; onRemove() },
                            )
                        }
                    }
                }
            }
        }
    }
}
