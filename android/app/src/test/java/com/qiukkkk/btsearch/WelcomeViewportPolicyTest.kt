package com.qiukkkk.btsearch

import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.ui.screens.WelcomeViewportPolicy
import com.qiukkkk.btsearch.ui.screens.pillBarClearanceFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 38：Android 横屏首页「最近搜索 chips 被悬浮底部胶囊遮挡」回归测试（纯 JVM，不依赖模拟器）。
 *
 * 根因：欢迎页把 `bottomBarClearance + 36dp` 作为滚动内容末尾的 padding，滚动视口仍铺满 Scaffold
 * 内容区底部，浮动胶囊直接覆盖初始视口底部的 chips，只能上滑恢复。
 * 修复：`bottomBarClearance` 作为 `verticalScroll` 之外（之前）的底部 padding，滚动视口底边停在
 * 胶囊顶边上方 8dp；滚动内容末尾只保留 36dp 呼吸间距。
 *
 * 坐标样本来自阶段 37 模拟器实测（btphase37，Android 15，1080x2400 @420dpi → 横屏 2400x1080，
 * density=2.625；`android-matrix/hierarchy/p37_13_home_landscape.xml` 与截图 p37_13/p37_14）。
 */
class WelcomeViewportPolicyTest {

    private companion object {
        const val DENSITY = 2.625f
        const val SCREEN_HEIGHT_PX = 1080f
        const val STATUS_BAR_PX = 63f // 24dp
        const val CONTENT_HEIGHT_PX = SCREEN_HEIGHT_PX - STATUS_BAR_PX // 1017px
        const val CONTENT_HEIGHT_DP = CONTENT_HEIGHT_PX / DENSITY // 387.4286dp
        const val PILL_HEIGHT_DP = 52f // FloatingPillNavBar 1.0x 实测高度
        const val PILL_BOTTOM_MARGIN_DP = 14f // BtSearchApp.PillBottomMargin
        const val TAIL_BREATH_DP = 36f

        /** 1.0x 胶囊 clearance = 52 + 14 + 8 = 74dp。 */
        val ONE_X_CLEARANCE = pillBarClearanceFor(PILL_HEIGHT_DP.dp)

        /**
         * 阶段 37 横屏首页 hierarchy 的真实节点纵向范围（屏幕坐标 px，含状态栏）。
         * 标题/副标题/搜索框/最近搜索标题/清空 在胶囊上方；第一行 chips 894..1020 被胶囊压住；
         * 第二行 chips 1041..1080 只在屏幕底部露出一点。
         */
        val P37_NODES = listOf(
            Triple("BT 资源搜索 标题", 221f, 357f),
            Triple("副标题", 383f, 436f),
            Triple("搜索框", 531f, 657f),
            Triple("最近搜索 标题", 773f, 826f),
            Triple("清空", 736f, 862f),
            Triple("第一行 chips（Dune/Frieren/zzzzqqqqxxxx/The Last of Us）", 894f, 1020f),
            Triple("第二行 chips", 1041f, 1080f),
        )

        /** 从 user.dir 逐级向上找工作区源文件；兼容 module/root/app 三种运行 cwd。 */
        fun readSource(relative: String): String {
            val tried = ArrayList<String>()
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            var depth = 0
            while (dir != null && depth < 10) {
                val candidate = File(dir, relative)
                tried.add(candidate.path)
                if (candidate.isFile) return candidate.readText(Charsets.UTF_8)
                // root cwd（工作区根）下源码位于 bt-search-android/ 子目录。
                val nested = File(dir, "bt-search-android/$relative")
                tried.add(nested.path)
                if (nested.isFile) return nested.readText(Charsets.UTF_8)
                dir = dir.parentFile
                depth += 1
            }
            error("找不到源文件 $relative（cwd=${File(".").absolutePath}，尝试过 $tried）")
        }
    }

    // ------------------------------------------------------------------ 视口几何

