package com.qiukkkk.btsearch.ui.screens

import android.animation.ValueAnimator
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ExperimentalGraphicsApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.vm.MainViewModel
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
 * - 悬浮胶囊导航栏：胶囊本体 52dp（每个 Tab 触控高度 48dp + 上下 2dp）+ 底部外边距 14dp + 呼吸间距 8dp = 74dp。
 * - 多选批量操作岛：岛体 56dp（48dp 图标按钮 + 上下 4dp）+ 距内容区底部 86dp + 呼吸间距 8dp = 150dp。
 *
 * 阶段 4 起这两个值不再是固定 clearance：胶囊/批量岛在 [onSizeChanged] 中把实际高度（px）上报给
 * [BottomBarMetrics]，[BtSearchApp] 再按 [pillBarClearanceFor] / [batchIslandClearanceFor] 推导实际留白，
 * 通过 [LocalBottomBarClearance] / [LocalBatchIslandClearance] 下发给三个页面与 Snackbar。
 * 字号放大（最高 2.0x）导致胶囊变高时留白同步增长；1.0x 下实测 52dp/56dp 的推导结果与下面两个常量完全一致。
 *
 * 各页面的滚动容器底部 contentPadding / Snackbar 均复用下发的实际留白，避免三键导航时被胶囊盖住；
 * 系统导航条 / IME / 刘海 / 侧边导航的 inset 由 [BtSearchApp] 根内容区统一让出，子组件不再重复让出。
 */
internal val BottomBarClearance: Dp = 74.dp
internal val BatchIslandClearance: Dp = 150.dp

/** 悬浮胶囊导航栏距内容区底部的固定外边距。 */
private val PillBottomMargin: Dp = 14.dp

/** 多选批量操作岛距内容区底部的固定外边距（多选时导航栏隐藏，岛独立悬浮）。 */
internal val BatchIslandBottomMargin: Dp = 86.dp

/** 悬浮元素与可滚动内容之间的呼吸间距。 */
private val BarBreathGap: Dp = 8.dp

/** 回顶按钮与悬浮胶囊顶部之间的间距：1.0x 下 74 + 24 = 98dp，保持阶段 3 布局。 */
internal val BackToTopGap: Dp = 24.dp

/** 胶囊导航栏实际留白 = 实测胶囊高度 + 底部外边距 + 呼吸间距（1.0x / 52dp → 74dp）。 */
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

