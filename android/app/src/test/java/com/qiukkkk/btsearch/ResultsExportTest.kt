package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.ResultsExport
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * 阶段 12 纯逻辑回归：导出当前筛选结果（UTF-8 .txt）的文本格式化。
 *
 * 覆盖：全量条目与传入顺序（不是视口）、头部实际状态、搜索中范围说明、字段格式与缺省、
 * 做种/下载清洗与 0 保留、magnet 优先/回退/占位、Tracker 开关与回调、标题控制字符折叠、
 * 空结果文案、时间与文件名、纯函数确定性（不修改输入）。
 */
class ResultsExportTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val epoch: Long =
        LocalDateTime.of(2026, 1, 2, 3, 4, 5).atZone(zone).toInstant().toEpochMilli()

    private fun request(
        transform: (ResultsExport.Request) -> ResultsExport.Request = { it },
    ): ResultsExport.Request = transform(
        ResultsExport.Request(
            exportedAtMillis = epoch,
            query = "Dune",
            appendTrackers = false,
            zoneId = zone,
        )
    )

    private fun item(
        title: String,
        source: String = "nyaa",
        type: String = "电影",
        size: Long? = 5L * 1024L * 1024L * 1024L,
        seeders: Int? = 0,
        leechers: Int? = 0,
        createdAt: String? = LOCAL_NOON_ISO,
        magnet: String? = null,
        infoHash: String? = HASH_A,
    ): BtItem = BtItem(
        id = "id-$title",
        title = title,
        source = source,
        type = type,
        size = size,
        seeders = seeders,
        leechers = leechers,
        createdAt = createdAt,
        magnet = magnet,
        infoHash = infoHash,
    )

    @Test
    fun exportsAllPassedItemsInOrder_notViewport() {
        val items = listOf(
            item("Second-In-Sort", infoHash = HASH_B),
            item("First-In-Sort", infoHash = HASH_A, magnet = "magnet:?xt=urn:btih:$HASH_B"),
            item("Third-In-Sort", infoHash = null, magnet = null),
            item("Fourth-In-Sort", infoHash = HASH_A),
        )
        val text = ResultsExport.format(request(), items)

        assertTrue(text.startsWith("BT搜索结果导出\n"))
        assertTrue(text.contains("结果条数：4\n"))
        assertTrue(text.contains("范围：当前筛选与排序后的全部已加载结果（共 4 条）\n"))

        // 传入顺序即列表当前筛选与排序后的顺序：原文是什么顺序，导出就是什么顺序。
        val index1 = text.indexOf("1. Second-In-Sort")
        val index2 = text.indexOf("2. First-In-Sort")
        val index3 = text.indexOf("3. Third-In-Sort")
        val index4 = text.indexOf("4. Fourth-In-Sort")
        assertTrue(index1 > 0)
        assertTrue(index1 < index2)
        assertTrue(index2 < index3)
        assertTrue(index3 < index4)

        // 全部条目都写入，不是只写首条/视口卡片。
        items.forEach { assertTrue("缺少条目：${it.title}", text.contains(it.title)) }
    }

    @Test
    fun headerReflectsActualState_noFabrication() {
        val req = ResultsExport.Request(
            exportedAtMillis = epoch,
            query = "Dune 2024",
            matchMode = MatchMode.PRECISE,
            selectedSources = linkedSetOf("clm", "nyaa"), // 顺序无关；输出按 ALL_SOURCES 顺序
            typeFilter = "电影",
            fileType = FileType.VIDEO,
            filterText = "2160p -cam",
            quickFilters = linkedSetOf("4k", "hideDead", "customTag"),
            sizeRange = SizeRange.G1_TO_5G,
            timeRange = TimeRange.D7,
            sortField = SortField.SEEDERS,
            sortOrder = SortOrder.ASC,
            isSearching = false,
            appendTrackers = false,
            zoneId = zone,
        )
        val text = ResultsExport.format(req, listOf(item("A"), item("B")))

        assertTrue(text.contains("导出时间：2026-01-02 03:04:05\n"))
        assertTrue(text.contains("关键词：Dune 2024\n"))
        assertTrue(text.contains("搜索模式：精准\n"))
        assertTrue(text.contains("已选来源：Nyaa、磁力猫\n"))
        assertTrue(text.contains("类型筛选：电影\n"))
        assertTrue(text.contains("文件类型：视频\n"))
        assertTrue(text.contains("二次筛选词：2160p -cam\n"))
        assertTrue(text.contains("快捷筛选：4K、隐藏死种、customTag\n"))
        assertTrue(text.contains("大小范围：1–5GB\n"))
        assertTrue(text.contains("时间范围：7天内\n"))
        assertTrue(text.contains("排序：做种数 · 升序\n"))
        assertTrue(text.contains("范围：当前筛选与排序后的全部已加载结果（共 2 条）\n"))
        assertFalse(text.contains("搜索仍在进行中"))
        assertTrue(text.contains("============================================================"))
    }

    @Test
    fun headerDefaults_usePlaceholdersForUnsetState() {
        val req = ResultsExport.Request(
            exportedAtMillis = epoch,
            appendTrackers = false,
            zoneId = zone,
        )
        val text = ResultsExport.format(req, listOf(item("Only")))

        assertTrue(text.contains("关键词：（无）\n"))
        assertTrue(text.contains("搜索模式：广泛\n"))
        assertTrue(text.contains("已选来源：全部源\n"))
        assertTrue(text.contains("类型筛选：全部\n"))
        assertTrue(text.contains("文件类型：全部\n"))
        assertTrue(text.contains("二次筛选词：（无）\n"))
        assertTrue(text.contains("快捷筛选：（无）\n"))
        assertTrue(text.contains("大小范围：全部\n"))
        assertTrue(text.contains("时间范围：全部\n"))
        assertTrue(text.contains("排序：时间 · 降序\n"))
    }

    @Test
    fun searchingScope_isHonestAboutPartialLoadedResults() {
        assertEquals(
            "当前已加载的筛选结果，搜索仍在进行中（已加载 1 条）",
            ResultsExport.scopeNote(true, 1),
        )
        assertEquals(
            "当前筛选与排序后的全部已加载结果（共 1 条）",
            ResultsExport.scopeNote(false, 1),
        )

        val text = ResultsExport.format(
            request { it.copy(isSearching = true) },
            listOf(item("Partial-Result")),
        )
        assertTrue(text.contains("范围：当前已加载的筛选结果，搜索仍在进行中（已加载 1 条）\n"))
        assertTrue(text.contains("1. Partial-Result"))
        assertFalse(text.contains("当前筛选与排序后的全部已加载结果"))

        // 空结果 + 搜索中时，范围文案同样如实说明正在搜索，不写成「全部已加载结果」。
        val emptySearching = ResultsExport.format(
            request { it.copy(isSearching = true) },
            emptyList(),
        )
        assertTrue(emptySearching.contains("范围：当前已加载的筛选结果，搜索仍在进行中（已加载 0 条）\n"))
        assertTrue(emptySearching.contains(ResultsExport.NO_RESULTS_NOTICE))
    }

    @Test
    fun itemFields_useLabelsAndExistingFormatters_zeroPreserved() {
        val text = ResultsExport.format(
            request(),
            listOf(
                item(
                    "Field-Title",
                    source = "nyaa",
                    type = "电影",
                    size = 5L * 1024L * 1024L * 1024L,
                    seeders = 0,
                    leechers = 0,
                    createdAt = LOCAL_NOON_ISO,
                    infoHash = HASH_A,
                )
            ),
        )

        assertTrue(text.contains("1. Field-Title\n"))
        assertTrue(text.contains("来源：Nyaa · 类型：电影\n"))
        // 日期走现有 fmtDate，本地正午构造保证任意时区都落在 2026-12-20。
        assertEquals("2026-12-20", HashAndFormat.fmtDate(LOCAL_NOON_ISO))
        assertTrue(text.contains("大小：5.00 GB · 做种：0 · 下载：0 · 日期：2026-12-20\n"))
        // 0 做种/0 下载是明确值，必须保留，不能当成未知省略。
        assertTrue(text.contains("做种：0 · 下载：0"))
    }

    @Test
    fun missingFields_areNotFabricated() {
        val missing = BtItem(
            id = "missing",
            title = "Missing-Fields",
            source = "",
            type = "",
            size = null,
            createdAt = null,
            seeders = null,
            leechers = null,
            magnet = null,
            infoHash = null,
        )
        val text = ResultsExport.format(request(), listOf(missing))

        assertTrue(text.contains("来源：- · 类型：-\n"))
        assertTrue(text.contains("大小：- · 做种：- · 下载：- · 日期：-\n"))
        assertTrue(text.contains("磁力：${ResultsExport.NO_MAGNET}\n"))
    }

    @Test
    fun zeroSizeAndNegativeSize_handledExplicitly() {
        val zero = ResultsExport.format(
            request(),
            listOf(item("Zero-Size", size = 0L, infoHash = null)),
        )
        assertTrue(zero.contains("大小：0 B · "))
        assertTrue(zero.contains("做种：0 · 下载：0"))

        val negative = ResultsExport.format(
            request(),
            listOf(item("Negative-Size", size = -1L, infoHash = null)),
        )
        assertTrue(negative.contains("大小：- · 做种："))
    }

    @Test
    fun oversizedAndNegativePeerCounts_areSanitizedToUnknown() {
        // 复用阶段 8 的清洗契约：2^32 级别的大数必须按 Long 校验，不能截断成小正数；负数为未知；0 保留。
        assertNull(HashAndFormat.sanitizePeersWide(4294967327L))
        assertNull(HashAndFormat.sanitizePeersWide(4294967325L))
        assertNull(HashAndFormat.sanitizePeersWide(-1L))
        assertNull(HashAndFormat.sanitizePeers(-7))
        assertEquals(0, HashAndFormat.sanitizePeersWide(0L))
        assertEquals(5, HashAndFormat.sanitizePeers(5))

        val cleanedSeeders = HashAndFormat.sanitizePeersWide(4294967327L)
        val cleanedLeechers = HashAndFormat.sanitizePeersWide(-99L)
        val item = item("Dirty-Peers", seeders = cleanedSeeders, leechers = cleanedLeechers, infoHash = null)
        val text = ResultsExport.format(request(), listOf(item))
        assertTrue(text.contains("做种：- · 下载：- · 日期："))
        assertFalse(text.contains("做种：31"))
        assertFalse(text.contains("做种：-99"))
    }

    @Test
    fun validMatchingRawMagnet_isPreserved() {
        val raw = "magnet:?xt=urn:btih:${HASH_A.uppercase()}&dn=Raw-Title"
        val item = item("Raw-Magnet", magnet = raw, infoHash = HASH_A)
        val text = ResultsExport.format(request(), listOf(item))

        assertTrue(text.contains("磁力：$raw\n"))
        // 原链接匹配声明时不应重建或引入另一条链接。
        assertFalse(text.contains("btih:$HASH_B"))
        assertFalse(text.contains("dn=Raw-Magnet"))
    }

    @Test
    fun conflictExportNeverInvokesEnrichmentAndCustomCallbackCannotReplaceIdentity() {
        val raw = "magnet:?xt=urn:btih:$HASH_A"
        val other = "magnet:?xt=urn:btih:$HASH_B"
        val bad = item("Bad", magnet = other, infoHash = HASH_A)
        val text = ResultsExport.format(request(), listOf(bad)) { error("不能补全冲突链接") }
        assertTrue(text.contains("磁力：资源标识冲突"))
        assertFalse(text.contains("magnet:?"))
        val good = item("Good", magnet = raw, infoHash = HASH_A)
        assertEquals(raw, ResultsExport.resolveMagnet(good, true) { other })
        assertEquals(raw, ResultsExport.resolveMagnet(good, true) { "$raw&xt=urn:btih:$HASH_B" })
    }

    @Test
    fun missingOrInvalidMagnet_fallsBackToInfoHash40Hex() {
        val title = "Only-InfoHash"
        val expected = HashAndFormat.magnetOf(HASH_A, title)
        assertNotNull(expected)

        val missing = ResultsExport.format(
            request(),
            listOf(item(title, magnet = null, infoHash = HASH_A)),
        )
        assertTrue(missing.contains("磁力：$expected\n"))

        // 非法原始 magnet（btih 不是合法 hex/base32）→ 回退 infoHash 生成。
        val invalid = ResultsExport.format(
            request(),
            listOf(item(title, magnet = "magnet:?xt=urn:btih:not-a-valid-hash", infoHash = HASH_A)),
        )
        assertTrue(invalid.contains("磁力：$expected\n"))
        assertFalse(invalid.contains("not-a-valid-hash"))

        // 不以 magnet:? 开头、只是碰巧含 xt 参数的文本不算合法原始 magnet。
        val notMagnet = ResultsExport.format(
            request(),
            listOf(item(title, magnet = "https://example.test/?xt=urn:btih:$HASH_A", infoHash = HASH_A)),
        )
        assertTrue(notMagnet.contains("磁力：$expected\n"))
        assertFalse(notMagnet.contains("https://example.test/"))
    }

    @Test
    fun missingOrInvalidMagnet_fallsBackToInfoHash32Base32() {
        val title = "Base32-InfoHash"
        assertEquals(HASH_A, HashAndFormat.normalizeInfoHash(HASH_BASE32))
        val expected = HashAndFormat.magnetOf(HASH_BASE32, title)
        assertNotNull(expected)
        assertTrue(expected!!.startsWith("magnet:?xt=urn:btih:$HASH_A"))

        val text = ResultsExport.format(
            request(),
            listOf(item(title, magnet = null, infoHash = HASH_BASE32)),
        )
        assertTrue(text.contains("磁力：$expected\n"))
    }

    @Test
    fun noValidMagnet_outputsPlaceholder_andNeverFakeMagnetScheme() {
        val noHash = ResultsExport.format(
            request(),
            listOf(item("No-Hash", magnet = null, infoHash = null)),
        )
        assertTrue(noHash.contains("磁力：${ResultsExport.NO_MAGNET}\n"))
        assertFalse(noHash.contains("magnet:"))

        val invalidHash = ResultsExport.format(
            request(),
            listOf(
                item("Bad-Hash", magnet = "not a magnet", infoHash = "zzzz"),
                item("All-Zero-Hash", magnet = "magnet:?xt=urn:btih:", infoHash = "0".repeat(40)),
            ),
        )
        assertTrue(invalidHash.contains("磁力：${ResultsExport.NO_MAGNET}\n"))
        assertFalse(invalidHash.contains("magnet:"))
    }

    @Test
    fun trackerToggle_decidesWhetherDefaultEnrichmentAppendsTrackers() {
        val raw = "magnet:?xt=urn:btih:$HASH_A&dn=No-Trackers"
        val item = item("No-Trackers", magnet = raw, infoHash = null)

        val off = ResultsExport.format(
            request { it.copy(appendTrackers = false) },
            listOf(item),
        )
        assertTrue(off.contains("磁力：$raw\n"))
        assertFalse(off.contains("&tr="))

        val on = ResultsExport.format(
            request { it.copy(appendTrackers = true) },
            listOf(item),
        )
        val expected = HashAndFormat.enrichMagnet(raw, true)
        assertNotNull(expected)
        assertTrue(on.contains("磁力：$expected\n"))
        assertTrue(on.contains("&tr="))
        assertFalse(on.contains("磁力：$raw\n"))
        assertFalse(off == on)
    }

    @Test
    fun customEnrichCallback_decidesFinalMagnet() {
        val raw = "magnet:?xt=urn:btih:$HASH_A&dn=Custom"
        var seen: String? = null
        val custom: (String) -> String? = { magnet ->
            seen = magnet
            "$magnet&tr=custom"
        }
        val text = ResultsExport.format(
            request { it.copy(appendTrackers = false) },
            listOf(item("Custom", magnet = raw, infoHash = null)),
            custom,
        )
        assertEquals(raw, seen)
        assertTrue(text.contains("磁力：$raw&tr=custom\n"))

        // 回调返回 null/空白时回退到合法基础磁力，而不是输出空链接或占位。
        val fallback = ResultsExport.format(
            request { it.copy(appendTrackers = true) },
            listOf(item("Custom", magnet = raw, infoHash = null)),
        ) { null }
        assertTrue(fallback.contains("磁力：$raw\n"))
        assertFalse(fallback.contains("&tr="))
        assertFalse(fallback.contains(ResultsExport.NO_MAGNET))
    }

    @Test
    fun titleControlCharacters_collapseToSingleReadableLine() {
        val dirty = "Line1\nLine2\tTab\u0000Nul\u0007Bell\r\nEnd\u2028Sep"
        val text = ResultsExport.format(
            request(),
            listOf(item(dirty, magnet = null, infoHash = null)),
        )
        assertTrue(text.contains("\n1. Line1 Line2 Tab Nul Bell End Sep\n"))
        assertFalse(text.contains("\u0000"))
        assertFalse(text.contains("\u0007"))
        assertFalse(text.contains("\t"))
        assertFalse(text.contains("\r"))
        assertFalse(text.contains("\u2028"))
        assertFalse(text.contains("Line1\nLine2"))

        assertEquals("A B", ResultsExport.oneLine("  A\t\tB  "))
        assertEquals("", ResultsExport.oneLine("\n\t\u0000"))
        val onlyControls = ResultsExport.format(
            request(),
            listOf(item("\n\t\u0007", magnet = null, infoHash = null)),
        )
        assertTrue(onlyControls.contains("1. （无标题）\n"))
    }

    @Test
    fun emptyResultText_isExplicit_andSnapshotHasZeroCount() {
        val req = request()
        val text = ResultsExport.format(req, emptyList())

        assertTrue(text.contains("结果条数：0\n"))
        assertTrue(text.contains("范围：当前筛选与排序后的全部已加载结果（共 0 条）\n"))
        assertTrue(text.contains("\n${ResultsExport.NO_RESULTS_NOTICE}\n"))
        assertFalse(text.contains("1. "))
        assertFalse(text.contains("磁力："))

        val snapshot = ResultsExport.createSnapshot(req, emptyList())
        assertEquals(0, snapshot.count)
        assertEquals("bt-results-20260102-0304.txt", snapshot.fileName)
        assertTrue(snapshot.text.contains(ResultsExport.NO_RESULTS_NOTICE))
    }

    @Test
    fun timestampAndFileName_areLocalZeroPadded() {
        val local = LocalDateTime.of(2026, 12, 3, 7, 8, 9).atZone(zone).toInstant().toEpochMilli()
        assertEquals("2026-12-03 07:08:09", ResultsExport.timestamp(local, zone))
        assertEquals("bt-results-20261203-0708.txt", ResultsExport.fileName(local, zone))
        // 同一时刻在 UTC 下是前一天 23:08:09（证明按传入/本地时区，而非固定 UTC 格式化）。
        assertEquals("2026-12-02 23:08:09", ResultsExport.timestamp(local, ZoneId.of("UTC")))
        assertEquals("bt-results-20261202-2308.txt", ResultsExport.fileName(local, ZoneId.of("UTC")))

        val text = ResultsExport.format(
            ResultsExport.Request(exportedAtMillis = local, appendTrackers = false, zoneId = zone),
            emptyList(),
        )
        assertTrue(text.contains("导出时间：2026-12-03 07:08:09\n"))
    }

    @Test
    fun formatIsDeterministic_andDoesNotMutateInputs() {
        val items = mutableListOf(
            item("A", magnet = "magnet:?xt=urn:btih:$HASH_A&dn=A"),
            item("B", magnet = null, infoHash = null),
            item("C", infoHash = HASH_BASE32),
        )
        val before = items.toList()
        val req = request { it.copy(appendTrackers = true) }

        val first = ResultsExport.format(req, items)
        val second = ResultsExport.format(req, items)
        val snapshot1 = ResultsExport.createSnapshot(req, items)
        val snapshot2 = ResultsExport.createSnapshot(req, items)

        assertEquals(first, second)
        assertEquals(snapshot1.text, snapshot2.text)
        assertEquals(snapshot1.fileName, snapshot2.fileName)
        assertEquals(3, snapshot1.count)
        assertEquals(before, items)
        assertEquals(req, req.copy())
    }

    private companion object {
        const val HASH_A = "0123456789abcdef0123456789abcdef01234567"
        const val HASH_B = "fedcba9876543210fedcba9876543210fedcba98"
        const val HASH_BASE32 = "AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH"

        /** 系统本地时区正午，fmtDate 在任何时区下都会落在 2026-12-20。 */
        val LOCAL_NOON_ISO: String = ZonedDateTime
            .of(2026, 12, 20, 12, 0, 0, 0, ZoneId.systemDefault())
            .toOffsetDateTime()
            .toString()
    }
}