    @Test
    fun phase37LandscapeHome_newViewportStopsAbovePill_andInitialViewportCannotEnterPillZone() {
        val clearanceDp = ONE_X_CLEARANCE.value
        assertEquals("1.0x clearance = 52 + 14 + 8", 74f, clearanceDp, 1e-3f)
        assertEquals("视口外 padding 必须完整让出 clearance", 74f, WelcomeViewportPolicy.viewportBottomInset(ONE_X_CLEARANCE).value, 1e-3f)

        // 内容区顶部（状态栏下方）为 0；换算成屏幕坐标验证 p37 的实测节点。
        val viewportBottomLocalPx = WelcomeViewportPolicy.viewportBottomDp(CONTENT_HEIGHT_DP, clearanceDp) * DENSITY
        val pillTopLocalPx = WelcomeViewportPolicy.pillTopDp(CONTENT_HEIGHT_DP, clearanceDp) * DENSITY
        val viewportBottomPx = STATUS_BAR_PX + viewportBottomLocalPx
        val pillTopPx = STATUS_BAR_PX + pillTopLocalPx
        val pillBottomPx = pillTopPx + PILL_HEIGHT_DP * DENSITY

        // 视口底边 = 1080 - 74dp*2.625 = 885.75px；胶囊顶边 = 1080 - 14dp*2.625 - 52dp*2.625 = 906.75px。
        assertEquals(885.75f, viewportBottomPx, 0.05f)
        assertEquals(906.75f, pillTopPx, 0.05f)
        assertEquals(1043.25f, pillBottomPx, 0.05f)
        assertEquals("视口底边与胶囊顶边之间保留 8dp 呼吸间距", 8f, (pillTopPx - viewportBottomPx) / DENSITY, 0.002f)
        assertFalse(
            "新布局的初始视口不得进入胶囊区域",
            WelcomeViewportPolicy.initialViewportEntersPillZone(viewportBottomPx, pillTopPx),
        )

        // 初始视口内可见的节点：实际可见底边被视口裁剪后必须严格在胶囊顶边之上。
        P37_NODES.forEach { (name, top, bottom) ->
            val visibleInitially = bottom > STATUS_BAR_PX && top < viewportBottomPx
            if (visibleInitially) {
                val visibleBottom = WelcomeViewportPolicy.visibleContentBottomPx(bottom, viewportBottomPx)
                assertTrue("$name 可见底边 $visibleBottom 不得越过视口底边 $viewportBottomPx", visibleBottom <= viewportBottomPx + 1e-3f)
                assertTrue("$name 可见底边 $visibleBottom 不得进入胶囊区域（胶囊顶边 $pillTopPx）", visibleBottom < pillTopPx)
                assertTrue("$name 可见底边 $visibleBottom 不得进入胶囊纵向范围 [${pillTopPx}, ${pillBottomPx}]", visibleBottom < pillTopPx)
            }
        }

        // 具体断言：搜索框与「最近搜索」标题初始完整可见；第一行 chips 初始位于视口下方（可上滑），不是被胶囊覆盖。
        assertTrue("搜索框初始完整可见", 657f <= viewportBottomPx)
        assertTrue("最近搜索标题初始完整可见", 826f <= viewportBottomPx)
        assertTrue("第一行 chips 初始应在视口底边之外（由滚动查看，不被胶囊盖住）", 894f >= viewportBottomPx)
        assertTrue("第二行 chips 同样在初始视口之外", 1041f >= viewportBottomPx)

        // 上滑后 chips 在固定视口内完整露出；由于视口底边恒定在胶囊顶边上方，任何滚动位置都不会进入胶囊区。
        listOf(120f, 200f, 320f, 480f).forEach { scroll ->
            P37_NODES.forEach { (name, top, bottom) ->
                val movedTop = top - scroll
                val movedBottom = bottom - scroll
                val visible = movedBottom > STATUS_BAR_PX && movedTop < viewportBottomPx
                if (visible) {
                    val visibleBottom = WelcomeViewportPolicy.visibleContentBottomPx(movedBottom, viewportBottomPx)
                    assertTrue("scroll=$scroll $name 可见底边 $visibleBottom 不得进入胶囊区域", visibleBottom < pillTopPx)
                }
            }
        }
        // scroll=200：第一行 chips 694..820、第二行 chips 841..880 均完整可见且在视口内。
        assertTrue(1020f - 200f == 820f && 820f <= viewportBottomPx)
        assertTrue(1080f - 200f == 880f && 880f <= viewportBottomPx)
    }

