@file:OptIn(androidx.compose.ui.graphics.ExperimentalGraphicsApi::class)

package com.qiukkkk.btsearch.ui.screens

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint

/** 无中心填充的外阴影。缓存低密度位图，滚动、按压、切换均复用，避免 elevation 的硬边。 */
internal fun Modifier.glassTabShadow(dark: Boolean): Modifier = drawWithCache {
    val sigma = if (dark) 13.5f else 14f
    val rasterDensity = min(1.5f, density)
    val ratio = rasterDensity / density
    val radius = size.height * ratio * 0.5f
    val margin = ceil(48f * rasterDensity).toInt()
    val w = ceil(size.width * ratio).toInt()
    val h = ceil(size.height * ratio).toInt()
    val image = Bitmap.createBitmap(w + 2 * margin, h + 2 * margin, Bitmap.Config.ARGB_8888)
    val pen = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0x38000000 else 0x10000000
        val blur = (sigma * rasterDensity - 0.5f) / 0.57735f
        maskFilter = BlurMaskFilter(max(0.5f, blur), BlurMaskFilter.Blur.NORMAL)
    }
    AndroidCanvas(image).apply {
        translate(margin.toFloat(), margin.toFloat())
        val dy = 5.5f * rasterDensity
        drawRoundRect(0f, dy, w.toFloat(), h + dy, radius, radius, pen)
        pen.maskFilter = null
        pen.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, pen)
    }
    val original = image.asImageBitmap()
    val pad = (margin / ratio).roundToInt()
    val target = IntSize(size.width.roundToInt() + 2 * pad, size.height.roundToInt() + 2 * pad)
    onDrawBehind {
        drawImage(original, dstOffset = IntOffset(-pad, -pad), dstSize = target)
    }
}

/**
 * 只调整托盘取景源中图标和文字下面的局部对比度。两组椭圆在边缘消失，
 * 不改变水滴的清晰前景、外轮廓的高光、或有色内容本身。
 */
private fun DrawScope.softenUnderTabs(
    width: Float,
    height: Float,
    px: Float,
    count: Int,
    mask: Brush,
) {
    if (count <= 0) return
    val inset = min((GlassTabRail.INSET_DP * px).roundToInt().toFloat(), width * 0.25f)
    val step = (width - 2f * inset) / count
    val iconY = 20f * px
    val labelY = (height + 14f * px) / 2f
    for (i in 0 until count) {
        val cx = inset + step * (i + 0.5f)
        fun shade(y: Float, rx: Float, ry: Float) {
            if (rx <= 0f || ry <= 0f) return
            translate(cx, y) {
                scale(rx, ry, Offset.Zero) {
                    drawCircle(mask, radius = 1f, center = Offset.Zero)
                }
            }
        }
        shade(iconY, min(step * 0.47f, px * 30f), min(iconY, height * 0.44f))
        shade(labelY, step * 0.50f, height - labelY)
    }
}

/** 只录制外栏自身。放大镜引用本层，反向引用会产生循环 RenderNode。 */
@Composable
internal fun Modifier.glassTabPlate(
    plateLayer: GraphicsLayer,
    backdrop: GraphicsLayer,
    barOrigin: State<Offset>,
    contentOrigin: State<Offset>,
    optics: GlassTabOptics?,
    dark: Boolean,
    tabCount: Int,
): Modifier {
    val sampling = rememberGraphicsLayer()
    val metrics = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val density = metrics.density
    val ground = MaterialTheme.colorScheme.background
    val mask = remember(ground) {
        Brush.radialGradient(
            0f to ground.copy(alpha = 0.91f),
            0.48f to ground.copy(alpha = 0.87f),
            0.71f to ground.copy(alpha = 0.70f),
            0.90f to ground.copy(alpha = 0.13f),
            1f to ground.copy(alpha = 0f),
            center = Offset.Zero,
            radius = 1f,
        )
    }
    val blur = remember(density) {
        val r = density * 4.5f
        if (LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)) BlurEffect(r, r, TileMode.Clamp) else null
    }
    return drawWithContent {
        if (size.minDimension < 1f) return@drawWithContent
        val origin = barOrigin.value - contentOrigin.value
        val hardware = drawContext.canvas.nativeCanvas.isHardwareAccelerated
        val refract = if (hardware) optics?.plate(size, density) else null
        val blurBackdrop = hardware && blur != null && refract == null
        val margin = if (blurBackdrop) ceil(12f * density).toInt() else 0
        val sourceSize = IntSize(size.width.roundToInt() + margin * 2, size.height.roundToInt() + margin * 2)
        if (refract != null || blurBackdrop) {
            val panel = size
            sampling.renderEffect = refract ?: blur
            sampling.record(metrics, direction, sourceSize) {
                translate(margin - origin.x, margin - origin.y) { drawLayer(backdrop) }
                translate(margin.toFloat(), margin.toFloat()) {
                    softenUnderTabs(panel.width, panel.height, metrics.density, tabCount, mask)
                }
            }
        }
        plateLayer.record(metrics, direction, IntSize(size.width.roundToInt(), size.height.roundToInt())) {
            if (refract != null) {
                drawLayer(sampling)
            } else {
                val outline = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(size.height * 0.5f))) }
                clipPath(outline) {
                    if (blurBackdrop) translate(-margin.toFloat(), -margin.toFloat()) { drawLayer(sampling) }
                    drawStandardPlate(dark, blurBackdrop)
                }
            }
        }
        drawLayer(plateLayer)
    }
}

