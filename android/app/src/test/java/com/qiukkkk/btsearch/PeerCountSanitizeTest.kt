package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.peerVal
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.TimeRange
import com.qiukkkk.btsearch.ui.screens.FavoritePeerDisplay
import com.qiukkkk.btsearch.ui.screens.FavoriteSort
import com.qiukkkk.btsearch.ui.screens.favoritePeerDisplay
import com.qiukkkk.btsearch.ui.screens.favoriteSeederBadgeText
import com.qiukkkk.btsearch.ui.screens.filterAndSortFavorites
import com.qiukkkk.btsearch.ui.screens.sortFavorites
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 8 回归：做种/下载数溢出一律视为未知（null），不得污染排序、≥5/≥20 种、隐藏死种与「有种」筛选。
 */
class PeerCountSanitizeTest {

    private val json = Json { isLenient = true }

    private fun item(id: String, title: String, hashChar: Char, seeders: Int?, leechers: Int? = null): BtItem =
        BtItem(
            id = id,
            title = title,
            source = "solidtorrents",
            seeders = seeders,
            leechers = leechers,
            infoHash = hashChar.toString().repeat(40),
        )

    private fun filterIds(items: List<BtItem>, quickFilter: String): Set<String> = HashAndFormat.filterItems(
        list = items,
        typeFilter = "",
        filterText = "",
        quickFilters = setOf(quickFilter),
        sizeRange = SizeRange.ALL,
        timeRange = TimeRange.ALL,
        grabbedKeys = emptySet(),
    ).map { it.id }.toSet()

    @Test
    fun sanitizePeers_rejectsNegativeOverLimitAndOverflow() {
        assertNull(HashAndFormat.sanitizePeers(null))
        assertNull(HashAndFormat.sanitizePeers(-1))
        assertNull(HashAndFormat.sanitizePeers(-5))
        assertNull(HashAndFormat.sanitizePeers(-31))
        assertNull(HashAndFormat.sanitizePeers(Int.MIN_VALUE))
        assertNull(HashAndFormat.sanitizePeers(10_000_001))
        assertNull(HashAndFormat.sanitizePeers(Int.MAX_VALUE))

        // ~2^32 的溢出值必须以 Long 原值校验，不能先 toInt() 截断成 31/28 等合法小正数。
        assertNull(HashAndFormat.sanitizePeersWide(4_294_967_327L))
        assertNull(HashAndFormat.sanitizePeersWide(4_294_967_324L))
        assertNull(HashAndFormat.sanitizePeersWide(10_000_001L))
        assertNull(HashAndFormat.sanitizePeersWide(-1L))
        assertNull(HashAndFormat.sanitizePeersWide(Long.MAX_VALUE))
    }

    @Test
    fun sanitizePeers_keepsZeroAndValidBoundaryCounts() {
        for (v in listOf(0, 1, 5, 20, 10_000_000)) {
            assertEquals(v, HashAndFormat.sanitizePeers(v))
        }
        assertEquals(0, HashAndFormat.sanitizePeersWide(0L))
        assertEquals(20, HashAndFormat.sanitizePeersWide(20L))
        assertEquals(10_000_000, HashAndFormat.sanitizePeersWide(10_000_000L))
    }

    @Test
    fun parsePeerText_acceptsOnlyPlainNonNegativeIntegerText() {
        assertEquals(0, HashAndFormat.parsePeerText("0"))
        assertEquals(42, HashAndFormat.parsePeerText("42"))
        assertEquals(42, HashAndFormat.parsePeerText(" 42 "))
        assertEquals(5, HashAndFormat.parsePeerText("05"))
        assertEquals(10_000_000, HashAndFormat.parsePeerText("10000000"))

        assertNull(HashAndFormat.parsePeerText(null))
        assertNull(HashAndFormat.parsePeerText(""))
        assertNull(HashAndFormat.parsePeerText("   "))
        assertNull(HashAndFormat.parsePeerText("-1"))
        assertNull(HashAndFormat.parsePeerText("-5"))
        assertNull(HashAndFormat.parsePeerText("10_000_001"))
        assertNull(HashAndFormat.parsePeerText("12.5"))
        assertNull(HashAndFormat.parsePeerText("3.0"))
        assertNull(HashAndFormat.parsePeerText("1e3"))
        assertNull(HashAndFormat.parsePeerText("0x10"))
        assertNull(HashAndFormat.parsePeerText("abc"))
        assertNull(HashAndFormat.parsePeerText("12 peers"))
        assertNull(HashAndFormat.parsePeerText("4294967327"))
        assertNull(HashAndFormat.parsePeerText("99999999999999999999999999"))
    }

