package com.qiukkkk.btsearch

import androidx.compose.ui.graphics.Color
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.qiukkkk.btsearch.ui.screens.accentChoices
import com.qiukkkk.btsearch.ui.screens.ThemeColorDraft
import com.qiukkkk.btsearch.ui.screens.ThemeHsv
import com.qiukkkk.btsearch.ui.theme.panelStops
import com.qiukkkk.btsearch.ui.theme.themeSwatch
import com.qiukkkk.btsearch.ui.theme.themeSwatchInk
import com.qiukkkk.btsearch.ui.theme.withCustomRoles
import com.qiukkkk.btsearch.model.withCustomAccent
import com.qiukkkk.btsearch.model.saveThemeColor
import com.qiukkkk.btsearch.model.removeThemeColor
import com.qiukkkk.btsearch.ui.screens.frostLevels
import com.qiukkkk.btsearch.ui.screens.selectedAccent
import com.qiukkkk.btsearch.ui.screens.withAccentChoice
import com.qiukkkk.btsearch.ui.screens.withAppearanceDefaults
import com.qiukkkk.btsearch.ui.theme.AccentColors
import com.qiukkkk.btsearch.ui.theme.usesDynamicColor
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.CornerStyle
import com.qiukkkk.btsearch.model.IconMode
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.ui.screens.LiquidGlassNavPolicy
import com.qiukkkk.btsearch.ui.screens.GlassFrostPreview
import com.qiukkkk.btsearch.ui.screens.glassFrostRadius
import com.qiukkkk.btsearch.data.PrefsDecode
import com.qiukkkk.btsearch.data.decodePrefsJson
import com.qiukkkk.btsearch.data.prefsJson
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.AccentPreset
import com.qiukkkk.btsearch.vm.PreferenceWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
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

    @Test
    fun colorSliderRoundTripsExactRgbAndWritesOncePerGesture() {
        val samples = listOf("#000000", "#FFFFFF", "#7C3AED", "#808080", "#FFFF00", "#001021") +
            List(4096) { "#" + ((it * 811237L) % 0x1000000).toString(16).padStart(6, '0').uppercase() }
        for (hex in samples) assertEquals(hex, ThemeHsv.fromHex(hex).hex())
        assertEquals("#FF0000", ThemeHsv(360f, 100f, 100f).hex())
        assertEquals("#00FF00", ThemeHsv(120f, 100f, 100f).hex())
        assertEquals("#0000FF", ThemeHsv(240f, 100f, 100f).hex())
        val draft = ThemeColorDraft("#7C3AED")
        val writes = mutableListOf<String>()
        repeat(361) { draft.drag(ThemeHsv(it.toFloat(), 100f, 100f)) }
        assertTrue(writes.isEmpty())
        assertEquals(360f, draft.hsv.hue, 0f)
        draft.finish { writes.add(it) }
        draft.finish { writes.add(it) }
        assertEquals(listOf("#FF0000"), writes)
        draft.type("#7c3aed")
        assertEquals("#7C3AED", draft.hsv.hex())
        draft.type("#0")
        draft.finish { writes.add(it) }
        assertEquals(1, writes.size)
        println("BT-134 HSV exact=" + samples.size + " previews=361 release-writes=1")
    }

    @Test
    fun paletteCanBeSwitchedSavedAndRemovedWithoutResettingUnrelatedChoices() {
        val original = (decodePrefsJson("""{"glassFrostPercent":37,"pureBlack":true,"favoritesGrid":true}""")
            as PrefsDecode.Ok).prefs
        assertTrue(original.panelGradientEnabled)
        assertFalse(original.useCustomAccent)
        assertTrue(original.savedThemeColors.isEmpty())
        val selected = original.withCustomAccent("7c3aed").copy(panelGradientEnabled = false)
        assertTrue(selected.useCustomAccent && !selected.dynamicColor)
        assertEquals("#7C3AED", selected.customAccentHex)
        assertEquals(selected, selected.withCustomAccent("#FFF"))
        var saved = selected.saveThemeColor(" #7c3aed ")
        saved = saved.saveThemeColor("7C3AED").saveThemeColor("invalid")
        assertEquals(listOf("#7C3AED"), saved.savedThemeColors)
        repeat(23) { saved = saved.saveThemeColor(it.toString(16).padStart(6, '0')) }
        assertEquals(24, saved.savedThemeColors.size)
        assertEquals(saved, saved.saveThemeColor("#FFFFCC"))
        val preset = saved.withAccentChoice(AccentPreset.WARM_ORANGE, 35)
        assertFalse(preset.useCustomAccent)
        assertEquals(saved.customAccentHex, preset.customAccentHex)
        val roundTrip = (decodePrefsJson(prefsJson.encodeToString(preset)) as PrefsDecode.Ok).prefs
        assertEquals(preset, roundTrip)
        val active = roundTrip.withCustomAccent(roundTrip.savedThemeColors.last())
        assertTrue(active.useCustomAccent)
        assertFalse(active.panelGradientEnabled)
        val afterDelete = active.removeThemeColor("#7c3aed")
        assertEquals(active.savedThemeColors.dropLast(1), afterDelete.savedThemeColors)
        assertEquals(active.customAccentHex, afterDelete.customAccentHex)
        assertTrue(afterDelete.useCustomAccent)
        val reset = afterDelete.withAppearanceDefaults()
        assertTrue(reset.panelGradientEnabled && reset.dynamicColor && !reset.useCustomAccent)
        assertEquals(afterDelete.savedThemeColors, reset.savedThemeColors)
        assertEquals(afterDelete.customAccentHex, reset.customAccentHex)
        assertTrue(reset.pureBlack && reset.favoritesGrid)
        assertEquals(reset, (decodePrefsJson(prefsJson.encodeToString(reset)) as PrefsDecode.Ok).prefs)
        println("BT-134 dedupe=1 limit=24 removed=1 reset-retained=" + reset.savedThemeColors.size)
    }

    @Test
    fun badThemeDataDoesNotClearNetworkSettingsOrSaveInvalidColors() {
        val raw = """{"customAccentHex":"#ABC","useCustomAccent":true,"savedThemeColors":
            [null,"#Bad",123,"#fffFff",{},"FFFFFF","0x12EF01","#ABCDEF00"],"enabledSources":["nyaa"]}"""
        val parsed = (decodePrefsJson(raw) as PrefsDecode.Ok).prefs
        assertEquals(setOf("nyaa"), parsed.enabledSources)
        assertFalse(parsed.useCustomAccent)
        assertEquals("#7C3AED", parsed.customAccentHex)
        assertEquals(listOf("#FFFFFF"), parsed.savedThemeColors)
        assertTrue(decodePrefsJson(raw.replace("[\"nyaa\"]", "[null]")) is PrefsDecode.Corrupt)
        val malformed = decodePrefsJson("""{"customAccentHex":{},"savedThemeColors":45,"panelGradientEnabled":"bad"}""")
        val safe = (malformed as PrefsDecode.Ok).prefs
        assertTrue(safe.savedThemeColors.isEmpty() && safe.panelGradientEnabled && !safe.useCustomAccent)
    }

    @Test
    fun customSwatchAndThemeTextStayReadableAcrossExtremesAndGradients() {
        val sample = listOf("#7C3AED", "#FFFFFF", "#000000", "#808080", "#FFFF00", "#FF00FF", "#00FF00", "#0000FF") +
            List(72) { ThemeHsv(it * 5f, 100f, 100f).hex() }
        var cases = 0
        for (mode in 0..2) {
            val base = when (mode) {
                0 -> lightColorScheme()
                1 -> darkColorScheme()
                else -> darkColorScheme(surface = Color.Black, background = Color.Black)
            }
            for (hex in sample) {
                val raw = themeSwatch(hex)
                val scheme = base.withCustomRoles(raw, mode > 0)
                fun readable(fg: Color, bg: Color) =
                    assertTrue("mode=$mode hex=$hex", LiquidGlassNavPolicy.contrastRatio(fg, bg) >= 4.5f)
                readable(themeSwatchInk(raw), raw)
                readable(scheme.primary, scheme.onPrimary)
                readable(scheme.primaryContainer, scheme.onPrimaryContainer)
                for (gradient in listOf(false, true)) {
                    val stops = scheme.panelStops(gradient)
                    assertEquals(if (gradient) 3 else 1, stops.distinct().size)
                    for (tint in stops) {
                        readable(scheme.onSurface, tint)
                        readable(scheme.primary, tint)
                    }
                    cases++
                }
            }
        }
        println("BT-134 palette-contrast=4.5:1 cases=$cases")
    }

    @Test
    fun customColorAndSavedSwatchesSurvivePreferenceReload() {
        val old = """{"customAccentHex":"#7c3aed","useCustomAccent":true,"dynamicColor":false,
            "savedThemeColors":["#00ff00","#00FF00","oops","#000000"],"glassFrostPercent":37}"""
        val prefs = (decodePrefsJson(old) as PrefsDecode.Ok).prefs
        val encoded = prefsJson.encodeToString(prefs)
        assertTrue("保留自由主题颜色", encoded.contains("\"customAccentHex\":\"#7C3AED\""))
        assertTrue(encoded.contains("\"savedThemeColors\":[\"#00FF00\",\"#000000\"]"))
        assertTrue(encoded.contains("\"useCustomAccent\":true"))
        assertEquals(37, prefs.glassFrostPercent)
    }

    @Test
    fun panelGradientSwitchIsIndependentAndWiredAcrossSettingsAndSearch() {
        val base = "app/src/main/java/com/qiukkkk/btsearch/ui/"
        val screen = readSource(base + "screens/SettingsScreen.kt")
        val search = readSource(base + "screens/SearchScreen.kt")
        val container = readSource(base + "screens/LiquidGlassFloating.kt")
        val theme = readSource(base + "theme/Theme.kt")
        val group = screen.substringAfter("title = \"外观与自定义\"").substringBefore("恢复外观默认")
        assertTrue("外观中独立面板渐变开关", group.contains("title = \"面板渐变\""))
        assertTrue(group.contains("checked = prefs.panelGradientEnabled"))
        assertTrue(group.contains("copy(panelGradientEnabled = checked)"))
        assertTrue(screen.contains("panelGradientEnabled = defaults.panelGradientEnabled"))
        assertTrue(theme.contains("LocalPanelGradient provides prefs.panelGradientEnabled"))
        assertTrue(screen.substringAfter("private fun SettingsCardSegment(").contains("LocalPanelGradient.current"))
        assertTrue(container.indexOf("drawLayer(blurLayer)") in 1 until container.indexOf("if (!gradientEnabled)"))
        for (name in listOf("CompactSearchTopRow", "SlimControlBar", "WelcomeHomeContent", "SourcePickerBottomSheet", "FilterBottomSheet")) {
            val section = search.substringAfter("fun $name(").substringBefore("\nprivate fun ")
            assertTrue("面板未接入主题渐变 $name", section.contains(".themedPanel("))
        }
    }

    @Test
    fun storedGradientOptOutDoesNotDisappearOnSerialization() {
        val saved = (decodePrefsJson("""{"panelGradientEnabled":false,"glassFrostPercent":37}""") as PrefsDecode.Ok).prefs
        assertTrue(prefsJson.encodeToString(saved).contains("\"panelGradientEnabled\":false"))
        assertEquals(37, saved.glassFrostPercent)
    }

    @Test
    fun appearanceIsDiscoverableAndDoesNotUseTheWholeAppReset() {
        val screen = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt")
        val title = screen.indexOf("title = \"外观与自定义\"")
        assertTrue("设置页第一组应为外观与自定义", title >= 0)
        assertTrue("玻璃与磨砂在主题模式之前", screen.indexOf("GlassBarPreferences(", title) in title until screen.indexOf("Text(\"主题模式\""))
        assertTrue(screen.contains("恢复外观默认"))
        assertTrue(screen.contains("恢复外观默认？"))
    }

    @Test
    fun namedAccentsExtendExistingChoicesWithoutRenamingSavedEnumValues() {
        val presets = AccentPreset.entries.associate { it.name to it.label }
        listOf("GEMINI_BLUE", "NEBULA_PURPLE", "EMERALD", "SUNSET_ORANGE", "ROSE", "TEAL", "AMBER", "SLATE")
            .forEach { assertTrue("missing old preset $it", it in presets) }
        listOf("海蓝", "青碧", "森绿", "暖橙", "玫红").forEach { assertTrue("缺少强调色 $it", it in presets.values) }
    }

    @Test
    fun frostedChoicesPreviewAndSaveExactlyOnceWithoutQuantizingStored37() {
        assertEquals(listOf(20 to "轻透", 50 to "标准", 80 to "柔雾"), frostLevels)
        val preview = GlassFrostPreview()
        val writes = mutableListOf<Int>()
        var current = (decodePrefsJson("""{"glassFrostPercent":37,"glassFrostEnabled":false,"liquidGlassBottomBar":false}""")
            as PrefsDecode.Ok).prefs.copy(liquidGlassBottomBar = true, glassFrostEnabled = true)
        assertEquals(37, current.glassFrostPercent)
        assertFalse(frostLevels.any { it.first == current.glassFrostPercent })
        assertEquals(3.33f, glassFrostRadius(true, current.glassFrostPercent), 0.001f)
        val save: (Int) -> Unit = { value ->
            writes += value
            current = current.copy(glassFrostPercent = value)
        }
        for ((level, _) in frostLevels) {
            preview.change(69f)
            preview.choose(level, current.glassFrostPercent, save)
            preview.finish(37, save) // 已结束拖动的迟到回调必须忽略
            preview.choose(level, current.glassFrostPercent, save)
            assertEquals(null, preview.value)
            assertEquals(level, current.glassFrostPercent)
            assertEquals(level * 0.09f, glassFrostRadius(true, level), 0.001f)
        }
        for (percent in 1..100) {
            preview.change(percent.toFloat())
            assertEquals(percent, preview.value)
        }
        assertEquals(listOf(20, 50, 80), writes)
        preview.change(37f)
        preview.finish(current.glassFrostPercent, save)
        assertEquals(listOf(20, 50, 80, 37), writes)
        val saved = prefsJson.encodeToString(current.copy(glassFrostEnabled = false, liquidGlassBottomBar = false))
        assertEquals(37, (decodePrefsJson(saved) as PrefsDecode.Ok).prefs.glassFrostPercent)
    }

    @Test
    fun appearanceResetRestoresOnlyFiveGlassAndColorFields() {
        val custom = AppPrefs(
            themeMode = ThemeMode.DARK, pureBlack = true, fontScale = 1.23f, iconMode = IconMode.LIGHT,
            cardDensity = CardDensity.COMPACT, cornerStyle = CornerStyle.SHARP, enabledSources = setOf("nyaa"),
            sourcesDefaultsVersion = 4, clmMirrors = "example.invalid", proxyUrl = "127.0.0.1:9090",
            appendTrackers = false, defaultMatchMode = MatchMode.PRECISE, favSort = "size",
            liquidGlassBottomBar = false, glassFrostEnabled = false, glassFrostPercent = 37,
            dynamicColor = false, accentPreset = AccentPreset.WARM_ORANGE,
        )
        val expected = custom.copy(
            liquidGlassBottomBar = true, glassFrostEnabled = true, glassFrostPercent = 50,
            dynamicColor = true, accentPreset = AccentPreset.GEMINI_BLUE,
        )
        assertEquals(expected, custom.withAppearanceDefaults())
        assertEquals(expected, expected.withAppearanceDefaults())
        val screen = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt")
        val dialog = screen.substringAfter("if (showResetAppearanceDialog) {").substringBefore("if (showResetPrefsDialog)")
        assertTrue(dialog.contains("showResetAppearanceDialog = false"))
        assertTrue(dialog.contains("viewModel.updatePrefs { it.withAppearanceDefaults() }"))
        assertTrue(dialog.indexOf("preview.clear()") in 0 until dialog.indexOf("viewModel.updatePrefs"))
        assertFalse(dialog.contains("resetPrefsToDefaults"))
        assertFalse(dialog.contains("resetToken"))
    }

    @Test
    fun defaultManualAndDynamicSelectionsMatchWhatTheUserSees() {
        assertEquals(listOf("默认", "海蓝", "青碧", "森绿", "暖橙", "玫红"),
            accentChoices.take(6).map { it?.label ?: "默认" })
        assertEquals(AccentPreset.entries.size + 1, accentChoices.size)
        assertEquals(AccentPreset.entries.toSet(), accentChoices.filterNotNull().toSet())
        for (sdk in listOf(26, 30, 31, 35)) {
            val original = AppPrefs(glassFrostPercent = 37, pureBlack = true)
            assertEquals(null, original.selectedAccent(sdk))
            assertEquals(sdk >= 31, original.usesDynamicColor(sdk))
            for (preset in AccentPreset.entries) {
                val manual = original.withAccentChoice(preset, sdk)
                assertEquals(original.copy(dynamicColor = false, accentPreset = preset), manual)
                assertEquals(preset, manual.selectedAccent(sdk))
                val restored = (decodePrefsJson(prefsJson.encodeToString(manual)) as PrefsDecode.Ok).prefs
                assertEquals(preset, restored.selectedAccent(sdk))
                assertEquals(37, restored.glassFrostPercent)
                assertEquals(original, manual.withAccentChoice(null, sdk))
                val dynamic = manual.copy(dynamicColor = true)
                if (sdk >= 31) {
                    assertEquals(null, dynamic.selectedAccent(sdk))
                    assertEquals(dynamic, dynamic.withAccentChoice(null, sdk))
                    assertEquals(preset, dynamic.copy(dynamicColor = false).selectedAccent(sdk))
                } else if (preset != AccentPreset.GEMINI_BLUE) {
                    assertEquals(preset, dynamic.selectedAccent(sdk))
                }
            }
        }
    }

    @Test
    fun namedAccentsApplyComicPrimaryRolesWithoutChangingBackgroundOrStatusColors() {
        val pairs = listOf(
            0xFF1D4ED8 to 0xFF93C5FD, 0xFF0F766E to 0xFF5EEAD4, 0xFF15803D to 0xFF86EFAC,
            0xFFC2410C to 0xFFFDBA74, 0xFFBE123C to 0xFFFDA4AF,
        )
        for (dark in listOf(false, true)) {
            val base = if (dark) darkColorScheme(background = Color.Black) else lightColorScheme()
            for (preset in AccentPreset.entries) {
                val actual = AccentColors.applyTo(base, preset, dark)
                if (preset !in AccentColors.fixedPresets) {
                    assertTrue(base === actual)
                    assertEquals(Color(preset.primaryHex), AccentColors.seed(preset))
                    continue
                }
                val pair = pairs[AccentColors.fixedPresets.indexOf(preset)]
                assertEquals(Color(if (dark) pair.second else pair.first), actual.primary)
                assertEquals(AccentColors.swatch(preset, dark), actual.primary)
                assertEquals(AccentColors.swatch(preset, !dark), actual.inversePrimary)
                assertEquals(base.surface, actual.surface)
                assertEquals(base.background, actual.background)
                assertEquals(base.error, actual.error)
                assertEquals(base.secondary, actual.secondary)
                assertTrue(LiquidGlassNavPolicy.contrastRatio(actual.primary, actual.onPrimary) >= 4.5f)
                assertTrue(LiquidGlassNavPolicy.contrastRatio(actual.primaryContainer, actual.onPrimaryContainer) >= 4.5f)
                for (surface in listOf(actual.surface, actual.surfaceContainer)) {
                    val ink = LiquidGlassNavPolicy.selectedInk(actual.primary, surface, actual.onSurface)
                    assertTrue(LiquidGlassNavPolicy.contrastRatio(ink, surface) >= 4.5f)
                }
            }
        }
    }

    @Test
    fun glassNormalNavigationAndWrappingSettingsAreWiredToRealThemeAndPreview() {
        val base = "app/src/main/java/com/qiukkkk/btsearch/ui/"
        val screen = readSource(base + "screens/SettingsScreen.kt")
        val app = readSource(base + "screens/BtSearchApp.kt")
        val theme = readSource(base + "theme/Theme.kt")
        val appearance = screen.substringAfter("private fun AccentPreferences(").substringBefore("private fun GlassPreferenceSwitch")
        assertTrue(appearance.contains("Role.RadioButton"))
        assertTrue(appearance.contains("heightIn(min = 48.dp)"))
        assertTrue(appearance.contains("Text(label"))
        assertTrue(appearance.contains("prefs.selectedAccent(sdk)"))
        assertTrue(appearance.contains("frostLevels.forEach"))
        assertTrue(appearance.contains("valueRange = 1f..100f"))
        assertTrue(appearance.contains("onValueChange = preview::change"))
        assertTrue(appearance.contains("preview.finish(prefs.glassFrostPercent, save)"))
        assertTrue(appearance.contains("preview.choose(level, prefs.glassFrostPercent, save)"))
        assertTrue(appearance.contains("if (!prefs.liquidGlassBottomBar) return"))
        assertTrue(appearance.contains("stateDescription = \"\$percent%\""))
        assertEquals(2, Regex("FlowRow\\(").findAll(appearance).count())
        assertTrue(theme.contains("if (dynamicAvailable) baseScheme else AccentColors.applyTo"))
        assertTrue(app.contains("state.prefs.liquidGlassBottomBar &&"))
        val normal = app.substringAfter("private fun StandardTabBar(").substringBefore("private fun ")
        assertTrue(normal.contains("selectedIconColor = ink"))
        assertTrue(normal.contains("selectedTextColor = ink"))
        assertFalse(normal.contains("glassTabPlate("))
        val glass = app.substringAfter("if (!prefs.liquidGlassBottomBar) {").substringBefore("private fun StandardTabBar(")
        assertTrue(branchReturnsBeforePreview(glass))
        assertTrue(glass.contains("LiquidGlassNavPolicy.selectedInk(scheme.primary, scheme.surface, scheme.onSurface)"))
        assertTrue(readSource(base + "screens/SearchScreen.kt").contains("color = MaterialTheme.colorScheme.primary,"))
    }

    private fun branchReturnsBeforePreview(glass: String): Boolean =
        glass.indexOf("StandardTabBar(") in 0 until glass.indexOf("return") &&
            glass.indexOf("return") < glass.indexOf("val frostDp = glassFrostRadius(")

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
    fun activeGlyphsAreMagnifiedBeforeTintAndDoNotInheritInactiveAlpha() {
        val bar = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
        val drawing = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/GlassTabDrawing.kt")
        assertTrue(bar.contains("raised -> Color.White"))
        assertTrue(bar.contains("selectedInk, raised)"))
        assertTrue(drawing.contains("if (!masking)"))
        assertTrue(drawing.contains("inactiveGlyphs.colorFilter = inactiveFilter"))
        assertTrue(drawing.contains("coloredGlyphs.colorFilter = accentFilter"))
        val lens = drawing.substringAfter("coloredGlyphs.record(metrics, direction, bounds)").substringBefore("outline.reset()")
        assertTrue(lens.contains("scale(pose.zoom, pose.zoom, mid) { drawLayer(glyphs) }"))
        assertTrue(drawing.contains("clipPath(outline, ClipOp.Difference) { drawLayer(inactiveGlyphs) }"))
        assertFalse(drawing.contains("mid) { drawLayer(coloredGlyphs) }"))
    }

    @Test
    fun backgroundTextIsFrostedOnlyInThePlateInputWithTransparentButtons() {
        val drawing = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/GlassTabDrawing.kt")
        val optics = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/GlassTabOptics.kt")
        val panel = drawing.substringAfter("sampling.record(metrics, direction, sourceSize)").substringBefore("plateLayer.record")
        assertTrue(panel.contains("drawLayer(backdrop)"))
        assertFalse(panel.contains("drawContent()"))
        assertFalse(drawing.contains("softenUnderTabs("))
        assertFalse(drawing.contains("restingPillColor("))
        assertTrue(drawing.contains("sampling.renderEffect = refract ?: blur"))
        assertTrue(drawing.contains("if (r > 0f && LiquidGlassNavPolicy.supportsBackdropBlur"))
        assertTrue(drawing.contains("(frostDp - 4.5f) * 0.08f"))
        assertTrue(optics.contains("body.effect(blurPx = frostDp * density)"))
        assertTrue(optics.contains("PlatformEffect.createChainEffect(glass, backdrop)"))
        assertFalse(optics.contains("lens.effect(blurPx"))
        val edge = drawing.substringAfter("fun DrawScope.drawGlassEdge(").substringBefore("fun Modifier.glassTabLoupe(")
        assertEquals(3, Regex("drawRoundRect\\(").findAll(edge).count())
        assertEquals(3, Regex("style = Stroke\\(").findAll(edge).count())
    }

    @Test
    fun frostDefaultsOldPrefsRoundTripToggleMemoryAndClamp() {
        fun decode(raw: String) = (decodePrefsJson(raw) as PrefsDecode.Ok).prefs
        val old = decode("""{"pureBlack":true}""")
        assertTrue(old.pureBlack && old.liquidGlassBottomBar && old.glassFrostEnabled)
        assertEquals(50, old.glassFrostPercent)
        assertEquals(4.5f, glassFrostRadius(true, AppPrefs().glassFrostPercent), 0.001f)
        val saved = old.copy(glassFrostPercent = 83, glassFrostEnabled = false, liquidGlassBottomBar = false)
        val loaded = decode(prefsJson.encodeToString(saved))
        assertEquals(saved, loaded)
        val clear = loaded.copy(liquidGlassBottomBar = true)
        assertEquals(0f, glassFrostRadius(clear.glassFrostEnabled, clear.glassFrostPercent), 0f)
        assertEquals(7.47f, glassFrostRadius(true, clear.glassFrostPercent), 0.001f)
        assertEquals(1, decode("""{"glassFrostPercent":0}""").glassFrostPercent)
        assertEquals(100, decode("""{"glassFrostPercent":130}""").glassFrostPercent)
        assertEquals(0.09f, glassFrostRadius(true, 0), 0.001f)
        assertEquals(9f, glassFrostRadius(true, 101), 0f)
    }

    @Test
    fun frostWriteFailureReportsOnceAndLateFailureDoesNotOverrideANewerSave() = runTest {
        val messages = mutableListOf<String>()
        val saved = mutableListOf<Int>()
        val delayed = CompletableDeferred<Unit>()
        val writer = PreferenceWriter({ prefs ->
            when (prefs.glassFrostPercent) {
                1 -> throw IOException("private path")
                2 -> { delayed.await(); throw IOException("late") }
                3 -> throw CancellationException("stop")
                else -> saved.add(prefs.glassFrostPercent)
            }
        }, { messages.add(it) })
        writer.write(AppPrefs(glassFrostPercent = 1))
        assertEquals(listOf("设置未能保存到本机，本次使用仍然有效"), messages)
        val old = launch(start = CoroutineStart.UNDISPATCHED) { writer.write(AppPrefs(glassFrostPercent = 2)) }
        writer.write(AppPrefs(glassFrostPercent = 37))
        delayed.complete(Unit)
        old.join()
        assertEquals(listOf(37), saved)
        val cancelled = runCatching { writer.write(AppPrefs(glassFrostPercent = 3)) }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals(1, messages.size)
    }

    @Test
    fun previewOnlySavesOnReleaseAndDiscardsCancelledDraft() {
        val preview = GlassFrostPreview()
        val writes = mutableListOf<Int>()
        preview.change(0f)
        assertEquals(1, preview.value)
        preview.change(72.6f)
        assertEquals(73, preview.value)
        assertTrue(writes.isEmpty())
        preview.finish(50) { writes.add(it) }
        preview.finish(50) { writes.add(it) }
        assertEquals(null, preview.value)
        preview.change(73f)
        preview.finish(73) { writes.add(it) }
        preview.change(101f)
        assertEquals(100, preview.value)
        preview.clear()
        preview.finish(50) { writes.add(it) }
        assertEquals(listOf(73), writes)
    }

    @Test
    fun colorDispersionAndReflectionUseSeparatePlateAndLoupeProfiles() {
        val optics = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/GlassTabOptics.kt")
        assertTrue(optics.contains("float2(0.25, 1.35 * dp)"))
        assertTrue(optics.contains("float2(0.20, 0.90 * dp)"))
        assertTrue(optics.contains("if (span2 <= levels.x * levels.x) return base"))
        assertTrue(optics.contains("if (span2 <= levels.y * levels.y) return primary"))
        assertTrue(optics.contains("mix(primary, float3(warm.r, 0.5 * (warm.g + cool.g), cool.b), 0.5)"))
        assertTrue(optics.contains("pow(abs(facing), 2.8)"))
        assertTrue(optics.contains("exp(-1.10 * depth)"))
        assertTrue(optics.contains("glint *= 0.52"))
        assertTrue(optics.contains("smoothstep(-4.0, 4.0, straight)"))
        assertTrue(optics.contains("0.13 + 0.11 * dark"))
        assertTrue(optics.contains("clamp(xy, bounds.xy, bounds.zw)"))
    }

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
        val base = "app/src/main/java/com/qiukkkk/btsearch/ui/screens/"
        val app = readSource(base + "BtSearchApp.kt")
        val drawing = readSource(base + "GlassTabDrawing.kt")
        val optics = readSource(base + "GlassTabOptics.kt")
        assertTrue(app.contains("val navBackdropLayer = rememberGraphicsLayer()"))
        assertTrue(app.contains("LiquidGlassNavPolicy.shouldRecordBackdrop(Build.VERSION.SDK_INT, navBarVisible)"))
        assertFalse(app.contains("LocalGlassBackdrop provides GlassBackdropState(navBackdropLayer"))
        assertTrue(app.contains("navBackdropLayer.record { this@drawWithContent.drawContent() }"))
        assertTrue(app.contains("drawLayer(navBackdropLayer)"))
        assertTrue(app.contains("if (recordBackdrop) {"))
        val background = app.indexOf(".ambientBackdrop(")
        val capture = app.indexOf("navBackdropLayer.record")
        val plate = app.indexOf(".glassTabPlate(")
        val lens = app.indexOf(".glassTabLoupe(")
        val tabs = app.indexOf("for (tab in AppTab.entries)")
        assertTrue(capture in 1 until background && background < plate && plate < lens && lens < tabs)
        // 外盘只依赖背景，镜内单独重放托盘和染色字形，禁止背景层反过来引用前景。
        val body = drawing.substringAfter("fun Modifier.glassTabPlate(").substringBefore("private fun DrawScope.drawStandardPlate")
        assertTrue(body.contains("barOrigin.value - contentOrigin.value"))
        assertTrue(body.contains("sampling.record(metrics, direction, sourceSize)"))
        assertTrue(drawing.contains("glyphs.record(metrics, direction, bounds)"))
        assertTrue(drawing.contains("this@drawWithContent.draw(metrics, direction, drawContext.canvas, size, glyphs)"))
        assertTrue(drawing.contains("scene.record(metrics, direction, patch)"))
        assertFalse(drawing.contains(".record(size ="))
        assertTrue(body.contains("translate(margin - origin.x, margin - origin.y) { drawLayer(backdrop) }"))
        assertFalse(body.contains("drawContent()"))
        assertFalse(body.contains("controller.pose"))
        assertTrue(body.contains("BlurEffect(r, r, TileMode.Clamp)"))
        assertTrue(body.contains("LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)"))
        assertTrue(drawing.contains("if (!masking)"))
        assertTrue(drawing.contains("clipPath(outline, ClipOp.Difference)"))
        assertTrue(drawing.contains("scale(pose.zoom, pose.zoom, mid)"))
        assertTrue(drawing.contains("drawLayer(plateLayer)"))
        assertTrue(drawing.contains("drawGlassEdge(rect, dark, pose.glass"))
        assertTrue(drawing.contains("nativeCanvas.isHardwareAccelerated"))
        assertTrue(optics.contains("Build.VERSION.SDK_INT >= 33"))
        assertTrue(optics.contains("createRuntimeShaderEffect"))
        assertTrue(optics.contains("spectrum("))
        assertTrue(optics.contains("disabled = true"))
        assertFalse(app.contains("scheme.primaryContainer"))
        assertFalse(app.contains("surfaceContainerHigh.copy(alpha = 0.96f)"))
        assertFalse(app.contains("nav_lens_"))
    }

    @Test
    fun sourcePreservesTouchTargetsHeightReportingAndTabAccessibility() {
        val base = "app/src/main/java/com/qiukkkk/btsearch/ui/screens/"
        val app = readSource(base + "BtSearchApp.kt")
        val input = readSource(base + "GlassTabInput.kt")
        assertTrue(app.contains(".onSizeChanged { metrics.pillHeightPx = it.height }"))
        assertTrue(app.contains("barOrigin.value = it.positionInRoot()"))
        assertTrue(app.contains(".heightIn(min = (GlassTabRail.HEIGHT_DP - 6f).dp)"))
        assertTrue(com.qiukkkk.btsearch.ui.screens.GlassTabRail.HEIGHT_DP - 6f >= 48f)
        assertTrue(app.contains(".padding(horizontal = GlassTabRail.INSET_DP.dp, vertical = 3.dp)"))
        assertTrue(app.contains(".padding(bottom = PillBottomMargin, start = 16.dp, end = 16.dp)"))
        assertTrue(app.contains("role = Role.Tab"))
        assertTrue(app.contains("selected = selected,"))
        assertTrue(app.contains(".selectableGroup()"))
        assertTrue(app.contains(".onFocusChanged"))
        assertTrue(app.contains(".semantics { contentDescription = tabDescription }"))
        assertTrue(app.contains("modifier = Modifier.clearAndSetSemantics {}"))
        assertTrue(app.contains("\"\${tab.label}，\$favoriteCount 个收藏\""))
        assertTrue(input.contains("PointerEventPass.Initial"))
        assertTrue(input.contains("it.id == down.id"))
        assertTrue(input.contains("active.isConsumed"))
        assertTrue(input.contains("model.cancel()"))
    }

    @Test
    fun transparentButtonInkRemainsReadableOnThemeAndFallbackSurfaces() {
        for (dark in listOf(true, false)) {
            for (accent in ACCENTS) {
                val p = if (dark) darkPalette(accent) else lightPalette(accent)
                val ordinary = LiquidGlassNavPolicy.composite(LiquidGlassNavPolicy.unselectedInk(dark), p.surface)
                assertTrue(LiquidGlassNavPolicy.contrastRatio(ordinary, p.surface) >= 4.5f)
                for (primary in listOf(p.primary, Color.Black, Color.White, Color.Yellow)) {
                    val wash = if (dark) Color(0xED21232B) else Color(0xEBF8F9FC)
                    val fallback = LiquidGlassNavPolicy.composite(wash, p.surface)
                    for (surface in listOf(p.surface, fallback, if (dark) Color.Black else Color.White)) {
                        val ink = LiquidGlassNavPolicy.selectedInk(primary, surface, p.onSurface)
                        assertTrue(LiquidGlassNavPolicy.contrastRatio(ink, surface) >= 4.5f)
                    }
                }
            }
        }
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
