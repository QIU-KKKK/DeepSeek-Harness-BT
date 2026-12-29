package com.qiukkkk.btsearch.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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
 * - 选中态是嵌在玻璃里的一枚「液态透镜」：surface 与 primary 混色的半透明渐变 + 顶部高光 + 渐变边缘描边，
 *   由带轻微回弹的弹簧驱动淡入与放大，系统关闭动画时直接跳变。
 *
 * 坐标系：除注明 px 的函数外，fraction 为导航栏内 0f（顶部）..1f（底部）的归一化位置。
 * 对比度按 WCAG 2.x 在 sRGB 上线性混合近似（与 Android Canvas 默认 alpha 合成一致）。
 */
internal object LiquidGlassNavPolicy {
    /** 单透镜的静息填色，透明度决定外栏下真实内容的透过量。 */
    fun restingPillColor(dark: Boolean, ultra: Boolean): Color = when {
        dark -> Color(0x2AFFFFFF)
        ultra -> Color(0x1A1A1A2E)
        else -> Color(0x281A1A2E)
    }

    fun unselectedInk(dark: Boolean): Color = if (dark) Color(0xCCFFFFFF) else Color(0xA81A1A2E)

    /** 亮黄/暗紫等极端动态强调色向主题前景校正，兼顾纯背景和静息内衬。 */
    fun selectedInk(primary: Color, surface: Color, onSurface: Color, dark: Boolean): Color {
        val pill = composite(restingPillColor(dark, ultra = false), surface)
        for (step in 0..20) {
            val candidate = lerp(primary, onSurface, step / 20f)
            if (contrastRatio(candidate, surface) >= 4.5f && contrastRatio(candidate, pill) >= 4.5f) return candidate
        }
        return onSurface
    }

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

    /**
     * 阶段 47：选中态液态透镜改为「surface ↔ primary 混色」并配 onSurface 前景，不再直接依赖
     * primaryContainer / onPrimaryContainer。原因：部分系统动态取色（本轮模拟器实测）会返回
     * 「深色 primaryContainer + 白色 onPrimaryContainer」这种反转容器色；半透明透镜叠在浅色玻璃上会
     * 把原本勉强达标的容器对比度进一步稀释到 ~3.3:1。surface 与 onSurface 始终保持极端明暗配对，
     * 在 surface 中混入少量 primary 既能保留透镜染色，又能让深/浅主题的文字对比度稳定在 AA 以上。
     */
    const val LIGHT_LENS_TINT_TOP: Float = 0.22f
    const val LIGHT_LENS_TINT_BOTTOM: Float = 0.34f
    const val DARK_LENS_TINT_TOP: Float = 0.20f
    const val DARK_LENS_TINT_BOTTOM: Float = 0.28f

    /** 透镜染色层的整体 alpha（仍保留玻璃透光与顶部柔光，但让最终色更可控）。 */
    const val LENS_TOP_ALPHA: Float = 0.84f
    const val LENS_BOTTOM_ALPHA: Float = 0.90f

    /** 玻璃染色三段渐变的中间停靠点。 */
    const val GRADIENT_MID_STOP: Float = 0.48f

    /**
     * 阶段 47：主色折射光晕随选中 Tab 在玻璃内水平移动的范围（相对胶囊宽度）。
     * 第一项时靠左 16%，最后一项时靠右 84%，中间项居中；配合弹簧动画让「选中透镜」移动时玻璃里的
     * 透镜折射光也跟随移动，而不是固定停在左侧。
     */
    const val ACCENT_GLOW_START_X: Float = 0.16f
    const val ACCENT_GLOW_END_X: Float = 0.84f
    const val ACCENT_GLOW_RADIUS_FACTOR: Float = 0.72f

    /** 通过 surface 背景亮度判定深色主题的阈值（AMOLED 黑色与其他深色表面均在阈值下方）。 */
    const val DARK_LUMINANCE_THRESHOLD: Float = 0.5f

    /** Android 12+ 才启用实时背景模糊；API 26–30 走静态高光玻璃回退。 */
    fun supportsBackdropBlur(sdkInt: Int): Boolean = sdkInt >= BACKDROP_BLUR_MIN_SDK

    /**
     * 只有底部导航栏可见且系统支持时才录制整页导航图层（供导航栏自身模糊）；
     * 页面内浮层（回顶/新结果胶囊、批量操作岛）使用 SearchScreen 自己录制的「仅主内容」层，
     * 避免浮层被包含在它所引用的图层里形成 RenderNode 自引用循环。
     */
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

    /**
     * 选中 Tab 在整条导航栏中的归一化位置（0 = 最左，1 = 最右，中间项均分）。
     * 只有 1 个 Tab 时固定在中心 0.5；越界下标夹到两端；非法 tabCount（≤0）返回中心。
     */
    fun selectedTabFraction(index: Int, tabCount: Int): Float {
        if (tabCount <= 1) return 0.5f
        val safeIndex = index.coerceIn(0, tabCount - 1)
        return safeIndex.toFloat() / (tabCount - 1).toFloat()
    }

    /** 主色光晕中心 x（0..1 的胶囊宽度比例），随选中进度从 0.16 平滑移到 0.84。 */
    fun accentGlowCenterX(progress: Float): Float =
        lerp(ACCENT_GLOW_START_X, ACCENT_GLOW_END_X, clampFraction(progress))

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

    /** 选中态液态透镜在垂直方向 fraction 处混入 primary 的比例（0..1）。 */
    fun lensTintFraction(isDark: Boolean, fraction: Float): Float {
        val top = if (isDark) DARK_LENS_TINT_TOP else LIGHT_LENS_TINT_TOP
        val bottom = if (isDark) DARK_LENS_TINT_BOTTOM else LIGHT_LENS_TINT_BOTTOM
        return lerp(top, bottom, clampFraction(fraction))
    }

    /** 选中态液态透镜在垂直方向 fraction 处的染色层 alpha（0..1）。 */
    fun lensAlpha(isDark: Boolean, fraction: Float): Float {
        val top = LENS_TOP_ALPHA
        val bottom = LENS_BOTTOM_ALPHA
        return lerp(top, bottom, clampFraction(fraction))
    }

    /** 透镜基础色：surface 与 primary 按 theme/fraction 混色（本身不透明，叠加时再用 lensAlpha）。 */
    fun lensBaseColor(
        surfaceColor: Color,
        primaryColor: Color,
        isDark: Boolean,
        verticalFraction: Float,
    ): Color = lerp(surfaceColor, primaryColor, lensTintFraction(isDark, verticalFraction))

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

    /**
     * 选中态液态透镜叠在玻璃上的近似颜色（用于对比度验收）。
     * 前景应使用与 surfaceColor 成对的 onSurface（浅色主题深字、深色/AMOLED 浅字）。
     */
    fun lensOver(
        glassColor: Color,
        surfaceColor: Color,
        primaryColor: Color,
        isDark: Boolean,
        verticalFraction: Float,
    ): Color = composite(
        foreground = lensBaseColor(surfaceColor, primaryColor, isDark, verticalFraction),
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
