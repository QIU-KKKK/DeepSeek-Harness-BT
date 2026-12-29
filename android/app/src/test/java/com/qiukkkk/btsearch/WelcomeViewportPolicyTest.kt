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
 * 阶段 44：Android 首页「悬浮底部导航栏覆盖最近搜索 chips」布局回归（纯 JVM，不依赖模拟器）。
 *
 * 用户反馈（截图）：阶段 38 把 clearance 作为 verticalScroll 之外（之前）的底部 padding，缩小了滚动
 * 视口本身——最近搜索 chips 还没滚到悬浮胶囊位置就被视口提前裁掉（「还没碰到就被遮挡」）。
 * 期望效果：底部导航栏像悬浮胶囊一样「盖在」滚动内容之上，内容从胶囊下方滚过、由胶囊自然遮住。
 *
 * 阶段 44 采用：视口铺满 Scaffold 内容区底部（viewportBottomInset 恒为 0）；滚动内容末尾保留
 * `clearance + 36dp` 让位，滚到底时最后一项完整露在胶囊上方（最后一项底边与胶囊顶边恒差 44dp）。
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
        const val PILL_HEIGHT_DP = 62f // FloatingPillNavBar 1.0x 实测高度
        const val PILL_BOTTOM_MARGIN_DP = 12f // BtSearchApp.PillBottomMargin
        const val TAIL_BREATH_DP = 36f

        /** 1.0x 胶囊 clearance = 62 + 12 + 8 = 82dp。 */
        val ONE_X_CLEARANCE = pillBarClearanceFor(PILL_HEIGHT_DP.dp)

        /** 阶段 37 横屏首页实测：第一行 chips 屏幕坐标 894..1020，胶囊顶边 906.75。 */
        const val P37_CHIPS_TOP_PX = 894f
        const val P37_CHIPS_BOTTOM_PX = 1020f

        /** 阶段 38 旧实现的视口底边（1080 - 74dp*2.625 = 885.75px）。 */
        const val LEGACY_STAGE38_VIEWPORT_BOTTOM_PX = 885.75f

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
    fun phase44HomeViewportSpansToBottom_contentScrollsUnderPill() {
        val clearanceDp = ONE_X_CLEARANCE.value
        assertEquals("1.0x clearance = 62 + 12 + 8", 82f, clearanceDp, 1e-3f)
        assertEquals("视口不再内缩：viewportBottomInset 恒为 0", 0f, WelcomeViewportPolicy.viewportBottomInset().value, 1e-3f)
        assertEquals("视口底边 = 内容区高（铺满到底）", CONTENT_HEIGHT_DP, WelcomeViewportPolicy.viewportBottomDp(CONTENT_HEIGHT_DP), 1e-3f)

        // 内容区顶部（状态栏下方）为 0；换算成屏幕坐标核对几何值。
        val viewportBottomLocalPx = WelcomeViewportPolicy.viewportBottomDp(CONTENT_HEIGHT_DP) * DENSITY
        val pillTopLocalPx = WelcomeViewportPolicy.pillTopDp(CONTENT_HEIGHT_DP, clearanceDp) * DENSITY
        val viewportBottomPx = STATUS_BAR_PX + viewportBottomLocalPx
        val pillTopPx = STATUS_BAR_PX + pillTopLocalPx
        val pillBottomPx = pillTopPx + PILL_HEIGHT_DP * DENSITY

        assertEquals("视口底边到屏幕内容区底部（1080px）", 1080f, viewportBottomPx, 0.05f)
        assertEquals("胶囊顶边", 885.75f, pillTopPx, 0.05f)
        assertEquals("胶囊底边", 1048.5f, pillBottomPx, 0.05f)
        assertTrue(
            "视口底边必须延伸到胶囊区域（内容从悬浮导航栏下方滚过、被其覆盖）",
            WelcomeViewportPolicy.viewportExtendsBehindPill(viewportBottomPx, pillTopPx),
        )
        assertEquals(
            "视口底边伸入胶囊区的深度 = clearance - 8dp = 胶囊高 + 底部外边距",
            PILL_HEIGHT_DP + PILL_BOTTOM_MARGIN_DP,
            (viewportBottomPx - pillTopPx) / DENSITY,
            0.002f,
        )
    }

    @Test
    fun phase37LandscapeChipsReachPillAreaInsteadOfBeingClippedEarly() {
        val viewportBottomPx = STATUS_BAR_PX + WelcomeViewportPolicy.viewportBottomDp(CONTENT_HEIGHT_DP) * DENSITY
        // 此例仅回放历史截图的 52dp / 14dp 布局，当前尺寸另由前一个几何用例验证。
        val pillTopPx = STATUS_BAR_PX + WelcomeViewportPolicy.pillTopDp(CONTENT_HEIGHT_DP, 74f) * DENSITY

        // 阶段 38 旧视口底边 885.75px：第一行 chips 顶部 894px 已在视口之外——还没碰到胶囊顶边 906.75px
        // 就被滚动视口裁掉，这正是用户截图里「还没碰到就被遮挡」的来源。
        assertTrue(
            "阶段38旧视口会把第一行 chips 整行裁在视口外（早于胶囊顶边）",
            P37_CHIPS_TOP_PX >= LEGACY_STAGE38_VIEWPORT_BOTTOM_PX && P37_CHIPS_TOP_PX < pillTopPx,
        )

        // 阶段 44：视口到底 1080px，chips 可见底边为 min(1020, 1080)=1020px，进入胶囊纵向范围
        // [906.75, 1043.25] —— 内容被悬浮导航栏覆盖，而不是被视口提前裁切。
        val visibleBottom = minOf(P37_CHIPS_BOTTOM_PX, viewportBottomPx)
        assertEquals("新视口下 chips 不再被视口提前裁切（可见底边 1020px）", P37_CHIPS_BOTTOM_PX, visibleBottom, 0.05f)
        assertTrue(
            "chips 可见区域与悬浮胶囊纵向范围相交（由导航栏覆盖）",
            WelcomeViewportPolicy.viewportExtendsBehindPill(visibleBottom, pillTopPx),
        )
        assertTrue("初始内容位于胶囊区之前的部分照常可见", P37_CHIPS_TOP_PX < pillTopPx)
    }

    @Test
    fun scrollEndLastItemClearsPillBy44dp() {
        val clearance = ONE_X_CLEARANCE.value
        val pillTop = WelcomeViewportPolicy.pillTopDp(CONTENT_HEIGHT_DP, clearance)
        val lastBottom = WelcomeViewportPolicy.lastItemBottomAtScrollEndDp(CONTENT_HEIGHT_DP, clearance)

        assertEquals("内容末尾让位 = clearance 82 + 36dp 呼吸 = 118dp", 118f, WelcomeViewportPolicy.contentBottomPadding(ONE_X_CLEARANCE).value, 1e-3f)
        assertEquals("胶囊顶边 y", CONTENT_HEIGHT_DP - (clearance - 8f), pillTop, 0.01f)
        assertEquals("滚到底时最后一项底边 = 内容区高 - 118dp", CONTENT_HEIGHT_DP - 118f, lastBottom, 0.01f)
        assertEquals("最后一项底边到胶囊顶边间隙 = BarBreathGap 8 + 呼吸 36 = 44dp", 44f, pillTop - lastBottom, 1e-3f)
        assertTrue("滚到底时最后一项完整露在胶囊上方", lastBottom < pillTop)

        // 屏幕坐标：最后一项底边 770.25px，胶囊顶边 885.75px，间隙 44dp=115.5px。
        val lastBottomPx = STATUS_BAR_PX + lastBottom * DENSITY
        val pillTopPx = STATUS_BAR_PX + pillTop * DENSITY
        assertEquals(885.75f - 44f * DENSITY, lastBottomPx, 0.05f)
        assertEquals(44f, (pillTopPx - lastBottomPx) / DENSITY, 0.002f)
    }

    @Test
    fun contentBottomPadding_isClearancePlusBreath_andClampsNegative() {
        assertEquals("clearance=0 时只保留 36dp 呼吸", TAIL_BREATH_DP, WelcomeViewportPolicy.contentBottomPadding(0.dp).value, 1e-3f)
        listOf(30f, 52f, 74f, 86f, 102f, 140f).forEach { c ->
            assertEquals("clearance=$c 时末尾让位 = clearance + 36dp", c + TAIL_BREATH_DP, WelcomeViewportPolicy.contentBottomPadding(c.dp).value, 1e-3f)
        }
        assertEquals("负 clearance 钳制到 0（只保留 36dp 呼吸）", TAIL_BREATH_DP, WelcomeViewportPolicy.contentBottomPadding((-20).dp).value, 1e-3f)
        assertEquals("viewBottomInset 与 clearance 无关，恒为 0", 0f, WelcomeViewportPolicy.viewportBottomInset().value, 1e-3f)
    }

    @Test
    fun clearanceDerivedFromPillHeight_alwaysKeeps44dpEndGap() {
        val heights = listOf(48f, 60f, 74f, 86f, 102f, 140f).map { it.dp }
        val contentHeights = listOf(240f, 300f, CONTENT_HEIGHT_DP, 600f, 916f)
        var prevPadding = -1f
        heights.forEach { pillHeight ->
            val clearanceDp = pillBarClearanceFor(pillHeight).value
            assertEquals("clearance = 胶囊高 + 12dp 外边距 + 8dp 呼吸", pillHeight.value + 20f, clearanceDp, 1e-3f)
            val padding = WelcomeViewportPolicy.contentBottomPadding(clearanceDp.dp).value
            assertTrue("胶囊越高末尾让位越大", padding > prevPadding)
            prevPadding = padding
            contentHeights.forEach { h ->
                val pillTop = WelcomeViewportPolicy.pillTopDp(h, clearanceDp)
                val lastBottom = WelcomeViewportPolicy.lastItemBottomAtScrollEndDp(h, clearanceDp)
                assertEquals(
                    "胶囊高 ${pillHeight.value}dp / 内容区高 ${h}dp：滚到底时最后一项与胶囊顶边恒差 44dp",
                    44f,
                    pillTop - lastBottom,
                    1e-3f,
                )
                assertTrue("最后一项必须完整露在胶囊上方", lastBottom < pillTop)
                assertTrue(
                    "视口铺满到底：任何内容区高下视口底边都延伸进胶囊区（悬浮覆盖）",
                    WelcomeViewportPolicy.viewportExtendsBehindPill(WelcomeViewportPolicy.viewportBottomDp(h), pillTop),
                )
            }
        }
    }

    @Test
    fun narrowHeightTallContent_scrollToEndRevealsAllAbovePill() {
        val contentHeightDp = 300f // 窄高度内容区
        val clearance = ONE_X_CLEARANCE.value
        val viewport = WelcomeViewportPolicy.viewportBottomDp(contentHeightDp)
        val pillTop = WelcomeViewportPolicy.pillTopDp(contentHeightDp, clearance)
        assertEquals("视口底边铺满（300dp）", 300f, viewport, 1e-3f)
        assertEquals("胶囊顶边", 226f, pillTop, 1e-3f)

        // 内容自然高度（多行 chips 等）超过视口：仍可滚动。
        val naturalContentBottomDp = 620f
        val tail = WelcomeViewportPolicy.contentBottomPadding(ONE_X_CLEARANCE).value
        assertEquals("末尾让位 = 82 + 36 = 118dp", 118f, tail, 1e-3f)
        assertTrue("内容自然高度应超过视口（仍可滚动）", naturalContentBottomDp > viewport)
        val totalScrollableDp = naturalContentBottomDp + tail
        val maxScrollDp = totalScrollableDp - viewport
        assertEquals("存在可滚动距离", 438f, maxScrollDp, 1e-3f)

        // 初始：内容底部 620dp 超出视口 300dp（屏幕外，需上滑），视口内可见区域允许被悬浮胶囊覆盖。
        val visibleInitially = minOf(naturalContentBottomDp, viewport)
        assertEquals("初始视口只显示到内容区底部（不再被额外内缩）", viewport, visibleInitially, 1e-3f)

        // 滚到底：最后节点完整露出且仍在胶囊上方 44dp。
        val lastNodeBottomAfterMaxScrollDp = naturalContentBottomDp - maxScrollDp
        assertEquals("滚到底时最后节点底边 = lastItemBottomAtScrollEndDp", WelcomeViewportPolicy.lastItemBottomAtScrollEndDp(contentHeightDp, clearance), lastNodeBottomAfterMaxScrollDp, 1e-3f)
        assertEquals("滚到底后最后节点与胶囊顶边间隙 44dp", 44f, pillTop - lastNodeBottomAfterMaxScrollDp, 1e-3f)
        assertTrue("最后节点完整露在胶囊上方", lastNodeBottomAfterMaxScrollDp < pillTop)
        assertTrue("收尾让位仍在视口之外（可滚动区域不被截断）", totalScrollableDp > viewport)
    }

    @Test
    fun narrowWidths320to360_keepPositiveContentWidth_andPolicyIndependentOfWidth() {
        listOf(320f, 340f, 360f).forEach { widthDp ->
            val contentWidth = widthDp - 2 * 24f
            assertTrue("${widthDp}dp 宽度下内容宽度须为正（≥ 200dp），实际 $contentWidth", contentWidth >= 200f)
        }
        // 纵向策略与宽度无关：大字体导致胶囊变高（96dp）时末尾让位仍让最后一项离开胶囊 44dp。
        val clearance = pillBarClearanceFor(96.dp).value
        assertEquals("大字体胶囊 clearance = 96 + 12 + 8", 116f, clearance, 1e-3f)
        val h = 600f
        val lastBottom = WelcomeViewportPolicy.lastItemBottomAtScrollEndDp(h, clearance)
        val pillTop = WelcomeViewportPolicy.pillTopDp(h, clearance)
        assertEquals("末尾让位 = 116 + 36 = 152dp", 152f, WelcomeViewportPolicy.contentBottomPadding(clearance.dp).value, 1e-3f)
        assertEquals("无论宽度，滚到底时最后一项与胶囊顶边恒差 44dp", 44f, pillTop - lastBottom, 1e-3f)
    }

    // ------------------------------------------------------------------ 源码契约

    @Test
    fun sourceContract_verticalScrollFirst_thenHorizontalAndTrailingClearancePadding() {
        val source = readSource("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
        assertFalse(
            "阶段38 的视口外 clearance padding 不得回退（会让 chips 还没碰到导航栏就被视口提前裁掉）",
            source.contains(".padding(bottom = WelcomeViewportPolicy.viewportBottomInset(bottomBarClearance))"),
        )
        assertFalse(
            "不得在 verticalScroll 之前调用 viewportBottomInset(bottomBarClearance)",
            source.contains("viewportBottomInset(bottomBarClearance)"),
        )
        val start = source.indexOf("private fun WelcomeHomeContent(")
        assertTrue("找不到 WelcomeHomeContent", start >= 0)
        val end = source.indexOf("\n}\n", start).let { if (it > start) it else source.length }
        val body = source.substring(start, end)

        val fill = body.indexOf(".fillMaxSize()")
        val scroll = body.indexOf(".verticalScroll(rememberScrollState())")
        val horizontal = body.indexOf(".padding(horizontal = 24.dp)")
        val tail = body.indexOf(".padding(bottom = WelcomeViewportPolicy.contentBottomPadding(bottomBarClearance))")
        assertTrue("缺少 fillMaxSize", fill > 0)
        assertTrue("缺少 verticalScroll", scroll > 0)
        assertTrue("缺少水平 24dp padding", horizontal > 0)
        assertTrue("缺少内容末尾 clearance + 36dp 让位 padding", tail > 0)
        assertTrue("fillMaxSize 必须在最外层", fill < scroll)
        assertFalse(
            "fillMaxSize 与 verticalScroll 之间不得再有视口内缩 padding（视口必须铺满到底）",
            body.substring(fill, scroll).contains(".padding("),
        )
        assertTrue("verticalScroll 之后保留水平 padding", scroll < horizontal)
        assertTrue("内容末尾让位 padding 在水平 padding 之后", horizontal < tail)
        assertTrue("WelcomeHomeContent 仍读取实测下发的 LocalBottomBarClearance", body.contains("val bottomBarClearance = LocalBottomBarClearance.current"))
        assertTrue(
            "末尾让位必须把实测 clearance 传入 contentBottomPadding（大字体自动加大）",
            body.contains("WelcomeViewportPolicy.contentBottomPadding(bottomBarClearance)"),
        )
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
            app.contains(".onSizeChanged { metrics.pillHeightPx = it.height }"),
        )
        assertTrue(
            "页面必须继续通过 CompositionLocal 拿到实测 clearance",
            app.contains("LocalBottomBarClearance provides bottomBarClearance"),
        )
    }
}
