package com.qiukkkk.btsearch.ui.screens

import android.animation.ValueAnimator
import android.os.Build
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ExperimentalGraphicsApi
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qiukkkk.btsearch.data.FavoriteFileStage
import com.qiukkkk.btsearch.data.FavoriteFileStatus
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.NetworkReadStatus
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.vm.UiState

private enum class AppTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    SEARCH("搜索", Icons.Rounded.Search, Icons.Rounded.Search),
    FAVORITES("收藏", Icons.Rounded.Bookmark, Icons.Rounded.BookmarkBorder),
    SETTINGS("设置", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

/**
 * 底部安全留白（相对「已避开系统导航条/IME 的内容区底部」计算）。
 *
 * 1.0x 字号下的基准值（也是首次测量前的回退值）：
 * - 悬浮胶囊导航栏：胶囊本体 62dp（每个 Tab 触控高度 56dp + 上下 3dp）+ 底部外边距 12dp + 呼吸间距 8dp = 82dp。
 * - 多选批量操作岛：岛体 56dp（48dp 图标按钮 + 上下 4dp）+ 距内容区底部 86dp + 呼吸间距 8dp = 150dp。
 *
 * 阶段 4 起这两个值不再是固定 clearance：胶囊/批量岛在 [onSizeChanged] 中把实际高度（px）上报给
 * [BottomBarMetrics]，[BtSearchApp] 再按 [pillBarClearanceFor] / [batchIslandClearanceFor] 推导实际留白，
 * 通过 [LocalBottomBarClearance] / [LocalBatchIslandClearance] 下发给三个页面与 Snackbar。
 * 字号放大（最高 2.0x）导致胶囊变高时留白同步增长；1.0x 下实测 62dp/56dp 的推导结果与下面两个常量完全一致。
 *
 * 各页面的滚动容器底部 contentPadding / Snackbar 均复用下发的实际留白，避免三键导航时被胶囊盖住；
 * 系统导航条 / IME / 刘海 / 侧边导航的 inset 由 [BtSearchApp] 根内容区统一让出，子组件不再重复让出。
 */
internal val BottomBarClearance: Dp = 82.dp
internal val BatchIslandClearance: Dp = 150.dp

/** 悬浮胶囊导航栏距内容区底部的固定外边距。 */
private val PillBottomMargin: Dp = 12.dp

/** 多选批量操作岛距内容区底部的固定外边距（多选时导航栏隐藏，岛独立悬浮）。 */
internal val BatchIslandBottomMargin: Dp = 86.dp

/** 悬浮元素与可滚动内容之间的呼吸间距。 */
private val BarBreathGap: Dp = 8.dp

/** 回顶按钮与悬浮胶囊顶部之间的间距：1.0x 下 82 + 24 = 106dp。 */
internal val BackToTopGap: Dp = 24.dp

/** 胶囊导航栏实际留白 = 实测胶囊高度 + 底部外边距 + 呼吸间距（1.0x / 62dp → 82dp）。 */
internal fun pillBarClearanceFor(pillHeight: Dp): Dp = pillHeight + PillBottomMargin + BarBreathGap

/** 批量岛实际留白 = 实测岛体高度 + 底部外边距 + 呼吸间距（1.0x / 56dp → 150dp）。 */
internal fun batchIslandClearanceFor(islandHeight: Dp): Dp = islandHeight + BatchIslandBottomMargin + BarBreathGap

/**
 * 批量操作岛的自适应排布策略（纯逻辑，便于 JVM 单测）。
 *
 * 1.0x 字号、360dp 宽屏下岛体仍是原来的单行：计数 + 4 个 48dp 操作按钮，外观与阶段 3/4 一致；
 * 当可用宽度放不下完整单行（字号放大到 2.0x、或选中数量位数变多、或屏幕更窄）时，
 * 切换为两行：计数独占首行（单行省略），4 个操作按钮居中排在第二行。
 * 两行会抬高岛体，[BatchActionIsland] 仍通过 onSizeChanged 上报真实高度，
 * [batchIslandClearanceFor] 自动推导新的底部留白（列表 contentPadding / Snackbar 同步）。
 */
internal const val BatchIslandHorizontalMarginDp = 12f
internal const val BatchIslandCountFontSizeSp = 14f
internal const val BatchIslandActionCount = 4
internal const val BatchIslandActionSizeDp = 48f
internal const val BatchIslandItemSpacingDp = 6f
internal const val BatchIslandContentPaddingDp = 12f
internal const val BatchIslandCountPaddingDp = 12f

/** 估算「已选 N」文本宽度（dp）：2 个全角字 + 1 个空格 + 每位数字约 0.6em，再加两侧 6dp 内边距。 */
internal fun estimateBatchCountTextWidthDp(selectedCount: Int, fontScale: Float): Float {
    val safeCount = selectedCount.coerceAtLeast(0)
    val digits = safeCount.toString().length
    val em = 2f + 0.3f + digits * 0.6f
    return em * BatchIslandCountFontSizeSp * fontScale.coerceAtLeast(0f) + BatchIslandCountPaddingDp
}

/** 单行排布所需宽度（dp）= 岛内左右 padding + 4 个间距 + 4 个 48dp 按钮 + 计数文本。 */
internal fun batchIslandSingleRowWidthDp(selectedCount: Int, fontScale: Float): Float =
    BatchIslandContentPaddingDp * 2f +
        BatchIslandItemSpacingDp * BatchIslandActionCount +
        BatchIslandActionSizeDp * BatchIslandActionCount +
        estimateBatchCountTextWidthDp(selectedCount, fontScale)

/**
 * 单行放不下（估算宽度 > 可用宽度）时改用两行排布。
 * 360dp 屏扣掉两侧 12dp 外边距后可用 336dp；1.0x 下「已选 100」约需 307dp → 仍单行；
 * 2.0x 下约需 367dp → 改两行，按钮不会被挤出屏幕。
 */
internal fun batchIslandNeedsStackedLayout(
    availableWidthDp: Float,
    selectedCount: Int,
    fontScale: Float,
): Boolean = batchIslandSingleRowWidthDp(selectedCount, fontScale) > availableWidthDp

/** 回顶按钮底部偏移 = 导航栏实际留白 + 间距（1.0x → 106dp），随胶囊增高同步上移。 */
internal fun backToTopClearanceFor(bottomBarClearance: Dp): Dp = bottomBarClearance + BackToTopGap

/**
 * 底部悬浮组件的实测高度上报容器（px）。由 [BtSearchApp] 创建并下发；
 * 未测量（0）时各页面使用 1.0x 基准常量，测量后改用实际高度推导。
 */
internal class BottomBarMetrics {
    var pillHeightPx by mutableIntStateOf(0)
    var batchIslandHeightPx by mutableIntStateOf(0)
}

/** 底部栏实测高度上报通道；子组件读取后通过 onSizeChanged 回写。 */
internal val LocalBottomBarMetrics = compositionLocalOf { BottomBarMetrics() }

// 仅设置滑杆和底栏读取草稿，拖动过程中无需写入 DataStore 或重组整页。
internal val LocalFrostPreview = compositionLocalOf { GlassFrostPreview() }

/** 页面滚动容器底部 contentPadding / Snackbar 需要让出的胶囊导航栏实际高度。 */
internal val LocalBottomBarClearance = compositionLocalOf { BottomBarClearance }

/** 多选批量操作岛可见时需要让出的操作岛实际高度。 */
internal val LocalBatchIslandClearance = compositionLocalOf { BatchIslandClearance }

/**
 * 读取系统动画开关（「开发者选项 → 动画时长缩放 = 关闭」/ 无障碍「移除动画」）。
 *
 * 进入组合时读取一次，并在宿主 Activity 每次 ON_RESUME 时重新读取：用户去系统设置切换动画后
 * 返回本应用即可生效，无需重启。停留在本应用前台时系统设置无法同时被切换，因此不做轮询。
 * 关闭动画时 Tab 切换与悬浮控件走非动画分支，而不是执行零时长/极短时长动画。
 */
@Composable
internal fun rememberAnimationsEnabled(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var enabled by remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enabled = ValueAnimator.areAnimatorsEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return enabled
}

/** 每页独立，不持久化临时隐藏状态。只观察实际消费的纵向手势，布局、惯性、程序滚动均不计入。 */
internal class BrowseBars(val enabled: Boolean) {
    var hidden by mutableStateOf(false)
        private set
    private var travel = 0f

    fun scroll(deltaDp: Float) {
        if (!enabled || !deltaDp.isFinite()) return
        travel = (travel + if (hidden) deltaDp else -deltaDp).coerceAtLeast(0f)
        if (travel >= (if (hidden) 16f else 40f)) {
            hidden = !hidden
            endGesture()
        }
    }

    fun endGesture() { travel = 0f }

    fun restore() {
        hidden = false
        endGesture()
    }

    companion object {
        fun allowed(optIn: Boolean, hasContent: Boolean, ime: Boolean, selecting: Boolean, assistive: Boolean) =
            optIn && hasContent && !ime && !selecting && !assistive
    }
}

internal val LocalBrowseBars = compositionLocalOf { BrowseBars(false) }

@Composable
private fun touchExplorationEnabled(): Boolean {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java) ?: return true
    var enabled by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager.addTouchExplorationStateChangeListener(listener)
        enabled = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}

