package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.SolidTorrentsParser
import com.qiukkkk.btsearch.model.FileType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 22：SolidTorrents API 类别映射修复。
 *
 * 真实 API 证据（2026-12-27 Node fetch `https://solidtorrents.eu/api/v1/search?q=...&category=all&sort=seeders`）：
 *  - category 1=General/Other、2=Movies、3=TV、4=Anime、5=Software、6=Games、
 *    7=Music、9=Books/Documents、10=Adult/XXX；8 未确认。
 *  - 旧 Android 实现错把 1→Video、2→Audio、3→Document、4→Image、5→Application、6→Archive，
 *    导致真实 Dune（category=2）经 raw "Audio" 被归为音乐。
 *
 * 统一映射（与插件/桌面一致）：
 *  - format：2/3/4→Video；5/6→Application；7→Audio；9→Document；1/8/10/未知→null；
 *    仅 category 为非数字字符串时用原字符串回退（交给 normalizeCategory）。
 *  - type：4→动画；7→音乐；6→游戏；2→强动画标题则动画否则电影；3→强动画标题则动画否则剧集；
 *    5（Software/Apps）→固定「其他」，不调用标题启发式（阶段 23：避免 Windows ISO / PC Game 等
 *    软件标题被误分到电影 / 游戏；format 仍为 Application）；
 *    1/8/9/10/缺失/其他→guessTypeFromTitle（成人 10 不强制应用；1 General 里的 Ubuntu ISO 也归「其他」）。
 *
 * 阶段 23 真实 API 证据（2026-12-27 `GET https://solidtorrents.eu/api/v1/search?q=ubuntu%20iso&category=all&sort=seeders`）：
 * 20 条中前 13 条 category=5（第一条 ubuntu-24.04.2-desktop-amd64.iso，6,343,219,200 字节 ≈ 5.9 GB），
 * 后 7 条 category=1（第一条 ubuntu-24.04.4-desktop-amd64.iso）；两类 Ubuntu ISO 均应为 type=其他，
 * 文件类型筛选均为 Application（5 的 format=Application；1 的 format=null，由 detectFileType 按标题兜底）。
 */
class SolidTorrentsPhase22Test {

    // ------------------------------------------------------------------
    // 1. HashAndFormat 纯映射：真实类别矩阵
    // ------------------------------------------------------------------
    @Test
    fun solidFormatFromCategory_realApiTable() {
        // 2 Movies / 3 TV / 4 Anime → Video
        assertEquals("Video", HashAndFormat.solidFormatFromCategory(2))
        assertEquals("Video", HashAndFormat.solidFormatFromCategory(3))
        assertEquals("Video", HashAndFormat.solidFormatFromCategory(4))
        // 5 Software / 6 Games → Application
        assertEquals("Application", HashAndFormat.solidFormatFromCategory(5))
        assertEquals("Application", HashAndFormat.solidFormatFromCategory(6))
        // 7 Music → Audio
        assertEquals("Audio", HashAndFormat.solidFormatFromCategory(7))
        // 9 Books/Documents → Document
        assertEquals("Document", HashAndFormat.solidFormatFromCategory(9))
        // 1 General/Other、8 未确认、10 Adult、以及缺失/未知 → null
        assertNull("1=General 不得再标 Video", HashAndFormat.solidFormatFromCategory(1))
        assertNull("8 未确认不得猜测", HashAndFormat.solidFormatFromCategory(8))
        assertNull("10=Adult 不得标 Application/Image/Archive", HashAndFormat.solidFormatFromCategory(10))
        assertNull(HashAndFormat.solidFormatFromCategory(null))
        assertNull(HashAndFormat.solidFormatFromCategory(0))
        assertNull(HashAndFormat.solidFormatFromCategory(11))
        assertNull(HashAndFormat.solidFormatFromCategory(-1))
        // 旧错表逐项不得回归
        assertNotEquals("旧错表 2→Audio", "Audio", HashAndFormat.solidFormatFromCategory(2))
        assertNotEquals("旧错表 3→Document", "Document", HashAndFormat.solidFormatFromCategory(3))
        assertNotEquals("旧错表 4→Image", "Image", HashAndFormat.solidFormatFromCategory(4))
        assertNotEquals("旧错表 6→Archive", "Archive", HashAndFormat.solidFormatFromCategory(6))
    }

