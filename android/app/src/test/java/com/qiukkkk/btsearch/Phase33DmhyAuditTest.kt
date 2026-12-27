package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.DmhyParser
import com.qiukkkk.btsearch.data.HashAndFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 33 补：DMHY 直连 RSS 修复（纯 Kotlin / JVM 可测）。
 * 对齐插件 parseDmhyRss / 桌面 src_dmhy：
 * 1. enclosure 是磁力：magnet 原样保留（Base32 + dn + tracker），torrent=null；length="1" 占位 → size=null；
 * 2. enclosure 是 torrent（HTTP）且 URL 带 xt=urn:btih:：torrent 保留，magnet 用 hex+dn 生成；length > 1024 才作为 size；
 * 3. 无 hash 的非磁力链接：magnet=null、torrent 保留、size 仍按 >1024 口径；
 * 4. 真实 dmhy__三体.xml（23 条）：title/publisher/infoHash/magnet/torrent/size/type 与插件/桌面输出对齐；
 * 5. 源码契约：searchDmhy 委托 DmhyParser，旧 `encLen > 0L` / 按 hash 重建磁力逻辑不再存在。
 */
class Phase33DmhyAuditTest {

    private val hashB32 = "WD2Z2SVVPK66W2UXOPWWLAF3R233GF5D"
    private val hashHex = "b0f59d4ab57abdeb6a9773ed6580bb8eb7b317a3"

    @Test
    fun dmhyRealSanTiFixture_matchesPluginAndDesktopFields() {
        val xml = fixture("dmhy__三体.xml") ?: return
        val items = DmhyParser.parse(xml)
        val blocks = Regex("(?is)<item\\b[^>]*>(.*?)</item>").findAll(xml).map { it.groupValues[1] }.toList()
        assertEquals("真实 DMHY 三体 fixture 条数", 23, blocks.size)
        assertEquals("Android 解析条数", 23, items.size)

        for ((idx, block) in blocks.withIndex()) {
            val item = items[idx]
            val rawTitle = xmlTag(block, "title").orEmpty()
            val rawEnc = xmlAttr(block, "enclosure", "url").orEmpty()
            assertEquals("[$idx] title", rawTitle, item.title)
            assertEquals("[$idx] publisher", xmlTag(block, "author").orEmpty(), item.publisher)
            assertEquals("[$idx] href", xmlTag(block, "link"), item.href)
            assertEquals("[$idx] createdAt", xmlTag(block, "pubDate"), item.createdAt)
            assertEquals("[$idx] type", HashAndFormat.normalizeCategory(xmlTag(block, "category").orEmpty(), rawTitle), item.type)
            // 真实 DMHY enclosure 全是磁力：原样保留（Base32 + dn + 全部 tracker），不是按 hex 重建的短磁力。
            assertTrue("[$idx] enclosure 应为 magnet", rawEnc.startsWith("magnet:?xt=urn:btih:"))
            assertEquals("[$idx] magnet 原样保留", rawEnc, item.magnet)
            assertNull("[$idx] 磁力 enclosure 不应设 torrent", item.torrent)
            assertNull("[$idx] length=1 占位不应是 1 字节", item.size)
            assertEquals("[$idx] infoHash 由 enclosure 归一", HashAndFormat.infoHashOf(rawEnc), item.infoHash)
            assertTrue("[$idx] infoHash 应为 40 位小写 hex", item.infoHash!!.matches(Regex("[0-9a-f]{40}")))
            assertEquals("dmhy", item.source)
            assertEquals(listOf("dmhy"), item.sources)
        }

        // 真实分布：季度全集 4 → 合集；動畫 18 → 动画；其他 1（PDF）→ 其他。
        assertEquals(mapOf("合集" to 4, "动画" to 18, "其他" to 1), items.groupingBy { it.type }.eachCount())

        // 与插件 parseDmhyRss 当前真实输出逐项核对（阶段 32 raw；另见 android/crosscheck/dmhy-* 三端全量对照）。
        val first = items[0]
        assertEquals("[GM-Team][国漫][三体][The Three-Body Problem][2022][01-15 Fin][AVC][GB][1080P]", first.title)
        assertEquals("合集", first.type)
        assertEquals("GMTeam", first.publisher)
        assertEquals(hashHex, first.infoHash)
        assertEquals(4989, first.magnet!!.length)
        assertTrue(first.magnet!!.contains("urn:btih:$hashB32"))
        assertTrue(first.magnet!!.contains("tr="))
        assertNotEquals(
            "原始磁力（Base32 + tracker）不得退化成按 hex 重建的 dn 磁力",
            HashAndFormat.magnetOf(first.infoHash, first.title),
            first.magnet,
        )

        val second = items[1]
        assertEquals("speeddrift", second.publisher)
        assertEquals("合集", second.type)
        assertEquals("d513a836c4a154e32bb5988699850e39b9134804", second.infoHash)
        assertEquals(932, second.magnet!!.length)

        val third = items[2]
        assertEquals("GMTeam", third.publisher)
        assertEquals("动画", third.type)
        assertEquals("9a26ff2ee096861c2b8db0c6786051b16f8836af", third.infoHash)
        assertEquals(4989, third.magnet!!.length)

        val pdf = items[22]
        assertEquals("[刘慈欣][三体3-死神永生]PDF-全本下载", pdf.title)
        assertEquals("其他", pdf.type)
        assertEquals("科多大王", pdf.publisher)
        assertEquals("bcf840aac9b3d64331b620596ca824c1bbbdd9ec", pdf.infoHash)
        assertEquals(1105, pdf.magnet!!.length)
    }

