package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.KnabenParser
import com.qiukkkk.btsearch.data.TpbParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 30 第二轮真实审计问题回归（Android，纯 Kotlin / JVM 可测）：
 * 1. TPB category 212 误标电影 → 仅 201/202/207 电影、205/208 剧集、其余 2xx 回退标题（212 真实剧集标题 → 剧集）；
 * 2. 三端分类正则不一致 → S01E20v2 版本后缀 → 剧集；S01E20x 等不命中；ToonsHub_/BDRip_/全8集 已有能力用真实样例锁定；
 * 3. TPB 标题 HTML 实体未解码 → 抽 TpbParser 纯 Kotlin 解析，name 单遍解码后贯穿 title / type / magnet dn；
 * 4. Knaben Books 类别统一 → Books/Books / EBooks 仅标题带漫画特征（v01-14、vol. 1、manga/comic、中文漫画）归漫画，
 *    否则 → 其他（不落回标题电影/动画）；其他类别优先级不变。
 *
 * 说明：`S01E200` 属于 `e\d{1,3}` 的三位集数，旧 Android 正则、给定新正则、插件（\bs\d{1,2}\s*e\d{1,3}(?!\d)）与桌面
 * （e\d{1,3}(?![a-z0-9])）都会命中 → 剧集；本类不断言其为负例，只断言 S01E20x / S01E20v2x 等非法后缀不命中。
 */
class Phase30AuditTest {

    // ------------------------------------------------------------------
    // 真实审计样例（阶段 29 live-audit raw / 任务消息）
    // ------------------------------------------------------------------
    private val lastOfUsTitle = "The Last of Us S02E03 The Path 2160p UHD BluRay HDR10 10bit AC-3 TrueHD7 1 "
    private val lastOfUsHash = "266989b37f15a4d23762ba26f753e817632410de"
    private val duneProphecyTitle =
        "Dune.Prophecy.2024.S01.2160p.10bit.DV.HDR.BluRay.AAC7.1.HEVC.x265-Vyndros"
    private val duneProphecyHash = "532f59ef2a2af6b43255f519c3e4d92988f7847a"
    private val dunePartTwoRaw = "Dune Part Two 2024 REPACK 2160p UPSCALE WEB HEVC 10Bit AAC 2 0-R&amp;H"
    private val dunePartTwoDecoded = "Dune Part Two 2024 REPACK 2160p UPSCALE WEB HEVC 10Bit AAC 2 0-R&H"
    private val dunePartTwoHash = "66248ae427e73a48871572cc527541f5958d85c2"
    private val frierenV2Title =
        "[LostYears] Frieren Beyond Journey's End - S01E20v2 (WEB 1080p x265 10-bit AAC E-AC-3) [89DE2C03].mkv"
    private val sanTiTitle =
        "【高清剧集网发布 www.DDHDTV.com】三体 第一季[全8集][国英多音轨+简繁英字幕].3.Body.Problem.S01.2024.2160p.NF.WEB-DL.DDP5.1.Atmos.H.265-LelveTV"
    private val bookNovelTitle =
        "[Novel]The Three-Body Problem By Liu Cixin Japanese Translation(三体日本語版)"
    private val bookMangaTitle =
        "Sousou no Frieren | Frieren - Beyond Journey's End v01-14 + 138-147 (2021-2026) (Digital) (1r0n)"
    private val bookNovelHash = "7d73c2db955926a3bf503428899d35410a1db515"
    private val bookMangaHash = "eb9c9ff723363dc8a76b6c5bdec771edb6276397"

