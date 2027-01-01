package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BitsearchJsonParser
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.SolidBitsearchQuota
import com.qiukkkk.btsearch.data.SolidBitsearchSearch
import com.qiukkkk.btsearch.data.SolidTorrentsParser
import com.qiukkkk.btsearch.data.TorrentListHtmlParser
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 阶段38：搜索源安全与三端一致性回归（Android 相应层）。
 *
 *  - F-1：非回环 SOCKS 被拒（HTTP 代理与回环 SOCKS 保持可用）；
 *  - F-3：429 无 resetAt 不记录共享额度、不回退 HTML（保留 429 给 withOneRetry）；
 *  - F-5：类别文本/API 数字同一套映射，type/format 一致；provider 与源名一致；hash 冲突隔离。
 */
class Phase38SourceSecurityTest {

    companion object {
        private const val SOLID = SolidBitsearchSearch.SOURCE_SOLID
        private const val BIT = SolidBitsearchSearch.SOURCE_BITSEARCH
        private val HASH_A = "a".repeat(40)
        private val HASH_B = "b".repeat(40)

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
    }

    private fun card(
        title: String = "Dune",
        category: String = "Movies/BluRay",
        magnetHash: String = HASH_A,
        downloadHash: String = HASH_A,
        magnetHref: String? = null,
    ): String {
        val magnet = magnetHref ?: "magnet:?xt=urn:btih:$magnetHash&amp;dn=$title&amp;tr=udp%3A%2F%2Ftracker.example%3A80%2Fannounce"
        return """
            <div class="torrent-result-card p-4">
              <h3><a href="/torrent/listing-1" data-listed-torrent="listing-1">$title</a></h3>
              <div class="torrent-result-meta mb-3">
                <span><i class="fas fa-folder"></i><span>$category</span></span>
                <span><i class="fas fa-download"></i><span>1.00 GB</span></span>
                <span><i class="fas fa-calendar"></i><span>01/02/2024</span></span>
              </div>
              <span data-swarm-field="seeders">5</span><span data-swarm-field="leechers">2</span>
              <a href="/download/torrent/$downloadHash">Torrent</a>
              <a href="$magnet">Magnet</a>
            </div>
        """.trimIndent()
    }

    private fun page(cards: String): String =
        """<html><body><div class="torrent-results">$cards</div><span>Found 1 results</span></body></html>"""

    @Before
    fun setUp() {
        SolidBitsearchQuota.clear()
    }

    @After
    fun tearDown() {
        SolidBitsearchQuota.clear()
    }

    // ------------------------------------------------------------------
    // F-1
    // ------------------------------------------------------------------

    @Test
    fun f1_parseProxy_rejectsNonLoopbackSocks_butKeepsHttpProxyAndLoopbackSocks() {
        for (bad in listOf(
            "socks5://10.0.0.5:9050",
            "socks://remote.example:9050",
            "socks5://[2001:db8::1]:9050",
            "socks5://192.168.1.2:1080",
        )) {
            assertNull("非回环 SOCKS 必须拒绝：$bad", BtRepository.parseProxy(bad))
            assertFalse("非回环 SOCKS 不合法：$bad", BtRepository.isValidProxy(bad))
        }
        // HTTP 代理（任意主机）和本机回环 SOCKS 保持可用。
        assertNotNull("HTTP 代理不受 SOCKS 回环限制", BtRepository.parseProxy("http://10.0.0.5:7890"))
        assertNotNull(BtRepository.parseProxy("socks5://127.0.0.1:9050"))
        assertNotNull(BtRepository.parseProxy("socks5://localhost:9150"))
        assertNotNull(BtRepository.parseProxy("socks5://[::1]:9050"))
    }

