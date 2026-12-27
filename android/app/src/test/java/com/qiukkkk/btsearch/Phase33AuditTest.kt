package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.Bt4gParser
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.TpbParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * 阶段 33 Android 修复（纯 Kotlin / JVM 可测）：
 * 1. 特摄精确词表 + 类别优先：Nyaa 4_* / TPB 205,208 / Knaben TV 标题命中 → 特摄；
 *    阶段 34 统一策略：Knaben Movies 等明确电影类别不再被特摄覆盖（强动画→动画、否则电影）；
 *    RAW / 合集 / 动画 / 音乐等更高优先级类别不变；BT4G 经 guessTypeFromTitle 使用同一词表；
 *    裸 rider / sentai 不再误判（Easy Rider 1969 1080p 保持电影）。
 * 2. BangumiMoe `.torrent`：`_id` 非空时按插件同一 encodeURIComponent 规则构造下载地址；空 → null。
 * 3. Anime Garden：上游 type 原样采用（含「其他」）；仅空白回退标题；其它来源的 normalizeCategory 不改。
 * 4. TPB：解码后 `.trim()`（仅首尾，不折叠内部连续空格）；title/type/magnet dn 用 trim 后标题。
 *
 * 真实 fixture 来自 `bt-local-build-phase32/live-audit/raw`（只读；缺失时相关 fixture 测试直接 return）。
 */
class Phase33AuditTest {

    private val omegaTitle =
        "[DBD-Raws][奥美迦奥特曼/Ultraman Omega][01-25TV全集+SP+特典映像][1080P][BDRip][HEVC-10bit][FLAC][MKV](ウルトラマンオメガ)"
    private val omegaHash = "536820f0b48cf75f54fa6ab0e1c549c3de25eeb5"
    private val mebiusHash = "44879218afa1d4ffe697a17002ef206b942c7db1"
    private val lastOfUsTitle = "The Last of Us S02E03 The Path 2160p UHD BluRay HDR10 10bit AC-3 TrueHD7 1 "
    private val lastOfUsHash = "266989b37f15a4d23762ba26f753e817632410de"
    private val dune4kTitle = "[DBD-Raws][4K_HDR][沙丘/Dune][2160P][BDRip][HEVC-10bit][中英外挂][FLAC][MKV]"
    private val dune1080Title = "[DBD-Raws][沙丘/Dune][1080P][BDRip][HEVC-10bit][中英外挂][FLAC][MKV]"
    private val dune4kHash = "e0659b7fa7bc3b57e5438698033f1d5c87090e27"
    private val dune1080Hash = "2acc9f8e76862b3b44ba5baa594506dafeaea05c"
    private val bangumiId = "6a90acf49605d5c690106883"
    private val bangumiTitle =
        "[7³ACG] 葬送的芙莉莲/Sousou no Frieren S01 | 01-28+SPx11 [简繁字幕] BDrip 1080p x265 OPUS 2.0"
    private val bangumiEncodedTitle =
        "%5B7%C2%B3ACG%5D%20%E8%91%AC%E9%80%81%E7%9A%84%E8%8A%99%E8%8E%89%E8%8E%B2%2FSousou%20no%20Frieren%20S01%20%7C%2001-28%2BSPx11%20%5B%E7%AE%80%E7%B9%81%E5%AD%97%E5%B9%95%5D%20BDrip%201080p%20x265%20OPUS%202.0"

    // ------------------------------------------------------------------
    // 1. 特摄统一精确词表
    // ------------------------------------------------------------------
    @Test
    fun tokusatsuWordTable_matchesExactChineseAndAsciiTerms() {
        val positives = listOf(
            "特摄 1080p",
            "特攝",
            "假面骑士",
            "假面騎士",
            "奥特曼",
            "奧特曼",
            "超级战队",
            "超級戰隊",
            "Kamen Rider",
            "KAMEN RIDER",
            "Super Sentai",
            "Ultraman Omega",
            "Tokusatsu",
            "KamenRider",
            "SuperSentai",
            "UltraMan",
            "假面骑士Gotchard",
            "【特攝】",
        )
        for (title in positives) {
            assertTrue("应命中特摄词表: $title", HashAndFormat.isTokusatsuTitle(title))
            assertEquals("应按特摄分类: $title", "特摄", HashAndFormat.guessTypeFromTitle(title))
        }
    }

    @Test
    fun tokusatsuFalsePositives_bareRiderAndSentaiStayNonTokusatsu() {
        // 裸 rider / sentai 不得命中；保持原有标题规则结果（Easy Rider 1969 1080p → 电影）。
        val negatives = listOf(
            "Easy Rider 1969 1080p" to "电影",
            "Easy Rider" to "其他",
            "Rider 1080p" to "电影",
            "Rider" to "其他",
            "Sentai 1080p" to "电影",
            "Sentai" to "其他",
            "The Rider 2024 1080p" to "电影",
            "MyRider 1080p" to "电影",
            "UltramanX 1080p" to "电影",
            "KamenRiderFan 1080p" to "电影",
            "SuperSentaiFan 1080p" to "电影",
            "TokusatsuX 1080p" to "电影",
        )
        for ((title, expected) in negatives) {
            assertFalse("不得误判特摄: $title", HashAndFormat.isTokusatsuTitle(title))
            assertEquals("应保持原分类: $title", expected, HashAndFormat.guessTypeFromTitle(title))
        }
    }

