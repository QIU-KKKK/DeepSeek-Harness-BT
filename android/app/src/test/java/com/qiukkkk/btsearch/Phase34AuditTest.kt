package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.AcgnxParser
import com.qiukkkk.btsearch.data.BangumiMoeParser
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.KnabenParser
import com.qiukkkk.btsearch.data.MikanParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 34 Android 审计（纯 Kotlin / JVM 可测）：
 * 1. ACGNX 体积占位：description/title 的 pipe size 优先（真实 raw `| 7.6GB |`），
 *    enclosure length 仅在无尺寸文本且 > 1024 时生效；`length=1`/`<=1024` → null；`[大小 1.5GB]` 兜底 → 1536 MB。
 * 2. Mikan：contentLength 优先（与插件 parseSize(contentLen) 一致），仅 enclosure length 回退需 > 1024；
 *    真实 raw 无 contentLength=1 占位（contentLength 全部为真实字节数）。
 * 3. Knaben Movies 等明确电影类别不再被特摄覆盖（强动画→动画、否则电影）；rawSeries / TPB 205,208 / Nyaa 4_* /
 *    BT4G 标题回退保持特摄优先；TPB 201/202/207 电影不变。
 * 4. guessTypeFromTitle 顺序锁定：漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他。
 * 5. BangumiMoe 标题在非空检查后 trim，trim 后用于 title/type/torrent URL/magnet dn；`_id` 原样保留；空 `_id` → torrent/href null。
 *
 * 真实 fixture 来自 `bt-local-build-phase32/live-audit/raw`（只读；缺失时相关 fixture 测试直接 return）。
 */
class Phase34AuditTest {

    private val hexA = "a".repeat(40)
    private val hexB = "b".repeat(40)
    private val hexC = "c".repeat(40)

    // ------------------------------------------------------------------
    // 1. ACGNX 真实 fixture 体积（与插件/桌面同值）
    // ------------------------------------------------------------------
    @Test
    fun acgnxRealFixtures_allSizesFromDescriptionPipe_notOneByte_andTypesAligned() {
        // (文件, 首条 pipe size, 期望 type 分布)
        val specs = listOf(
            Triple("acgnx__Frieren.xml", "7.6GB", mapOf("合集" to 11, "动画" to 32, "音乐" to 7)),
            Triple("acgnx__葬送的芙莉莲.xml", "7.6GB", mapOf("合集" to 11, "动画" to 39)),
            Triple("acgnx__三体.xml", "327.5MB", mapOf("合集" to 5, "动画" to 43, "音乐" to 2)),
        )
        var total = 0
        for ((name, firstPipeSize, expectedTypes) in specs) {
            val xml = fixture(name) ?: return
            val blocks = Regex("(?is)<item\\b[^>]*>(.*?)</item>").findAll(xml).map { it.groupValues[1] }.toList()
            assertEquals("$name 真实条数", 50, blocks.size)
            val items = AcgnxParser.parse(xml)
            assertEquals("$name Android 解析条数", 50, items.size)

            for ((idx, block) in blocks.withIndex()) {
                val item = items[idx]
                val title = xmlTag(block, "title").orEmpty()
                val desc = xmlTag(block, "description").orEmpty()
                val cat = xmlTag(block, "category").orEmpty()
                val encUrl = xmlAttr(block, "enclosure", "url").orEmpty()
                val encLen = xmlAttr(block, "enclosure", "length").orEmpty()
                // 阶段 32 真实 raw：description 形如 `<a>..</a> | 7.6GB | 季度全集 | <a>magnet</a>`，不是 `[大小 ...]`。
                val pipe = ACGNX_PIPE_RE.find(desc)?.groupValues?.get(1)
                assertNotNull("[$name#$idx] 真实 description 应含 pipe size", pipe)
                assertEquals("[$name#$idx] 真实 raw 的 enclosure length 全为 1 占位", "1", encLen)
                assertFalse("[$name#$idx] 真实 description 不含 大小 标记", desc.contains("大小"))
                val expected = HashAndFormat.parseSize(pipe)
                assertNotNull("[$name#$idx] pipe size 应可解析", expected)
                assertTrue("[$name#$idx] 真实体积应 > 1024", expected!! > 1024L)
                // 插件优先 description 的 ACGNX_SIZE_RE，桌面只用 description（fallback regex 取到的也是同一 pipe 内数值）。
                assertEquals("[$name#$idx] Android size 应等于 description pipe size（与插件/桌面同值）", expected, item.size)
                assertNotEquals("[$name#$idx] 不得显示 1 B", 1L, item.size)
                assertTrue("[$name#$idx] 不得显示 1 B", (item.size ?: 0L) > 1024L)

                // 非体积字段保持阶段 33 之前语义。
                assertEquals("[$name#$idx] title", title, item.title)
                assertEquals("[$name#$idx] type = normalizeCategory(category,title)", HashAndFormat.normalizeCategory(cat, title), item.type)
                assertEquals("[$name#$idx] publisher=author", xmlTag(block, "author").orEmpty(), item.publisher)
                assertEquals("[$name#$idx] createdAt=pubDate", xmlTag(block, "pubDate"), item.createdAt)
                assertEquals("[$name#$idx] href=link", xmlTag(block, "link"), item.href)
                assertEquals("[$name#$idx] source", "acgnx", item.source)
                assertEquals("[$name#$idx] sources", listOf("acgnx"), item.sources)
                assertTrue("[$name#$idx] 真实 enclosure 应为 magnet", encUrl.startsWith("magnet:?xt=urn:btih:"))
                assertEquals("[$name#$idx] magnet 原样保留", encUrl, item.magnet)
                assertNull("[$name#$idx] 磁力 enclosure → torrent null", item.torrent)
                assertEquals("[$name#$idx] infoHash", HashAndFormat.infoHashOf(encUrl), item.infoHash)
                assertEquals("[$name#$idx] id", "acgnx:${item.infoHash}", item.id)
                total++
            }
            assertEquals("$name 首条体积", HashAndFormat.parseSize(firstPipeSize), items[0].size)
            assertEquals("$name type 分布（与插件 mapDmhyCategory 同分布）", expectedTypes, items.groupingBy { it.type }.eachCount())
        }
        assertEquals("三份真实 ACGNX fixture 合计", 150, total)
        // 首条具体值：7.6GB = round(7.6 * 1024^3) = 8,160,437,862；327.5MB = 343,408,640。
        assertEquals(8_160_437_862L, HashAndFormat.parseSize("7.6GB"))
        assertEquals(343_408_640L, HashAndFormat.parseSize("327.5MB"))
    }

