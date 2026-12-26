package com.qiukkkk.btsearch.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
 * - 悬浮胶囊导航栏：胶囊本体 52dp（图标行 40dp + 上下 6dp）+ 底部外边距 14dp + 呼吸间距 8dp。
 * - 多选批量操作岛：岛体 56dp（40dp 图标按钮 + 上下 8dp）+ 距内容区底部 86dp + 呼吸间距 8dp。
 *
 * 各页面的滚动容器底部 contentPadding / Snackbar 均复用这两个常量，避免三键导航时被胶囊盖住；
 * 系统导航条/IME 的 inset 由 [BtSearchApp] 的根内容区统一让出，子组件不再重复 navigationBarsPadding。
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

    // Edge-to-edge 安全区：状态栏仍由 Scaffold 的 innerPadding(top) 让出；
    // 底部统一取 max(导航条, IME)。键盘可见时 IME inset 已覆盖导航条区域，取 max 可避免重复叠加。
    val density = LocalDensity.current
    val navBarBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val imeBottom = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    // 与 imePadding 同一数据源；inset > 0 即视为键盘可见（含导航条被 IME 顶起的场景）。
    val imeVisible = imeBottom > 0.dp
    val bottomInset = maxOf(navBarBottom, imeBottom)
    // Snackbar 位于 Scaffold 插槽（不受内容区 padding 约束），需自行让出底部 inset + 底部悬浮栏。
    val snackbarBottom = bottomInset + if (multiSelect) BatchIslandClearance else BottomBarClearance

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
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = snackbarBottom,
                ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .padding(bottom = bottomInset),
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
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
                val interactionSource = remember { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(bgColor)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                        ) { onSelect(tab) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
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
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label,
                                    tint = contentColor,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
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
                            )
                        }
                    }
                }
            }
        }
    }
}