    // ------------------------------------------------------------------
    // 1. TPB category 212
    // ------------------------------------------------------------------
    @Test
    fun tpbCategory212_realSeriesTitles_areSeries_notMovie() {
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("212", lastOfUsTitle))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("212", duneProphecyTitle))
        // 205/208 直接 → 剧集（不变）。
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("205", lastOfUsTitle))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("208", duneProphecyTitle))
        // 201/202/207 仍直接 → 电影（即使标题像剧集，映射规则也不变）。
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("201", lastOfUsTitle))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("202", duneProphecyTitle))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("207", lastOfUsTitle))
        // 1xx 音乐、4xx 游戏、602 漫画（不变）。
        assertEquals("音乐", HashAndFormat.tpbTypeFromCategory("101", lastOfUsTitle))
        assertEquals("游戏", HashAndFormat.tpbTypeFromCategory("401", lastOfUsTitle))
        assertEquals("漫画", HashAndFormat.tpbTypeFromCategory("602", lastOfUsTitle))
        // 其余 2xx 回退标题：212/209 + 无标题线索 → 其他；211（Dune Part Two 真实 raw 类别）→ 电影。
        assertEquals("其他", HashAndFormat.tpbTypeFromCategory("212", "Some Utility 2024"))
        assertEquals("其他", HashAndFormat.tpbTypeFromCategory("209", "Some Utility 2024"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("211", dunePartTwoDecoded))
        // 3xx 应用仍回退标题；非数字 TV/Movies 分支不变。
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("301", "Some Utility 2024 1080p"))
        assertEquals("其他", HashAndFormat.tpbTypeFromCategory("301", "Some Utility 2024"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("TV", "Some Show"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("Movies", "Some Film"))
    }

    // ------------------------------------------------------------------
    // 3. TPB 标题 HTML 实体解码（TpbParser 纯 Kotlin 解析）
    // ------------------------------------------------------------------
    private fun tpbHit(
        id: String = "75009404",
        name: String,
        infoHash: String = dunePartTwoHash,
        category: String = "211",
        seeders: String = "93",
        leechers: String = "35",
        size: String = "23266094982",
        added: String = "1712428312",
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

    @Test
    fun tpbRealHits_entityDecoded_typeAndMagnetDn() {
        // 真实 apibay hit：name 含 R&amp;H；raw category 211 → 电影；magnet fallback dn 用解码标题。
        val item = TpbParser.parseHit(tpbHit(name = dunePartTwoRaw, category = "211"))!!
        assertEquals(dunePartTwoDecoded, item.title)
        assertFalse(item.title.contains("&amp;"))
        assertEquals("电影", item.type)
        assertEquals("tpb:75009404", item.id)
        assertEquals("tpb", item.source)
        assertEquals(listOf("tpb"), item.sources)
        assertEquals(dunePartTwoHash, item.infoHash)
        assertEquals(23266094982L, item.size)
        assertEquals("2024-04-06T18:31:52Z", item.createdAt)
        assertEquals("sotnikam", item.publisher)
        assertEquals(93, item.seeders)
        assertEquals(35, item.leechers)
        assertEquals(1, item.fileCount)
        assertEquals(HashAndFormat.magnetOf(dunePartTwoHash, dunePartTwoDecoded), item.magnet)
        assertTrue(item.magnet!!.startsWith("magnet:?xt=urn:btih:$dunePartTwoHash&dn="))
        assertTrue(item.magnet!!.contains("-R%26H"))
        assertFalse(item.magnet!!.contains("amp%3B", ignoreCase = true))

        // 真实 category 212 的 TPB hit 经同一解析器 → 剧集（端到端证明 category 修复接线）。
        val last = TpbParser.parseHit(
            tpbHit(
                id = "82764855",
                name = lastOfUsTitle.trim(),
                infoHash = lastOfUsHash,
                category = "212",
                username = "TvTeam",
            )
        )!!
        assertEquals("剧集", last.type)
        assertEquals(lastOfUsTitle.trim(), last.title)
        assertEquals(lastOfUsHash, last.infoHash)

        val prophecy = TpbParser.parseHit(
            tpbHit(
                id = "85339084",
                name = duneProphecyTitle,
                infoHash = duneProphecyHash,
                category = "212",
            )
        )!!
        assertEquals("剧集", prophecy.type)
        assertEquals(duneProphecyTitle, prophecy.title)
    }

    @Test
    fun tpbTitleDecodedExactlyOnce_plainAmpersandUntouched() {
        // 已有普通 & 不变。
        val plain = TpbParser.parseHit(tpbHit(name = "R&H 2024 1080p"))!!
        assertEquals("R&H 2024 1080p", plain.title)
        assertEquals(HashAndFormat.magnetOf(dunePartTwoHash, "R&H 2024 1080p"), plain.magnet)
        // 只解一层：&amp;amp; → &amp;（不是 &）。
        val nested = TpbParser.parseHit(tpbHit(name = "A &amp;amp; B 2024 1080p"))!!
        assertEquals("A &amp; B 2024 1080p", nested.title)
        // 数字实体也解一次；解码结果参与类型判定：&#79;ST → OST → 音乐（未解码时只是带规格的电影）。
        val numeric = TpbParser.parseHit(tpbHit(name = "Some Movie &#79;ST 2024 1080p", category = "211"))!!
        assertEquals("Some Movie OST 2024 1080p", numeric.title)
        assertEquals("音乐", numeric.type)
        assertEquals(HashAndFormat.magnetOf(dunePartTwoHash, numeric.title), numeric.magnet)
        // 其他命名实体同样单遍解码。
        val named = TpbParser.parseHit(
            tpbHit(name = "A &lt;b&gt; &quot;c&quot; &apos;d&apos; 2024 1080p"),
        )!!
        assertEquals("A <b> \"c\" 'd' 2024 1080p", named.title)
    }

    @Test
    fun tpbParser_skipsSentinelRows_keepsExistingFieldSemantics() {
        val arr = Json.parseToJsonElement(
            "[" +
                "{\"id\":\"0\",\"name\":\"No results returned\",\"info_hash\":\"\",\"category\":\"0\",\"seeders\":\"0\",\"leechers\":\"0\",\"size\":\"0\",\"added\":\"0\",\"num_files\":\"0\",\"username\":\"\"}," +
                "{\"id\":\"1\",\"name\":\"\",\"info_hash\":\"\",\"category\":\"0\"}," +
                "{\"id\":\"2\",\"name\":\"Real Show S01E01 1080p\",\"info_hash\":\"abcdefabcdefabcdefabcdefabcdefabcdefabcd\",\"category\":\"212\",\"seeders\":\"0\",\"leechers\":\"7\",\"size\":\"123\",\"added\":\"0\",\"num_files\":\"2\",\"username\":\"u\"}" +
                "]",
        ).jsonArray
        val items = TpbParser.parseHits(arr)
        assertEquals(1, items.size)
        val item = items.single()
        assertEquals("tpb:2", item.id)
        assertEquals("Real Show S01E01 1080p", item.title)
        assertEquals("剧集", item.type)
        assertEquals(0, item.seeders) // 0 保留（死种）
        assertEquals(7, item.leechers)
        assertEquals(123L, item.size)
        assertEquals(2, item.fileCount)
        assertNull(item.createdAt) // added = 0 → 不生成时间
        assertEquals("abcdefabcdefabcdefabcdefabcdefabcdefabcd", item.infoHash)
        assertEquals(HashAndFormat.magnetOf(item.infoHash, item.title), item.magnet)
    }

    // ------------------------------------------------------------------
    // 2. 三端分类正则不一致（Android 部分）
    // ------------------------------------------------------------------
    @Test
    fun seriesRegex_realS01E20v2_isSeries_andSupportsDottedForm() {
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle(frierenV2Title))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle(frierenV2Title.replace("S01E20v2", "S01E20V02")))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S01E20v2"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S2E1v3 1080p"))
        // S01.E20 仍支持（v 后缀同样适用）。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("[LostYears] Show - S01.E20 (WEB 1080p).mkv"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("[LostYears] Show - S01.E20v2 (WEB 1080p).mkv"))
        // 原有其他剧集分支不变：独立季、Season、Episode、EP、中文、TV/Series。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S02 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show Season 2 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show Episode 3 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show EP03 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("某剧 第3集 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show TV 1080p"))
    }

    @Test
    fun seriesRegex_rejectsInvalidTrailingTokens_andPS5() {
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle(frierenV2Title))
        val base = "[LostYears] Frieren Beyond Journey's End - %s (WEB 1080p x265 10-bit AAC E-AC-3) [89DE2C03].mkv"
        // v 后缀后面仍不得紧跟字母数字：S01E20x / S01E20v2x / S01E20v / S01E20ver2 不命中剧集（有视频规格 → 电影）。
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle(base.format("S01E20x")))
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle(base.format("S01E20v2x")))
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle(base.format("S01E20v")))
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle(base.format("S01E20ver2")))
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle(base.format("S01E20abc")))
        // PS5 的 S5 不是独立季标记（前缀为字母）→ 不命中剧集，且无其他线索 → 其他。
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Utility PS5"))
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Utility PS5 2024"))
        // 对照：独立 S05 仍是剧集。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S05"))
    }

    @Test
    fun animeGroup_toonshub_asciiBoundaries() {
        // 真实 _ToonsHub_ 形态：Android 现有 RE_TYPE_ANIME 已用 ASCII 边界，应命中动画（含下划线邻接）。
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[ToonsHub] Some Movie (2024) 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[Sub] _ToonsHub_ Some Movie (2024) 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "_ToonsHub_ Some Movie (2024) 1080p"))
        // 嵌入字母中不命中（ToonsHubX / XToonsHub）；标题无其他动画线索 → 电影。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Movie (2024) 1080p ToonsHubX"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Movie (2024) 1080p XToonsHub"))
    }

    @Test
    fun videoSpec_bdripUnderscore_isMovie_andEmbeddedTokenRejected() {
        // 真实 BDRip_ 形态：Android 现有 RE_TYPE_VIDEO_SPEC 已用 ASCII 边界，BDRip_ 命中规格 → 电影。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Release.2024.BDRip_"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Release.2024.BDRip_1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Some Release 2024 BDRip_"))
        // BDRip 后紧跟字母数字 / 前置字母数字都不算规格；无年份+规格、无 movie 词 → 其他（不误判电影）。
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some.Release.2024.BDRipX"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some.Release.2024.XBDRip"))
    }

    @Test
    fun batchCue_realSanTi_isCollection_andKeepsPriority() {
        // 真实 BitSearch 三体 [全8集] 标题：合集（RE_TYPE_BATCH 已有 全季 / 全 N 集）。
        assertEquals("合集", HashAndFormat.guessTypeFromTitle(sanTiTitle))
        assertEquals("合集", HashAndFormat.normalizeCategory("", sanTiTitle))
        assertEquals("合集", HashAndFormat.normalizeCategory("Video", sanTiTitle))
        assertEquals("合集", HashAndFormat.animeSourceType(sanTiTitle))
        // 插件新增的 全季 / 全 N 集 口径 Android 已有。
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Some Show 全季 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Some Show 全 8 集 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Some Show 全12话 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("三体 第一季[全8集] S01 2024 2160p"))
        // 负例：没有「全」的第一季[8集] 仍是剧集（不被合集吞掉）。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("三体 第一季[8集].S01.2024.2160p.NF.WEB-DL"))
    }

    // ------------------------------------------------------------------
    // 4. Knaben Books 类别统一
    // ------------------------------------------------------------------
    @Test
    fun knabenBooks_realSamples() {
        // 真实 Knaben Books 两例：小说 → 其他；v01-14 漫画 → 漫画；Books / EBooks 组合同理。
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", bookNovelTitle))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books / EBooks", bookNovelTitle))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Books", bookMangaTitle))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Books / EBooks", bookMangaTitle))
        assertFalse(HashAndFormat.hasMangaTitleCue(bookNovelTitle))
        assertTrue(HashAndFormat.hasMangaTitleCue(bookMangaTitle))

        // KnabenParser 端到端：provider/live 字段/标题行为不变，只有 type 统一。
        val novel = KnabenParser.parseHit(
            buildJsonObject {
                put("hash", bookNovelHash)
                put("title", bookNovelTitle)
                put("category", "Books")
                put("bytes", 2097152L)
                put("cachedOrigin", "Nyaa.si")
                put("liveSeeders", 6)
                put("livePeers", 0)
            },
            0,
        )!!
        assertEquals("其他", novel.type)
        assertEquals(bookNovelTitle, novel.title)
        assertEquals("nyaa", novel.provider)
        assertEquals(6, novel.seeders)
        assertEquals(0, novel.leechers)

        val manga = KnabenParser.parseHit(
            buildJsonObject {
                put("hash", bookMangaHash)
                put("title", bookMangaTitle)
                put("category", "Books")
                put("bytes", 3328599654L)
                put("cachedOrigin", "Nyaa.si")
                put("liveSeeders", 167)
                put("livePeers", 39)
            },
            0,
        )!!
        assertEquals("漫画", manga.type)
        assertEquals(bookMangaTitle, manga.title)
        assertEquals("nyaa", manga.provider)
        assertEquals(167, manga.seeders)
        assertEquals(39, manga.leechers)
    }

    @Test
    fun mangaTitleCue_matrix_coversVolumesAndAvoidsNovelFalsePositives() {
        // 正例：真实 v01-14、vol. 1、volume、独立 v 卷号、manga/comic/comics、中文 漫画/漫畫。
        assertTrue(HashAndFormat.hasMangaTitleCue(bookMangaTitle))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Series Vol. 1"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Series vol.01-14"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Series Volume 2"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Series v2"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Series v01-v14"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Manga Series"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Comic"))
        assertTrue(HashAndFormat.hasMangaTitleCue("Some Comics"))
        assertTrue(HashAndFormat.hasMangaTitleCue("三体 漫画版"))
        assertTrue(HashAndFormat.hasMangaTitleCue("三體 漫畫版"))
        // 反例：真实小说、普通书籍/视频、中文泛化「卷」、嵌入词/词干、Volvo 等。
        assertFalse(HashAndFormat.hasMangaTitleCue(bookNovelTitle))
        assertFalse(HashAndFormat.hasMangaTitleCue("Dune (2024) 1080p"))
        assertFalse(HashAndFormat.hasMangaTitleCue("三体 第一卷 小说"))
        assertFalse(HashAndFormat.hasMangaTitleCue("Some Novel 2024"))
        assertFalse(HashAndFormat.hasMangaTitleCue("V for Vendetta"))
        assertFalse(HashAndFormat.hasMangaTitleCue("Some Show S01E01"))
        assertFalse(HashAndFormat.hasMangaTitleCue("Volvo 1"))
        assertFalse(HashAndFormat.hasMangaTitleCue("Some Mangaka"))
        assertFalse(HashAndFormat.hasMangaTitleCue("Some ComicX"))
        assertFalse(HashAndFormat.hasMangaTitleCue("Some Xv01"))
    }

    @Test
    fun knabenBooks_categoryOrder_keepsOtherCategoriesPriority() {
        // 旧行为（Books 一律漫画）已取消：普通书 → 其他，即使标题有电影线索也不落回电影/动画。
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", "Some Book 2024"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books / EBooks", "Some Book 2024"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", "Dune Part Two (2024) 2160p WEBRip"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", "[ToonsHub] Some Movie (2024) 1080p"))
        // 标题命中漫画特征才归漫画。
        assertEquals("漫画", HashAndFormat.normalizeCategory("Books", "Some Manga Vol. 1"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Books / EBooks", "Some Comic (2024)"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Books", "三体 漫画版"))
        // 明确漫画类别保持不变。
        assertEquals("漫画", HashAndFormat.normalizeCategory("Manga", "Some Show 1080p"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Comics", "Some Show 1080p"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("漫画", "Some Show 1080p"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Comics / Books", "Some Book 2024"))
        // 其他类别优先级不变：RAW / Batch / Anime / Music / Game 先于 Books（raw 仍先 RAW）。
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raw / Books", "Some Book 2024"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Books / Raws", "Some Book 2024"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Books / Complete", "Some Book 2024"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Books / Batch", "Some Book 2024"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime / Books", "Some Book 2024"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Audio / Books", "Some Book 2024"))
        assertEquals("游戏", HashAndFormat.normalizeCategory("PC / Games / Books", "Some Book 2024"))
        // Books 与 Movies/TV 组合：Books 分支先于 movie/series（与旧 rawManga 位置一致），不落回标题电影/动画。
        assertEquals("其他", HashAndFormat.normalizeCategory("Books / TV", "Dune Part Two (2024) 2160p"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Movies / Books / HD", "Dune Part Two (2024) 2160p"))
        // 非 Books 来源保持原样：Movies/TV 仍按强动画标题判动画/电影/剧集。
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Dune Part Two (2024) 2160p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / HD", "The Last of Us S02E03 2160p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[ToonsHub] Some Movie (2024) 1080p"))
    }

    @Test
    fun knabenBooks_titleDecodedBeforeCue() {
        // &#86;ol. 1 → Vol. 1（数字实体），解码后才命中卷号 → 漫画；原始未解码标题不含 cue。
        val rawTitle = "Some Series &#86;ol. 1 (Digital)"
        assertFalse(HashAndFormat.hasMangaTitleCue(rawTitle))
        val item = KnabenParser.parseHit(
            buildJsonObject {
                put("hash", bookMangaHash)
                put("title", rawTitle)
                put("category", "Books")
                put("bytes", 1L)
            },
            0,
        )!!
        assertEquals("Some Series Vol. 1 (Digital)", item.title)
        assertEquals("漫画", item.type)
    }

    // ------------------------------------------------------------------
    // 源码接线契约（防回退）
    // ------------------------------------------------------------------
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

    @Test
    fun repositoryWiring_tpbDelegatesToParser_andParserDecodesOnceForTitleTypeMagnet() {
        val tpb = repoFunction("searchTpb", "// --- 4. 磁力猫")
        assertTrue("searchTpb 必须委托 TpbParser.parseHits", tpb.contains("TpbParser.parseHits(arr)"))
        assertFalse("searchTpb 不得再直读原始 name", tpb.contains("obj.str(\"name\")"))
        assertFalse("searchTpb 不得再自建 BtItem（解析/解码只留在 TpbParser）", tpb.contains("BtItem("))
        assertFalse("searchTpb 不得再直接生成 magnet（dn 必须来自解码后标题）", tpb.contains("magnetOf("))
        assertFalse("searchTpb 不得再做 mapTpbCategory 映射", tpb.contains("mapTpbCategory("))
        assertTrue("searchTpb 仍保留相关性过滤", tpb.contains("HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD)"))
        assertTrue("searchTpb 仍保留无字母数字查询的早退", tpb.contains("return emptyList()") && tpb.contains("apibay.org/q.php?cat=0&q="))

        val parser = mainSource("TpbParser.kt")
        assertTrue(parser.contains("HashAndFormat.decodeHtmlEntities(rawName)"))
        // 解码只做一次：全文件仅 1 处 decodeHtmlEntities( 调用（KDOC 里的 [HashAndFormat.decodeHtmlEntities] 无括号）。
        assertEquals(1, Regex("decodeHtmlEntities[(]").findAll(parser).count())
        assertTrue("title 必须用解码后的 name", parser.contains("title = name"))
        assertTrue(
            "type 必须用解码后的 name",
            parser.contains("type = HashAndFormat.tpbTypeFromCategory(tpbCategory, name)"),
        )
        assertTrue("magnet fallback dn 必须用解码后的 name", parser.contains("magnet = HashAndFormat.magnetOf(hash, name)"))
        assertFalse(parser.contains("title = rawName"))
        assertFalse(parser.contains("magnetOf(hash, rawName)"))
        assertFalse(parser.contains("tpbTypeFromCategory(tpbCategory, rawName)"))
        assertFalse("TpbParser 不得依赖 Android", parser.contains("import android."))
        assertFalse("TpbParser 不得依赖 androidx", parser.contains("import androidx."))
        assertFalse("TpbParser 不得依赖 okhttp/网络", parser.contains("okhttp"))
        assertTrue("TpbParser 仍保留哨兵过滤", parser.contains("rawName.equals(\"No results returned\", ignoreCase = true)"))
        assertTrue("TpbParser 仍保留 peer 清洗委托", parser.contains("HashAndFormat.parsePeerJson(obj[\"seeders\"])"))

        val format = mainSource("HashAndFormat.kt")
        assertTrue(format.contains("n == 201 || n == 202 || n == 207 -> \"电影\""))
        // 阶段 33：205/208 先按统一特摄词表判 特摄，否则 剧集（旧断言直接 -> 剧集 已更新）。
        assertTrue(format.contains("n == 205 || n == 208 -> if (isTokusatsuTitle(title)) \"特摄\" else \"剧集\""))
        assertTrue(format.contains("n in 200..299 -> guessTypeFromTitle(title)"))
        assertTrue(format.contains("(?=(?:v\\\\d+)?(?![a-z0-9]))"))
        assertTrue(format.contains("fun hasMangaTitleCue(title: String): Boolean"))
        assertTrue(format.contains("rawBooks -> if (hasMangaTitleCue(title)) \"漫画\" else \"其他\""))
        assertTrue(format.contains("val rawBooks = \"book\" in toks || \"books\" in toks"))
        assertTrue(format.contains("全\\\\s*\\\\d+\\\\s*[集话話期]"))
        assertTrue(format.contains("toonshub"))
        assertTrue(format.contains("RE_TYPE_MANGA_VOLUME"))
    }
}