/** 回顶按钮底部偏移 = 导航栏实际留白 + 间距（1.0x → 98dp），随胶囊增高同步上移。 */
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

    val isInSearchResults = currentTab == AppTab.SEARCH && (state.hasSearched || state.isSearching)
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
    // 极简悬浮胶囊底部导航栏（多选模式让位给批量操作岛；键盘弹出时隐藏，避免压在键盘上）
    val navBarVisible = !multiSelect && !imeVisible
    // 阶段 45：液态玻璃背板。页面内容被录制成一个图层，导航栏在自身区域内裁剪并模糊重绘该图层；
    // 仅在 Android 12+ 且导航栏可见时录制（低版本/隐藏时零额外开销，走静态高光玻璃回退）。
    val navBackdropLayer = rememberGraphicsLayer()
    val contentLayerOrigin = remember { mutableStateOf(Offset.Zero) }
    val recordBackdrop = LiquidGlassNavPolicy.shouldRecordBackdrop(Build.VERSION.SDK_INT, navBarVisible)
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
        if (tab == AppTab.SEARCH && currentTab == AppTab.SEARCH && (state.hasSearched || state.isSearching)) {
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
            LocalBottomBarMetrics provides metrics,
            LocalBottomBarClearance provides bottomBarClearance,
            LocalBatchIslandClearance provides batchIslandClearance,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // 阶段 47：全屏环境光背景（AMOLED 纯黑自动跳过）；画在 padding 之前覆盖系统栏区域，
                    // 页面内容与玻璃导航栏叠在其上，让页面不再平涂、玻璃也有可折射的环境色。
                    .ambientBackdrop(
                        background = scheme.background,
                        primary = scheme.primary,
                        tertiary = scheme.tertiary,
                    )
                    .padding(innerPadding)
                    // 标记系统 inset 已被根内容消费，避免未来子组件再次 insetsPadding 时重复让出。
                    .consumeWindowInsets(innerPadding),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { contentLayerOrigin.value = it.positionInRoot() }
                        .drawWithContent {
                            if (recordBackdrop) {
                                // 将当前页面（含滚动内容）录制成图层，供导航栏裁剪取景并实时模糊。
                                navBackdropLayer.record { this@drawWithContent.drawContent() }
                                drawLayer(navBackdropLayer)
                            } else {
                                drawContent()
                            }
                        },
                ) {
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
                                onImportFavorites = onImportFavorites,
                                onGoSearch = { currentTab = AppTab.SEARCH },
                                onApplyIconMode = onApplyIconMode,
                            )
                        }
                    }
                }

                if (animationsEnabled) {
                    AnimatedVisibility(
                        visible = navBarVisible,
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(120)),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    ) {
                        FloatingPillNavBar(
                            currentTab = currentTab,
                            favoriteCount = state.favorites.size,
                            onSelect = onSelectTab,
                            animationsEnabled = animationsEnabled,
                            backdropLayer = navBackdropLayer,
                            contentOrigin = contentLayerOrigin,
                            modifier = Modifier
                                .padding(bottom = PillBottomMargin, start = 24.dp, end = 24.dp),
                        )
                    }
                } else if (navBarVisible) {
                    // 关闭动画：直接出现/消失，不执行 fade 过渡。
                    FloatingPillNavBar(
                        currentTab = currentTab,
                        favoriteCount = state.favorites.size,
                        onSelect = onSelectTab,
                        animationsEnabled = animationsEnabled,
                        backdropLayer = navBackdropLayer,
                        contentOrigin = contentLayerOrigin,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = PillBottomMargin, start = 24.dp, end = 24.dp),
                    )
                }
            }
        }
    }
}

/**
 * 当前 Tab 的页面内容。供 [AnimatedContent] 分支与「系统关闭动画」的直接渲染分支共用，
 * 保证两条路径的页面树、SaveableStateProvider key 完全一致，切换动画开关不会丢失可保存状态。
 */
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

/**
 * 阶段 45：液态玻璃悬浮胶囊导航栏（参考 Pixiv-Shaft 的 WitLiquidGlassTabBar）。
 *
 * - Android 12+：页面内容已由 [BtSearchApp] 录制到 [backdropLayer]，这里在「胶囊 + 模糊采样边距」
 *   大小的独立图层里裁剪取景并应用 [BlurEffect]，再把模糊结果铺回胶囊内部；因此玻璃下方是真实
 *   滚动内容的实时模糊，而不是一张静态半透明色块。
 * - Android 8–11：跳过图层录制与模糊，仅绘制半透明表面染色 + 高光描边 + 选中透镜，保持玻璃观感。
 * - 实测高度、48dp 触控目标、读屏语义（Role.Tab / selected / contentDescription / 角标）保持不变。
 */