    @Test
    fun phase37LegacyLayout_isReproducedAsAnInitialOcclusion() {
        // 旧实现：clearance 只加在滚动内容末尾，滚动视口一直铺到内容区底部（屏幕 y=1080）。
        val pillTopPx = STATUS_BAR_PX + WelcomeViewportPolicy.pillTopDp(CONTENT_HEIGHT_DP, ONE_X_CLEARANCE.value) * DENSITY
        val legacyViewportBottomPx = SCREEN_HEIGHT_PX
        assertTrue(
            "旧布局视口底边应越过胶囊顶边（复现阶段 37 的初始遮挡）",
            WelcomeViewportPolicy.initialViewportEntersPillZone(legacyViewportBottomPx, pillTopPx),
        )
        val legacyChipVisibleBottom = WelcomeViewportPolicy.visibleContentBottomPx(1020f, legacyViewportBottomPx)
        assertTrue(
            "阶段 37 证据：chips 可见底边 $legacyChipVisibleBottom 已进入胶囊纵向范围（胶囊顶边 $pillTopPx）",
            legacyChipVisibleBottom > pillTopPx,
        )
        // 旧内容末尾 padding = clearance + 36 = 110dp；新结构把同一份总留白拆成「视口外 clearance + 内容末尾 36dp」。
        assertEquals(110f, ONE_X_CLEARANCE.value + TAIL_BREATH_DP, 1e-3f)
        assertEquals(
            110f,
            WelcomeViewportPolicy.viewportBottomInset(ONE_X_CLEARANCE).value + WelcomeViewportPolicy.contentBottomPadding().value,
            1e-3f,
        )
    }

    @Test
    fun viewportInsetIsClampedClearance_andTailKeepsOnlyBreathGap() {
        listOf(0, 30, 52, 74, 86, 102, 140).forEach { c ->
            assertEquals(
                "视口外 padding 应等于 clearance 本身",
                c.toFloat(),
                WelcomeViewportPolicy.viewportBottomInset(c.dp).value,
                1e-3f,
            )
            assertEquals(
                "总底部留白保持旧值 clearance + 36dp",
                c + TAIL_BREATH_DP,
                WelcomeViewportPolicy.viewportBottomInset(c.dp).value + WelcomeViewportPolicy.contentBottomPadding().value,
                1e-3f,
            )
        }
        assertEquals("内容末尾只保留 36dp 呼吸间距", 36f, WelcomeViewportPolicy.contentBottomPadding().value, 1e-3f)
        assertEquals("负 clearance 钳制到 0", 0f, WelcomeViewportPolicy.viewportBottomInset((-20).dp).value, 1e-3f)
        assertEquals("contentBottomPadding 不随 clearance 变化", 36f, WelcomeViewportPolicy.contentBottomPadding().value, 1e-3f)
    }

    // ------------------------------------------------------------------ 矩阵

