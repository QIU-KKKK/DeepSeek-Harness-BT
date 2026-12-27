package com.qiukkkk.btsearch.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.pow

/**
 * 阶段 45：底部悬浮导航栏「液态玻璃」材质策略（纯 JVM 可测，不依赖 Android 运行时）。
 *
 * 参考 Pixiv-Shaft 的 WitLiquidGlassTabBar：
 * - Android 12+（API 31）启用实时背景模糊（RenderEffect/BlurEffect），低版本自动回退为
 *   半透明玻璃染色 + 高光描边（不录制背景层、不调用模糊，避免旧 GPU 兼容风险）；
 * - 玻璃染色使用随主题自适应的半透明「表面色纱」：浅色偏亮、深色/AMOLED 偏暗，既能让下方内容
 *   模糊透出，又能保证未选中图标与选中标签在极端底图（纯黑/纯白/高饱和卡片）上仍可读；
 * - 选中态是嵌在玻璃里的一枚「液态透镜」：半透明 primaryContainer 渐变 + 顶部高光 + 渐变边缘描边，
 *   由带轻微回弹的弹簧驱动淡入与放大，系统关闭动画时直接跳变。
 *
 * 坐标系：除注明 px 的函数外，fraction 为导航栏内 0f（顶部）..1f（底部）的归一化位置。
 * 对比度按 WCAG 2.x 在 sRGB 上线性混合近似（与 Android Canvas 默认 alpha 合成一致）。
 */
internal object LiquidGlassNavPolicy {
    /** 背景模糊所需的最低 Android API（Android 12 / S）。 */
    const val BACKDROP_BLUR_MIN_SDK: Int = 31

    /** 玻璃背景模糊半径（dp）：深色模式略强，补偿暗色背景下更不明显的模糊边界。 */
    const val BLUR_RADIUS_DP_LIGHT: Float = 18f
    const val BLUR_RADIUS_DP_DARK: Float = 22f

    /**
     * 录制模糊层时向胶囊四周扩展的采样边距倍数。
     * 模糊核需要读取胶囊外侧的页面像素，最终绘制再裁回胶囊形状，边缘不会出现透明/发黑渗色。
     */
    const val SAMPLE_PAD_FACTOR: Float = 1.75f

    /**
     * 浅色玻璃染色（表面色）在顶部/中部/底部的 alpha。
     * 上下边缘略实、中部略清透：边缘吃得住高光描边，中部有更多模糊背景透出。
     */
    const val LIGHT_TINT_TOP: Float = 0.78f
    const val LIGHT_TINT_MID: Float = 0.76f
    const val LIGHT_TINT_BOTTOM: Float = 0.84f

    /** 深色 / AMOLED 玻璃染色在顶部/中部/底部的 alpha。 */
    const val DARK_TINT_TOP: Float = 0.74f
    const val DARK_TINT_MID: Float = 0.72f
    const val DARK_TINT_BOTTOM: Float = 0.80f

    /** 选中态「液态透镜」primaryContainer 染色在顶部/底部的 alpha。 */
    const val LIGHT_LENS_TOP: Float = 0.66f
    const val LIGHT_LENS_BOTTOM: Float = 0.84f
    const val DARK_LENS_TOP: Float = 0.72f
    const val DARK_LENS_BOTTOM: Float = 0.86f

    /** 玻璃染色三段渐变的中间停靠点。 */
    const val GRADIENT_MID_STOP: Float = 0.48f

    /** 通过 surface 背景亮度判定深色主题的阈值（AMOLED 黑色与其他深色表面均在阈值下方）。 */
    const val DARK_LUMINANCE_THRESHOLD: Float = 0.5f

    /** Android 12+ 才启用实时背景模糊；API 26–30 走静态高光玻璃回退。 */
    fun supportsBackdropBlur(sdkInt: Int): Boolean = sdkInt >= BACKDROP_BLUR_MIN_SDK

    /** 只有导航栏可见且系统支持时才录制页面图层，避免多选 / 键盘弹出时产生无谓开销。 */
    fun shouldRecordBackdrop(sdkInt: Int, navBarVisible: Boolean): Boolean =
        navBarVisible && supportsBackdropBlur(sdkInt)

