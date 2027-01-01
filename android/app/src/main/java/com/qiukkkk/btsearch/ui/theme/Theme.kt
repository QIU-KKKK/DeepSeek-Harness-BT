package com.qiukkkk.btsearch.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.qiukkkk.btsearch.model.AccentPreset
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.CornerStyle
import com.qiukkkk.btsearch.model.ThemeMode
import kotlin.math.abs
import kotlin.math.pow

/**
 * 当前全局圆角风格。
 *
 * 组件统一读取该值：卡片使用 [CornerStyle.cardDp]，胶囊/筛选芯片使用 [CornerStyle.chipDp]，
 * 由 [BtSearchTheme] 的 [CompositionLocalProvider] 驱动，偏好变化后实时重组生效。
 */
val LocalCornerStyle = staticCompositionLocalOf { CornerStyle.STANDARD }

/** 面板配色从当前 Material 主题取值，动态取色、手选强调色、深浅和纯黑模式共用。 */
internal val LocalPanelGradient = compositionLocalOf { true }

internal fun ColorScheme.panelSurface(): Color = primary.copy(alpha = 0.045f).compositeOver(surface)

internal fun ColorScheme.panelStops(gradient: Boolean): List<Color> {
    val base = panelSurface()
    return if (!gradient) listOf(base) else listOf(
        primary.copy(alpha = 0.11f).compositeOver(surface),
        base,
        primary.copy(alpha = 0.015f).compositeOver(surface),
    )
}

// Material 默认用 secondaryContainer，手选强调色时要与主操作和导航的色系一致。
@Composable
internal fun panelFilterColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
    selectedTrailingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

