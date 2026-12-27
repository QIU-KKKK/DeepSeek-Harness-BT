package com.qiukkkk.btsearch

import androidx.compose.ui.graphics.Color
import com.qiukkkk.btsearch.ui.screens.LiquidGlassNavPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * 阶段 45：Android 底部导航栏「液态玻璃」材质回归（纯 JVM，不依赖模拟器）。
 *
 * 验收重点：
 * 1) Android 12+ 才启用实时背景模糊；API 26–30 自动回退静态高光玻璃，导航隐藏时停止录制；
 * 2) 模糊半径随 density 缩放、深色略强，采样边距 > 模糊核半径（边缘不渗色）；
 * 3) 玻璃染色 / 透镜渐变保持半透明（透出背景），同时在 8 个强调色、浅/深/AMOLED、极端底图下
 *    未选中图标对比度 ≥ 3:1、选中标签对比度 ≥ 4.5:1；
 * 4) 源码契约：页面图层录制 → 导航栏裁剪模糊重绘 → 玻璃染色 → 高光/描边 → 液态透镜 → 内容绘制；
 *    保留高度上报、48dp 触控、Role.Tab/selected/contentDescription 读屏语义与系统动画开关。
 */
class LiquidGlassNavPolicyTest {

    private companion object {
        val ACCENTS = listOf(
            0xFF3B82F6, // 星海蓝
            0xFF8B5CF6, // 星云紫
            0xFF10B981, // 翡翠绿
            0xFFF97316, // 落日橙
            0xFFEC4899, // 樱桃粉
            0xFF14B8A6, // 青瓷绿
            0xFFF59E0B, // 琥珀金
            0xFF64748B, // 极简灰
        )
        val BACKDROPS = listOf(
            Color(0xFF000000), // 纯黑内容 / AMOLED
            Color(0xFFFFFFFF), // 纯白内容
            Color(0xFF3B82F6), // 高饱和主色
            Color(0xFFDC2626), // 红
            Color(0xFFF97316), // 橙
            Color(0xFF16A34A), // 绿
            Color(0xFF808080), // 中灰
        )
        val AMOLED_SECONDARY = Color(0xFFB8C0D0)
    }

    private data class Palette(
        val surface: Color,
        val onSurface: Color,
        val onSurfaceVariant: Color,
        val primary: Color,
    )

    // ==================== 1) API 分档 / 录制门控 ====================

    @Test
    fun backdropBlurOnlyEnablesFromApi31() {
        for (sdk in 26..30) {
            assertFalse("API $sdk 不应启用实时背景模糊", LiquidGlassNavPolicy.supportsBackdropBlur(sdk))
        }
        for (sdk in 31..36) {
            assertTrue("API $sdk 应启用实时背景模糊", LiquidGlassNavPolicy.supportsBackdropBlur(sdk))
        }
    }