    @Test
    fun acgnxSizeSemantics_pipeAndMarkerWin_placeholderIgnored_lengthThreshold() {
        val xml = rss(
            // 0: length=1 占位 + description `| 1.5GB |` → 1536 MB；其它字段语义核对。
            acgnxItem(
                title = "Frieren Test 1080p",
                desc = "<a href=\"https://share.acgnx.se/show-1.html\">G | Frieren Test 1080p</a> | 1.5GB | 動畫 | <a href=\"magnet:?xt=urn:btih:$hexA\">$hexA</a>",
                enclosureUrl = "magnet:?xt=urn:btih:$hexA",
                length = "1",
                author = "TestSub",
            ),
            // 1: description `[大小 1.5GB]` + length=1 → 1536 MB（阶段 34 验收要求的标记格式兜底）。
            acgnxItem(title = "Bracket Size 1080p", desc = "[大小 1.5GB]", length = "1"),
            // 2: pipe 优先于真实 length（52.0GB 覆盖 length=2048）。
            acgnxItem(title = "Pipe Wins 1080p", desc = "| 52.0GB | 動畫 |", length = "2048"),
            // 3-6: 无任何尺寸文本 → length 仅 > 1024 生效。
            acgnxItem(title = "No Size A", desc = "no size here", length = "1"),
            acgnxItem(title = "No Size B", desc = "no size here", length = "1024"),
            acgnxItem(title = "No Size C", desc = "no size here", length = "1025"),
            acgnxItem(title = "No Size D", desc = "no size here", length = "2048"),
            // 7: description 无 pipe，title 的 pipe size 回退生效。
            acgnxItem(title = "Title | 2.0GB | 1080p", desc = "no size here", length = "1"),
            // 8: 无 pipe，title 的 `[大小 2.0GB]` 标记回退生效。
            acgnxItem(title = "Title [大小 2.0GB]", desc = "no size here", length = "1"),
            // 9: torrent enclosure + description 中的 magnet：torrent/hash/magnet 语义保持。
            acgnxItem(
                title = "Torrent Enclosure 1080p",
                desc = "<a href=\"magnet:?xt=urn:btih:$hexB\">$hexB</a> | 3.0GB | 動畫 |",
                enclosureUrl = "https://share.acgnx.se/download/abc.torrent",
                length = "1",
            ),
        )
        val items = AcgnxParser.parse(xml)
        assertEquals(10, items.size)

        val base = items[0]
        assertEquals("length=1 + pipe 1.5GB → 1536 MiB", 1_610_612_736L, base.size)
        assertEquals(1536L * 1024L * 1024L, base.size)
        assertEquals("Frieren Test 1080p", base.title)
        assertEquals("动画", base.type)
        assertEquals("TestSub", base.publisher)
        assertEquals("Sat, 17 Oct 2026 23:42:46 +0800", base.createdAt)
        assertEquals("magnet:?xt=urn:btih:$hexA", base.magnet)
        assertNull(base.torrent)
        assertEquals(hexA, base.infoHash)
        assertEquals("acgnx:$hexA", base.id)
        assertEquals("https://share.acgnx.se/show-1.html", base.href)
        assertEquals("acgnx", base.source)

        assertEquals("[大小 1.5GB] + length=1 → 1536 MiB", 1_610_612_736L, items[1].size)
        assertEquals("pipe size 优先于 length=2048", 55_834_574_848L, items[2].size) // 52.0GB
        assertNull("无尺寸文本 + length=1 → null（不得是 1 B）", items[3].size)
        assertNull("无尺寸文本 + length=1024 → null（需 > 1024）", items[4].size)
        assertEquals("length=1025 生效", 1025L, items[5].size)
        assertEquals("length=2048 生效", 2048L, items[6].size)
        assertEquals("description 无 pipe → title pipe fallback", 2_147_483_648L, items[7].size) // 2.0GB
        assertEquals("description 无 pipe → title 标记 fallback", 2_147_483_648L, items[8].size)

        val torrentItem = items[9]
        assertEquals("torrent enclosure 保留", "https://share.acgnx.se/download/abc.torrent", torrentItem.torrent)
        assertEquals("description 中 magnet 保留", "magnet:?xt=urn:btih:$hexB", torrentItem.magnet)
        assertEquals("hash 由 magnet 解析", hexB, torrentItem.infoHash)
        assertEquals("torrent enclosure 时 id 用 hash", "acgnx:$hexB", torrentItem.id)
        assertEquals("3.0GB", 3_221_225_472L, torrentItem.size)
    }