    /** 模糊半径（px）；非法密度返回 0（调用方据此跳过模糊并走回退）。 */
    fun blurRadiusPx(density: Float, isDark: Boolean): Float {
        if (!density.isFinite() || density <= 0f) return 0f
        val dp = if (isDark) BLUR_RADIUS_DP_DARK else BLUR_RADIUS_DP_LIGHT
        return density * dp
    }

    /** 模糊层四周的采样边距（px）；非法半径返回 0。 */
    fun samplePaddingPx(blurRadiusPx: Float): Float {
        if (!blurRadiusPx.isFinite() || blurRadiusPx <= 0f) return 0f
        return blurRadiusPx * SAMPLE_PAD_FACTOR
    }

    /** 根据背景亮度判断是否深色主题（浅色表面近白，深色/AMOLED 表面近黑）。 */
    fun isDarkScheme(background: Color): Boolean =
        background.luminance() < DARK_LUMINANCE_THRESHOLD

    /** 玻璃主染色在垂直方向 fraction 处的 alpha（0..1）。 */
    fun glassTintAlpha(isDark: Boolean, fraction: Float): Float {
        val top = if (isDark) DARK_TINT_TOP else LIGHT_TINT_TOP
        val mid = if (isDark) DARK_TINT_MID else LIGHT_TINT_MID
        val bottom = if (isDark) DARK_TINT_BOTTOM else LIGHT_TINT_BOTTOM
        return piecewise(top, mid, bottom, fraction)
    }

    /** 选中态液态透镜在垂直方向 fraction 处的染色 alpha（0..1）。 */
    fun lensAlpha(isDark: Boolean, fraction: Float): Float {
        val top = if (isDark) DARK_LENS_TOP else LIGHT_LENS_TOP
        val bottom = if (isDark) DARK_LENS_BOTTOM else LIGHT_LENS_BOTTOM
        return lerp(top, bottom, clampFraction(fraction))
    }

    private fun piecewise(top: Float, mid: Float, bottom: Float, fraction: Float): Float {
        val t = clampFraction(fraction)
        return if (t <= GRADIENT_MID_STOP) {
            lerp(top, mid, t / GRADIENT_MID_STOP)
        } else {
            lerp(mid, bottom, (t - GRADIENT_MID_STOP) / (1f - GRADIENT_MID_STOP))
        }
    }

    private fun clampFraction(fraction: Float): Float =
        if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /** sRGB 空间 alpha 合成：foreground 以 alpha 覆盖在 background 上。 */
    fun composite(foreground: Color, background: Color, alpha: Float = foreground.alpha): Color {
        val a = if (alpha.isFinite()) alpha.coerceIn(0f, 1f) else 0f
        return Color(
            red = foreground.red * a + background.red * (1f - a),
            green = foreground.green * a + background.green * (1f - a),
            blue = foreground.blue * a + background.blue * (1f - a),
            alpha = 1f,
        )
    }

    /** 下方内容经玻璃染色后的近似颜色（用于对比度验收）。 */
    fun glassOver(
        contentColor: Color,
        surfaceColor: Color,
        isDark: Boolean,
        verticalFraction: Float,
    ): Color = composite(
        foreground = surfaceColor,
        background = contentColor,
        alpha = glassTintAlpha(isDark, verticalFraction),
    )

    /** 选中态液态透镜叠在玻璃上的近似颜色（用于对比度验收）。 */
    fun lensOver(
        glassColor: Color,
        primaryContainerColor: Color,
        isDark: Boolean,
        verticalFraction: Float,
    ): Color = composite(
        foreground = primaryContainerColor,
        background = glassColor,
        alpha = lensAlpha(isDark, verticalFraction),
    )

    /** WCAG 相对亮度。 */
    fun relativeLuminance(color: Color): Float {
        fun linearize(channel: Float): Float =
            if (channel <= 0.03928f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)
        return 0.2126f * linearize(color.red) +
            0.7152f * linearize(color.green) +
            0.0722f * linearize(color.blue)
    }

    /** WCAG 对比度（1..21）。 */
    fun contrastRatio(a: Color, b: Color): Float {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05f) / (darker + 0.05f)
    }
}
