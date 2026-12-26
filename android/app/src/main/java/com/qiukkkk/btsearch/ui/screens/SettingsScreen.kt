package com.qiukkkk.btsearch.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.AccentPreset
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.CornerStyle
import com.qiukkkk.btsearch.model.HealthResult
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SourceMeta
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.ui.theme.BtStatusColors
import com.qiukkkk.btsearch.ui.theme.EffectiveFontScale
import com.qiukkkk.btsearch.ui.theme.LocalBtStatusColors
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class,
)
@Suppress("DEPRECATION")
@Composable
fun SettingsScreen(
    state: UiState,
    viewModel: MainViewModel,
    onApplyIconMode: (IconMode) -> Unit,
) {
    val prefs = state.prefs
    val corner = LocalCornerStyle.current.cardDp.dp
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showClearGrabbedDialog by remember { mutableStateOf(false) }
    var showResetPrefsDialog by remember { mutableStateOf(false) }
    // 恢复默认设置时递增，通知带草稿输入框/滑杆放弃本地草稿并同步为新的外部值。
    var resetToken by remember { mutableStateOf(0) }
    // 健康检查结果按来源 id 建一次 Map，避免 22 行来源逐行调用 HealthResultList.get(id) 线性扫描。
    val healthById = remember(state.healthResults) { state.healthResults.associateBy { it.id } }
    val statusColors = LocalBtStatusColors.current
    // 底部留白由 BtSearchApp 按胶囊导航栏实测高度下发（1.0x 下 74dp；大字体下胶囊变高时同步增大）。
    val bottomBarClearance = LocalBottomBarClearance.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp)
            // 根内容区已让出系统导航条/IME，这里只需让出悬浮胶囊导航栏的实际高度（LocalBottomBarClearance）。
            .padding(bottom = bottomBarClearance),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "设置",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // ==================== 外观 ====================
        SettingsGroupCard(
            title = "外观",
            icon = Icons.Rounded.Palette,
            cornerDp = corner,
        ) {
            Text("主题模式", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 旧的 AMOLED 模式已解耦为独立开关，仅保留在枚举中做反序列化兜底。
                ThemeMode.entries.filter { it != ThemeMode.AMOLED }.forEach { mode ->
                    FilterChip(
                        selected = prefs.themeMode == mode,
                        onClick = { viewModel.updatePrefs { it.copy(themeMode = mode) } },
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("纯黑背景（AMOLED）", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (prefs.themeMode == ThemeMode.LIGHT) {
                            "当前为浅色模式；切至跟随系统或深色后生效"
                        } else {
                            "在系统切换暗黑模式或深色模式下使用 #000000 纯黑背景"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = prefs.pureBlack,
                    onCheckedChange = { checked ->
                        viewModel.updatePrefs { it.copy(pureBlack = checked) }
                    },
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Material You 动态取色", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "跟随系统壁纸自动生成配色方案",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = prefs.dynamicColor,
                        onCheckedChange = { checked ->
                            viewModel.updatePrefs { it.copy(dynamicColor = checked) }
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("强调色预设", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AccentPreset.entries.forEach { preset ->
                    val selected = prefs.accentPreset == preset
                    val color = Color(preset.primaryHex)
                    // 外层 48dp 触控容器（selectable + Role.RadioButton + selected 语义），
                    // 内层保持 34dp 视觉圆点；名称作为读屏标签，Check 仅作视觉标记不再重复朗读。
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = {
                                    viewModel.updatePrefs {
                                        it.copy(accentPreset = preset, dynamicColor = false)
                                    }
                                },
                            )
                            .semantics { contentDescription = preset.label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(color)
                                .then(
                                    if (selected) {
                                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    } else {
                                        Modifier
                                    }
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("卡片密度", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardDensity.entries.forEach { density ->
                    FilterChip(
                        selected = prefs.cardDensity == density,
                        onClick = { viewModel.updatePrefs { it.copy(cardDensity = density) } },
                        label = { Text(density.label, fontSize = 12.sp) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            // 拖动期间只更新本组件内的草稿值（不触发整棵主题/LocalDensity 重算），松手/离开时才提交。
            FontScalePreference(
                fontScale = prefs.fontScale,
                onCommit = { v -> viewModel.updatePrefs { it.copy(fontScale = v) } },
                syncSignal = resetToken,
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text("圆角风格", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CornerStyle.entries.forEach { cs ->
                    FilterChip(
                        selected = prefs.cornerStyle == cs,
                        onClick = { viewModel.updatePrefs { it.copy(cornerStyle = cs) } },
                        label = { Text(cs.label, fontSize = 12.sp) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text("应用图标模式", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconMode.entries.forEach { mode ->
                    FilterChip(
                        selected = prefs.iconMode == mode,
                        onClick = {
                            viewModel.updatePrefs { it.copy(iconMode = mode) }
                            onApplyIconMode(mode)
                        },
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }
        }

        // ==================== 数据源与网络 ====================
        SettingsGroupCard(
            title = "数据源与网络",
            icon = Icons.Rounded.NetworkCheck,
            cornerDp = corner,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "已启用 ${prefs.enabledSources.size} / ${ALL_SOURCES.size} 个源",
                    style = MaterialTheme.typography.labelLarge,
                )
                FilledTonalButton(
                    onClick = viewModel::runHealthCheck,
                    enabled = !state.isCheckingHealth,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    if (state.isCheckingHealth) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("测速中…", fontSize = 12.sp)
                    } else {
                        Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("一键测速", fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            ALL_SOURCES.forEach { src ->
                // 稳定 key：来源顺序不变时行实例可复用；行内只读稳定参数，整行 toggleable（Role.Switch）。
                key(src.id) {
                    SourceToggleRow(
                        source = src,
                        enabled = prefs.enabledSources.contains(src.id),
                        health = healthById[src.id],
                        statusColors = statusColors,
                        onCheckedChange = { checked ->
                            viewModel.updatePrefs { p ->
                                val next = p.enabledSources.toMutableSet()
                                if (checked) next.add(src.id) else next.remove(src.id)
                                p.copy(enabledSources = next)
                            }
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            // 本地草稿 + 400ms 防抖提交；IME「完成」/失焦立即提交，页面离开时补交最后一次草稿。
            DebouncedPrefTextField(
                value = prefs.clmMirrors,
                onCommit = { v -> viewModel.updatePrefs { it.copy(clmMirrors = v) } },
                label = "自定义磁力猫镜像（逗号分隔）",
                modifier = Modifier.fillMaxWidth(),
                syncSignal = resetToken,
            )

            Spacer(modifier = Modifier.height(10.dp))
            DebouncedPrefTextField(
                value = prefs.proxyUrl,
                onCommit = { v -> viewModel.updatePrefs { it.copy(proxyUrl = v) } },
                label = "HTTP / SOCKS5 代理地址",
                placeholder = "例如 http://127.0.0.1:7890 或 socks5://[::1]:1080",
                isValid = { v -> v.isBlank() || BtRepository.isValidProxy(v) },
                invalidHint = "代理格式无效，支持 http/socks5://host:port 或 [ipv6]:port",
                modifier = Modifier.fillMaxWidth(),
                syncSignal = resetToken,
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动追加公共 Tracker", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "在磁力链接后附加高频 Tracker 提升连接速度",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = prefs.appendTrackers,
                    onCheckedChange = { checked ->
                        viewModel.updatePrefs { it.copy(appendTrackers = checked) }
                    },
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("默认匹配模式", style = MaterialTheme.typography.labelLarge)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MatchMode.entries.forEach { mode ->
                    FilterChip(
                        selected = prefs.defaultMatchMode == mode,
                        onClick = { viewModel.updatePrefs { it.copy(defaultMatchMode = mode) } },
                        label = { Text(mode.label, fontSize = 12.sp) },
                    )
                }
            }
        }

        // ==================== 数据与关于 ====================
        SettingsGroupCard(
            title = "数据与关于",
            icon = Icons.Rounded.Info,
            cornerDp = corner,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (state.grabbedKeys.isNotEmpty()) {
                            showClearGrabbedDialog = true
                        } else {
                            viewModel.showMessage("当前暂无已取用记录")
                        }
                    }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("已取用记录", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "当前共 ${state.grabbedKeys.size} 条（自动标记避免重复下载）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "清空已取用记录",
                    tint = if (state.grabbedKeys.isNotEmpty()) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showClearHistoryDialog = true }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("清空搜索历史", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "当前共 ${state.history.size} 条历史记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "清空搜索历史",
                    tint = MaterialTheme.colorScheme.error,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showResetPrefsDialog = true }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("恢复默认设置", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "重置外观、搜索源与网络选项（保留收藏与搜索历史）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = "恢复默认设置",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("应用版本", style = MaterialTheme.typography.bodyMedium)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "v1.2.2 (Android)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("清空搜索历史？") },
            text = { Text("将移除全部 ${state.history.size} 条最近搜索记录。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearHistory()
                        showClearHistoryDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (showClearGrabbedDialog) {
        AlertDialog(
            onDismissRequest = { showClearGrabbedDialog = false },
            title = { Text("清空已取用记录？") },
            text = { Text("将清除全部 ${state.grabbedKeys.size} 条「已取」标记，不会影响收藏夹与搜索历史。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearGrabbed()
                        showClearGrabbedDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearGrabbedDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (showResetPrefsDialog) {
        AlertDialog(
            onDismissRequest = { showResetPrefsDialog = false },
            title = { Text("恢复默认设置？") },
            text = { Text("外观、默认匹配模式、启用搜索源、镜像与代理等设置将恢复初始默认值；收藏夹与搜索历史会完整保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.resetPrefsToDefaults()
                        // 强制带草稿的输入框/滑杆放弃本地草稿并同步为重置后的外部值。
                        resetToken += 1
                        showResetPrefsDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("确认恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetPrefsDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SettingsGroupCard(
    title: String,
    icon: ImageVector,
    cornerDp: androidx.compose.ui.unit.Dp,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerDp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

/**
 * 来源开关行：
 * - 整行 `toggleable(role = Role.Switch)`，Switch 本体 `onCheckedChange = null`，合并点击与无障碍语义，避免内外重复触发；
 * - 只接收稳定参数（SourceMeta / Boolean / HealthResult? / 状态色），配合外层 `key(src.id)` 复用。
 */
@Composable
private fun SourceToggleRow(
    source: SourceMeta,
    enabled: Boolean,
    health: HealthResult?,
    statusColors: BtStatusColors,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(source.colorHex)),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = source.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    if (health != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        val healthColor = if (health.ok) statusColors.success else statusColors.danger
                        Text(
                            text = if (health.ok) "${health.latencyMs}ms" else "超时",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = healthColor,
                        )
                    }
                }
                Text(
                    text = source.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
        }
        // 点击语义由整行 toggleable 承担；Switch 仅展示状态，避免与父级各触发一次更新。
        Switch(
            checked = enabled,
            onCheckedChange = null,
        )
    }
}

/**
 * 带本地草稿的偏好输入框：
 * - 每次输入只更新草稿（不触发 updatePrefs/DataStore 写入）；
 * - 输入停顿 400ms 自动提交；IME「完成」或失焦立即提交；离开组合（切 Tab / 退出页面）时补交最后一次草稿；
 * - 外部 prefs 变化且本框未聚焦时同步草稿；`syncSignal` 变化（恢复默认设置）时即使聚焦也强制同步。
 */
@Composable
private fun DebouncedPrefTextField(
    value: String,
    onCommit: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isValid: (String) -> Boolean = { true },
    invalidHint: String? = null,
    syncSignal: Int = 0,
) {
    val focusManager = LocalFocusManager.current
    var draft by rememberSaveable { mutableStateOf(value) }
    val focused = remember { mutableStateOf(false) }
    val latestDraft by rememberUpdatedState(draft)
    val latestValue by rememberUpdatedState(value)
    var lastSyncSignal by remember { mutableStateOf(syncSignal) }

    LaunchedEffect(value, syncSignal) {
        val forced = syncSignal != lastSyncSignal
        lastSyncSignal = syncSignal
        if (draft != value && (forced || !focused.value)) {
            draft = value
        }
    }

    LaunchedEffect(draft) {
        if (draft == latestValue) return@LaunchedEffect
        delay(400)
        if (draft != latestValue) onCommit(draft)
    }

    DisposableEffect(Unit) {
        onDispose {
            if (latestDraft != latestValue) onCommit(latestDraft)
        }
    }

    val isError = draft.isNotBlank() && !isValid(draft)
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        label = { Text(label) },
        placeholder = placeholder?.let { hint -> { Text(hint) } },
        isError = isError,
        supportingText = if (isError && invalidHint != null) {
            { Text(invalidHint) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(
            onDone = {
                if (latestDraft != latestValue) onCommit(latestDraft)
                focusManager.clearFocus()
            },
        ),
        modifier = modifier.onFocusChanged { focusState ->
            if (focusState.isFocused) {
                focused.value = true
            } else if (focused.value) {
                focused.value = false
                if (latestDraft != latestValue) onCommit(latestDraft)
            }
        },
    )
}

/**
 * 字号缩放滑杆：
 * - 拖动期间只更新本组件内的草稿值与显示文本，不调用 updatePrefs（避免每个 tick 触发整 App 的
 *   LocalDensity/fontScale 变化与全量重排）；
 * - `onValueChangeFinished`（松手）时才提交；离开组合时补交未提交的草稿；
 * - 外部 fontScale 变化且未在拖动时同步草稿，`syncSignal` 变化时强制同步。
 */
@Composable
private fun FontScalePreference(
    fontScale: Float,
    onCommit: (Float) -> Unit,
    syncSignal: Int,
) {
    var draft by rememberSaveable { mutableStateOf(fontScale) }
    val dragging = remember { mutableStateOf(false) }
    val latestDraft by rememberUpdatedState(draft)
    val latestFontScale by rememberUpdatedState(fontScale)
    var lastSyncSignal by remember { mutableStateOf(syncSignal) }
    // 系统字号倍率（不受应用内主题覆盖影响）；与应用倍率按主题同一纯函数计算最终生效倍率。
    val systemFontScale = LocalContext.current.resources.configuration.fontScale
    val effectiveScale = EffectiveFontScale.of(systemFontScale, draft)

    LaunchedEffect(fontScale, syncSignal) {
        val forced = syncSignal != lastSyncSignal
        lastSyncSignal = syncSignal
        if (draft != fontScale && (forced || !dragging.value)) {
            draft = fontScale
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (latestDraft != latestFontScale) onCommit(latestDraft)
        }
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("字号缩放", style = MaterialTheme.typography.labelLarge)
            Text(
                text = String.format(Locale.US, "应用 %.2fx", draft),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Slider(
            value = draft,
            onValueChange = { v ->
                dragging.value = true
                draft = ((v * 20).toInt() / 20f).coerceIn(0.85f, 1.25f)
            },
            onValueChangeFinished = {
                dragging.value = false
                if (latestDraft != latestFontScale) onCommit(latestDraft)
            },
            valueRange = 0.85f..1.25f,
        )
        Text(
            text = String.format(
                Locale.US,
                "实际生效 %.2fx（系统 %.2fx × 应用 %.2fx，最终上限 %.2fx）",
                effectiveScale,
                systemFontScale,
                draft,
                EffectiveFontScale.MAX,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
