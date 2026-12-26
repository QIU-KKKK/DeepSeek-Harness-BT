package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.DEFAULT_ALL_SOURCE_IDS
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.ui.screens.FavoriteSort
import com.qiukkkk.btsearch.ui.screens.compareNullableNumberDesc
import com.qiukkkk.btsearch.ui.screens.sortFavorites
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 6 纯逻辑回归：收藏排序与插件/桌面完全对齐 + 排序偏好持久化兼容。
 *
 * - 四个模式：最近收藏 / 标题 A→Z / 大小 ↓ / 做种数 ↓，标签与持久化取值均与插件/桌面一致；
 * - 标题：zh-CN Collator（PRIMARY）→ 中文按拼音、忽略大小写/重音，并列保持原顺序；
 * - 大小/做种数：数值降序，null/缺失/NaN 沉底，0 有效，稳定排序；
 * - AppPrefs.favSort：新字段缺失（旧 JSON）默认 "recent"，未知值不让整份偏好反序列化失败。
 */
class FavoriteSortPolicyTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private fun fav(
        id: String,
        title: String = id,
        size: Long? = null,
        seeders: Int? = null,
    ): BtItem = BtItem(id = id, title = title, source = "nyaa", size = size, seeders = seeders)

    /* ============================== 枚举与标签 ============================== */

    @Test
    fun favoriteSortEnumHasFourModesWithPluginAlignedLabels() {
        assertEquals(4, FavoriteSort.entries.size)
        assertEquals(
            listOf("最近收藏", "标题 A→Z", "大小 ↓", "做种数 ↓"),
            FavoriteSort.entries.map { it.label },
        )
        // 持久化取值与插件/桌面的 bt-fav-sort 完全一致，便于核对与迁移。
        assertEquals(
            listOf("recent", "title", "size", "seeders"),
            FavoriteSort.entries.map { it.prefValue },
        )
        assertEquals(FavoriteSort.RECENT, FavoriteSort.entries.first())
        // 四项互不重复。
        assertEquals(4, FavoriteSort.entries.map { it.label }.toSet().size)
        assertEquals(4, FavoriteSort.entries.map { it.prefValue }.toSet().size)
    }

    @Test
    fun fromPrefAcceptsPluginValuesAndFallsBackToRecent() {
        assertEquals(FavoriteSort.RECENT, FavoriteSort.fromPref("recent"))
        assertEquals(FavoriteSort.TITLE_ASC, FavoriteSort.fromPref("title"))
        assertEquals(FavoriteSort.SIZE_DESC, FavoriteSort.fromPref("size"))
        assertEquals(FavoriteSort.SEEDERS_DESC, FavoriteSort.fromPref("seeders"))
        // 容忍首尾空白与大小写（手工改备份/未来存储格式差异）。
        assertEquals(FavoriteSort.SEEDERS_DESC, FavoriteSort.fromPref("  Seeders "))
        assertEquals(FavoriteSort.TITLE_ASC, FavoriteSort.fromPref("TITLE"))
        // 兼容以枚举名落盘的写法。
        assertEquals(FavoriteSort.SIZE_DESC, FavoriteSort.fromPref("SIZE_DESC"))
        listOf(null, "", "   ", "unknown", "title_asc_v2", "newest", "0").forEach { raw ->
            assertEquals(
                "非法取值 '$raw' 应回退最近收藏",
                FavoriteSort.RECENT,
                FavoriteSort.fromPref(raw),
            )
        }
    }

    @Test
    fun recentKeepsStoredOrderAndReturnsACopy() {
        val list = listOf(fav("a", "Z"), fav("b", "A"), fav("c", "M"))
        val sorted = sortFavorites(list, FavoriteSort.RECENT)
        assertEquals(listOf("a", "b", "c"), sorted.map { it.id })
        assertEquals(list, sorted)
        // 与插件一致：recent 也返回副本，调用方修改结果不会影响传入的收藏列表。
        assertNotSame(list, sorted)
    }

    /* ============================== 标题：Collator ============================== */

    @Test
    fun titleSortUsesChineseCollatorPinyinOrder() {
        // 这组字的 Unicode 码点顺序（张李波白阿陈）与拼音顺序不同，可证明用的是 zh Collator 而非 sortedBy。
        val list = listOf("张", "阿", "李", "波", "陈", "白").map { fav(it, it) }
        val sorted = sortFavorites(list, FavoriteSort.TITLE_ASC)
        assertEquals(
            listOf("阿", "白", "波", "陈", "李", "张"),
            sorted.map { it.title },
        )
        // 排序不修改传入列表。
        assertEquals(
            listOf("张", "阿", "李", "波", "陈", "白"),
            list.map { it.title },
        )
        assertNotSame(list, sorted)
    }

    @Test
    fun titleSortIsCaseInsensitiveAndStableForEqualTitles() {
        val list = listOf("banana", "Apple", "apple", "Cherry", "APPLE")
            .mapIndexed { idx, title -> fav("t$idx", title) }
        val sorted = sortFavorites(list, FavoriteSort.TITLE_ASC)
        // PRIMARY 强度下 Apple/apple/APPLE 视作相等：按原相对顺序 t1 → t2 → t4 保留。
        assertEquals(
            listOf("Apple", "apple", "APPLE", "banana", "Cherry"),
            sorted.map { it.title },
        )
        assertEquals(listOf("t1", "t2", "t4", "t0", "t3"), sorted.map { it.id })
        assertEquals(
            listOf("banana", "Apple", "apple", "Cherry", "APPLE"),
            list.map { it.title },
        )
    }

    @Test
    fun titleSortKeepsDuplicateTitlesInOriginalOrder() {
        val list = listOf(
            fav("x1", "同名资源"),
            fav("a1", "Alpha"),
            fav("x2", "同名资源"),
            fav("a2", "alpha"),
            fav("x3", "同名资源"),
        )
        val sorted = sortFavorites(list, FavoriteSort.TITLE_ASC)
        assertEquals(listOf("a1", "a2", "x1", "x2", "x3"), sorted.map { it.id })
    }

    /* ============================== 数值：降序 + 沉底 ============================== */

    @Test
    fun sizeSortIsDescendingWithNullsLastZeroValidAndStable() {
        val list = listOf(
            fav("a", size = null),
            fav("b", size = 0L),
            fav("c", size = 100L),
            fav("d", size = null),
            fav("e", size = 100L),
            fav("f", size = 1L),
            fav("g", size = 0L),
        )
        val sorted = sortFavorites(list, FavoriteSort.SIZE_DESC)
        // 100 的 c/e、0 的 b/g、null 的 a/d 各自保持原相对顺序；0 排在 null 之前。
        assertEquals(
            listOf("c", "e", "f", "b", "g", "a", "d"),
            sorted.map { it.id },
        )
        assertNotSame(list, sorted)
        // 原列表顺序未被排序修改。
        assertEquals(listOf("a", "b", "c", "d", "e", "f", "g"), list.map { it.id })
    }

    @Test
    fun seedersSortIsDescendingWithNullsLastZeroValidAndStable() {
        val list = listOf(
            fav("a", seeders = null),
            fav("b", seeders = 0),
            fav("c", seeders = 50),
            fav("d", seeders = null),
            fav("e", seeders = 50),
            fav("f", seeders = 7),
            fav("g", seeders = 0),
        )
        val sorted = sortFavorites(list, FavoriteSort.SEEDERS_DESC)
        assertEquals(
            listOf("c", "e", "f", "b", "g", "a", "d"),
            sorted.map { it.id },
        )
        // 0 做种是有效值，必须排在未知（null）之前。
        val zeroIndex = sorted.indexOfFirst { it.id == "b" }
        val nullIndex = sorted.indexOfFirst { it.id == "a" }
        assertTrue("0 做种应排在 null 之前", zeroIndex in 0 until nullIndex)
    }

    @Test
    fun allSeedersValuesNullKeepsOriginalOrder() {
        val list = listOf(fav("a"), fav("b"), fav("c"))
        assertEquals(list.map { it.id }, sortFavorites(list, FavoriteSort.SEEDERS_DESC).map { it.id })
        assertEquals(list.map { it.id }, sortFavorites(list, FavoriteSort.SIZE_DESC).map { it.id })
    }

    @Test
    fun numericComparatorHandlesNullNaNZeroAndNegatives() {
        assertEquals(0, compareNullableNumberDesc(null, null))
        assertEquals(0, compareNullableNumberDesc(null, Double.NaN))
        assertEquals(0, compareNullableNumberDesc(Double.NaN, Double.NaN))
        assertTrue("null 应排在 0 之后", compareNullableNumberDesc(null, 0.0) > 0)
        assertTrue("0 应排在 null 之前", compareNullableNumberDesc(0.0, null) < 0)
        assertTrue("NaN 应排在 0 之后", compareNullableNumberDesc(Double.NaN, 0.0) > 0)
        assertTrue("0 应排在 NaN 之前", compareNullableNumberDesc(0.0, Double.NaN) < 0)
        // 0 与负数都是有效数值：降序时 0 在 -5 之前，-5 仍在 null 之前。
        assertTrue(compareNullableNumberDesc(0.0, -5.0) < 0)
        assertTrue(compareNullableNumberDesc(-5.0, null) < 0)
        assertEquals(0, compareNullableNumberDesc(100.0, 100.0))
    }

    @Test
    fun sortingNeverDropsOrDuplicatesItems() {
        val list = listOf(
            fav("p", "张", size = 5L, seeders = 3),
            fav("q", "阿", size = null, seeders = null),
            fav("r", "apple", size = 0L, seeders = 0),
            fav("s", "Apple", size = 5L, seeders = 3),
            fav("t", "", size = null, seeders = 0),
        )
        FavoriteSort.entries.forEach { mode ->
            val sorted = sortFavorites(list, mode)
            assertEquals("$mode 不得丢失或重复条目", list.map { it.id }.sorted(), sorted.map { it.id }.sorted())
            assertEquals(list.size, sorted.size)
            assertTrue("$mode 对空列表应返回空列表", sortFavorites(emptyList(), mode).isEmpty())
        }
    }

    /* ============================== AppPrefs 持久化兼容 ============================== */

    @Test
    fun legacyPrefsJsonWithoutFavSortDefaultsToRecent() {
        assertEquals("recent", AppPrefs().favSort)
        // 模拟阶段 5 及更早版本落盘的 AppPrefs：没有 favSort 字段，其余字段仍能正常解码。
        val legacy = """{"themeMode":"DARK","pureBlack":true,"fontScale":1.25}"""
        val decoded = json.decodeFromString<AppPrefs>(legacy)
        assertEquals("recent", decoded.favSort)
        assertEquals(FavoriteSort.RECENT, FavoriteSort.fromPref(decoded.favSort))
        assertEquals(ThemeMode.DARK, decoded.themeMode)
        assertTrue(decoded.pureBlack)
        assertEquals(1.25f, decoded.fontScale, 0f)
        assertEquals(DEFAULT_ALL_SOURCE_IDS, decoded.enabledSources)
    }

    @Test
    fun favSortRoundTripsThroughPrefsJsonForAllModes() {
        FavoriteSort.entries.forEach { mode ->
            val encoded = json.encodeToString(AppPrefs(favSort = mode.prefValue))
            assertTrue(
                "favSort 应随 encodeDefaults 一起落盘：$encoded",
                encoded.contains("\"favSort\":\"${mode.prefValue}\""),
            )
            val decoded = json.decodeFromString<AppPrefs>(encoded)
            assertEquals(mode.prefValue, decoded.favSort)
            assertEquals(mode, FavoriteSort.fromPref(decoded.favSort))
        }
    }

    @Test
    fun unknownFavSortValueDoesNotBreakWholePrefsDecoding() {
        // favSort 用 String 存储：即便未来出现未知取值，也只回退排序方式，不会丢掉用户的其它设置。
        val decoded = json.decodeFromString<AppPrefs>("""{"favSort":"seeders_v2","themeMode":"LIGHT"}""")
        assertEquals("seeders_v2", decoded.favSort)
        assertEquals(ThemeMode.LIGHT, decoded.themeMode)
        assertEquals(FavoriteSort.RECENT, FavoriteSort.fromPref(decoded.favSort))
    }
}