    @Test
    fun backdropRecordingStopsWhenHiddenOrUnsupported() {
        assertTrue(LiquidGlassNavPolicy.shouldRecordBackdrop(31, navBarVisible = true))
        assertTrue(LiquidGlassNavPolicy.shouldRecordBackdrop(35, navBarVisible = true))
        // 多选 / 键盘弹出隐藏导航栏时不再录制页面图层。
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(31, navBarVisible = false))
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(35, navBarVisible = false))
        // Android 8–11 不录制图层、不执行模糊，走静态高光玻璃回退。
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(26, navBarVisible = true))
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(30, navBarVisible = true))
    }

    // ==================== 2) 模糊半径 / 采样边距 ====================

    @Test
    fun blurRadiusScalesWithDensityAndStrengthensInDarkMode() {
        assertEquals(18f, LiquidGlassNavPolicy.blurRadiusPx(1f, isDark = false), 1e-4f)
        assertEquals(22f, LiquidGlassNavPolicy.blurRadiusPx(1f, isDark = true), 1e-4f)
        // 阶段 37 模拟器：1080x2400 @420dpi → density 2.625。
        assertEquals(47.25f, LiquidGlassNavPolicy.blurRadiusPx(2.625f, isDark = false), 1e-4f)
        assertEquals(57.75f, LiquidGlassNavPolicy.blurRadiusPx(2.625f, isDark = true), 1e-4f)
        assertTrue(
            "深色模式模糊半径应更大",
            LiquidGlassNavPolicy.blurRadiusPx(2.625f, isDark = true) >
                LiquidGlassNavPolicy.blurRadiusPx(2.625f, isDark = false),
        )
        listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY).forEach { bad ->
            assertEquals("非法密度 $bad 应返回 0", 0f, LiquidGlassNavPolicy.blurRadiusPx(bad, false), 0f)
            assertEquals("非法密度 $bad 应返回 0", 0f, LiquidGlassNavPolicy.blurRadiusPx(bad, true), 0f)
        }
    }

    @Test
    fun samplePaddingCoversBlurKernelForBothThemes() {
        listOf(false, true).forEach { dark ->
            val radius = LiquidGlassNavPolicy.blurRadiusPx(2.625f, dark)
            val pad = LiquidGlassNavPolicy.samplePaddingPx(radius)
            assertEquals(radius * LiquidGlassNavPolicy.SAMPLE_PAD_FACTOR, pad, 1e-4f)
            assertTrue("采样边距必须大于 1.5× 模糊半径，避免胶囊边缘渗色", pad >= radius * 1.5f)
            assertTrue("采样边距必须大于模糊半径本身", pad > radius)
        }
        listOf(0f, -2f, Float.NaN, Float.POSITIVE_INFINITY).forEach { bad ->
            assertEquals("非法模糊半径 $bad 应返回 0 边距", 0f, LiquidGlassNavPolicy.samplePaddingPx(bad), 0f)
        }
    }

    // ==================== 3) 玻璃染色 / 透镜渐变 ====================

    @Test
    fun glassTintStaysTranslucentAndIsMonotonicWithinEachTheme() {
        listOf(false, true).forEach { dark ->
            val top = LiquidGlassNavPolicy.glassTintAlpha(dark, 0f)
            val mid = LiquidGlassNavPolicy.glassTintAlpha(dark, LiquidGlassNavPolicy.GRADIENT_MID_STOP)
            val bottom = LiquidGlassNavPolicy.glassTintAlpha(dark, 1f)
            // 玻璃观感：上下边缘染色更实、中间略清透，既托住高光/边缘折射，也让中部更能透出模糊背景。
            assertTrue("底部应比顶部更实（dark=$dark）：$top → $bottom", bottom > top)
            assertTrue("顶部应比中部更实（dark=$dark）：$top → $mid", top > mid)
            assertTrue("中部应比底部更清透（dark=$dark）：$mid → $bottom", bottom > mid)
            listOf(top, mid, bottom).forEach { a ->
                assertTrue("玻璃染色必须半透明（0.65..0.90），实际 $a", a in 0.65f..0.90f)
            }
            // 越界与 NaN 安全夹取。
            assertEquals(
                LiquidGlassNavPolicy.glassTintAlpha(dark, 0f),
                LiquidGlassNavPolicy.glassTintAlpha(dark, -3f),
                1e-6f,
            )
            assertEquals(
                LiquidGlassNavPolicy.glassTintAlpha(dark, 1f),
                LiquidGlassNavPolicy.glassTintAlpha(dark, 9f),
                1e-6f,
            )
            assertEquals(
                LiquidGlassNavPolicy.glassTintAlpha(dark, 0f),
                LiquidGlassNavPolicy.glassTintAlpha(dark, Float.NaN),
                1e-6f,
            )
        }
        // 中段停靠点必须连续（两段线性插值在 0.48 处相接）。
        listOf(false, true).forEach { dark ->
            val mid = LiquidGlassNavPolicy.glassTintAlpha(dark, LiquidGlassNavPolicy.GRADIENT_MID_STOP)
            val below = LiquidGlassNavPolicy.glassTintAlpha(dark, LiquidGlassNavPolicy.GRADIENT_MID_STOP - 1e-4f)
            val above = LiquidGlassNavPolicy.glassTintAlpha(dark, LiquidGlassNavPolicy.GRADIENT_MID_STOP + 1e-4f)
            assertEquals(mid, below, 1e-3f)
            assertEquals(mid, above, 1e-3f)
        }
    }

    @Test
    fun lensAlphaGrowsDownwardAndRemainsTranslucent() {
        listOf(false, true).forEach { dark ->
            val top = LiquidGlassNavPolicy.lensAlpha(dark, 0f)
            val mid = LiquidGlassNavPolicy.lensAlpha(dark, 0.5f)
            val bottom = LiquidGlassNavPolicy.lensAlpha(dark, 1f)
            assertTrue("透镜顶部到底部应更实：$top / $mid / $bottom", top < mid && mid < bottom)
            listOf(top, mid, bottom).forEach { a ->
                assertTrue("透镜必须半透明（0.80..0.95），实际 $a", a in 0.80f..0.95f)
            }
            assertEquals(top, LiquidGlassNavPolicy.lensAlpha(dark, -1f), 1e-6f)
            assertEquals(bottom, LiquidGlassNavPolicy.lensAlpha(dark, 2f), 1e-6f)
            assertEquals(top, LiquidGlassNavPolicy.lensAlpha(dark, Float.NaN), 1e-6f)

            // 阶段 47：透镜色 = surface ↔ primary 混色，混入比例随垂直方向递增并安全夹取。
            val tintTop = LiquidGlassNavPolicy.lensTintFraction(dark, 0f)
            val tintMid = LiquidGlassNavPolicy.lensTintFraction(dark, 0.5f)
            val tintBottom = LiquidGlassNavPolicy.lensTintFraction(dark, 1f)
            assertTrue("primary 混入比例应向下递增：$tintTop / $tintMid / $tintBottom", tintTop < tintMid && tintMid < tintBottom)
            assertEquals(tintTop, LiquidGlassNavPolicy.lensTintFraction(dark, -5f), 1e-6f)
            assertEquals(tintBottom, LiquidGlassNavPolicy.lensTintFraction(dark, 5f), 1e-6f)
            assertEquals(tintTop, LiquidGlassNavPolicy.lensTintFraction(dark, Float.NaN), 1e-6f)
            assertTrue("primary 混入比例应克制（0.15..0.40），实际 $tintBottom", tintBottom in 0.15f..0.40f)
        }
        assertEquals(LiquidGlassNavPolicy.LIGHT_LENS_TINT_TOP, LiquidGlassNavPolicy.lensTintFraction(false, 0f), 1e-6f)
        assertEquals(LiquidGlassNavPolicy.LIGHT_LENS_TINT_BOTTOM, LiquidGlassNavPolicy.lensTintFraction(false, 1f), 1e-6f)
        assertEquals(LiquidGlassNavPolicy.DARK_LENS_TINT_TOP, LiquidGlassNavPolicy.lensTintFraction(true, 0f), 1e-6f)
        assertEquals(LiquidGlassNavPolicy.DARK_LENS_TINT_BOTTOM, LiquidGlassNavPolicy.lensTintFraction(true, 1f), 1e-6f)

        // 透镜基础色确实从 surface 向 primary 混色（而非依赖 primaryContainer）。
        val surface = Color(0xFFFAF8FF)
        val primary = Color(0xFF2A4174)
        val baseTop = LiquidGlassNavPolicy.lensBaseColor(surface, primary, false, 0f)
        val baseBottom = LiquidGlassNavPolicy.lensBaseColor(surface, primary, false, 1f)
        // Color.lerp 在感知色彩空间插值，这里验证方向性与边界：既不等于 surface 也不等于 primary，
        // 且底部比顶部更靠近 primary。
        assertTrue("顶部基础色应已混入 primary", abs(baseTop.red - surface.red) > 0.01f)
        assertTrue("基础色不应等于 primary", abs(baseTop.red - primary.red) > 0.01f)
        assertTrue(
            "底部应比顶部更靠近 primary",
            abs(baseBottom.red - primary.red) < abs(baseTop.red - primary.red),
        )
        assertTrue("混色应向 primary 方向移动", baseTop.red < surface.red && baseBottom.red < baseTop.red)
    }

    @Test
    fun isDarkSchemeFollowsBackgroundLuminance() {
        assertTrue(LiquidGlassNavPolicy.isDarkScheme(Color(0xFF000000)))
        assertTrue(LiquidGlassNavPolicy.isDarkScheme(Color(0xFF12151E)))
        assertTrue(LiquidGlassNavPolicy.isDarkScheme(Color(0xFF1E2430)))
        assertFalse(LiquidGlassNavPolicy.isDarkScheme(Color(0xFFFFFFFF)))
        assertFalse(LiquidGlassNavPolicy.isDarkScheme(Color(0xFFF7F9FD)))
        assertFalse(LiquidGlassNavPolicy.isDarkScheme(Color(0xFFEFF2F8)))
    }

    @Test
    fun accentGlowTracksSelectedTabAcrossTheBar() {
        // 3 个 Tab：左/中/右 → 0 / 0.5 / 1；越界夹到两端；单 Tab 固定居中。
        assertEquals(0f, LiquidGlassNavPolicy.selectedTabFraction(0, 3), 1e-6f)
        assertEquals(0.5f, LiquidGlassNavPolicy.selectedTabFraction(1, 3), 1e-6f)
        assertEquals(1f, LiquidGlassNavPolicy.selectedTabFraction(2, 3), 1e-6f)
        assertEquals(0f, LiquidGlassNavPolicy.selectedTabFraction(-5, 3), 1e-6f)
        assertEquals(1f, LiquidGlassNavPolicy.selectedTabFraction(99, 3), 1e-6f)
        assertEquals(0.5f, LiquidGlassNavPolicy.selectedTabFraction(0, 1), 1e-6f)
        assertEquals(0.5f, LiquidGlassNavPolicy.selectedTabFraction(2, 0), 1e-6f)

        // 主色折射光晕中心：左 0.16 → 中 0.50 → 右 0.84，越界/NaN 安全夹取。
        assertEquals(0.16f, LiquidGlassNavPolicy.accentGlowCenterX(0f), 1e-4f)
        assertEquals(0.50f, LiquidGlassNavPolicy.accentGlowCenterX(0.5f), 1e-4f)
        assertEquals(0.84f, LiquidGlassNavPolicy.accentGlowCenterX(1f), 1e-4f)
        assertEquals(0.16f, LiquidGlassNavPolicy.accentGlowCenterX(-3f), 1e-4f)
        assertEquals(0.84f, LiquidGlassNavPolicy.accentGlowCenterX(9f), 1e-4f)
        assertEquals(0.16f, LiquidGlassNavPolicy.accentGlowCenterX(Float.NaN), 1e-4f)
        val xs = (0..8).map { LiquidGlassNavPolicy.accentGlowCenterX(it / 8f) }
        xs.zipWithNext().forEach { (a, b) -> assertTrue("光晕中心应随选中进度单调右移：$xs", b > a) }
        // 半径内收后不超出胶囊宽度：中心最右 0.84 + 半径 0.72 由剪裁保证，但中心本身必须在胶囊内。
        assertTrue(LiquidGlassNavPolicy.ACCENT_GLOW_RADIUS_FACTOR in 0.5f..0.9f)
    }

    @Test
    fun compositeAndContrastHelpersAreSane() {
        // Color 以 8 位色深打包，0.5 会量化为 128/255≈0.502；用 0.01 容差验证。
        assertEquals(1f, LiquidGlassNavPolicy.composite(Color.White, Color.Black, 1f).red, 0.01f)
        assertEquals(0f, LiquidGlassNavPolicy.composite(Color.White, Color.Black, 0f).red, 0.01f)
        assertEquals(0.5f, LiquidGlassNavPolicy.composite(Color.White, Color.Black, 0.5f).red, 0.01f)
        assertEquals(1f, LiquidGlassNavPolicy.composite(Color.White, Color.Black, 9f).red, 0.01f)
        assertEquals(0f, LiquidGlassNavPolicy.composite(Color.White, Color.Black, Float.NaN).red, 0.01f)
        assertEquals(21f, LiquidGlassNavPolicy.contrastRatio(Color.White, Color.Black), 1e-3f)
        assertEquals(1f, LiquidGlassNavPolicy.contrastRatio(Color(0xFF808080), Color(0xFF808080)), 1e-4f)
        assertEquals(
            LiquidGlassNavPolicy.contrastRatio(Color.White, Color.Black),
            LiquidGlassNavPolicy.contrastRatio(Color.Black, Color.White),
            1e-4f,
        )
    }

    // ==================== 4) 全强调色 × 极端底图可读性 ====================

    @Test
    fun lightGlassKeepsIconsAndSelectedLabelReadableAcrossAccentsAndBackdrops() {
        var worstIcon = Float.MAX_VALUE
        var worstLabel = Float.MAX_VALUE
        ACCENTS.forEach { accent ->
            val palette = lightPalette(accent)
            BACKDROPS.forEach { content ->
                for (step in 0..8) {
                    val fraction = step / 8f
                    val glass = LiquidGlassNavPolicy.glassOver(
                        contentColor = content,
                        surfaceColor = palette.surface,
                        isDark = false,
                        verticalFraction = fraction,
                    )
                    val iconContrast = LiquidGlassNavPolicy.contrastRatio(
                        palette.onSurfaceVariant,
                        glass,
                    )
                    val lens = LiquidGlassNavPolicy.lensOver(
                        glassColor = glass,
                        surfaceColor = palette.surface,
                        primaryColor = palette.primary,
                        isDark = false,
                        verticalFraction = fraction,
                    )
                    val labelContrast = LiquidGlassNavPolicy.contrastRatio(
                        palette.onSurface,
                        lens,
                    )
                    worstIcon = minOf(worstIcon, iconContrast)
                    worstLabel = minOf(worstLabel, labelContrast)
                    assertTrue(
                        "浅色 / accent=${accent.toString(16)} / fraction=$fraction 未选中图标对比度 " +
                            "$iconContrast 应 ≥ 3.0（玻璃=$glass）",
                        iconContrast >= 3.0f,
                    )
                    assertTrue(
                        "浅色 / accent=${accent.toString(16)} / fraction=$fraction 选中标签对比度 " +
                            "$labelContrast 应 ≥ 4.5（透镜=$lens）",
                        labelContrast >= 4.5f,
                    )
                }
            }
        }
        assertTrue("浅色最差图标对比度应留余量（实测 $worstIcon）", worstIcon >= 3.6f)
        assertTrue("浅色最差选中标签对比度应留余量（实测 $worstLabel）", worstLabel >= 7.3f)
        println("Phase47 light worst icon=$worstIcon worst label=$worstLabel")
    }

    @Test
    fun darkGlassKeepsIconsAndSelectedLabelReadableAcrossAccentsAndBackdrops() {
        var worstIcon = Float.MAX_VALUE
        var worstLabel = Float.MAX_VALUE
        ACCENTS.forEach { accent ->
            val palette = darkPalette(accent)
            BACKDROPS.forEach { content ->
                for (step in 0..8) {
                    val fraction = step / 8f
                    val glass = LiquidGlassNavPolicy.glassOver(
                        contentColor = content,
                        surfaceColor = palette.surface,
                        isDark = true,
                        verticalFraction = fraction,
                    )
                    val iconContrast = LiquidGlassNavPolicy.contrastRatio(
                        palette.onSurfaceVariant,
                        glass,
                    )
                    val lens = LiquidGlassNavPolicy.lensOver(
                        glassColor = glass,
                        surfaceColor = palette.surface,
                        primaryColor = palette.primary,
                        isDark = true,
                        verticalFraction = fraction,
                    )
                    val labelContrast = LiquidGlassNavPolicy.contrastRatio(
                        palette.onSurface,
                        lens,
                    )
                    worstIcon = minOf(worstIcon, iconContrast)
                    worstLabel = minOf(worstLabel, labelContrast)
                    assertTrue(
                        "深色 / accent=${accent.toString(16)} / fraction=$fraction 未选中图标对比度 " +
                            "$iconContrast 应 ≥ 3.0（玻璃=$glass）",
                        iconContrast >= 3.0f,
                    )
                    assertTrue(
                        "深色 / accent=${accent.toString(16)} / fraction=$fraction 选中标签对比度 " +
                            "$labelContrast 应 ≥ 4.5（透镜=$lens）",
                        labelContrast >= 4.5f,
                    )
                }
            }
        }
        assertTrue("深色最差图标对比度应留余量（实测 $worstIcon）", worstIcon >= 4.2f)
        assertTrue("深色最差选中标签对比度应留余量（实测 $worstLabel）", worstLabel >= 5.0f)
        println("Phase47 dark worst icon=$worstIcon worst label=$worstLabel")
    }

    @Test
    fun amoledGlassKeepsIconsAndSelectedLabelReadableOverBrightContent() {
        var worstIcon = Float.MAX_VALUE
        var worstLabel = Float.MAX_VALUE
        ACCENTS.forEach { accent ->
            val (h, s) = accentHsl(accent)
            val primary = hsl(h, s * 0.95f, 0.80f)
            val onSurface = Color(0xFFF0F2F7)
            BACKDROPS.forEach { content ->
                for (step in 0..8) {
                    val fraction = step / 8f
                    val glass = LiquidGlassNavPolicy.glassOver(
                        contentColor = content,
                        surfaceColor = Color(0xFF000000),
                        isDark = true,
                        verticalFraction = fraction,
                    )
                    val iconContrast = LiquidGlassNavPolicy.contrastRatio(AMOLED_SECONDARY, glass)
                    val lens = LiquidGlassNavPolicy.lensOver(
                        glassColor = glass,
                        surfaceColor = Color(0xFF000000),
                        primaryColor = primary,
                        isDark = true,
                        verticalFraction = fraction,
                    )
                    val labelContrast = LiquidGlassNavPolicy.contrastRatio(onSurface, lens)
                    worstIcon = minOf(worstIcon, iconContrast)
                    worstLabel = minOf(worstLabel, labelContrast)
                    assertTrue(
                        "AMOLED / accent=${accent.toString(16)} 未选中图标对比度 $iconContrast 应 ≥ 3.0",
                        iconContrast >= 3.0f,
                    )
                    assertTrue(
                        "AMOLED / accent=${accent.toString(16)} 选中标签对比度 $labelContrast 应 ≥ 4.5",
                        labelContrast >= 4.5f,
                    )
                }
            }
        }
        assertTrue("AMOLED 最差图标对比度应留余量（实测 $worstIcon）", worstIcon >= 5.0f)
        assertTrue("AMOLED 最差选中标签对比度应留余量（实测 $worstLabel）", worstLabel >= 5.0f)
        println("Phase47 amoled worst icon=$worstIcon worst label=$worstLabel")
    }

    /**
     * 阶段 47 实测：模拟器冷启动后的动态取色给出「深蓝灰 primaryContainer + 白色 onPrimaryContainer」，
     * 旧透镜（primaryContainer 0.66..0.84 叠浅色玻璃）实际颜色约 #7D8DB9，白字对比度仅 ~3.3:1。
     * 新方案改用 surface↔primary 混色 + onSurface 前景，在此反转配色下也应稳定达到 AA。
     */
    @Test
    fun invertedDynamicContainerPaletteStillGetsReadableLens() {
        val surface = Color(0xFFFAF8FF)
        val primary = Color(0xFF2A4174)
        val onSurface = Color(0xFF1A1C20)
        val onSurfaceVariant = Color(0xFF44464F)
        var worstIcon = Float.MAX_VALUE
        var worstLabel = Float.MAX_VALUE
        BACKDROPS.forEach { content ->
            for (step in 0..8) {
                val fraction = step / 8f
                val glass = LiquidGlassNavPolicy.glassOver(
                    contentColor = content,
                    surfaceColor = surface,
                    isDark = false,
                    verticalFraction = fraction,
                )
                val iconContrast = LiquidGlassNavPolicy.contrastRatio(onSurfaceVariant, glass)
                val lens = LiquidGlassNavPolicy.lensOver(
                    glassColor = glass,
                    surfaceColor = surface,
                    primaryColor = primary,
                    isDark = false,
                    verticalFraction = fraction,
                )
                val labelContrast = LiquidGlassNavPolicy.contrastRatio(onSurface, lens)
                worstIcon = minOf(worstIcon, iconContrast)
                worstLabel = minOf(worstLabel, labelContrast)
                assertTrue("反转动态色下未选中图标对比度 $iconContrast 应 ≥ 3.0", iconContrast >= 3.0f)
                assertTrue("反转动态色下选中标签对比度 $labelContrast 应 ≥ 4.5（透镜=$lens）", labelContrast >= 4.5f)
            }
        }
        assertTrue("反转动态色最差图标对比度应留余量（实测 $worstIcon）", worstIcon >= 3.5f)
        assertTrue("反转动态色最差选中标签对比度应留余量（实测 $worstLabel）", worstLabel >= 7.0f)
        println("Phase47 inverted-dynamic worst icon=$worstIcon worst label=$worstLabel")
    }

    // ==================== 5) 源码契约 ====================

    @Test
    fun sourceRecordsBackdropBlursRegionAndKeepsGlassLayersInOrder() {
        val app = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
        // 页面录制：仅当 shouldRecordBackdrop 为真才录制并绘制图层。
        assertTrue(app.contains("val navBackdropLayer = rememberGraphicsLayer()"))
        assertTrue(app.contains("LiquidGlassNavPolicy.shouldRecordBackdrop(Build.VERSION.SDK_INT, navBarVisible)"))
        // 阶段 48：浮层使用 SearchScreen 自己的「仅主内容」层，不得直接引用会包含浮层自身的整页导航层。
        assertFalse(app.contains("LocalGlassBackdrop provides GlassBackdropState(navBackdropLayer"))
        assertTrue(app.contains("navBackdropLayer.record { this@drawWithContent.drawContent() }"))
        assertTrue(app.contains("drawLayer(navBackdropLayer)"))
        assertTrue(app.contains("if (recordBackdrop) {"))
        // 导航栏：独立模糊层 + RenderEffect + Clamp + 采样边距平移。
        assertTrue(app.contains("LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)"))
        assertTrue(app.contains("BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)"))
        assertTrue(app.contains("blurLayer.renderEffect = blurEffect"))
        assertTrue(app.contains("blurLayer.record(size = layerSize)"))
        assertTrue(app.contains("translate(left = pad - origin.x, top = pad - origin.y)"))
        assertTrue(app.contains("translate(left = -pad, top = -pad)"))
        assertTrue(app.contains("blurLayer.record(size = layerSize)") && app.contains("drawLayer(blurLayer)"))
        // 低版本 / 模糊不可用时仍绘制玻璃染色 + 描边 + 透镜（回退路径）。
        assertTrue(app.contains("if (blurEffect != null && samplePadPx > 0f)"))
        assertTrue(app.contains("0f to tintTop"))
        assertTrue(app.contains("LiquidGlassNavPolicy.GRADIENT_MID_STOP to tintMid"))
        assertTrue(app.contains("1f to tintBottom"))
        assertTrue(app.contains("accentGlow"))
        assertTrue(app.contains("secondaryGlow"))
        assertTrue(app.contains("colors = listOf(rimTop, rimMid, rimAccent, rimBottom)"))
        assertTrue(app.contains("scheme.outline.copy(alpha = 0.40f)"))
        assertTrue(app.contains("specularLine"))
        // 阶段 47：主色折射光晕随选中 Tab 平移，渐隐用同 RGB alpha=0，避免深色渐变发灰。
        assertTrue(app.contains("val accentProgress by animateFloatAsState("))
        assertTrue(app.contains("spring(dampingRatio = 0.88f, stiffness = 420f)"))
        assertTrue(app.contains("LiquidGlassNavPolicy.accentGlowCenterX(accentProgress)"))
        assertTrue(app.contains("scheme.primary.copy(alpha = 0f)"))
        assertTrue(app.contains("scheme.tertiary.copy(alpha = 0f)"))
        // 动画光晕必须独立成 matchParentSize 子层：否则光晕弹簧每帧让玻璃父层失效，重复执行背景模糊。
        assertTrue(app.contains(".matchParentSize()"))
        val glowBoxIdx = app.indexOf(".matchParentSize()")
        val tabsRowIdx = app.indexOf("for (tab in AppTab.entries)")
        assertTrue("光晕子层必须在 Tab 行之前绘制", glowBoxIdx in 1 until tabsRowIdx)
        // 底部不画深色分隔线（此前的折射细线在浅色背景上像「下划线」）。
        assertFalse(app.contains("refractionLine"))
        // 选中「液态透镜」与系统动画开关：透镜用 surface↔primary 混色 + onSurface 前景，
        // 不依赖可能被动态取色反转的 primaryContainer / onPrimaryContainer。
        assertTrue(app.contains("LiquidGlassNavPolicy.lensBaseColor("))
        assertTrue(app.contains("scheme.onSurface"))
        assertFalse(app.contains("scheme.primaryContainer"))
        assertTrue(app.contains("LiquidGlassNavPolicy.lensAlpha(isDark, 0f)"))
        assertTrue(app.contains("LiquidGlassNavPolicy.lensAlpha(isDark, 1f)"))
        assertTrue(app.contains("spring(dampingRatio = 0.78f, stiffness = 520f)"))
        assertTrue(app.contains("snap()"))
        // 旧的不透明 Surface 实底与旧投影已移除。
        assertFalse(app.contains("surfaceContainerHigh.copy(alpha = 0.96f)"))
        assertFalse(app.contains("shadowElevation = 10.dp"))
        assertFalse(app.contains("tonalElevation = 6.dp"))
        // 绘制顺序：玻璃背板（模糊 → 玻璃纱 → 高光/描边）→ 独立动画光晕层 → Tab 行。
        val blurIdx = app.indexOf("val origin = barOriginInRoot.value - contentOrigin.value")
        val tintIdx = app.indexOf("0f to tintTop")
        val rimIdx = app.indexOf("colors = listOf(rimTop, rimMid, rimAccent, rimBottom)")
        val tabsIdx = app.indexOf("for (tab in AppTab.entries)")
        assertTrue(
            "绘制顺序标记缺失：$blurIdx / $tintIdx / $rimIdx / $tabsIdx",
            blurIdx in 1 until tintIdx && tintIdx < rimIdx && rimIdx in 1 until tabsIdx,
        )
        // 阶段 47：玻璃背板与动画光晕必须各自拥有独立 graphicsLayer；玻璃背板层内不得调用 drawContent，
        // 否则动画子层失效会连带重新录制整个玻璃背板并重复执行背景模糊。
        val glassLayerIdx = app.indexOf(".graphicsLayer()\n                .drawBehind {")
        val glowLayerIdx = app.indexOf(".graphicsLayer()\n                .drawBehind {", glassLayerIdx + 1)
        assertTrue("玻璃背板/光晕的独立图层标记缺失：$glassLayerIdx / $glowLayerIdx", glassLayerIdx in 1 until blurIdx && glowLayerIdx > rimIdx)
        assertTrue("动画光晕层必须在 Tab 行之前绘制", glowLayerIdx < tabsIdx)
        assertFalse(
            "玻璃背板层内不得调用 drawContent（避免子节点失效触发重录模糊）",
            app.substring(glassLayerIdx, glowLayerIdx).contains("drawContent()"),
        )
        // 深色自动适配 + 透镜也在玻璃内。
        assertTrue(app.contains("isDark = LiquidGlassNavPolicy.isDarkScheme(scheme.background)"))
        assertTrue(app.contains("val lensProgress by animateFloatAsState("))
        assertTrue(app.contains("if (animationsEnabled) {"))
        assertTrue(app.contains("label = \"nav_lens_\${tab.name}\""))
    }

    @Test
    fun sourcePreservesTouchTargetsHeightReportingAndTabAccessibility() {
        val app = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
        // 高度上报仍挂在胶囊本体上（不含外层 padding），底部留白/欢迎页让位依赖它。
        assertTrue(app.contains("modifier.onSizeChanged { metrics.pillHeightPx = it.height }"))
        assertTrue(app.contains(".onGloballyPositioned { barOriginInRoot.value = it.positionInRoot() }"))
        // 触控高度 48dp + 上下 2dp = 52dp（1.0x）；文字仍只在选中时显示。
        assertTrue(app.contains(".heightIn(min = 48.dp)"))
        assertTrue(app.contains(".padding(horizontal = 8.dp, vertical = 2.dp)"))
        assertTrue(app.contains("if (selected) {"))
        // 读屏语义：Role.Tab + selected + contentDescription + 角标屏蔽重复播报。
        assertTrue(app.contains("role = Role.Tab"))
        assertTrue(app.contains("selected = selected,"))
        assertTrue(app.contains(".semantics { contentDescription = tabDescription }"))
        assertTrue(app.contains("modifier = Modifier.clearAndSetSemantics {}"))
        assertTrue(app.contains("\"\${tab.label}，\$favoriteCount 个收藏\""))
        // 胶囊形状、外边距与浮动位置不变。
        assertTrue(app.contains("val shape = RoundedCornerShape(32.dp)"))
        assertTrue(app.contains(".padding(bottom = PillBottomMargin, start = 24.dp, end = 24.dp)"))
        assertFalse("不再用 Surface 实底替代自绘玻璃", app.contains("Surface(\n        // 上报胶囊本体实测高度"))
    }

    // ==================== 工具：与 Theme.kt 对齐的调色板计算 ====================

    private fun lightPalette(accent: Long): Palette {
        val (h, s) = accentHsl(accent)
        val neutralS = (0.05f + s * 0.24f).coerceAtMost(0.32f)
        val variantS = (0.08f + s * 0.34f).coerceAtMost(0.42f)
        return Palette(
            surface = hsl(h, neutralS, 0.985f),
            onSurface = hsl(h, neutralS * 1.08f, 0.10f),
            onSurfaceVariant = hsl(h, variantS * 0.72f, 0.30f),
            primary = hsl(h, s, 0.43f),
        )
    }

    private fun darkPalette(accent: Long): Palette {
        val (h, s) = accentHsl(accent)
        val neutralS = (0.06f + s * 0.16f).coerceAtMost(0.22f)
        val variantS = (0.08f + s * 0.22f).coerceAtMost(0.30f)
        return Palette(
            surface = hsl(h, neutralS, 0.075f),
            onSurface = hsl(h, neutralS, 0.94f),
            onSurfaceVariant = hsl(h, variantS * 0.80f, 0.80f),
            primary = hsl(h, s * 0.95f, 0.80f),
        )
    }

    private fun accentHsl(hex: Long): Pair<Float, Float> {
        val r = ((hex shr 16) and 0xFF) / 255f
        val g = ((hex shr 8) and 0xFF) / 255f
        val b = (hex and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        if (delta < 1e-4f) return 215f to 0f
        val l = (max + min) / 2f
        val sat = (delta / (1f - abs(2f * l - 1f)).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        val hue = when (max) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
        return ((hue + 360f) % 360f) to sat
    }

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
        return Color(
            red = (r + m).coerceIn(0f, 1f),
            green = (g + m).coerceIn(0f, 1f),
            blue = (b + m).coerceIn(0f, 1f),
            alpha = 1f,
        )
    }

    private fun readSource(relative: String): String {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        val tried = mutableListOf<String>()
        var depth = 0
        while (dir != null && depth < 10) {
            for (candidateDir in listOf(dir, File(dir, "bt-search-android"))) {
                val candidate = File(candidateDir, relative)
                tried.add(candidate.path)
                if (candidate.isFile) return candidate.readText(Charsets.UTF_8)
            }
            dir = dir.parentFile
            depth += 1
        }
        error("找不到源文件 $relative（cwd=${File(".").absolutePath}，尝试过 $tried）")
    }

}
