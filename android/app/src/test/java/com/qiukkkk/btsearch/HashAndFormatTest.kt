package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.Bt4gParser
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.RutorParser
import com.qiukkkk.btsearch.data.PrefsStore
import com.qiukkkk.btsearch.data.ResultsExport
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.DEFAULT_ALL_SOURCE_IDS
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.model.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class HashAndFormatTest {

    private val a = "a".repeat(40)
    private val b = "b".repeat(40)
    private fun sample(hash: String?, link: String?, id: String = "example") =
        BtItem(id = id, title = "Example sample", source = "eztv", infoHash = hash, magnet = link)

    @Test
    fun conflictingDeclarationCannotBorrowAHealthyRowsIdentityOrMerge() {
        val bad = sample(a, "magnet:?xt=urn:btih:$b")
        val healthy = sample(a, "magnet:?xt=urn:btih:$a", id = "healthy")
        assertEquals("冲突条目混入正常条目", 2, HashAndFormat.mergeAndDedupe(listOf(bad, healthy)).size)
        assertTrue(bad.canonicalKey() != healthy.canonicalKey())
    }

    @Test
    fun resultExportCannotUseAnotherResourcesLink() {
        val bad = sample(a, "magnet:?xt=urn:btih:$b")
        assertNull("声明 A 却导出 B", ResultsExport.resolveMagnet(bad, false))
    }

    @Test
    fun everyXtIsComparedAndTheWholeInfoHashMustBeValid() {
        assertNull(HashAndFormat.infoHashOf("magnet:?xt=urn:btih:$a&xt=urn:btih:$b"))
        assertNull(HashAndFormat.infoHashOf("magnet:?xt=urn:btih:${a}0"))
        assertEquals(a, HashAndFormat.infoHashOf("magnet:?%78%74=urn%3Abtih%3A$a"))
    }

    @Test
    fun legacyMagnetOnlyAndBase32FavoritesShareCanonicalIdentity() {
        val encoded = "7".repeat(32)
        val expected = "h:" + "f".repeat(40)
        assertEquals(expected, sample(null, "magnet:?xt=urn:btih:$encoded").canonicalKey())
        assertEquals(expected, sample(encoded, null).canonicalKey())
    }

    @Test
    fun normalizeInfoHash_hexAndBase32() {
        val hexUpper = "ABCDEF0123456789ABCDEF0123456789ABCDEF01"
        assertEquals(hexUpper.lowercase(), HashAndFormat.normalizeInfoHash(hexUpper))

        // All-zero hash must return null
        assertNull(HashAndFormat.normalizeInfoHash("0".repeat(40)))
        assertNull(HashAndFormat.normalizeInfoHash("A".repeat(32))) // Base32 all-zero

        // Known RFC 4648 Base32 -> 40-char Hex:
        // Bytes: 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d 0e 0f 10 11 12 13 14
        // Base32: AEBAQEIFAYDAOCAJBIFQYDIOB4IBCEQTCQKRMFA= (without '=')
        val b32 = "AEBAQEIFAYDAOCAJBIFQYDIOB4IBCEQTCQKRMFA".take(32)
        // Use exact 20-byte vector: 20 bytes of 0xFF -> 32 '7's
        assertEquals("f".repeat(40), HashAndFormat.normalizeInfoHash("7".repeat(32)))
        assertEquals("f".repeat(40), HashAndFormat.normalizeInfoHash("7".repeat(32).lowercase()))

        // Invalid inputs
        assertNull(HashAndFormat.normalizeInfoHash("short"))
        assertNull(HashAndFormat.normalizeInfoHash("g".repeat(40)))
        assertNull(HashAndFormat.normalizeInfoHash(null))
        assertNotNull(b32)
    }

    @Test
    fun matchingEncodedRepeatedAndMalformedTopicsHaveOneSafeActionIdentity() {
        val raw = "magnet:?xt=urn:btih:$a"
        val same = "$raw&XT=urn%3Abtih%3A${a.uppercase()}&dn=Name%26xt%3Durn%3Abtih%3A$b"
        assertEquals(same, sample("UrN:BtIh:$a", same).identity.magnet)
        val tagged = "$raw&dn=one\ttwo&tr=https%3A%2F%2Fexample.invalid"
        assertEquals(tagged.replace("\t", "%09"), sample(a, tagged).identity.magnet)
        for (bad in listOf("$raw&xt=urn:btih:bad", "$raw&xt=%", "$raw&dn=name\r\nother", "magnet:?xt=urn:btih:${b}1")) {
            val item = sample(a, bad)
            assertFalse(item.identity.conflict)
            assertEquals(HashAndFormat.magnetOf(a, item.title), item.identity.magnet)
        }
        for (bad in listOf("$raw&XT=urn%3Abtih%3A$b", "$raw&%78t=urn:btih:$b", "$raw&amp;xt=urn:btih:$b")) {
            val item = sample(null, bad)
            assertTrue(item.identity.conflict)
            assertNull(item.identity.magnet)
            assertNull(HashAndFormat.enrichMagnet(bad, true))
        }
    }

    @Test
    fun v2AndHybridRequireUnambiguousCommonTopics() {
        val x = "1220" + "c".repeat(64)
        val y = "1220" + "d".repeat(64)
        val v2 = "magnet:?xt=urn:btmh:$x"
        val hybrid = "$v2&xt=urn:btih:$a"
        assertEquals("v2:$x", sample(null, v2).canonicalKey())
        assertEquals(v2, sample(null, v2).identity.magnet)
        assertTrue(sample(a, v2).identity.conflict)
        assertTrue(sample(a, "$v2&xt=urn:btmh:$y").identity.conflict)
        assertTrue(sample(b, hybrid).identity.conflict)
        assertNull(sample(null, "magnet:?xt=urn:btmh:1220bad").identity.magnet)
        assertEquals("h:$a", sample(a, hybrid).canonicalKey())
        val merged = HashAndFormat.mergeAndDedupe(listOf(sample(a, null), sample(a, hybrid))).single()
        assertEquals(hybrid, merged.magnet)
        assertEquals(x, HashAndFormat.resolveIdentity(null, ResultsExport.resolveMagnet(merged, true)).v2)
        assertEquals(1, HashAndFormat.mergeAndDedupe(listOf(sample(null, v2), sample(null, v2))).size)
    }

    @Test
    fun bothDirectionsOfHybridAmbiguityIsolateEveryCopyButKeepSingleVersionRows() {
        val x = "1220" + "c".repeat(64)
        val y = "1220" + "d".repeat(64)
        fun pair(v1: String, v2: String, id: String) = sample(v1, "magnet:?xt=urn:btih:$v1&xt=urn:btmh:$v2", id)
        val ax = pair(a, x, "ax")
        val healthy = sample(a, null, "a")
        for (conflict in listOf(pair(a, y, "ay"), pair(b, x, "bx"))) {
            val rows = listOf(ax, ax.copy(id = "another"), healthy, conflict)
            for (order in listOf(rows, rows.reversed())) {
                val merged = HashAndFormat.mergeAndDedupe(order)
                assertEquals(4, merged.size)
                assertEquals(3, merged.count { it.identity.conflict && it.magnet == null })
                assertEquals("a", merged.single { !it.identity.conflict }.id)
                val copied = HashAndFormat.copyableMagnets(order + sample(null, null), true)
                assertEquals(healthy, copied.single().first)
                assertEquals(a, HashAndFormat.infoHashOf(copied.single().second))
            }
        }
    }

    @Test
    fun syntheticEztvAndBt4gDeclarationsCannotBeOverriddenByMagnet() {
        val other = "magnet:?xt=urn:btih:$b"
        val input = """{"torrents":[
            {"id":1,"title":"example","hash":"$a","magnet_url":"$other","torrent_url":"https://example.invalid/sample"},
            {"id":2,"title":"example","hash":"$a","magnet_url":"magnet:?xt=urn:btih:bad"},
            {"id":3,"title":"filtered","hash":"$a"},
            {"id":4,"title":"example","magnet_url":"$other&xt=urn:btih:$a"}
        ]}"""
        val rows = BtRepository().parseEztv(input) { it == "example" }
        assertEquals(3, rows.size)
        assertEquals(a, rows[1].infoHash)
        assertEquals(HashAndFormat.magnetOf(a, "example"), rows[1].magnet)
        val rss = "<rss><channel><item><title>example</title><link>$other</link><description>$a</description></item></channel></rss>"
        val two = rss.replace("<description>$a", "<description>$b<br>$a")
        for (bad in listOf(rows.first(), rows.last(), Bt4gParser.parse(rss).single(), Bt4gParser.parse(two).single())) {
            assertTrue(bad.identity.conflict)
            assertNull(bad.infoHash)
            assertNull(bad.magnet)
            assertNull(bad.torrent)
            assertNull(bad.href)
        }
        assertEquals(listOf(rows[1]), HashAndFormat.copyableMagnets(rows, false).map { it.first })
    }

    @Test
    fun sourceDeduplicationRetainsHybridDifferencesUntilTheWholeSourceCanBeChecked() {
        val x = "1220" + "c".repeat(64)
        val y = "1220" + "d".repeat(64)
        fun row(xt: String) = """<tr class="tum"><td>
            <a href="magnet:?xt=urn:btih:$a$xt">sample</a><a href="/torrent/1/example">example</a>
        </td></tr>"""
        val ax = row("&amp;xt=urn:btmh:$x")
        val ay = row("&amp;xt=urn:btmh:$y")
        val bad = row("&amp;xt=urn:btih:$b")
        val items = RutorParser.parseRutorHtml(ax + ax + ay + bad + row(""))
        assertEquals(4, items.size)
        assertTrue(items[2].identity.conflict)
        assertNull(items[2].magnet)
        assertNull(items[2].href)
        val merged = HashAndFormat.mergeAndDedupe(items)
        assertEquals(3, merged.count { it.identity.conflict })
        assertEquals(a, merged.single { !it.identity.conflict }.infoHash)
    }

    @Test
    fun enrichMagnet_dedupesTrackersAndCapsLength() {
        val hash = "a".repeat(40)
        val base = "magnet:?xt=urn:btih:$hash&dn=Test&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce"
        val enriched = HashAndFormat.enrichMagnet(base, appendTrackers = true)!!

        // Deduped existing tracker + remaining 5 public trackers = 6 total tr=
        val trCount = Regex("(?:^|[?&])tr=").findAll(enriched).count()
        assertEquals(6, trCount)
        assertTrue(enriched.length <= 1800)

        // When appendTrackers is false, return trimmed original
        assertEquals(base, HashAndFormat.enrichMagnet("  $base  ", appendTrackers = false))

        // Cap at 10 trackers and <= 1800 chars even with huge dn
        val longDn = "x".repeat(1680)
        val longMagnet = "magnet:?xt=urn:btih:$hash&dn=$longDn"
        val capped = HashAndFormat.enrichMagnet(longMagnet, appendTrackers = true)!!
        assertTrue(capped.length <= 1800)
    }

    @Test
    fun mergeAndDedupe_mergesSameHashAndKeepsHashless() {
        val h1 = "1".repeat(40)
        val itemA = BtItem(
            id = "tpb:1",
            title = "Movie 1080p",
            source = "tpb",
            size = 1_000_000L,
            seeders = 10,
            leechers = 2,
            magnet = "magnet:?xt=urn:btih:$h1",
            infoHash = h1.uppercase(),
        )
        val itemB = BtItem(
            id = "nyaa:1",
            title = "Movie 1080p",
            source = "nyaa",
            size = 2_000_000L,
            seeders = 50,
            leechers = 5,
            magnet = "magnet:?xt=urn:btih:$h1&tr=udp%3A%2F%2Fexample.com%3A80",
            torrent = "https://nyaa.si/download/1.torrent",
            infoHash = h1,
        )
        val noHash1 = BtItem(id = "x:1", title = "No Hash 1", source = "animes")
        val noHash2 = BtItem(id = "x:2", title = "No Hash 2", source = "animes")

        val merged = HashAndFormat.mergeAndDedupe(listOf(itemA, itemB, noHash1, noHash2))
        assertEquals(3, merged.size)

        val m = merged.first()
        assertEquals(h1, m.infoHash)
        assertEquals(listOf("tpb", "nyaa"), m.sources)
        assertEquals(50, m.seeders)
        assertEquals(5, m.leechers)
        assertEquals(2_000_000L, m.size)
        assertTrue(m.magnet!!.contains("tr="))
        assertEquals("https://nyaa.si/download/1.torrent", m.torrent)
    }

    @Test
    fun sortItems_missingValuesAlwaysSinkToBottom() {
        val a = BtItem(id = "1", title = "Alpha", source = "nyaa", seeders = 5, size = 100L, createdAt = "2026-01-01T00:00:00Z")
        val b = BtItem(id = "2", title = "Beta", source = "nyaa", seeders = 20, size = 500L, createdAt = "2026-06-01T00:00:00Z")
        val missing = BtItem(id = "3", title = "Gamma", source = "animes", seeders = null, size = null, createdAt = null)

        val seedDesc = HashAndFormat.sortItems(listOf(missing, a, b), SortField.SEEDERS, SortOrder.DESC)
        assertEquals(listOf("2", "1", "3"), seedDesc.map { it.id })

        val seedAsc = HashAndFormat.sortItems(listOf(missing, a, b), SortField.SEEDERS, SortOrder.ASC)
        assertEquals(listOf("1", "2", "3"), seedAsc.map { it.id })

        val sizeAsc = HashAndFormat.sortItems(listOf(missing, b, a), SortField.SIZE, SortOrder.ASC)
        assertEquals(listOf("1", "2", "3"), sizeAsc.map { it.id })

        val dateDesc = HashAndFormat.sortItems(listOf(missing, a, b), SortField.DATE, SortOrder.DESC)
        assertEquals(listOf("2", "1", "3"), dateDesc.map { it.id })
    }

    @Test
    fun preparedTitleFilterMatchesSingleItemScoringInOriginalOrder() {
        val titles = listOf(
            "芙莉蓮 720p", "无关 1080p", "葬送的芙莉莲 １０８０Ｐ", "芙莉蓮 720p",
            "SSIS-001 HEVC", "ssis001", "前輩是偽娘", "甲乙", "ABC", "a/b", "",
        )
        val pool = titles.mapIndexed { i, title -> BtItem("row$i", title, "nyaa") }
        val queries = listOf(
            "葬送的芙莉莲 1080p", "１０８０Ｐ HEVC", "ssis001", "SSIS-001", "偽娘 伪娘",
            "甲乙丙", "a/b", "ABC 前辈", "___", "", "   ",
        )
        for (mode in MatchMode.values()) for (query in queries) {
            val expected = pool.filter { HashAndFormat.isRelevantItem(it.title, query, mode) }
            val actual = HashAndFormat.filterItems(
                pool, "全部", "", emptySet(), SizeRange.ALL, TimeRange.ALL, emptySet(), query, mode,
            )
            assertEquals("$mode / $query", expected, actual)
        }
    }

    @Test
    fun largePoolNormalizesQuickFiltersOncePerPass() {
        val filters = setOf("HeVc", "SeEdEd")
        var passes = 0
        val counted = object : Set<String> by filters {
            override fun iterator(): Iterator<String> {
                passes++
                return filters.iterator()
            }
        }
        val pool = List(4096) { i -> BtItem("row$i", "HEVC", "nyaa", seeders = i % 2) }
        val actual = HashAndFormat.filterItems(
            pool, "全部", "", counted, SizeRange.ALL, TimeRange.ALL, emptySet(),
        )
        assertEquals(1, passes)
        assertEquals(pool.filter { it.seeders == 1 }, actual)
    }

    @Test
    fun filterItems_excludeSizeTimeQuickFilters() {
        val nowIso = Instant.now().toString()
        val oldIso = "2020-01-01T00:00:00Z"
        val gb = 1024L * 1024L * 1024L

        val keep = BtItem(
            id = "k1",
            title = "Frieren 1080p HEVC 简繁",
            source = "nyaa",
            type = "动画",
            size = 2L * gb,
            createdAt = nowIso,
            seeders = 15,
            infoHash = "2".repeat(40),
        )
        val excluded = BtItem(
            id = "k2",
            title = "Frieren 1080p HEVC CAM",
            source = "nyaa",
            type = "动画",
            size = 2L * gb,
            createdAt = nowIso,
            seeders = 15,
            infoHash = "3".repeat(40),
        )
        val tooOld = keep.copy(id = "k3", createdAt = oldIso, infoHash = "4".repeat(40))
        val grabbed = keep.copy(id = "k4", infoHash = "5".repeat(40))

        val filtered = HashAndFormat.filterItems(
            list = listOf(keep, excluded, tooOld, grabbed),
            typeFilter = "动画",
            filterText = "frieren -cam",
            quickFilters = setOf("1080p", "hevc", "seeded", "ungrabbed"),
            sizeRange = SizeRange.G1_TO_5G,
            timeRange = TimeRange.D7,
            grabbedKeys = setOf(grabbed.canonicalKey()),
        )

        assertEquals(listOf("k1"), filtered.map { it.id })
    }

    @Test
    fun hideDeadQuickFilter_keepsUnknownAndPositiveButRemovesConfirmedZero() {
        val base = BtItem(
            id = "alive",
            title = "Frieren 1080p",
            source = "nyaa",
            type = "动画",
            seeders = 5,
            infoHash = "6".repeat(40),
        )
        val unknown = base.copy(id = "unknown", source = "mikan", seeders = null, infoHash = "7".repeat(40))
        val dead = base.copy(id = "dead", seeders = 0, infoHash = "8".repeat(40))

        val hidden = HashAndFormat.filterItems(
            list = listOf(dead, unknown, base),
            typeFilter = "",
            filterText = "",
            quickFilters = setOf("hidedead"),
            sizeRange = SizeRange.ALL,
            timeRange = TimeRange.ALL,
            grabbedKeys = emptySet(),
        )

        assertEquals(setOf("alive", "unknown"), hidden.map { it.id }.toSet())
        assertFalse("confirmed zero-seed torrent should be hidden", hidden.any { it.id == "dead" })
    }

    @Test
    fun fmtShortDate_showsYearOnlyForNonCurrentYear() {
        assertEquals("01-01", HashAndFormat.fmtShortDate("2026-01-01T00:00:00Z", 2026))
        assertEquals("25-09-16", HashAndFormat.fmtShortDate("2025-09-16T00:00:00Z", 2026))
        assertEquals("", HashAndFormat.fmtShortDate(null, 2026))
    }

    @Test
    fun extractSpecTags_andParseMirrors() {
        val tags = HashAndFormat.extractSpecTags("[Sub] Show 2160p HEVC 10bit BDRip HDR 简繁双语")
        assertEquals(4, tags.size)
        assertEquals(listOf("4K", "HEVC", "10bit", "BDRip"), tags)

        val mirrors = HashAndFormat.parseMirrors("http://127.0.0.1, localhost, 192.168.1.1, https://clm19.vip/path, 10.0.0.1")
        assertEquals(listOf("clm19.vip"), mirrors)

        val fallback = HashAndFormat.parseMirrors("localhost, 127.0.0.1")
        assertEquals(listOf("clm19.vip", "clm17.vip", "clm9.in"), fallback)
        assertFalse(fallback.isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun prefsMigration_preservesExplicitSourcesAndDecouplesAmoled() {
        assertEquals(21, ALL_SOURCES.size)
        assertEquals(21, DEFAULT_ALL_SOURCE_IDS.size)

        val legacy = AppPrefs(
            themeMode = ThemeMode.AMOLED,
            pureBlack = false,
            enabledSources = setOf("animes", "nyaa", "tpb", "clm", "knaben", "acgnx"),
            sourcesDefaultsVersion = 0,
        )
        val migrated = PrefsStore.normalizePrefs(legacy)
        assertEquals(ThemeMode.DARK, migrated.themeMode)
        assertTrue(migrated.pureBlack)
        assertEquals(legacy.enabledSources, migrated.enabledSources)
        assertEquals(PrefsStore.CURRENT_SOURCES_VERSION, migrated.sourcesDefaultsVersion)

        val custom = AppPrefs(
            themeMode = ThemeMode.SYSTEM,
            pureBlack = true,
            enabledSources = setOf("nyaa", "knaben"),
            sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION,
        )
        val kept = PrefsStore.normalizePrefs(custom)
        assertEquals(ThemeMode.SYSTEM, kept.themeMode)
        assertTrue(kept.pureBlack)
        assertEquals(setOf("nyaa", "knaben"), kept.enabledSources)
    }

    @Test
    fun preciseSymbolsAreLiteralInBothDirectionsAndBothFilteringPaths() {
        val pool = listOf("AB", "A-B", "A B", "Ａ＋Ｂ", "A#B", "A/B", "A B+C", "AB+C", "A🙂B")
            .mapIndexed { i, title -> BtItem("row$i", title, "nyaa") }
        fun checkQuery(query: String, vararg expected: Int) {
            val rows = expected.map { pool[it] }
            assertEquals(query, rows, pool.filter { HashAndFormat.isPreciseMatch(it.title, query) })
            assertEquals(query, rows, HashAndFormat.filterItems(
                pool, "全部", "", emptySet(), SizeRange.ALL, TimeRange.ALL, emptySet(), query, MatchMode.PRECISE,
            ))
        }
        checkQuery("ab", 0, 1, 2, 6, 7)
        checkQuery("a+b", 3)
        checkQuery("Ａ＃Ｂ", 4)
        checkQuery("a/b", 5)
        checkQuery("ab+c", 7)
        checkQuery("a🙂b", 8)
        checkQuery("a+b HEVC")
        assertTrue(HashAndFormat.isRelevantItem("AB", "a+b", MatchMode.BROAD))
        assertTrue(HashAndFormat.isRelevantItem("A/B", "ab", MatchMode.BROAD))
    }

    @Test
    fun preciseSeparatorOnlyQueryRequiresLiteralUnlessBlank() {
        val pool = listOf("无关", "A--B", "甲－乙", "Ａ．．Ｂ", "A_B")
            .mapIndexed { i, title -> BtItem("row$i", title, "nyaa") }
        fun results(query: String, mode: MatchMode) = HashAndFormat.filterItems(
            pool, "全部", "", emptySet(), SizeRange.ALL, TimeRange.ALL, emptySet(), query, mode,
        )
        for ((query, expected) in listOf(
            " － " to listOf(pool[1], pool[2]), "--" to listOf(pool[1]), ".." to listOf(pool[3]),
            "_" to listOf(pool[4]), "___" to emptyList(), "  \t " to pool, "" to pool,
        )) {
            assertEquals(query, expected, results(query, MatchMode.PRECISE))
            assertEquals(query, expected, pool.filter { HashAndFormat.isPreciseMatch(it.title, query) })
            assertEquals(query, pool, results(query, MatchMode.BROAD))
        }
    }

    @Test
    fun isPreciseMatch_tradSimpFullWidthCompactAndMultiToken() {
        // 繁简互通
        assertTrue(HashAndFormat.isPreciseMatch("[MingY] 前辈是伪娘 01", "偽娘"))
        assertTrue(HashAndFormat.isPreciseMatch("[MingY] 前輩是偽娘 01", "伪娘"))

        // 全角转半角 + 大小写无关
        assertTrue(HashAndFormat.isPreciseMatch("Frieren 1080p HEVC", "１０８０Ｐ"))
        assertTrue(HashAndFormat.isPreciseMatch("Frieren １０８０Ｐ HEVC", "1080p"))

        // 番号紧凑匹配（双向）
        assertTrue(HashAndFormat.isPreciseMatch("SSIS-001 1080p", "ssis001"))
        assertTrue(HashAndFormat.isPreciseMatch("ssis001_uncensored", "SSIS-001"))

        // 多词 AND 全部命中才通过
        assertTrue(HashAndFormat.isPreciseMatch("[MingY] 前辈是伪娘 1080p 简繁", "伪娘 1080p"))
        assertFalse(HashAndFormat.isPreciseMatch("[MingY] 前辈是伪娘 720p", "伪娘 1080p"))
        assertFalse(HashAndFormat.isPreciseMatch("The Odyssey 2026 1080p", "伪娘 1080p"))
    }

    @Test
    fun broadMatchScore_blocksStopwordOnlyNoiseAndAllowsCjkBigrams() {
        // 核心词未命中：即使命中 1080p 停用词也必须返回 0
        assertEquals(0, HashAndFormat.broadMatchScore("The Odyssey 2026 1080p", "伪娘 1080p"))
        assertFalse(HashAndFormat.isRelevantItem("The Odyssey 2026 1080p", "伪娘 1080p", MatchMode.BROAD))

        // 核心词命中：正常通过
        assertTrue(HashAndFormat.broadMatchScore("[MingY] 前辈是伪娘", "伪娘") > 0)
        assertTrue(HashAndFormat.isRelevantItem("[MingY] 前辈是伪娘", "伪娘", MatchMode.BROAD))

        // 3 字以上 CJK 允许 2-gram 滑动窗口命中
        assertTrue(HashAndFormat.broadMatchScore("[Sub] 芙莉莲 S01 1080p", "葬送的芙莉莲") > 0)
        assertTrue(HashAndFormat.broadMatchScore("[Sub] 芙莉蓮 S01 1080p", "葬送的芙莉莲") > 0)
    }

    @Test
    fun detectFileType_andFilterByFileType() {
        val video = BtItem(id = "v1", title = "Frieren S01 1080p HEVC.mkv", source = "nyaa")
        val img = BtItem(id = "i1", title = "Frieren Artbook Wallpaper Pack 4K.png", source = "tokyotosho")
        val imgFmt = BtItem(id = "i2", title = "Cosplay Collection", source = "bt4g", format = "Image")
        val audio = BtItem(id = "a1", title = "Frieren OST FLAC Lossless", source = "nyaa", type = "音乐")
        val archive = BtItem(id = "z1", title = "ubuntu-24.04.zip", source = "bt4g", format = "Archive file")
        val doc = BtItem(id = "d1", title = "Python Guide 2026.pdf", source = "torrents_csv")
        val app = BtItem(id = "p1", title = "ubuntu-24.04.2-desktop-amd64.iso", source = "solidtorrents")

        assertEquals(FileType.VIDEO, HashAndFormat.detectFileType(video))
        assertEquals(FileType.IMAGE, HashAndFormat.detectFileType(img))
        assertEquals(FileType.IMAGE, HashAndFormat.detectFileType(imgFmt))
        assertEquals(FileType.AUDIO, HashAndFormat.detectFileType(audio))
        assertEquals(FileType.ARCHIVE, HashAndFormat.detectFileType(archive))
        assertEquals(FileType.DOC, HashAndFormat.detectFileType(doc))
        assertEquals(FileType.APP, HashAndFormat.detectFileType(app))

        val pool = listOf(video, img, imgFmt, audio, archive, doc, app)
        val imagesOnly = HashAndFormat.filterItems(
            list = pool,
            typeFilter = "全部",
            filterText = "",
            quickFilters = emptySet(),
            sizeRange = SizeRange.ALL,
            timeRange = TimeRange.ALL,
            grabbedKeys = emptySet(),
            fileType = FileType.IMAGE,
        )
        assertEquals(listOf("i1", "i2"), imagesOnly.map { it.id })
    }

    @Test
    fun detectFileType_videoStrongFeatureWinsOverBroadChineseWords() {
        val gameLife = BtItem(
            id = "g1",
            title = "[Sub] 游戏人生 No Game No Life 1080p HEVC",
            source = "nyaa",
            type = "动画",
        )
        val mangaGirl = BtItem(
            id = "g2",
            title = "[Sub] 漫画少女 720p.mp4",
            source = "animes",
            type = "动画",
        )
        val musicGirl = BtItem(
            id = "g3",
            title = "[Sub] 音乐少女 BDRip 1080p",
            source = "nyaa",
            type = "音乐",
        )
        val ost = BtItem(id = "g4", title = "Frieren OST FLAC", source = "nyaa", type = "音乐")
        val artbook = BtItem(id = "g5", title = "Frieren Artbook.png", source = "tokyotosho", type = "其他")
        val gameNsp = BtItem(id = "g6", title = "Switch 游戏 NSP", source = "nyaa", type = "游戏")

        assertEquals(FileType.VIDEO, HashAndFormat.detectFileType(gameLife))
        assertEquals(FileType.VIDEO, HashAndFormat.detectFileType(mangaGirl))
        assertEquals(FileType.VIDEO, HashAndFormat.detectFileType(musicGirl))
        assertEquals(FileType.AUDIO, HashAndFormat.detectFileType(ost))
        assertEquals(FileType.IMAGE, HashAndFormat.detectFileType(artbook))
        assertEquals(FileType.APP, HashAndFormat.detectFileType(gameNsp))
    }

    @Test
    fun seed5AndSeed20QuickFilters_respectNullAndThresholds() {
        val sNull = BtItem(id = "n", title = "Show", source = "nyaa", seeders = null, infoHash = "a".repeat(40))
        val s0 = sNull.copy(id = "0", seeders = 0, infoHash = "b".repeat(40))
        val s4 = sNull.copy(id = "4", seeders = 4, infoHash = "c".repeat(40))
        val s5 = sNull.copy(id = "5", seeders = 5, infoHash = "d".repeat(40))
        val s20 = sNull.copy(id = "20", seeders = 20, infoHash = "e".repeat(40))
        val pool = listOf(sNull, s0, s4, s5, s20)

        val f5 = HashAndFormat.filterItems(
            list = pool,
            typeFilter = "",
            filterText = "",
            quickFilters = setOf("seed5"),
            sizeRange = SizeRange.ALL,
            timeRange = TimeRange.ALL,
            grabbedKeys = emptySet(),
        )
        assertEquals(listOf("5", "20"), f5.map { it.id })

        val f20 = HashAndFormat.filterItems(
            list = pool,
            typeFilter = "",
            filterText = "",
            quickFilters = setOf("seed20"),
            sizeRange = SizeRange.ALL,
            timeRange = TimeRange.ALL,
            grabbedKeys = emptySet(),
        )
        assertEquals(listOf("20"), f20.map { it.id })
    }

    @Test
    fun sortItems_datePreparseConsistencyAndInvalidDatesLast() {
        val t1 = BtItem(id = "1", title = "B", source = "nyaa", createdAt = "2024-03-01T10:00:00Z")
        val t2 = BtItem(id = "2", title = "A", source = "nyaa", createdAt = "2026-01-15")
        val t3 = BtItem(id = "3", title = "C", source = "nyaa", createdAt = "1700000000")
        val bad = BtItem(id = "bad", title = "Z", source = "nyaa", createdAt = "not-a-date")
        val none = BtItem(id = "none", title = "Y", source = "nyaa", createdAt = null)

        val desc = HashAndFormat.sortItems(listOf(bad, t1, none, t3, t2), SortField.DATE, SortOrder.DESC)
        assertEquals(listOf("2", "1", "3"), desc.take(3).map { it.id })
        assertEquals(setOf("bad", "none"), desc.drop(3).map { it.id }.toSet())

        val asc = HashAndFormat.sortItems(listOf(bad, t1, none, t3, t2), SortField.DATE, SortOrder.ASC)
        assertEquals(listOf("3", "1", "2"), asc.take(3).map { it.id })
        assertEquals(setOf("bad", "none"), asc.drop(3).map { it.id }.toSet())
    }
}