    // ------------------------------------------------------------------
    // 2. Mikan 真实 fixture 体积（contentLength 优先）
    // ------------------------------------------------------------------
    @Test
    fun mikanRealFixtures_contentLengthIsRealBytes_allSizesMatchPluginAndDesktop() {
        val specs = listOf(
            Triple("mikan__Frieren.xml", 100, 8_160_437_760L),
            Triple("mikan__葬送的芙莉莲.xml", 100, 8_160_437_760L),
            Triple("mikan__三体.xml", 41, 343_366_688L),
        )
        var total = 0
        for ((name, expectedCount, firstSize) in specs) {
            val xml = fixture(name) ?: return
            val blocks = Regex("(?is)<item\\b[^>]*>(.*?)</item>").findAll(xml).map { it.groupValues[1] }.toList()
            assertEquals("$name 真实条数", expectedCount, blocks.size)
            val items = MikanParser.parse(xml)
            assertEquals("$name Android 解析条数（按 hash 去重）", expectedCount, items.size)
            assertEquals("$name 首条 contentLength", firstSize, items[0].size)

            // 真实 raw 核对：contentLength 全部存在且 > 1024，不存在 1 占位。
            var contentLenLe1024 = 0
            for ((idx, block) in blocks.withIndex()) {
                val contentLenText = xmlTag(block, "contentLength").orEmpty()
                val contentLen = contentLenText.toLongOrNull()
                assertNotNull("[$name#$idx] contentLength 应为整数文本", contentLen)
                assertTrue("[$name#$idx] 真实 contentLength > 1024", contentLen!! > 1024L)
                if (contentLen <= 1024L) contentLenLe1024++

                val item = items[idx]
                val title = xmlTag(block, "title").orEmpty()
                // 阶段 35：MikanParser 对标题做统一规范化（去首尾 + 折叠连续 Unicode 空白），
                // 真实 fixture 中 2 条含内部双空格的标题（每份 Frieren fixture 1 条）由此折叠为单空格。
                val normalizedTitle = HashAndFormat.normalizeTitle(title)
                val encUrl = xmlAttr(block, "enclosure", "url").orEmpty()
                val link = xmlTag(block, "link")
                val contentLenBean = HashAndFormat.parseSize(contentLenText)
                assertEquals("[$name#$idx] contentLength 可被 parseSize 解析", contentLen, contentLenBean)
                // 插件 parseMikanRss：parseSize(contentLength) 优先；桌面：content_len 优先。真实 raw 三者同值。
                assertEquals("[$name#$idx] Android size = contentLength（与插件/桌面同值）", contentLen, item.size)
                assertNotEquals("[$name#$idx] 不得显示 1 B", 1L, item.size)
                assertEquals("[$name#$idx] title=normalizeTitle(raw)", normalizedTitle, item.title)
                assertFalse("[$name#$idx] 规范化后不得含连续空格", item.title.contains("  "))
                assertEquals(
                    "[$name#$idx] type=animeSourceType(normalizedTitle)",
                    HashAndFormat.animeSourceType(normalizedTitle),
                    item.type,
                )
                assertEquals("[$name#$idx] torrent=enclosure url", encUrl, item.torrent)
                assertEquals("[$name#$idx] href=link", link, item.href)
                assertEquals("[$name#$idx] createdAt=pubDate", xmlTag(block, "pubDate"), item.createdAt)
                assertEquals("[$name#$idx] infoHash", HashAndFormat.normalizeInfoHash(hex40(encUrl) ?: hex40(link.orEmpty())), item.infoHash)
                assertEquals(
                    "[$name#$idx] magnet=hex+dn(normalizedTitle)",
                    HashAndFormat.magnetOf(item.infoHash, normalizedTitle),
                    item.magnet,
                )
                assertEquals("[$name#$idx] id", "mikan:${item.infoHash}", item.id)
                total++
            }
            assertEquals("$name 真实 raw 不存在 contentLength <= 1024", 0, contentLenLe1024)
        }
        assertEquals("三份真实 Mikan fixture 合计", 241, total)
    }