    @Test
    fun peerVal_jsonBoundsForOverflowNegativeFloatAndStringNumbers() {
        val obj = json.parseToJsonElement(
            """
            {
              "big": 4294967327,
              "big2": 4294967324,
              "intMax": 2147483647,
              "over": 10000001,
              "max": 10000000,
              "neg": -5,
              "negOne": -1,
              "zero": 0,
              "five": 5,
              "float": 12.5,
              "floatInt": 3.0,
              "sci": 1e10,
              "flag": true,
              "nil": null,
              "strInt": "42",
              "strTrim": " 7 ",
              "strBig": "4294967327",
              "strNeg": "-2",
              "strFloat": "1.5",
              "strJunk": "abc",
              "strHuge": "9999999999999999999999",
              "nested": {"v": 1},
              "arr": [1]
            }
            """.trimIndent()
        ).jsonObject

        // 2^32+ 超出 Int：按 Long 原值判断超限 → null，绝不截断成 31/28。
        assertNull(obj.peerVal("big"))
        assertNull(obj.peerVal("big2"))
        assertNull(obj.peerVal("intMax"))
        assertNull(obj.peerVal("over"))
        assertNull(obj.peerVal("neg"))
        assertNull(obj.peerVal("negOne"))

        // 0 与合法范围保留。
        assertEquals(0, obj.peerVal("zero"))
        assertEquals(5, obj.peerVal("five"))
        assertEquals(10_000_000, obj.peerVal("max"))

        // 浮点（含 3.0）、科学计数法、布尔、null、对象/数组一律不接受。
        assertNull(obj.peerVal("float"))
        assertNull(obj.peerVal("floatInt"))
        assertNull(obj.peerVal("sci"))
        assertNull(obj.peerVal("flag"))
        assertNull(obj.peerVal("nil"))
        assertNull(obj.peerVal("nested"))
        assertNull(obj.peerVal("arr"))
        assertNull(obj.peerVal("missingKey"))

        // 字符串形式：仅纯十进制非负整数可接受，溢出/负数/小数/乱码/超 Long → null。
        assertEquals(42, obj.peerVal("strInt"))
        assertEquals(7, obj.peerVal("strTrim"))
        assertNull(obj.peerVal("strBig"))
        assertNull(obj.peerVal("strNeg"))
        assertNull(obj.peerVal("strFloat"))
        assertNull(obj.peerVal("strJunk"))
        assertNull(obj.peerVal("strHuge"))

        // 直接对 JsonPrimitive 落库值（Long 原值）校验。
        assertNull(HashAndFormat.parsePeerJson(JsonPrimitive(4_294_967_327L)))
        assertNull(HashAndFormat.parsePeerJson(JsonPrimitive(-1)))
        assertNull(HashAndFormat.parsePeerJson(JsonPrimitive(12.5)))
        assertNull(HashAndFormat.parsePeerJson(null))
        assertEquals(0, HashAndFormat.parsePeerJson(JsonPrimitive(0)))
        assertEquals(50, HashAndFormat.parsePeerJson(JsonPrimitive("50")))
    }

    @Test
    fun mergeAndDedupe_sanitizesPeerCountsBeforeMerging() {
        val hash = "a".repeat(40)
        val broken = BtItem(
            id = "broken",
            title = "Broken Peer Counts",
            source = "solidtorrents",
            seeders = -1,
            leechers = 10_000_001,
            infoHash = hash,
        )
        val healthy = BtItem(
            id = "healthy",
            title = "Broken Peer Counts",
            source = "bitsearch",
            seeders = 7,
            leechers = 0,
            infoHash = hash,
        )
        val merged = HashAndFormat.mergeAndDedupe(listOf(broken, healthy))
        assertEquals(1, merged.size)
        assertEquals(7, merged.first().seeders)
        assertEquals(0, merged.first().leechers)

        // 仅含异常值的条目：合并后为 null（未知），而不是负值/超限值。
        val onlyBroken = HashAndFormat.mergeAndDedupe(
            listOf(
                item("overflow", "Overflow", 'b', Int.MAX_VALUE, -5),
                item("overCap", "Over Cap", 'c', 10_000_001, 11_000_000),
            )
        )
        assertEquals(listOf(null, null), onlyBroken.map { it.seeders })
        assertEquals(listOf(null, null), onlyBroken.map { it.leechers })

        // 无 hash 的条目同样在合并时清洗。
        val noHash = BtItem(id = "noHash", title = "No Hash", source = "mikan", seeders = -1, leechers = Int.MAX_VALUE)
        val cleanedNoHash = HashAndFormat.mergeAndDedupe(listOf(noHash)).single()
        assertNull(cleanedNoHash.seeders)
        assertNull(cleanedNoHash.leechers)
    }

