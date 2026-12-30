package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BitsearchJsonParser
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.SolidBitsearchQuota
import com.qiukkkk.btsearch.data.SolidBitsearchSearch
import com.qiukkkk.btsearch.data.SolidTorrentsParser
import com.qiukkkk.btsearch.data.TorrentListHtmlParser
import com.qiukkkk.btsearch.model.BtItem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.Collections

/**
 * 阶段 37：SolidTorrents 与 BitSearch 的 API 429 限流 → 同站 HTML 回退（纯 Kotlin / JVM 可测）。
 *
 * 真实证据（2026-12-27 当前 IP 实测）：
 *  - `https://solidtorrents.eu/api/v1/search?q=Dune&category=all&sort=seeders` 与
 *    `https://bitsearch.eu/api/v1/search?q=Dune&page=1&limit=100&sort=seeders&order=desc`
 *    均返回 HTTP 429：`{"success":false,"error":"Free tier limit exceeded",...,"limit":{...,
 *    "current":447/449,"remaining":0,"resetAt":"2026-12-28T00:00:00.000Z"},...}`；
 *  - 同站 HTML `https://solidtorrents.eu/search?q=Dune&sortBy=seeders&order=desc&page=1`、
 *    `https://solidtorrents.to/search?...`、`https://bitsearch.eu/search?...` 均 HTTP 200 且 20 张 `.torrent-result-card`。
 *
 * 测试样本：
 *  - 真实 HTML：`bt-local-build-phase37/source-probe/solid-search.html`、`bitsearch-search.html`（各 20 条）；
 *  - 回退/额度/错误路径用 FakeFetcher 驱动 [SolidBitsearchSearch.search]，不访问网络、不依赖旧缓存。
 *  - [SolidBitsearchQuota] 是进程内共享状态，每个用例前后都 clear() 隔离。
 */
class Phase37AuditTest {

    companion object {
        private const val SOLID = TorrentListHtmlParser.SOURCE_SOLID
        private const val BIT = TorrentListHtmlParser.SOURCE_BITSEARCH

        private const val SOLID_BASE = "https://solidtorrents.eu/search?q=Dune&sortBy=seeders&order=desc&page=1"
        private const val SOLID_TO_BASE = "https://solidtorrents.to/search?q=Dune&sortBy=seeders&order=desc&page=1"
        private const val BIT_BASE = "https://bitsearch.eu/search?q=Dune&sortBy=seeders&order=desc&page=1"

        /** 真实 429 响应体（2026-12-27 实测，current=447；同一个 JSON 结构 BitSearch 返回 current=449）。 */
        private const val QUOTA_BODY =
            """{"success":false,"error":"Free tier limit exceeded","message":"You have exceeded the free tier limit of 200 requests per day. Please create an account and generate an API key for higher limits (1,000 requests/day).","limit":{"type":"free_tier_daily","limit":200,"current":447,"remaining":0,"resetAt":"2026-12-28T00:00:00.000Z"},"upgrade":{"message":"Sign up for a free account to get 1,000 requests/day","signupUrl":"/signup","docsUrl":"/api"}}"""

        private val NOW_MS: Long = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()
        private val RESET_MS: Long = Instant.parse("2026-12-28T00:00:00Z").toEpochMilli()

        private val SOLID_HTML: String by lazy {
            workspaceFile("bt-local-build-phase37/source-probe/solid-search.html").readText(Charsets.UTF_8)
        }
        private val BIT_HTML: String by lazy {
            workspaceFile("bt-local-build-phase37/source-probe/bitsearch-search.html").readText(Charsets.UTF_8)
        }

        private const val ZERO_PAGE =
            """<html><body><div class="torrent-list-page"><div class="torrent-list-toolbar"><p>Found <span class="font-semibold">0</span> results in <span class="font-semibold">1ms</span> for <span class="font-semibold">"zzzz"</span></p></div><div class="torrent-results space-y-4" data-impression-ids="[]" data-search-query="zzzz"></div><div class="text-center py-12"><h3>No results found</h3><p>We couldn't find any torrents matching "zzzz".</p></div></div></body></html>"""

        private val HEX_DATE_RE = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$")
        private val HASH_RE = Regex("^[0-9a-f]{40}$")

        /** 从 user.dir 逐级向上找工作区文件；同时兼容 module/root/app 三种运行 cwd。 */
        private fun workspaceFile(relative: String): File {
            val tried = ArrayList<String>()
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            var depth = 0
            while (dir != null && depth < 10) {
                val candidate = File(dir, relative)
                tried.add(candidate.path)
                if (candidate.isFile) return candidate
                dir = dir.parentFile
                depth += 1
            }
            for (rel in listOf(relative, "../$relative", "../../$relative", "bt-search-android/$relative")) {
                val f = File(rel)
                tried.add(f.absolutePath)
                if (f.isFile) return f
            }
            error("找不到 $relative（cwd=${File(".").absolutePath}，尝试过 $tried）")
        }

        private fun readSource(relative: String): String {
            val candidates = listOf(
                File(relative),
                File("bt-search-android/$relative"),
                File("../$relative"),
                File("../bt-search-android/$relative"),
                File(System.getProperty("user.dir") ?: ".", relative),
            )
            val file = candidates.firstOrNull { it.isFile }
                ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
            return file.readText(Charsets.UTF_8)
        }

        private fun extractFunction(source: String, signatureStart: String): String {
            val start = source.indexOf(signatureStart)
            require(start >= 0) { "找不到签名：$signatureStart" }
            val open = source.indexOf('{', start)
            require(open >= 0) { "找不到 '{'：$signatureStart" }
            var depth = 0
            var i = open
            while (i < source.length) {
                when (source[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return source.substring(start, i + 1)
                    }
                }
                i++
            }
            error("花括号未闭合：$signatureStart")
        }

        /** 与真实样本同构的一张小卡片（结构见 source-probe/solid-search.html 第 1 张卡片）。 */
        private fun cardHtml(
            title: String,
            category: String = "Other",
            categoryIcon: String = "fa-video",
            size: String = "10 MB",
            date: String = "12/29/2023",
            seeders: String = "0",
            leechers: String = "0",
            hash: String = "A".repeat(40),
            listing: String = "listing0001",
            magnetExtra: String = "",
        ): String = """
            <div class="torrent-result-card bg-white rounded-lg shadow-sm border border-gray-200 p-6">
                <div class="flex items-start justify-between">
                    <div class="flex-1 min-w-0">
                        <div class="flex items-center space-x-2 mb-2">
                            <h3 class="text-base sm:text-lg font-medium text-gray-900 line-clamp-2">
                                <a href="/torrent/$listing" data-listed-torrent="$listing" class="hover:text-primary">
                                    $title
                                </a>
                            </h3>
                        </div>
                        <div class="torrent-result-meta flex flex-wrap items-center gap-4 text-sm text-gray-600 mb-3">
                            <span class="inline-flex items-center space-x-1">
                                <i class="fas $categoryIcon text-blue-500"></i>
                                <span>$category</span>
                            </span>
                            <span class="inline-flex items-center space-x-1">
                                <i class="fas fa-download"></i>
                                <span>$size</span>
                            </span>
                            <span class="inline-flex items-center space-x-1">
                                <i class="fas fa-calendar"></i>
                                <span>$date</span>
                            </span>
                        </div>
                        <div class="torrent-result-meta flex flex-wrap items-center gap-4 text-sm">
                            <span class="inline-flex items-center space-x-1 text-green-600">
                                <i class="fas fa-arrow-up"></i>
                                <span class="font-medium"><span data-swarm-id="$listing" data-swarm-field="seeders">$seeders</span></span>
                                <span>seeders</span>
                            </span>
                            <span class="inline-flex items-center space-x-1 text-red-600">
                                <i class="fas fa-arrow-down"></i>
                                <span class="font-medium"><span data-swarm-id="$listing" data-swarm-field="leechers">$leechers</span></span>
                                <span>leechers</span>
                            </span>
                            <span class="inline-flex items-center space-x-1 text-blue-600">
                                <i class="fas fa-download"></i>
                                <span class="font-medium">5</span>
                                <span>downloads</span>
                            </span>
                        </div>
                    </div>
                    <div class="hidden sm:flex flex-col space-y-2 ml-6">
                        <a href="/download/torrent/$hash?title=$title" data-swarm-download="$listing"
                           class="inline-flex items-center justify-center px-4 py-2 bg-blue-600 text-white text-sm">
                            <i class="fas fa-download mr-2"></i>
                            Torrent
                        </a>
                        <a href="magnet:?xt&#x3D;urn:btih:$hash&amp;dn&#x3D;$title&amp;tr&#x3D;udp%3A%2F%2Ftracker.one%3A80%2Fannounce$magnetExtra" data-swarm-download="$listing"
                           class="inline-flex items-center justify-center px-4 py-2 bg-green-600 text-white text-sm">
                            <i class="fas fa-magnet mr-2"></i>
                            Magnet
                        </a>
                    </div>
                </div>
            </div>
        """.trimIndent() + "\n"

        private fun pageHtml(cards: String): String =
            "<html><body><div class=\"torrent-list-page\"><div class=\"torrent-results space-y-4\">$cards</div></div></body></html>"

        private fun assertComplete(items: List<BtItem>, source: String, origin: String) {
            items.forEachIndexed { index, item ->
                val tag = "[$index] ${item.title}"
                assertTrue("$tag title 非空", item.title.isNotBlank())
                assertEquals("$tag title 已 normalizeTitle", HashAndFormat.normalizeTitle(item.title), item.title)
                assertEquals("$tag source", source, item.source)
                assertEquals("$tag sources", listOf(source), item.sources)
                assertEquals("$tag provider 与源名一致（阶段38 对齐插件/桌面）", source, item.provider)
                assertTrue("$tag id 前缀", item.id.startsWith("$source:"))
                assertTrue("$tag type 非空", item.type.isNotBlank())
                assertNotNull("$tag size（parseSize）", item.size)
                assertNotNull("$tag date", item.createdAt)
                assertTrue("$tag date 为 UTC ISO", HEX_DATE_RE.matches(item.createdAt ?: ""))
                assertNotNull("$tag seeders", item.seeders)
                assertNotNull("$tag leechers", item.leechers)
                assertTrue("$tag hash 为 40 位小写 hex", HASH_RE.matches(item.infoHash ?: ""))
                val magnet = item.magnet ?: ""
                assertTrue("$tag magnet 保留原始上游值", magnet.startsWith("magnet:?xt=urn:btih:"))
                assertTrue("$tag magnet 保留 tracker", magnet.contains("&tr="))
                val torrent = item.torrent ?: ""
                assertTrue("$tag torrent 用实际成功域名", torrent.startsWith("$origin/download/torrent/"))
                assertTrue(
                    "$tag torrent hash 与 infoHash 一致",
                    torrent.substringAfter("/download/torrent/").substringBefore("?").equals(item.infoHash, ignoreCase = true),
                )
                assertTrue("$tag href 用实际成功域名", (item.href ?: "").startsWith("$origin/torrent/"))
            }
        }

        private fun countOccurrences(text: String, needle: String): Int {
            var count = 0
            var from = 0
            while (true) {
                val at = text.indexOf(needle, from)
                if (at < 0) return count
                count++
                from = at + needle.length
            }
        }
    }

