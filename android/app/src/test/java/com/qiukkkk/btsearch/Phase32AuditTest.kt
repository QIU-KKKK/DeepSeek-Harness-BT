package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.Bt4gParser
import com.qiukkkk.btsearch.data.HashAndFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 32 Android 最后一致性收尾（纯 Kotlin / JVM 可测）：
 * 1. RAW 标题规则锁定：`生肉|(?<![a-z0-9])raw(?![a-z0-9])`（与插件/桌面同一规则）。
 *    `_RAW_` / `生肉` / `raw` 命中；`draw` / `raws` / `Erai_raws` 不命中；RAW 优先级不变
 *    （漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他）。
 * 2. BT4G title 空白折叠对齐插件 `parseBt4gRss` / 桌面 `src_bt4g`：XML 实体单遍解码后
 *    `\s+` → 单空格并 trim；折叠后的 title 用于 BtItem.title、format 比较、guessTypeFromTitle、
 *    magnet `dn` 兜底；实体只解码一遍（不再对已解码 title 二次解码）。
 * 3. 真实 BT4G fixtures（`bt-local-build-phase29/live-audit/raw/bt4g__*.xml`，4 个 RSS / 60 条）：
 *    至少 2 条多空格标题（Dune / Frieren 各 1 条）折叠；所有输出 title 无连续空白/首尾空白。
 */