    @Test
    fun normalizedPeerCounts_doNotPolluteSortingOrQuickFilters() {
        val raw = listOf(
            item("max", "A-Max", '1', 10_000_000),
            item("alive50", "B-Alive50", '2', 50),
            item("five", "C-Five", '3', 5),
            item("four", "D-Four", '4', 4),
            item("zero", "E-Zero", '5', 0),
            item("neg", "F-Neg", '6', -5),
            item("huge", "G-Huge", '7', Int.MAX_VALUE),
            item("overCap", "H-OverCap", '8', 10_000_001),
            item("unknown", "I-Unknown", '9', null),
        )
        val merged = HashAndFormat.mergeAndDedupe(raw)
        assertEquals(9, merged.size)

        val byId = merged.associateBy { it.id }
        assertEquals(10_000_000, byId.getValue("max").seeders)
        assertEquals(50, byId.getValue("alive50").seeders)
        assertEquals(5, byId.getValue("five").seeders)
        assertEquals(4, byId.getValue("four").seeders)
        assertEquals(0, byId.getValue("zero").seeders)
        assertNull(byId.getValue("neg").seeders)
        assertNull(byId.getValue("huge").seeders)
        assertNull(byId.getValue("overCap").seeders)
        assertNull(byId.getValue("unknown").seeders)

        // 做种数降序：只保留合法正数在前；溢出/负数归一为 null 后与未知一起沉底，绝不排在 10_000_000 之前。
        val desc = HashAndFormat.sortItems(merged, SortField.SEEDERS, SortOrder.DESC)
        assertEquals(listOf("max", "alive50", "five", "four", "zero"), desc.take(5).map { it.id })
        assertEquals(setOf("neg", "huge", "overCap", "unknown"), desc.drop(5).map { it.id }.toSet())
        assertEquals("max", desc.first().id)
        assertTrue("null（含溢出/负值）必须排在所有合法值之后", desc.drop(5).all { it.seeders == null })

        // 做种数升序：0 是合法最小值排最前，null 仍沉底；负数不会插到 0 前面。
        val asc = HashAndFormat.sortItems(merged, SortField.SEEDERS, SortOrder.ASC)
        assertEquals(listOf("zero", "four", "five", "alive50", "max"), asc.take(5).map { it.id })
        assertEquals(setOf("neg", "huge", "overCap", "unknown"), asc.drop(5).map { it.id }.toSet())

        // 「有种」：仅合法正数；0、null、溢出/负值均不算。
        assertEquals(setOf("max", "alive50", "five", "four"), filterIds(merged, "seeded"))

        // ≥5 种：合法 4 种被排除；溢出/负值归一为 null 后也不满足 ≥5。
        assertEquals(setOf("max", "alive50", "five"), filterIds(merged, "seed5"))

        // ≥20 种：只有合法的高做种条目。
        assertEquals(setOf("max", "alive50"), filterIds(merged, "seed20"))

        // 隐藏死种：只剔除明确的 0；未知/溢出/负值归一为 null 后保留，不会误伤或误报为高做种。
        assertEquals(
            setOf("max", "alive50", "five", "four", "neg", "huge", "overCap", "unknown"),
            filterIds(merged, "hidedead"),
        )
    }