    private class FakeFetcher(
        private val respond: (String) -> SolidBitsearchSearch.Response,
    ) : SolidBitsearchSearch.Fetcher {
        private val recorded: MutableList<String> = Collections.synchronizedList(ArrayList())

        override suspend fun fetch(url: String): SolidBitsearchSearch.Response {
            recorded.add(url)
            return respond(url)
        }

        fun requests(): List<String> = synchronized(recorded) { recorded.toList() }
    }

    private fun solidSearch(
        fetcher: SolidBitsearchSearch.Fetcher,
        now: Long = NOW_MS,
        query: String = "Dune",
    ): List<BtItem> = runBlocking {
        SolidBitsearchSearch.search(
            source = SOLID,
            query = query,
            fetcher = fetcher,
            parseApiJson = { raw -> SolidTorrentsParser.parse(raw) },
            parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, SOLID, baseUrl) },
            nowMs = { now },
        )
    }

    private fun bitSearch(
        fetcher: SolidBitsearchSearch.Fetcher,
        now: Long = NOW_MS,
        query: String = "Dune",
    ): List<BtItem> = runBlocking {
        SolidBitsearchSearch.search(
            source = BIT,
            query = query,
            fetcher = fetcher,
            parseApiJson = { body -> BitsearchJsonParser.parse(body) },
            parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, BIT, baseUrl) },
            nowMs = { now },
        )
    }

    private fun isHtmlUrl(url: String): Boolean = url.contains("&sortBy=seeders")
    private fun isApiUrl(url: String): Boolean = url.contains("/api/v1/search?")

    @Test
    fun lateCancelledResponseCannotForceNextSearchIntoHtmlFallback() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = launch {
            SolidBitsearchSearch.search(
                source = BIT, query = "old",
                fetcher = SolidBitsearchSearch.Fetcher { url ->
                    entered.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
                },
                parseApiJson = { emptyList<BtItem>() },
                parseHtml = { _, _ -> error("取消后不得回退") },
                nowMs = { NOW_MS },
            )
        }
        try {
            withTimeout(3000L) { entered.await() }
        } finally {
            old.cancel()
            release.complete(Unit)
        }
        old.join()
        assertTrue(old.isCancelled)
        assertFalse(SolidBitsearchQuota.isExhausted(NOW_MS))
        val next = FakeFetcher { url ->
            SolidBitsearchSearch.Response(url, 200, """{"success":true,"results":[]}""")
        }
        assertTrue(bitSearch(next, query = "new").isEmpty())
        assertTrue(next.requests().single().contains("/api/v1/search"))
    }

    @Before
    fun setUp() {
        SolidBitsearchQuota.clear()
    }

    @After
    fun tearDown() {
        SolidBitsearchQuota.clear()
    }

    // ------------------------------------------------------------------
    // 1. 真实 HTML 样本解析
    // ------------------------------------------------------------------

    @Test
    fun solidFixture_parsesAllTwentyCompleteCards() {
        val items = TorrentListHtmlParser.parse(SOLID_HTML, SOLID, SOLID_BASE)
        assertEquals("真实 solid-search.html 共 20 张卡片", 20, items.size)
        assertComplete(items, SOLID, "https://solidtorrents.eu")

        val first = items[0]
        assertEquals("solidtorrents:658f1f1a442ae872f883f57b", first.id)
        assertEquals("Dune - Dune", first.title)
        assertEquals(SOLID, first.source)
        assertEquals(SOLID, first.provider)
        assertEquals(listOf(SOLID), first.sources)
        assertEquals("其他", first.type)
        assertNull(first.format)
        assertEquals("138.02 MB → 字节", 144724460L, first.size)
        assertEquals(HashAndFormat.parseSize("138.02 MB"), first.size)
        assertEquals("2023-12-29T00:00:00Z", first.createdAt)
        assertEquals(0, first.seeders)
        assertEquals(0, first.leechers)
        assertEquals("132ba517402962bf62e078a8c9b9e2300f920c90", first.infoHash)
        // magnet 保留上游完整内容（含 dn 与全部 6 个 tracker），不是 magnetOf 重建的精简链。
        val magnet = first.magnet ?: ""
        assertTrue(magnet.startsWith("magnet:?xt=urn:btih:132BA517402962BF62E078A8C9B9E2300F920C90&dn=%5Bbitsearch.to%5D%20Dune%20-%20Dune"))
        assertEquals("6 个 tracker 全部保留", 6, countOccurrences(magnet, "&tr="))
        assertTrue(magnet.contains("&tr=udp%3A%2F%2Ftracker2.dler.com%3A80%2Fannounce"))
        assertTrue(magnet.contains("&tr=udp%3A%2F%2Ftracker.bitsearch.to%3A1337%2Fannounce"))
        assertEquals(
            "https://solidtorrents.eu/download/torrent/132BA517402962BF62E078A8C9B9E2300F920C90?title=Dune%20-%20Dune",
            first.torrent,
        )
        assertEquals("https://solidtorrents.eu/torrent/658f1f1a442ae872f883f57b", first.href)
        // 真实标题含 HTML 实体：`Dune - Dune &amp; CD Singles` → `&`（单遍解码）。
        assertEquals("Dune - Dune & CD Singles", items[7].title)
        // 真实 seeders/leechers 非零样本（第 4 条 254/965）。
        assertEquals(254, items[3].seeders)
        assertEquals(965, items[3].leechers)
    }

    @Test
    fun bitsearchFixture_parsesAllTwentyCompleteCards() {
        val items = TorrentListHtmlParser.parse(BIT_HTML, BIT, BIT_BASE)
        assertEquals("真实 bitsearch-search.html 共 20 张卡片", 20, items.size)
        assertComplete(items, BIT, "https://bitsearch.eu")

        val first = items[0]
        assertEquals("bitsearch:658f1f1a442ae872f883f57b", first.id)
        assertEquals("Dune - Dune", first.title)
        assertEquals(BIT, first.source)
        assertEquals(BIT, first.provider)
        assertEquals(listOf(BIT), first.sources)
        assertEquals("其他", first.type)
        assertNull(first.format)
        assertEquals(144724460L, first.size)
        assertEquals("2023-12-29T00:00:00Z", first.createdAt)
        assertEquals("132ba517402962bf62e078a8c9b9e2300f920c90", first.infoHash)
        assertEquals(6, countOccurrences(first.magnet ?: "", "&tr="))
        assertEquals(
            "https://bitsearch.eu/download/torrent/132BA517402962BF62E078A8C9B9E2300F920C90?title=Dune%20-%20Dune",
            first.torrent,
        )
        assertEquals("https://bitsearch.eu/torrent/658f1f1a442ae872f883f57b", first.href)
        assertEquals("Dune - Dune & CD Singles", items[7].title)
        assertEquals(254, items[3].seeders)
        assertEquals(965, items[3].leechers)
    }

    // ------------------------------------------------------------------
    // 2. 类别 / 实体 / 规范化 / 日期大小 peers
    // ------------------------------------------------------------------

    @Test
    fun categoryText_mapsToSolidNumericSemantics_forBothSources() {
        val expected = linkedMapOf(
            "Movies" to 2, "Movies/BluRay" to 2,
            "TV" to 3, "TV/HD" to 3,
            "Anime" to 4, "Anime/Subbed" to 4,
            "Softwares" to 5, "Software" to 5,
            "Games" to 6, "Games/PC" to 6,
            "Music" to 7, "Music/Lossless" to 7, "Music/mp3" to 7,
            "AudioBook" to 7, "AudioBook/Fiction" to 7,
            "Ebook" to 9, "Ebook/Course/Ebook" to 9, "Course" to 9,
            "XXX" to 10,
            "Other" to 1, "Other/Audio" to 1, "Other/Video" to 1, "Other/Image" to 1,
        )
        for ((text, number) in expected) {
            assertEquals("类别文本 $text → Solid category", number, TorrentListHtmlParser.categoryNumberOf(text))
        }
        assertNull(TorrentListHtmlParser.categoryNumberOf(null))
        assertNull(TorrentListHtmlParser.categoryNumberOf(""))
        assertNull(TorrentListHtmlParser.categoryNumberOf("TotallyUnknown"))

        // 复用既有 Solid 数字语义（format/type 与 API 路径完全一致）。
        assertEquals("Video", HashAndFormat.solidFormatFromCategory(2))
        assertEquals("Audio", HashAndFormat.solidFormatFromCategory(7))
        assertEquals("Application", HashAndFormat.solidFormatFromCategory(5))
        assertEquals("Document", HashAndFormat.solidFormatFromCategory(9))
        assertNull(HashAndFormat.solidFormatFromCategory(1))

        val items = TorrentListHtmlParser.parse(SOLID_HTML, SOLID, SOLID_BASE)
        // 第 2 条 Music/Lossless → 7 → 音乐 + Audio。
        assertEquals("音乐", items[1].type)
        assertEquals("Audio", items[1].format)
        // 第 3 条 AudioBook/Fiction → 7（三端统一按 7）→ 音乐 + Audio。
        assertEquals("音乐", items[2].type)
        assertEquals("Audio", items[2].format)
        // 第 4 条 Other/Video → Other=1（format null）+ solidTypeFromCategory(1) 标题回退 → 电影。
        assertEquals("电影", items[3].type)
        assertNull(items[3].format)
        // 第 7 条 Movies/BluRay → 2 → 电影 + Video。
        assertEquals("电影", items[6].type)
        assertEquals("Video", items[6].format)
        assertEquals("Audio", items[7].format)
        // 第 10 条 Ebook/Course/Ebook → 9 → Document，type 走标题回退（.pdf → 其他）。
        assertEquals("Document", items[9].format)
        assertEquals("其他", items[9].type)
        // 第 1 条 Other/Audio → Other=1（不是 Audio=7，format 必须为 null）。
        assertNull(items[0].format)
        assertEquals("其他", items[0].type)

        // BitSearch 使用同一套类别决策：同一结构样本的 type/format 序列完全一致。
        val bit = TorrentListHtmlParser.parse(BIT_HTML, BIT, BIT_BASE)
        assertEquals(items.map { it.type to it.format }, bit.map { it.type to it.format })
    }

    /**
     * 2026-12-27 真实 live 页面（`_dune-solid-live.html` 首卡 `Synapse Audio - DUNE 2 v2.5 OS X`）：
     * 分类 `Softwares/Mac` 的图标是 `fa-download text-green-500`，与大小图标 `fa-download` 相同。
     * 元信息必须按 `mb-3` 块内顺序（类别、大小、日期）读取，否则类别会被当大小、size 变 null。
     */
    @Test
    fun categoryMetaBlock_readByPosition_whenCategoryIconIsDownload_liveSoftwaresMac() {
        val html = pageHtml(
            cardHtml(
                title = "Synapse Audio - DUNE 2 v2.5 OS X",
                category = "Softwares/Mac",
                categoryIcon = "fa-download text-green-500",
                size = "46.65 MB",
                date = "11/19/2023",
                seeders = "8818",
                leechers = "5879",
                hash = "33".repeat(20),
                listing = "655a32fc2cbcae428075c4e4",
            )
        )
        val item = TorrentListHtmlParser.parse(html, SOLID, SOLID_BASE).single()
        assertEquals("类别 Softwares/Mac → 5 → Application", "Application", item.format)
        assertEquals("5（Software）固定「其他」", "其他", item.type)
        assertEquals("大小仍取第二项 46.65 MB", HashAndFormat.parseSize("46.65 MB"), item.size)
        assertEquals("2023-11-19T00:00:00Z", item.createdAt)
        assertEquals("solidtorrents:655a32fc2cbcae428075c4e4", item.id)
        assertEquals(8818, item.seeders)
        assertEquals(5879, item.leechers)

        // 真实 live Frieren 页面出现的分类形态：Anime/Subbed、Anime/Dub/Dual Audio、Anime/Series/Season → 4。
        for (category in listOf("Anime/Subbed", "Anime/Dub/Dual Audio", "Anime/Series/Season", "TV/Episode", "Movies/4K/UHD")) {
            val live = pageHtml(
                cardHtml(
                    title = "[SubsPlease] Sousou no Frieren - 09 (1080p) [40376E5A].mkv",
                    category = category,
                    categoryIcon = "fa-download text-green-500",
                    size = "1.40 GB",
                    date = "11/3/2023",
                    hash = "44".repeat(20),
                    listing = "frieren0001",
                )
            )
            val parsed = TorrentListHtmlParser.parse(live, BIT, BIT_BASE).single()
            val expectedNumber = TorrentListHtmlParser.categoryNumberOf(category)
            assertNotNull(category, expectedNumber)
            assertEquals(
                "类别 $category 的 format/type 与 Solid 数字语义一致",
                HashAndFormat.solidFormatFromCategory(expectedNumber) to HashAndFormat.solidTypeFromCategory(expectedNumber, parsed.title),
                parsed.format to parsed.type,
            )
            assertEquals("大小不因分类图标是 fa-download 而丢失", HashAndFormat.parseSize("1.40 GB"), parsed.size)
        }
    }

    @Test
    fun htmlEntities_singlePass_andTitleNormalization() {
        val html = pageHtml(
            cardHtml(
                title = "  Dune &amp;lt; Part &amp; Two\t ",
                category = "Movies",
                date = "1/4/2024",
                seeders = "7",
                leechers = "3",
                hash = "AB".repeat(20),
                listing = "ent0001",
                magnetExtra = "&amp;tr&#x3D;udp%3A%2F%2Ftracker.example%3A80%2Fannounce",
            )
        )
        val items = TorrentListHtmlParser.parse(html, SOLID, SOLID_BASE)
        assertEquals(1, items.size)
        // 单遍：&amp;lt; → &lt; 不再二次解码；&amp; → &；连续空白（含 tab）折叠。
        assertEquals("Dune &lt; Part & Two", items[0].title)
        assertEquals("solidtorrents:ent0001", items[0].id)
        val magnet = items[0].magnet ?: ""
        assertTrue(magnet.contains("&tr=udp%3A%2F%2Ftracker.one%3A80%2Fannounce"))
        assertTrue("追加 tracker 解码后保留", magnet.contains("&tr=udp%3A%2F%2Ftracker.example%3A80%2Fannounce"))
        // 显式 `&#x3D;` 也单遍解码成 `=`。
        assertFalse(magnet.contains("&#x3D;"))
        assertTrue(magnet.contains("xt=urn:btih:"))
    }

    @Test
    fun hashNormalized_andDedupedWithinSource() {
        val upper = "AB".repeat(20)
        val html = pageHtml(
            cardHtml(title = "Dune A", hash = upper, listing = "l1") +
                cardHtml(title = "Dune A duplicate", hash = upper.lowercase(), listing = "l2") +
                cardHtml(title = "Dune B", hash = "CD".repeat(20), listing = "l3")
        )
        val items = TorrentListHtmlParser.parse(html, SOLID, SOLID_BASE)
        assertEquals("同源重复 hash 只保留首次出现", 2, items.size)
        assertEquals("Dune A", items[0].title)
        assertEquals(upper.lowercase(), items[0].infoHash)
        assertEquals("solidtorrents:l1", items[0].id)
        assertEquals("cd".repeat(20), items[1].infoHash)
        assertEquals("solidtorrents:l3", items[1].id)

        // 两源各自解析时 id 前缀/去重互不影响（同 hash 在两个源中各自保留）。
        val bitItems = TorrentListHtmlParser.parse(html, BIT, BIT_BASE)
        assertEquals(2, bitItems.size)
        assertEquals("bitsearch:l1", bitItems[0].id)
        assertEquals(upper.lowercase(), bitItems[0].infoHash)
    }

    @Test
    fun dateSizePeers_useExistingConversionsAndCleaning() {
        val html = pageHtml(
            cardHtml(
                title = "Dune 1", category = "Other", size = "138.02 MB", date = "1/4/2019",
                seeders = " 42 ", leechers = "0", hash = "11".repeat(20), listing = "d1",
            ) +
                cardHtml(
                    title = "Dune 2", category = "Other", size = "not-a-size", date = "13/40/2020",
                    seeders = "-1", leechers = "9999999999", hash = "22".repeat(20), listing = "d2",
                )
        )
        val items = TorrentListHtmlParser.parse(html, SOLID, SOLID_BASE)
        assertEquals(2, items.size)
        assertEquals("1/4/2019 → 2019-01-04T00:00:00Z", "2019-01-04T00:00:00Z", items[0].createdAt)
        assertEquals(HashAndFormat.parseSize("138.02 MB"), items[0].size)
        assertEquals(42, items[0].seeders)
        assertEquals(0, items[0].leechers)
        // 非法日期 / 大小 / 负值 / 溢出 peer → null（不猜测、不截断）。
        assertNull(items[1].createdAt)
        assertNull(items[1].size)
        assertNull(items[1].seeders)
        assertNull(items[1].leechers)
        // ID 缺 listingId 时回退 hash。
        assertTrue(items[0].id == "solidtorrents:d1")
    }

    // ------------------------------------------------------------------
    // 3. 0 结果 / 异常页 / 验证页
    // ------------------------------------------------------------------

    @Test
    fun zeroResultPage_returnsEmpty_forBothSources() {
        assertTrue(TorrentListHtmlParser.parse(ZERO_PAGE, SOLID, SOLID_BASE).isEmpty())
        assertTrue(TorrentListHtmlParser.parse(ZERO_PAGE, BIT, BIT_BASE).isEmpty())
        // 两种真实 0 结果标记都识别（"No results found" 与 "Found <...>0</...> results"）。
        val onlyFoundZero = """<html><body><p>Found <span class="font-semibold">0</span> results for <span>"x"</span></p></body></html>"""
        assertTrue(TorrentListHtmlParser.parse(onlyFoundZero, SOLID, SOLID_BASE).isEmpty())
        val onlyNoResults = """<html><body><h3>No results found</h3></body></html>"""
        assertTrue(TorrentListHtmlParser.parse(onlyNoResults, BIT, BIT_BASE).isEmpty())
    }

    @Test
    fun anomalyAndChallengePages_throwRealErrors() {
        for (source in listOf(SOLID, BIT)) {
            val label = if (source == SOLID) "SolidTorrents" else "BitSearch"
            val anomaly = assertThrows(IllegalStateException::class.java) {
                TorrentListHtmlParser.parse("<html><body><h1>Service Unavailable</h1></body></html>", source, SOLID_BASE)
            }
            assertEquals("$label 返回异常页面", anomaly.message)

            val challenge = assertThrows(IllegalStateException::class.java) {
                TorrentListHtmlParser.parse(
                    "<html><head><title>Just a moment...</title></head><body><div id=\"challenge-platform\">cf-chl</div></body></html>",
                    source,
                    SOLID_BASE,
                )
            }
            assertEquals("$label 返回验证页", challenge.message)

            // 卡片外壳存在但字段全部缺失：不得当作 0 结果，必须抛结构异常。
            val broken = assertThrows(IllegalStateException::class.java) {
                TorrentListHtmlParser.parse(
                    "<div class=\"torrent-result-card bg-white\"><div>broken layout</div></div>",
                    source,
                    SOLID_BASE,
                )
            }
            assertEquals("$label 返回异常页面", broken.message)
        }
    }

    // ------------------------------------------------------------------
    // 4. 429 → 共享额度 → HTML 回退 / 重置前跳过 API
    // ------------------------------------------------------------------

    @Test
    fun api429FreeTier_recordsSharedQuota_andFallsBackToHtml() {
        val fetcher = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
            else SolidBitsearchSearch.Response(url, 200, SOLID_HTML)
        }
        val items = solidSearch(fetcher, now = NOW_MS)
        assertEquals("429 后 HTML 仍返回 20 条完整结果", 20, items.size)
        assertComplete(items, SOLID, "https://solidtorrents.eu")

        val requests = fetcher.requests()
        // API 两个镜像并行竞速，均 429 后停止；共享额度记录为 resetAt。
        assertEquals(2, requests.count { isApiUrl(it) })
        assertEquals(1, requests.count { isHtmlUrl(it) })
        assertEquals(
            "HTML 只打第一个镜像即成功",
            listOf(SolidBitsearchSearch.htmlUrls(SOLID, "Dune").first()),
            requests.filter { isHtmlUrl(it) },
        )
        assertEquals(RESET_MS, SolidBitsearchQuota.resetAtMs())
        assertTrue(SolidBitsearchQuota.isExhausted(NOW_MS))
    }

    @Test
    fun quotaExhaustedBeforeReset_skipsApiForBothSources_andResumesAfterReset() {
        // Solid 429 记录共享额度。
        val first = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
            else SolidBitsearchSearch.Response(url, 200, SOLID_HTML)
        }
        assertEquals(20, solidSearch(first, now = NOW_MS).size)
        assertTrue(SolidBitsearchQuota.isExhausted(NOW_MS))

        // reset 前：BitSearch 直接 HTML，API 一个请求都不能发。
        val second = FakeFetcher { url ->
            if (isApiUrl(url)) throw AssertionError("reset 前不得请求 API: $url")
            SolidBitsearchSearch.Response(url, 200, BIT_HTML)
        }
        val bitItems = bitSearch(second, now = NOW_MS)
        assertEquals(20, bitItems.size)
        assertComplete(bitItems, BIT, "https://bitsearch.eu")
        assertEquals(0, second.requests().count { isApiUrl(it) })
        assertEquals(
            "BitSearch 只请求 bitsearch.eu HTML",
            listOf(SolidBitsearchSearch.htmlUrls(BIT, "Dune").first()),
            second.requests(),
        )

        // reset 前：Solid 同样直接 HTML（额度由两源共享）。
        val third = FakeFetcher { url ->
            if (isApiUrl(url)) throw AssertionError("reset 前不得请求 API: $url")
            SolidBitsearchSearch.Response(url, 200, SOLID_HTML)
        }
        assertEquals(20, solidSearch(third, now = NOW_MS).size)
        assertEquals(0, third.requests().count { isApiUrl(it) })
        assertEquals(
            "Solid 只请求 eu HTML（首个可用镜像）",
            listOf(SolidBitsearchSearch.htmlUrls(SOLID, "Dune").first()),
            third.requests(),
        )

        // reset 到点后：API 优先恢复，API 成功时不再请求 HTML。
        val solidApiJson =
            """{"success":true,"results":[{"id":"afterreset","infohash":"${"EE".repeat(20)}","title":"Dune After Reset","size":12345,"category":2,"seeders":7,"leechers":3,"createdAt":"2026-01-02T03:04:05.000Z"}]}"""
        val fourth = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 200, solidApiJson)
            else throw AssertionError("API 成功时不应请求 HTML: $url")
        }
        val resumed = solidSearch(fourth, now = RESET_MS + 1)
        assertEquals(1, resumed.size)
        assertEquals("solidtorrents:afterreset", resumed[0].id)
        assertEquals("Dune After Reset", resumed[0].title)
        assertEquals("电影", resumed[0].type)
        assertEquals("Video", resumed[0].format)
        assertTrue(fourth.requests().any { isApiUrl(it) })
        assertEquals(0, fourth.requests().count { isHtmlUrl(it) })
    }

    // ------------------------------------------------------------------
    // 5. 非 429 不误回退 / HTML 失败保留真实错误 / 429 无 resetAt
    // ------------------------------------------------------------------

    @Test
    fun non429ApiErrors_doNotFallBackToHtml_orRecordQuota() {
        // 503：Solid 两个镜像都失败 → 抛 HTTP 503，不请求 HTML、不记录额度。
        val solidFetcher = FakeFetcher { url -> SolidBitsearchSearch.Response(url, 503, "Service Unavailable") }
        val e1 = assertThrows(IllegalStateException::class.java) { solidSearch(solidFetcher, now = NOW_MS) }
        assertEquals("HTTP 503", e1.message)
        assertTrue(solidFetcher.requests().none { isHtmlUrl(it) })
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())
        assertEquals(2, solidFetcher.requests().count { isApiUrl(it) })

        // BitSearch 200 但非 JSON（挑战页）：保留原解析错误，不回退 HTML、不记录额度。
        val bitFetcher = FakeFetcher { url -> SolidBitsearchSearch.Response(url, 200, "<html>Just a moment...</html>") }
        val e2 = assertThrows(IllegalStateException::class.java) { bitSearch(bitFetcher, now = NOW_MS) }
        assertEquals("BitSearch 返回非 JSON", e2.message)
        assertTrue(bitFetcher.requests().none { isHtmlUrl(it) })
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())

        // 403 但正文恰好是含 limit.resetAt 的 JSON：非 429 不得判定额度耗尽/回退。
        val forbidden = FakeFetcher { url -> SolidBitsearchSearch.Response(url, 403, QUOTA_BODY) }
        val e3 = assertThrows(IllegalStateException::class.java) { solidSearch(forbidden, now = NOW_MS) }
        assertEquals("HTTP 403", e3.message)
        assertTrue(forbidden.requests().none { isHtmlUrl(it) })
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())

        // BitSearch success=false 业务错误：原样抛出，不回退。
        val biz = FakeFetcher { url -> SolidBitsearchSearch.Response(url, 200, """{"success":false,"error":"bad"}""") }
        val e4 = assertThrows(IllegalStateException::class.java) { bitSearch(biz, now = NOW_MS) }
        assertEquals("BitSearch 返回错误", e4.message)
        assertTrue(biz.requests().none { isHtmlUrl(it) })
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())
    }

    @Test
    fun htmlFallbackFailure_preservesRealHtmlError() {
        // API 429；HTML eu/to 都 503 → 必须抛真实 HTML 错误 HTTP 503（不是 429、不是空列表）。
        val both503 = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
            else SolidBitsearchSearch.Response(url, 503, "Service Unavailable")
        }
        val err = assertThrows(IllegalStateException::class.java) { solidSearch(both503, now = NOW_MS) }
        assertEquals("HTTP 503", err.message)
        assertEquals("429 已记录共享额度", RESET_MS, SolidBitsearchQuota.resetAtMs())
        val htmlReqs = both503.requests().filter { isHtmlUrl(it) }
        assertEquals("Solid 依次尝试 eu 与 to 两个 HTML 镜像", 2, htmlReqs.size)
        assertTrue(htmlReqs[0].startsWith("https://solidtorrents.eu/search?"))
        assertTrue(htmlReqs[1].startsWith("https://solidtorrents.to/search?"))
        assertTrue("HTTP 429 作为 suppressed 保留以便定位", err.suppressed.any { it.message == "HTTP 429" })

        // HTML 200 但结构异常 → 保留解析器错误，而不是回退前的 429。
        SolidBitsearchQuota.clear()
        val anomaly = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
            else SolidBitsearchSearch.Response(url, 200, "<html><body>oops</body></html>")
        }
        val err2 = assertThrows(IllegalStateException::class.java) { solidSearch(anomaly, now = NOW_MS) }
        assertEquals("SolidTorrents 返回异常页面", err2.message)

        // HTML 200 但验证页（BitSearch）→ 保留验证页错误。
        SolidBitsearchQuota.clear()
        val challenge = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
            else SolidBitsearchSearch.Response(url, 200, "<html><title>Just a moment...</title><div id=\"challenge-platform\"></div></html>")
        }
        val err3 = assertThrows(IllegalStateException::class.java) { bitSearch(challenge, now = NOW_MS) }
        assertEquals("BitSearch 返回验证页", err3.message)

        // reset 前直接 HTML 的传输异常（IOException）也被保留为真实错误。
        SolidBitsearchQuota.recordResetAt(RESET_MS, NOW_MS)
        val ioFetcher = FakeFetcher { url ->
            if (isApiUrl(url)) throw AssertionError("额度未重置前不应请求 API")
            throw java.io.IOException("connection reset by phase37")
        }
        val err4 = assertThrows(java.io.IOException::class.java) { bitSearch(ioFetcher, now = NOW_MS) }
        assertEquals("connection reset by phase37", err4.message)
        assertEquals(0, ioFetcher.requests().count { isApiUrl(it) })
    }

    @Test
    fun api429_thenHtmlZeroResult_returnsEmptyList() {
        val zeroFetcher = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
            else SolidBitsearchSearch.Response(url, 200, ZERO_PAGE)
        }
        assertTrue("BitSearch 429 → HTML 合法 0 结果 → 空列表（不抛错）", bitSearch(zeroFetcher, now = NOW_MS).isEmpty())
        assertTrue(zeroFetcher.requests().any { isHtmlUrl(it) })
        assertTrue(SolidBitsearchQuota.isExhausted(NOW_MS))

        // reset 前 Solid 直接 HTML 0 结果页：同样返回空，不请求 API。
        val solidZero = FakeFetcher { url ->
            if (isApiUrl(url)) throw AssertionError("reset 前不得请求 API")
            SolidBitsearchSearch.Response(url, 200, ZERO_PAGE)
        }
        assertTrue(solidSearch(solidZero, now = NOW_MS).isEmpty())
        assertEquals(0, solidZero.requests().count { isApiUrl(it) })
    }

    @Test
    fun api429WithoutResetAt_throws429WithoutQuotaWindowOrHtmlFallback() {
        val noLimit = """{"success":false,"error":"Too Many Requests"}"""
        val fetcher = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 429, noLimit)
            else throw AssertionError("429 无 resetAt 不得回退 HTML: $url")
        }
        val err = assertThrows(IllegalStateException::class.java) { solidSearch(fetcher, now = NOW_MS) }
        assertEquals("普通 429 必须原样抛 HTTP 429", "HTTP 429", err.message)
        assertEquals("无 resetAt 不记录额度窗口", 0L, SolidBitsearchQuota.resetAtMs())
        assertFalse(SolidBitsearchQuota.isExhausted(NOW_MS))
        assertTrue("429 无 resetAt 不得请求 HTML", fetcher.requests().none { isHtmlUrl(it) })

        // 阶段15 withOneRetry：第一次普通 429 后重试一次，第二次仍失败则抛原 429（不静默回退 HTML）。
        var attempts = 0
        val retried = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                NetworkPolicy.withOneRetry(delayMs = 0L) {
                    attempts += 1
                    SolidBitsearchSearch.search(
                        source = SOLID,
                        query = "Dune",
                        fetcher = FakeFetcher { url -> SolidBitsearchSearch.Response(url, 429, noLimit) },
                        parseApiJson = { raw -> SolidTorrentsParser.parse(raw) },
                        parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, SOLID, baseUrl) },
                        nowMs = { NOW_MS },
                    )
                }
            }
        }
        assertEquals("重试仍失败抛原错误", "HTTP 429", retried.message)
        assertEquals("withOneRetry 只重试一次（两次调用）", 2, attempts)
        assertEquals("重试过程中也不记录共享额度", 0L, SolidBitsearchQuota.resetAtMs())

        // 第一次普通 429 后，第二次成功：withOneRetry 返回真实 API 结果（阶段15语义恢复）。
        val apiJson =
            """{"success":true,"results":[{"id":"retry-ok","infohash":"${"cd".repeat(20)}","title":"Dune Retry OK","size":1234,"category":2,"seeders":1,"leechers":1}]}"""
        var tries = 0
        val recovered = runBlocking {
            NetworkPolicy.withOneRetry(delayMs = 0L) {
                tries += 1
                SolidBitsearchSearch.search(
                    source = BIT,
                    query = "Dune",
                    fetcher = FakeFetcher { url ->
                        if (tries == 1) SolidBitsearchSearch.Response(url, 429, noLimit)
                        else SolidBitsearchSearch.Response(url, 200, apiJson)
                    },
                    parseApiJson = { raw -> BitsearchJsonParser.parse(raw) },
                    parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, BIT, baseUrl) },
                    nowMs = { NOW_MS },
                )
            }
        }
        assertEquals("普通 429 经一次退避重试后成功", 2, tries)
        assertEquals(1, recovered.size)
        assertEquals("Dune Retry OK", recovered[0].title)
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())
    }

    @Test
    fun parseQuotaResetAt_requiresHttp429AndValidResetAt() {
        assertEquals(RESET_MS, SolidBitsearchSearch.parseQuotaResetAt(429, QUOTA_BODY))
        assertEquals(
            "只依赖 limit.resetAt，不依赖 error 文案/额度类型",
            RESET_MS,
            SolidBitsearchSearch.parseQuotaResetAt(429, """{"limit":{"resetAt":"2026-12-28T00:00:00.000Z"}}"""),
        )
        assertNull("200 即使正文含 resetAt 也不算额度耗尽", SolidBitsearchSearch.parseQuotaResetAt(200, QUOTA_BODY))
        assertNull("500 即使正文含 resetAt 也不算额度耗尽", SolidBitsearchSearch.parseQuotaResetAt(500, QUOTA_BODY))
        assertNull(SolidBitsearchSearch.parseQuotaResetAt(429, "not json"))
        assertNull(SolidBitsearchSearch.parseQuotaResetAt(429, "[]"))
        assertNull(SolidBitsearchSearch.parseQuotaResetAt(429, """{"success":false,"error":"Too Many Requests"}"""))
        assertNull(SolidBitsearchSearch.parseQuotaResetAt(429, """{"limit":{"resetAt":"not-a-time"}}"""))
        assertNull(SolidBitsearchSearch.parseQuotaResetAt(429, """{"limit":{"resetAt":null}}"""))

        // 过去/当前时间不打开额度窗口；多个 429 取较晚的 resetAt；过期自动失效。
        SolidBitsearchQuota.recordResetAt(NOW_MS, NOW_MS)
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())
        SolidBitsearchQuota.recordResetAt(RESET_MS, NOW_MS)
        SolidBitsearchQuota.recordResetAt(RESET_MS - 60_000, NOW_MS)
        assertEquals(RESET_MS, SolidBitsearchQuota.resetAtMs())
        assertTrue(SolidBitsearchQuota.isExhausted(NOW_MS))
        assertTrue(SolidBitsearchQuota.isExhausted(RESET_MS - 1))
        assertFalse(SolidBitsearchQuota.isExhausted(RESET_MS))
        assertEquals("过期后自动清理", 0L, SolidBitsearchQuota.resetAtMs())
    }

    // ------------------------------------------------------------------
    // 6. URL / 域名 / API 成功路径
    // ------------------------------------------------------------------

    @Test
    fun urlBuilders_useRequiredQueryShapeAndKeepLegacyApiUrls() {
        assertEquals(
            listOf(
                "https://solidtorrents.eu/search?q=Dune&sortBy=seeders&order=desc&page=1",
                "https://solidtorrents.to/search?q=Dune&sortBy=seeders&order=desc&page=1",
            ),
            SolidBitsearchSearch.htmlUrls(SOLID, "Dune"),
        )
        assertEquals(
            listOf("https://bitsearch.eu/search?q=Dune&sortBy=seeders&order=desc&page=1"),
            SolidBitsearchSearch.htmlUrls(BIT, "Dune"),
        )
        assertEquals(
            "空格按既有 urlEnc 编码为 +",
            "https://solidtorrents.eu/search?q=Dune+Part+Two&sortBy=seeders&order=desc&page=1",
            SolidBitsearchSearch.htmlUrls(SOLID, "Dune Part Two").first(),
        )
        // API 地址保持原有语义（Solid category=all&sort=seeders；BitSearch page/limit/sort/order）。
        assertEquals(
            listOf(
                "https://solidtorrents.eu/api/v1/search?q=Dune&category=all&sort=seeders",
                "https://solidtorrents.to/api/v1/search?q=Dune&category=all&sort=seeders",
            ),
            SolidBitsearchSearch.apiUrls(SOLID, "Dune"),
        )
        assertEquals(
            listOf("https://bitsearch.eu/api/v1/search?q=Dune&page=1&limit=100&sort=seeders&order=desc"),
            SolidBitsearchSearch.apiUrls(BIT, "Dune"),
        )
    }

    @Test
    fun absoluteUrlsUseActualSuccessfulDomain() {
        val eu = TorrentListHtmlParser.parse(SOLID_HTML, SOLID, SOLID_BASE)
        val to = TorrentListHtmlParser.parse(SOLID_HTML, SOLID, SOLID_TO_BASE)
        assertTrue(eu.all { it.href!!.startsWith("https://solidtorrents.eu/torrent/") })
        assertTrue(eu.all { it.torrent!!.startsWith("https://solidtorrents.eu/download/torrent/") })
        assertTrue(to.all { it.href!!.startsWith("https://solidtorrents.to/torrent/") })
        assertTrue(to.all { it.torrent!!.startsWith("https://solidtorrents.to/download/torrent/") })

        // coordinator：API 429；HTML eu 503、to 200 → 产出 URL 必须用实际成功的 to 域名。
        val fetcher = FakeFetcher { url ->
            when {
                isApiUrl(url) -> SolidBitsearchSearch.Response(url, 429, QUOTA_BODY)
                url.contains("solidtorrents.eu/search?") -> SolidBitsearchSearch.Response(url, 503, "Service Unavailable")
                url.contains("solidtorrents.to/search?") -> SolidBitsearchSearch.Response(url, 200, SOLID_HTML)
                else -> SolidBitsearchSearch.Response(url, 404, "Not Found")
            }
        }
        val items = solidSearch(fetcher, now = NOW_MS)
        assertEquals(20, items.size)
        assertTrue(items.all { it.href!!.startsWith("https://solidtorrents.to/torrent/") })
        assertTrue(items.all { it.torrent!!.startsWith("https://solidtorrents.to/download/torrent/") })
        // 同一份样本换 BitSearch：域名用 bitsearch.eu（实际成功域名）。
        val bitItems = TorrentListHtmlParser.parse(BIT_HTML, BIT, BIT_BASE)
        assertTrue(bitItems.all { it.href!!.startsWith("https://bitsearch.eu/torrent/") })
        assertTrue(bitItems.all { it.torrent!!.startsWith("https://bitsearch.eu/download/torrent/") })
    }

    @Test
    fun apiSuccess_returnsApiItemsWithoutHtmlFallback() {
        val apiJson =
            """{"success":true,"results":[{"id":"bs1","infohash":"${"ab".repeat(20)}","title":"Dune Api","size":2048,"seeders":5,"leechers":2,"updatedAt":"2026-02-03T04:05:06.000Z"}]}"""
        val fetcher = FakeFetcher { url ->
            if (isApiUrl(url)) SolidBitsearchSearch.Response(url, 200, apiJson)
            else throw AssertionError("API 成功时不应请求 HTML: $url")
        }
        val items = bitSearch(fetcher, now = NOW_MS)
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("bitsearch:bs1", item.id)
        assertEquals("bitsearch", item.source)
        assertEquals("ab".repeat(20), item.infoHash)
        assertEquals(2048L, item.size)
        assertEquals("2026-02-03T04:05:06.000Z", item.createdAt)
        assertEquals(5, item.seeders)
        assertEquals(2, item.leechers)
        assertEquals("magnet:?xt=urn:btih:${"ab".repeat(20)}&dn=Dune%20Api", item.magnet)
        assertNull("BitSearch API 路径 format 保持 null（旧语义）", item.format)
        assertEquals(0L, SolidBitsearchQuota.resetAtMs())
        assertEquals(1, fetcher.requests().size)
        assertTrue(isApiUrl(fetcher.requests()[0]))
    }

    // ------------------------------------------------------------------
    // 7. 接线契约（仓库/健康探测/回归保护）与正则兼容
    // ------------------------------------------------------------------

    @Test
    fun repositoryWiring_usesFallbackForSearchAndHealthProbe() {
        val repo = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt")

        val solidFn = extractFunction(repo, "private suspend fun searchSolidTorrents")
        assertTrue("Solid 必须继续走 SolidTorrentsParser.parse(raw)", solidFn.contains("SolidTorrentsParser.parse(raw)"))
        assertTrue(
            "Solid 必须保留现有 broad 相关性后过滤",
            solidFn.contains("HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD)"),
        )
        assertTrue(solidFn.contains("SolidBitsearchSearch.search("))
        assertTrue(solidFn.contains("TorrentListHtmlParser.parse(html, SolidBitsearchSearch.SOURCE_SOLID, baseUrl)"))
        assertFalse("Solid 不得再直接用 fetchFirst 打 API", solidFn.contains("fetchFirst("))

        val bitFn = extractFunction(repo, "private suspend fun searchBitsearch")
        assertTrue(bitFn.contains("BitsearchJsonParser.parse(body)"))
        assertTrue(bitFn.contains("TorrentListHtmlParser.parse(html, SolidBitsearchSearch.SOURCE_BITSEARCH, baseUrl)"))
        assertFalse("BitSearch 保持上游查询语义，不做 broad 过滤", bitFn.contains("isRelevantItem("))

        val probeFn = extractFunction(repo, "private suspend fun probeSource(")
        assertTrue(probeFn.contains("if (sourceId == \"solidtorrents\" || sourceId == \"bitsearch\")"))
        assertTrue(probeFn.contains("return probeSolidBitsearch(client, sourceId)"))

        val probeHelper = extractFunction(repo, "private suspend fun probeSolidBitsearch")
        assertTrue("健康探测复用搜索的共享额度 + HTML 回退 coordinator", probeHelper.contains("SolidBitsearchSearch.search("))
        assertTrue(probeHelper.contains("parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, sourceId, baseUrl) }"))
        assertTrue(probeHelper.contains("SolidTorrentsParser.parse(body)"))
        assertTrue(probeHelper.contains("BitsearchJsonParser.parse(body)"))

        // 探测与搜索共享同一额度门：记录额度后，按探测查询词 ubuntu 走直接 HTML，不撞 API。
        SolidBitsearchQuota.recordResetAt(RESET_MS, NOW_MS)
        val probeFetcher = FakeFetcher { url ->
            if (isApiUrl(url)) throw AssertionError("额度未重置前探测不得撞 API: $url")
            SolidBitsearchSearch.Response(url, 200, SOLID_HTML)
        }
        val probeItems = runBlocking {
            SolidBitsearchSearch.search(
                source = SOLID,
                query = "ubuntu",
                fetcher = probeFetcher,
                parseApiJson = { raw -> SolidTorrentsParser.parse(raw) },
                parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, SOLID, baseUrl) },
                nowMs = { NOW_MS },
            )
        }
        // 探测只要求可解析（真实样本标题与 ubuntu 无关，coordinator 不做相关性过滤——过滤在 searchSolidTorrents 层）。
        assertEquals(20, probeItems.size)
        assertEquals(0, probeFetcher.requests().count { isApiUrl(it) })
        assertEquals(
            listOf("https://solidtorrents.eu/search?q=ubuntu&sortBy=seeders&order=desc&page=1"),
            probeFetcher.requests(),
        )
    }

    @Test
    fun newParserHelpers_useAndroidCompatibleRegexAndNoAndroidImports() {
        val files = listOf("TorrentListHtmlParser.kt", "SolidBitsearchSearch.kt", "BitsearchJsonParser.kt")
        val forbidden = listOf(
            "RegexOption",
            "java.util.regex",
            "CANON_EQ",
            "UNICODE_CHARACTER_CLASS",
            "UNICODE_CASE",
            "COMMENTS",
            "(?U)",
            "(?c)",
            "(?x)",
        )
        for (name in files) {
            val src = readSource("app/src/main/java/com/qiukkkk/btsearch/data/$name")
            for (flag in forbidden) {
                assertFalse("$name 不得使用 Android 不兼容的正则写法：$flag", src.contains(flag))
            }
            assertFalse("$name 不得依赖 Android/Compose", src.contains("import android.") || src.contains("import androidx."))
        }
        // 既有 BtRepository 也不得因阶段 37 改动引入不兼容写法。
        val repo = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt")
        for (flag in forbidden) {
            assertFalse("BtRepository.kt 不得引入 Android 不兼容的正则写法：$flag", repo.contains(flag))
        }
    }
}