    @Test
    fun initialViewportNeverEntersPillZone_acrossViewportHeightsAndClearances() {
        // 内容区高度（dp）：覆盖横屏窄高度（240–480dp）、常见竖屏（600–916dp）。
        val heightsDp = listOf(240f, 280f, 320f, CONTENT_HEIGHT_DP, 420f, 480f, 600f, 700f, 776f, 800f, 916f)
        // 胶囊实测高度（dp）：1.0x 52dp，以及大字体/窄屏下胶囊变高的情形（阶段 4 公式自动推导 clearance）。
        val pillHeightsDp = listOf(48, 52, 56, 64, 72, 80, 96)
        // 屏幕密度不影响 dp 视口几何，但 px 判定使用同一换算。
        val densities = listOf(1.0f, 1.5f, 2.0f, 2.625f, 3.0f)

        heightsDp.forEach { height ->
            pillHeightsDp.forEach { pillHeight ->
                val clearance = pillBarClearanceFor(pillHeight.dp)
                val viewportBottom = WelcomeViewportPolicy.viewportBottomDp(height, clearance.value)
                val pillTop = WelcomeViewportPolicy.pillTopDp(height, clearance.value)
                assertTrue(
                    "height=$height clearance=${clearance.value}: 视口底边 $viewportBottom 不得低于胶囊顶边 $pillTop",
                    viewportBottom <= pillTop + 1e-3f,
                )
                assertEquals(
                    "height=$height clearance=${clearance.value}: 视口底边应恒在胶囊顶边上方 8dp",
                    8f,
                    pillTop - viewportBottom,
                    2e-3f,
                )
                densities.forEach { density ->
                    assertFalse(
                        "height=$height clearance=${clearance.value} density=$density 初始视口不得进入胶囊区域",
                        WelcomeViewportPolicy.initialViewportEntersPillZone(viewportBottom * density, pillTop * density),
                    )
                }
            }
        }
        // 胶囊变高（大字体）→ clearance 变大 → 视口底边单调上移，避让始终有效。
        val height = 420f
        val prev = WelcomeViewportPolicy.viewportBottomDp(height, pillBarClearanceFor(52.dp).value)
        pillHeightsDp.filter { it > 52 }.forEach { pillHeight ->
            val current = WelcomeViewportPolicy.viewportBottomDp(height, pillBarClearanceFor(pillHeight.dp).value)
            assertTrue("胶囊越高，视口底边越低（上移越多）", current < prev)
            assertTrue(current < WelcomeViewportPolicy.pillTopDp(height, pillBarClearanceFor(pillHeight.dp).value))
        }
    }

    @Test
    fun narrowWidths320to360_keepPositiveContentWidth_andDoNotChangeVerticalPolicy() {
        // 欢迎页水平 padding 固定 24dp；320/360dp 宽常见竖屏与折屏小窗均需保留正的内容宽度。
        val horizontalPaddingDp = 24f
        listOf(320f, 340f, 360f).forEach { width ->
            val contentWidth = width - horizontalPaddingDp * 2f
            assertTrue("宽度 $width 下内容宽度 $contentWidth 必须为正", contentWidth > 0f)
            assertTrue("搜索框等主体仍能排布（至少 200dp）", contentWidth >= 200f)
            // 纵向避让策略与宽度无关，窄宽度下同样成立（竖屏内容区高 600–800dp）。
            listOf(600f, 640f, 711f, 776f, 800f).forEach { height ->
                listOf(52, 64, 72, 96).forEach { pillHeight ->
                    val clearance = pillBarClearanceFor(pillHeight.dp).value
                    val viewport = WelcomeViewportPolicy.viewportBottomDp(height, clearance)
                    val pillTop = WelcomeViewportPolicy.pillTopDp(height, clearance)
                    assertFalse(
                        "width=$width height=$height pill=$pillHeight 初始视口不得进入胶囊区域",
                        WelcomeViewportPolicy.initialViewportEntersPillZone(viewport * 2.625f, pillTop * 2.625f),
                    )
                }
            }
        }
    }

