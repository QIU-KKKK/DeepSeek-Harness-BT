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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.AccentPreset
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.CornerStyle
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.ui.theme.LocalBtStatusColors
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.vm.UiState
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .padding(bottom = 96.dp),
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
                            )
                            .clickable {
                                viewModel.updatePrefs {
                                    it.copy(accentPreset = preset, dynamicColor = false)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = preset.label,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("字号缩放", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = String.format(Locale.US, "%.2fx", prefs.fontScale),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Slider(
                value = prefs.fontScale,
                onValueChange = { v ->
                    val snapped = (v * 20).toInt() / 20f
                    viewModel.updatePrefs { it.copy(fontScale = snapped.coerceIn(0.85f, 1.25f)) }
                },
                valueRange = 0.85f..1.25f,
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
                val enabled = prefs.enabledSources.contains(src.id)
                val health = state.healthResults[src.id]
                val statusColors = LocalBtStatusColors.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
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
                                .background(Color(src.colorHex)),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = src.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (health != null) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val hc = if (health.ok) statusColors.success else statusColors.danger
                                    Text(
                                        text = if (health.ok) "${health.latencyMs}ms" else "超时",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = hc,
                                    )
                                }
                            }
                            Text(
                                text = src.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Switch(
                        checked = enabled,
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

            OutlinedTextField(
                value = prefs.clmMirrors,
                onValueChange = { v -> viewModel.updatePrefs { it.copy(clmMirrors = v) } },
                label = { Text("自定义磁力猫镜像（逗号分隔）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(10.dp))
            val proxyInvalid = prefs.proxyUrl.isNotBlank() && !BtRepository.isValidProxy(prefs.proxyUrl)
            OutlinedTextField(
                value = prefs.proxyUrl,
                onValueChange = { v -> viewModel.updatePrefs { it.copy(proxyUrl = v) } },
                label = { Text("HTTP / SOCKS5 代理地址") },
                placeholder = { Text("例如 http://127.0.0.1:7890 或 socks5://[::1]:1080") },
                isError = proxyInvalid,
                supportingText = if (proxyInvalid) {
                    { Text("代理格式无效，支持 http/socks5://host:port 或 [ipv6]:port") }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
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
