package com.qiukkkk.btsearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 55：Android 设置页分组卡 / 数据源分段卡 / 收藏页搜索框静态玻璃化回归。
 *
 * 验收重点：
 * 1) 设置分组卡（外观、数据/关于）改用 GlassFloatingContainer 静态玻璃容器：圆角跟随 cornerDp、elevation 4dp、
 *    保留 16dp 内边距/图标/标题/内容，旧 surfaceContainerLow Surface 实底移除；
 * 2) 22 行「数据源与网络」分段卡继续按 isFirst/isLast 拼出整卡圆角并保留 extend/top/bottom 裁剪技巧，但填充、
 *    折射光晕与描边全部改为只沿水平方向变化的玻璃画刷（逐行独立的 LazyColumn item 若重复垂直渐变/径向光晕会
 *    在行边界出现条带/光斑）；旧 surfaceContainerLow 实底色与 outlineVariant 描边移除；
 * 3) 收藏页搜索框改为 24dp 圆角静态玻璃容器，保留 48dp 最小高度、占位提示、BasicTextField 语义、清除按钮 48dp；
 * 4) 安全约束：设置页/收藏页不引用 LocalGlassBackdrop.current、不提供 GlassBackdropState、不触碰 page 录制层，
 *    因此共享容器的模糊分支必然跳过（backdrop == null），仅绘制静态玻璃背板——不录制 RenderNode、不自引用。
 */
class StaticGlassCardsPolicyTest {

    @Test
    fun settingsGroupCardsUseStaticGlassContainerAndKeepLayout() {
        val settings = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt")
        val card = section(
            settings,
            "private fun SettingsGroupCard(",
            "/**\n * 「数据源与网络」卡片的可拆分容器",
        )
        assertTrue("分组卡必须使用共享静态玻璃容器", card.contains("GlassFloatingContainer("))
        assertTrue(card.contains("modifier = Modifier.fillMaxWidth()"))
        assertTrue(card.contains("shape = RoundedCornerShape(cornerDp)"))
        assertTrue(card.contains("cornerRadius = cornerDp"))
        assertTrue(card.contains("elevation = 4.dp"))
        // 旧实底 Surface 完全移除。
        assertFalse("分组卡不再使用旧 Surface 实底", card.contains("Surface("))
        assertFalse(card.contains("surfaceContainerLow"))
        assertFalse(card.contains("tonalElevation"))
        // 内容与测量契约保持。
        assertTrue(card.contains(".fillMaxWidth()\n                .padding(16.dp)"))
        assertTrue(card.contains("imageVector = icon"))
        assertTrue(card.contains("text = title"))
        assertTrue(card.contains("style = MaterialTheme.typography.titleMedium"))
        assertTrue(card.contains("Spacer(modifier = Modifier.height(12.dp))"))
        assertTrue(card.contains("content()"))
        // 两个调用点（外观 / 数据与关于）+ 1 处函数定义 = 3。
        assertEquals(3, Regex("SettingsGroupCard\\(").findAll(settings).count())
    }

    @Test
    fun segmentedSourceCardUsesHorizontalStaticGlassAndKeepsSeamlessRoundedSlices() {
        val settings = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt")
        val segment = section(
            settings,
            "private fun SettingsCardSegment(",
            "/**\n * 来源开关行：",
        )
        // 三种玻璃画刷：表面染色、主/第三色折射、白→主色→outline 渐变描边，全部是水平渐变。
        assertTrue(segment.contains("Brush.horizontalGradient("))
        assertEquals(
            "填充/光晕/描边三条画刷均为横向渐变，逐行绘制不产生垂直条带",
            3,
            Regex("Brush\\.horizontalGradient\\(").findAll(segment).count(),
        )
        assertFalse("分段卡不能用会逐行重置的垂直渐变", segment.contains("verticalGradient"))
        assertFalse("分段卡不能用会逐行重复光斑的径向渐变", segment.contains("radialGradient"))
        assertTrue(segment.contains("LiquidGlassNavPolicy.glassTintAlpha(isDark, 0f)"))
        assertTrue(segment.contains("LiquidGlassNavPolicy.glassTintAlpha(isDark, LiquidGlassNavPolicy.GRADIENT_MID_STOP)"))
        assertTrue(segment.contains("LiquidGlassNavPolicy.glassTintAlpha(isDark, 1f)"))
        assertTrue(segment.contains("scheme.primary.copy(alpha = if (isDark) 0.20f else 0.10f)"))
        assertTrue(segment.contains("scheme.primary.copy(alpha = 0f)"))
        assertTrue(segment.contains("scheme.tertiary.copy(alpha = if (isDark) 0.12f else 0.07f)"))
        assertTrue(segment.contains("Color.White.copy(alpha = if (isDark) 0.55f else 0.88f)"))
        assertTrue(segment.contains("scheme.outline.copy(alpha = 0.38f)"))
        assertTrue(segment.contains("brush = glassFill,"))
        assertTrue(segment.contains("brush = glassGlow,"))
        assertTrue(segment.contains("brush = glassBorder,"))
        // 旧实底与旧纯色描边移除。
        assertFalse(segment.contains("surfaceContainerLow"))
        assertFalse(segment.contains("backgroundColor"))
        assertFalse(segment.contains("borderColor"))
        // 分段拼接/裁剪策略完整保留。
        assertTrue(segment.contains("topStart = if (isFirst) cornerDp else 0.dp"))
        assertTrue(segment.contains("topEnd = if (isFirst) cornerDp else 0.dp"))
        assertTrue(segment.contains("bottomStart = if (isLast) cornerDp else 0.dp"))
        assertTrue(segment.contains("bottomEnd = if (isLast) cornerDp else 0.dp"))
        assertTrue(segment.contains(".clip(shape)"))
        assertTrue(segment.contains("val extend = cornerPx * 2f"))
        assertTrue(segment.contains("val top = if (isFirst) 0f else -extend"))
        assertTrue(segment.contains("val bottom = if (isLast) size.height else size.height + extend"))
        assertTrue(segment.contains("val halfStroke = strokePx / 2f"))
        assertTrue(segment.contains("style = Stroke(width = strokePx)"))
        assertTrue(segment.contains("content()"))
        // 22 行来源仍是独立 LazyColumn item，分段的三个调用点（头/行/尾）+ 1 处函数定义 = 4。
        assertTrue(settings.contains("items(\n            items = ALL_SOURCES,"))
        assertEquals(4, Regex("SettingsCardSegment\\(").findAll(settings).count())
    }

