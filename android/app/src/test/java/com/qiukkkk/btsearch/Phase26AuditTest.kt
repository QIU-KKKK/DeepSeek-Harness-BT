package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.KnabenParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 26 只读审计修复回归（Android）：
 * 1. FLAC/无损格式带视频证据不再误判为音乐（明确 OST/Album/Soundtrack/音乐 仍优先）；
 * 2. TokyoTosho RSS category "Raws" → RAW（Batch/Complete → 合集、Anime → 动画）；
 * 3. Knaben cachedOrigin 优先、provider 归一化、liveSeeders/livePeers 优先（nullish 语义 + 既有 peer 清洗）；
 * 4. Knaben 标题 HTML 实体单遍解码，解码标题用于 title / type / magnet 的 dn 兜底；
 * 5. TokyoTosho 纯动画来源普通视频兜底 → 动画（来源类别 RAW/合集等仍优先）。
 */
class Phase26AuditTest {

    // ------------------------------------------------------------------
    // 真实/审计样例
    // ------------------------------------------------------------------
    private val hEncFrieren =
        "[H-Enc] 葬送的芙莉莲 第二季 / Sousou no Frieren 2nd Season (BDRip 1080p HEVC FLAC)"
    private val reinforceFrieren =
        "[ReinForce] Sousou no Frieren (BDRip 1920x1080 x264 FLAC)"
    private val shroudFrieren =
        "[Shroud] Sousou no Frieren [1080p BD REMUX AVC FLAC]"

    // ------------------------------------------------------------------
    // 1. 音乐规则：明确音乐主题 vs 音频格式证据
    // ------------------------------------------------------------------
    @Test
    fun flacAnimeWithVideoEvidence_isNotMusic() {
        // 带视频证据的 FLAC 动画发布：标题回退不得命中音乐。
        assertNotEquals("音乐", HashAndFormat.guessTypeFromTitle(hEncFrieren))
        assertNotEquals("音乐", HashAndFormat.guessTypeFromTitle(reinforceFrieren))
        assertNotEquals("音乐", HashAndFormat.guessTypeFromTitle(shroudFrieren))
        // 既有高置信顺序不变：第二季 → 剧集；BDRip/1080p 等纯视频规格 → 电影。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle(hEncFrieren))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle(reinforceFrieren))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle(shroudFrieren))
    }

    @Test
    fun explicitMusicThemes_stayMusicEvenWithVideoSpecs() {
        // lead 要求保留的既有期望。
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Movie (OST) 2024 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("OST Album FLAC"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Album Name 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Band Album 2024 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some OST 2024"))
        // 中文「音乐/音樂」始终优先（繁→简后命中）。
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("某动画 音樂"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("某动画 音乐 1080p"))
        // 新增明确主题 soundtrack（独立英文词）同样优先。
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Movie Soundtrack 2024 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Soundtrack 2024 2160p"))
        // 独立英文词 music 与插件/桌面同步后同样属于明确音乐主题（优先于视频规格）。
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Apple Music 2024 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Music 2024 1080p"))
        // 非独立词不得误命中（Ghost ≠ ost，Remastered 不含独立 album 等）。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Ghost in the Shell 1080p"))
        assertNotEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Soundtracks 1080p"))
    }

    @Test
    fun audioFormatEvidence_onlyMusicWithoutVideoSpecs() {
        // 无视频规格 → 音频格式证据仍判音乐（既有期望）。
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("FLAC 24bit"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some FLAC"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("MP3"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Lossless"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("[Sub] Show OP01 FLAC"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("[Sub] Show ED2 MP3"))
        // 有视频规格 → 跳过音乐，继续正常判断。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("[Sub] Show 1080p FLAC"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Show 720p MP3"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Show BDRip Lossless"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Show 1080p AVC FLAC"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Show AVC FLAC"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Show 1920x1080 FLAC"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Show 3840x2160 Lossless"))
        // 音频格式词必须独立：SPFLAC / MP3X 不命中。
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some SPFLAC Title"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some MP3X Title"))
    }

