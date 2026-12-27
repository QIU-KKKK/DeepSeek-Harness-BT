package com.qiukkkk.btsearch.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

/**
 * 阶段 47：全页环境光背景（纯逻辑 + 自绘，无 Android 依赖）。
 *
 * 浅色/深色普通主题在页面右上（主色）与左下（第三色）各铺一枚很淡的径向光晕，让页面不再是一块
 * 平涂底色，也给悬浮的液态玻璃导航栏提供可折射的环境色。透明度刻意压得很低（浅色 0.075/0.065，
 * 深色 0.125/0.10），保证直接叠在背景上的标题、说明、设置分组标题仍保持高对比度。
 *
 * AMOLED 纯黑主题（background == #000000）严格跳过：设置页承诺「纯黑背景使用 #000000」，不能为了
 * 氛围光破坏纯黑。使用同 RGB、alpha=0 的渐隐终点（而非透明黑）避免深色模式径向渐变中途发灰。
 *
 * 性能：环境光是完全静态的。它将两枚径向渐变一次性预渲染成低分辨率 [ImageBitmap]（宽 240px，
 * 高度按当前窗口宽高比推导；主题色/宽高比变化时由 remember 重建），页面滚动/导航动画期间每帧只做
 * 一次纹理缩放绘制，而不是在软件/中低端 GPU 上每帧重新计算两次全屏径向渐变。每个光晕仍限制在自己的
 * 圆形包围盒内绘制，预渲染阶段也避免无谓的透明像素计算。
 */
internal object AmbientBackdropPolicy {
    /** 纯黑判定阈值：只有真正接近 #000000 的背景才跳过环境光。 */
    const val AMOLED_BLACK_LUMINANCE: Float = 0.002f

    const val LIGHT_PRIMARY_ALPHA: Float = 0.075f
    const val DARK_PRIMARY_ALPHA: Float = 0.125f
    const val LIGHT_TERTIARY_ALPHA: Float = 0.065f
    const val DARK_TERTIARY_ALPHA: Float = 0.10f

    const val DARK_BACKGROUND_LUMINANCE: Float = 0.5f

    /** 右上主色光晕（归一化坐标/半径因子）。 */
    const val PRIMARY_CENTER_X: Float = 0.88f
    const val PRIMARY_CENTER_Y: Float = 0.06f
    const val PRIMARY_RADIUS: Float = 0.78f

    /** 左下第三色光晕。 */
    const val TERTIARY_CENTER_X: Float = 0.05f
    const val TERTIARY_CENTER_Y: Float = 0.93f
    const val TERTIARY_RADIUS: Float = 0.72f

    /** 预渲染位图宽度（px）；高度按窗口宽高比推导并夹在 16..640。 */
    const val BITMAP_WIDTH: Int = 240
    const val BITMAP_MIN_HEIGHT: Int = 16
    const val BITMAP_MAX_HEIGHT: Int = 640

    /** 是否纯黑（AMOLED）背景：纯黑主题不绘制任何环境光。 */
    fun isPureBlackSurface(background: Color): Boolean =
        background.luminance() <= AMOLED_BLACK_LUMINANCE

    /** 是否深色背景（普通深色与 AMOLED 均为 true）。 */
    fun isDarkBackground(background: Color): Boolean =
        background.luminance() < DARK_BACKGROUND_LUMINANCE

    /** 右上主色光晕 alpha；AMOLED 纯黑返回 0（调用方据此跳过绘制）。 */
    fun primaryGlowAlpha(background: Color): Float = when {
        isPureBlackSurface(background) -> 0f
        isDarkBackground(background) -> DARK_PRIMARY_ALPHA
        else -> LIGHT_PRIMARY_ALPHA
    }

    /** 左下第三色光晕 alpha；AMOLED 纯黑返回 0。 */
    fun tertiaryGlowAlpha(background: Color): Float = when {
        isPureBlackSurface(background) -> 0f
        isDarkBackground(background) -> DARK_TERTIARY_ALPHA
        else -> LIGHT_TERTIARY_ALPHA
    }

    fun shouldDraw(background: Color): Boolean =
        primaryGlowAlpha(background) > 0f || tertiaryGlowAlpha(background) > 0f

