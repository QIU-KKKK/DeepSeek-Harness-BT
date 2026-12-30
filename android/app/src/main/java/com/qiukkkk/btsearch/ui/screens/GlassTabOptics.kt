package com.qiukkkk.btsearch.ui.screens

import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import android.graphics.RenderEffect as PlatformEffect

/**
 * 两个独立的光学面。外栏只取页面背景，移动的放大镜再取页面、玻璃外栏及放大的图标。
 * RuntimeShader 的类型隔离在 API 33 类中，编译失败的设备直接回到普通模糊玻璃。
 */
internal fun glassFrostRadius(enabled: Boolean, percent: Int): Float =
    if (enabled) percent.coerceIn(1, 100) * 9f / 100f else 0f

internal interface GlassTabOptics {
    fun plate(size: Size, density: Float): RenderEffect?
    fun loupe(size: Size, density: Float, sampleCenter: Offset, pose: GlassTabPose, bounds: Rect): RenderEffect?

    companion object {
        fun create(dark: Boolean, frostRadius: () -> Float): GlassTabOptics? =
            if (Build.VERSION.SDK_INT >= 33) RefractiveTabOptics(dark, frostRadius) else null
    }
}

@RequiresApi(33)
private class RefractiveTabOptics(dark: Boolean, private val frostRadius: () -> Float) : GlassTabOptics {
    private val night = if (dark) 1f else 0f
    private val body = Program(PLATE)
    private val lens = Program(LOUPE)
    private var cachedSize = Size.Zero
    private var cachedDensity = 0f
    private var cachedFrostDp = -1f
    private var bodyEffect: RenderEffect? = null

    override fun plate(size: Size, density: Float): RenderEffect? {
        val frostDp = frostRadius()
        if (size != cachedSize || density != cachedDensity || frostDp != cachedFrostDp) {
            cachedSize = size
            cachedDensity = density
            cachedFrostDp = frostDp
            // 只柔化外栏采到的页面，避免正文穿过透明按钮与标签重叠。描边、折射和字形仍保持清晰。
            bodyEffect = body.effect(blurPx = frostDp * density) {
                setFloatUniform("panel", size.width * 0.5f, size.height * 0.5f, density, night)
            }
        }
        return bodyEffect
    }

    override fun loupe(size: Size, density: Float, sampleCenter: Offset, pose: GlassTabPose, bounds: Rect) = lens.effect {
        setFloatUniform("window", sampleCenter.x, sampleCenter.y, pose.width / 2f, pose.height / 2f)
        setFloatUniform("plate", sampleCenter.x - pose.cx, size.width / 2f, size.height / 2f)
        setFloatUniform("motion", density, night, pose.glass, pose.velocityStretch.coerceIn(0f, 1.20f))
        setFloatUniform("visible", bounds.left, bounds.top, bounds.right, bounds.bottom)
    }

    private class Program(private val code: String) {
        private var program: RuntimeShader? = null
        private var disabled = false
        fun effect(blurPx: Float = 0f, configure: RuntimeShader.() -> Unit): RenderEffect? {
            if (disabled) return null
            return try {
                val shader = program ?: RuntimeShader(COMMON + code).also { program = it }
                shader.configure()
                val glass = PlatformEffect.createRuntimeShaderEffect(shader, "image")
                val effect = if (blurPx > 0f) {
                    val backdrop = PlatformEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                    PlatformEffect.createChainEffect(glass, backdrop)
                } else glass
                effect.asComposeRenderEffect()
            } catch (failure: RuntimeException) {
                disabled = true
                Log.w("GlassTab", "实时折射不可用，已回退到玻璃描边", failure)
                null
            }
        }
    }