    @Test
    fun dmhyMagnetEnclosure_preservesOriginalMagnetTrackers_andLengthPlaceholder() {
        val magnet =
            "magnet:?xt=urn:btih:$hashB32&dn=%5BTest%5D+Show&" +
                "tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&" +
                "tr=https%3A%2F%2Fexample.com%2Fannounce"
        val xml = rss(
            itemXml(
                title = "Test Show S01E01 1080p",
                enclosureUrl = magnet,
                length = "1",
                author = "测试发布者",
                category = "動畫",
            ),
            itemXml(
                title = "Test Show S01E02 1080p",
                enclosureUrl = magnet,
                length = "2048",
                author = "测试发布者",
                category = "動畫",
            ),
        )
        val items = DmhyParser.parse(xml)
        assertEquals(2, items.size)
        val first = items[0]
        assertEquals("磁力 URL 原样保留", magnet, first.magnet)
        assertTrue(first.magnet!!.contains("urn:btih:$hashB32"))
        assertTrue("dn 保留", first.magnet!!.contains("dn=%5BTest%5D+Show"))
        assertTrue("tracker 1 保留", first.magnet!!.contains("tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce"))
        assertTrue("tracker 2 保留", first.magnet!!.contains("tr=https%3A%2F%2Fexample.com%2Fannounce"))
        assertNotEquals(HashAndFormat.magnetOf(hashHex, first.title), first.magnet)
        assertNull("磁力 enclosure 无 torrent", first.torrent)
        assertNull("length=1 占位 → null", first.size)
        assertEquals(hashHex, first.infoHash)
        assertEquals("dmhy:$hashHex", first.id)
        assertEquals("Test Show S01E01 1080p", first.title)
        assertEquals("测试发布者", first.publisher)
        assertEquals("动画", first.type)
        assertEquals("https://share.dmhy.org/topics/view/1", first.href)
        assertEquals("Sun, 16 Apr 2023 14:30:24 +0800", first.createdAt)
        // length > 1024 在磁力 enclosure 上同样生效（与插件/桌面一致）。
        assertEquals(2048L, items[1].size)
        assertEquals(magnet, items[1].magnet)
    }

