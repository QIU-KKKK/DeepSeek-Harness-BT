package com.qiukkkk.btsearch

import androidx.compose.ui.graphics.Color
import com.qiukkkk.btsearch.ui.screens.AmbientBackdropPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 47：全页环境光背景回归（纯 JVM）。
 *
 * - 浅色/深色普通主题各有一对克制的 alpha（0.04..0.15），深色略强、浅色更淡；
 * - AMOLED 纯黑背景（#000000）严格不绘制任何环境光，保持设置页承诺的纯黑；
 * - 光晕位于右上与左下，且实现使用同 RGB alpha=0 渐隐（避免深色模式径向渐变中途发灰）；
 * - BtSearchApp 在 `.padding(innerPadding)` 之前挂 `.ambientBackdrop(...)`，覆盖系统栏区域，
 *   页面内容与玻璃导航栏叠在其上。
 */
class AmbientBackdropPolicyTest {

    @Test
    fun amoledPureBlackSkipsAllAmbientGlow() {
        val black = Color(0xFF000000)
        assertTrue(AmbientBackdropPolicy.isPureBlackSurface(black))
        assertTrue("纯黑仍是深色背景", AmbientBackdropPolicy.isDarkBackground(black))
        assertEquals(0f, AmbientBackdropPolicy.primaryGlowAlpha(black), 0f)
        assertEquals(0f, AmbientBackdropPolicy.tertiaryGlowAlpha(black), 0f)
        assertFalse("AMOLED 纯黑不得绘制环境光", AmbientBackdropPolicy.shouldDraw(black))
    }

    @Test
    fun pureBlackCheckOnlyMatchesTrueBlackSurface() {
        assertTrue(AmbientBackdropPolicy.isPureBlackSurface(Color(0xFF000000)))
        assertTrue(AmbientBackdropPolicy.isPureBlackSurface(Color(0xFF010101)))
        assertFalse(AmbientBackdropPolicy.isPureBlackSurface(Color(0xFF0C0E14)))
        assertFalse(AmbientBackdropPolicy.isPureBlackSurface(Color(0xFF12151E)))
        assertFalse(AmbientBackdropPolicy.isPureBlackSurface(Color(0xFFF7F9FD)))
        assertFalse(AmbientBackdropPolicy.isPureBlackSurface(Color(0xFFFFFFFF)))
    }

    @Test
    fun lightAndDarkUseSubtleDifferentAlphaValues() {
        val light = Color(0xFFF7F9FD)
        val dark = Color(0xFF12151E)
        assertFalse(AmbientBackdropPolicy.isDarkBackground(light))
        assertTrue(AmbientBackdropPolicy.isDarkBackground(dark))

        assertEquals(
            AmbientBackdropPolicy.LIGHT_PRIMARY_ALPHA,
            AmbientBackdropPolicy.primaryGlowAlpha(light),
            1e-6f,
        )
        assertEquals(
            AmbientBackdropPolicy.LIGHT_TERTIARY_ALPHA,
            AmbientBackdropPolicy.tertiaryGlowAlpha(light),
            1e-6f,
        )
        assertEquals(
            AmbientBackdropPolicy.DARK_PRIMARY_ALPHA,
            AmbientBackdropPolicy.primaryGlowAlpha(dark),
            1e-6f,
        )
        assertEquals(
            AmbientBackdropPolicy.DARK_TERTIARY_ALPHA,
            AmbientBackdropPolicy.tertiaryGlowAlpha(dark),
            1e-6f,
        )
        assertTrue(AmbientBackdropPolicy.shouldDraw(light))
        assertTrue(AmbientBackdropPolicy.shouldDraw(dark))

        listOf(light, dark).forEach { bg ->
            listOf(
                AmbientBackdropPolicy.primaryGlowAlpha(bg),
                AmbientBackdropPolicy.tertiaryGlowAlpha(bg),
            ).forEach { a ->
                assertTrue("环境光必须克制半透明（0.04..0.15），实际 $a", a in 0.04f..0.15f)
            }
        }
        assertTrue(
            "深色环境光 alpha 应略强于浅色",
            AmbientBackdropPolicy.primaryGlowAlpha(dark) > AmbientBackdropPolicy.primaryGlowAlpha(light) &&
                AmbientBackdropPolicy.tertiaryGlowAlpha(dark) > AmbientBackdropPolicy.tertiaryGlowAlpha(light),
        )
    }