    /** 由窗口宽高比（高/宽）推导预渲染位图高度；非法比例回退到 2:1 竖屏。 */
    fun bitmapHeightFor(aspectRatio: Float): Int {
        val aspect = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 2f
        return (BITMAP_WIDTH * aspect).roundToInt().coerceIn(BITMAP_MIN_HEIGHT, BITMAP_MAX_HEIGHT)
    }
}

/**
 * 在低分辨率位图中预渲染环境光。纯黑背景返回 null（完全不分配位图）。
 * 使用 CanvasDrawScope 以 1:1 密度绘制归一化坐标，随后拉伸到整屏时仍保持光晕形状。
 */
private fun buildAmbientBitmap(
    background: Color,
    primary: Color,
    tertiary: Color,
    aspectRatio: Float,
): ImageBitmap? {
    if (!AmbientBackdropPolicy.shouldDraw(background)) return null
    val width = AmbientBackdropPolicy.BITMAP_WIDTH
    val height = AmbientBackdropPolicy.bitmapHeightFor(aspectRatio)
    val bitmap = ImageBitmap(width = width, height = height, config = ImageBitmapConfig.Argb8888)
    val canvas = Canvas(bitmap)
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = canvas,
        size = Size(width.toFloat(), height.toFloat()),
    ) {
        drawAmbientGlows(background, primary, tertiary)
    }
    return bitmap
}

private fun DrawScope.drawAmbientGlows(
    background: Color,
    primary: Color,
    tertiary: Color,
) {
    val primaryAlpha = AmbientBackdropPolicy.primaryGlowAlpha(background)
    val tertiaryAlpha = AmbientBackdropPolicy.tertiaryGlowAlpha(background)
    if (primaryAlpha <= 0f && tertiaryAlpha <= 0f) return
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    if (primaryAlpha > 0f) {
        val cx = w * AmbientBackdropPolicy.PRIMARY_CENTER_X
        val cy = h * AmbientBackdropPolicy.PRIMARY_CENTER_Y
        val radius = w * AmbientBackdropPolicy.PRIMARY_RADIUS
        clipRect(left = cx - radius, top = cy - radius, right = cx + radius, bottom = cy + radius) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(primary.copy(alpha = primaryAlpha), primary.copy(alpha = 0f)),
                    center = Offset(cx, cy),
                    radius = radius,
                ),
            )
        }
    }
    if (tertiaryAlpha > 0f) {
        val cx = w * AmbientBackdropPolicy.TERTIARY_CENTER_X
        val cy = h * AmbientBackdropPolicy.TERTIARY_CENTER_Y
        val radius = w * AmbientBackdropPolicy.TERTIARY_RADIUS
        clipRect(left = cx - radius, top = cy - radius, right = cx + radius, bottom = cy + radius) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(tertiary.copy(alpha = tertiaryAlpha), tertiary.copy(alpha = 0f)),
                    center = Offset(cx, cy),
                    radius = radius,
                ),
            )
        }
    }
}

/**
 * 在修饰符所在节点背后绘制环境光。位图按「主题色 + 窗口宽高比」缓存，仅在主题/旋转/窗口尺寸变化时重建。
 * 必须放在 `.padding(innerPadding)` 之前，绘制区域才覆盖整屏（含状态栏/系统导航区），不会在系统栏边缘
 * 出现背景色断层；此时后续的页面内容与玻璃导航栏都叠在这层氛围光之上。
 */
@Composable
internal fun Modifier.ambientBackdrop(
    background: Color,
    primary: Color,
    tertiary: Color,
): Modifier {
    val configuration = LocalConfiguration.current
    val aspectRatio = if (configuration.screenWidthDp > 0) {
        configuration.screenHeightDp.toFloat() / configuration.screenWidthDp.toFloat()
    } else {
        2f
    }
    val bitmap = remember(background, primary, tertiary, aspectRatio) {
        buildAmbientBitmap(background, primary, tertiary, aspectRatio)
    }
    return drawBehind {
        if (bitmap == null) return@drawBehind
        val w = size.width.roundToInt()
        val h = size.height.roundToInt()
        if (w <= 0 || h <= 0) return@drawBehind
        drawImage(image = bitmap, dstSize = IntSize(w, h))
    }
}