    @Test
    fun dmhyTorrentEnclosure_withHash_keepsTorrent_generatesHexMagnet_sizeThreshold() {
        val hex = "0123456789abcdef0123456789abcdef01234567"
        val torrentUrl = "https://share.dmhy.org/topics/download/637444_abc.torrent?xt=urn:btih:$hex&dn=ignored"
        val xml = rss(
            itemXml(title = "Torrent Enclosure S01E01 1080p", enclosureUrl = torrentUrl, length = "1"),
            itemXml(title = "Torrent Enclosure S01E02 1080p", enclosureUrl = torrentUrl, length = "1024"),
            itemXml(title = "Torrent Enclosure S01E03 1080p", enclosureUrl = torrentUrl, length = "1025"),
            itemXml(title = "Torrent Enclosure S01E04 1080p", enclosureUrl = torrentUrl, length = "2048"),
        )
        val items = DmhyParser.parse(xml)
        assertEquals(4, items.size)
        for (item in items) {
            assertEquals("torrent 链接保留", torrentUrl, item.torrent)
            assertEquals("hash 保持由 enclosure 解析", hex, item.infoHash)
            val expectedMagnet = HashAndFormat.magnetOf(hex, item.title)!!
            assertEquals("magnet 生成 hex+dn", expectedMagnet, item.magnet)
            assertTrue(item.magnet!!.startsWith("magnet:?xt=urn:btih:$hex&dn="))
            assertTrue("dn 使用标题", item.magnet!!.contains("Torrent%20Enclosure%20S01E"))
            assertFalse("不得把 xt 的 dn 参数带入重建磁力", item.magnet!!.contains("ignored"))
            assertEquals("动画", item.type) // category 動畫 优先
        }
        assertNull("length=1 → null", items[0].size)
        assertNull("length=1024 不算有效（需 >1024）", items[1].size)
        assertEquals(1025L, items[2].size)
        assertEquals(2048L, items[3].size)
    }

    @Test
    fun dmhyNoHashNonMagnet_magnetNull_torrentKept_andMagnetWithoutHashPreserved() {
        val noHashTorrent = "https://example.com/downloads/NoHash.torrent"
        val noHashMagnet = "magnet:?dn=No+Hash"
        val xml = rss(
            itemXml(title = "No Hash Link 2024 1080p", enclosureUrl = noHashTorrent, length = "1", category = "其他"),
            itemXml(title = "No Hash Link 2024 720p", enclosureUrl = noHashTorrent, length = "4096", category = "其他"),
            itemXml(title = "No Hash Magnet 2024 1080p", enclosureUrl = noHashMagnet, length = "1", category = "其他"),
        )
        val items = DmhyParser.parse(xml)
        assertEquals(3, items.size)
        val first = items[0]
        assertNull("无 hash 非磁力 → magnet null", first.magnet)
        assertNull(first.infoHash)
        assertEquals("无 hash 非磁力 → torrent 保留", noHashTorrent, first.torrent)
        assertNull(first.size)
        assertEquals("电影", first.type)

        val second = items[1]
        assertNull(second.magnet)
        assertNull(second.infoHash)
        assertEquals(noHashTorrent, second.torrent)
        assertEquals(4096L, second.size)

        val third = items[2]
        assertEquals("无 btih 的 magnet enclosure 也原样保留", noHashMagnet, third.magnet)
        assertNull(third.infoHash)
        assertNull("magnet enclosure → torrent null", third.torrent)
        assertNull(third.size)
        assertEquals("电影", third.type)
    }