    @Test
    fun f3_api429WithoutResetAt_doesNotRecordQuotaOrFallbackToHtml() {
        val noLimit = """{"success":false,"error":"Too Many Requests"}"""
        val requests: MutableList<String> = Collections.synchronizedList(ArrayList())
        val fetcher = SolidBitsearchSearch.Fetcher { url ->
            requests.add(url)
            if (url.contains("/api/v1/search?")) {
                SolidBitsearchSearch.Response(url, 429, noLimit)
            } else {
                throw AssertionError("429 无 resetAt 不得回退 HTML：$url")
            }
        }
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                SolidBitsearchSearch.search(
                    source = SOLID,
                    query = "Dune",
                    fetcher = fetcher,
                    parseApiJson = { raw -> SolidTorrentsParser.parse(raw) },
                    parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, SOLID, baseUrl) },
                    nowMs = { 1_800_000_000_000L },
                )
            }
        }
        assertEquals("HTTP 429", ex.message)
        assertEquals("无 resetAt 不记录共享额度", 0L, SolidBitsearchQuota.resetAtMs())
        assertFalse(SolidBitsearchQuota.isExhausted(1_800_000_000_000L))
        val snapshot = synchronized(requests) { requests.toList() }
        assertTrue("不得请求 HTML 回退", snapshot.none { it.contains("&sortBy=seeders") })
        assertEquals("Solid 双 API 镜像都尝试（均普通 429）", 2, snapshot.count { it.contains("/api/v1/search?") })
    }

    // ------------------------------------------------------------------
    // F-5
    // ------------------------------------------------------------------

    @Test
    fun f5_categoryTable_matchesSpec_andDropsConflictingAliases() {
        val expected = mapOf(
            "Movies" to 2, "Movies/BluRay" to 2, "HD Movies" to 2,
            "TV" to 3, "TV/HD" to 3,
            "Anime" to 4, "Animation" to 4, "Anime/Subbed" to 4,
            "Softwares" to 5, "Softwares/Mac" to 5,
            "Games" to 6, "Games/PC" to 6,
            "Music" to 7, "Music/Lossless" to 7, "AudioBook" to 7, "AudioBook/Fiction" to 7,
            "Ebook" to 9, "Ebook/Course/Ebook" to 9, "Course" to 9,
            "XXX" to 10,
            "Other" to 1, "Other/Audio" to 1, "Other/Video" to 1,
        )
        for ((text, number) in expected) {
            assertEquals("类别文本 $text → $number", number, TorrentListHtmlParser.categoryNumberOf(text))
        }
        for (neutral in listOf("Audio", "Podcasts", "Podcast", "Erotic", "Docs", "Doc", "Programs", "Show", "Others", "TotallyUnknown")) {
            assertNull("规范外/已移除别名不得映射：$neutral", TorrentListHtmlParser.categoryNumberOf(neutral))
        }
        assertNull(TorrentListHtmlParser.categoryNumberOf(""))
        assertNull(TorrentListHtmlParser.categoryNumberOf(null))
        assertEquals("API 数字类别沿用既有 SOLID_CAT_MAP", 2, TorrentListHtmlParser.categoryNumberOf("2"))
        assertEquals("API 数字字符串 7 → 7", 7, TorrentListHtmlParser.categoryNumberOf("7"))
    }

    @Test
    fun f5_bitsearchApiAndHtml_useSameCategoryDecision_providerAndHashPriority() {
        val apiJson =
            """{"success":true,"results":[{"id":"b1","title":"Dune","infohash":"$HASH_A","size":1000,"category":2,"seeders":5,"leechers":2},{"id":"b2","title":"Dune Song","infohash":"$HASH_B","size":1000,"category":7}]}"""
        val api = BitsearchJsonParser.parse(apiJson)
        assertEquals(2, api.size)
        assertEquals("电影", api[0].type)
        assertEquals("Video", api[0].format)
        assertEquals("bitsearch", api[0].provider)
        assertEquals("音乐", api[1].type)
        assertEquals("Audio", api[1].format)

        val html = TorrentListHtmlParser.parse(page(card(category = "Movies/BluRay")), BIT, "https://bitsearch.eu/search?q=Dune").single()
        assertEquals("API category=2 与 HTML Movies/BluRay 的 type 一致", api[0].type, html.type)
        assertEquals("API category=2 与 HTML Movies/BluRay 的 format 一致", api[0].format, html.format)
        assertEquals("bitsearch", html.provider)

        val solidHtml = TorrentListHtmlParser.parse(page(card(category = "Movies/BluRay")), SOLID, "https://solidtorrents.eu/search?q=Dune").single()
        assertEquals(SOLID, solidHtml.provider)
        assertEquals("电影", solidHtml.type)
        assertEquals("Video", solidHtml.format)

        // 阶段38：Android Solid 搜索出口补齐 provider（SolidTorrentsParser 本身未改）。
        val repo = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt")
        val solidFn = extractFunction(repo, "private suspend fun searchSolidTorrents")
        assertTrue("Solid API/HTML 搜索出口补齐 provider=source", solidFn.contains("item.copy(provider = item.source)"))

        // 下载声明与磁力主题矛盾时不能任选一边。
        val mismatch = TorrentListHtmlParser.parse(
            page(card(downloadHash = HASH_B, magnetHash = HASH_A)),
            SOLID,
            "https://solidtorrents.eu/search?q=Dune",
        ).single()
        assertTrue(mismatch.identity.conflict)
        assertNull(mismatch.infoHash)
        assertNull(mismatch.magnet)
        assertNull(mismatch.torrent)
        assertNull(mismatch.href)

        // magnet hash 无效时回退下载链接 hash，并重建 magnet（与插件/桌面一致）。
        val fallback = TorrentListHtmlParser.parse(
            page(card(magnetHash = "not-a-valid-hash", downloadHash = HASH_B)),
            SOLID,
            "https://solidtorrents.eu/search?q=Dune",
        ).single()
        assertEquals("magnet 无效时回退下载链接 hash", HASH_B, fallback.infoHash)
        assertTrue("重建的 magnet 含下载链接 hash", fallback.magnet.orEmpty().contains("urn:btih:$HASH_B"))
    }
}