    @Test
    fun glowGeometrySitsAtTopRightAndBottomLeft() {
        assertTrue(AmbientBackdropPolicy.PRIMARY_CENTER_X in 0.7f..1f)
        assertTrue(AmbientBackdropPolicy.PRIMARY_CENTER_Y in 0f..0.2f)
        assertTrue(AmbientBackdropPolicy.PRIMARY_RADIUS in 0.5f..1f)
        assertTrue(AmbientBackdropPolicy.TERTIARY_CENTER_X in 0f..0.2f)
        assertTrue(AmbientBackdropPolicy.TERTIARY_CENTER_Y in 0.8f..1f)
        assertTrue(AmbientBackdropPolicy.TERTIARY_RADIUS in 0.5f..1f)
    }

    @Test
    fun ambientBitmapIsPreRenderedAtLowResolutionForCurrentAspect() {
        // 当前 1080×2400 设备：高/宽 = 2.222 → 240×533 的低分辨率位图（原图约 9.7MP，位图约 0.13MP）。
        assertEquals(240, AmbientBackdropPolicy.BITMAP_WIDTH)
        assertEquals(533, AmbientBackdropPolicy.bitmapHeightFor(2400f / 1080f))
        // 横屏 2400×1080（高/宽 0.45）：位图 240×108，不浪费内存。
        assertEquals(108, AmbientBackdropPolicy.bitmapHeightFor(1080f / 2400f))
        // 极端/非法比例安全夹取，避免 0 高度或超高分配。
        assertEquals(AmbientBackdropPolicy.BITMAP_MAX_HEIGHT, AmbientBackdropPolicy.bitmapHeightFor(100f))
        assertEquals(AmbientBackdropPolicy.BITMAP_MIN_HEIGHT, AmbientBackdropPolicy.bitmapHeightFor(0.001f))
        assertEquals(480, AmbientBackdropPolicy.bitmapHeightFor(Float.NaN))
        assertEquals(480, AmbientBackdropPolicy.bitmapHeightFor(0f))
        assertEquals(480, AmbientBackdropPolicy.bitmapHeightFor(-2f))
    }

    @Test
    fun sourceWiresAmbientBackdropFullScreenBehindPagesAndGlassNav() {
        val app = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
        val src = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/AmbientBackdrop.kt")
        assertTrue(app.contains("val scheme = MaterialTheme.colorScheme"))
        assertTrue(app.contains(".ambientBackdrop("))
        assertTrue(app.contains("background = scheme.background,"))
        assertTrue(app.contains("primary = scheme.primary,"))
        assertTrue(app.contains("tertiary = scheme.tertiary,"))
        val ambientIdx = app.indexOf(".ambientBackdrop(")
        val rootPaddingIdx = app.indexOf(".padding(innerPadding)", ambientIdx)
        assertTrue("ambientBackdrop 必须在 padding(innerPadding) 之前绘制整屏", ambientIdx in 1 until rootPaddingIdx)
        // 渐隐终点必须是同 RGB alpha=0，不用 Color.Transparent（避免深色模式径向渐变发灰）。
        assertTrue(src.contains("primary.copy(alpha = 0f)"))
        assertTrue(src.contains("tertiary.copy(alpha = 0f)"))
        assertFalse("AmbientBackdrop.kt 不应使用 Color.Transparent 作渐隐终点", src.contains("Color.Transparent"))
        assertTrue(src.contains("return@drawBehind"))
        assertTrue(src.contains("Brush.radialGradient("))
        // 环境光绘制限制在圆形包围盒内，减少软件 GPU 的全屏径向渐变光栅开销。
        assertTrue(src.contains("clipRect(left = cx - radius, top = cy - radius, right = cx + radius, bottom = cy + radius)"))
        // 阶段 47 性能：静态环境光预渲染为低分辨率 ImageBitmap，按主题色/宽高比缓存，每帧只做一次 drawImage。
        assertTrue(src.contains("ImageBitmap(width = width, height = height, config = ImageBitmapConfig.Argb8888)"))
        assertTrue(src.contains("remember(background, primary, tertiary, aspectRatio)"))
        assertTrue(src.contains("drawImage(image = bitmap, dstSize = IntSize(w, h))"))
        assertTrue(src.contains("if (!AmbientBackdropPolicy.shouldDraw(background)) return null"))
        assertTrue(src.contains("AmbientBackdropPolicy.AMOLED_BLACK_LUMINANCE") || src.contains("isPureBlackSurface(background)"))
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
