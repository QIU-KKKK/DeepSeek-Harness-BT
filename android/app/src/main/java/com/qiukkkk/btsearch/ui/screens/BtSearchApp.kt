package com.qiukkkk.btsearch.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.vm.MainViewModel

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
 * - 悬浮胶囊导航栏：胶囊本体 52dp（每个 Tab 触控高度 48dp + 上下 2dp）+ 底部外边距 14dp + 呼吸间距 8dp。
 * - 多选批量操作岛：岛体 56dp（48dp 图标按钮 + 上下 4dp）+ 距内容区底部 86dp + 呼吸间距 8dp。
 *
 * 各页面的滚动容器底部 contentPadding / Snackbar 均复用这两个常量，避免三键导航时被胶囊盖住；
 * 系统导航条 / IME / 刘海 / 侧边导航的 inset 由 [BtSearchApp] 根内容区统一让出，子组件不再重复让出。
 */
internal val BottomBarClearance: Dp = 74.dp
internal val BatchIslandClearance: Dp = 150.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BtSearchApp(
    viewModel: MainViewModel,
    onOpenMagnet: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onCopy: (String, String) -> Unit,
    onShare: (String) -> Unit,
    onExportFavorites: () -> Unit,
    onImportFavorites: () -> Unit,
    onApplyIconMode: (IconMode) -> Unit,
) {
    val state by viewModel.state.collectAsState()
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
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // 标记系统 inset 已被根内容消费，避免未来子组件再次 insetsPadding 时重复让出。
                .consumeWindowInsets(innerPadding),
        ) {
            AnimatedContent(
                targetState = currentTab,
                transitionSpec = {
                    fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                },
                label = "tab_content",
                modifier = Modifier.fillMaxSize(),
            ) { tab ->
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
                        )

                        AppTab.SETTINGS -> SettingsScreen(
                            state = state,
                            viewModel = viewModel,
                            onApplyIconMode = onApplyIconMode,
                        )
                    }
                }
            }

            // 极简悬浮胶囊底部导航栏（多选模式让位给批量操作岛；键盘弹出时淡出，避免压在键盘上）
            AnimatedVisibility(
                visible = !multiSelect && !imeVisible,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(120)),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                FloatingPillNavBar(
                    currentTab = currentTab,
                    favoriteCount = state.favorites.size,
                    onSelect = { tab ->
                        if (tab == AppTab.SEARCH && currentTab == AppTab.SEARCH && (state.hasSearched || state.isSearching)) {
                            viewModel.goHome()
                        } else {
                            currentTab = tab
                        }
                    },
                    modifier = Modifier
                        .padding(bottom = 14.dp, start = 24.dp, end = 24.dp),
                )
            }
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
) {
    SnackbarHost(
        hostState = hostState,
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp)
            .padding(bottom = if (aboveBatchIsland) BatchIslandClearance else BottomBarClearance),
    )
}

@Composable
private fun FloatingPillNavBar(
    currentTab: AppTab,
    favoriteCount: Int,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
    ) {
        // 每个 Tab 至少 48dp 触控高度 + 上下各 2dp = 胶囊总高 52dp（对应 BottomBarClearance 的 74dp 常量）。
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppTab.entries.forEach { tab ->
                val selected = tab == currentTab
                val bgColor = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    Color.Transparent
                }
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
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
                        .background(bgColor)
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
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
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