    @Test
    fun legacyFavoritePeerValues_areSanitizedForDisplayWithoutRewritingStoredFavorites() {
        val overflow = item("legacy-overflow", "Legacy Overflow", 'a', Int.MAX_VALUE, 10_000_001)
        val negative = item("legacy-negative", "Legacy Negative", 'b', -5, -1)
        val valid = item("legacy-valid", "Legacy Valid", 'c', 50, 7)
        val zero = item("legacy-zero", "Legacy Zero", 'd', 0, 0)
        val missing = item("legacy-missing", "Legacy Missing", 'e', null, null)

        // 展示用只读归一：旧收藏的溢出/负数值视为 null；合法值与 0 保留。
        assertEquals(FavoritePeerDisplay(null, null), favoritePeerDisplay(overflow))
        assertEquals(FavoritePeerDisplay(null, null), favoritePeerDisplay(negative))
        assertEquals(FavoritePeerDisplay(50, 7), favoritePeerDisplay(valid))
        assertEquals(FavoritePeerDisplay(0, 0), favoritePeerDisplay(zero))
        assertEquals(FavoritePeerDisplay(null, null), favoritePeerDisplay(missing))

        // 做种徽标：溢出/负数/0/缺失不显示（null），只有合法正值才显示 "↑N"。
        assertNull(favoriteSeederBadgeText(overflow))
        assertNull(favoriteSeederBadgeText(negative))
        assertNull(favoriteSeederBadgeText(zero))
        assertNull(favoriteSeederBadgeText(missing))
        assertEquals("↑50", favoriteSeederBadgeText(valid))
        assertEquals("↑5", favoriteSeederBadgeText(valid.copy(id = "valid5", seeders = 5)))
        assertEquals("↑10000000", favoriteSeederBadgeText(valid.copy(id = "validMax", seeders = 10_000_000)))

        // 只读归一：旧收藏对象本身的 seeders/leechers 原值保持不变，不回写存储。
        assertEquals(Int.MAX_VALUE, overflow.seeders)
        assertEquals(10_000_001, overflow.leechers)
        assertEquals(-5, negative.seeders)
        assertEquals(-1, negative.leechers)
    }

    @Test
    fun legacyFavorites_overflowAndNegativeSeedersSinkInSortingWithoutRewrite() {
        val negative = item("negative", "Legacy Negative", 'a', -5)
        val overflow = item("overflow", "Legacy Overflow", 'b', Int.MAX_VALUE)
        val overCap = item("overCap", "Legacy OverCap", 'c', 10_000_001)
        val unknown = item("unknown", "Legacy Unknown", 'd', null)
        val zero = item("zero", "Legacy Zero", 'e', 0)
        val small = item("small", "Legacy Small", 'f', 7)
        val alive = item("alive", "Legacy Alive", 'g', 50)
        val legacy = listOf(negative, overflow, overCap, unknown, zero, small, alive)

        // 做种数降序：合法值 50 / 7 / 0 在前；旧收藏的负数/溢出/超限归一为 null 后与未知一起沉底（并列保持原顺序）。
        val sorted = sortFavorites(legacy, FavoriteSort.SEEDERS_DESC)
        assertEquals(
            listOf("alive", "small", "zero", "negative", "overflow", "overCap", "unknown"),
            sorted.map { it.id },
        )
        assertTrue(sorted.indexOfFirst { it.id == "alive" } < sorted.indexOfFirst { it.id == "overflow" })
        assertTrue(sorted.indexOfFirst { it.id == "small" } < sorted.indexOfFirst { it.id == "overflow" })

        // 收藏筛选入口走同一排序策略，结果一致。
        assertEquals(
            sorted.map { it.id },
            filterAndSortFavorites(legacy, "", FavoriteSort.SEEDERS_DESC).map { it.id },
        )
        assertEquals(
            listOf("alive", "small", "zero", "negative", "overflow", "overCap", "unknown"),
            filterAndSortFavorites(legacy, "Legacy", FavoriteSort.SEEDERS_DESC).map { it.id },
        )

        // 排序只读展示，不改写旧收藏对象中的原始异常值（等待用户重新收藏/刷新数据时才可能更新）。
        assertEquals(-5, legacy.first { it.id == "negative" }.seeders)
        assertEquals(Int.MAX_VALUE, legacy.first { it.id == "overflow" }.seeders)
        assertEquals(10_000_001, legacy.first { it.id == "overCap" }.seeders)
        assertNull(legacy.first { it.id == "unknown" }.seeders)
    }
}