@Composable
internal fun panelActionColors() = ButtonDefaults.filledTonalButtonColors(
    containerColor = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

/**
 * 语义状态色：用于做种数、失败提示、成功反馈、收藏星标等非 Material 语义槽位。
 *
 * 浅色/深色各取一套，避免把亮色语义色当小字直接放到对比较低的背景上。
 * 组件通过 [LocalBtStatusColors] 读取，跟随最终亮/暗结果（AMOLED 属于深色）。
 */
@Immutable
data class BtStatusColors(
    val success: Color,
    val warning: Color,
    val danger: Color,
    val star: Color,
) {
    companion object {
        /** 浅色主题：以近白表面为基准，小字对比度均 ≥ 4.5:1。 */
        val Light = BtStatusColors(
            success = Color(0xFF15803D),
            warning = Color(0xFFB45309),
            danger = Color(0xFFDC2626),
            star = Color(0xFFB45309),
        )

        /** 深色 / AMOLED 主题。 */
        val Dark = BtStatusColors(
            success = Color(0xFF4ADE80),
            warning = Color(0xFFFBBF24),
            danger = Color(0xFFF87171),
            star = Color(0xFFFBBF24),
        )
    }
}

/** 当前主题语义状态色；未包裹 [BtSearchTheme] 时回退浅色安全值。 */
val LocalBtStatusColors = staticCompositionLocalOf { BtStatusColors.Light }

/**
 * 字号倍率策略：最终生效倍率 = 系统 fontScale × 应用倍率（应用倍率限制在 0.85x–1.25x），
 * 并封顶 [MAX]。
 *
 * [MAX] 取 2.0：系统字号调到 200% 时仍完整生效（不削弱系统无障碍设置），
 * 但应用内再叠加倍率时会在 2.0x 截断，避免 200% × 1.25x = 2.5x 把顶部搜索框、控制条撑破。
 *
 * 独立成不依赖 Compose/Android 的纯 Kotlin 对象（与 Theme.kt 同文件）：JVM 单元测试可直接调用，
 * [BtSearchTheme] 与设置页「实际生效倍率」提示共用同一实现。
 */
internal object EffectiveFontScale {
    const val MAX = 2.0f

    fun of(systemFontScale: Float, appFontScale: Float): Float {
        val system = if (systemFontScale.isFinite() && systemFontScale > 0f) systemFontScale else 1f
        val app = if (appFontScale.isFinite()) appFontScale.coerceIn(0.85f, 1.25f) else 1f
        return (system * app).coerceAtMost(MAX)
    }
}

/* ---------------------------------------------------------------------------------------------
 * AMOLED 纯黑调色板常量
 * ------------------------------------------------------------------------------------------- */

private val AmoledBlack = Color(0xFF000000)

/** 动态取色 + AMOLED 时使用的抬升层级（按合同固定）。 */
private val AmoledDynamicLowest = Color(0xFF000000)
private val AmoledDynamicLow = Color(0xFF0C0E14)
private val AmoledDynamicContainer = Color(0xFF12151E)
private val AmoledDynamicHigh = Color(0xFF1A1E2A)
private val AmoledDynamicHighest = Color(0xFF232838)

/** 自建调色板 + AMOLED 时使用的抬升层级。 */
private val AmoledCustomLow = Color(0xFF0E1016)
private val AmoledCustomContainer = Color(0xFF131722)
private val AmoledCustomHigh = Color(0xFF161922)
private val AmoledCustomHighest = Color(0xFF1E2430)
private val AmoledCustomSurfaceVariant = Color(0xFF1A1F2B)
private val AmoledCustomOnSurface = Color(0xFFF0F2F7)
private val AmoledCustomOnSurfaceVariant = Color(0xFFB8C0D0)
private val AmoledCustomOutline = Color(0xFF707A8C)
private val AmoledCustomOutlineVariant = Color(0xFF2A3140)
private val AmoledCustomSurfaceBright = Color(0xFF1C212C)

/* ---------------------------------------------------------------------------------------------
 * 主题入口
 * ------------------------------------------------------------------------------------------- */

/** 既有 BT 颜色仍使用整套调色板。漫画的五个色系只替换主色，不影响背景与语义状态色。 */
internal object AccentColors {
    private class Palette(
        val darkPrimary: Long, val darkOnPrimary: Long,
        val lightContainer: Long, val lightOnContainer: Long, val darkContainer: Long,
    )

    private val palettes = mapOf(
        AccentPreset.SEA_BLUE to Palette(0xFF93C5FD, 0xFF0B1F4D, 0xFFDBEAFE, 0xFF172554, 0xFF1E3A8A),
        AccentPreset.JADE_TEAL to Palette(0xFF5EEAD4, 0xFF053B36, 0xFFCCFBF1, 0xFF134E4A, 0xFF115E59),
        AccentPreset.FOREST_GREEN to Palette(0xFF86EFAC, 0xFF0B3B1E, 0xFFDCFCE7, 0xFF14532D, 0xFF166534),
        AccentPreset.WARM_ORANGE to Palette(0xFFFDBA74, 0xFF4A1D04, 0xFFFFEDD5, 0xFF7C2D12, 0xFF9A3412),
        AccentPreset.ROSE_RED to Palette(0xFFFDA4AF, 0xFF4C0519, 0xFFFFE4E6, 0xFF881337, 0xFF9F1239),
    )

    val fixedPresets: List<AccentPreset> = palettes.keys.toList()

    fun seed(preset: AccentPreset): Color =
        Color(if (preset in palettes) AccentPreset.GEMINI_BLUE.primaryHex else preset.primaryHex)

    fun swatch(preset: AccentPreset, dark: Boolean): Color =
        Color(if (dark) palettes[preset]?.darkPrimary ?: preset.primaryHex else preset.primaryHex)

    fun applyTo(base: ColorScheme, preset: AccentPreset, dark: Boolean): ColorScheme {
        val palette = palettes[preset] ?: return base
        return base.copy(
            primary = swatch(preset, dark),
            onPrimary = if (dark) Color(palette.darkOnPrimary) else Color.White,
            primaryContainer = Color(if (dark) palette.darkContainer else palette.lightContainer),
            onPrimaryContainer = Color(if (dark) palette.lightContainer else palette.lightOnContainer),
            inversePrimary = swatch(preset, !dark),
        )
    }
}

internal fun AppPrefs.usesDynamicColor(sdk: Int): Boolean = dynamicColor && sdk >= Build.VERSION_CODES.S

@Composable
fun BtSearchTheme(prefs: AppPrefs, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = LocalView.current

    @Suppress("DEPRECATION")
    val isDark = when (prefs.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    // 纯黑能力与“深色/浅色”解耦：只在最终结果确实为深色时生效。
    // 这样 SYSTEM + pureBlack 会随系统切换（浅色 → 浅色主题，暗黑 → 纯黑 AMOLED），
    // LIGHT + pureBlack 仍是浅色主题且保留 pureBlack 记忆。
    @Suppress("DEPRECATION")
    val isAmoled = isDark && (prefs.pureBlack || prefs.themeMode == ThemeMode.AMOLED)
    val dynamicAvailable = prefs.usesDynamicColor(Build.VERSION.SDK_INT)
    val custom = if (!dynamicAvailable && prefs.useCustomAccent) themeSwatch(prefs.customAccentHex) else null
    val accent = custom ?: AccentColors.seed(prefs.accentPreset)

    // 状态栏 / 导航栏图标亮度与实际主题保持同步，纯黑背景上使用浅色图标。
    SideEffect {
        val window = findActivity(view.context)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }

    val baseScheme: ColorScheme = when {
        dynamicAvailable -> {
            val base = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (isAmoled) {
                // Material You 动态取色 + 纯黑 OLED：保留动态调和色，仅压黑背景与表面层级。
                base.copy(
                    background = AmoledBlack,
                    surface = AmoledBlack,
                    surfaceContainerLowest = AmoledDynamicLowest,
                    surfaceContainerLow = AmoledDynamicLow,
                    surfaceContainer = AmoledDynamicContainer,
                    surfaceContainerHigh = AmoledDynamicHigh,
                    surfaceContainerHighest = AmoledDynamicHighest,
                    surfaceDim = AmoledBlack,
                )
            } else {
                base
            }
        }
        isAmoled -> customDarkScheme(accent, amoled = true)
        isDark -> customDarkScheme(accent, amoled = false)
        else -> customLightScheme(accent)
    }
    val scheme = if (custom != null) baseScheme.withCustomRoles(custom, isDark)
        else if (dynamicAvailable) baseScheme else AccentColors.applyTo(baseScheme, prefs.accentPreset, isDark)

    // 字号缩放：系统 fontScale × 应用内倍率（应用倍率限制在 0.85x–1.25x），
    // 乘积最终封顶 2.0x：既保留系统 200% 无障碍字号，也避免叠加后固定行/胶囊被撑破。
    val scaledFontScale = EffectiveFontScale.of(density.fontScale, prefs.fontScale)
    val statusColors = if (isDark) BtStatusColors.Dark else BtStatusColors.Light

    CompositionLocalProvider(
        LocalCornerStyle provides prefs.cornerStyle,
        LocalPanelGradient provides prefs.panelGradientEnabled,
        LocalBtStatusColors provides statusColors,
        LocalDensity provides Density(density.density, scaledFontScale),
    ) {
        MaterialTheme(
            colorScheme = scheme,
            content = content,
        )
    }
}

/**
 * 沿 [ContextWrapper] 链安全查找宿主 [Activity]；找不到（如预览环境）时返回 null。
 * 限制遍历深度，避免异常 Context 链造成死循环。
 */
private fun findActivity(context: Context?): Activity? {
    var current = context
    var depth = 0
    while (current != null && depth < 16) {
        if (current is Activity) return current
        current = (current as? ContextWrapper)?.baseContext
        depth++
    }
    return null
}

/* ---------------------------------------------------------------------------------------------
 * 自建 M3 调色板：以 AccentPreset.primaryHex 为种子，生成高对比度浅色 / 深色方案
 * ------------------------------------------------------------------------------------------- */

private data class AccentHsl(val hue: Float, val saturation: Float)

/** 从强调色提取 HSL 色相/饱和度（纯 Kotlin 实现，便于 JVM 单元测试）。 */
private fun accentHsl(accent: Color): AccentHsl {
    val r = accent.red
    val g = accent.green
    val b = accent.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    if (delta < 1e-4f) return AccentHsl(hue = 215f, saturation = 0f)
    val l = (max + min) / 2f
    val s = (delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
    val h = when (max) {
        r -> 60f * (((g - b) / delta) % 6f)
        g -> 60f * ((b - r) / delta + 2f)
        else -> 60f * ((r - g) / delta + 4f)
    }
    return AccentHsl(hue = (h + 360f) % 360f, saturation = s)
}

/** 纯 Kotlin 的 HSL → Compose Color（HSL 的 L 在这里近似 Material 的 tone/100）。 */
private fun hsl(hue: Float, saturation: Float, lightness: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    val c = (1f - abs(2f * l - 1f)) * s
    val hp = h / 60f
    val x = c * (1f - abs((hp % 2f) - 1f))
    val m = l - c / 2f
    val r: Float
    val g: Float
    val b: Float
    when {
        hp < 1f -> { r = c; g = x; b = 0f }
        hp < 2f -> { r = x; g = c; b = 0f }
        hp < 3f -> { r = 0f; g = c; b = x }
        hp < 4f -> { r = 0f; g = x; b = c }
        hp < 5f -> { r = x; g = 0f; b = c }
        else -> { r = c; g = 0f; b = x }
    }
    return Color(red = (r + m).coerceIn(0f, 1f), green = (g + m).coerceIn(0f, 1f), blue = (b + m).coerceIn(0f, 1f), alpha = 1f)
}

/** WCAG 相对亮度。 */
private fun relativeLuminance(color: Color): Float {
    fun linearize(channel: Float): Float =
        if (channel <= 0.03928f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)
    return 0.2126f * linearize(color.red) + 0.7152f * linearize(color.green) + 0.0722f * linearize(color.blue)
}

/** 对比度（WCAG 2.x），范围 1..21。 */
private fun contrastRatio(a: Color, b: Color): Float {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    val lighter = maxOf(la, lb)
    val darker = minOf(la, lb)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * 为实心强调色挑选前景色：优先保证 ≥ 4.5:1。
 * 亮黄/琥珀等暖色实心按钮会自动改用深色文字，避免白字对比度不足。
 */
private fun readableOn(background: Color, hue: Float, saturation: Float): Color {
    val white = Color(0xFFFFFFFF)
    val dark = hsl(hue, saturation * 0.55f, 0.12f)
    val onWhite = contrastRatio(background, white)
    val onDark = contrastRatio(background, dark)
    return if (onDark > onWhite) dark else white
}

/** 实心强调色与其前景色之间的最低对比度（WCAG AA 4.5:1 之上留安全余量）。 */
private const val AA_CONTRAST = 4.6f

/** 仅接收已规范化的 #RRGGBB。原色用于编辑和收藏，适配后的色调只用于界面角色。 */
internal fun themeSwatch(hex: String): Color = Color(0xFF000000L or hex.substring(1).toLong(16))

internal fun themeSwatchInk(color: Color): Color =
    if (contrastRatio(color, Color.Black) >= contrastRatio(color, Color.White)) Color.Black else Color.White

internal fun ColorScheme.withCustomRoles(raw: Color, dark: Boolean): ColorScheme {
    val ink = if (dark) Color.White else Color.Black
    val onFill = if (dark) Color.Black else Color.White
    // 同一主色既用作按钮底色，也用作面板上的文字。按实际表面检查，不改变保存的 RGB。
    var main = raw
    for (step in 0..50) {
        main = ink.copy(alpha = step / 50f).compositeOver(raw)
        val tinted = main.copy(alpha = if (dark) 0.25f else 0.15f).compositeOver(surface)
        if (contrastRatio(main, onFill) >= AA_CONTRAST &&
            contrastRatio(main, tinted) >= AA_CONTRAST &&
            contrastRatio(main, surfaceContainerHigh) >= AA_CONTRAST) break
    }
    val container = raw.copy(alpha = if (dark) 0.27f else 0.14f).compositeOver(surface)
    return copy(
        primary = main,
        onPrimary = onFill,
        primaryContainer = container,
        onPrimaryContainer = themeSwatchInk(container),
        surfaceTint = main,
    )
}

/**
 * 在给定基色亮度附近自动微调，直到实心强调色与配套前景色达到 ≥ [AA_CONTRAST]。
 * 深色文字 → 逐级提亮底色；白色文字 → 逐级压暗底色，避免亮橙/玫红等出现低对比按钮。
 */
private fun accessiblePair(hue: Float, saturation: Float, baseLightness: Float): Pair<Color, Color> {
    var l = baseLightness
    var bg = hsl(hue, saturation, l)
    var fg = readableOn(bg, hue, saturation)
    var guard = 0
    while (contrastRatio(bg, fg) < AA_CONTRAST && guard < 40) {
        l = if (relativeLuminance(fg) < 0.3f) l + 0.01f else l - 0.01f
        l = l.coerceIn(0.20f, 0.72f)
        bg = hsl(hue, saturation, l)
        fg = readableOn(bg, hue, saturation)
        guard++
    }
    return bg to fg
}

private fun customLightScheme(accent: Color): ColorScheme {
    val (h, s) = accentHsl(accent)
    val neutralS = (0.05f + s * 0.24f).coerceAtMost(0.32f)
    val variantS = (0.08f + s * 0.34f).coerceAtMost(0.42f)

    val (primary, onPrimary) = accessiblePair(h, s, 0.43f)
    val (secondary, onSecondary) = accessiblePair(h, s * 0.55f, 0.40f)
    val tertiaryHue = h + 58f
    val tertiaryS = (s * 0.78f + 0.04f).coerceAtMost(1f)
    val (tertiary, onTertiary) = accessiblePair(tertiaryHue, tertiaryS, 0.41f)

    val surfaceColor = hsl(h, neutralS, 0.985f)
    val onSurfaceColor = hsl(h, neutralS * 1.08f, 0.10f)

    return lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = hsl(h, s * 0.95f, 0.90f),
        onPrimaryContainer = hsl(h, s, 0.16f),
        inversePrimary = hsl(h, s * 0.90f, 0.80f),
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = hsl(h, s * 0.45f, 0.90f),
        onSecondaryContainer = hsl(h, s * 0.50f, 0.16f),
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = hsl(tertiaryHue, tertiaryS * 0.55f, 0.90f),
        onTertiaryContainer = hsl(tertiaryHue, tertiaryS * 0.80f, 0.16f),
        error = Color(0xFFB3261E),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFF9DEDC),
        onErrorContainer = Color(0xFF410E0B),
        background = surfaceColor,
        onBackground = onSurfaceColor,
        surface = surfaceColor,
        onSurface = onSurfaceColor,
        surfaceVariant = hsl(h, variantS, 0.90f),
        onSurfaceVariant = hsl(h, variantS * 0.72f, 0.30f),
        surfaceTint = primary,
        inverseSurface = hsl(h, neutralS, 0.20f),
        inverseOnSurface = hsl(h, neutralS * 0.90f, 0.95f),
        outline = hsl(h, variantS * 0.55f, 0.50f),
        outlineVariant = hsl(h, variantS * 0.50f, 0.80f),
        scrim = Color(0xFF000000),
        surfaceBright = hsl(h, neutralS, 0.985f),
        surfaceContainer = hsl(h, neutralS, 0.945f),
        surfaceContainerHigh = hsl(h, neutralS, 0.925f),
        surfaceContainerHighest = hsl(h, neutralS, 0.90f),
        surfaceContainerLow = hsl(h, neutralS, 0.965f),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceDim = hsl(h, neutralS, 0.87f),
    )
}

private fun customDarkScheme(accent: Color, amoled: Boolean): ColorScheme {
    val (h, s) = accentHsl(accent)
    val neutralS = (0.06f + s * 0.16f).coerceAtMost(0.22f)
    val variantS = (0.08f + s * 0.22f).coerceAtMost(0.30f)

    val primary = hsl(h, s * 0.95f, 0.80f)
    val onPrimary = hsl(h, s * 0.90f, 0.17f)
    val secondary = hsl(h, s * 0.52f, 0.80f)
    val onSecondary = hsl(h, s * 0.50f, 0.18f)
    val tertiaryHue = h + 58f
    val tertiaryS = (s * 0.78f + 0.04f).coerceAtMost(1f)
    val tertiary = hsl(tertiaryHue, tertiaryS * 0.82f, 0.80f)
    val onTertiary = hsl(tertiaryHue, tertiaryS * 0.80f, 0.18f)

    val background: Color
    val surfaceContainerLow: Color
    val surfaceContainer: Color
    val surfaceContainerHigh: Color
    val surfaceContainerHighest: Color
    val surfaceVariant: Color
    val onSurface: Color
    val onSurfaceVariant: Color
    val outline: Color
    val outlineVariant: Color
    val surfaceBright: Color

    if (amoled) {
        background = AmoledBlack
        surfaceContainerLow = AmoledCustomLow
        surfaceContainer = AmoledCustomContainer
        surfaceContainerHigh = AmoledCustomHigh
        surfaceContainerHighest = AmoledCustomHighest
        surfaceVariant = AmoledCustomSurfaceVariant
        onSurface = AmoledCustomOnSurface
        onSurfaceVariant = AmoledCustomOnSurfaceVariant
        outline = AmoledCustomOutline
        outlineVariant = AmoledCustomOutlineVariant
        surfaceBright = AmoledCustomSurfaceBright
    } else {
        background = hsl(h, neutralS, 0.075f)
        surfaceContainerLow = hsl(h, neutralS, 0.10f)
        surfaceContainer = hsl(h, neutralS, 0.12f)
        surfaceContainerHigh = hsl(h, neutralS, 0.15f)
        surfaceContainerHighest = hsl(h, neutralS, 0.19f)
        surfaceVariant = hsl(h, variantS, 0.19f)
        onSurface = hsl(h, neutralS, 0.94f)
        onSurfaceVariant = hsl(h, variantS * 0.80f, 0.80f)
        outline = hsl(h, variantS * 0.60f, 0.60f)
        outlineVariant = hsl(h, variantS * 0.70f, 0.30f)
        surfaceBright = hsl(h, neutralS, 0.22f)
    }

    return darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = hsl(h, s * 0.85f, 0.27f),
        onPrimaryContainer = hsl(h, s * 0.75f, 0.93f),
        inversePrimary = hsl(h, s * 0.90f, 0.43f),
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = hsl(h, s * 0.42f, 0.30f),
        onSecondaryContainer = hsl(h, s * 0.45f, 0.90f),
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = hsl(tertiaryHue, tertiaryS * 0.65f, 0.28f),
        onTertiaryContainer = hsl(tertiaryHue, tertiaryS * 0.65f, 0.92f),
        error = Color(0xFFF2B8B5),
        onError = Color(0xFF601410),
        errorContainer = Color(0xFF8C1D18),
        onErrorContainer = Color(0xFFF9DEDC),
        background = background,
        onBackground = onSurface,
        surface = background,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        inverseSurface = hsl(h, neutralS, 0.90f),
        inverseOnSurface = hsl(h, neutralS, 0.16f),
        outline = outline,
        outlineVariant = outlineVariant,
        scrim = Color(0xFF000000),
        surfaceBright = surfaceBright,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainerLowest = if (amoled) AmoledBlack else hsl(h, neutralS, 0.05f),
        surfaceDim = if (amoled) AmoledBlack else hsl(h, neutralS, 0.06f),
    )
}