@OptIn(ExperimentalGraphicsApi::class)
@Composable
private fun FloatingPillNavBar(
    currentTab: AppTab,
    favoriteCount: Int,
    onSelect: (AppTab) -> Unit,
    animationsEnabled: Boolean,
    backdropLayer: GraphicsLayer,
    contentOrigin: State<Offset>,
    modifier: Modifier = Modifier,
) {
    val metrics = LocalBottomBarMetrics.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val shape = RoundedCornerShape(32.dp)
    val isDark = LiquidGlassNavPolicy.isDarkScheme(scheme.background)
    val backdropBlurEnabled = LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)
    val blurRadiusPx = LiquidGlassNavPolicy.blurRadiusPx(density.density, isDark)
    val samplePadPx = LiquidGlassNavPolicy.samplePaddingPx(blurRadiusPx)
    val blurEffect: RenderEffect? = remember(backdropBlurEnabled, blurRadiusPx) {
        if (backdropBlurEnabled && blurRadiusPx > 0f) {
            BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)
        } else {
            null
        }
    }
    val blurLayer = rememberGraphicsLayer()
    val barOriginInRoot = remember { mutableStateOf(Offset.Zero) }
    // 阶段 47：主色折射光晕跟随选中 Tab 平滑移动；系统关闭动画时直接落位。
    val selectedTabIndex = AppTab.entries.indexOf(currentTab).coerceAtLeast(0)
    val accentTarget = LiquidGlassNavPolicy.selectedTabFraction(selectedTabIndex, AppTab.entries.size)
    val accentProgress by animateFloatAsState(
        targetValue = accentTarget,
        animationSpec = if (animationsEnabled) {
            spring(dampingRatio = 0.88f, stiffness = 420f)
        } else {
            snap()
        },
        label = "nav_accent_glow",
    )

    // 玻璃表面染色：浅色近白纱 / 深色偏暗纱，顶部略亮、底部略实，让文字图标始终有足够对比度。
    val tintTop = scheme.surface.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, 0f))
    val tintMid = scheme.surface.copy(
        alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, LiquidGlassNavPolicy.GRADIENT_MID_STOP),
    )
    val tintBottom = scheme.surface.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, 1f))
    val accentGlow = scheme.primary.copy(alpha = if (isDark) 0.22f else 0.12f)
    val secondaryGlow = scheme.tertiary.copy(alpha = if (isDark) 0.14f else 0.08f)
    val sheenColor = Color.White.copy(alpha = if (isDark) 0.16f else 0.34f)
    val rimTop = Color.White.copy(alpha = if (isDark) 0.58f else 0.90f)
    val rimMid = Color.White.copy(alpha = if (isDark) 0.10f else 0.28f)
    val rimAccent = scheme.primary.copy(alpha = if (isDark) 0.42f else 0.22f)
    // 浅色主题右下缘用主题 outline 的淡描边勾勒胶囊轮廓；深色主题仍用白色高光收边。
    val rimBottom = if (isDark) {
        Color.White.copy(alpha = 0.26f)
    } else {
        scheme.outline.copy(alpha = 0.40f)
    }
    val specularLine = Color.White.copy(alpha = if (isDark) 0.30f else 0.55f)

    Box(
        // 上报胶囊本体实测高度（不含外层 padding/align），供 [BtSearchApp] 推导页面底部留白。
        modifier = modifier.onSizeChanged { metrics.pillHeightPx = it.height }
            .onGloballyPositioned { barOriginInRoot.value = it.positionInRoot() }
            .shadow(
                elevation = 16.dp,
                shape = shape,
                clip = false,
                ambientColor = scheme.primary.copy(alpha = 0.42f),
                spotColor = Color.Black.copy(alpha = 0.45f),
            )
            .clip(shape),
    ) {
        // 阶段 47：玻璃背板独立成层。drawBehind 只绘制模糊/染色/高光/描边、不含任何子节点；
        // 子层（光晕弹簧、透镜弹簧）失效时不会让背板重新录制或重复执行背景模糊。
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawBehind {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@drawBehind
                val origin = barOriginInRoot.value - contentOrigin.value
                // 1) 实时背景模糊：仅在 Android 12+ 且模糊半径有效时执行；否则直接用半透明染色回退。
                if (blurEffect != null && samplePadPx > 0f) {
                    val pad = samplePadPx
                    val layerSize = IntSize(
                        width = (w + pad * 2f).toInt().coerceAtLeast(1),
                        height = (h + pad * 2f).toInt().coerceAtLeast(1),
                    )
                    blurLayer.renderEffect = blurEffect
                    blurLayer.record(size = layerSize) {
                        translate(left = pad - origin.x, top = pad - origin.y) {
                            drawLayer(backdropLayer)
                        }
                    }
                    translate(left = -pad, top = -pad) {
                        drawLayer(blurLayer)
                    }
                }
                // 2) 半透明玻璃纱：始终绘制（低版本即完整回退底）。
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to tintTop,
                        LiquidGlassNavPolicy.GRADIENT_MID_STOP to tintMid,
                        1f to tintBottom,
                        startY = 0f,
                        endY = h,
                    ),
                )
                // 3) 环境折射色：右下第三色静态光晕。左上主色光晕改由独立子层绘制（见下方 Box），
                // 否则光晕弹簧每帧都会让整个 drawWithContent 失效、重复录制并模糊整块玻璃背板。
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(secondaryGlow, scheme.tertiary.copy(alpha = 0f)),
                        center = Offset(w * 0.94f, h),
                        radius = w * 0.62f,
                    ),
                )
                // 4) 斜向镜面扫光：左上亮带向右下衰减，模拟玻璃弧面反射。
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            sheenColor,
                            Color.Transparent,
                            sheenColor.copy(alpha = sheenColor.alpha * 0.35f),
                            Color.Transparent,
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(w * 0.92f, h),
                    ),
                )
                // 5) 玻璃边缘：亮白 → 透明 → 主色色散 → 亮白，内缩半个描边避免被裁剪。
                val stroke = 1.dp.toPx()
                val inset = stroke / 2f
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(rimTop, rimMid, rimAccent, rimBottom),
                        start = Offset(0f, 0f),
                        end = Offset(w, h),
                    ),
                    topLeft = Offset(inset, inset),
                    size = Size(w - stroke, h - stroke),
                    cornerRadius = CornerRadius((h - stroke) / 2f),
                    style = Stroke(stroke),
                )
                // 6) 顶部高光发丝：强化「有厚度」的玻璃上缘，不在胶囊底部画深色分隔线。
                drawLine(
                    color = specularLine,
                    start = Offset(h * 0.45f, 1.2.dp.toPx()),
                    end = Offset(w - h * 0.45f, 1.2.dp.toPx()),
                    strokeWidth = 0.8.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                },
        )
        // 阶段 47：主色折射光晕独立成层，随选中 Tab 平移时只重绘这一层，不触发玻璃背板重录/重模糊。
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawBehind {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accentGlow, scheme.primary.copy(alpha = 0f)),
                            center = Offset(
                                size.width * LiquidGlassNavPolicy.accentGlowCenterX(accentProgress),
                                0f,
                            ),
                            radius = size.width * LiquidGlassNavPolicy.ACCENT_GLOW_RADIUS_FACTOR,
                        ),
                    )
                },
        )
        // 每个 Tab 至少 48dp 触控高度 + 上下各 2dp = 1.0x 下胶囊总高 52dp（≥48dp 的触控目标不随字号缩小）。
        // 大字体下选中标签行高可能超过 48dp，胶囊实际变高由 onSizeChanged 上报，页面留白同步增大。
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in AppTab.entries) {
                val selected = tab == currentTab
                val contentColor = if (selected) {
                    // 与透镜的 surface↔primary 混色底配对：浅色主题深字、深色/AMOLED 浅字，
                    // 不依赖可能被动态取色反转的 primaryContainer/onPrimaryContainer。
                    scheme.onSurface
                } else {
                    scheme.onSurfaceVariant
                }
                // 选中态「液态透镜」：弹簧淡入 + 从 0.90x 舒展到 1.0x（带轻微过冲）；
                // 系统关闭动画时直接跳变，不产生中间帧。
                val lensProgress by animateFloatAsState(
                    targetValue = if (selected) 1f else 0f,
                    animationSpec = if (animationsEnabled) {
                        spring(dampingRatio = 0.78f, stiffness = 520f)
                    } else {
                        snap()
                    },
                    label = "nav_lens_${tab.name}",
                )
                // 可见文字只在选中时出现；标签始终通过 contentDescription 提供给读屏。
                // 读屏节点 = 「搜索，标签页，已选中」：role/selected 由 selectable 提供，
                // 可见 Text 与角标文字用 clearAndSetSemantics 屏蔽，避免与 contentDescription 重复播报。
                val tabDescription = if (tab == AppTab.FAVORITES && favoriteCount > 0) {
                    "${tab.label}，$favoriteCount 个收藏"
                } else {
                    tab.label
                }

                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .drawBehind {
                            val p = lensProgress
                            if (p > 0.01f) {
                                val alpha = p.coerceIn(0f, 1f)
                                val scale = 0.90f + 0.10f * p.coerceIn(0f, 1.08f)
                                val inset = 1.dp.toPx()
                                val lensW = (size.width - inset * 2f) * scale
                                val lensH = (size.height - inset * 2f) * scale
                                val left = (size.width - lensW) / 2f
                                val top = (size.height - lensH) / 2f
                                val radius = CornerRadius(lensH / 2f)
                                val lensSize = Size(lensW, lensH)
                                val lensTop = LiquidGlassNavPolicy.lensBaseColor(
                                    scheme.surface,
                                    scheme.primary,
                                    isDark,
                                    0f,
                                ).copy(alpha = LiquidGlassNavPolicy.lensAlpha(isDark, 0f))
                                val lensBottom = LiquidGlassNavPolicy.lensBaseColor(
                                    scheme.surface,
                                    scheme.primary,
                                    isDark,
                                    1f,
                                ).copy(alpha = LiquidGlassNavPolicy.lensAlpha(isDark, 1f))
                                // 半透明 surface↔primary 混合透镜主体（保留下方玻璃透光）。
                                drawRoundRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(lensTop, lensBottom),
                                        startY = top,
                                        endY = top + lensH,
                                    ),
                                    topLeft = Offset(left, top),
                                    size = lensSize,
                                    cornerRadius = radius,
                                    alpha = alpha,
                                )
                                // 顶部柔光：模拟水滴透镜上表面的弧形反光。
                                drawRoundRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = if (isDark) 0.20f else 0.36f),
                                            Color.Transparent,
                                        ),
                                        startY = top,
                                        endY = top + lensH * 0.56f,
                                    ),
                                    topLeft = Offset(left, top),
                                    size = lensSize,
                                    cornerRadius = radius,
                                    alpha = alpha,
                                )
                                // 透镜边缘描边：亮白 → 主色折射 → 亮白。
                                drawRoundRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = if (isDark) 0.62f else 0.92f),
                                            scheme.primary.copy(alpha = if (isDark) 0.38f else 0.24f),
                                            Color.White.copy(alpha = if (isDark) 0.28f else 0.50f),
                                        ),
                                        start = Offset(left, top),
                                        end = Offset(left + lensW, top + lensH),
                                    ),
                                    topLeft = Offset(left, top),
                                    size = lensSize,
                                    cornerRadius = radius,
                                    style = Stroke(1.dp.toPx()),
                                    alpha = alpha,
                                )
                                // 高光短划：透镜上缘的一枚小镜面高光。
                                drawRoundRect(
                                    color = Color.White.copy(alpha = if (isDark) 0.36f else 0.62f),
                                    topLeft = Offset(left + lensW * 0.22f, top + 2.dp.toPx()),
                                    size = Size(lensW * 0.56f, 1.dp.toPx()),
                                    cornerRadius = CornerRadius(1.dp.toPx()),
                                    alpha = alpha,
                                )
                            }
                        }
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelect(tab) },
                        )
                        .semantics { contentDescription = tabDescription }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (tab == AppTab.FAVORITES && favoriteCount > 0) {
                            BadgedBox(
                                badge = {
                                    Badge(
                                        containerColor = scheme.primary,
                                        contentColor = scheme.onPrimary,
                                    ) {
                                        Text(
                                            text = if (favoriteCount > 99) "99+" else favoriteCount.toString(),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clearAndSetSemantics {},
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = null,
                                tint = contentColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        if (selected) {
                            Text(
                                text = tab.label,
                                color = contentColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                        }
                    }
                }
            }
        }
    }
}