    @Test
    fun favoritesSearchBoxUsesStaticGlassAndKeepsSearchSemantics() {
        val fav = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/FavoritesScreen.kt")
        val box = section(fav, "// 搜索框（阶段 55", "if (favoritesCount > 0) {")
        assertTrue("收藏搜索框必须使用共享静态玻璃容器", box.contains("GlassFloatingContainer("))
        assertTrue(box.contains("modifier = Modifier.fillMaxWidth()"))
        assertTrue(box.contains("shape = RoundedCornerShape(24.dp)"))
        assertTrue(box.contains("cornerRadius = 24.dp"))
        assertTrue(box.contains("elevation = 4.dp"))
        // 旧 surfaceContainerHigh 实底移除（整页不再有该色实底）。
        assertFalse(box.contains("Surface("))
        assertFalse(box.contains("surfaceContainerHigh"))
        assertFalse(fav.contains("surfaceContainerHigh"))
        // 48dp 最小高度/触控目标、图标、占位符与输入语义保持。
        assertTrue(box.contains(".heightIn(min = 48.dp)"))
        assertTrue(box.contains("imageVector = Icons.Rounded.Search"))
        assertTrue(box.contains("text = \"在收藏中搜索标题、发布者或 Hash…\""))
        assertTrue(box.contains("maxLines = 1"))
        // 阶段 55：玻璃底上占位符提升到 onSurfaceVariant 85%，不得回退到旧的 70%（浅色实测对比度不足 4.5:1）。
        assertTrue(box.contains("color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)"))
        assertFalse(box.contains("onSurfaceVariant.copy(alpha = 0.7f)"))
        assertTrue(box.contains("BasicTextField("))
        assertTrue(box.contains("onValueChange = onSearchQueryChange"))
        assertTrue(box.contains("singleLine = true"))
        assertTrue(box.contains("contentDescription = \"在收藏中搜索标题、发布者或 Hash\""))
        assertTrue(box.contains("Modifier.size(48.dp)"))
        assertTrue(box.contains("onClick = { onSearchQueryChange(\"\") }"))
        assertTrue(box.contains("contentDescription = \"清除\""))
    }

    @Test
    fun settingsAndFavoritesNeverRecordBackdropSoGlassContainerUsesStaticFallback() {
        val settings = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt")
        val fav = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/FavoritesScreen.kt")
        val floating = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/LiquidGlassFloating.kt")
        // 两页均不读取/不提供录制层、不触碰导航/页面录制层，保证 backdrop == null。
        listOf("SettingsScreen.kt" to settings, "FavoritesScreen.kt" to fav).forEach { (name, src) ->
            assertFalse("$name 不能读取 LocalGlassBackdrop", src.contains("LocalGlassBackdrop.current"))
            assertFalse("$name 不能提供/构造 GlassBackdropState", src.contains("GlassBackdropState("))
            assertFalse("$name 不能触碰页面录制层", src.contains("screenBackdropLayer"))
            assertFalse("$name 不能触碰导航录制层", src.contains("navBackdropLayer"))
            assertFalse("$name 不能自行录制 GraphicsLayer", src.contains("rememberGraphicsLayer()"))
        }
        // 共享容器仅在 backdrop != null 且 API 31+ 时才启用 BlurEffect/录制路径；否则跳过并绘制静态玻璃。
        assertTrue(floating.contains("internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }"))
        assertTrue(floating.contains("val blurEnabled = backdrop != null && LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)"))
        assertTrue(floating.contains("if (blurEffect != null && samplePadPx > 0f && backdrop != null)"))
        // 静态玻璃回退的染色/光晕/扫光/描边/高光保持完整，且先于任何模糊代码之后仍无条件绘制。
        assertTrue(floating.contains("// 2) 半透明 surface 染色（低版本静态玻璃回退底）。"))
        assertTrue(floating.contains("brush = Brush.verticalGradient("))
        assertTrue(floating.contains("colors = listOf(accentGlow, scheme.primary.copy(alpha = 0f))"))
        assertTrue(floating.contains("colors = listOf(secondaryGlow, scheme.tertiary.copy(alpha = 0f))"))
        assertTrue(floating.contains("colors = listOf(rimTop, rimMid, rimAccent, rimBottom)"))
        assertTrue(floating.contains("color = specularLine"))
    }

    private fun section(text: String, startMarker: String, endMarker: String): String {
        val start = text.indexOf(startMarker)
        assertTrue("找不到标记 $startMarker", start >= 0)
        val end = text.indexOf(endMarker, start + startMarker.length)
        assertTrue("找不到结束标记 $endMarker", end > start)
        return text.substring(start, end)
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