    companion object {
        // 胶囊中轴上最近的点同时给出端帽与直边的法线。两个光学面共享取色与带宽分级。
        private const val COMMON = """
            uniform shader image;

            float2 radial(float2 v, float2 halfBox) {
                float2 core = halfBox - min(halfBox.x, halfBox.y);
                return v - clamp(v, -core, core);
            }

            float brightness(float3 rgb) {
                return dot(rgb, float3(0.2126, 0.7152, 0.0722));
            }

            float3 readGlass(float2 xy, float ground, float4 bounds) {
                float2 uv = clamp(xy, bounds.xy, bounds.zw);
                half4 pixel = image.eval(uv);
                return float3(pixel.rgb) + ground * (1.0 - float(pixel.a));
            }

            // 通道偏移很小时保留原图。斜面先分离红蓝，最陡处再混合两个半程采样点。
            float3 spectrum(float2 uv, float2 split, float2 levels, float ground, float4 bounds) {
                float3 base = readGlass(uv, ground, bounds);
                float span2 = dot(split, split);
                if (span2 <= levels.x * levels.x) return base;
                float3 primary = float3(readGlass(uv - split, ground, bounds).r, base.g,
                                        readGlass(uv + split, ground, bounds).b);
                if (span2 <= levels.y * levels.y) return primary;
                float3 warm = readGlass(uv - 0.5 * split, ground, bounds);
                float3 cool = readGlass(uv + 0.5 * split, ground, bounds);
                return mix(primary, float3(warm.r, 0.5 * (warm.g + cool.g), cool.b), 0.5);
            }

            float lineAt(float location, float center, float width) {
                return 1.0 - smoothstep(0.0, width, abs(location - center));
            }
        """

        // 外栏是非交互的常规玻璃面。触摸只驱动水滴，外栏的位移、放大由父图层处理。
        private const val PLATE = """
            uniform float4 panel;

            float3 reflection(float2 n, float depth, float night) {
                if (depth >= (night > 0.5 ? 6.8 : 0.90)) return float3(0.0);
                float facing = dot(n, normalize(float2(-0.74, -0.67)));
                float lobe = pow(abs(facing), 2.8);
                float arc = abs(n.y);
                float glint = lineAt(depth, 0.28 + 0.14 * night, 0.55 + 0.30 * night);
                glint *= 0.22 + 0.14 * arc + 0.46 * lobe - night * (0.08 + 0.02 * lobe);
                if (night > 0.5) {
                    float spread = 0.055 * (1.0 + arc) + lobe * (facing > 0.0 ? 0.20 : 0.12);
                    glint += spread * smoothstep(0.25, 1.4, depth) * exp(-1.10 * depth);
                    glint *= 0.52;
                }
                float3 hue = n.y < 0.0 ? float3(0.08, 0.01, -0.08) : float3(-0.10, 0.03, 0.12);
                return glint * (1.0 + hue * min(0.10, 0.22 * abs(n.x * n.y)));
            }

            half4 main(float2 xy) {
                float2 offset = xy - panel.xy;
                float2 axis = radial(offset, panel.xy);
                float r = length(axis);
                float radius = min(panel.x, panel.y);
                float aa = clamp(0.5 + (radius - r) / 1.35, 0.0, 1.0);
                if (aa == 0.0) return half4(0.0);
                float dp = max(0.5, panel.z);
                float dark = panel.w;
                float inset = max(0.0, (radius - r) / dp);
                float circle = 1.0 - smoothstep(1.05, 1.85, max(panel.x, panel.y) / max(radius, 1.0));
                float thickness = clamp(radius * (0.51 + 0.16 * circle) / dp, 4.0, 22.0);
                float2 n = axis / max(r, 0.001);
                float u = min(inset / thickness, 1.0);
                float edge = 1.0 - sqrt(u * (2.0 - u));
                float2 travel = n * (-2.38 * thickness * dp * edge);
                travel -= offset * (0.048 * circle * (1.0 - 0.45 * edge));
                float3 c = spectrum(xy + travel, travel * (0.095 * edge), float2(0.25, 1.35 * dp),
                                    mix(0.94, 0.03, dark), float4(0.0, 0.0, 2.0 * panel.xy));
                float b = brightness(c);
                c = mix(float3(b), c, mix(1.24, 1.18, dark));
                if (dark > 0.5) {
                    c *= 0.92 - 0.26 * smoothstep(0.18, 0.84, b);
                    c += 0.058 - 0.046 * smoothstep(0.10, 0.60, b);
                } else {
                    c = mix(c, float3(1.0), 0.11 - 0.09 * smoothstep(0.12, 0.82, b));
                    c += 0.024 - 0.014 * smoothstep(0.50, 0.92, b);
                }
                c += reflection(n, inset, dark);
                return half4(half3(aa * clamp(c, 0.0, 1.0)), half(aa));
            }
        """

        // 水滴有两条不同的轮廓。折射后的背板边缘用于明暗，未折射的直边交点决定谱带位置。
        private const val LOUPE = """
            uniform float4 window;
            uniform float3 plate;
            uniform float4 motion;
            uniform float4 visible;

            float3 rimLight(float3 c, float2 n, float z, float junction, float y) {
                float night = motion.y;
                float strength = motion.z;
                float arc = smoothstep(0.46, 0.86, abs(n.y));
                float sun = abs(dot(n, float2(-0.56, -0.82849)));
                float intensity = (0.30 + 0.34 * sun * sun * sun) * (1.0 - 0.25 * junction);
                intensity *= mix(0.22 - night * 0.18, 1.0, arc);
                intensity *= lineAt(z, 0.42 + 0.14 * junction, 0.95 + 0.60 * junction);
                intensity += arc * 0.09 * exp(-0.42 * z) * smoothstep(0.35, 1.8, z);
                float3 pearl = n.y < 0.0 ? float3(0.76,1.18,0.88) : float3(0.76,1.14,1.18);
                float3 glow = mix(float3(0.99,0.995,1.0), pearl, 0.82 * junction);
                glow *= intensity * (0.92 - 0.20 * night) * (1.0 - (0.25 + 0.30 * junction) * y);

                float green = (z - 1.30) / 1.05;
                float amber = (z - 2.45) / 0.95;
                float3 caustic = float3(0.036,0.078,0.044) * (exp(-green*green) * (1.0 - 0.70 * y));
                caustic += float3(0.056,0.032,0.016) * (exp(-amber*amber) * (1.0 - 0.80 * y));
                glow += caustic * junction * (0.45 + 0.55 * night);

                float hair = max(0.06 * (1.0 - night), 0.14 * smoothstep(0.55,0.94,y));
                hair = max(hair, 0.72 * (1.0 - arc) * night * (1.0 - smoothstep(0.20,0.55,y)));
                return c + strength * (glow - c * hair * lineAt(z, 0.0, 1.05));
            }

            half4 main(float2 uv) {
                float dp = max(0.5, motion.x);
                float dark = motion.y;
                float t = motion.z;
                float v = motion.w;
                float2 pos = uv - window.xy;
                float2 axis = radial(pos, window.zw);
                float r = length(axis);
                float inset = (window.w - r) / dp;
                if (inset < -10.5) return half4(0.0);
                float solid = clamp(0.5 + inset * dp * 0.8, 0.0, 1.0);
                float shade = 0.0;
                if (solid < 1.0) {
                    float2 shadow = radial(pos - float2(0.0, 1.5 * dp), window.zw);
                    float h = max((length(shadow) - window.w) / dp, 0.0);
                    shade = t * (0.13 + 0.11 * dark) * exp(-h/3.0) * lineAt(h, 0.0, 8.5);
                    if (solid == 0.0) return half4(0.0, 0.0, 0.0, half(shade > 0.001 ? shade : 0.0));
                }

                float z = max(0.0, inset);
                float depth = clamp(window.w * 0.56 / dp, 17.5, 22.0);
                float2 n = axis / max(0.001, r);
                float2 sampleAt = uv;
                float2 split = float2(0.0);
                float cap = 0.0;
                if (z < depth) {
                    float peak = clamp(window.w * 0.18 / dp, 5.6, 6.8);
                    float approach = min((z + 0.5) / (peak + 0.5), 1.0);
                    float curve = pow(max(0.0001, sin(1.5707963 * approach)), 0.72);
                    curve *= 1.0 - smoothstep(peak + 1.2, depth, z);
                    float power = (plate.z * 0.088 + 0.32 * v * dp) * t;
                    sampleAt = uv + n * power * curve;
                    cap = smoothstep(0.14, 0.48, 2.2 * abs(n.x * n.y));
                    float prism = max(curve, cap * 0.42 * lineAt(z, 0.0, 4.6));
                    float lateral = min(n.x * n.x / 0.22, 1.0);
                    split = n * (prism * prism * t * power * (0.36 + 0.07 * v) * lateral);
                }
                float3 c = spectrum(sampleAt, split, float2(0.20, 0.90 * dp), mix(0.95, 0.02, dark), visible);
                float luma = brightness(c);
                c = mix(float3(luma), c, 1.0 + 0.18 * t);
                float2 mid = float2(plate.x + plate.y, window.y);
                float edge = (length(radial(sampleAt - mid, plate.yz)) - plate.z) / dp;
                float under = 1.0 - smoothstep(-0.75, 0.75, edge);
                if (dark > 0.5) {
                    c += 0.018 * t * under;
                } else {
                    c -= c * (0.055 * t * lineAt(edge, 0.0, 1.35) * smoothstep(0.68, 0.96, luma));
                    c += t * (0.008 + 0.012 * under);
                }
                if (z < 5.2 && t > 0.001) {
                    float2 local = uv - mid;
                    float straight = (plate.y - plate.z - abs(local.x)) / dp;
                    float original = (length(radial(local, plate.yz)) - plate.z) / dp;
                    float joint = cap * smoothstep(-4.0, 4.0, straight) * lineAt(original, 0.0, 10.5);
                    c = rimLight(c, n, z, joint, clamp(luma, 0.0, 1.0));
                }
                return half4(half3(clamp(c,0.0,1.0) * solid), half(solid + shade * (1.0-solid)));
            }
        """
    }
}