    @Test
    fun narrowHeightContentBeyondViewport_canBeFullyRevealedByScroll_withTailBreath() {
        val contentHeightDp = 300f // 窄高度内容区
        val clearance = ONE_X_CLEARANCE.value
        val viewport = WelcomeViewportPolicy.viewportBottomDp(contentHeightDp, clearance)
        val pillTop = WelcomeViewportPolicy.pillTopDp(contentHeightDp, clearance)
        assertEquals(226f, viewport, 1e-3f)
        assertEquals(234f, pillTop, 1e-3f)

        // 内容自然高度（多行 chips 等）超过视口：仍可滚动。
        val naturalContentBottomDp = 620f
        val tail = WelcomeViewportPolicy.contentBottomPadding().value
        assertTrue("内容自然高度应超过视口（仍可滚动）", naturalContentBottomDp > viewport)
        val totalScrollableDp = naturalContentBottomDp + tail
        val maxScrollDp = totalScrollableDp - viewport
        assertTrue("存在可滚动距离", maxScrollDp > 0f)

        // 初始视口：最后节点不在视口内（被视口裁剪，而不是被胶囊覆盖）。
        val visibleInitially = WelcomeViewportPolicy.visibleContentBottomPx(naturalContentBottomDp * 2.625f, viewport * 2.625f)
        assertTrue(visibleInitially <= viewport * 2.625f + 1e-3f)

        // 滚到底：最后节点完整落在视口内，且视口底边上方仍留 36dp 呼吸间距；视口底边仍高于胶囊顶边。
        val lastNodeBottomAfterMaxScrollDp = naturalContentBottomDp - maxScrollDp
        assertEquals("滚到底后内容末尾保留 36dp 呼吸间距", viewport - tail, lastNodeBottomAfterMaxScrollDp, 1e-3f)
        assertTrue("最后节点完整可见", lastNodeBottomAfterMaxScrollDp <= viewport)
        assertTrue("最后节点与呼吸间距均在胶囊上方", lastNodeBottomAfterMaxScrollDp < pillTop)
        assertFalse(
            "滚动不会改变视口底边，任何位置都不进入胶囊区",
            WelcomeViewportPolicy.initialViewportEntersPillZone(viewport * 2.625f, pillTop * 2.625f),
        )
    }

    // ------------------------------------------------------------------ 源码契约

    @Test
    fun sourceContract_clearancePaddingSitsOutsideVerticalScroll() {
        val source = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
        assertFalse(
            "旧的内容末尾 clearance + 36dp padding 不得回退（会被浮动胶囊遮挡初始视口）",
            source.contains(".padding(bottom = bottomBarClearance + 36.dp)"),
        )
        val start = source.indexOf("private fun WelcomeHomeContent(")
        assertTrue("找不到 WelcomeHomeContent", start >= 0)
        val end = source.indexOf("\n}\n", start).let { if (it > start) it else source.length }
        val body = source.substring(start, end)

        val viewportPadding = body.indexOf(".padding(bottom = WelcomeViewportPolicy.viewportBottomInset(bottomBarClearance))")
        val scroll = body.indexOf(".verticalScroll(rememberScrollState())")
        val horizontal = body.indexOf(".padding(horizontal = 24.dp)")
        val tail = body.indexOf(".padding(bottom = WelcomeViewportPolicy.contentBottomPadding())")
        val fill = body.indexOf(".fillMaxSize()")
        assertTrue("缺少视口外 clearance padding", viewportPadding > 0)
        assertTrue("缺少 verticalScroll", scroll > 0)
        assertTrue("缺少水平 24dp padding", horizontal > 0)
        assertTrue("缺少内容末尾 36dp 呼吸 padding", tail > 0)
        assertTrue("fillMaxSize 必须在最外层", fill in 0 until viewportPadding)
        assertTrue("clearance padding 必须在 verticalScroll 之前（缩小视口）", viewportPadding < scroll)
        assertTrue("verticalScroll 之后保留水平 padding", scroll < horizontal)
        assertTrue("内容末尾呼吸 padding 在 horizontal padding 之后", horizontal < tail)
        assertTrue("WelcomeHomeContent 仍读取实测下发的 LocalBottomBarClearance", body.contains("val bottomBarClearance = LocalBottomBarClearance.current"))
    }

    @Test
    fun sourceContract_clearanceStillDerivedFromMeasuredPillHeight() {
        val app = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
        assertTrue(
            "clearance 必须继续由胶囊实测高度推导（大字体自动增高）",
            app.contains("pillBarClearanceFor(with(density) { metrics.pillHeightPx.toDp() })"),
        )
        assertTrue(
            "胶囊必须继续上报实测高度",
            app.contains("modifier.onSizeChanged { metrics.pillHeightPx = it.height }"),
        )
        assertTrue(
            "页面必须继续通过 CompositionLocal 拿到实测 clearance",
            app.contains("LocalBottomBarClearance provides bottomBarClearance"),
        )
    }
}
