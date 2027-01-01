package com.qiukkkk.btsearch.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.HistorySnapshot
import com.qiukkkk.btsearch.data.healthBadgeText
import com.qiukkkk.btsearch.data.healthDetailText
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.AccentPreset
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.CornerStyle
import com.qiukkkk.btsearch.model.HealthResult
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.model.LayoutPage
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.SourceMeta
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.ui.theme.BtStatusColors
import com.qiukkkk.btsearch.ui.theme.AccentColors
import com.qiukkkk.btsearch.ui.theme.usesDynamicColor
import com.qiukkkk.btsearch.ui.theme.EffectiveFontScale
import com.qiukkkk.btsearch.ui.theme.LocalBtStatusColors
import com.qiukkkk.btsearch.ui.theme.LocalCornerStyle
import com.qiukkkk.btsearch.ui.theme.LocalPanelGradient
import com.qiukkkk.btsearch.ui.theme.panelSurface
import com.qiukkkk.btsearch.ui.theme.panelActionColors
import com.qiukkkk.btsearch.ui.theme.panelFilterColors
import com.qiukkkk.btsearch.vm.MainViewModel
import com.qiukkkk.btsearch.model.AppPrefs
import kotlin.math.roundToInt
import com.qiukkkk.btsearch.vm.UiState
import com.qiukkkk.btsearch.vm.NetworkReadStatus
import com.qiukkkk.btsearch.vm.HealthSummary
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 设置页 LazyColumn 左右 contentPadding。 */
internal val SettingsHorizontalPadding: Dp = 16.dp

/** 设置页 LazyColumn 顶部 contentPadding，同时用作各分组 item 之间的垂直间距。 */
internal val SettingsVerticalPadding: Dp = 14.dp

/**
 * 设置页 LazyColumn 的底部 contentPadding：
 * 根内容区已让出系统导航条/IME，这里只需再让出悬浮胶囊导航栏的实际高度（LocalBottomBarClearance），
 * 保证最后一项（数据与关于）能滚到导航栏上方；留白随大字体下胶囊实测高度同步增长。
 */
internal fun settingsListBottomPadding(bottomBarClearance: Dp): Dp =
    SettingsVerticalPadding + bottomBarClearance

/**
 * 设置页 LazyColumn 的稳定 key 契约（JVM 单测锁定）：
 * - 非来源行分组的 key 固定，不随顺序调整以外的因素变化；
 * - 每个来源行由来源 id 派生独立 key（前缀与分组 key 隔离），使来源行屏外释放/回到组合时状态不串。
 */
internal object SettingsListKeys {
    const val TITLE = "settings_title"
    const val APPEARANCE = "settings_appearance"
    const val SOURCE_HEADER = "settings_sources_header"
    const val SOURCE_ROW_PREFIX = "settings_source_"
    const val NETWORK_FOOTER = "settings_network_footer"
    const val ABOUT = "settings_about"

    /** 大分组/卡片分段的页面顺序：标题 → 外观 → 来源卡片头 → 来源卡片尾段 → 数据与关于。 */
    val sectionKeys: List<String> = listOf(TITLE, APPEARANCE, SOURCE_HEADER, NETWORK_FOOTER, ABOUT)