    @Test
    fun mikanSizeSemantics_contentLengthFirst_enclosureLengthThreshold1024_dedupeKept() {
        val xml = rss(
            // 0: contentLength 优先于占位 encLen。
            mikanItem(title = "Show A S01E01 1080p", hash = hexA, contentLength = "2048", encLength = "1"),
            // 1: contentLength=1 是站点给出的真实字节数（与插件 parseSize("1") → 1 一致；真实 raw 无该占位）。
            mikanItem(title = "Show B S01E01 1080p", hash = hexB, contentLength = "1", encLength = "1"),
            // 2-5: 无 contentLength → 仅 enclosure length 且 > 1024 生效。
            mikanItem(title = "Show C S01E01 1080p", hash = hexC, contentLength = null, encLength = "1"),
            mikanItem(title = "Show D S01E01 1080p", hash = "d".repeat(40), contentLength = null, encLength = "1024"),
            mikanItem(title = "Show E S01E01 1080p", hash = "e".repeat(40), contentLength = null, encLength = "1025"),
            mikanItem(title = "Show F S01E01 1080p", hash = "f".repeat(40), contentLength = null, encLength = "2048"),
            // 7: 重复 hash 去重（Android 既有语义）。
            mikanItem(title = "Show A Duplicate S01E01 1080p", hash = hexA, contentLength = "4096", encLength = "1"),
        )
        val items = MikanParser.parse(xml)
        assertEquals("重复 hash 去重", 6, items.size)
        assertEquals(2048L, items[0].size)
        assertEquals("contentLength=1 按插件 parseSize 语义保留", 1L, items[1].size)
        assertNull("无 contentLength + length=1 → null", items[2].size)
        assertNull("无 contentLength + length=1024 → null（需 > 1024）", items[3].size)
        assertEquals(1025L, items[4].size)
        assertEquals(2048L, items[5].size)

        val first = items[0]
        assertEquals("Show A S01E01 1080p", first.title)
        assertEquals("动画", first.type) // animeSourceType(S01E01 → 剧集) → 动画
        assertEquals(hexA, first.infoHash)
        assertEquals("mikan:$hexA", first.id)
        assertEquals("magnet:?xt=urn:btih:$hexA&dn=Show%20A%20S01E01%201080p", first.magnet)
        assertEquals("https://mikanani.me/Download/20261017/$hexA.torrent", first.torrent)
        assertEquals("https://mikanani.me/Home/Episode/$hexA", first.href)
        assertEquals("2026-10-17T23:42:00", first.createdAt)
        assertEquals("mikan", first.source)
        assertEquals(listOf("mikan"), first.sources)
    }

