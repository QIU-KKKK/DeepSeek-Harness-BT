@file:OptIn(androidx.compose.ui.graphics.ExperimentalGraphicsApi::class)

package com.qiukkkk.btsearch.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.ui.theme.LocalPanelGradient
import com.qiukkkk.btsearch.ui.theme.panelSurface
import kotlin.math.min

/**
 * 阶段 48：供页面内浮层共用的玻璃背景状态。
 *
 * [layer] 是 [SearchScreen] 录制的「仅主内容」层（欢迎页 / 结果列表 / 筛选条），[contentOrigin] 是该层
 * 左上角在窗口中的坐标。浮层通过 `positionInRoot()` 与它相减，就能把「自己下方的那块页面内容」重放到
 * 模糊层里。浮层自身位于该录制层之外的兄弟节点：绝不能引用包含浮层自己的整页导航图层，否则会形成
 * RenderNode 自引用循环（阶段 48 首版曾导致 RenderThread 栈溢出 SIGSEGV）。
 */
internal class GlassBackdropState(
    val layer: GraphicsLayer,
    val contentOrigin: State<Offset>,
)

/** 没有 [BtSearchApp] 包裹（预览/单测）时为 null，浮层自动退化为静态玻璃。 */
internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdropState?> { null }

/**
 * 阶段 48：通用液态玻璃浮层容器（批量操作岛 / 回顶圆钮 / 新结果胶囊）。
 *
 * - 与底部玻璃导航栏同一套材质语言：surface 染色（浅 .78/.76/.84、深 .74/.72/.80）、主色/第三色
 *   折射光晕、斜向扫光、白→主色→outline 渐变描边、顶部高光发丝线；
 * - Android 12+ 且有 [LocalGlassBackdrop] 时，在自身尺寸 + 1.75× 模糊半径采样边距的独立图层中裁剪取景
 *   并应用 [BlurEffect]，呈现下方卡片/文字被实时模糊的玻璃效果；
 * - Android 8–11 或没有录制层时不录制、不模糊，仅绘制半透明染色/光晕/描边（静态玻璃回退）；
 * - 背景绘制放在独立的 `matchParentSize().graphicsLayer().drawBehind` 子层中，内容（文字/图标/点击态）
 *   的变化不会触发背景模糊层重新录制；
 * - 容器不改变内容的测量与既有语义：高度上报、48dp 触控、IconButton 的 contentDescription 全部保留。
 */