    @Test
    fun sourceContract_dmhyParserAndRepositoryWiring() {
        val repo = mainSource("BtRepository.kt")
        val searchDmhy = repoFunction("searchDmhy", "// --- 10. EZTV ---")
        assertTrue("searchDmhy 必须委托 DmhyParser.parse", searchDmhy.contains("DmhyParser.parse(xml)"))
        assertTrue("searchDmhy 保留原 DMHY RSS URL", searchDmhy.contains("https://www.dmhy.org/topics/rss/rss.xml?keyword="))
        assertTrue("searchDmhy 保留 execGet", searchDmhy.contains("execGet(client, url)"))
        assertFalse("旧 length > 0 逻辑不得回归", searchDmhy.contains("it > 0L"))
        assertFalse("旧按 hash 重建磁力不得回归", searchDmhy.contains("magnetOf("))
        assertFalse("解析逻辑只在 DmhyParser，searchDmhy 不再内联 RSS_ITEM_RE", searchDmhy.contains("RSS_ITEM_RE"))

        val parser = mainSource("DmhyParser.kt")
        assertTrue(parser.contains("private const val MIN_TRUSTED_ENCLOSURE_LENGTH = 1024L"))
        assertTrue(parser.contains("?.takeIf { it > MIN_TRUSTED_ENCLOSURE_LENGTH }"))
        assertFalse("size 不得再接受 length > 0（1 字节占位）", parser.contains("it > 0L"))
        assertTrue(parser.contains("val hash = HashAndFormat.infoHashOf(encUrl)"))
        assertTrue(parser.contains("val isMagnet = encUrl?.startsWith(\"magnet:\", ignoreCase = true) == true"))
        assertTrue(parser.contains("val torrent = if (isMagnet) null else encUrl?.takeIf { isHttpTorrentLink(it) }"))
        assertTrue(parser.contains("val magnet = if (isMagnet) encUrl else hash?.let { HashAndFormat.magnetOf(hash, title) }"))
        assertTrue(parser.contains("id = \"dmhy:\${hash ?: idx}\""))
        assertTrue(parser.contains("type = HashAndFormat.normalizeCategory(category, title)"))
        assertTrue(parser.contains("size = encLen"))
        assertTrue(parser.contains("createdAt = pubDate"))
        assertTrue(parser.contains("torrent = torrent"))
        assertTrue(parser.contains("href = href"))
        assertTrue(parser.contains("publisher = author"))
        assertTrue(parser.contains("infoHash = hash"))
        assertFalse("DmhyParser 不得依赖 Android", parser.contains("import android."))
        assertFalse("DmhyParser 不得依赖 androidx", parser.contains("import androidx."))
        assertFalse("DmhyParser 不得依赖 okhttp/网络", parser.contains("okhttp"))
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun rss(vararg items: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>DMHY</title>" +
            items.joinToString("") + "</channel></rss>"

    private fun itemXml(
        title: String,
        enclosureUrl: String,
        length: String? = "1",
        author: String = "Tester",
        category: String = "動畫",
        link: String = "https://share.dmhy.org/topics/view/1",
        pubDate: String = "Sun, 16 Apr 2023 14:30:24 +0800",
    ): String = buildString {
        append("<item><title><![CDATA[").append(title).append("]]></title>")
        append("<link>").append(link).append("</link>")
        append("<pubDate>").append(pubDate).append("</pubDate>")
        append("<author><![CDATA[").append(author).append("]]></author>")
        append("<category domain=\"http://share.dmhy.org/topics/list/sort_id/1\"><![CDATA[")
            .append(category).append("]]></category>")
        append("<enclosure url=\"").append(xmlEscape(enclosureUrl)).append("\"")
        if (length != null) append(" length=\"").append(length).append("\"")
        append(" type=\"application/x-bittorrent\" />")
        append("</item>")
    }

    private fun xmlTag(block: String, tag: String): String? {
        val re = Regex("(?is)<$tag\\b[^>]*>(.*?)</$tag>")
        val raw = re.find(block)?.groupValues?.get(1) ?: return null
        val unwrapped = raw.trim().removePrefix("<![CDATA[").removeSuffix("]]>").trim()
        return HashAndFormat.decodeHtmlEntities(unwrapped)
    }

    private fun xmlAttr(block: String, tag: String, attr: String): String? {
        val tagRe = Regex("(?is)<$tag\\b([^>]*)/?>")
        val attrs = tagRe.find(block)?.groupValues?.get(1) ?: return null
        val attrRe = Regex("(?i)\\b$attr\\s*=\\s*[\"']([^\"']+)[\"']")
        val raw = attrRe.find(attrs)?.groupValues?.get(1) ?: return null
        return HashAndFormat.decodeHtmlEntities(raw.trim())
    }

    private fun fixture(name: String): String? {
        val dirs = listOf(
            File("bt-local-build-phase32/live-audit/raw"),
            File("../bt-local-build-phase32/live-audit/raw"),
            File("A:/DSH默认工作区/bt-local-build-phase32/live-audit/raw"),
            File(System.getProperty("user.dir") ?: ".", "bt-local-build-phase32/live-audit/raw"),
        )
        val dir = dirs.firstOrNull { it.isDirectory } ?: return null
        return File(dir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8)
    }

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("bt-search-android/$relative"),
            File("../$relative"),
            File("../bt-search-android/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    private fun mainSource(name: String): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/$name").readText(Charsets.UTF_8)

    private fun repoFunction(name: String, nextMarker: String): String {
        val repo = mainSource("BtRepository.kt")
        val start = repo.indexOf("private fun $name(").takeIf { it >= 0 }
            ?: error("找不到 BtRepository.$name")
        val end = repo.indexOf(nextMarker, start)
        require(end > start) { "找不到 BtRepository.$name 的下一分段 $nextMarker" }
        return repo.substring(start, end)
    }
}
