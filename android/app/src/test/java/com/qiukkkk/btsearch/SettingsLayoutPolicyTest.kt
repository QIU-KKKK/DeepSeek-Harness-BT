package com.qiukkkk.btsearch

import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.ui.screens.SettingsHorizontalPadding
import com.qiukkkk.btsearch.ui.screens.SettingsListKeys
import com.qiukkkk.btsearch.ui.screens.SettingsVerticalPadding
import com.qiukkkk.btsearch.ui.screens.settingsListBottomPadding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 10 纯逻辑回归：设置页 LazyColumn 虚拟化的稳定 key / 留白契约。
 *
 * - 大分组（标题 / 外观 / 来源卡片头 / 来源卡片尾段 / 数据与关于）顺序固定、key 唯一；
 * - 每个来源行由来源 id 派生自己的稳定 key，不与分组 key 冲突，顺序与 ALL_SOURCES 一致（22 行各自成 item）；
 * - 底部 contentPadding 始终等于「垂直基础留白 + 动态胶囊留白（LocalBottomBarClearance）」，
 *   胶囊在大字体下变高时最后一项仍可滚到导航栏上方。
 */
class SettingsLayoutPolicyTest {

    @Test
    fun sectionKeysAreUniqueAndStayInVisualOrder() {
        val keys = SettingsListKeys.sectionKeys
        // 顺序即页面从上到下的视觉分组顺序：标题 → 外观 → 来源卡片头 → 来源卡片尾段 → 数据与关于。
        assertEquals(
            listOf(
                "settings_title",
                "settings_appearance",
                "settings_sources_header",
                "settings_network_footer",
                "settings_about",
            ),
            keys,
        )
        // 稳定 key：不能有重复（重复会让 LazyColumn 直接抛异常 / 状态错位）。
        assertEquals("分组 key 必须唯一", keys.size, keys.distinct().size)
        // 来源卡片头在尾段之前，来源行 items 插在二者之间，保证卡片视觉连续。
        assertTrue(keys.indexOf(SettingsListKeys.SOURCE_HEADER) < keys.indexOf(SettingsListKeys.NETWORK_FOOTER))
        assertEquals(SettingsListKeys.TITLE, keys.first())
        assertEquals(SettingsListKeys.ABOUT, keys.last())
    }

    @Test
    fun everySourceRowGetsItsOwnStableKey() {
        val rowKeys = ALL_SOURCES.map { SettingsListKeys.sourceRow(it.id) }
        // 每个来源一行、各自独立 item：key 数量 = 来源数量且互不重复（来源 id 重复会在 LazyColumn 崩溃）。
        assertEquals("来源行 key 数量应与来源数量一致", ALL_SOURCES.size, rowKeys.size)
        assertEquals("来源行 key 必须唯一", rowKeys.size, rowKeys.distinct().size)
        // 稳定派生：同一个 id 每次得到同一个 key（scroll/saveable 状态恢复依赖它）。
        ALL_SOURCES.forEach { src ->
            assertEquals("settings_source_${src.id}", SettingsListKeys.sourceRow(src.id))
            assertEquals(SettingsListKeys.sourceRow(src.id), SettingsListKeys.sourceRow(src.id))
        }
        // 顺序与 ALL_SOURCES 声明顺序一致（来源行 items 直接使用 ALL_SOURCES）。
        assertEquals(ALL_SOURCES.map { SettingsListKeys.sourceRow(it.id) }, rowKeys)
    }

    @Test
    fun sourceRowKeysNeverCollideWithSectionKeys() {
        val sectionKeys = SettingsListKeys.sectionKeys.toSet()
        ALL_SOURCES.forEach { src ->
            val rowKey = SettingsListKeys.sourceRow(src.id)
            assertTrue("来源行 key $rowKey 与分组 key 冲突", rowKey !in sectionKeys)
        }
        // 来源行前缀必须与每个分组 key 不同，否则未来改名时可能出现碰撞。
        SettingsListKeys.sectionKeys.forEach { key ->
            assertNotEquals(SettingsListKeys.SOURCE_ROW_PREFIX, key)
            assertTrue(
                "分组 key $key 不应以来源行前缀开头",
                !key.startsWith(SettingsListKeys.SOURCE_ROW_PREFIX),
            )
        }
    }

    @Test
    fun bottomContentPaddingAlwaysIncludesDynamicBarClearance() {
        // 阶段 10 保留动态底部 clearance：contentPadding.bottom = 14dp + LocalBottomBarClearance。
        // 1.0x 基准 74dp 胶囊留白 → 88dp；大字体胶囊变高（例如 150dp / 200dp）时留白线性增长。
        val base = settingsListBottomPadding(74.dp)
        assertEquals(SettingsVerticalPadding.value + 74f, base.value, 1e-4f)
        assertEquals(88f, base.value, 1e-4f)
        assertEquals(164f, settingsListBottomPadding(150.dp).value, 1e-4f)
        assertEquals(214f, settingsListBottomPadding(200.dp).value, 1e-4f)
        // 单调递增：胶囊每增高 1dp，底部留白精确增加 1dp，不会被写死的常量取代。
        val offsets = listOf(0f, 1f, 12f, 26f, 40f, 100f)
        offsets.forEach { delta ->
            assertEquals(
                base.value + delta,
                settingsListBottomPadding((74f + delta).dp).value,
                1e-4f,
            )
        }
        assertTrue(settingsListBottomPadding(150.dp) > base)
        // 左右/顶部 contentPadding 保持 16dp / 14dp 的原有视觉边距。
        assertEquals(16f, SettingsHorizontalPadding.value, 1e-4f)
        assertEquals(14f, SettingsVerticalPadding.value, 1e-4f)
    }
}
