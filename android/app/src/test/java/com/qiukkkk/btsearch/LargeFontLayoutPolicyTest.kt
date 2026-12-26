package com.qiukkkk.btsearch

import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.ui.screens.BatchIslandActionCount
import com.qiukkkk.btsearch.ui.screens.BatchIslandActionSizeDp
import com.qiukkkk.btsearch.ui.screens.BatchIslandClearance
import com.qiukkkk.btsearch.ui.screens.BatchIslandContentPaddingDp
import com.qiukkkk.btsearch.ui.screens.BatchIslandCountPaddingDp
import com.qiukkkk.btsearch.ui.screens.BatchIslandHorizontalMarginDp
import com.qiukkkk.btsearch.ui.screens.BatchIslandItemSpacingDp
import com.qiukkkk.btsearch.ui.screens.batchIslandClearanceFor
import com.qiukkkk.btsearch.ui.screens.batchIslandNeedsStackedLayout
import com.qiukkkk.btsearch.ui.screens.batchIslandSingleRowWidthDp
import com.qiukkkk.btsearch.ui.screens.estimateBatchCountTextWidthDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 5 纯逻辑回归：批量操作岛的自适应排布策略。
 *
 * - 1.0x 字号 / 360dp 屏：仍走单行（计数 + 4 个 48dp 按钮），外观与阶段 3/4 一致；
 * - 2.0x 字号 / 360dp 屏：选中 10 条及以上时单行放不下 → 改两行（计数首行、按钮第二行）；
 * - 选中数量位数变多 / 屏幕更窄时按同一策略自动降级为两行；
 * - 两行导致岛体变高时，沿用阶段 4 的实测高度留白公式，底部 padding 自动增大。
 */
class LargeFontLayoutPolicyTest {

    // 360dp 屏扣掉批量岛两侧 12dp 外边距后的可用宽度。
    private val availableOn360 = 360f - BatchIslandHorizontalMarginDp * 2f

    @Test
    fun oneXOn360dpKeepsSingleRowLayout() {
        listOf(1, 12, 100, 999, 1000, 999999).forEach { count ->
            assertFalse(
                "1.0x / 360dp / 已选 $count 应保持单行",
                batchIslandNeedsStackedLayout(availableOn360, count, fontScale = 1f),
            )
        }
        // 1.0x「已选 100」：24dp 内边距 + 4×6dp 间距 + 4×48dp 按钮 + (2+0.3+3×0.6)em×14sp + 12dp
        assertEquals(
            BatchIslandContentPaddingDp * 2f + BatchIslandItemSpacingDp * BatchIslandActionCount +
                BatchIslandActionSizeDp * BatchIslandActionCount + 4.1f * 14f + BatchIslandCountPaddingDp,
            batchIslandSingleRowWidthDp(100, 1f),
            1e-3f,
        )
        assertEquals(309.4f, batchIslandSingleRowWidthDp(100, 1f), 1e-3f)
        // 实测宽度必须留在 360dp 屏内（并保留两侧呼吸空间）。
        assertTrue(batchIslandSingleRowWidthDp(100, 1f) <= availableOn360)
    }

    @Test
    fun twoXOn360dpSwitchesToTwoRowsWhenSingleRowNoLongerFits() {
        listOf(10, 100, 999, 1000, 9999, 100000).forEach { count ->
            assertTrue(
                "2.0x / 360dp / 已选 $count 应改两行排布",
                batchIslandNeedsStackedLayout(availableOn360, count, fontScale = 2f),
            )
        }
        // 估算宽度 = 24 + 24 + 192 + (4.1em × 28sp + 12dp) = 366.8dp > 336dp
        assertEquals(366.8f, batchIslandSingleRowWidthDp(100, 2f), 1e-3f)
        assertTrue(batchIslandSingleRowWidthDp(100, 2f) > availableOn360)

        // 边界复核：2.0x 只选 1 条时为 (2+0.3+0.6)em×28sp+12dp=93.2dp，合计 333.2dp ≤ 336dp，仍可单行；
        // 到 2 位（已选 10）即 350dp > 336dp → 两行。两种排布都不会横向溢出。
        assertEquals(93.2f, estimateBatchCountTextWidthDp(1, 2f), 1e-3f)
        assertEquals(333.2f, batchIslandSingleRowWidthDp(1, 2f), 1e-3f)
        assertFalse(batchIslandNeedsStackedLayout(availableOn360, 1, fontScale = 2f))
        assertTrue(batchIslandNeedsStackedLayout(availableOn360, 10, fontScale = 2f))
    }

    @Test
    fun longSelectedCountFallsBackToTwoRowsEvenAtOneX() {
        // 1.0x 下按钮本身不随字号变大，只有计数位数增加；6 位仍可单行，7 位起改两行。
        assertFalse(batchIslandNeedsStackedLayout(availableOn360, 999999, 1f))
        assertTrue(batchIslandNeedsStackedLayout(availableOn360, 1000000, 1f))
        // 估算宽度随位数单调增加：每多一位数字约 0.6em × 14sp = 8.4dp。
        assertEquals(
            8.4f,
            estimateBatchCountTextWidthDp(1000000, 1f) - estimateBatchCountTextWidthDp(999999, 1f),
            1e-3f,
        )
        // 负数等异常输入按 0 处理，不抛异常且位数计算稳定。
        assertEquals(estimateBatchCountTextWidthDp(0, 1f), estimateBatchCountTextWidthDp(-5, 1f), 1e-4f)
    }

    @Test
    fun narrowerScreenOrLargerFontNeverOverflowsSingleRow() {
        // 320dp 屏 / 1.0x 下可用 296dp，装不下 309.4dp 的单行 → 同样降级为两行，不会横向溢出。
        val availableOn320 = 320f - BatchIslandHorizontalMarginDp * 2f
        assertTrue(batchIslandNeedsStackedLayout(availableOn320, 100, 1f))
        // 阈值恰好等于估算宽度：再窄 0.1dp 就必须两行，等于估算宽度时仍可单行。
        listOf(1, 100, 123456).forEach { count ->
            val width = batchIslandSingleRowWidthDp(count, 2f)
            assertTrue(batchIslandNeedsStackedLayout(width - 0.1f, count, 2f))
            assertFalse(batchIslandNeedsStackedLayout(width, count, 2f))
            // 字号继续放大（2.5x）时也要两行，且估算宽度单调增长。
            assertTrue(batchIslandSingleRowWidthDp(count, 2.5f) > width)
            assertTrue(batchIslandNeedsStackedLayout(availableOn360, count, 2.5f))
        }
    }

    @Test
    fun twoRowIslandHeightDrivesDynamicClearance() {
        // 两行岛体示例高度：约 108dp（计数行 ~40dp + 按钮行 48dp + 上下 padding 与行距）。
        // 沿用阶段 4 公式 clearance = 实测岛高 + 86dp 底部外边距 + 8dp 呼吸间距 = 202dp。
        val stackedClearance = batchIslandClearanceFor(108.dp).value
        assertEquals(202f, stackedClearance, 1e-3f)
        assertTrue("两行岛体留白必须大于单行基准 150dp", stackedClearance > BatchIslandClearance.value)
        assertEquals(108f + 86f + 8f, stackedClearance, 1e-3f)
        // 两行 → 单行来回切换时留白线性跟随实测高度，不会停在旧的 150dp。
        assertEquals(150f, batchIslandClearanceFor(56.dp).value, 1e-3f)
    }
}
