package com.qiukkkk.btsearch.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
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

    val isInSearchResults = currentTab == AppTab.SEARCH && (state.hasSearched || state.isSearching)
    val handleBack = state.selectedKeys.isNotEmpty() ||
        isInSearchResults ||
        currentTab != AppTab.SEARCH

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
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 84.dp, start = 16.dp, end = 16.dp),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            AnimatedContent(
                targetState = currentTab,
                transitionSpec = {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(150))
                },
                label = "tab_content",
                modifier = Modifier.fillMaxSize(),
            ) { tab ->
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

            // 极简悬浮胶囊底部导航栏（在多选模式下隐藏以让位给批量操作岛）
            if (!(currentTab == AppTab.SEARCH && state.selectedKeys.isNotEmpty())) {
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
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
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