    @Test
    fun tokusatsuPriority_titleOrderUnchanged_rawSeriesPrefersTokusatsu_moviesDoNot() {
        // 标题路径：漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他。
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("特摄 RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("假面骑士 RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("Kamen Rider RAW"))
        assertEquals("漫画", HashAndFormat.guessTypeFromTitle("假面骑士 漫画"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("假面骑士 OST Album FLAC"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("假面骑士 S01 Complete 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("特摄 全集 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 日剧 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 动画 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("[SubsPlease] Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("假面骑士 2024 1080p"))

        // Knaben "TV / *"（及 TokyoTosho / Lime / TorrentDownloads 的 TV 类别）：标题特摄优先于强动画/剧集。
        assertEquals("特摄", HashAndFormat.normalizeCategory("TV / HD", "Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.normalizeCategory("TV", "[Erai-raws] Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.normalizeCategory("TV / SD", "超級戰隊 2024 1080p"))
        assertEquals("特摄", HashAndFormat.normalizeCategory("剧集", "Kamen Rider Gotchard 1080p"))
        // 阶段 34 统一策略：明确电影类别（Knaben Movies / raw "电影"）→ 强动画特征保持动画，否则电影（不再被特摄覆盖）。
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Kamen Rider Geats Movie 2024 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / UHD", "假面骑士Fourze 剧场版 2024 2160p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Shin Kamen Rider"))
        assertEquals("电影", HashAndFormat.normalizeCategory("电影", "假面骑士"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[SubsPlease] Kamen Rider Gotchard S01E01 1080p"))

        // 更高优先级类别保持不变：RAW / 合集 / 动画 / 音乐 / 游戏 / 漫画 / Books。
        assertEquals("RAW", HashAndFormat.normalizeCategory("TV / Raws", "Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Anime / Raw", "Kamen Rider Gotchard 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Books / Raws", "Kamen Rider Gotchard"))
        assertEquals("合集", HashAndFormat.normalizeCategory("TV / Batch", "Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Anime / Complete", "Kamen Rider Gotchard 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", "Kamen Rider Gotchard S01E01 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime / Subbed", "假面骑士Gotchard S01E01 1080p"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Audio / Lossless", "Kamen Rider OST"))
        assertEquals("游戏", HashAndFormat.normalizeCategory("PC / Games", "Kamen Rider Gotchard 1080p"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Manga", "Kamen Rider Gotchard 1080p"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", "Kamen Rider Gotchard"))

        // 非特摄标题的 TV / Movies 行为不变。
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", "The Last of Us S01E01 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Dune Part Two (2024) 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV / HD", "[SubsPlease] Some Show S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / HD", "Easy Rider 1969 1080p"))
    }

    // ------------------------------------------------------------------
    // 2. Nyaa 4_* 类别优先
    // ------------------------------------------------------------------
    @Test
    fun nyaaTypeFromCategory_4xUsesTitleTokusatsu_otherMappingsUnchanged() {
        // 真实 Nyaa 4_4 `[DBD-Raws][奥美迦奥特曼/Ultraman Omega]...` → 特摄（旧：日剧）。
        assertEquals("特摄", HashAndFormat.nyaaTypeFromCategory("4_4", "Live Action - Raw", omegaTitle))
        assertEquals("特摄", HashAndFormat.nyaaTypeFromCategory("4_3", "Live Action - Non-English-translated", omegaTitle))
        assertEquals(
            "特摄",
            HashAndFormat.nyaaTypeFromCategory(
                "4_1",
                "Live Action - English-translated",
                "[DBD-Raws][梦比优斯奥特曼/Ultraman Mebius][01-50TV全集+剧场版+外传+特典][1080P][BDRip][HEVC-10bit][FLAC][MKV](ウルトラマンメビウス)",
            ),
        )
        // 4_* 非特摄标题仍 日剧；裸 rider / sentai 不误判。
        assertEquals("日剧", HashAndFormat.nyaaTypeFromCategory("4_4", "Live Action - Raw", "Some Drama 1080p"))
        assertEquals("日剧", HashAndFormat.nyaaTypeFromCategory("4_3", "Live Action - Raw", "Easy Rider 1969 1080p"))
        assertEquals("日剧", HashAndFormat.nyaaTypeFromCategory("4_1", "Live Action - Raw", "Rider 1080p"))
        assertEquals("日剧", HashAndFormat.nyaaTypeFromCategory("4_1", "Live Action - Raw", "Sentai 1080p"))
        // 1_4 RAW / 1_* 动画 / 2_* 音乐 / 3_* 漫画 / 6_2 游戏不变（即便标题是特摄）。
        assertEquals("RAW", HashAndFormat.nyaaTypeFromCategory("1_4", "Anime - Raw", omegaTitle))
        assertEquals("动画", HashAndFormat.nyaaTypeFromCategory("1_3", "Anime - Non-English-translated", omegaTitle))
        assertEquals("动画", HashAndFormat.nyaaTypeFromCategory("1_2", "Anime - English-translated", "Kamen Rider Gotchard 1080p"))
        assertEquals("音乐", HashAndFormat.nyaaTypeFromCategory("2_1", "Audio - Lossless", "Kamen Rider OST"))
        assertEquals("漫画", HashAndFormat.nyaaTypeFromCategory("3_1", "Literature - English-translated", "Kamen Rider 漫画"))
        assertEquals("游戏", HashAndFormat.nyaaTypeFromCategory("6_2", "Software - Games", "Kamen Rider 游戏"))
        // 其它类别走 normalizeCategory（类别本身优先，空类别回退标题）。
        assertEquals("其他", HashAndFormat.nyaaTypeFromCategory("5_1", "Software - Applications", "Some Utility 2024"))
        assertEquals("动画", HashAndFormat.nyaaTypeFromCategory("0_0", "Anime", "Some Show 1080p"))
        assertEquals("电影", HashAndFormat.nyaaTypeFromCategory("0_0", "", "Dune Part Two (2024) 1080p"))
        assertEquals("特摄", HashAndFormat.nyaaTypeFromCategory("0_0", "", "Kamen Rider 2024 1080p"))
    }

    @Test
    fun nyaaRealFixture_omegaAndMebiusAreTokusatsu_legacyBucketsPreserved() {
        val xml = fixture("nyaa__奥特曼.xml") ?: return
        val blocks = Regex("(?is)<item\\b[^>]*>(.*?)</item>").findAll(xml).map { it.groupValues[1] }.toList()
        assertEquals("真实 Nyaa 奥特曼 fixture 条数", 75, blocks.size)

        var tokusatsu = 0
        var jdrama = 0
        var anime = 0
        var raw = 0
        val byHash = HashMap<String, Pair<String, String>>() // hash -> (categoryId, type)
        for (block in blocks) {
            val title = HashAndFormat.decodeHtmlEntities(xmlTag(block, "title").orEmpty())
            val catId = xmlTag(block, "nyaa:categoryId").orEmpty()
            val catName = xmlTag(block, "nyaa:category").orEmpty()
            val hash = xmlTag(block, "nyaa:infoHash").orEmpty().lowercase(Locale.ROOT)
            val type = HashAndFormat.nyaaTypeFromCategory(catId, catName, title)
            when (type) {
                "特摄" -> tokusatsu++
                "日剧" -> jdrama++
                "动画" -> anime++
                "RAW" -> raw++
            }
            byHash[hash] = catId to type
            if (hash == omegaHash) {
                assertEquals("奥美迦奥特曼标题", omegaTitle, title)
                assertEquals("奥美迦奥特曼 categoryId", "4_4", catId)
            }
        }
        assertEquals("奥美迦奥特曼应为特摄", "特摄", byHash[omegaHash]?.second)
        assertEquals("梦比优斯奥特曼应为特摄", "特摄", byHash[mebiusHash]?.second)
        // 真实分布：4_4 49 + 4_3 17 + 4_1 1 = 67 条 Live Action 全部命中特摄；1_3 7 → 动画；1_4 1 → RAW。
        assertEquals(67, tokusatsu)
        assertEquals(0, jdrama)
        assertEquals(7, anime)
        assertEquals(1, raw)
        assertEquals(75, tokusatsu + jdrama + anime + raw)
    }

    // ------------------------------------------------------------------
    // 3. TPB 205 / 208 特摄优先 + 阶段 30 规则保持
    // ------------------------------------------------------------------
    @Test
    fun tpbTypeFromCategory_205_208PreferTokusatsu_stage30RulesKept() {
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("205", "假面骑士Gotchard S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("208", "Kamen Rider Geats S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("205", "Ultraman Omega S01E01 1080p"))
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("208", "Super Sentai 2024 1080p"))

        // 201/202/207 仍直接电影（即便标题是特摄/剧集）。
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("201", "假面骑士Fourze 剧场版 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("202", "Kamen Rider Geats Movie 2024 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("207", "Ultraman Omega 2024 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("201", "The Last of Us S02E03 1080p"))

        // 其它 2xx 仍回退标题：212 假面骑士 → 特摄；真实剧集/电影标题保持。
        assertEquals("特摄", HashAndFormat.tpbTypeFromCategory("212", "假面骑士Gotchard S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("212", lastOfUsTitle))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("205", "The Last of Us S02E03 2160p"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("208", "Frieren S02E01 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("212", "Dune Part Two (2024) 1080p"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("201", "Easy Rider 1969 1080p"))
        assertEquals("其他", HashAndFormat.tpbTypeFromCategory("301", "Some Utility 2024"))

        // 1xx 音乐 / 4xx 游戏 / 602 漫画不变。
        assertEquals("音乐", HashAndFormat.tpbTypeFromCategory("101", "假面骑士 OST"))
        assertEquals("游戏", HashAndFormat.tpbTypeFromCategory("401", "Kamen Rider 游戏"))
        assertEquals("漫画", HashAndFormat.tpbTypeFromCategory("602", "假面骑士 漫画"))
    }

    // ------------------------------------------------------------------
    // 4. BT4G 真实 fixture 特摄
    // ------------------------------------------------------------------
    @Test
    fun bt4gRealFixtures_ultramanAndKamenRiderAreTokusatsu() {
        val ultraXml = fixture("bt4g__奥特曼.xml") ?: return
        val riderXml = fixture("bt4g__假面骑士.xml") ?: return
        val ultra = Bt4gParser.parse(ultraXml)
        val rider = Bt4gParser.parse(riderXml)
        assertEquals(15, ultra.size)
        assertEquals(15, rider.size)

        // 真实 `[晨曦&老M&滴彩制作组][归来的奥特曼]...`（description format=Movie，type 走标题词表）。
        val ultraItem = ultra.first { it.infoHash == "7508e0ed35675bf59c5a99c32bcb97ec7d3d1752" }
        assertTrue(ultraItem.title.contains("[晨曦&老M&滴彩制作组][归来的奥特曼]"))
        assertEquals("特摄", ultraItem.type)
        assertEquals("Movie", ultraItem.format)
        assertEquals(2308544922L, ultraItem.size)

        // 真实 `[DPGRAW][假面骑士Fourze 剧场版 ...]`。
        val riderItem = rider.first { it.infoHash == "5957d4eea78540ff57aa95d7d56011a9bf8ea6c5" }
        assertTrue(riderItem.title.contains("[DPGRAW][假面骑士Fourze 剧场版"))
        assertEquals("特摄", riderItem.type)
        assertEquals("Movie", riderItem.format)
        assertEquals(8332236554L, riderItem.size)

        // 词表命中数量：奥特曼 13/15、假面骑士 14/15（其余无特摄词，仍按标题规则）。
        assertEquals(13, ultra.count { it.type == "特摄" })
        assertEquals(14, rider.count { it.type == "特摄" })

        // 反例：BT4G 仍折叠内部空白（阶段 32 行为），且 Easy Rider 不因 rider 误判特摄。
        val hash = "e".repeat(40)
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>BT4G</title>" +
            "<item><title>Easy   Rider 1969 1080p</title><link>magnet:?xt=urn:btih:$hash</link>" +
            "<pubDate>Mon,14 Dec 2026 13:39:10 -0000</pubDate>" +
            "<description><![CDATA[Easy Rider 1969 1080p<br>2.15GB<br>Movie<br>$hash]]></description></item>" +
            "</channel></rss>"
        val easy = Bt4gParser.parse(xml).single()
        assertEquals("Easy Rider 1969 1080p", easy.title)
        assertEquals("电影", easy.type)
        assertFalse(easy.title.contains("  "))
    }

    // ------------------------------------------------------------------
    // 5. Anime Garden 上游 type 原样保留
    // ------------------------------------------------------------------
    @Test
    fun animeGardenType_preservesUpstreamOtherAndValidTypes() {
        // 真实两条 Dune（Angels）：上游 type=其他，旧 normalizeCategory 会按标题 2160P/BDRip → 电影。
        assertEquals("电影", HashAndFormat.normalizeCategory("其他", dune4kTitle)) // normalizeCategory 本体不变
        assertEquals("电影", HashAndFormat.guessTypeFromTitle(dune4kTitle))
        assertEquals("其他", HashAndFormat.animeGardenType("其他", dune4kTitle))
        assertEquals("其他", HashAndFormat.animeGardenType("其他", dune1080Title))

        // 上游合法类型原样保留（即便标题会猜出别的类型）。
        val valid = listOf("动画", "漫画", "音乐", "电影", "剧集", "日剧", "RAW", "合集", "特摄", "游戏", "其他")
        for (type in valid) {
            assertEquals("上游类型应原样保留: $type", type, HashAndFormat.animeGardenType(type, "Kamen Rider 2024 1080p"))
        }
        assertEquals("特摄", HashAndFormat.animeGardenType("  特摄  ", "Some Show 1080p"))
        assertEquals("其他", HashAndFormat.animeGardenType("  其他  ", "Dune Part Two 2024 2160p BDRip"))
        // 非空但未知的上游值也原样保留（与插件/桌面 r.type || '其他' 一致）。
        assertEquals("未知类型", HashAndFormat.animeGardenType("未知类型", dune4kTitle))

        // 仅空白/缺失回退标题（空标题最终「其他」）。
        assertEquals("电影", HashAndFormat.animeGardenType("", "Dune Part Two (2024) [2160p] [WEBRip]"))
        assertEquals("电影", HashAndFormat.animeGardenType("   ", "Dune Part Two (2024) [2160p] [WEBRip]"))
        assertEquals("特摄", HashAndFormat.animeGardenType("", "Kamen Rider 2024 1080p"))
        assertEquals("其他", HashAndFormat.animeGardenType("", "Some Random Title"))
        assertEquals("其他", HashAndFormat.animeGardenType(null, ""))
    }

    @Test
    fun animeGardenRealFixtureDune_keepsOtherAndHashes() {
        val text = fixture("animes__Dune.json") ?: return
        val root = Json.parseToJsonElement(text).jsonObject
        val resources = root["resources"]?.jsonArray ?: error("fixture 缺少 resources")
        assertEquals(2, resources.size)
        val expected = mapOf(dune4kHash to dune4kTitle, dune1080Hash to dune1080Title)
        val seen = HashSet<String>()
        for (el in resources) {
            val obj = el.jsonObject
            val title = obj["title"]!!.jsonPrimitive.content
            val rawType = obj["type"]!!.jsonPrimitive.content
            val magnet = obj["magnet"]!!.jsonPrimitive.content
            val hash = HashAndFormat.infoHashOf(magnet)
            assertEquals("上游 type", "其他", rawType)
            assertEquals("searchAnimes 采用的上游 type", "其他", HashAndFormat.animeGardenType(rawType, title))
            assertEquals("normalizeCategory 旧路径证据（本体不改）", "电影", HashAndFormat.normalizeCategory(rawType, title))
            assertEquals("真实 hash 对应标题", expected[hash.orEmpty()], title)
            seen.add(hash.orEmpty())
        }
        assertEquals("两条真实 Dune hash", expected.keys, seen)
    }

    // ------------------------------------------------------------------
    // 6. BangumiMoe .torrent
    // ------------------------------------------------------------------
    @Test
    fun bangumiMoe_torrentUrlMatchesPluginEncodeUriComponentRule() {
        // encodeURIComponent 等价：不转义 A-Z a-z 0-9 - _ . ! ~ * ' ( )；空格 %20 而非 +。
        assertEquals("AZaz09-_.!~*'()", HashAndFormat.encodeUriComponent("AZaz09-_.!~*'()"))
        assertEquals("%20%2B%2F%25%23%26%3D%3F%E4%B8%AD%E6%96%87", HashAndFormat.encodeUriComponent(" +/%#&=?中文"))
        assertEquals("6a90acf49605d5c690106883", HashAndFormat.encodeUriComponent(bangumiId))
        // 真实标题（含 ³、中文、空格、/、|、+）：与插件 parseBangumiMoeJson 的 encodeURIComponent(title) 逐字节一致。
        assertEquals(bangumiEncodedTitle, HashAndFormat.encodeUriComponent(bangumiTitle))

        val expectedUrl = "https://bangumi.moe/download/torrent/$bangumiId/$bangumiEncodedTitle.torrent"
        assertEquals(expectedUrl, HashAndFormat.bangumiMoeTorrentUrl(bangumiId, bangumiTitle))
        assertTrue(expectedUrl.contains("/torrent/6a90acf49605d5c690106883/%5B7%C2%B3ACG%5D%20"))
        assertFalse(expectedUrl.contains("+"))

        // _id 缺失/空/空白 → null；标题为空仍按规则构造（_id 非空时）。
        assertNull(HashAndFormat.bangumiMoeTorrentUrl(null, bangumiTitle))
        assertNull(HashAndFormat.bangumiMoeTorrentUrl("", bangumiTitle))
        assertNull(HashAndFormat.bangumiMoeTorrentUrl("   ", bangumiTitle))
        assertEquals(
            "https://bangumi.moe/download/torrent/abc/.torrent",
            HashAndFormat.bangumiMoeTorrentUrl("abc", ""),
        )
    }

    // ------------------------------------------------------------------
    // 7. TPB 标题 trim
    // ------------------------------------------------------------------
    @Test
    fun tpbParser_trimsEdgeWhitespace_onlyAndMagnetDnUsesTrimmedTitle() {
        val trimmed = lastOfUsTitle.trim()
        val raw = "  " + lastOfUsTitle + "  "
        val item = TpbParser.parseHit(tpbHit(name = raw, infoHash = lastOfUsHash, category = "212"))!!
        assertEquals("title 仅首尾 trim", trimmed, item.title)
        assertFalse(item.title.startsWith(" "))
        assertFalse(item.title.endsWith(" "))
        assertEquals("type 用 trim 后标题（S02E03 → 剧集）", "剧集", item.type)
        assertEquals("magnet dn 用 trim 后标题", HashAndFormat.magnetOf(lastOfUsHash, trimmed), item.magnet)
        assertTrue(item.magnet!!.startsWith("magnet:?xt=urn:btih:$lastOfUsHash&dn="))
        assertFalse("dn 不得带尾随空格编码", item.magnet!!.endsWith("%20"))
        // 字段语义保持：id/publisher/size/peers/fileCount/infoHash 等。
        val full = TpbParser.parseHit(
            tpbHit(
                id = "82764855",
                name = lastOfUsTitle,
                infoHash = lastOfUsHash,
                category = "212",
                seeders = "69",
                leechers = "12",
                size = "9712616246",
                added = "1746000000",
                numFiles = "3",
                username = "TvTeam",
            ),
        )!!
        assertEquals("tpb:82764855", full.id)
        assertEquals(lastOfUsHash, full.infoHash)
        assertEquals("TvTeam", full.publisher)
        assertEquals(9712616246L, full.size)
        assertEquals(69, full.seeders)
        assertEquals(12, full.leechers)
        assertEquals(3, full.fileCount)
        assertEquals(trimmed, full.title)

        // 阶段 35：TpbParser 仍只 trim 首尾（内部连续空白由 searchSource 统一出口折叠）；
        // 本地生成的 magnet dn 由 HashAndFormat.magnetOf 统一规范化（连续空白折叠为单个空格 → 单个 %20）。
        // tab/newline 在首尾同样去除。
        val spaced = "Show   With   Spaces S01E01 1080p"
        val spacedItem = TpbParser.parseHit(tpbHit(name = " \t $spaced \n ", category = "205"))!!
        assertEquals("解析器标题仅 trim（内部空白在 searchSource 出口折叠）", spaced, spacedItem.title)
        assertEquals("统一出口折叠后的标题", "Show With Spaces S01E01 1080p", HashAndFormat.normalizeTitle(spacedItem.title))
        assertEquals(
            "magnet dn 使用规范化标题",
            HashAndFormat.magnetOf(spacedItem.infoHash, "Show With Spaces S01E01 1080p"),
            spacedItem.magnet,
        )
        assertTrue(
            "magnet dn 折叠连续空白（每个单空格编码为 %20，不再出现 %20%20）",
            spacedItem.magnet!!.endsWith(
                "&dn=Show%20With%20Spaces%20S01E01%201080p",
            ),
        )
        assertFalse("dn 不得再出现连续 %20%20", spacedItem.magnet!!.contains("%20%20"))
        assertEquals("剧集", spacedItem.type)

        // 实体单遍解码后再 trim；实体 & 参与 dn。
        val entity = TpbParser.parseHit(tpbHit(name = "  A &amp; B 2024 1080p  ", category = "212"))!!
        assertEquals("A & B 2024 1080p", entity.title)
        assertTrue(entity.magnet!!.contains("A%20%26%20B%202024%201080p"))
        assertEquals(HashAndFormat.magnetOf(entity.infoHash, "A & B 2024 1080p"), entity.magnet)

        // rawName 哨兵判断仍在 trim 之前（空白/No results/id=0 仍跳过）。
        assertNull(TpbParser.parseHit(tpbHit(name = "   ", infoHash = lastOfUsHash)))
        assertNull(TpbParser.parseHit(tpbHit(name = "No results returned", infoHash = lastOfUsHash)))
        assertNull(TpbParser.parseHit(tpbHit(id = "0", name = "Show S01E01 1080p", infoHash = lastOfUsHash)))
    }

    @Test
    fun tpbRealFixtures_titlesTrimmed_andStage30CategoryRulesKept() {
        val dir = fixtureDir() ?: return
        // 真实尾随空格条数：TLOU 4/100、Dune 4/100、Frieren 2/100、ubuntu 0/100。
        val specs = listOf(
            "tpb__The_Last_of_Us.json" to 4,
            "tpb__Dune_2024.json" to 4,
            "tpb__Frieren.json" to 2,
            "tpb__ubuntu_iso.json" to 0,
        )
        var total = 0
        var edges = 0
        for ((name, expectedEdges) in specs) {
            val file = File(dir, name)
            assertTrue("缺少真实 fixture: $name", file.isFile)
            val arr = Json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonArray
            assertEquals(100, arr.size)
            var edge = 0
            for (el in arr) {
                val obj = el.jsonObject
                val rawName = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val parsed = TpbParser.parseHit(obj) ?: continue
                total++
                assertEquals("$name title 必须无首尾空白", parsed.title, parsed.title.trim())
                val decoded = HashAndFormat.decodeHtmlEntities(rawName)
                if (decoded != decoded.trim()) edge++
            }
            assertEquals("$name 真实尾随空白条数", expectedEdges, edge)
            edges += edge
        }
        assertEquals("四个真实 fixture 合计解析条数", 400, total)
        assertEquals("四个真实 fixture 合计尾随空白条数", 10, edges)

        // 真实 TLOU S02E03（hash 266989…，raw 末尾有空格）→ trim 后标题/剧集/磁力 dn。
        val tlou = Json.parseToJsonElement(File(dir, "tpb__The_Last_of_Us.json").readText(Charsets.UTF_8)).jsonArray
        val tlouHit = tlou.map { it.jsonObject }.first {
            (it["info_hash"]?.jsonPrimitive?.contentOrNull ?: "").equals(lastOfUsHash, ignoreCase = true)
        }
        val tlouItem = TpbParser.parseHit(tlouHit)!!
        assertEquals(lastOfUsTitle.trim(), tlouItem.title)
        assertEquals("剧集", tlouItem.type)
        assertEquals(HashAndFormat.magnetOf(lastOfUsHash, lastOfUsTitle.trim()), tlouItem.magnet)
        assertFalse(tlouItem.magnet!!.endsWith("%20"))

        // 阶段 30 规则保持：真实 Dune Part Two 207 → 电影；Frieren 208 → 剧集（均 trim）。
        val dune = Json.parseToJsonElement(File(dir, "tpb__Dune_2024.json").readText(Charsets.UTF_8)).jsonArray
        val duneHit = dune.map { it.jsonObject }.first { (it["id"]?.jsonPrimitive?.contentOrNull) == "75074110" }
        val duneItem = TpbParser.parseHit(duneHit)!!
        assertEquals("Dune Part Two (2024) [REPACK] [1080p] [WEBRip] [5.1]", duneItem.title)
        assertEquals("电影", duneItem.type)

        val frieren = Json.parseToJsonElement(File(dir, "tpb__Frieren.json").readText(Charsets.UTF_8)).jsonArray
        val frierenHit = frieren.map { it.jsonObject }.first {
            (it["info_hash"]?.jsonPrimitive?.contentOrNull ?: "").equals("72C2D29290FF24BAF73F51397E2655647B480501", ignoreCase = true)
        }
        val frierenItem = TpbParser.parseHit(frierenHit)!!
        assertEquals("Frieren Beyond Journeys End S02E01 Shall We Go Then REPACK 1080p CR WEB-DL", frierenItem.title)
        assertEquals("剧集", frierenItem.type)
    }

    // ------------------------------------------------------------------
    // 8. 源码契约
    // ------------------------------------------------------------------
    @Test
    fun sourceContract_phase33WiringAndWordTable() {
        val hash = mainSource("HashAndFormat.kt")
        // 特摄精确词表：8 个中文词 + 4 个 ASCII 边界英文词；不含裸 rider / sentai。
        val expectedRegex = """private val RE_TYPE_TOKUSATSU = Regex("特摄|特攝|假面骑士|假面騎士|奥特曼|奧特曼|超级战队|超級戰隊|(?<![a-z0-9])(?:ultraman|kamen\\s*rider|super\\s*sentai|tokusatsu)(?![a-z0-9])")"""
        assertTrue("RE_TYPE_TOKUSATSU 应为统一精确词表", hash.contains(expectedRegex))
        assertFalse("不得回退到裸 rider/sentai 词表", hash.contains("特摄|特攝|ultraman|rider|sentai"))
        assertTrue(
            "isTokusatsuTitle 必须复用 simplifyForType + RE_TYPE_TOKUSATSU",
            hash.contains("fun isTokusatsuTitle(title: String): Boolean = RE_TYPE_TOKUSATSU.containsMatchIn(simplifyForType(title))"),
        )
        assertTrue("繁体字补齐（超級戰隊）", hash.contains("'級' to '级', '隊' to '队', '奧' to '奥'"))

        // 阶段 34：rawMovie 明确电影类别不再被特摄覆盖（强动画→动画、否则电影）；rawSeries 仍特摄优先于强动画/剧集。
        val movieBranch = hash.substringAfter("rawMovie -> ").substringBefore("rawSeries -> ")
        assertTrue(
            "rawMovie 应恢复为 强动画→动画、否则→电影",
            movieBranch.contains("if (isStrongAnimeTitle(title)) \"动画\" else \"电影\""),
        )
        assertFalse("rawMovie 不得再被特摄覆盖", movieBranch.contains("isTokusatsuTitle"))
        val seriesBranch = hash.substringAfter("rawSeries -> when {").substringBefore("else -> guessTypeFromTitle(title)")
        assertTrue(seriesBranch.contains("isTokusatsuTitle(title) -> \"特摄\""))
        assertTrue(seriesBranch.indexOf("isTokusatsuTitle(title)") < seriesBranch.indexOf("isStrongAnimeTitle(title)"))

        // HashAndFormat 纯映射 helper。
        assertTrue(hash.contains("fun nyaaTypeFromCategory(catId: String, catName: String, title: String): String"))
        assertTrue(hash.contains("c.startsWith(\"4_\") -> if (isTokusatsuTitle(title)) \"特摄\" else \"日剧\""))
        assertTrue(hash.contains("n == 205 || n == 208 -> if (isTokusatsuTitle(title)) \"特摄\" else \"剧集\""))
        assertTrue(hash.contains("fun animeGardenType(upstreamType: String?, title: String): String"))
        assertTrue(hash.contains("fun encodeUriComponent(raw: String): String"))
        assertTrue(hash.contains("fun bangumiMoeTorrentUrl(id: String?, title: String): String?"))
        val expectedTorrentLine =
            "return \"https://bangumi.moe/download/torrent/\${encodeUriComponent(rawId)}/\${encodeUriComponent(title)}.torrent\""
        assertTrue("BangumiMoe torrent 模板（与插件同规则）", hash.contains(expectedTorrentLine))
        assertTrue(hash.contains("val rawId = id?.takeIf { it.isNotBlank() } ?: return null"))

        // BtRepository 接线（阶段 35：searchAnimes 解析委托纯 Kotlin AnimeGardenParser）。
        val animes = repoFunction("searchAnimes", "// --- 2. Nyaa RSS ---")
        assertTrue("searchAnimes 必须委托 AnimeGardenParser.parse", animes.contains("AnimeGardenParser.parse(body)"))
        assertFalse(
            "searchAnimes 不再把上游类型交给 normalizeCategory",
            stripKotlinComments(animes).contains("normalizeCategory"),
        )
        val animesParser = mainSource("AnimeGardenParser.kt")
        assertTrue(animesParser.contains("val rawType = obj.str(\"type\").orEmpty().trim()"))
        assertTrue(animesParser.contains("type = HashAndFormat.animeGardenType(rawType, title)"))
        assertTrue(
            "上游 type 原样采用，不得经 normalizeCategory",
            !stripKotlinComments(animesParser).contains("normalizeCategory"),
        )

        val nyaa = repoFunction("searchNyaa", "// --- 3. The Pirate Bay (apibay.org) ---")
        assertTrue(nyaa.contains("val type = HashAndFormat.nyaaTypeFromCategory(catId, catName, title)"))
        assertFalse("Nyaa 4_* 不得再直接返回日剧", nyaa.contains("catId.startsWith(\"4_\")"))

        // 阶段 34：searchBangumiMoe 只保留 POST 请求与委托；解析逻辑移至纯 Kotlin BangumiMoeParser（标题 trim 对齐插件）。
        val bangumi = repoFunction("searchBangumiMoe", "// --- 15. Mikan Project (蜜柑计划 RSS) ---")
        assertTrue(bangumi.contains("BangumiMoeParser.parse(raw)"))
        assertTrue(bangumi.contains("val payload = \"\"\"{\"query\":\${jsonQuote(query)},\"p\":1}\"\"\""))
        assertTrue(bangumi.contains(".post(payload.toRequestBody(JSON_MEDIA))"))
        assertTrue(bangumi.contains("https://bangumi.moe/api/v2/torrent/search"))
        val bangumiParser = mainSource("BangumiMoeParser.kt")
        assertTrue(bangumiParser.contains("val rawId = o.str(\"_id\")"))
        assertTrue(bangumiParser.contains("val idStr = rawId ?: hash ?: idx.toString()"))
        assertTrue(bangumiParser.contains("torrent = HashAndFormat.bangumiMoeTorrentUrl(rawId, title)"))
        assertTrue(bangumiParser.contains("href = if (rawId != null) \"https://bangumi.moe/torrent/\$idStr\" else null"))
        // 既有字段语义保持。
        assertTrue(bangumiParser.contains("id = \"bangumi_moe:\$idStr\""))
        assertTrue(bangumiParser.contains("magnet = magnet"))
        assertTrue(bangumiParser.contains("size = HashAndFormat.parseSize(o.str(\"size\"))"))
        assertTrue(bangumiParser.contains("publisher = teamName"))

        // TpbParser：trim 只做一次，哨兵仍用 rawName，title/type/dn 用 trim 后 name。
        val parser = mainSource("TpbParser.kt")
        assertTrue(parser.contains("val name = HashAndFormat.decodeHtmlEntities(rawName).trim()"))
        assertEquals(1, Regex("decodeHtmlEntities\\(rawName\\)\\.trim\\(\\)").findAll(parser).count())
        assertTrue(
            "哨兵判断必须在 trim 之前",
            parser.indexOf("rawName.isBlank()") in 0 until parser.indexOf("decodeHtmlEntities(rawName).trim()"),
        )
        assertTrue(parser.contains("rawName.equals(\"No results returned\", ignoreCase = true)"))
        assertTrue(parser.contains("title = name"))
        assertTrue(parser.contains("type = HashAndFormat.tpbTypeFromCategory(tpbCategory, name)"))
        assertTrue(parser.contains("magnet = HashAndFormat.magnetOf(hash, name)"))
        assertFalse(parser.contains("title = rawName"))
        assertFalse(parser.contains("magnetOf(hash, rawName)"))
        assertFalse(parser.contains("tpbTypeFromCategory(tpbCategory, rawName)"))
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private fun tpbHit(
        id: String = "82764855",
        name: String,
        infoHash: String = lastOfUsHash,
        category: String = "212",
        seeders: String = "93",
        leechers: String = "35",
        size: String = "23266094982",
        added: String = "1746000000",
        numFiles: String = "1",
        username: String = "sotnikam",
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("name", name)
        put("info_hash", infoHash)
        put("category", category)
        put("seeders", seeders)
        put("leechers", leechers)
        put("size", size)
        put("added", added)
        put("num_files", numFiles)
        put("username", username)
    }

    private fun xmlTag(block: String, tag: String): String? {
        val re = Regex("(?is)<$tag\\b[^>]*>(.*?)</$tag>")
        return re.find(block)?.groupValues?.get(1)?.trim()
    }

    private fun fixtureDir(): File? = listOf(
        File("bt-local-build-phase32/live-audit/raw"),
        File("../bt-local-build-phase32/live-audit/raw"),
        File("A:/DSH默认工作区/bt-local-build-phase32/live-audit/raw"),
        File(System.getProperty("user.dir") ?: ".", "bt-local-build-phase32/live-audit/raw"),
    ).firstOrNull { it.isDirectory }

    private fun fixture(name: String): String? =
        fixtureDir()?.let { dir -> File(dir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8) }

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

    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }
}