@Composable
internal fun Modifier.browseScroll(state: LazyGridState): Modifier {
    val bars = LocalBrowseBars.current
    if (!bars.enabled) return this
    val density = LocalDensity.current.density
    val atTop by remember(state) { derivedStateOf { !state.canScrollBackward } }
    LaunchedEffect(bars, atTop) { if (atTop) bars.restore() }
    val connection = remember(bars, density, state) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    if (state.canScrollBackward) bars.scroll(consumed.y / density) else bars.restore()
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                bars.endGesture()
                return Velocity.Zero
            }
        }
    }
    return nestedScroll(connection)
}

@Composable
internal fun BrowseTopBar(visible: Boolean, animations: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = if (animations) expandVertically(tween(160), expandFrom = Alignment.Top) + fadeIn(tween(140))
            else EnterTransition.None,
        exit = if (animations) shrinkVertically(tween(140), shrinkTowards = Alignment.Top) + fadeOut(tween(110))
            else ExitTransition.None,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

/** 交给保存事务前可取消。目标文件开始写入后可收起进度，失败时重新显示另存入口。 */
@Composable
internal fun FavoriteFileDialog(status: FavoriteFileStatus, onDismiss: () -> Unit, onRetry: () -> Unit) {
    val problem = status.error
    val writing = problem == null && status.stage == FavoriteFileStage.WRITE
    var minimized by remember(status.id) { mutableStateOf(false) }
    if (writing && minimized) return
    val title = when {
        problem != null -> if (status.importing) "未能读取备份" else "未能完成备份"
        status.stage == FavoriteFileStage.WAIT -> "正在等待文件读取"
        status.stage == FavoriteFileStage.READ -> "正在读取收藏备份"
        status.stage == FavoriteFileStage.VERIFY -> "正在检查导入内容"
        status.stage == FavoriteFileStage.ENCODE -> "正在生成收藏备份"
        else -> "正在写入收藏备份"
    }
    AlertDialog(
        onDismissRequest = { if (writing) minimized = true else onDismiss() },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (problem == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(problem ?: when {
                    status.stage == FavoriteFileStage.WAIT -> "之前的文件提供器尚未响应。可以继续等待或取消导入。"
                    status.importing -> "尚未写入收藏，取消不会改变原有内容。"
                    status.canCancel -> "准备好后将打开文件选择器。"
                    else -> "保存期间可继续使用应用。完成后会显示结果。"
                })
            }
        },
        confirmButton = {
            if (problem != null) {
                TextButton(onClick = onRetry) {
                    Text(when (status.stage) {
                        FavoriteFileStage.WRITE -> "重新选择位置"
                        FavoriteFileStage.ENCODE -> "重试生成"
                        else -> "重试读取"
                    })
                }
            } else if (status.canCancel) {
                TextButton(onClick = onDismiss) { Text(if (status.importing) "取消导入" else "取消备份") }
            } else {
                TextButton(onClick = { minimized = true }) { Text("后台继续") }
            }
        },
        dismissButton = {
            if (problem != null) TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalGraphicsApi::class)
@Composable
fun BtSearchApp(
    viewModel: MainViewModel,
    onOpenMagnet: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onExportResults: () -> Unit,
    onExportFavorites: () -> Unit,
    onExportOriginalFavorites: () -> Unit,
    onImportFavorites: () -> Unit,
    onApplyIconMode: (IconMode) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val scheme = MaterialTheme.colorScheme
    var currentTab by rememberSaveable { mutableStateOf(AppTab.SEARCH) }
    val snackbarHostState = remember { SnackbarHostState() }
    // Tab 切换（AnimatedContent 会销毁离开的页面）时保存/恢复各页 rememberSaveable 状态：
    // Search 的 LazyListState 滚动位置、Favorites 的搜索词/排序、Settings 的滚动位置等。
    val tabStateHolder = rememberSaveableStateHolder()

    val isInSearchResults = currentTab == AppTab.SEARCH && (state.hasSearched || state.isSearching || state.searchQueued)
    val handleBack = state.selectedKeys.isNotEmpty() ||
        isInSearchResults ||
        currentTab != AppTab.SEARCH
    val multiSelect = currentTab == AppTab.SEARCH && state.selectedKeys.isNotEmpty()

    // 键盘可见性：只观察「IME 底部 inset 是否 > 0」的派生布尔值。inset 数值在 derivedStateOf 里读取，
    // 键盘动画期间每帧的像素变化只会重算这个布尔值，不会让 BtSearchApp 根作用域每帧重组整页。
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    // 液态玻璃底部导航栏（多选模式让位给批量操作岛；键盘弹出时隐藏，避免压在键盘上）
    val canBrowse = when (currentTab) {
        AppTab.SEARCH -> state.visibleResults.isNotEmpty() && !state.isSearching
        AppTab.FAVORITES -> state.favoritesReady && state.favorites.isNotEmpty()
        AppTab.SETTINGS -> false
    }
    val assistive = state.prefs.autoHideBars &&
        (touchExplorationEnabled() || LocalInputModeManager.current.inputMode == InputMode.Keyboard)
    val enabled = BrowseBars.allowed(state.prefs.autoHideBars, canBrowse, imeVisible, multiSelect, assistive)
    val bars = remember(currentTab, enabled, state.activeQuery) { BrowseBars(enabled) }
    val navBarVisible = !multiSelect && !imeVisible && !bars.hidden
    // 页面内容被录制成一个图层，导航栏在自身区域内做实时折射或模糊；
    // 仅在 Android 12+ 且导航栏可见时录制（低版本/隐藏时零额外开销，走静态高光玻璃回退）。
    val navBackdropLayer = rememberGraphicsLayer()
    val contentLayerOrigin = remember { mutableStateOf(Offset.Zero) }
    val frostPreview = remember { GlassFrostPreview() }
    val recordBackdrop = state.prefs.liquidGlassBottomBar &&
        LiquidGlassNavPolicy.shouldRecordBackdrop(Build.VERSION.SDK_INT, navBarVisible)
    val metrics = remember { BottomBarMetrics() }
    // 系统关闭动画时 Tab 切换与悬浮控件直接走非动画分支（无中间帧、无淡入淡出）。
    val animationsEnabled = rememberAnimationsEnabled()
    // 用实测高度推导 clearance；首次测量前回退到 1.0x 基准常量，避免首帧跳动。
    // 尺寸变化（字号切换、字体倍率变化）会触发 onSizeChanged 再次上报，留白随实际高度同步更新。
    val bottomBarClearance = if (metrics.pillHeightPx > 0) {
        pillBarClearanceFor(with(density) { metrics.pillHeightPx.toDp() })
    } else {
        BottomBarClearance
    }
    val batchIslandClearance = if (metrics.batchIslandHeightPx > 0) {
        batchIslandClearanceFor(with(density) { metrics.batchIslandHeightPx.toDp() })
    } else {
        BatchIslandClearance
    }
    // 底部导航点击：已在搜索结果/搜索中时再点「搜索」= 返回欢迎页，其余情况切换 Tab。
    val onSelectTab: (AppTab) -> Unit = { tab ->
        if (tab == AppTab.SEARCH && currentTab == AppTab.SEARCH && (state.hasSearched || state.isSearching || state.searchQueued)) {
            viewModel.goHome()
        } else {
            currentTab = tab
        }
    }

    // 统一集中式系统返回手势栈（保留 Android 14+ 预测性返回动画）
    BackHandler(enabled = handleBack) {
        when {
            state.selectedKeys.isNotEmpty() -> viewModel.clearSelection()
            isInSearchResults -> viewModel.goHome()
            currentTab != AppTab.SEARCH -> currentTab = AppTab.SEARCH
        }
    }

    LaunchedEffect(state.message) {
        val msg = state.message
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    state.favoritesImportPreview?.let { preview ->
        val cancel = { viewModel.confirmFavoritesImport(preview, false) }
        AlertDialog(
            onDismissRequest = cancel,
            title = { Text("确认部分导入？") },
            text = { Text(preview.summary(), modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { viewModel.confirmFavoritesImport(preview, true) }) {
                    Text("导入 ${preview.count} 条")
                }
            },
            dismissButton = { TextButton(onClick = cancel) { Text("取消") } },
        )
    }

    // 搜索、收藏及系统文件选择器的回调共用同一个待处理操作。误触遮罩不能丢掉导入选择。
    state.favoritesWriteError?.let { problem ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("收藏未保存") },
            text = { Text(problem) },
            confirmButton = {
                TextButton(onClick = viewModel::retryFavoritesWrite) { Text("重试保存") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::discardFavoritesWrite) { Text("放弃") }
            },
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        // 由 Scaffold 统一把 safeDrawing（状态栏 / 导航条 / IME / 刘海 / 侧边导航）作为 innerPadding 下发：
        // start/end 让出横向刘海与侧边导航，top 让出状态栏，bottom = max(导航条, IME)（union 不会重复叠加）。
        // Scaffold 还会把 Snackbar 抬到 contentWindowInsets 底部之上，Snackbar 自身不再重复加底部 inset。
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
            AppSnackbarHost(
                hostState = snackbarHostState,
                aboveBatchIsland = multiSelect,
                bottomBarClearance = bottomBarClearance,
                batchIslandClearance = batchIslandClearance,
            )
        },
    ) { innerPadding ->
        CompositionLocalProvider(
            LocalBrowseBars provides bars,
            LocalFrostPreview provides frostPreview,
            LocalBottomBarMetrics provides metrics,
            LocalBottomBarClearance provides bottomBarClearance,
            LocalBatchIslandClearance provides batchIslandClearance,
        ) {
            Box(Modifier.fillMaxSize()) {
                // 录制环境光和页面，玻璃、Snackbar 留在取景层之外。透明欢迎页也能正确折射底色。
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { contentLayerOrigin.value = it.positionInRoot() }
                        .drawWithContent {
                            if (recordBackdrop) {
                                navBackdropLayer.record { this@drawWithContent.drawContent() }
                                drawLayer(navBackdropLayer)
                            } else {
                                drawContent()
                            }
                        }
                        .background(scheme.background)
                        .ambientBackdrop(
                            background = scheme.background,
                            primary = scheme.primary,
                            tertiary = scheme.tertiary,
                        )
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding),
                ) {
                    NetworkNotice(currentTab, state, viewModel) { currentTab = AppTab.SETTINGS }
                    if (animationsEnabled) {
                        AnimatedContent(
                            targetState = currentTab,
                            transitionSpec = {
                                fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                            },
                            label = "tab_content",
                            modifier = Modifier.fillMaxSize(),
                        ) { tab ->
                            AppTabContent(
                                tab = tab,
                                state = state,
                                viewModel = viewModel,
                                tabStateHolder = tabStateHolder,
                                onOpenMagnet = onOpenMagnet,
                                onOpenUrl = onOpenUrl,
                                onCopy = onCopy,
                                onShare = onShare,
                                onExportResults = onExportResults,
                                onExportFavorites = onExportFavorites,
                                onExportOriginalFavorites = onExportOriginalFavorites,
                                onImportFavorites = onImportFavorites,
                                onGoSearch = { currentTab = AppTab.SEARCH },
                                onApplyIconMode = onApplyIconMode,
                            )
                        }
                    } else {
                        // 系统关闭动画：直接渲染当前 Tab，不经过 AnimatedContent 进出场过渡（无淡入淡出/中间帧）。
                        // SaveableStateProvider 仍在，切走页面的 rememberSaveable 状态照常保存与恢复。
                        Box(modifier = Modifier.fillMaxSize()) {
                            AppTabContent(
                                tab = currentTab,
                                state = state,
                                viewModel = viewModel,
                                tabStateHolder = tabStateHolder,
                                onOpenMagnet = onOpenMagnet,
                                onOpenUrl = onOpenUrl,
                                onCopy = onCopy,
                                onShare = onShare,
                                onExportResults = onExportResults,
                                onExportFavorites = onExportFavorites,
                                onExportOriginalFavorites = onExportOriginalFavorites,
                                onImportFavorites = onImportFavorites,
                                onGoSearch = { currentTab = AppTab.SEARCH },
                                onApplyIconMode = onApplyIconMode,
                            )
                        }
                    }
                }

                Box(Modifier.matchParentSize().padding(innerPadding).consumeWindowInsets(innerPadding)) {
                    if (animationsEnabled) {
                        AnimatedVisibility(
                            visible = navBarVisible,
                            enter = fadeIn(tween(150)),
                            exit = fadeOut(tween(120)),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            FloatingPillNavBar(
                                prefs = state.prefs,
                                currentTab = currentTab,
                                favoriteCount = state.favorites.size,
                                onSelect = onSelectTab,
                                animationsEnabled = animationsEnabled,
                                enabled = navBarVisible,
                                backdropLayer = navBackdropLayer,
                                contentOrigin = contentLayerOrigin,
                                modifier = Modifier
                                    .padding(bottom = PillBottomMargin, start = 16.dp, end = 16.dp),
                            )
                        }
                    } else if (navBarVisible) {
                        // 关闭动画：直接出现/消失，不执行 fade 过渡。
                        FloatingPillNavBar(
                            prefs = state.prefs,
                            currentTab = currentTab,
                            favoriteCount = state.favorites.size,
                            onSelect = onSelectTab,
                            animationsEnabled = animationsEnabled,
                            enabled = navBarVisible,
                            backdropLayer = navBackdropLayer,
                            contentOrigin = contentLayerOrigin,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = PillBottomMargin, start = 16.dp, end = 16.dp),
                        )
                    }
                    if (bars.hidden) {
                        FilledTonalButton(
                            onClick = bars::restore,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .padding(bottom = PillBottomMargin).heightIn(min = 48.dp),
                        ) {
                            Text("恢复工具栏", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

/** 网络设置未恢复时仍可编辑关键词。切换标签后也能取消等待中的请求。 */
@Composable
private fun NetworkNotice(tab: AppTab, state: UiState, viewModel: MainViewModel, openSettings: () -> Unit) {
    val loading = state.networkRead == NetworkReadStatus.LOADING
    val failed = state.networkRead == NetworkReadStatus.FAILED
    val message = when {
        state.searchQueued -> "正在读取网络设置，仅保留最后一次搜索"
        tab == AppTab.FAVORITES -> return
        loading && tab != AppTab.SETTINGS -> return
        state.networkIssue != null -> state.networkIssue ?: return
        state.prefs.enabledSources.isEmpty() && tab == AppTab.SEARCH -> "尚未选择搜索来源"
        else -> return
    }
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().background(scheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            message,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = if (loading || state.proxySaving) scheme.onSurface else scheme.error,
        )
        when {
            state.searchQueued -> TextButton(onClick = viewModel::cancelSearch) { Text("取消等待") }
            failed -> TextButton(onClick = viewModel::retryNetworkRead) { Text("重新读取") }
            tab == AppTab.SEARCH && !state.proxySaving -> TextButton(onClick = openSettings) { Text("去设置") }
        }
    }
}

/** 动画和无动画分支共用相同的状态与页面。 */
@Composable
private fun AppTabContent(
    tab: AppTab,
    state: UiState,
    viewModel: MainViewModel,
    tabStateHolder: SaveableStateHolder,
    onOpenMagnet: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onExportResults: () -> Unit,
    onExportFavorites: () -> Unit,
    onExportOriginalFavorites: () -> Unit,
    onImportFavorites: () -> Unit,
    onGoSearch: () -> Unit,
    onApplyIconMode: (IconMode) -> Unit,
) {
    // 稳定 key（枚举名）保证每个 Tab 的 saveable 状态独立存取；离开组合后由 holder 保存。
    tabStateHolder.SaveableStateProvider(tab.name) {
        when (tab) {
            AppTab.SEARCH -> SearchScreen(
                state = state,
                viewModel = viewModel,
                onOpenMagnet = onOpenMagnet,
                onOpenUrl = onOpenUrl,
                onCopy = onCopy,
                onShare = onShare,
                onExportResults = onExportResults,
            )

            AppTab.FAVORITES -> FavoritesScreen(
                state = state,
                viewModel = viewModel,
                onOpenMagnet = onOpenMagnet,
                onOpenUrl = onOpenUrl,
                onCopy = onCopy,
                onShare = onShare,
                onExportFavorites = onExportFavorites,
                onExportOriginalFavorites = onExportOriginalFavorites,
                onImportFavorites = onImportFavorites,
                onGoSearch = onGoSearch,
            )

            AppTab.SETTINGS -> SettingsScreen(
                state = state,
                viewModel = viewModel,
                onApplyIconMode = onApplyIconMode,
            )
        }
    }
}

/**
 * Snackbar 独立宿主。
 *
 * - 底部系统 inset（导航条 / IME，取 max）已由 Scaffold 的 `contentWindowInsets = safeDrawing`
 *   自动把 Snackbar 抬到其上方，这里只补「内容区底部 -> 悬浮胶囊/批量岛」的呼吸间距，避免重复叠加；
 * - 左右再让出横向 safeDrawing（刘海 / 侧边导航）。这些 inset 只在 Snackbar 自己的组合作用域内处理，
 *   不会把根 [BtSearchApp] 卷进键盘动画的每帧重组。
 */
@Composable
private fun AppSnackbarHost(
    hostState: SnackbarHostState,
    aboveBatchIsland: Boolean,
    bottomBarClearance: Dp,
    batchIslandClearance: Dp,
) {
    SnackbarHost(
        hostState = hostState,
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp)
            // 与页面共用同一份实际留白（胶囊/批量岛实测高度推导），2.0x 大字下同样不会被盖住。
            .padding(bottom = if (aboveBatchIsland) batchIslandClearance else bottomBarClearance),
    )
}

/** 静止的命中面包住可变形玻璃，托盘、文字、角标互相独立。 */
@OptIn(ExperimentalGraphicsApi::class)
@Composable
private fun FloatingPillNavBar(
    prefs: AppPrefs,
    currentTab: AppTab,
    favoriteCount: Int,
    onSelect: (AppTab) -> Unit,
    animationsEnabled: Boolean,
    enabled: Boolean,
    backdropLayer: GraphicsLayer,
    contentOrigin: State<Offset>,
    modifier: Modifier = Modifier,
) {
    val metrics = LocalBottomBarMetrics.current
    if (!prefs.liquidGlassBottomBar) {
        StandardTabBar(currentTab, favoriteCount, onSelect, enabled,
            modifier.onSizeChanged { metrics.pillHeightPx = it.height })
        return
    }
    val frostDp = glassFrostRadius(prefs.glassFrostEnabled, LocalFrostPreview.current.value ?: prefs.glassFrostPercent)
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val dark = LiquidGlassNavPolicy.isDarkScheme(scheme.background)
    val selectedInk = remember(scheme.primary, scheme.surface, scheme.onSurface, dark) {
        LiquidGlassNavPolicy.selectedInk(scheme.primary, scheme.surface, scheme.onSurface)
    }
    val unselectedInk = LiquidGlassNavPolicy.unselectedInk(dark)
    val activeStyle = MaterialTheme.typography.labelLarge.copy(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        fontWeight = FontWeight.SemiBold,
    )
    val measurer = rememberTextMeasurer()
    val preferredWidth = remember(measurer, density, activeStyle) {
        val labelPx = AppTab.entries.maxOf { tab ->
            measurer.measure(AnnotatedString(tab.label), style = activeStyle, maxLines = 1).size.width
        }
        GlassTabRail.preferredWidthDp(AppTab.entries.size, labelPx / density.density).dp
    }
    val controller = rememberGlassTabController(AppTab.entries.size, currentTab.ordinal, animationsEnabled)
    val raised by remember(controller) { derivedStateOf { controller.pose?.raised == true } }
    // 滑杆只改变采样半径。复用两个光学面的着色器，避免每个刻度重新编译。
    val currentFrost by rememberUpdatedState(frostDp)
    val optics = remember(dark) { GlassTabOptics.create(dark) { currentFrost } }
    val plate = rememberGraphicsLayer()
    val barOrigin = remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier.width(preferredWidth)
            .onSizeChanged { metrics.pillHeightPx = it.height }
            .onGloballyPositioned {
                barOrigin.value = it.positionInRoot()
                controller.measure(it.size, currentTab.ordinal)
            }
            .selectableGroup()
            .glassTabInput(controller, enabled) { onSelect(AppTab.entries[it]) },
    ) {
        // 不能裁掉水滴超出外盘的圆弧。仅玻璃背板内部裁切，外层保持未裁剪。
        Box(
            Modifier
                .graphicsLayer {
                    val pose = controller.pose
                    scaleX = pose?.scaleX ?: 1f
                    scaleY = pose?.scaleY ?: 1f
                    translationX = pose?.shiftX ?: 0f
                    translationY = pose?.shiftY ?: 0f
                }
                .glassTabShadow(dark),
        ) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer()
                    .glassTabPlate(plate, backdropLayer, barOrigin, contentOrigin, optics, dark, frostDp),
            )
            Row(
                modifier = Modifier.fillMaxWidth()
                    .graphicsLayer()
                    .glassTabLoupe(controller, plate, backdropLayer, barOrigin, contentOrigin, optics, dark, selectedInk, raised)
                    .padding(horizontal = GlassTabRail.INSET_DP.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (tab in AppTab.entries) {
                    val selected = tab == currentTab
                    val ink = when {
                        raised -> Color.White
                        selected -> selectedInk
                        else -> unselectedInk
                    }
                    val tabDescription = if (tab == AppTab.FAVORITES && favoriteCount > 0) {
                        "${tab.label}，$favoriteCount 个收藏"
                    } else {
                        tab.label
                    }
                    var focused by remember(tab) { mutableStateOf(false) }
                    val outline = if (focused) Modifier.border(2.dp, selectedInk, RoundedCornerShape(50)) else Modifier
                    Column(
                        modifier = Modifier.weight(1f)
                            .heightIn(min = (GlassTabRail.HEIGHT_DP - 6f).dp)
                            .then(outline)
                            .onFocusChanged { focused = it.isFocused }
                            .selectable(
                                selected = selected,
                                enabled = enabled,
                                role = Role.Tab,
                                interactionSource = remember(tab) { MutableInteractionSource() },
                                indication = null,
                                onClick = { onSelect(tab) },
                            )
                            .semantics { contentDescription = tabDescription }
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                    ) {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = null,
                            tint = ink,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = tab.label,
                            style = if (selected) activeStyle else activeStyle.copy(fontWeight = FontWeight.Medium, fontSize = 12.sp),
                            color = ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                }
            }
            // 角标单独合成，避免图标着色遮罩将数值也染成背景色。
            if (favoriteCount > 0) {
                Badge(
                    modifier = Modifier.align(Alignment.TopCenter)
                        .offset(x = 15.dp, y = 2.dp)
                        .clearAndSetSemantics {}
                        .graphicsLayer {
                            val pose = controller.pose
                            val rail = controller.motion?.rail
                            val underLens = pose != null && rail != null &&
                                kotlin.math.abs(pose.cx - rail.center(AppTab.FAVORITES.ordinal)) < pose.width / 2f
                            val zoom = if (underLens) pose?.zoom ?: 1f else 1f
                            scaleX = zoom
                            scaleY = zoom
                        },
                    containerColor = scheme.primary,
                    contentColor = scheme.onPrimary,
                ) {
                    Text(
                        text = if (favoriteCount > 99) "99+" else favoriteCount.toString(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun StandardTabBar(
    currentTab: AppTab,
    favoriteCount: Int,
    onSelect: (AppTab) -> Unit,
    enabled: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val ink = LiquidGlassNavPolicy.selectedInk(colors.primary, colors.surfaceContainer, colors.onSurface)
    val tabColors = NavigationBarItemDefaults.colors(
        selectedIconColor = ink,
        selectedTextColor = ink,
        indicatorColor = Color.Transparent,
    )
    NavigationBar(
        modifier = modifier.clip(RoundedCornerShape(28.dp)),
        windowInsets = WindowInsets(0, 0, 0, 0),
    ) {
        for (tab in AppTab.entries) {
            val selected = tab == currentTab
            val showCount = tab == AppTab.FAVORITES && favoriteCount > 0
            NavigationBarItem(
                selected = selected,
                colors = tabColors,
                enabled = enabled,
                onClick = { onSelect(tab) },
                icon = {
                    BadgedBox(badge = {
                        if (showCount) Badge(Modifier.clearAndSetSemantics {}) {
                            Text(if (favoriteCount > 99) "99+" else favoriteCount.toString())
                        }
                    }) {
                        Icon(if (selected) tab.selectedIcon else tab.unselectedIcon, contentDescription = null)
                    }
                },
                label = {
                    Text(tab.label, modifier = Modifier.clearAndSetSemantics {
                        contentDescription = if (showCount) "${tab.label}，$favoriteCount 个收藏" else tab.label
                    })
                },
            )
        }
    }
}