    // ------------------------------------------------------------------
    // 3. Knaben Movies / TPB / Nyaa 特摄策略统一
    // ------------------------------------------------------------------
    @Test
    fun knabenMovies_explicitMovieCategoriesNoTokusatsuOverride_tvStillTokusatsu() {
        // Knaben Movies / 明确电影 raw：强动画特征保持动画，否则电影（特摄不再覆盖）。
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Shin Kamen Rider"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Shin Kamen Rider 2023 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / UHD", "Kamen Rider Geats Movie 2024 2160p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / SD", "假面骑士Fourze 剧场版 2024 720p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies", "Ultraman Omega 2024 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("电影", "假面骑士"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Dune Part Two (2024) 1080p"))
        // 强动画特征在明确电影类别下仍然保持动画。
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[SubsPlease] Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[ToonsHub] Some Movie (2024) 1080p"))

        // Knaben TV 类别保留特摄优先于强动画/剧集。
        assertEquals("特摄", HashAndFormat.normalizeCategory("TV / HD", "Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.normalizeCategory("TV / SD", "假面骑士Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.normalizeCategory("TV", "[Erai-raws] Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / HD", "The Last of Us S01E01 1080p"))

        // KnabenParser 实际接线：Movies 特摄电影 → 电影；TV 特摄 → 特摄。
        val movieHit = buildJsonObject {
            put("title", "Shin Kamen Rider")
            put("category", "Movies / HD")
            put("hash", hexA)
            put("bytes", 123456789L)
            put("magnetUrl", "magnet:?xt=urn:btih:$hexA")
        }
        val tvHit = buildJsonObject {
            put("title", "Kamen Rider Gotchard S01E01 1080p")
            put("category", "TV / HD")
            put("hash", hexB)
        }
        val animeMovieHit = buildJsonObject {
            put("title", "[SubsPlease] Kamen Rider Gotchard S01E01 1080p")
            put("category", "Movies / HD")
            put("hash", hexC)
        }
        val movie = KnabenParser.parseHit(movieHit, 0)!!
        val tv = KnabenParser.parseHit(tvHit, 0)!!
        val animeMovie = KnabenParser.parseHit(animeMovieHit, 0)!!
        assertEquals("电影", movie.type)
        assertEquals("特摄", tv.type)
        assertEquals("动画", animeMovie.type)

        // TPB：201/202/207 电影即便标题是特摄；205/208 特摄优先。
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("201", "假面骑士Fourze 剧场版 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("202", "Kamen Rider Geats Movie 2024 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("207", "Shin Kamen Rider 2023 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("207", "Ultraman Omega 2024 1080p"))
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("205", "假面骑士Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("208", "Kamen Rider Geats S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("205", "The Last of Us S02E03 2160p"))
        // Nyaa 4_*：特摄优先保留；1_4 仍 RAW。
        assertEquals("特摄", HashAndFormat.nyaaTypeFromCategory("4_4", "Live Action - Raw", "Shin Kamen Rider"))
        assertEquals("特摄", HashAndFormat.nyaaTypeFromCategory("4_1", "Live Action - English-translated", "Ultraman Omega"))
        assertEquals("日剧", HashAndFormat.nyaaTypeFromCategory("4_4", "Live Action - Raw", "Easy Rider 1969 1080p"))
        assertEquals("RAW", HashAndFormat.nyaaTypeFromCategory("1_4", "Anime - Raw", "Shin Kamen Rider"))
        // BT4G：标题回退仍用统一词表（guessTypeFromTitle）→ 特摄。
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("Shin Kamen Rider 2023 1080p"))
        // 电影标题回退（来源无明确类别）不受影响。
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 2024 1080p"))
    }

    // ------------------------------------------------------------------
    // 4. guessTypeFromTitle 优先级锁定
    // ------------------------------------------------------------------
    @Test
    fun guessTypeFromTitle_priorityOrderLocked() {
        // 指定样例。
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 日剧 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("特摄 RAW"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("特摄 RAW 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("PC Game 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S01"))
        // 相邻优先级逐对锁定：漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他。
        assertEquals("漫画", HashAndFormat.guessTypeFromTitle("特摄 漫画 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("特摄 音乐 RAW 合集"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("特摄 OST FLAC"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("特摄 合集 RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("特摄 RAW 日剧"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 日剧 动画 S01E01"))
        assertEquals("日剧", HashAndFormat.guessTypeFromTitle("日剧 动画 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[SubsPlease] Show S01E01 PC Game 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Show S01E01 PC Game 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("PC Game 2024 1080p"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune 2024 1080p"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Random Title"))
        // 泛化音乐格式遇视频规格不判音乐；泛化游戏词遇视频规格不判游戏。
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("特摄 FLAC 1080p"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune Part Two 2024 REPACK 2160p BluRay"))
    }

    // ------------------------------------------------------------------
    // 5. BangumiMoe 标题 trim
    // ------------------------------------------------------------------
    @Test
    fun bangumiMoeTitleTrim_whitespaceSample_magnetDnTorrentUrlUseTrimmedTitle() {
        val trimmed = "[Test] Show S01E01 1080p"
        val raw = buildJsonObject {
            put("torrents", buildJsonArray {
                // 0: 正常条目，标题带前后空白，无源 magnet（走 magnet dn 兜底）。
                add(buildJsonObject {
                    put("_id", "abc123")
                    put("title", "  \t$trimmed\n ")
                    put("infoHash", hexA)
                    put("size", "1.5 GB")
                    put("publish_time", "2026-08-27T21:32:36.253Z")
                    put("team", buildJsonObject { put("name", "TestTeam") })
                    put("seeders", 3)
                    put("leechers", 1)
                })
                // 1: _id 为空白 → 视作缺失：torrent/href null，id 回退 hash；源 magnet 原样保留（含 dn=keepme）。
                add(buildJsonObject {
                    put("_id", "   ")
                    put("title", "\t[Test] No Id S02E01 1080p  ")
                    put("infoHash", hexB)
                    put("magnet", "magnet:?xt=urn:btih:$hexB&dn=keepme")
                    put("uploader", buildJsonObject { put("username", "UploaderX") })
                })
                // 2: 标题仅空白 → 跳过（与插件 if (!title) continue 一致）。
                add(buildJsonObject {
                    put("_id", hexC)
                    put("title", "   ")
                    put("infoHash", hexC)
                })
            })
        }.toString()

        val items = BangumiMoeParser.parse(raw)
        assertEquals("空白标题应跳过", 2, items.size)

        val first = items[0]
        assertEquals("标题应 trim", trimmed, first.title)
        assertFalse(first.title.startsWith(" "))
        assertFalse(first.title.endsWith(" "))
        assertEquals("type 用 trim 后标题", HashAndFormat.animeSourceType(trimmed), first.type)
        assertEquals("动画", first.type)
        assertEquals("_id 原样保留", "abc123", first.id.removePrefix("bangumi_moe:"))
        assertEquals("bangumi_moe:abc123", first.id)
        // magnet dn 用 trim 后标题（不是带首尾空白的原标题）。
        assertEquals(HashAndFormat.magnetOf(hexA, trimmed), first.magnet)
        assertEquals("magnet:?xt=urn:btih:$hexA&dn=%5BTest%5D%20Show%20S01E01%201080p", first.magnet)
        assertFalse("dn 不得把前导空白编码进磁力", first.magnet!!.contains("%20%20%5BTest%5D"))
        assertFalse("dn 不得带尾随空白编码", first.magnet!!.endsWith("%20"))
        // torrent URL 用 trim 后标题编码（与插件 encodeURIComponent 一致）。
        val expectedEncoded = "%5BTest%5D%20Show%20S01E01%201080p"
        assertEquals(expectedEncoded, HashAndFormat.encodeUriComponent(trimmed))
        assertEquals(
            "https://bangumi.moe/download/torrent/abc123/$expectedEncoded.torrent",
            first.torrent,
        )
        assertEquals("https://bangumi.moe/torrent/abc123", first.href)
        assertEquals(1_610_612_736L, first.size) // 1.5 GB
        assertEquals("TestTeam", first.publisher)
        assertEquals(3, first.seeders)
        assertEquals(1, first.leechers)
        assertEquals("2026-08-27T21:32:36.253Z", first.createdAt)
        assertEquals(hexA, first.infoHash)
        assertEquals("bangumi_moe", first.source)
        assertEquals(listOf("bangumi_moe"), first.sources)

        val second = items[1]
        assertEquals("[Test] No Id S02E01 1080p", second.title)
        assertNull("_id 空白 → torrent null", second.torrent)
        assertNull("_id 空白 → href null", second.href)
        assertEquals("id 回退 hash", "bangumi_moe:$hexB", second.id)
        assertEquals("源 magnet 原样保留（与插件 magnetRaw 优先一致）", "magnet:?xt=urn:btih:$hexB&dn=keepme", second.magnet)
        assertEquals("UploaderX", second.publisher)
        assertNull(second.size)
    }

    @Test
    fun bangumiMoeRealFixtures_trimmedTitleAndTorrentSemanticsUnchanged() {
        val frieren = fixture("bangumi_moe__Frieren.json") ?: return
        val rawRoot = Json.parseToJsonElement(frieren).jsonObject
        val rawList = rawRoot["torrents"]!!.jsonArray
        assertEquals("真实 BangumiMoe Frieren 条数", 5, rawList.size)
        val items = BangumiMoeParser.parse(frieren)
        assertEquals("Android 解析条数", 5, items.size)

        for ((idx, el) in rawList.withIndex()) {
            val obj = el.jsonObject
            val rawTitle = obj["title"]!!.jsonPrimitive.content
            val rawId = obj["_id"]!!.jsonPrimitive.content
            val rawMag = obj["magnet"]!!.jsonPrimitive.content
            val item = items[idx]
            assertEquals("[$idx] 真实标题本就无首尾空白", rawTitle, rawTitle.trim())
            assertEquals("[$idx] 标题保持/trim", rawTitle.trim(), item.title)
            assertEquals("[$idx] _id 原样保留", "bangumi_moe:$rawId", item.id)
            assertEquals("[$idx] href 原样规则", "https://bangumi.moe/torrent/$rawId", item.href)
            assertEquals("[$idx] 源 magnet 保持", rawMag, item.magnet)
            assertEquals("[$idx] torrent 用 trim 后标题", HashAndFormat.bangumiMoeTorrentUrl(rawId, rawTitle.trim()), item.torrent)
            assertEquals("[$idx] size=parseSize(raw size)", HashAndFormat.parseSize(obj["size"]?.jsonPrimitive?.contentOrNull), item.size)
            assertEquals("[$idx] type=animeSourceType(trimmed)", HashAndFormat.animeSourceType(item.title), item.type)
            assertEquals("[$idx] publisher=team.name", obj["team"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull, item.publisher)
            assertEquals("[$idx] infoHash", HashAndFormat.normalizeInfoHash(obj["infoHash"]?.jsonPrimitive?.contentOrNull), item.infoHash)
        }
        // 阶段 33 真实样本：首条 `_id=6a90acf49605d5c690106883`、标题与 .torrent URL 逐字节一致。
        val first = items[0]
        assertEquals("6a90acf49605d5c690106883", first.id.removePrefix("bangumi_moe:"))
        assertEquals(
            "[7³ACG] 葬送的芙莉莲/Sousou no Frieren S01 | 01-28+SPx11 [简繁字幕] BDrip 1080p x265 OPUS 2.0",
            first.title,
        )
        assertEquals(
            "https://bangumi.moe/download/torrent/6a90acf49605d5c690106883/" +
                "%5B7%C2%B3ACG%5D%20%E8%91%AC%E9%80%81%E7%9A%84%E8%8A%99%E8%8E%89%E8%8E%B2%2FSousou%20no%20Frieren%20S01%20%7C%2001-28%2BSPx11%20%5B%E7%AE%80%E7%B9%81%E5%AD%97%E5%B9%95%5D%20BDrip%201080p%20x265%20OPUS%202.0.torrent",
            first.torrent,
        )
        assertEquals("size=parseSize(\"52.02 GB\")（与插件 parseSize 同值）", HashAndFormat.parseSize("52.02 GB"), first.size)
        assertEquals(55_856_049_684L, first.size)
        assertEquals("7³ACG", first.publisher)

        // 三体真实响应为空列表 → 空解析（不抛异常）。
        val santi = fixture("bangumi_moe__三体.json") ?: return
        assertEquals(0, BangumiMoeParser.parse(santi).size)
    }

    // ------------------------------------------------------------------
    // 6. 源码契约
    // ------------------------------------------------------------------
    @Test
    fun sourceContract_phase34WiringAndSemantics() {
        val repo = mainSource("BtRepository.kt")
        val acgnx = repoFunction("searchAcgnx", "// --- 7. TorrentsCSV ---")
        assertTrue(acgnx.contains("val url = \"https://share.acgnx.se/rss.xml?keyword=\${urlEnc(query)}\""))
        assertTrue(acgnx.contains("val xml = execGet(client, url)"))
        assertTrue("searchAcgnx 必须委托 AcgnxParser.parse", acgnx.contains("AcgnxParser.parse(xml)"))
        assertFalse("旧占位逻辑不得回归", stripKotlinComments(acgnx).contains("it > 0L"))
        assertFalse("旧内联解析不得回归", stripKotlinComments(acgnx).contains("RSS_ITEM_RE"))
        assertFalse("旧 encLen 优先不得回归", stripKotlinComments(acgnx).contains("encLen"))
        assertFalse("BtRepository 不再保留 PIPE_SIZE_RE", repo.contains("PIPE_SIZE_RE"))

        val mikan = repoFunction("searchMikan", "// --- 16. TokyoTosho (RSS with Base32/Hex magnet, Size, Submitter) ---")
        assertTrue(mikan.contains("https://mikanani.me/RSS/Search?searchstr=\$enc"))
        assertTrue(mikan.contains("https://mikanime.tv/RSS/Search?searchstr=\$enc"))
        assertTrue(mikan.contains("MikanParser.parse(content)"))
        assertFalse("旧 contentLen ?: encLen>1 逻辑不得回归", mikan.contains("takeIf { it > 1L }"))
        assertFalse("旧内联解析不得回归", stripKotlinComments(mikan).contains("contentLen"))

        val bangumi = repoFunction("searchBangumiMoe", "// --- 15. Mikan Project (蜜柑计划 RSS) ---")
        assertTrue(bangumi.contains("https://bangumi.moe/api/v2/torrent/search"))
        assertTrue(bangumi.contains("val payload = \"\"\"{\"query\":\${jsonQuote(query)},\"p\":1}\"\"\""))
        assertTrue(bangumi.contains(".post(payload.toRequestBody(JSON_MEDIA))"))
        assertTrue(bangumi.contains("BangumiMoeParser.parse(raw)"))
        assertFalse("旧内联 title 解析不得回归", stripKotlinComments(bangumi).contains("o.str(\"title\")"))

        // ACGNX parser：pipe 正则（插件 ACGNX_SIZE_RE 同口径）+ 标记兜底 + >1024 阈值；
        // 无 data class / Android / okhttp 依赖。
        val acgnxParser = mainSource("AcgnxParser.kt")
        assertTrue(acgnxParser.contains("private val ACGNX_SIZE_RE = Regex(\"(?i)\\\\|\\\\s*([\\\\d.,]+\\\\s*[KMGTP]i?B)\\\\s*\\\\|\")"))
        assertTrue(acgnxParser.contains("private const val MIN_TRUSTED_ENCLOSURE_LENGTH = 1024L"))
        assertTrue(acgnxParser.contains("encLen?.takeIf { it > MIN_TRUSTED_ENCLOSURE_LENGTH }"))
        assertTrue(acgnxParser.contains("HashAndFormat.parseSize(sizeText)"))
        assertTrue(acgnxParser.contains("ACGNX_SIZE_MARKER_RE"))
        assertFalse("旧 length > 0 逻辑不得回归", acgnxParser.contains("it > 0L"))
        assertFalse("size 不得直接取 encLen（占位 1 会显示 1 B）", acgnxParser.contains("val size = encLen"))
        assertTrue(acgnxParser.contains("type = HashAndFormat.normalizeCategory(category, title)"))
        assertTrue(acgnxParser.contains("createdAt = pubDate"))
        assertTrue(acgnxParser.contains("publisher = author"))
        assertTrue(acgnxParser.contains("id = \"acgnx:\${hash ?: idx}\""))

        // Mikan parser：contentLength 经 parseSize 优先，仅 encLen 回退 > 1024。
        val mikanParser = mainSource("MikanParser.kt")
        assertTrue(mikanParser.contains("private const val MIN_TRUSTED_ENCLOSURE_LENGTH = 1024L"))
        assertTrue(mikanParser.contains("val contentLen = HashAndFormat.parseSize(extractXmlTag(block, \"contentLength\"))"))
        assertTrue(mikanParser.contains("contentLen ?: encLen?.takeIf { it > MIN_TRUSTED_ENCLOSURE_LENGTH }"))
        assertFalse("旧 encLen > 1 阈值不得回归", mikanParser.contains("it > 1L"))
        assertTrue(mikanParser.contains("if (!seen.add(hash)) continue"))
        assertTrue(mikanParser.contains("type = HashAndFormat.animeSourceType(title)"))
        assertTrue(mikanParser.contains("magnet = HashAndFormat.magnetOf(hash, title)"))
        assertTrue(mikanParser.contains("torrent = encUrl"))
        assertTrue(mikanParser.contains("href = link"))

        // BangumiMoe parser：非空检查后 trim，trim 后标题用于 title/type/magnet dn/torrent URL；_id 原样。
        val bangumiParser = mainSource("BangumiMoeParser.kt")
        assertTrue(
            "标题必须在非空检查（o.str）后 trim",
            bangumiParser.contains("val title = o.str(\"title\")?.trim() ?: continue"),
        )
        assertFalse("不得保留未 trim 的标题", bangumiParser.contains("val title = o.str(\"title\") ?: continue"))
        assertTrue(bangumiParser.contains("val rawId = o.str(\"_id\")"))
        assertTrue(bangumiParser.contains("val idStr = rawId ?: hash ?: idx.toString()"))
        assertTrue(bangumiParser.contains("type = HashAndFormat.animeSourceType(title)"))
        assertTrue(bangumiParser.contains("magnet = magnet"))
        assertTrue(bangumiParser.contains("val magnet = o.str(\"magnet\") ?: HashAndFormat.magnetOf(hash, title) ?: continue"))
        assertTrue(bangumiParser.contains("torrent = HashAndFormat.bangumiMoeTorrentUrl(rawId, title)"))
        assertTrue(bangumiParser.contains("href = if (rawId != null) \"https://bangumi.moe/torrent/\$idStr\" else null"))
        assertTrue(bangumiParser.contains("id = \"bangumi_moe:\$idStr\""))
        assertTrue(bangumiParser.contains("size = HashAndFormat.parseSize(o.str(\"size\"))"))
        assertTrue(bangumiParser.contains("publisher = teamName"))

        // 纯 Kotlin parser 不得依赖 Android/okhttp。
        for (name in listOf("AcgnxParser.kt", "MikanParser.kt", "BangumiMoeParser.kt")) {
            val src = mainSource(name)
            assertFalse("$name 不得依赖 android.*", src.contains("import android."))
            assertFalse("$name 不得依赖 androidx", src.contains("import androidx."))
            assertFalse("$name 不得依赖 okhttp", src.contains("import okhttp3"))
        }

        // HashAndFormat：rawMovie 不再含特摄覆盖；rawSeries 仍特摄优先；TPB/Nyaa 规则保持。
        val hash = mainSource("HashAndFormat.kt")
        val movieBranch = hash.substringAfter("rawMovie -> ").substringBefore("rawSeries -> ")
        assertTrue(movieBranch.contains("if (isStrongAnimeTitle(title)) \"动画\" else \"电影\""))
        assertFalse("rawMovie 不得再命中 isTokusatsuTitle", movieBranch.contains("isTokusatsuTitle"))
        assertFalse("rawMovie 不得回退为 when 分支", hash.contains("rawMovie -> when {"))
        val seriesBranch = hash.substringAfter("rawSeries -> when {").substringBefore("else -> guessTypeFromTitle(title)")
        assertTrue(seriesBranch.contains("isTokusatsuTitle(title) -> \"特摄\""))
        assertTrue(seriesBranch.indexOf("isTokusatsuTitle(title)") < seriesBranch.indexOf("isStrongAnimeTitle(title)"))
        assertTrue(hash.contains("n == 205 || n == 208 -> if (isTokusatsuTitle(title)) \"特摄\" else \"剧集\""))
        assertTrue(hash.contains("n == 201 || n == 202 || n == 207 -> \"电影\""))
        assertTrue(hash.contains("c.startsWith(\"4_\") -> if (isTokusatsuTitle(title)) \"特摄\" else \"日剧\""))
        // guessTypeFromTitle 顺序锁定（源码顺序）。
        val guess = hash.substringAfter("fun guessTypeFromTitle(title: String): String {").substringBefore("private fun isMovieTitle")
        val order = listOf(
            "RE_TYPE_MANGA.containsMatchIn(t) -> \"漫画\"",
            "RE_TYPE_MUSIC_EXPLICIT.containsMatchIn(t)",
            "RE_TYPE_BATCH.containsMatchIn(t) -> \"合集\"",
            "RE_TYPE_RAW.containsMatchIn(t) -> \"RAW\"",
            "RE_TYPE_TOKUSATSU.containsMatchIn(t) -> \"特摄\"",
            "RE_TYPE_JDRAMA.containsMatchIn(t) -> \"日剧\"",
            "RE_TYPE_ANIME.containsMatchIn(t) -> \"动画\"",
            "RE_TYPE_SERIES.containsMatchIn(t) -> \"剧集\"",
            "RE_TYPE_GAME.containsMatchIn(t)",
            "isMovieTitle(t) -> \"电影\"",
            "else -> \"其他\"",
        )
        var last = -1
        for (token in order) {
            val at = guess.indexOf(token)
            assertTrue("guessTypeFromTitle 缺少/顺序错误: $token", at > last)
            last = at
        }
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private val ACGNX_PIPE_RE = Regex("(?i)\\|\\s*([\\d.,]+\\s*[KMGTP]i?B)\\s*\\|")

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun rss(vararg items: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>Test</title>" +
            items.joinToString("") + "</channel></rss>"

    private fun acgnxItem(
        title: String,
        desc: String,
        enclosureUrl: String = "magnet:?xt=urn:btih:$hexA",
        length: String? = "1",
        author: String = "Tester",
        category: String = "動畫",
        link: String = "https://share.acgnx.se/show-1.html",
        pubDate: String = "Sat, 17 Oct 2026 23:42:46 +0800",
    ): String = buildString {
        append("<item>")
        append("<title><![CDATA[").append(title).append("]]></title>")
        append("<link>").append(link).append("</link>")
        append("<pubDate>").append(pubDate).append("</pubDate>")
        append("<author><![CDATA[").append(author).append("]]></author>")
        append("<category domain=\"https://share.acgnx.se/sort-2-1.html\"><![CDATA[").append(category).append("]]></category>")
        append("<enclosure url=\"").append(xmlEscape(enclosureUrl)).append("\"")
        if (length != null) append(" length=\"").append(length).append("\"")
        append(" type=\"application/x-bittorrent\" />")
        append("<description><![CDATA[").append(desc).append("]]></description>")
        append("</item>")
    }

    private fun mikanItem(
        title: String,
        hash: String,
        contentLength: String?,
        encLength: String?,
    ): String = buildString {
        val encUrl = "https://mikanani.me/Download/20261017/$hash.torrent"
        val link = "https://mikanani.me/Home/Episode/$hash"
        append("<item>")
        append("<guid isPermaLink=\"false\">").append(title).append("</guid>")
        append("<link>").append(link).append("</link>")
        append("<title>").append(title).append("</title>")
        append("<description>").append(title).append("</description>")
        append("<torrent xmlns=\"https://mikanani.me/0.1/\"><link>").append(link).append("</link>")
        if (contentLength != null) append("<contentLength>").append(contentLength).append("</contentLength>")
        append("<pubDate>2026-10-17T23:42:00</pubDate></torrent>")
        append("<enclosure type=\"application/x-bittorrent\"")
        if (encLength != null) append(" length=\"").append(encLength).append("\"")
        append(" url=\"").append(encUrl).append("\" />")
        append("</item>")
    }

    private fun hex40(text: String): String? =
        Regex("[0-9a-fA-F]{40}").find(text)?.value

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

    private fun fixture(name: String): String? =
        fixtureDir()?.let { dir -> File(dir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8) }

    private fun fixtureDir(): File? = listOf(
        File("bt-local-build-phase32/live-audit/raw"),
        File("../bt-local-build-phase32/live-audit/raw"),
        File("A:/DSH默认工作区/bt-local-build-phase32/live-audit/raw"),
        File(System.getProperty("user.dir") ?: ".", "bt-local-build-phase32/live-audit/raw"),
    ).firstOrNull { it.isDirectory }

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
        // 兼容 `private fun` 与 `private suspend fun`。
        val start = repo.indexOf("fun $name(").takeIf { it >= 0 }
            ?: error("找不到 BtRepository.$name")
        val end = repo.indexOf(nextMarker, start)
        require(end > start) { "找不到 BtRepository.$name 的下一分段 $nextMarker" }
        return repo.substring(start, end)
    }

    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }
}