    @Test
    fun solidTypeFromCategory_realCategoryMatrix() {
        // 2 Movies：真实 Dune → 电影（不能是音乐）
        val dune = "Dune Part Two (2024) [1080p] [WEBRip] [YTS.MX]"
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(2, dune))
        assertNotEquals("音乐", HashAndFormat.solidTypeFromCategory(2, dune))

        // 3 TV：The Last of Us S02E07 → 剧集
        assertEquals("剧集", HashAndFormat.solidTypeFromCategory(3, "The Last of Us S02E07 1080p"))

        // 4 Anime：Frieren 1080p（无需发布组标记）→ 动画
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(4, "Frieren 1080p"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(4, "Some Random Title"))

        // 5 Software：format Application，内容类型固定「其他」——不调用标题启发式（阶段 23）
        assertEquals("Application", HashAndFormat.solidFormatFromCategory(5))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "ubuntu-24.04.2-desktop-amd64.iso"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "Windows 11 ISO"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "Some App APK 2024"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "PC Game 2024"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "Cyberpunk 2077 PC Game 2024 1080p"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "Some.Movie.2024.1080p.BluRay.ISO"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(5, "Some Random Title"))
        assertNotEquals("游戏", HashAndFormat.solidTypeFromCategory(5, "ubuntu-24.04.2-desktop-amd64.iso"))
        assertNotEquals("游戏", HashAndFormat.solidTypeFromCategory(5, "PC Game 2024"))
        assertNotEquals("电影", HashAndFormat.solidTypeFromCategory(5, "Some.Movie.2024.1080p.BluRay.ISO"))

        // 6 Games：→ 游戏，format Application
        assertEquals("游戏", HashAndFormat.solidTypeFromCategory(6, "Some Game FitGirl Repack"))
        assertEquals("Application", HashAndFormat.solidFormatFromCategory(6))

        // 7 Music：mp3 album → 音乐，format Audio
        assertEquals("音乐", HashAndFormat.solidTypeFromCategory(7, "Some Album mp3"))
        assertEquals("Audio", HashAndFormat.solidFormatFromCategory(7))

        // 9 Books/Documents：pdf → format Document，内容类型按标题回退
        assertEquals("Document", HashAndFormat.solidFormatFromCategory(9))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(9, "Python Guide 2026.pdf"))

        // 1 General/Other：format null，类型按标题推断
        assertNull(HashAndFormat.solidFormatFromCategory(1))
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(1, "Dune Part Two 2024 2160p 10bit HDR BluRay"))
        assertEquals("音乐", HashAndFormat.solidTypeFromCategory(1, "Some Music Album FLAC"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(1, "Some Random Title"))
        // 阶段 23：1 General 保持标题回退 —— Ubuntu ISO 归「其他」（.iso 不是视频证据）；
        // 带年份 + 画质/片源规格的 .iso 电影仍判电影。
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(1, "ubuntu-24.04.2-desktop-amd64.iso"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(1, "ubuntu-24.04.4-desktop-amd64.iso"))
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(1, "Some.Movie.2024.1080p.BluRay.ISO"))

        // 10 Adult/XXX：format null，不得强制 Application（内容类型按标题）
        assertNull(HashAndFormat.solidFormatFromCategory(10))
        assertNotEquals("Application", HashAndFormat.solidTypeFromCategory(10, "Some Adult APK 2024"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(10, "Some Adult APK 2024"))
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(10, "Some Adult Movie 2024 1080p"))

        // 8 未确认 / 缺失 / 未知：format null，类型按标题推断
        assertNull(HashAndFormat.solidFormatFromCategory(8))
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(8, "Dune Part Two 2024 1080p"))
        assertNull(HashAndFormat.solidFormatFromCategory(null))
        assertEquals("音乐", HashAndFormat.solidTypeFromCategory(null, "Some Music Album FLAC"))
        assertEquals("其他", HashAndFormat.solidTypeFromCategory(null, "Some Random Title"))
        assertNull(HashAndFormat.solidFormatFromCategory(99))
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(99, "Dune Part Two 2024 1080p"))
    }

    @Test
    fun solidTypeFromCategory_movieAndTv_preferStrongAnimeTitle() {
        // 2 → 强动画标题（发布组 / 中文 / album 等动画强特征）优先动画，否则电影
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(2, "[SubsPlease] Frieren S02E07 1080p"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(2, "Frieren S02 1080p AniLibria"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(2, "Frieren S02 1080p StudioBand"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(2, "某动画 剧场版 2024 1080p"))
        assertEquals("电影", HashAndFormat.solidTypeFromCategory(2, "Dune Part Two 2024 1080p"))

        // 3 → 强动画标题（AniBaza / AniDUB / StudioBand / Erai-raws）优先动画，否则剧集
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(3, "[Erai-raws] Frieren S02E07 1080p"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(3, "Frieren S02 1080p AniBaza"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(3, "Frieren S02 1080p AniDUB"))
        assertEquals("动画", HashAndFormat.solidTypeFromCategory(3, "Frieren S02 1080p StudioBand"))
        assertEquals("剧集", HashAndFormat.solidTypeFromCategory(3, "The Last of Us S02E07 1080p"))
        assertEquals("剧集", HashAndFormat.solidTypeFromCategory(3, "The Last of Us S02E07"))
        // 无季/集标记的普通标题在 TV 类别下仍按剧集（来源明确类别优先）
        assertEquals("剧集", HashAndFormat.solidTypeFromCategory(3, "Some Random Title"))
    }

    // ------------------------------------------------------------------
    // 1b. 阶段 23：标题启发式的 .iso 规则（裸 .iso 不是视频证据）
    // ------------------------------------------------------------------
    @Test
    fun guessTypeFromTitle_isoNeedsVideoEvidence() {
        // 安装盘 / 通用光盘镜像：裸 .iso 不足以判视频，保持「其他」
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("ubuntu-24.04.2-desktop-amd64.iso"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Ubuntu 24.04.2 desktop amd64.iso"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("ubuntu-24.04.4-desktop-amd64.iso"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Windows 11 ISO"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Software 2024.ISO"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Dune.Part.Two.2024.ISO"))
        // 保留既有视频画质/片源规则：年份 + 规格（或电影词）仍在 .iso 上判电影
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Movie.2024.1080p.BluRay.ISO"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune.Part.Two.2024.1080p.BluRay.ISO"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune.Part.Two.2024.2160p.WEB-DL.ISO"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Movie.2024.1080p.BluRay"))
        // 相关既有规则不受影响：普通视频 / 剧集 / 游戏 / 非视频后缀
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune Part Two 2024 2160p 10bit HDR BluRay"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("The Last of Us S02E07 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[SubsPlease] Frieren S02E07 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("PC Game 2024"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Python Guide 2026.pdf"))
    }

    // ------------------------------------------------------------------
    // 2. 真实 API 返回的 4 条 SolidTorrents Dune JSON（category=2）
    //    2026-12-27 抓取：GET https://solidtorrents.eu/api/v1/search?q=Dune%202024&category=all&sort=seeders
    //    仅保留原始 results 前 4 条原样 JSON 与响应外层字段（未改动字段值）。
    // ------------------------------------------------------------------
    private val DUNE_REAL_RESULTS = """[
{"id":"66108c767a868426cec15eed","infohash":"2770FE270845674966E184BE60ED1BE0FE494F3A","title":"Dune Part Two (2024) [1080p] [WEBRip] [YTS.MX]","size":2968337547,"category":2,"subCategory":4,"genres":[],"seeders":3344,"leechers":1583,"downloads":0,"verified":false,"createdAt":null,"updatedAt":"2026-11-11T16:46:21.873Z"},
{"id":"6610d5497a868426cec35b04","infohash":"B1CAF2A9C5CABC705B056C06DC5365F1EAF4C098","title":"Dune.Part.Two.2024.1080p.WEBRip.1600MB.DD5.1.x264-GalaxyRG[TGx]","size":1723333133,"category":2,"subCategory":4,"genres":[],"seeders":1111,"leechers":429,"downloads":0,"verified":false,"createdAt":null,"updatedAt":"2026-11-07T01:45:47.617Z"},
{"id":"661f84727a868426ce3472a5","infohash":"E90FC3200ABC11B633C6A15C881011D3A17675A6","title":"Dune Part Two (2024) [2160p] [4K] [WEB] [5.1] [YTS.MX]","size":7946181054,"category":2,"subCategory":2,"genres":[],"seeders":910,"leechers":272,"downloads":0,"verified":true,"createdAt":null,"updatedAt":"2026-12-27T00:14:05.917Z"},
{"id":"661f10047a868426ce31feb1","infohash":"CC9CB67CCF03BD52A749B40616008F23ACE988C7","title":"[ Torrent911.pm ] Dune.Part.Two.2024.Truefrench.HDRIP.mp4","size":1144417285,"category":2,"subCategory":4,"genres":[],"seeders":637,"leechers":451,"downloads":0,"verified":false,"createdAt":null,"updatedAt":"2026-11-08T23:45:07.060Z"}
]"""

    private val DUNE_REAL_RESPONSE =
        """{"success":true,"query":"Dune 2024","results":$DUNE_REAL_RESULTS,"pagination":{"page":1,"perPage":20,"total":1077,"totalPages":54,"hasNext":true,"hasPrev":false},"took":4}"""

    @Test
    fun parseRealDuneResponse_fourMoviesNotMusic() {
        val items = SolidTorrentsParser.parse(DUNE_REAL_RESPONSE)
        assertEquals("真实 4 条 Dune(category=2) 应全部解析", 4, items.size)
        assertEquals(listOf("电影", "电影", "电影", "电影"), items.map { it.type })
        assertEquals(listOf("Video", "Video", "Video", "Video"), items.map { it.format })
        assertFalse("Dune 不得再被标成音乐", items.any { it.type == "音乐" })
        assertFalse("category=2 不得再映射 raw Audio", items.any { it.format == "Audio" })

        val first = items[0]
        assertEquals("solidtorrents:66108c767a868426cec15eed", first.id)
        assertEquals("solidtorrents", first.source)
        assertEquals(listOf("solidtorrents"), first.sources)
        assertEquals("Dune Part Two (2024) [1080p] [WEBRip] [YTS.MX]", first.title)
        assertEquals("2770fe270845674966e184be60ed1be0fe494f3a", first.infoHash)
        assertEquals(2968337547L, first.size)
        assertEquals(3344, first.seeders)
        assertEquals(1583, first.leechers)
        // createdAt 为 null → 回退 updatedAt（阶段 22 保持原取值路径）
        assertEquals("2026-11-11T16:46:21.873Z", first.createdAt)
        assertTrue(
            "magnet 由规范化 hash 生成",
            first.magnet!!.startsWith("magnet:?xt=urn:btih:2770fe270845674966e184be60ed1be0fe494f3a"),
        )

        // 第 2–4 条的 id / infohash / title 也逐一核对（真实响应原样）
        assertEquals("solidtorrents:6610d5497a868426cec35b04", items[1].id)
        assertEquals("b1caf2a9c5cabc705b056c06dc5365f1eaf4c098", items[1].infoHash)
        assertEquals(
            "Dune.Part.Two.2024.1080p.WEBRip.1600MB.DD5.1.x264-GalaxyRG[TGx]",
            items[1].title,
        )
        assertEquals("solidtorrents:661f84727a868426ce3472a5", items[2].id)
        assertEquals("e90fc3200abc11b633c6a15c881011d3a17675a6", items[2].infoHash)
        assertEquals("solidtorrents:661f10047a868426ce31feb1", items[3].id)
        assertEquals("cc9cb67ccf03bd52a749b40616008f23ace988c7", items[3].infoHash)
        assertEquals("[ Torrent911.pm ] Dune.Part.Two.2024.Truefrench.HDRIP.mp4", items[3].title)
    }

    // ------------------------------------------------------------------
    // 2b. 阶段 23：真实 API `ubuntu iso` 响应（category=5 第一条 + category=1 第一条原样 JSON）
    //     2026-12-27 抓取：GET https://solidtorrents.eu/api/v1/search?q=ubuntu%20iso&category=all&sort=seeders
    //     完整 20 条响应：bt-local-build-phase23/android/fixtures/solid-ubuntu-iso-api.json
    //     前 13 条 category=5（Software），后 7 条 category=1（General）。
    // ------------------------------------------------------------------
    private val UBUNTU_ISO_REAL_RESULTS = """[
{"id":"68131baea48761f7a5a37bd9","infohash":"611F70899D4E1D6A9C39CFC925F103DFEF630328","title":"ubuntu-24.04.2-desktop-amd64.iso","size":6343219200,"category":5,"subCategory":4,"genres":[],"seeders":165,"leechers":311,"downloads":0,"verified":false,"createdAt":null,"updatedAt":"2026-11-12T09:04:09.453Z"},
{"id":"69dca61d02685fd7b8016ca8","infohash":"01C137287D6F0ED05A56742DAE794F632C79FF3D","title":"ubuntu-24.04.4-desktop-amd64.iso","size":6655619072,"category":1,"subCategory":7,"genres":[],"seeders":63,"leechers":6,"downloads":0,"verified":false,"createdAt":"2026-04-13T08:15:25.799Z","updatedAt":"2026-11-12T09:01:19.590Z"}
]"""

    private val UBUNTU_ISO_REAL_RESPONSE =
        """{"success":true,"query":"ubuntu iso","results":$UBUNTU_ISO_REAL_RESULTS,"pagination":{"page":1,"perPage":20,"total":1987,"totalPages":100,"hasNext":true,"hasPrev":false},"took":4}"""

    @Test
    fun parseRealUbuntuIsoResponse_softwareAndGeneralAreOtherWithApplicationFormat() {
        val items = SolidTorrentsParser.parse(UBUNTU_ISO_REAL_RESPONSE)
        assertEquals("真实 2 条 Ubuntu ISO fixture 应全部解析", 2, items.size)
        // category=5（第一条，Software）与 category=1（第一条，General）→ 内容类型均为「其他」。
        // format：5→Application（解析器直接给出）；1→null（映射保持 1 General 不硬标），
        // 但文件类型筛选经 detectFileType 按标题软件/ISO 特征兜底仍为 Application。
        assertEquals(listOf("其他", "其他"), items.map { it.type })
        assertEquals("Application", items[0].format)
        assertNull("1 General 的 format 仍为 null（阶段 22 映射不变）", items[1].format)
        assertEquals(FileType.APP, HashAndFormat.detectFileType(items[0]))
        assertEquals(FileType.APP, HashAndFormat.detectFileType(items[1]))
        assertFalse("Ubuntu ISO 不得被判成电影", items.any { it.type == "电影" })
        assertFalse("Ubuntu ISO 不得被判成游戏", items.any { it.type == "游戏" })

        val software = items[0]
        assertEquals("solidtorrents:68131baea48761f7a5a37bd9", software.id)
        assertEquals("ubuntu-24.04.2-desktop-amd64.iso", software.title)
        assertEquals("611f70899d4e1d6a9c39cfc925f103dfef630328", software.infoHash)
        assertEquals(6343219200L, software.size)
        assertEquals(165, software.seeders)
        assertEquals(311, software.leechers)
        assertEquals("solidtorrents", software.source)
        assertEquals(listOf("solidtorrents"), software.sources)
        // createdAt 为 null → 回退 updatedAt（阶段 22 保持原取值路径）
        assertEquals("2026-11-12T09:04:09.453Z", software.createdAt)
        assertTrue(
            "magnet 由规范化 hash 生成",
            software.magnet!!.startsWith("magnet:?xt=urn:btih:611f70899d4e1d6a9c39cfc925f103dfef630328"),
        )

        val general = items[1]
        assertEquals("solidtorrents:69dca61d02685fd7b8016ca8", general.id)
        assertEquals("ubuntu-24.04.4-desktop-amd64.iso", general.title)
        assertEquals("01c137287d6f0ed05a56742dae794f632c79ff3d", general.infoHash)
        assertEquals(6655619072L, general.size)
        assertEquals(63, general.seeders)
        assertEquals(6, general.leechers)
        assertEquals("2026-04-13T08:15:25.799Z", general.createdAt)
    }

    // ------------------------------------------------------------------
    // 3. 纯解析器：category JSON 形态稳健性 + 字段/回退
    // ------------------------------------------------------------------
    private fun jsonQuote(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** 生成单条 SolidTorrents 结果；categoryField 为空字符串 = 字段缺失。 */
    private fun single(categoryField: String, title: String): String {
        val cat = if (categoryField.isEmpty()) "" else ",\"category\":$categoryField"
        return """{"success":true,"results":[{"id":"66108c767a868426cec15eed","infohash":"0123456789ABCDEF0123456789ABCDEF01234567","title":${jsonQuote(title)},"size":2968337547,"seeders":3344,"leechers":1583$cat}]}"""
    }

    private fun one(categoryField: String, title: String) =
        SolidTorrentsParser.parse(single(categoryField, title)).single()

    @Test
    fun parser_categoryHandlesJsonNumberNumericStringNonNumericAndMissing() {
        val dune = "Dune Part Two (2024) [1080p] [WEBRip] [YTS.MX]"
        val tv = "The Last of Us S02E07 1080p"

        // JSON 数字 2 → 电影 / Video
        one("2", dune).let {
            assertEquals("电影", it.type)
            assertEquals("Video", it.format)
        }
        // 数字字符串 "2"（与 JSON 数字同样走数字映射，不当作普通 raw 回退）
        one("\"2\"", dune).let {
            assertEquals("电影", it.type)
            assertEquals("Video", it.format)
        }
        // 非数字字符串：format 保留原字符串，type 交给 normalizeCategory
        one("\"Movies\"", dune).let {
            assertEquals("电影", it.type)
            assertEquals("Movies", it.format)
        }
        one("\"Anime\"", dune).let {
            assertEquals("动画", it.type)
            assertEquals("Anime", it.format)
        }
        one("\"TV\"", tv).let {
            assertEquals("剧集", it.type)
            assertEquals("TV", it.format)
        }
        // 字段缺失 → format null，type 标题回退
        one("", dune).let {
            assertEquals("电影", it.type)
            assertNull(it.format)
        }
        // JSON null → 同缺失
        one("null", dune).let {
            assertEquals("电影", it.type)
            assertNull(it.format)
        }
        // 8 未确认 / 10 Adult → format null，标题推断；10 不强制 Application
        one("8", dune).let {
            assertEquals("电影", it.type)
            assertNull(it.format)
        }
        one("10", "Some Adult APK 2024").let {
            assertEquals("其他", it.type)
            assertNotEquals("Application", it.type)
            assertNull(it.format)
        }
        // 阶段 23：5 Software（JSON 数字 / 数字字符串）固定「其他」+ Application，
        // 即使标题本身会被 guessTypeFromTitle 判成游戏 / 电影 / 其他。
        for (field in listOf("5", "\"5\"")) {
            one(field, "Cyberpunk 2077 PC Game 2024 1080p").let {
                assertEquals("其他", it.type)
                assertEquals("Application", it.format)
            }
            one(field, "Some.Movie.2024.1080p.BluRay.ISO").let {
                assertEquals("其他", it.type)
                assertEquals("Application", it.format)
            }
            one(field, "ubuntu-24.04.2-desktop-amd64.iso").let {
                assertEquals("其他", it.type)
                assertEquals("Application", it.format)
            }
            one(field, "Windows 11 ISO").let {
                assertEquals("其他", it.type)
                assertEquals("Application", it.format)
            }
        }
        // 非整数数字 / 布尔：不是“非数字字符串”，也无 int 语义 → format null + 标题回退
        one("2.5", dune).let {
            assertEquals("电影", it.type)
            assertNull(it.format)
        }
        one("true", dune).let {
            assertEquals("电影", it.type)
            assertNull(it.format)
        }
    }

    @Test
    fun parser_preservesPeersSizeFallbacksAndSkipsInvalidRows() {
        val raw = """{"results":[
{"id":"a","infohash":"0123456789ABCDEF0123456789ABCDEF01234567","title":"Valid","size":"12345","category":3,"seeders":4294967327,"leechers":-1,"createdAt":"2026-01-02T03:04:05.000Z"},
{"id":"b","infohash":"0123456789ABCDEF0123456789ABCDEF01234568","title":"No category","size":0,"seeders":0,"leechers":0,"updatedAt":"2026-02-03T04:05:06.000Z"},
{"id":"c","infohash":"not-a-hash","title":"Bad hash"},
{"id":"d","title":"No hash"},
{"id":"e","infohash":"0123456789ABCDEF0123456789ABCDEF01234569"}
]}"""
        val items = SolidTorrentsParser.parse(raw)
        assertEquals("缺标题/坏 hash 的行跳过", 2, items.size)

        val a = items[0]
        assertEquals("solidtorrents:a", a.id)
        assertEquals("Valid", a.title)
        assertEquals(12345L, a.size)
        assertEquals("2026-01-02T03:04:05.000Z", a.createdAt)
        // 做种溢出值/负数经统一清洗 → null（未知），不再当作最高做种
        assertNull("4294967327 溢出 → null", a.seeders)
        assertNull("-1 负数 → null", a.leechers)
        // category=3 来源明确类别优先于普通标题
        assertEquals("剧集", a.type)
        assertEquals("Video", a.format)

        val b = items[1]
        assertEquals("solidtorrents:b", b.id)
        assertNull(b.format)
        assertEquals("其他", b.type)
        assertEquals(0, b.seeders)
        assertEquals(0, b.leechers)
        assertEquals(0L, b.size)
        assertEquals("2026-02-03T04:05:06.000Z", b.createdAt)
    }

    @Test
    fun parser_onlyValidEmptyResultsReturnEmpty() {
        assertTrue(SolidTorrentsParser.parse("""{"success":true,"results":[]}""").isEmpty())
        for (body in listOf("""{"success":false}""", """{"success":true,"results":{}}""", "[]")) {
            assertThrows(IllegalStateException::class.java) { SolidTorrentsParser.parse(body) }
        }
    }

    // ------------------------------------------------------------------
    // 4. 接线契约：BtRepository.searchSolidTorrents 必须走新解析器，旧错表不得回归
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

    private fun readSource(relative: String): String = sourceFile(relative).readText(Charsets.UTF_8)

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

    @Test
    fun repository_searchSolidTorrents_usesNewPureParserAndNoLegacyMap() {
        val repo = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt")
        val fn = extractFunction(repo, "private suspend fun searchSolidTorrents")
        assertTrue("必须委托 SolidTorrentsParser.parse(raw)", fn.contains("SolidTorrentsParser.parse(raw)"))
        assertTrue("相关性过滤保持不变", fn.contains("HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD)"))
        assertFalse("旧错误映射 2 -> Audio 不得回归", fn.contains("2 -> \"Audio\""))
        assertFalse("旧 category 整数读取不得回归", fn.contains("intVal(\"category\")"))
        assertFalse("旧 normalizeCategory(fmt, title) 路径不得回归", fn.contains("normalizeCategory(fmt.orEmpty(), title)"))

        val parser = readSource("app/src/main/java/com/qiukkkk/btsearch/data/SolidTorrentsParser.kt")
        assertTrue(parser.contains("HashAndFormat.solidFormatFromCategory"))
        assertTrue(parser.contains("HashAndFormat.solidTypeFromCategory"))
        assertTrue(parser.contains("HashAndFormat.guessTypeFromTitle"))
        assertTrue(parser.contains("HashAndFormat.normalizeCategory(raw, title)"))
    }
}