private fun DrawScope.drawStandardPlate(dark: Boolean, blurred: Boolean) {
    val round = CornerRadius(size.height / 2f)
    val wash = when {
        dark && blurred -> Color(0x7621232B)
        blurred -> Color(0x7CF7F8FC)
        dark -> Color(0xED21232B)
        else -> Color(0xEBF8F9FC)
    }
    drawRoundRect(wash, cornerRadius = round)
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = if (dark) 0.55f else 1f),
        0.26f to Color.White.copy(alpha = if (dark) 0.22f else 0.48f),
        0.50f to Color.White.copy(alpha = 0.10f),
        0.74f to Color.White.copy(alpha = if (dark) 0.19f else 0.44f),
        1f to Color.White.copy(alpha = if (dark) 0.44f else 0.95f),
    )
    val stroke = max(1f, density * if (dark) 0.95f else 0.65f)
    drawRoundRect(rim, Offset(stroke / 2f, stroke / 2f), Size(size.width - stroke, size.height - stroke),
        cornerRadius = round, style = Stroke(stroke))
}

private fun DrawScope.restingPill(rect: Rect, dark: Boolean, ultra: Boolean, weight: Float) {
    if (weight < 0.004f) return
    val fill = LiquidGlassNavPolicy.restingPillColor(dark, ultra)
    val corner = CornerRadius(rect.height * 0.5f)
    drawRoundRect(fill, rect.topLeft, rect.size, corner, alpha = weight)
    val veil = Brush.verticalGradient(
        0f to Color.White.copy(alpha = if (dark) 0.118f else 0.157f),
        0.34f to Color.White.copy(alpha = if (dark) 0.024f else 0.031f),
        0.72f to Color.White.copy(alpha = 0f),
        1f to Color.White.copy(alpha = if (dark) 0.063f else 0.102f),
        startY = rect.top,
        endY = rect.bottom,
    )
    drawRoundRect(veil, rect.topLeft, rect.size, corner, alpha = weight)
    drawGlassEdge(rect, dark, weight, raised = false)
}

private fun DrawScope.drawGlassEdge(rect: Rect, dark: Boolean, alpha: Float, raised: Boolean) {
    if (alpha < 0.005f) return
    val light = if (raised) {
        if (dark) 0.53f else 0.72f
    } else if (dark) 0.40f else 0.85f
    val rim = Brush.linearGradient(
        0f to Color.White.copy(alpha = light),
        0.32f to Color.White.copy(alpha = light * 0.30f),
        0.68f to Color.White.copy(alpha = light * 0.26f),
        1f to Color.White.copy(alpha = light * 0.88f),
        start = rect.topLeft,
        end = Offset(rect.left + rect.width * 0.45f, rect.bottom),
    )
    val stroke = max(1f, density * if (raised) 0.95f else 1.05f)
    val inset = rect.deflate(stroke * 0.5f)
    val radius = CornerRadius(inset.height / 2f)
    if (raised) {
        val inside = inset.deflate(1.5f * density)
        drawRoundRect(Color.White.copy(alpha = if (dark) 0.09f else 0.21f), inside.topLeft, inside.size,
            CornerRadius(inside.height / 2f), alpha = alpha, style = Stroke(2.2f * density))
        drawRoundRect(if (dark) Color(0x30EAF2FF) else Color(0x241A1A2E), inset.topLeft, inset.size,
            radius, alpha = alpha, style = Stroke(stroke))
    }
    drawRoundRect(rim, inset.topLeft, inset.size, radius, alpha = alpha, style = Stroke(stroke))
}

