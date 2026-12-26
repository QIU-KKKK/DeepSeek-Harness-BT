package com.qiukkkk.btsearch

import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.ui.screens.BatchIslandClearance
import com.qiukkkk.btsearch.ui.screens.BottomBarClearance
import com.qiukkkk.btsearch.ui.screens.backToTopClearanceFor
import com.qiukkkk.btsearch.ui.screens.batchIslandClearanceFor
import com.qiukkkk.btsearch.ui.screens.pillBarClearanceFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 4 纯逻辑回归：底部留白由「实测高度 + 固定外边距 + 呼吸间距」推导。
 *
 * 1) 1.0x 字号下实测 52dp 胶囊 / 56dp 批量岛推导出的留白必须等于阶段 3 的固定常量（布局不变）；
 * 2) 大字体（最高 2.0x）下胶囊/岛体变高时留白必须线性增长，回顶按钮同步上移，不能仍停在旧常量。
 */
class BottomBarLayoutPolicyTest {

    @Test
    fun oneXMeasurementsReproducePhase3Constants() {
        assertEquals(BottomBarClearance.value, pillBarClearanceFor(52.dp).value, 1e-4f)
        assertEquals(BatchIslandClearance.value, batchIslandClearanceFor(56.dp).value, 1e-4f)
        // 回顶按钮：旧硬编码 98dp = 胶囊留白 74dp + 24dp。
        assertEquals(98f, backToTopClearanceFor(BottomBarClearance).value, 1e-4f)
    }

    @Test
    fun clearanceGrowsWithMeasuredHeight() {
        // 2.0x 字号下胶囊行高/批量岛文本行高变大（示例：胶囊 64dp、岛体 72dp）。
        val tallPill = pillBarClearanceFor(64.dp).value
        val tallIsland = batchIslandClearanceFor(72.dp).value
        assertTrue("胶囊变高后留白必须大于 74dp", tallPill > BottomBarClearance.value)
        assertTrue("批量岛变高后留白必须大于 150dp", tallIsland > BatchIslandClearance.value)
        assertEquals(64f + 22f, tallPill, 1e-4f)
        assertEquals(72f + 94f, tallIsland, 1e-4f)
        // 回顶按钮随胶囊留白一起上移，始终比胶囊顶部高 24dp。
        assertEquals(tallPill + 24f, backToTopClearanceFor(pillBarClearanceFor(64.dp)).value, 1e-4f)
    }

    @Test
    fun clearanceIsLinearAndMonotonic() {
        // 每增加 1dp 实测高度，留白精确增加 1dp（不会出现取整丢失或跳变）。
        val base = pillBarClearanceFor(52.dp).value
        listOf(53, 56, 60, 64, 72, 80).forEach { h ->
            assertEquals(base + (h - 52), pillBarClearanceFor(h.dp).value, 1e-4f)
        }
        val islandBase = batchIslandClearanceFor(56.dp).value
        listOf(57, 60, 64, 72, 80).forEach { h ->
            assertEquals(islandBase + (h - 56), batchIslandClearanceFor(h.dp).value, 1e-4f)
        }
    }
}