class Phase32AuditTest {

    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)
    private val hashC = "c".repeat(40)
    private val hashD = "d".repeat(40)

    // ------------------------------------------------------------------
    // 1. RAW 标题规则
    // ------------------------------------------------------------------
    @Test
    fun titleRaw_matchesUnderscoreChineseAndStandalone() {
        // 独立 raw：空白/方括号/下划线分隔都命中（与插件/桌面 ASCII 边界语义一致）。
        val rawTitles = listOf(
            "Show RAW 1080p",
            "Show raw 1080p",
            "[RAW] Show 1080p",
            "Show _RAW_ 1080p",
            "Show_RAW_1080p",
            "Show _raw_ 1080p",
            "某番 生肉 1080p",
            "生肉",
            "某番【生肉】1080p",
        )
        for (title in rawTitles) {
            assertEquals("应判为 RAW: $title", "RAW", HashAndFormat.guessTypeFromTitle(title))
        }
        // RAW 优先于动画/剧集/电影：发布组 Erai_raws 本身是动画特征，但独立 RAW 仍胜出。
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("[Erai_raws] Show RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("[Erai-raws] Show RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("动画 RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("日剧 RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("特摄 RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("Show RAW S01E01 1080p"))
    }

    @Test
    fun titleRaw_rejectsDrawRawsAndEraiRawGroup() {
        // draw / raws / Erai_raws 都不得命中独立 raw 规则。
        val notRaw = listOf(
            "Draw Something 1080p" to "电影",
            "Some Draw 2024 1080p" to "电影",
            "Show raws 1080p" to "电影",
            "Some raws 2024 1080p" to "电影",
            "Show RAWS 1080p" to "电影",
            "Show raw2 1080p" to "电影",
            "Show 2raw 1080p" to "电影",
            "[Erai_raws] Show 1080p" to "动画",
            "[Erai-raws] Show 1080p" to "动画",
            "[Erai raws] Show 1080p" to "动画",
        )
        for ((title, expected) in notRaw) {
            val type = HashAndFormat.guessTypeFromTitle(title)
            assertNotEquals("不应判为 RAW: $title", "RAW", type)
            assertEquals("类型应保持既有规则: $title", expected, type)
        }
    }

    @Test
    fun rawPriority_unchangedInTitleAndCategoryPaths() {
        // 标题路径优先级：漫画/音乐/合集 仍高于 RAW，RAW 高于特摄/日剧/动画/剧集/电影。
        assertEquals("漫画", HashAndFormat.guessTypeFromTitle("RAW 漫画"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("RAW OST Album FLAC"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Show RAW Batch 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Show RAW 合集 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("Show RAW 动画 1080p"))
        // 来源类别路径（TokyoTosho Raws / Anime-Raw 组合 / Books+Raws）保持阶段 26/30 行为。
        assertEquals("RAW", HashAndFormat.normalizeCategory("RAW", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Anime / Raw", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raw / Books", "Some Book 2024"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Books / Raws", "Some Book 2024"))
        // 类别路径：只含 raws 的组名不算独立 raw。
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", "[Erai_raws] Some Show S01E01 1080p"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", "Some Book 2024"))
    }

    // ------------------------------------------------------------------
    // 2. BT4G title 空白折叠
    // ------------------------------------------------------------------
    @Test
    fun bt4gTitle_collapsesSpacesTabsNewlinesAndTrims() {
        // 真实形态：`www.UIndex.org    -    Dune...` → 单空格；附带 tab/换行/首尾空白。
        val rawTitle = "  www.UIndex.org    -\t   Dune Part Two \n  2024  1080p  "
        val collapsed = "www.UIndex.org - Dune Part Two 2024 1080p"
        val item = itemXml(
            rawTitle,
            "www.UIndex.org - Dune Part Two 2024 1080p<br>5.50 GB<br>Movie<br>$hashA",
            link = "magnet:?xt=urn:btih:$hashA",
        )
        val items = Bt4gParser.parse(rss(item))
        assertEquals(1, items.size)
        val it0 = items[0]
        assertEquals(collapsed, it0.title)
        assertEquals("Movie", it0.format)
        assertEquals(HashAndFormat.parseSize("5.50 GB"), it0.size)
        assertEquals("电影", it0.type)
        assertEquals("bt4g:$hashA", it0.id)
        assertEquals("magnet:?xt=urn:btih:$hashA", it0.magnet)
        assertFalse(Regex("\\s{2,}").containsMatchIn(it0.title))
        assertEquals(it0.title, it0.title.trim())
    }

    @Test
    fun bt4gTitle_entityDecodeSinglePassAndUsedForFormatTypeDedupeAndDn() {
        // A：XML title `Foo &amp;amp; Bar    1080p` 单遍解码 → `Foo &amp; Bar 1080p`（不二次解码成 `Foo & Bar`）。
        //    description 的 title part 同样单遍解码后应与折叠 title 相同 → format 取 Movie。
        val itemA = itemXml(
            "Foo &amp;amp; Bar    1080p",
            "Foo &amp;amp; Bar 1080p<br>Movie<br>$hashA",
            link = "magnet:?xt=urn:btih:$hashA",
        )
        // B：无 link magnet → magnet 由 descHash + 折叠后的 title 生成（dn 用折叠标题）。
        //    同一 hash 再出现一次（空白不同）→ 折叠后标题相同、按 hash 去重。
        val itemB = itemXml(
            "  Legacy     Show\t 1080p ",
            "Legacy Show 1080p<br>5.50 GB<br>Movie<br>$hashB",
        )
        val itemBDup = itemXml(
            "Legacy Show   1080p",
            "Legacy Show 1080p<br>Other<br>$hashB",
            link = "magnet:?xt=urn:btih:$hashB",
        )
        // C：折叠后的标题参与类型判定（多空白/换行不影响 2nd Season → 剧集）。
        val itemC = itemXml(
            "Some\tShow   2nd   Season  1080p",
            "Some Show 2nd Season 1080p<br>Anime<br>$hashC",
            link = "magnet:?xt=urn:btih:$hashC",
        )
        val items = Bt4gParser.parse(rss(itemA, itemB, itemBDup, itemC))
        assertEquals(3, items.size)

        val a = items[0]
        assertEquals("Foo &amp; Bar 1080p", a.title)
        assertEquals("Movie", a.format)
        assertEquals("电影", a.type)

        val b = items[1]
        assertEquals("Legacy Show 1080p", b.title)
        assertEquals("Movie", b.format)
        assertEquals("电影", b.type)
        assertEquals(HashAndFormat.magnetOf(hashB, "Legacy Show 1080p"), b.magnet)
        assertEquals("magnet:?xt=urn:btih:$hashB&dn=Legacy%20Show%201080p", b.magnet)
        assertEquals("bt4g:$hashB", b.id)
        assertEquals(hashB, b.infoHash)

        val c = items[2]
        assertEquals("Some Show 2nd Season 1080p", c.title)
        assertEquals("Anime", c.format)
        assertEquals("剧集", c.type)

        // D：description 内嵌 magnet 的 HTML 实体沿用旧语义单遍解码（&amp; → &），且不破坏 format 解析。
        val itemD = itemXml(
            "Desc Magnet 1080p",
            "Desc Magnet 1080p<br>Movie<br>magnet:?xt=urn:btih:$hashD&dn=A&amp;B",
        )
        val d = Bt4gParser.parse(rss(itemD)).single()
        assertEquals("magnet:?xt=urn:btih:$hashD&dn=A&B", d.magnet)
        assertEquals(hashD, d.infoHash)
        assertEquals("bt4g:$hashD", d.id)
        assertEquals("Movie", d.format)
        assertEquals("电影", d.type)
    }

    // ------------------------------------------------------------------
    // 3. 真实 BT4G fixtures：4 个 RSS / 60 条
    // ------------------------------------------------------------------
    @Test
    fun bt4gRealFixtures_allTitlesCollapsedAndSixtyItemsKept() {
        val dir = fixtureCandidates().firstOrNull { it.isDirectory } ?: return
        val files = dir.listFiles { f -> f.name.startsWith("bt4g__") && f.name.endsWith(".xml") }
            ?.sortedBy { it.name } ?: emptyList()
        assertEquals("fixture 文件数", 4, files.size)

        var total = 0
        var collapsedCount = 0
        val collapsedTitles = ArrayList<String>()
        for (file in files) {
            val xml = file.readText(Charsets.UTF_8)
            val items = Bt4gParser.parse(xml)
            val rawBlocks = Regex("(?is)<item\\b[^>]*>(.*?)</item>").findAll(xml).map { it.groupValues[1] }.toList()
            assertEquals("${file.name} item 数", rawBlocks.size, items.size)
            assertEquals(15, items.size)
            for ((idx, block) in rawBlocks.withIndex()) {
                val rawTitle = Regex("(?is)<title\\b[^>]*>(.*?)</title>").find(block)?.groupValues?.get(1)
                    ?.trim()?.removePrefix("<![CDATA[")?.removeSuffix("]]>")?.trim() ?: ""
                val decoded = HashAndFormat.decodeHtmlEntities(rawTitle)
                val expected = decoded.replace(Regex("\\s+"), " ").trim()
                val actual = items[idx].title
                assertEquals("${file.name} #$idx title", expected, actual)
                assertFalse("${file.name} #$idx 连续空白", Regex("\\s{2,}").containsMatchIn(actual))
                assertEquals("${file.name} #$idx 首尾空白", actual.trim(), actual)
                if (decoded != expected) {
                    collapsedCount++
                    collapsedTitles.add(actual)
                }
                // 折叠后的 title 仍与 format 不同（format 是描述中的另一 part）。
                assertNotNull("${file.name} #$idx format 不应为空", items[idx].format)
                assertNotEquals("${file.name} #$idx format 不应等于 title", actual, items[idx].format)
            }
            total += items.size
        }
        assertEquals("4 个 RSS 合计 60 条", 60, total)
        // 阶段 31 记录的真实差异：2/60 条 title 含连续多空格。
        assertEquals("多空格标题数量", 2, collapsedCount)
        assertTrue(
            collapsedTitles.any {
                it == "www.UIndex.org - Dune Part Two 2024 720p MA WEB-DL DDP5 1 Atmos H 264-Kitsune"
            },
        )
        assertTrue(
            collapsedTitles.any {
                it == "[Squeeshy] Fern x Stark (Sousou no Frieren) - 170 pics Request (Patreon) [AI Generated].zip"
            },
        )
    }

    // ------------------------------------------------------------------
    // 4. 源码契约
    // ------------------------------------------------------------------
    @Test
    fun sourceContract_rawRegexAndBt4gTitleFoldSingleDecode() {
        val hash = stripKotlinComments(mainSource("HashAndFormat.kt"))
        assertTrue(
            "RAW 标题规则应锁定为 生肉|(?<![a-z0-9])raw(?![a-z0-9])",
            hash.contains("private val RE_TYPE_RAW = Regex(\"生肉|(?<![a-z0-9])raw(?![a-z0-9])\")"),
        )
        val guess = hash.substringAfter("fun guessTypeFromTitle(title: String): String {")
            .substringBefore("private fun isMovieTitle")
        val iManga = guess.indexOf("RE_TYPE_MANGA.containsMatchIn(t)")
        val iBatch = guess.indexOf("RE_TYPE_BATCH.containsMatchIn(t)")
        val iRaw = guess.indexOf("RE_TYPE_RAW.containsMatchIn(t) -> \"RAW\"")
        val iAnime = guess.indexOf("RE_TYPE_ANIME.containsMatchIn(t) -> \"动画\"")
        val iSeries = guess.indexOf("RE_TYPE_SERIES.containsMatchIn(t)")
        assertTrue("RAW 分支应位于漫画之后", iManga in 0 until iRaw)
        assertTrue("合集优先级应高于 RAW（阶段 31 前行为）", iBatch in 0 until iRaw)
        assertTrue("RAW 应优先于动画", iRaw in 0 until iAnime)
        assertTrue("动画应优先于剧集", iAnime in 0 until iSeries)
        // 强动画标题（isStrongAnimeTitle）只用 RE_TYPE_ANIME（ASCII 边界），无独立 raw 信任正则。
        assertTrue(hash.contains("private fun isStrongAnimeTitle(title: String): Boolean = RE_TYPE_ANIME.containsMatchIn(simplifyForType(title))"))
        assertFalse("标题 RAW 规则不应含 raws 复数或裸 \\braw\\b 写法", hash.contains("Regex(\"\\\\braw\\\\b\")"))

        val parser = stripKotlinComments(mainSource("Bt4gParser.kt"))
        assertTrue(
            "title 折叠规则 Regex(\\s+) 应存在",
            parser.contains("private val WHITESPACE_REGEX = Regex(\"\\\\s+\")"),
        )
        assertTrue(
            "title 应用 \\s+ → 单空格折叠",
            parser.contains("?.replace(WHITESPACE_REGEX, \" \")"),
        )
        assertEquals(
            "decodeHtmlEntities 仅在 extractXmlTag（title/link/guid/pubDate）、cleanHtmlText（desc part）与 desc magnet 兜底各一处（每条数据单遍解码）",
            3,
            Regex("decodeHtmlEntities\\(").findAll(parser).count(),
        )
        assertTrue(
            "format 比较基准直接使用已解码折叠的 title（不得二次解码）",
            parser.contains("val titleKey = title"),
        )
        assertFalse("titleKey 不得再走 cleanHtmlText（会二次解码）", parser.contains("val titleKey = cleanHtmlText(title)"))
        assertTrue("type 使用折叠后的 title", parser.contains("type = HashAndFormat.guessTypeFromTitle(title)"))
        assertTrue("magnet dn 兜底使用折叠后的 title", parser.contains("HashAndFormat.magnetOf(hash, title)"))
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private fun rss(vararg blocks: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>BT4G</title>" +
            blocks.joinToString("") + "</channel></rss>"

    private fun itemXml(
        title: String,
        description: String,
        link: String? = null,
        guid: String? = null,
        pubDate: String = "Mon,14 Dec 2026 13:39:10 -0000",
    ): String = buildString {
        append("<item><title>").append(title).append("</title>")
        if (link != null) append("<link>").append(link).append("</link>")
        if (guid != null) append("<guid isPermaLink=\"true\">").append(guid).append("</guid>")
        append("<pubDate>").append(pubDate).append("</pubDate>")
        append("<description><![CDATA[").append(description).append("]]></description></item>")
    }

    private fun fixtureCandidates(): List<File> = listOf(
        File("bt-local-build-phase29/live-audit/raw"),
        File("../bt-local-build-phase29/live-audit/raw"),
        File("A:/DSH默认工作区/bt-local-build-phase29/live-audit/raw"),
        File(System.getProperty("user.dir") ?: ".", "bt-local-build-phase29/live-audit/raw"),
    )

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

    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }
}
