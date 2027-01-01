package com.qiukkkk.btsearch.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.MAX_THEME_COLORS
import com.qiukkkk.btsearch.model.normalizeThemeColor
import com.qiukkkk.btsearch.model.removeThemeColor
import com.qiukkkk.btsearch.model.saveThemeColor
import com.qiukkkk.btsearch.model.withCustomAccent
import com.qiukkkk.btsearch.ui.theme.panelActionColors
import com.qiukkkk.btsearch.ui.theme.themeSwatch
import com.qiukkkk.btsearch.ui.theme.themeSwatchInk
import com.qiukkkk.btsearch.ui.theme.usesDynamicColor
import kotlin.math.roundToInt

/** 滑杆保留浮点精度，只有生成 RGB 时才量化。黑色与灰色沿用刚才选择的色相。 */
internal data class ThemeHsv(val hue: Float, val saturation: Float, val value: Float) {
    fun color(): Color = Color.hsv(hue % 360f, saturation / 100f, value / 100f)

    fun hex(): String {
        val c = color()
        fun byte(v: Float) = (v * 255).roundToInt().toString(16).padStart(2, '0')
        return ("#" + byte(c.red) + byte(c.green) + byte(c.blue)).uppercase()
    }

    companion object {
        fun fromHex(hex: String, lastHue: Float = 0f): ThemeHsv {
            val c = themeSwatch(hex)
            val r = c.red
            val g = c.green
            val b = c.blue
            val top = maxOf(r, g, b)
            val delta = top - minOf(r, g, b)
            val hue = when {
                delta == 0f -> lastHue
                top == r -> (60f * (g - b) / delta + 360f) % 360f
                top == g -> 60f * (b - r) / delta + 120f
                else -> 60f * (r - g) / delta + 240f
            }
            return ThemeHsv(hue, if (top == 0f) 0f else (delta / top * 100f).coerceIn(0f, 100f), top * 100f)
        }
    }
}

internal class ThemeColorDraft(hex: String) {
    var hsv by mutableStateOf(ThemeHsv.fromHex(hex))
        private set
    var text by mutableStateOf(hex)
        private set
    private var dragging = false

    fun type(value: String) {
        dragging = false
        text = value.take(32).uppercase()
        normalizeThemeColor(text)?.let { hsv = ThemeHsv.fromHex(it, hsv.hue) }
    }

    fun drag(value: ThemeHsv) {
        dragging = true
        hsv = value
        text = value.hex()
    }

    fun finish(apply: (String) -> Unit) {
        if (!dragging) return
        dragging = false
        apply(text)
    }
}

private val hueStops = (0..6).map { Color.hsv((it * 60f) % 360f, 1f, 1f) }

@Composable
private fun ColorSlider(
    label: String, value: Float, max: Float, colors: List<Color>,
    change: (Float) -> Unit, finish: () -> Unit,
) {
    val unit = if (max == 360f) "°" else "%"
    val caption = "${value.roundToInt()}$unit"
    Text("$label  $caption", style = MaterialTheme.typography.labelMedium)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(12.dp)
                .background(Brush.horizontalGradient(colors), CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f), CircleShape),
        )
        Slider(
            value = value, valueRange = 0f..max, onValueChange = change, onValueChangeFinished = finish,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                contentDescription = label
                stateDescription = caption
            },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.onSurface,
                activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
            ),
        )
    }
}

@Composable
private fun ThemeSwatch(hex: String) {
    Box(Modifier.size(22.dp).background(themeSwatch(hex), CircleShape)
        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomThemeColor(prefs: AppPrefs, update: ((AppPrefs) -> AppPrefs) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val custom = prefs.useCustomAccent && !prefs.usesDynamicColor(Build.VERSION.SDK_INT)
    val ink = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ThemeSwatch(prefs.customAccentHex)
        Column(Modifier.weight(1f)) {
            Text("自定义主题色", style = MaterialTheme.typography.labelLarge)
            Text(
                (if (custom) "当前 " else "色值 ") + prefs.customAccentHex,
                style = MaterialTheme.typography.bodySmall, color = ink.onSurfaceVariant,
            )
        }
        Text(if (expanded) "收起" else "展开", color = ink.primary)
    }
    if (!expanded) return

    val draft = remember { ThemeColorDraft(prefs.customAccentHex) }
    val focus = LocalFocusManager.current
    val applyColor: (String) -> Unit = { hex ->
        update { it.withCustomAccent(hex) }
    }
    val valid = normalizeThemeColor(draft.text)
    val live = draft.hsv
    val preview = live.color()
    val applyText = {
        valid?.let { draft.type(it); applyColor(it); focus.clearFocus() }
        Unit
    }
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).background(preview, RoundedCornerShape(14.dp))
            .border(1.dp, ink.outlineVariant, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text("预览  " + live.hex(), color = themeSwatchInk(preview), style = MaterialTheme.typography.titleMedium)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "拖动预览，松开即应用。按钮与文字会按对比度调整，保留原色值。",
        style = MaterialTheme.typography.bodySmall, color = ink.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    val finish = { draft.finish(applyColor) }
    ColorSlider("色相", live.hue, 360f, hueStops, { draft.drag(live.copy(hue = it)) }, finish)
    ColorSlider("饱和度", live.saturation, 100f,
        listOf(live.copy(saturation = 0f).color(), live.copy(saturation = 100f).color()),
        { draft.drag(live.copy(saturation = it)) }, finish)
    ColorSlider("明度", live.value, 100f,
        listOf(Color.Black, live.copy(value = 100f).color()), { draft.drag(live.copy(value = it)) }, finish)

    OutlinedTextField(
        value = draft.text, onValueChange = draft::type, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text("主题色值 #RRGGBB") }, isError = valid == null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { applyText() }),
    )
    if (valid == null) {
        Text("请输入六位十六进制色值，例如 #7C3AED", color = ink.error, style = MaterialTheme.typography.bodySmall)
    }
    val saved = prefs.savedThemeColors
    val full = saved.size >= MAX_THEME_COLORS
    val duplicate = valid != null && valid in saved
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = applyText, enabled = valid != null) { Text("应用颜色") }
        FilledTonalButton(
            onClick = { valid?.let { color -> update { it.saveThemeColor(color) } } },
            enabled = valid != null && !full && !duplicate,
            colors = panelActionColors(),
        ) { Text(if (duplicate) "已收藏" else "收藏主题色") }
    }
    Text("已收藏主题色  ${saved.size}/$MAX_THEME_COLORS", style = MaterialTheme.typography.labelLarge)
    if (full) Text("最多收藏 $MAX_THEME_COLORS 种颜色，请先移除一种。", color = ink.onSurfaceVariant)
    var remove by remember { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        saved.forEach { hex ->
            val selected = custom && prefs.customAccentHex == hex
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier.clip(shape).border(1.dp, if (selected) ink.primary else ink.outlineVariant, shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f, fill = false).heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "应用主题色 $hex") {
                            draft.type(hex)
                            applyColor(hex)
                            focus.clearFocus()
                        }.padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemeSwatch(hex)
                    Text((if (selected) "✓ " else "") + hex, style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = { remove = hex }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "移除主题色 $hex")
                }
            }
        }
    }
    remove?.let { hex ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("移除主题色 $hex？") },
            text = { Text("只从主题色收藏中移除，当前配色保持不变。") },
            confirmButton = {
                TextButton(onClick = { update { it.removeThemeColor(hex) }; remove = null }) { Text("移除") }
            },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } },
        )
    }
}
