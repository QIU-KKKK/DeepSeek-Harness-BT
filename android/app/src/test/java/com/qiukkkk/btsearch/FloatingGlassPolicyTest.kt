package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.ui.screens.LiquidGlassNavPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 48：Android 浮层控件（多选批量操作岛 / 回顶圆钮 / 新结果胶囊）共享液态玻璃材质回归。
 *
 * 验收重点：
 * 1) 页面内容层录制门控覆盖「导航栏 或 多选批量岛」任一玻璃浮层可见，API<31 或全部隐藏时不录制；
 * 2) 共享 GlassFloatingContainer 具备真实背景模糊（BlurEffect + 采样边距裁剪重绘）、静态玻璃回退、
 *    独立 graphicsLayer 玻璃背板、surface↔onSurface 默认内容色（深色主题图标可读）；
 * 3) 批量岛、回顶圆钮、新结果胶囊均改用 GlassFloatingContainer，移除旧实底 Surface；
 * 4) 保留高度上报、批处理按钮语义/48dp 触控、回顶/置顶胶囊唯一性（Phase39 契约）与点击逻辑。
 */
class FloatingGlassPolicyTest {

    @Test
    fun backdropRecordingGatesNavBarLayerOnlyWhenVisibleAndSupported() {
        // 导航栏可见（普通浏览 / 回顶按钮 / 新结果胶囊）→ 录制。
        assertTrue(LiquidGlassNavPolicy.shouldRecordBackdrop(31, navBarVisible = true))
        assertTrue(LiquidGlassNavPolicy.shouldRecordBackdrop(35, navBarVisible = true))
        // 没有任何玻璃浮层（如键盘弹出）→ 不录制。
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(31, navBarVisible = false))
        // Android 8–11：即使浮层可见也不录制、不模糊。
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(26, navBarVisible = true))
        assertFalse(LiquidGlassNavPolicy.shouldRecordBackdrop(30, navBarVisible = true))
    }

    @Test
    fun sharedFloatingContainerImplementsBlurGlassAndStaticFallback() {
        val src = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/LiquidGlassFloating.kt")
        // 共享背板状态 + 本地通道。
        assertTrue(src.contains("internal class GlassBackdropState("))
        assertTrue(src.contains("internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }"))
        assertTrue(src.contains("fun GlassFloatingContainer("))
        // 真实模糊 + 采样边距裁剪重绘（与底部导航同一策略）。
        assertTrue(src.contains("LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)"))
        assertTrue(src.contains("BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)"))
        assertTrue(src.contains("blurLayer.renderEffect = blurEffect"))
        assertTrue(src.contains("blurLayer.record(size = layerSize)"))
        assertTrue(src.contains("translate(left = pad - origin.x, top = pad - origin.y)"))
        assertTrue(src.contains("translate(left = -pad, top = -pad)"))
        assertTrue(src.contains("if (blurEffect != null && samplePadPx > 0f && backdrop != null)"))
        // 静态玻璃回退：染色渐变、主/第三色光晕、斜向扫光、渐变描边、顶部高光。
        assertTrue(src.contains("LiquidGlassNavPolicy.glassTintAlpha(isDark, 0f)"))
        assertTrue(src.contains("LiquidGlassNavPolicy.GRADIENT_MID_STOP to tintMid"))
        assertTrue(src.contains("colors = listOf(accentGlow, scheme.primary.copy(alpha = 0f))"))
        assertTrue(src.contains("colors = listOf(secondaryGlow, scheme.tertiary.copy(alpha = 0f))"))
        assertTrue(src.contains("colors = listOf(rimTop, rimMid, rimAccent, rimBottom)"))
        assertTrue(src.contains("val sheenFade = sheenColor.copy(alpha = 0f)"))
        assertTrue(src.contains("drawLine("))
        assertTrue(src.contains("if (w > h * 1.2f)"))
        // 背板独立成层，内容变化不重录模糊。
        assertTrue(src.contains(".matchParentSize()"))
        assertTrue(src.contains(".graphicsLayer()"))
        assertTrue(src.contains(".drawBehind {"))
        // 无 Surface 时保持 onSurface 默认内容色（深色主题图标可读）。
        assertTrue(src.contains("CompositionLocalProvider(LocalContentColor provides scheme.onSurface)"))
        // 复用导航策略的深色判定/模糊半径/采样边距常量，不再自造第二套。
        assertTrue(src.contains("LiquidGlassNavPolicy.isDarkScheme(scheme.background)"))
        assertTrue(src.contains("LiquidGlassNavPolicy.samplePaddingPx(blurRadiusPx)"))
    }

    @Test
    fun searchScreenRecordsMainContentOnlyOutsideFloatingOverlays() {
        val app = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
        val screen = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
        // 导航栏仍只录制自己的整页层；绝不把该层提供给页面内浮层（否则浮层会被包含在它引用的层里）。
        assertTrue(app.contains("LiquidGlassNavPolicy.shouldRecordBackdrop(Build.VERSION.SDK_INT, navBarVisible)"))
        assertFalse(app.contains("LocalGlassBackdrop provides GlassBackdropState(navBackdropLayer"))
        assertTrue(app.contains("val navBarVisible = !multiSelect && !imeVisible"))
        // 浮层专用：SearchScreen 自己录制「仅主内容」层，只有浮层可见时录制，且浮层位于录制层之外的兄弟节点。
        assertTrue(screen.contains("val screenBackdropLayer = rememberGraphicsLayer()"))
        assertTrue(screen.contains("val screenOrigin = remember { mutableStateOf(Offset.Zero) }"))
        assertTrue(screen.contains("val needScreenBackdrop = floatingTopVisible || batchIslandVisible"))
        assertTrue(screen.contains("onGloballyPositioned { screenOrigin.value = it.positionInRoot() }"))
        assertTrue(screen.contains("screenBackdropLayer.record { this@drawWithContent.drawContent() }"))
        assertTrue(screen.contains("drawLayer(screenBackdropLayer)"))
        assertTrue(screen.contains("LocalGlassBackdrop provides GlassBackdropState(screenBackdropLayer, screenOrigin)"))
        val recordIdx = screen.indexOf("screenBackdropLayer.record { this@drawWithContent.drawContent() }")
        val providerIdx = screen.indexOf("LocalGlassBackdrop provides GlassBackdropState(screenBackdropLayer, screenOrigin)")
        val batchCallIdx = screen.indexOf("BatchActionIsland(")
        val topControlIdx = screen.indexOf("BackToTopButton(onClick = onBackToTopClick)")
        assertTrue("浮层必须在主内容录制层之外的 CompositionLocalProvider 中渲染", recordIdx in 1 until providerIdx && providerIdx < topControlIdx && providerIdx < batchCallIdx)
        // 主内容层录制发生在 visible 状态下，且 main content 的 else 分支闭合后才进入浮层 provider。
        assertTrue(screen.contains("if (needScreenBackdrop) {"))
        assertTrue(screen.contains("} else {\n                        drawContent()\n                    }"))
        // 多选/回顶可见性变量定义在层录制之前，供 needScreenBackdrop 与浮层共用（且各自只有一处定义）。
        org.junit.Assert.assertEquals(1, Regex("val batchIslandVisible = state\\.selectedKeys\\.isNotEmpty\\(\\)").findAll(screen).count())
        org.junit.Assert.assertEquals(1, Regex("val floatingTopVisible = pendingPillVisible \\|\\| backToTopVisible").findAll(screen).count())
    }

    @Test
    fun batchIslandBackToTopAndNewResultsPillUseGlassContainer() {
        val screen = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
        val backToTop = section(screen, "private fun BackToTopButton(", "private fun NewResultsPill(")
        val newPill = section(screen, "private fun NewResultsPill(", "private fun BatchActionIsland(")
        val island = section(screen, "private fun BatchActionIsland(", "private fun BatchActionButtons(")

        // 回顶圆钮：玻璃圆形容器 + 保留 48dp 点击容器与「回到顶部」描述。
        assertTrue(backToTop.contains("GlassFloatingContainer("))
        assertTrue(backToTop.contains("shape = CircleShape"))
        assertTrue(backToTop.contains("cornerRadius = 21.dp"))
        assertTrue(backToTop.contains("contentDescription = \"回到顶部\""))
        assertFalse("回顶圆钮不再用旧不透明 Surface", backToTop.contains("surfaceContainerHighest"))
        assertFalse(backToTop.contains("tonalElevation"))

        // 新结果胶囊：玻璃胶囊 + 保留原文案与点击入口。
        assertTrue(newPill.contains("GlassFloatingContainer("))
        assertTrue(newPill.contains("shape = RoundedCornerShape(24.dp)"))
        assertTrue(newPill.contains("cornerRadius = 24.dp"))
        assertTrue(newPill.contains("\"↑ 有 \$count 条新结果 · 点击置顶\""))
        assertFalse(newPill.contains("surfaceContainerHighest"))
        assertFalse(newPill.contains("tonalElevation"))

        // 批量操作岛：玻璃容器 + 保留 56dp 实测高度上报/圆角/旧实底已移除。
        assertTrue(island.contains("GlassFloatingContainer("))
        assertTrue(island.contains("onSizeChanged { metrics.batchIslandHeightPx = it.height }"))
        assertTrue(island.contains("shape = RoundedCornerShape(28.dp)"))
        assertTrue(island.contains("cornerRadius = 28.dp"))
        assertFalse(island.contains("surfaceContainerHighest"))
        assertFalse(island.contains("tonalElevation = 8.dp"))
        assertFalse(island.contains("shadowElevation = 12.dp"))
        // 单行/两行排布与大字体策略完整保留。
        assertTrue(island.contains("val stacked = batchIslandNeedsStackedLayout("))
        assertTrue(island.contains("if (stacked) {"))
        assertTrue(island.contains("BatchActionButtons("))
        // 四个 48dp 批处理按钮与读屏文案保持。
        listOf("\"全选\"", "\"批量复制磁力\"", "\"批量收藏\"", "\"退出多选\"").forEach { label ->
            assertTrue("缺少批处理按钮语义 $label", screen.contains("contentDescription = $label"))
        }
        // 阶段 39 唯一性契约：回顶/新结果胶囊仍各 1 处定义 + 2 处调用。
        org.junit.Assert.assertEquals(3, Regex("NewResultsPill\\(").findAll(screen).count())
        org.junit.Assert.assertEquals(3, Regex("BackToTopButton\\(").findAll(screen).count())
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