    fun sourceRow(sourceId: String): String = SOURCE_ROW_PREFIX + sourceId
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
)
@Suppress("DEPRECATION")
@Composable
fun SettingsScreen(
    state: UiState,
    viewModel: MainViewModel,
    onApplyIconMode: (IconMode) -> Unit,
) {
    // 顶部统一显示读取状态和重读按钮，未恢复前不让临时默认值覆盖原配置。
    if (state.networkRead != NetworkReadStatus.READY) return
    val prefs = state.prefs
    val corner = LocalCornerStyle.current.cardDp.dp
    var clearHistorySnapshot by remember { mutableStateOf<HistorySnapshot?>(null) }
    var showClearGrabbedDialog by remember { mutableStateOf(false) }
    var showResetPrefsDialog by remember { mutableStateOf(false) }
    var showResetAppearanceDialog by rememberSaveable { mutableStateOf(false) }
    // 恢复默认设置时递增，通知带草稿输入框/滑杆放弃本地草稿并同步为新的外部值。
    var resetToken by remember { mutableStateOf(0) }
    val health = remember(state.healthResults, prefs.enabledSources) {
        HealthSummary(prefs.enabledSources, state.healthResults)
    }
    var onlyFailed by rememberSaveable { mutableStateOf(false) }
    val filtering = onlyFailed && health.failed.isNotEmpty()
    val visibleSources = remember(health, filtering) { health.visibleSources(filtering) }
    // 最后一个异常恢复或被停用后，立即还原完整列表，避免没有退出入口的空白页。
    LaunchedEffect(health.failed.isEmpty()) { if (health.failed.isEmpty()) onlyFailed = false }
    val statusColors = LocalBtStatusColors.current
    // 底部留白由 BtSearchApp 按胶囊导航栏实测高度下发（1.0x 下 74dp；大字体下胶囊变高时同步增大）。
    val bottomBarClearance = LocalBottomBarClearance.current

    // 阶段 10：整页改为 LazyColumn 虚拟化。大分组各自成为独立 item；「数据源与网络」卡片拆成
    // 头部 item + 每个来源一个 item + 尾段 item（同一张圆角卡片由 SettingsCardSegment 逐段拼出），
    // 使屏外分组与屏外来源行不再组合。滚动位置由 rememberLazyListState（内部 rememberSaveable）
    // 经 BtSearchApp 的 SaveableStateProvider 在切 Tab 时自动保存/恢复。
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) {
        if (state.proxyDraft != null || !BtRepository.isValidProxy(prefs.proxyUrl)) {
            listState.scrollToItem(SettingsListKeys.sectionKeys.indexOf(SettingsListKeys.NETWORK_FOOTER) + visibleSources.size)
        } else if (prefs.enabledSources.isEmpty()) {
            listState.scrollToItem(SettingsListKeys.sectionKeys.indexOf(SettingsListKeys.SOURCE_HEADER))
        }
    }
    var viewportPx by remember { mutableStateOf(0) }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().onSizeChanged { viewportPx = it.width },
        contentPadding = PaddingValues(
            start = SettingsHorizontalPadding,
            end = SettingsHorizontalPadding,
            top = SettingsVerticalPadding,
            // 根内容区已让出系统导航条/IME，这里只需再让出悬浮胶囊导航栏的实际高度（LocalBottomBarClearance）。
            bottom = settingsListBottomPadding(bottomBarClearance),
        ),
    ) {
        item(key = SettingsListKeys.TITLE, contentType = "settings_title") {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .padding(bottom = SettingsVerticalPadding),
            )
        }

        // ==================== 外观 ====================
        item(key = SettingsListKeys.APPEARANCE, contentType = "settings_card") {
            Box(modifier = Modifier.padding(bottom = SettingsVerticalPadding)) {
                SettingsGroupCard(
                    title = "外观与自定义",
                    icon = Icons.Rounded.Palette,
                    cornerDp = corner,
                ) {
                    GlassBarPreferences(prefs, resetToken, viewModel::updatePrefs)
                    Spacer(Modifier.height(8.dp))
                    GlassPreferenceSwitch(
                        title = "面板渐变",
                        detail = "跟随主题和强调色，关闭后使用单色底，保留玻璃磨砂",
                        checked = prefs.panelGradientEnabled,
                    ) { checked -> viewModel.updatePrefs { it.copy(panelGradientEnabled = checked) } }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    AccentPreferences(prefs, viewModel::updatePrefs)
                    CustomThemeColor(prefs, viewModel::updatePrefs)
                    TextButton(onClick = { showResetAppearanceDialog = true }) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("恢复外观默认")
                    }
                    HorizontalDivider(Modifier.padding(bottom = 12.dp))
                    PageLayoutPreferences(prefs, viewportPx, viewModel::updatePrefs)
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    BrowsingPreferences(prefs, viewModel::updatePrefs)
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text("主题模式", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 旧的 AMOLED 模式已解耦为独立开关，仅保留在枚举中做反序列化兜底。
                        ThemeMode.entries.filter { it != ThemeMode.AMOLED }.forEach { mode ->
                            FilterChip(
                                colors = panelFilterColors(),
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

                    Spacer(modifier = Modifier.height(14.dp))
                    Text("卡片密度", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardDensity.entries.forEach { density ->
                            FilterChip(
                                colors = panelFilterColors(),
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
                                colors = panelFilterColors(),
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
                                colors = panelFilterColors(),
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
            }
        }

        // ==================== 数据源与网络 ====================
        // 卡片头：分组标题 / 已启用计数 / 测速已启用源。与下方来源行、尾段拼成同一张圆角卡片。
        item(key = SettingsListKeys.SOURCE_HEADER, contentType = "settings_source_header") {
            SettingsCardSegment(
                cornerDp = corner,
                isFirst = true,
                isLast = false,
            ) {
                Column(
                    modifier = Modifier.padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 16.dp,
                        bottom = 8.dp,
                    ),
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "已启用 ${health.enabledIds.size} / ${ALL_SOURCES.size} 个源",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        FilledTonalButton(
                            colors = panelActionColors(),
                            onClick = viewModel::runHealthCheck,
                            enabled = !state.isCheckingHealth && state.networkIssue == null && prefs.enabledSources.isNotEmpty(),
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
                                Text("测速已启用源", fontSize = 12.sp)
                            }
                        }
                    }
                    if (prefs.enabledSources.isEmpty()) {
                        Text("请在下方选择至少一个来源，搜索和测速不会自动启用其他来源。",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    }

                    if (health.byId.isNotEmpty()) {
                        val failed = health.failed
                        val ok = health.byId.size - failed.size
                        val missing = health.enabledIds.size - health.byId.size
                        var expanded by remember(health) { mutableStateOf(false) }
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = "可用 $ok · 异常 ${failed.size}" + if (missing > 0) " · 未测 $missing" else "",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                if (ok > 0) Box(Modifier.weight(ok.toFloat()).height(6.dp).background(statusColors.success))
                                if (failed.isNotEmpty()) Box(Modifier.weight(failed.size.toFloat()).height(6.dp).background(statusColors.danger))
                                if (missing > 0) Box(Modifier.weight(missing.toFloat()).height(6.dp).background(MaterialTheme.colorScheme.outlineVariant))
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    colors = panelFilterColors(),
                                    selected = filtering,
                                    enabled = failed.isNotEmpty(),
                                    onClick = { onlyFailed = !filtering; expanded = false },
                                    label = { Text("仅异常", fontSize = 12.sp) },
                                )
                                FilledTonalButton(
                                    colors = panelActionColors(),
                                    onClick = { viewModel.recheckFailedSources(state.healthResults) },
                                    enabled = !state.isCheckingHealth && state.networkIssue == null && failed.isNotEmpty(),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text("复测异常（${failed.size}）", fontSize = 12.sp)
                                }
                            }
                            if (filtering) {
                                TextButton(onClick = { onlyFailed = false }) { Text("显示全部来源") }
                            } else if (failed.isNotEmpty()) {
                                TextButton(onClick = { expanded = !expanded }) {
                                    Text(if (expanded) "收起异常详情" else "查看异常详情")
                                }
                                if (expanded) failed.forEach { result ->
                                    val label = ALL_SOURCES.first { it.id == result.id }.label
                                    Text(
                                        text = label + " · " + (healthDetailText(result) ?: "连接失败"),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        // 来源各占一个 LazyColumn item：屏外来源行不组合；稳定 key 让行离开/回到组合时状态不串。
        val sourceKey: (SourceMeta) -> String = { src -> SettingsListKeys.sourceRow(src.id) }
        val sourceType: (SourceMeta) -> String = { "settings_source_row" }
        val sourceRow: @Composable LazyItemScope.(SourceMeta) -> Unit = { src ->
            SettingsCardSegment(
                cornerDp = corner,
                isFirst = false,
                isLast = false,
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    // 稳定 key：来源顺序不变时行实例可复用；行内只读稳定参数，整行 toggleable（Role.Switch）。
                    key(src.id) {
                        SourceToggleRow(
                            source = src,
                            enabled = prefs.enabledSources.contains(src.id),
                            health = health.byId[src.id],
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
            }
        }

        // 完整列表与异常子集复用行内容和 key，过滤后不保留空占位项。
        if (filtering) items(
            items = visibleSources,
            key = sourceKey,
            contentType = sourceType,
            itemContent = sourceRow,
        ) else items(
            items = ALL_SOURCES,
            key = sourceKey,
            contentType = sourceType,
            itemContent = sourceRow,
        )

        // 卡片尾段：镜像 / 代理 / Tracker / 默认匹配模式；卡片底部 16dp 内边距在这一段内。
        item(key = SettingsListKeys.NETWORK_FOOTER, contentType = "settings_network_footer") {
            Column(modifier = Modifier.padding(bottom = SettingsVerticalPadding)) {
                SettingsCardSegment(
                    cornerDp = corner,
                    isFirst = false,
                    isLast = true,
                ) {
                    Column(
                        modifier = Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = 16.dp,
                        ),
                    ) {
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
                        ProxyEditor(state, viewModel)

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
                                    colors = panelFilterColors(),
                                    selected = prefs.defaultMatchMode == mode,
                                    onClick = { viewModel.updatePrefs { it.copy(defaultMatchMode = mode) } },
                                    label = { Text(mode.label, fontSize = 12.sp) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // ==================== 数据与关于 ====================
        item(key = SettingsListKeys.ABOUT, contentType = "settings_card") {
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
                        .clickable(enabled = state.historyReadFailed || state.historySnapshot.clearCount > 0) {
                            if (state.historyReadFailed) viewModel.retryHistoryRead()
                            else clearHistorySnapshot = state.historySnapshot
                        }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (state.historyReadFailed) "重新读取搜索历史" else "清空最近搜索", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (state.historyReadFailed) "暂时无法读取，点此重试"
                            else "${state.historySnapshot.clearCount} 条非置顶记录，保留置顶和收藏标签",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (state.historyReadFailed) Icons.Rounded.RestartAlt else Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = if (state.historyReadFailed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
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
                            "重置外观、搜索源与镜像（保留代理、收藏与搜索历史）",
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
                            text = "v1.2.22 (Android)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }

    clearHistorySnapshot?.let { confirmed ->
        HistoryClearDialog(confirmed, onDismiss = { clearHistorySnapshot = null }, onConfirm = viewModel::clearHistory)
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

    if (showResetAppearanceDialog) {
        val preview = LocalFrostPreview.current
        AlertDialog(
            onDismissRequest = { showResetAppearanceDialog = false },
            title = { Text("恢复外观默认？") },
            text = {
                Text(
                    "恢复默认配色，开启面板渐变和液态玻璃底栏，将磨砂设为 50%。保留已收藏的主题色、上次自定义色、主题模式、字号、布局、网络、搜索、资源收藏和历史。",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    preview.clear()
                    viewModel.updatePrefs { it.withAppearanceDefaults() }
                    showResetAppearanceDialog = false
                }) { Text("确认恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showResetAppearanceDialog = false }) { Text("取消") }
            },
        )
    }

    if (showResetPrefsDialog) {
        AlertDialog(
            onDismissRequest = { showResetPrefsDialog = false },
            title = { Text("恢复默认设置？") },
            text = { Text("外观、默认匹配模式、启用搜索源、镜像等设置将恢复初始默认值。已收藏的主题色、上次自定义色、代理、收藏夹与搜索历史会完整保留。") },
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
    // 阶段 55：设置分组卡升级为静态玻璃材质——复用阶段 48 玻璃浮层的同一套表面染色（浅 .78/.76/.84、
    // 深 .74/.72/.80）、主/第三色折射光晕、斜向扫光、渐变描边与顶部高光。设置页不在 SearchScreen 的
    // LocalGlassBackdrop 提供范围内，容器自动跳过实时模糊，只绘制玻璃背板：无背景录制、无 RenderNode
    // 自引用风险。圆角、16dp 内边距与内容测量保持不变。
    GlassFloatingContainer(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerDp),
        cornerRadius = cornerDp,
        elevation = 4.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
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
                    modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

/**
 * 「数据源与网络」卡片的可拆分容器（阶段 10）。
 *
 * LazyColumn 无法用一个 Surface 包裹多个 item（一个 item 被释放会带走整张卡片），因此把整张圆角卡片的
 * 背景/描边在本分段上下各延伸出去，再用分段自身的 shape 裁剪：首段露出顶部圆角与上边框，中段只露出
 * 左右边框，末段露出底部圆角与下边框。多段之间不留间距，拼起来与单个 [SettingsGroupCard] 的观感一致
 * 阶段 55：分段卡改用与 [SettingsGroupCard] 静态玻璃一致的表面染色与描边（浅 .78/.76/.84、深 .74/.72/.80
 * 的 surface 染色 + 主/第三色横向折射 + 白→主色→outline 横向渐变描边）。每个来源行都是独立的
 * LazyColumn item、各自测量高度并单独 drawBehind，若逐段绘制垂直渐变/径向光晕会在每一行重新开始出现
 * 条带与光斑；因此填充/光晕/描边只沿水平方向变化，段与段之间连续无接缝。圆角仍跟随主题与 [LocalCornerStyle]。
 *
 * 约定：各段内部 16dp 内边距由调用方负责；相邻分段必须紧贴（不能加 verticalArrangement 间距）。
 */
@Composable
private fun SettingsCardSegment(
    cornerDp: Dp,
    isFirst: Boolean,
    isLast: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(
        topStart = if (isFirst) cornerDp else 0.dp,
        topEnd = if (isFirst) cornerDp else 0.dp,
        bottomStart = if (isLast) cornerDp else 0.dp,
        bottomEnd = if (isLast) cornerDp else 0.dp,
    )
    val scheme = MaterialTheme.colorScheme
    val isDark = LiquidGlassNavPolicy.isDarkScheme(scheme.background)
    val gradientEnabled = LocalPanelGradient.current
    val tint = scheme.panelSurface()
    val glassFill = if (!gradientEnabled) {
        SolidColor(tint.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, LiquidGlassNavPolicy.GRADIENT_MID_STOP)))
    } else Brush.horizontalGradient(
        colors = listOf(
            tint.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, 0f)),
            tint.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, LiquidGlassNavPolicy.GRADIENT_MID_STOP)),
            tint.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, 1f)),
        ),
    )
    val glassGlow = if (!gradientEnabled) null else Brush.horizontalGradient(
        colors = listOf(
            scheme.primary.copy(alpha = if (isDark) 0.20f else 0.10f),
            scheme.primary.copy(alpha = 0f),
            scheme.tertiary.copy(alpha = if (isDark) 0.12f else 0.07f),
        ),
    )
    val glassBorder = if (!gradientEnabled) SolidColor(scheme.primary.copy(alpha = 0.22f)) else Brush.horizontalGradient(
        colors = listOf(
            Color.White.copy(alpha = if (isDark) 0.55f else 0.88f),
            Color.White.copy(alpha = if (isDark) 0.10f else 0.26f),
            scheme.primary.copy(alpha = if (isDark) 0.40f else 0.20f),
            if (isDark) Color.White.copy(alpha = 0.24f) else scheme.outline.copy(alpha = 0.38f),
        ),
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .drawBehind {
                val cornerPx = cornerDp.toPx()
                val strokePx = 0.5.dp.toPx()
                val corner = CornerRadius(cornerPx, cornerPx)
                // 非首段向上、非末段向下各多延伸 2 个圆角半径：延伸段的圆角完全落在本段裁剪区之外，
                // 只留下连续的直边；首段/末段圆角则正好落在裁剪区内，与整卡圆角一致。
                val extend = cornerPx * 2f
                val top = if (isFirst) 0f else -extend
                val bottom = if (isLast) size.height else size.height + extend
                val height = bottom - top
                drawRoundRect(
                    brush = glassFill,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, height),
                    cornerRadius = corner,
                )
                if (glassGlow != null) drawRoundRect(
                    brush = glassGlow,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, height),
                    cornerRadius = corner,
                )
                // 与静态玻璃描边对齐：水平渐变从白高光过渡到主色色散与 outline 收边；内缩半个线宽避免被 clip 裁掉一半。
                val halfStroke = strokePx / 2f
                drawRoundRect(
                    brush = glassBorder,
                    topLeft = Offset(halfStroke, top + halfStroke),
                    size = Size(size.width - strokePx, height - strokePx),
                    cornerRadius = corner,
                    style = Stroke(width = strokePx),
                )
            },
    ) {
        content()
    }
}

private val healthTimestampFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT)

private fun formatHealthTime(checkedAtMs: Long): String =
    Instant.ofEpochMilli(checkedAtMs).atZone(ZoneId.systemDefault()).format(healthTimestampFormat)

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
                        // 阶段 19：2.0x 大字体下来源名可换行，但必须给右侧健康徽标留出位置（徽标不被挤出/裁掉）。
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (health != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        val healthColor = if (health.ok) statusColors.success else statusColors.danger
                        Text(
                            // 阶段 19：失败不再一律显示「超时」，按 detail 归类为 超时/人机验证/限流/暂不可用/失败；
                            // 成功仍显示延迟 ms。
                            text = healthBadgeText(health),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = healthColor,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = source.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
                if (health != null) {
                    Text(
                        text = "测速 " + formatHealthTime(health.checkedAtMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!health.ok && health.lastSuccessAtMs != null) {
                        Text(
                            text = "上次可用 " + formatHealthTime(health.lastSuccessAtMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = if (enabled) "未测" else "已停用",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 阶段 19：失败且 detail 非空时在来源说明下方追加具体原因（超时/限流/人机验证等），
                // 最多两行省略；2.0x 下随行高自然增长，不覆盖来源名/开关。读屏可读到完整 detail。
                val healthDetail = health?.let { healthDetailText(it) }
                if (healthDetail != null) {
                    Text(
                        text = healthDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColors.danger,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics {
                            contentDescription = "健康检查失败：$healthDetail"
                        },
                    )
                }
            }
        }
        // 点击语义由整行 toggleable 承担；Switch 仅展示状态，避免与父级各触发一次更新。
        Switch(
            checked = enabled,
            onCheckedChange = null,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProxyEditor(state: UiState, viewModel: MainViewModel) {
    val previous = state.prefs.proxyUrl
    val draft = state.proxyDraft
    val validPrevious = BtRepository.isValidProxy(previous)
    // 不把带有身份信息的旧代理原文回显到表单；草稿仅驻留 ViewModel，不写入可恢复状态。
    val text = draft ?: previous.takeIf { validPrevious }.orEmpty()
    val valid = text.isNotEmpty() && BtRepository.isValidProxy(text)
    val focus = LocalFocusManager.current
    var confirmClear by remember { mutableStateOf(false) }
    val hint = when {
        draft == null && !validPrevious -> BtRepository.proxyError(previous)
        draft != null && text.isEmpty() -> "要恢复系统网络，请选择清除代理"
        draft != null && !valid -> BtRepository.proxyError(text)
        draft != null -> "尚未应用，联网已暂停"
        else -> "支持主机名、IPv4 和 [IPv6] 加端口。SOCKS 仅限本机"
    }
    OutlinedTextField(
        value = text,
        onValueChange = viewModel::editProxy,
        enabled = !state.proxySaving,
        label = { Text("HTTP / SOCKS5 代理地址") },
        supportingText = { Text(hint) },
        isError = if (draft == null) !validPrevious else !valid,
        singleLine = true,
        visualTransformation = if ('@' in text) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, keyboardType = KeyboardType.Uri),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            colors = panelActionColors(),
            enabled = draft != null && valid && !state.proxySaving,
            onClick = { focus.clearFocus(); viewModel.applyProxy() },
        ) { Text(if (state.proxySaving) "保存中…" else "应用代理") }
        if (draft != null) {
            TextButton(
                enabled = !state.proxySaving,
                onClick = { focus.clearFocus(); viewModel.discardProxy() },
            ) { Text("放弃修改") }
        }
        if (previous.isNotEmpty()) {
            TextButton(
                enabled = !state.proxySaving,
                onClick = { focus.clearFocus(); confirmClear = true },
            ) { Text("清除代理") }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除代理？") },
            text = { Text("清除后，搜索和测速将使用系统网络，可能直接连接来源。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.applyProxy(clear = true)
                }) { Text("清除代理") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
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

/** 与整页恢复分开。不触碰字体和网络输入框的草稿，也不重置搜索条件。 */
internal fun AppPrefs.withAppearanceDefaults(): AppPrefs {
    val defaults = AppPrefs()
    return copy(
        liquidGlassBottomBar = defaults.liquidGlassBottomBar,
        glassFrostEnabled = defaults.glassFrostEnabled,
        glassFrostPercent = defaults.glassFrostPercent,
        panelGradientEnabled = defaults.panelGradientEnabled,
        dynamicColor = defaults.dynamicColor,
        useCustomAccent = false,
        accentPreset = defaults.accentPreset,
    )
}

internal val frostLevels = listOf(20 to "轻透", 50 to "标准", 80 to "柔雾")

/** null 是默认配色，Android 12 起跟随壁纸，早期系统沿用星海蓝，无须迁移既有枚举。 */
internal val accentChoices = listOf<AccentPreset?>(null) + AccentColors.fixedPresets +
    AccentPreset.entries.filterNot { it in AccentColors.fixedPresets }

internal fun AppPrefs.selectedAccent(sdk: Int): AccentPreset? =
    if (usesDynamicColor(sdk) || (dynamicColor && accentPreset == AccentPreset.GEMINI_BLUE)) null
    else accentPreset

internal fun AppPrefs.withAccentChoice(choice: AccentPreset?, sdk: Int): AppPrefs =
    if (!useCustomAccent && selectedAccent(sdk) == choice) this
    else copy(dynamicColor = choice == null, useCustomAccent = false, accentPreset = choice ?: AccentPreset.GEMINI_BLUE)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageLayoutPreferences(
    prefs: AppPrefs,
    viewportPx: Int,
    update: ((AppPrefs) -> AppPrefs) -> Unit,
) {
    val density = LocalDensity.current
    val widthDp = with(density) { viewportPx.toDp().value }
    Text("页面布局", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
    Text(
        "两页分别记忆。屏幕较窄或字号较大时自动减少列数，保留所选列数。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    for (page in LayoutPage.entries) {
        val grid = page.usesGrid(prefs)
        val preferred = page.preferredColumns(prefs)
        val actual = page.visibleColumns(prefs, widthDp, density.fontScale)
        Spacer(Modifier.height(10.dp))
        Text(page.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppearanceChoice("列表", !grid, groupLabel = page.label) {
                update { page.setGrid(it, false) }
            }
            AppearanceChoice("网格", grid, groupLabel = page.label) {
                update { page.setGrid(it, true) }
            }
        }
        if (grid) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (count in LayoutPage.OPTIONS) {
                    AppearanceChoice("$count 列", preferred == count, groupLabel = page.label) {
                        update { page.setColumns(it, count) }
                    }
                }
            }
            if (viewportPx > 0 && actual < preferred) {
                Text(
                    "${page.label}当前显示 $actual 列，空间足够时恢复 $preferred 列。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowsingPreferences(prefs: AppPrefs, update: ((AppPrefs) -> AppPrefs) -> Unit) {
    Text("浏览习惯", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(6.dp))
    GlassPreferenceSwitch(
        title = "下滑自动收起顶/底栏",
        detail = "浏览搜索结果和收藏时，上滑或点「恢复工具栏」即可找回。",
        checked = prefs.autoHideBars,
    ) { checked -> update { it.copy(autoHideBars = checked) } }
    Spacer(Modifier.height(10.dp))
    GlassPreferenceSwitch(
        title = "默认折叠筛选栏",
        detail = "新搜索先隐藏排序和来源栏，点搜索框旁的箭头展开。",
        checked = prefs.collapseFiltersByDefault,
    ) { checked -> update { it.copy(collapseFiltersByDefault = checked) } }
    Spacer(Modifier.height(12.dp))
    Text("默认搜索排序", style = MaterialTheme.typography.bodyMedium)
    Text(
        "下次提交搜索时生效，即使搜索词相同。刷新和重试保留原排序。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(4.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (field in listOf(SortField.DATE, SortField.SEEDERS, SortField.SIZE, SortField.NAME)) {
            AppearanceChoice(field.label, prefs.defaultSort == field, groupLabel = "默认搜索排序") {
                update { it.copy(defaultSort = field) }
            }
        }
    }
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (order in SortOrder.entries) {
            AppearanceChoice(order.label, prefs.defaultOrder == order, groupLabel = "默认排序方向") {
                update { it.copy(defaultOrder = order) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccentPreferences(prefs: AppPrefs, update: ((AppPrefs) -> AppPrefs) -> Unit) {
    val sdk = Build.VERSION.SDK_INT
    val dark = LiquidGlassNavPolicy.isDarkScheme(MaterialTheme.colorScheme.surface)
    val current = prefs.selectedAccent(sdk)
    val custom = prefs.useCustomAccent && !prefs.usesDynamicColor(sdk)
    val currentName = if (custom) "自定义 ${prefs.customAccentHex}" else current?.label ?: "默认星海蓝"
    Text(
        "强调色",
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.semantics { heading() },
    )
    if (sdk >= Build.VERSION_CODES.S) {
        Spacer(Modifier.height(6.dp))
        GlassPreferenceSwitch(
            title = "Material You 动态取色",
            detail = if (prefs.dynamicColor) "当前跟随壁纸。选择固定颜色后关闭动态取色。"
                else "当前使用$currentName。开启后跟随壁纸，关闭可恢复该颜色。",
            checked = prefs.dynamicColor,
        ) { checked -> update { it.copy(dynamicColor = checked) } }
    } else {
        Text(
            "当前使用$currentName，应用于主按钮和导航高亮。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(6.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        accentChoices.forEach { preset ->
            AppearanceChoice(
                label = preset?.label ?: "默认",
                selected = !custom && current == preset,
                swatch = preset?.let { AccentColors.swatch(it, dark) },
                onClick = { update { it.withAccentChoice(preset, sdk) } },
            )
        }
    }
}

/** 保持选中标记与色点等宽。切换后不挤动相邻选项，整行由 FlowRow 依可用宽度换行。 */
@Composable
private fun AppearanceChoice(
    label: String,
    selected: Boolean,
    swatch: Color? = null,
    groupLabel: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val ink = if (selected) colors.onPrimaryContainer else colors.onSurface
    Box(
        modifier = Modifier.heightIn(min = 48.dp).clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .background(if (selected) colors.primaryContainer else Color.Transparent, shape)
                .border(1.dp, if (selected) colors.primary else colors.outlineVariant, shape)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
            } else {
                Box(
                    Modifier.size(14.dp).background(swatch ?: Color.Transparent, CircleShape)
                        .border(1.dp, if (swatch == null) colors.outline else colors.onSurface.copy(alpha = 0.2f), CircleShape),
                )
            }
            val labelModifier = if (groupLabel == null) Modifier else Modifier.clearAndSetSemantics {
                contentDescription = "$groupLabel，$label"
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = ink, modifier = labelModifier)
        }
    }
}

internal class GlassFrostPreview {
    var value by mutableStateOf<Int?>(null)
        private set

    fun change(input: Float) {
        value = input.roundToInt().coerceIn(1, 100)
    }

    fun clear() { value = null }

    fun choose(percent: Int, stored: Int, save: (Int) -> Unit) {
        change(percent.toFloat())
        finish(stored, save)
    }

    fun finish(stored: Int, save: (Int) -> Unit) {
        val next = value ?: return
        clear()
        if (next != stored) save(next)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlassBarPreferences(
    prefs: AppPrefs,
    resetToken: Int,
    update: ((AppPrefs) -> AppPrefs) -> Unit,
) {
    val preview = LocalFrostPreview.current
    DisposableEffect(preview, resetToken, prefs.liquidGlassBottomBar, prefs.glassFrostEnabled) {
        onDispose { preview.clear() }
    }
    GlassPreferenceSwitch(
        title = "液态玻璃底栏",
        detail = when {
            !prefs.liquidGlassBottomBar -> "使用普通底栏，开启后可调磨砂"
            !LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT) -> "当前设备使用静态玻璃，保留磨砂设置"
            else -> "透明按钮与动态光影"
        },
        checked = prefs.liquidGlassBottomBar,
    ) { checked -> update { it.copy(liquidGlassBottomBar = checked) } }
    if (!prefs.liquidGlassBottomBar) return
    val percent = (preview.value ?: prefs.glassFrostPercent).coerceIn(1, 100)
    Spacer(Modifier.height(8.dp))
    GlassPreferenceSwitch(
        title = "底栏磨砂",
        detail = if (prefs.glassFrostEnabled) "磨砂强度 $percent%" else "已关闭，保留上次强度 $percent%",
        checked = prefs.glassFrostEnabled,
    ) { checked -> update { it.copy(glassFrostEnabled = checked) } }
    if (prefs.glassFrostEnabled) {
        val save: (Int) -> Unit = { next -> update { it.copy(glassFrostPercent = next) } }
        Slider(
            value = percent.toFloat(),
            valueRange = 1f..100f,
            onValueChange = preview::change,
            onValueChangeFinished = { preview.finish(prefs.glassFrostPercent, save) },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "磨砂强度"
                stateDescription = "$percent%"
            },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            frostLevels.forEach { (level, name) ->
                AppearanceChoice(
                    label = "$name $level%",
                    selected = percent == level,
                    onClick = { preview.choose(level, prefs.glassFrostPercent, save) },
                )
            }
        }
    }
}

@Composable
private fun GlassPreferenceSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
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