@Composable
internal fun GlassFloatingContainer(
    modifier: Modifier = Modifier,
    shape: Shape,
    cornerRadius: Dp,
    elevation: Dp = 14.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val backdrop = LocalGlassBackdrop.current
    val isDark = LiquidGlassNavPolicy.isDarkScheme(scheme.background)
    val blurEnabled = backdrop != null && LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)
    val blurRadiusPx = LiquidGlassNavPolicy.blurRadiusPx(density.density, isDark)
    val samplePadPx = LiquidGlassNavPolicy.samplePaddingPx(blurRadiusPx)
    val blurEffect: RenderEffect? = remember(blurEnabled, blurRadiusPx) {
        if (blurEnabled && blurRadiusPx > 0f) {
            BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)
        } else {
            null
        }
    }
    val blurLayer = rememberGraphicsLayer()
    val originInRoot = remember { mutableStateOf(Offset.Zero) }

    val gradientEnabled = LocalPanelGradient.current
    val tint = scheme.panelSurface()
    val tintTop = tint.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, 0f))
    val tintMid = tint.copy(
        alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, LiquidGlassNavPolicy.GRADIENT_MID_STOP),
    )
    val tintBottom = tint.copy(alpha = LiquidGlassNavPolicy.glassTintAlpha(isDark, 1f))
    val accentGlow = scheme.primary.copy(alpha = if (isDark) 0.20f else 0.10f)
    val secondaryGlow = scheme.tertiary.copy(alpha = if (isDark) 0.12f else 0.07f)
    val sheenColor = Color.White.copy(alpha = if (isDark) 0.14f else 0.30f)
    val sheenFade = sheenColor.copy(alpha = 0f)
    val rimTop = Color.White.copy(alpha = if (isDark) 0.55f else 0.88f)
    val rimMid = Color.White.copy(alpha = if (isDark) 0.10f else 0.26f)
    val rimAccent = scheme.primary.copy(alpha = if (isDark) 0.40f else 0.20f)
    val rimBottom = if (isDark) {
        Color.White.copy(alpha = 0.24f)
    } else {
        scheme.outline.copy(alpha = 0.38f)
    }
    val specularLine = Color.White.copy(alpha = if (isDark) 0.28f else 0.52f)
    val cornerPx = with(density) { cornerRadius.toPx() }

    Box(
        modifier = modifier
            .onGloballyPositioned { originInRoot.value = it.positionInRoot() }
            .shadow(
                elevation = elevation,
                shape = shape,
                clip = false,
                ambientColor = scheme.primary.copy(alpha = 0.36f),
                spotColor = Color.Black.copy(alpha = 0.42f),
            )
            .clip(shape),
    ) {
        // 玻璃背板独立成层：内容变化/点击涟漪只影响子层，不触发背景模糊重录。
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer()
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@drawBehind
                    // 1) 实时背景模糊（Android 12+ 且内容层已录制）；旧系统/无录制层直接跳过。
                    if (blurEffect != null && samplePadPx > 0f && backdrop != null) {
                        val pad = samplePadPx
                        val origin = originInRoot.value - backdrop.contentOrigin.value
                        val layerSize = IntSize(
                            width = (w + pad * 2f).toInt().coerceAtLeast(1),
                            height = (h + pad * 2f).toInt().coerceAtLeast(1),
                        )
                        blurLayer.renderEffect = blurEffect
                        blurLayer.record(size = layerSize) {
                            translate(left = pad - origin.x, top = pad - origin.y) {
                                drawLayer(backdrop.layer)
                            }
                        }
                        translate(left = -pad, top = -pad) {
                            drawLayer(blurLayer)
                        }
                    }
                    // 只切换表面绘制。先完成模糊采样，再给关闭渐变的面板绘制单色底和细边。
                    if (!gradientEnabled) {
                        drawRect(color = tintMid)
                        val stroke = 1.dp.toPx()
                        drawRoundRect(
                            color = scheme.primary.copy(alpha = 0.22f),
                            topLeft = Offset(stroke / 2f, stroke / 2f),
                            size = Size((w - stroke).coerceAtLeast(0f), (h - stroke).coerceAtLeast(0f)),
                            cornerRadius = CornerRadius(min(cornerPx, (h - stroke) / 2f).coerceAtLeast(0f)),
                            style = Stroke(stroke),
                        )
                        return@drawBehind
                    }
                    // 2) 半透明 surface 染色（低版本静态玻璃回退底）。
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to tintTop,
                            LiquidGlassNavPolicy.GRADIENT_MID_STOP to tintMid,
                            1f to tintBottom,
                            startY = 0f,
                            endY = h,
                        ),
                    )
                    // 3) 主色/第三色折射光晕：让透明玻璃在纯色页面背景上也有层次。
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accentGlow, scheme.primary.copy(alpha = 0f)),
                            center = Offset(w * 0.18f, 0f),
                            radius = w * 0.80f,
                        ),
                    )
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(secondaryGlow, scheme.tertiary.copy(alpha = 0f)),
                            center = Offset(w * 0.94f, h),
                            radius = w * 0.62f,
                        ),
                    )
                    // 4) 斜向镜面扫光（同 RGB 透明渐隐，避免深色模式中途发灰）。
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                sheenColor,
                                sheenFade,
                                sheenColor.copy(alpha = sheenColor.alpha * 0.35f),
                                sheenFade,
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(w * 0.92f, h),
                        ),
                    )
                    // 5) 渐变描边（亮白 → 主色色散 → 主题 outline 收边），内缩半描边避免被裁剪。
                    val stroke = 1.dp.toPx()
                    val inset = stroke / 2f
                    val radius = CornerRadius(min(cornerPx, (h - stroke) / 2f).coerceAtLeast(0f))
                    drawRoundRect(
                        brush = Brush.linearGradient(
                            colors = listOf(rimTop, rimMid, rimAccent, rimBottom),
                            start = Offset(0f, 0f),
                            end = Offset(w, h),
                        ),
                        topLeft = Offset(inset, inset),
                        size = Size((w - stroke).coerceAtLeast(0f), (h - stroke).coerceAtLeast(0f)),
                        cornerRadius = radius,
                        style = Stroke(stroke),
                    )
                    // 6) 顶部高光发丝：仅宽胶囊/岛体绘制，小圆钮跳过避免线条越过圆角。
                    if (w > h * 1.2f) {
                        drawLine(
                            color = specularLine,
                            start = Offset(h * 0.45f, 1.2.dp.toPx()),
                            end = Offset(w - h * 0.45f, 1.2.dp.toPx()),
                            strokeWidth = 0.8.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                },
        )
        // 保持与 Material Surface 一致的默认内容色：批量岛里的 IconButton 在深色主题下使用浅色图标。
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface) {
            content()
        }
    }
}