    // ------------------------------------------------------------------
    // 2. TokyoTosho category：Raws / RAW / Raw、Batch、Anime
    // ------------------------------------------------------------------
    @Test
    fun tokyoToshoRawsCategory_mapsToRaw() {
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", reinforceFrieren))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", hEncFrieren))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", "OST Album FLAC"))
        // 普通 RAW / Raw / raw 行为不变。
        assertEquals("RAW", HashAndFormat.normalizeCategory("RAW", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raw", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("raw", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", "Some Show 1080p"))
        // 标题的独立 raw 规则不变；发布组 Erai-raws 仍不算 RAW。
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("Show RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("某番 生肉 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[Erai-raws] Show 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", "[Erai-raws] Some Show 1080p"))
    }

    @Test
    fun tokyoToshoBatchAndAnimeCategories_unchanged() {
        assertEquals("合集", HashAndFormat.normalizeCategory("Batch", "The Last of Us S01E01 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Batch", reinforceFrieren))
        assertEquals("合集", HashAndFormat.normalizeCategory("Complete", "The Last of Us S01E01 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("合集", "Some Show 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", "Some Show 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", reinforceFrieren))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Music", "Some Show 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", reinforceFrieren))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", reinforceFrieren))
    }

    @Test
    fun categoryRawAndBatch_takePrecedenceOverAnimeAndVideoCategories() {
        // 阶段 26 最终对齐：raw/raws/生肉 → RAW、batch/合集/全集 → 合集，先于 anime/TV/movie。
        assertEquals("RAW", HashAndFormat.normalizeCategory("Anime / Raw", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Anime / Raws", reinforceFrieren))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Anime / RAW / Batch", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("生肉", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("TV / Raws", "Some Show S01E01 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Movies / Raw", "Some Movie 2024 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Anime / Batch", hEncFrieren))
        assertEquals("合集", HashAndFormat.normalizeCategory("TV / Batch", "Some Show S01E01 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Anime / 合集", "Some Show 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Anime / 全集", "Some Show 1080p"))
        // 普通 Anime / TV / Movie 不被影响，TV/Movie 仍按强动画标题决定动画或剧集/电影。
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime / Subbed", "Some Show 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / HD", "Some Show S01E01 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Some Movie 2024 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV / HD", "[SubsPlease] Some Show S01E01 1080p"))
    }

    // ------------------------------------------------------------------
    // 纯动画来源（萌番组/蜜柑计划/AnimeTosho）普通视频兜底 → 动画；
    // TokyoTosho 走来源类别映射（与插件 mapKnabenCategory / 桌面 _acgnx_type 一致）。
    // ------------------------------------------------------------------
    @Test
    fun pureAnimeSources_plainVideoBecomesAnime_tokyoUsesCategory() {
        // 真实 FLAC 动画标题在纯动画来源（bangumi_moe/mikan/animetosho 调 animeSourceType(title)）最终为「动画」。
        assertEquals("动画", HashAndFormat.animeSourceType(hEncFrieren))
        assertEquals("动画", HashAndFormat.animeSourceType(reinforceFrieren))
        assertEquals("动画", HashAndFormat.animeSourceType(shroudFrieren))
        assertEquals("动画", HashAndFormat.animeSourceType("Sousou no Frieren (BDRip 1920x1080 x264 FLAC)"))
        // 通用视频兜底（电影 / 剧集 / 其他）→ 动画。
        assertEquals("动画", HashAndFormat.animeSourceType("Some Movie 2024 1080p"))
        assertEquals("动画", HashAndFormat.animeSourceType("Some Show S01E01 1080p"))
        assertEquals("动画", HashAndFormat.animeSourceType("Some Random Title"))
        // 标题明确题材保留：OST / 合集 / RAW / FLAC 音频。
        assertEquals("音乐", HashAndFormat.animeSourceType("Some Movie (OST) 2024 1080p"))
        assertEquals("音乐", HashAndFormat.animeSourceType("OST Album FLAC"))
        assertEquals("音乐", HashAndFormat.animeSourceType("[Sub] Show OP01 FLAC"))
        assertEquals("合集", HashAndFormat.animeSourceType("Frieren S01 Complete 1080p"))
        assertEquals("RAW", HashAndFormat.animeSourceType("Show RAW 1080p"))

        // TokyoTosho 按来源类别映射：Anime → 动画、Raws → RAW、Batch/合集 → 合集、Music → 音乐。
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", hEncFrieren))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", reinforceFrieren))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", shroudFrieren))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", reinforceFrieren))
        assertEquals("RAW", HashAndFormat.normalizeCategory("Raws", hEncFrieren))
        assertEquals("合集", HashAndFormat.normalizeCategory("Batch", hEncFrieren))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Music", hEncFrieren))
        // 未知/空类别与插件 mapKnabenCategory、桌面 _acgnx_type 一致：回退标题启发式（非纯动画兜底）。
        assertEquals("电影", HashAndFormat.normalizeCategory("", reinforceFrieren))
        assertEquals("剧集", HashAndFormat.normalizeCategory("", hEncFrieren))
    }

    @Test
    fun nonAnimeSources_keepOldVideoClassification() {
        // 非纯动画来源不得获得「普通视频兜底 → 动画」：无类别时仍按标题（FLAC 不再音乐后为电影/剧集）。
        assertEquals("电影", HashAndFormat.normalizeCategory("", reinforceFrieren))
        assertEquals("剧集", HashAndFormat.normalizeCategory("", hEncFrieren))
        // 普通来源明确 TV / Movies 类别的既有语义不变（无强动画特征时）。
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", reinforceFrieren))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / HD", reinforceFrieren))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", reinforceFrieren))
        // Knaben 等综合源的「Movie/TV + 强动画标题 → 动画」既有规则不变。
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[SubsPlease] Frieren (2024) [1080p]"))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", "[Erai-raws] Some Show S01E01 1080p"))
    }

    // ------------------------------------------------------------------
    // 3. Knaben：真实 JSON fixture、cachedOrigin、liveSeeders/livePeers
    // ------------------------------------------------------------------
    private val hash = "0123456789abcdef0123456789abcdef01234567"

    private val realFixture = """
        {
          "id": "12345",
          "title": "Dune Part Two (2024) [1080p] [WEBRip] 88",
          "category": "Movies / HD",
          "cachedOrigin": "The Pirate Bay (proxy)",
          "seeders": 2985,
          "peers": 1425,
          "liveSeeders": 3020,
          "livePeers": 1273,
          "hash": "$hash",
          "bytes": 123456789,
          "date": "2026-12-26T00:00:00Z",
          "details": "https://knaben.example/details/1",
          "link": "https://knaben.example/link/1"
        }
    """.trimIndent()

    private fun fixtureObject(): JsonObject = Json.parseToJsonElement(realFixture).jsonObject

    private fun hit(
        title: String = "Dune Part Two (2024) [1080p] [WEBRip] 88",
        category: String = "Movies / HD",
        cachedOrigin: String? = "The Pirate Bay (proxy)",
        origin: String? = null,
        hashValue: String? = hash,
        magnetUrl: String? = null,
        seeders: JsonElement? = JsonPrimitive(2985),
        peers: JsonElement? = JsonPrimitive(1425),
        liveSeeders: JsonElement? = JsonPrimitive(3020),
        livePeers: JsonElement? = JsonPrimitive(1273),
    ): JsonObject = buildJsonObject {
        put("title", title)
        put("category", category)
        if (cachedOrigin != null) put("cachedOrigin", cachedOrigin)
        if (origin != null) put("origin", origin)
        if (hashValue != null) put("hash", hashValue)
        if (magnetUrl != null) put("magnetUrl", magnetUrl)
        if (seeders != null) put("seeders", seeders)
        if (peers != null) put("peers", peers)
        if (liveSeeders != null) put("liveSeeders", liveSeeders)
        if (livePeers != null) put("livePeers", livePeers)
        put("bytes", 123456789L)
        put("date", "2026-12-26T00:00:00Z")
    }

    @Test
    fun knabenRealFixture_cachedOriginProviderAndLivePeers() {
        val item = KnabenParser.parseHit(fixtureObject(), 0)!!
        assertEquals("Dune Part Two (2024) [1080p] [WEBRip] 88", item.title)
        assertEquals("knaben", item.source)
        assertEquals("tpb", item.provider)
        assertEquals(listOf("tpb"), item.providers)
        assertEquals(3020, item.seeders)
        assertEquals(1273, item.leechers)
        assertEquals("电影", item.type)
        assertEquals("knaben:$hash", item.id)
        assertEquals(123456789L, item.size)
        assertEquals("2026-12-26T00:00:00Z", item.createdAt)
        assertEquals(hash, item.infoHash)
        assertEquals("https://knaben.example/details/1", item.href)
        // 真实 fixture 无 magnetUrl → 用 hash + 标题兜底。
        assertEquals(
            HashAndFormat.magnetOf(hash, "Dune Part Two (2024) [1080p] [WEBRip] 88"),
            item.magnet,
        )
    }

    @Test
    fun knabenProvider_cachedOriginWins_originFallback_blankFallsBackToKnaben() {
        // cachedOrigin 优先于 origin（真实 API 无 origin，但两者都在时也以 cachedOrigin 为准）。
        assertEquals("tpb", KnabenParser.parseHit(hit(origin = "1337x"), 0)!!.provider)
        // cachedOrigin 缺失/空 → 回退非空 origin；归一化与插件一致。
        assertEquals("yts", KnabenParser.parseHit(hit(cachedOrigin = null, origin = "YTS"), 0)!!.provider)
        assertEquals("1337x", KnabenParser.parseHit(hit(cachedOrigin = "", origin = "1337x"), 0)!!.provider)
        // 都没有 → 与插件 normalizeKnabenProvider 一致：provider/providers 回退 knaben（不再为空）。
        val noOrigin = KnabenParser.parseHit(hit(cachedOrigin = null, origin = null), 0)!!
        assertEquals("knaben", noOrigin.provider)
        assertEquals(listOf("knaben"), noOrigin.providers)
        // 空字符串的 origin 同样视为缺失。
        val blankOrigin = KnabenParser.parseHit(hit(cachedOrigin = null, origin = "   "), 0)!!
        assertEquals("knaben", blankOrigin.provider)
        assertEquals(listOf("knaben"), blankOrigin.providers)
    }

    @Test
    fun knabenProviderNormalization_matchesPluginMapping() {
        assertEquals("tpb", KnabenParser.normalizeProvider("The Pirate Bay (proxy)"))
        assertEquals("tpb", KnabenParser.normalizeProvider("TPB"))
        assertEquals("yts", KnabenParser.normalizeProvider("YTS"))
        assertEquals("1337x", KnabenParser.normalizeProvider("1337x"))
        assertEquals("nyaa", KnabenParser.normalizeProvider("Nyaa"))
        assertEquals("rutracker", KnabenParser.normalizeProvider("rutracker"))
        assertEquals("eztv", KnabenParser.normalizeProvider("eztv"))
        assertEquals("rarbg", KnabenParser.normalizeProvider("RARBG"))
        // 空白/缺失或清洗后为空 → 与插件一致回退 knaben。
        assertEquals("knaben", KnabenParser.normalizeProvider(null))
        assertEquals("knaben", KnabenParser.normalizeProvider(""))
        assertEquals("knaben", KnabenParser.normalizeProvider("   "))
        assertEquals("knaben", KnabenParser.normalizeProvider("###"))
    }

    @Test
    fun knabenLivePeers_missingOrJsonNullFallsBackToLegacyFields() {
        // 字段缺失 → 回退旧值。
        val missing = KnabenParser.parseHit(hit(liveSeeders = null, livePeers = null), 0)!!
        assertEquals(2985, missing.seeders)
        assertEquals(1425, missing.leechers)
        // 显式 JSON null → 与插件 `??` / 桌面 `is None` 一致，回退旧值。
        val jsonNull = KnabenParser.parseHit(
            hit(liveSeeders = JsonNull, livePeers = JsonNull),
            0,
        )!!
        assertEquals(2985, jsonNull.seeders)
        assertEquals(1425, jsonNull.leechers)
        // 只有一个 live 字段缺失时各自独立回退。
        val mixed = KnabenParser.parseHit(hit(liveSeeders = null, livePeers = JsonPrimitive(1273)), 0)!!
        assertEquals(2985, mixed.seeders)
        assertEquals(1273, mixed.leechers)
    }

    @Test
    fun knabenLivePeers_zeroIsPreservedNotTreatedAsMissing() {
        val item = KnabenParser.parseHit(
            hit(liveSeeders = JsonPrimitive(0), livePeers = JsonPrimitive(0)),
            0,
        )!!
        assertEquals(0, item.seeders)
        assertEquals(0, item.leechers)
        // 字符串形式的合法 live 值同样优先并被解析。
        val stringLive = KnabenParser.parseHit(
            hit(liveSeeders = JsonPrimitive("3020"), livePeers = JsonPrimitive(" 1273 ")),
            0,
        )!!
        assertEquals(3020, stringLive.seeders)
        assertEquals(1273, stringLive.leechers)
    }

    @Test
    fun knabenLivePeers_invalidLiveValueBecomesNullWithoutFallingBack() {
        // live 存在但溢出/负数/浮点：按 Android parsePeerJson 清洗为 null，绝不被旧值覆盖
        // （与插件 peerInt(r.liveSeeders ?? r.seeders) / 桌面 liveSeeders 优先后 _int_or_none 一致）。
        val overflow = KnabenParser.parseHit(
            hit(liveSeeders = JsonPrimitive(4294967327L), livePeers = JsonPrimitive(-1)),
            0,
        )!!
        assertNull(overflow.seeders)
        assertNull(overflow.leechers)
        val overMax = KnabenParser.parseHit(
            hit(liveSeeders = JsonPrimitive(10_000_001), livePeers = JsonPrimitive(12.5)),
            0,
        )!!
        assertNull(overMax.seeders)
        assertNull(overMax.leechers)
        val nonNumeric = KnabenParser.parseHit(
            hit(liveSeeders = JsonPrimitive("abc"), livePeers = JsonPrimitive(true)),
            0,
        )!!
        assertNull(nonNumeric.seeders)
        assertNull(nonNumeric.leechers)
    }

    // ------------------------------------------------------------------
    // 4. Knaben 标题 HTML 实体解码（单遍、不破坏正常 &、不二次解码）
    // ------------------------------------------------------------------
    @Test
    fun htmlEntities_singlePassDecode() {
        assertEquals("R&H", HashAndFormat.decodeHtmlEntities("R&amp;H"))
        assertEquals("R&H", HashAndFormat.decodeHtmlEntities("R&H"))
        assertEquals("A & B", HashAndFormat.decodeHtmlEntities("A &amp; B"))
        assertEquals("<tag>", HashAndFormat.decodeHtmlEntities("&lt;tag&gt;"))
        assertEquals("\"q\" 'a'", HashAndFormat.decodeHtmlEntities("&quot;q&quot; &apos;a&apos;"))
        assertEquals("a b", HashAndFormat.decodeHtmlEntities("a&nbsp;b"))
        assertEquals("OST", HashAndFormat.decodeHtmlEntities("&#79;ST"))
        assertEquals("&", HashAndFormat.decodeHtmlEntities("&#x26;"))
        // 只解一层：&amp;lt; → &lt;（不是 <），避免二次解码。
        assertEquals("&lt;", HashAndFormat.decodeHtmlEntities("&amp;lt;"))
        assertEquals("&amp;", HashAndFormat.decodeHtmlEntities("&amp;amp;"))
        // 未知实体 / 越界数字实体原样保留。
        assertEquals("&copy;", HashAndFormat.decodeHtmlEntities("&copy;"))
        assertEquals("&#x110000;", HashAndFormat.decodeHtmlEntities("&#x110000;"))
    }

    @Test
    fun knabenTitle_decodedOnce_forTitleTypeAndMagnetDn() {
        // title：R&amp;H → R&H，不得残留实体或变成 R&H&H 之类。
        val decodedTitle = "Dune Part Two (2024) [1080p] [WEBRip] -R&amp;H"
        val item = KnabenParser.parseHit(
            hit(title = decodedTitle, category = "Movies / HD", magnetUrl = null),
            0,
        )!!
        assertEquals("Dune Part Two (2024) [1080p] [WEBRip] -R&H", item.title)
        assertFalse(item.title.contains("&amp;"))
        // magnet 的 dn 兜底使用解码后的标题（R&H → R%26H，而不是 R%26amp%3BH）。
        val expectedMagnet = HashAndFormat.magnetOf(hash, "Dune Part Two (2024) [1080p] [WEBRip] -R&H")!!
        assertEquals(expectedMagnet, item.magnet)
        assertTrue(item.magnet!!.contains("R%26H"))
        assertFalse(item.magnet!!.contains("amp%3B", ignoreCase = true))
        // 已有 magnetUrl 时保持 upstream 值，不被重写。
        val upstreamMagnet = "magnet:?xt=urn:btih:$hash&dn=Upstream"
        val withMagnet = KnabenParser.parseHit(
            hit(title = decodedTitle, magnetUrl = upstreamMagnet),
            0,
        )!!
        assertEquals(upstreamMagnet, withMagnet.magnet)
        // 正常 & 不受影响。
        val plain = KnabenParser.parseHit(hit(title = "R&H 1080p", magnetUrl = null), 0)!!
        assertEquals("R&H 1080p", plain.title)
        assertEquals(HashAndFormat.magnetOf(hash, "R&H 1080p"), plain.magnet)
        // 单遍解码：&amp;amp; 只解一层为 &amp;，不会二次解成 &。
        val nested = KnabenParser.parseHit(hit(title = "A &amp;amp; B 1080p"), 0)!!
        assertEquals("A &amp; B 1080p", nested.title)
    }

    @Test
    fun knabenType_usesDecodedTitle() {
        // "&#79;ST" 解码为 "OST" 后才命中明确音乐主题；未解码时该标题只是带视频规格的电影。
        val rawTitle = "Some Movie &#79;ST 2024 1080p"
        assertEquals("电影", HashAndFormat.guessTypeFromTitle(rawTitle))
        val item = KnabenParser.parseHit(hit(title = rawTitle, category = ""), 0)!!
        assertEquals("Some Movie OST 2024 1080p", item.title)
        assertEquals("音乐", item.type)
    }

    // ------------------------------------------------------------------
    // 5. 源码接线契约（防回退）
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
            ?: repo.indexOf("private suspend fun $name(")
        require(start >= 0) { "找不到 BtRepository.$name" }
        val end = repo.indexOf(nextMarker, start)
        require(end > start) { "找不到 BtRepository.$name 的下一分段 $nextMarker" }
        return repo.substring(start, end)
    }

    @Test
    fun repositoryWiring_knabenUsesParser_andTokyoToshoUsesAnimeFallback() {
        val knaben = repoFunction("searchKnaben", "// --- 6.")
        assertTrue("searchKnaben 必须委托 KnabenParser.parseHit", knaben.contains("KnabenParser.parseHit(obj, idx)"))
        assertFalse("searchKnaben 不得再直读 origin（provider 恒空）", knaben.contains("obj.str(\"origin\")"))
        assertFalse("searchKnaben 不得再直读旧 seeders 字段", knaben.contains("obj.peerVal(\"seeders\")"))
        assertFalse("searchKnaben 不得再直读旧 peers 字段", knaben.contains("obj.peerVal(\"peers\")"))
        assertFalse("searchKnaben 不得再未解码直用 title", knaben.contains("val title = obj.str(\"title\")"))

        val tokyo = repoFunction("searchTokyoTosho", "// --- 17.")
        assertTrue(
            "TokyoTosho 必须按来源类别映射（Raws→RAW、Anime→动画），与插件/桌面一致",
            tokyo.contains("type = normalizeCategory(cat, title)"),
        )
        assertFalse(
            "TokyoTosho 不得走纯动画标题兜底 animeSourceType(cat, title)",
            tokyo.contains("HashAndFormat.animeSourceType(cat, title)"),
        )
    }

    @Test
    fun parserSource_hasNullishLiveSemantics_andNoAndroidHtmlDependency() {
        val parser = mainSource("KnabenParser.kt")
        assertTrue(parser.contains("obj.str(\"cachedOrigin\") ?: obj.str(\"origin\")"))
        assertTrue(parser.contains("HashAndFormat.decodeHtmlEntities(rawTitle)"))
        assertTrue(parser.contains("liveOrFallback(obj, \"liveSeeders\", \"seeders\")"))
        assertTrue(parser.contains("liveOrFallback(obj, \"livePeers\", \"peers\")"))
        assertFalse("不得依赖 Android Html", parser.contains("android.text.Html"))
        val format = mainSource("HashAndFormat.kt")
        assertTrue(format.contains("RE_TYPE_MUSIC_EXPLICIT"))
        assertTrue(format.contains("RE_TYPE_MUSIC_FORMAT"))
        assertTrue(format.contains("!RE_TYPE_VIDEO_SPEC.containsMatchIn(t)"))
        assertTrue(format.contains("\"raws\" in toks"))
        assertTrue(format.contains("fun decodeHtmlEntities(text: String)"))
        // 单遍实体解码：不含旧的链式 replace。
        assertFalse(format.contains(".replace(\"&amp;\", \"&\")"))
    }
}