/** 外部字形裁掉镜内部分，镜内只画一份放大后的前景，防止重影。 */
@Composable
internal fun Modifier.glassTabLoupe(
    controller: GlassTabController,
    plateLayer: GraphicsLayer,
    backdrop: GraphicsLayer,
    barOrigin: State<Offset>,
    contentOrigin: State<Offset>,
    optics: GlassTabOptics?,
    dark: Boolean,
    accent: Color,
    masking: Boolean,
): Modifier {
    val metrics = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val glyphs = rememberGraphicsLayer()
    val inactiveGlyphs = rememberGraphicsLayer()
    val coloredGlyphs = rememberGraphicsLayer()
    val scene = rememberGraphicsLayer()
    val outline = remember { Path() }
    val accentFilter = remember(accent) { ColorFilter.tint(accent) }
    val inactiveFilter = remember(dark) { ColorFilter.tint(LiquidGlassNavPolicy.unselectedInk(dark)) }
    return drawWithContent {
        val pose = controller.pose
        if (pose == null || size.minDimension < 1f) {
            drawContent()
            return@drawWithContent
        }
        val mid = Offset(pose.cx, size.height / 2f)
        val rect = Rect(mid.x - pose.width / 2f, mid.y - pose.height / 2f,
            mid.x + pose.width / 2f, mid.y + pose.height / 2f)
        val hardware = drawContext.canvas.nativeCanvas.isHardwareAccelerated
        val ultra = hardware && optics?.plate(size, density) != null
        // 以同一轮组合的遮罩标记分流，避免收尾帧直接画出白字。
        if (!masking) {
            restingPill(rect, dark, ultra, 1f)
            drawContent()
            return@drawWithContent
        }

        // 图层回放会复用 CanvasDrawScope，嵌套录制时不能把该可变对象本身设为 density。
        // 明确传入组合时的密度和方向，并把子节点绘制重定向到字形层。
        val bounds = IntSize(size.width.roundToInt(), size.height.roundToInt())
        glyphs.record(metrics, direction, bounds) {
            this@drawWithContent.draw(metrics, direction, drawContext.canvas, size, glyphs) {
                this@drawWithContent.drawContent()
            }
        }
        // 同一份不透明字形，镜外和镜内分别着色。先放大再栅格化，保留细笔画和目标色的原始透明度。
        inactiveGlyphs.colorFilter = inactiveFilter
        inactiveGlyphs.record(metrics, direction, bounds) { drawLayer(glyphs) }
        coloredGlyphs.colorFilter = accentFilter
        coloredGlyphs.record(metrics, direction, bounds) {
            scale(pose.zoom, pose.zoom, mid) { drawLayer(glyphs) }
        }
        outline.reset()
        outline.addRoundRect(RoundRect(rect, CornerRadius(rect.height / 2f)))
        clipPath(outline, ClipOp.Difference) { drawLayer(inactiveGlyphs) }

        // 固定水滴取景窗大小，仅移动原点。整屏不附加渲染特效。
        val rail = controller.motion!!.rail
        fun bucket(pixels: Float): Int = (ceil(pixels / 64f).toInt() * 64).coerceIn(64, 2048)
        val patch = IntSize(
            bucket(rail.raisedWidth * 1.26f + density * 28f),
            bucket(rail.raisedHeight * 1.15f + density * 28f),
        )
        val crop = Offset((mid.x - patch.width / 2f).roundToInt().toFloat(),
            (mid.y - patch.height / 2f).roundToInt().toFloat())
        val origin = barOrigin.value - contentOrigin.value
        val effect = if (ultra && pose.width + 4f <= patch.width && pose.height + 4f <= patch.height) {
            // 画面边界可能落在水滴内（窄屏、触及边缘或底栏滑动）；采样钳制到有效内容。
            val area = Rect(0f, 0f, patch.width.toFloat(), patch.height.toFloat())
            val content = Rect(-crop - origin, Size(backdrop.size.width.toFloat(), backdrop.size.height.toFloat()))
            val bounds = area.intersect(content).takeIf { it.width > 2f && it.height > 2f } ?: area
            optics?.loupe(size, density, mid - crop, pose, bounds.deflate(1f))
        } else null
        if (effect != null) {
            scene.renderEffect = effect
            scene.record(metrics, direction, patch) {
                translate(-crop.x, -crop.y) {
                    translate(-origin.x, -origin.y) { drawLayer(backdrop) }
                    drawLayer(plateLayer)
                    restingPill(rect, dark, ultra, pose.restingWeight)
                    drawLayer(coloredGlyphs)
                }
            }
            translate(crop.x, crop.y) { drawLayer(scene) }
        } else {
            clipPath(outline) {
                val live = hardware && LiquidGlassNavPolicy.supportsBackdropBlur(Build.VERSION.SDK_INT)
                if (live) translate(-origin.x, -origin.y) { drawLayer(backdrop) }
                val recess = size.height * 0.06f * pose.glass
                scale(1f - 2f * recess / size.width, 1f - 2f * recess / size.height, center) { drawLayer(plateLayer) }
                val film = when {
                    live && dark -> Color(0x0AFFFFFF)
                    live -> Color(0x26FFFFFF)
                    dark -> Color(0x96282B33)
                    else -> Color(0xAFFFFFFF)
                }
                drawRect(film, rect.topLeft, rect.size, alpha = pose.glass)
                restingPill(rect, dark, false, pose.restingWeight)
                drawLayer(coloredGlyphs)
            }
            drawGlassEdge(rect, dark, pose.glass, raised = true)
        }
    }
}
