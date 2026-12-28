package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.AnimeGardenParser
import com.qiukkkk.btsearch.data.DmhyParser
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.LimeParser
import com.qiukkkk.btsearch.data.MikanParser
import com.qiukkkk.btsearch.data.TorrentsCsvParser
import com.qiukkkk.btsearch.data.YtsParser
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 阶段 35 Android 审计（纯 Kotlin / JVM 可测），覆盖三端 canonical 规范
 * `bt-local-build-phase35/FILETYPE-SPEC.md` 与阶段 35 Android 修复项：
 * 1. fileType 判定：22 条黄金矩阵 + 末尾真实后缀证据 / iso 保护 / type 与 format 优先级 / Unicode 空白标题；
 * 2. 标题规范化 normalizeTitle（ASCII 空格、tab、换行、NBSP、U+1680、U+2000..U+200A、U+2028/2029、U+202F、U+205F、U+3000）；
 *    本地生成 magnet 的 dn 统一使用规范化标题，上游原始完整 magnet 原样保留；
 * 3. MikanParser / DmhyParser / LimeParser / TorrentsCsvParser：标题 + 本地生成 dn 规范化（真实 fixture / 合成样本）；
 * 4. YTS：date_uploaded_unix 优先（真实 Dune 2021 hash ed0da850… → 2021-10-17T14:42:34Z）、缺失回退、跨日、排序、publisher="YTS"；
 * 5. Anime Garden：fansub.name 优先 → publisher.name（真实 Frieren id 2468338 → 喵萌奶茶屋）、构造回退；
 * 6. EZTV publisher="EZTV"；BtRepository.searchSource 统一出口 title 规范化先于精准匹配过滤；
 * 7. 源码契约：Android 兼容 regex（无 UNICODE_CHARACTER_CLASS / (?U) / CANON_EQ）、纯 Kotlin parser 无 Android/okhttp 依赖。
 *
 * 真实 fixture 来自 `bt-local-build-phase34/live-audit/raw`（只读；缺失时相关 fixture 测试直接 return）。
 */
class Phase35AuditTest {

    // ------------------------------------------------------------------
    // 1. fileType 黄金矩阵（规范第 4 节全部 22 条）
    // ------------------------------------------------------------------
    @Test
    fun fileTypeGoldenMatrix_all22Cases() {
        // (title, type, format, expected)
        val cases = listOf(
            Quad("Frieren.S02.1080p.WEBRip.x265.AAC-AnimesForAll", "动画", null, FileType.VIDEO),
            Quad("A Lecole De Luniversel (2024) 720", "电影", null, FileType.VIDEO),
            Quad("[LTM] Toshiue no Onee-san. (Frieren [Sample].zip", "漫画", "Hentai (Manga)", FileType.DOC),
            Quad("4K Wallpaper.png", "电影", null, FileType.IMAGE),
            Quad("Song.aac", "其他", null, FileType.AUDIO),
            Quad("Album.FLAC", "其他", null, FileType.AUDIO),
            Quad("Movie.1080p.pdf", "电影", null, FileType.DOC),
            Quad("Clip.1080p.mkv", "其他", null, FileType.VIDEO),
            Quad("Some Thing", "其他", null, FileType.ALL),
            Quad("Complete Collection", "合集", null, FileType.VIDEO),
            Quad("Volume 1", "漫画", null, FileType.DOC),
            Quad("OST Collection", "音乐", null, FileType.AUDIO),
            Quad("Installer", "游戏", null, FileType.APP),
            Quad("Music 720p Group", "音乐", null, FileType.VIDEO),
            Quad("Some Thing", "电影", "Audio", FileType.AUDIO),
            Quad("Some Thing", "音乐", "Video", FileType.VIDEO),
            Quad("Ghost", "其他", null, FileType.ALL),
            Quad("Some Release.AAC-Group", "其他", null, FileType.ALL),
            Quad("Movie 720p.zip", "电影", null, FileType.ARCHIVE),
            Quad("Ubuntu 24.04.iso", "其他", null, FileType.APP),
            Quad("Dune 2024 2160p.iso", "电影", null, FileType.VIDEO),
            Quad("Comic Pack.cbz", "漫画", null, FileType.DOC),
        )
        assertEquals("黄金矩阵条数", 22, cases.size)
        for ((idx, c) in cases.withIndex()) {
            val item = BtItem(id = "#${idx + 1}", title = c.title, source = "test", type = c.type, format = c.format)
            assertEquals("#${idx + 1} `${c.title}` type=${c.type} format=${c.format}", c.expected, HashAndFormat.detectFileType(item))
        }
        // format 空串与 null 等价；type 带首尾空白按 trim 处理。
        assertEquals(
            FileType.VIDEO,
            HashAndFormat.detectFileType(BtItem(id = "t", title = "Frieren", source = "test", type = "  动画  ", format = "   ")),
        )
    }

    @Test
    fun fileTypeExtensionEvidence_mustBeRealTrailingSuffix() {
        fun ft(title: String, type: String = "其他", format: String? = null) =
            HashAndFormat.detectFileType(BtItem(id = "x", title = title, source = "test", type = type, format = format))

        // 中间点号不是扩展名证据：`.AAC-发布组` / `.opus-Group` 不得当音频后缀（aac/opus 不是关键词）；
        // `.x265-Group` 不是视频后缀，但 x265 仍是规范里的视频强关键词 → video。
        assertEquals(FileType.ALL, ft("Some Release.AAC-Group"))
        assertEquals(FileType.ALL, ft("Some Release.OPUS-Group"))
        assertEquals(FileType.VIDEO, ft("Some.Release.x265-Group"))
        // aac/opus 仅在末尾真实后缀时归 audio；mp3/flac 等既是末尾后缀也是关键词（token 命中仍有效）。
        assertEquals(FileType.AUDIO, ft("Song.aac"))
        assertEquals(FileType.AUDIO, ft("Song.AAC"))
        assertEquals(FileType.AUDIO, ft("Song.opus"))
        assertEquals(FileType.AUDIO, ft("Song.OPUS"))
        assertEquals(FileType.AUDIO, ft("Song.aac   "))
        // 末尾非视频后缀保护：即使标题带强视频特征或视频 type，也回退到后缀对应类型。
        assertEquals(FileType.IMAGE, ft("4K Wallpaper.png", type = "电影"))
        assertEquals(FileType.ARCHIVE, ft("Movie.1080p.zip", type = "电影"))
        assertEquals(FileType.DOC, ft("Movie.1080p.pdf", type = "电影"))
        assertEquals(FileType.ARCHIVE, ft("Show.mp4.zip")) // zip 是末尾真实后缀 → archive
        assertEquals(FileType.DOC, ft("Comic Pack.cbz", type = "漫画"))
        // 末尾强视频后缀。
        assertEquals(FileType.VIDEO, ft("Clip.1080p.mkv"))
        assertEquals(FileType.VIDEO, ft("Clip.MP4"))
        assertEquals(FileType.VIDEO, ft("Clip.m2ts"))
        assertEquals(FileType.VIDEO, ft("Clip.wmv")) // 仅回退视频后缀
        assertEquals(FileType.VIDEO, ft("Clip.webm", type = "其他"))
        // .iso 只阻止第 1 步直接判视频；媒体 type / 关键词仍可在回退步判 video。
        assertEquals(FileType.APP, ft("Ubuntu 24.04.iso"))
        assertEquals(FileType.VIDEO, ft("Dune 2024 2160p.iso", type = "电影"))
        assertEquals(FileType.VIDEO, ft("Some Movie 1080p WEB-DL.iso", type = "其他"))
        assertEquals(FileType.ALL, ft("Some Release.iso"))
        // type 触发（含 合集 = 视频类；音乐/漫画/游戏 在各自顺序位）。
        assertEquals(FileType.VIDEO, ft("Complete Collection", type = "合集"))
        assertEquals(FileType.VIDEO, ft("Some Thing", type = "电影"))
        assertEquals(FileType.VIDEO, ft("Some Thing", type = "剧集"))
        assertEquals(FileType.VIDEO, ft("Some Thing", type = "动画"))
        assertEquals(FileType.AUDIO, ft("Some Thing", type = "音乐"))
        assertEquals(FileType.DOC, ft("Some Thing", type = "漫画"))
        assertEquals(FileType.APP, ft("Some Thing", type = "游戏"))
        // 高优先级视频先于 image/audio/doc/archive/app 关键词：音乐 type + 720p → video；zip 后缀保护 → archive。
        assertEquals(FileType.VIDEO, ft("Music 720p Group", type = "音乐"))
        assertEquals(FileType.VIDEO, ft("Movie 720p Group", type = "其他"))
        assertEquals(FileType.ARCHIVE, ft("Movie 720p.zip", type = "电影"))
        // 中文关键词直接子串匹配（不加 ASCII 边界）：ASCII 字母/数字紧邻中文仍命中。
        assertEquals(FileType.VIDEO, ft("4K壁纸", type = "其他")) // 无后缀时 4k 强关键词先判 video
        assertEquals(FileType.IMAGE, ft("精选壁纸4", type = "其他"))
        assertEquals(FileType.IMAGE, ft("4K壁纸.png", type = "电影"))
        // 英文关键词 ASCII 边界：Ghost 不命中 ost、Erai-raws 不命中 raw、raws 不算 raw。
        assertEquals(FileType.ALL, ft("Ghost"))
        assertEquals(FileType.ALL, ft("Erai-raws"))
        assertEquals(FileType.IMAGE, ft("images"))
        assertEquals(FileType.ALL, ft("imaging"))
        assertEquals(FileType.DOC, ft("manga"))
        assertEquals(FileType.ALL, ft("mangaka"))
    }

    @Test
    fun fileTypeFormatPriority_orderAndFallback() {
        fun ft(title: String, type: String = "其他", format: String? = null) =
            HashAndFormat.detectFileType(BtItem(id = "x", title = title, source = "test", type = type, format = format))

        // format 普通子串、固定顺序：video → image → audio → archive → doc → app，命中即返回。
        assertEquals(FileType.VIDEO, ft("Some Thing", "音乐", "Video"))
        assertEquals(FileType.VIDEO, ft("Some Thing", "漫画", "  Movie  "))
        assertEquals(FileType.VIDEO, ft("Some Thing", "音乐", "Film"))
        assertEquals(FileType.VIDEO, ft("Some Thing", "音乐", "TV Series"))
        assertEquals(FileType.VIDEO, ft("Some Thing", "音乐", "Anime"))
        assertEquals(FileType.VIDEO, ft("Some Thing", "音乐", "Audio Video")) // video 顺序先于 audio
        assertEquals(FileType.VIDEO, ft("Some Thing", "音乐", "Application (Video)"))
        assertEquals(FileType.IMAGE, ft("Some Thing", "音乐", "Image"))
        assertEquals(FileType.IMAGE, ft("Some Thing", "音乐", "Pictures"))
        assertEquals(FileType.IMAGE, ft("Some Thing", "音乐", "Photo"))
        assertEquals(FileType.IMAGE, ft("Some Thing", "音乐", "Pic"))
        assertEquals(FileType.AUDIO, ft("Some Thing", "电影", "Audio"))
        assertEquals(FileType.AUDIO, ft("Some Thing", "电影", "Music"))
        assertEquals(FileType.AUDIO, ft("Some Thing", "电影", "Sound"))
        assertEquals(FileType.ARCHIVE, ft("Some Thing", "电影", "Archive file"))
        assertEquals(FileType.ARCHIVE, ft("Some Thing", "电影", "Compressed"))
        assertEquals(FileType.DOC, ft("Some Thing", "电影", "Books / EBooks"))
        assertEquals(FileType.DOC, ft("Some Thing", "电影", "Document"))
        assertEquals(FileType.DOC, ft("Some Thing", "电影", "eBook"))
        assertEquals(FileType.DOC, ft("Some Thing", "电影", "PDF"))
        assertEquals(FileType.DOC, ft("Some Thing", "电影", "Text"))
        assertEquals(FileType.APP, ft("Some Thing", "电影", "Application"))
        assertEquals(FileType.APP, ft("Some Thing", "电影", "Software"))
        assertEquals(FileType.APP, ft("Some Thing", "电影", "Games"))
        assertEquals(FileType.APP, ft("Some Thing", "电影", "Program"))
        // format 未命中 → 继续按 type/标题判断（不得被未知 format 阻断）。
        assertEquals(FileType.DOC, ft("Manga Pack", "漫画", "Hentai (Manga)"))
        assertEquals(FileType.ALL, ft("Some Thing", "其他", "Hentai (Manga)"))
        assertEquals(FileType.VIDEO, ft("Some Thing", "电影", "Hentai (Manga)"))
        assertEquals(FileType.ALL, ft("Some Thing", "其他", "Unknown"))
        // format 优先于末尾后缀/强视频关键词/视频 type（命中即返回，不再被标题/type 覆盖）。
        assertEquals(FileType.AUDIO, ft("Clip.1080p.mp4", "电影", "Audio"))
        assertEquals(FileType.IMAGE, ft("Movie 4K HEVC.mkv", "电影", "Image"))
    }

    // ------------------------------------------------------------------
    // 2. 标题规范化 + 本地生成 magnet dn
    // ------------------------------------------------------------------
    @Test
    fun normalizeTitle_collapsesUnicodeWhitespaceAndTrims() {
        val mikanRaw = "[ANi] Sousou no Frieren S02 /  葬送的芙莉莲 第二季 - 38 [1080P][Baha][WEB-DL][AAC AVC][CHT][MP4]"
        val mikanNorm = "[ANi] Sousou no Frieren S02 / 葬送的芙莉莲 第二季 - 38 [1080P][Baha][WEB-DL][AAC AVC][CHT][MP4]"
        assertEquals(mikanNorm, HashAndFormat.normalizeTitle("  " + mikanRaw + "\t "))
        assertFalse(HashAndFormat.normalizeTitle(mikanRaw).contains("  "))

        val limeRaw = "Dune  Prophecy (Soundtrack from the HBO® Original Series) – Volume 1 (2024) Mp3 320kbps [PMEDIA] ⭐️"
        val limeNorm = "Dune Prophecy (Soundtrack from the HBO® Original Series) – Volume 1 (2024) Mp3 320kbps [PMEDIA] ⭐️"
        assertEquals(limeNorm, HashAndFormat.normalizeTitle(limeRaw))
        assertEquals("emoji/符号原样保留", limeNorm, HashAndFormat.normalizeTitle(limeNorm))

        // 尾随空格去除（TorrentsCSV 真实样本）。
        assertEquals("Dune (2021) [1080p] [WEBRip]", HashAndFormat.normalizeTitle("Dune (2021) [1080p] [WEBRip] "))
        // 空 / 仅空白。
        assertEquals("", HashAndFormat.normalizeTitle(""))
        assertEquals("", HashAndFormat.normalizeTitle("   \t\n\u00A0\u3000  "))
        // 连续 Unicode 空白（ASCII 控制空白 + NBSP/U+1680/U+2000..U+200A/U+2028/2029/U+202F/U+205F/U+3000）折叠为单个 ASCII 空格。
        val input = " \ta\nb\u000Bc\u000Cd\re\u0085f\u00A0g\u1680h\u2000i\u2001j\u2002k\u2003l\u2004m\u2005n\u2006o\u2007p\u2008q\u2009r\u200As\u2028\u2029t\u202Fu\u205Fv\u3000w   "
        assertEquals("a b c d e f g h i j k l m n o p q r s t u v w", HashAndFormat.normalizeTitle(input))
        // 不做 NFKC / 大小写变换：全角字符保留，仅空白折叠。
        assertEquals("Ａ Ｂ", HashAndFormat.normalizeTitle("Ａ   Ｂ"))
        assertEquals("Dune Part One", HashAndFormat.normalizeTitle("Dune\tPart\nOne"))
    }

    @Test
    fun magnetOf_localDnNormalized_upstreamRawMagnetUntouched() {
        val mikanRaw = "[ANi] Sousou no Frieren S02 /  葬送的芙莉莲 第二季 - 38 [1080P][Baha][WEB-DL][AAC AVC][CHT][MP4]"
        val mikanNorm = HashAndFormat.normalizeTitle(mikanRaw)
        val mikanHash = "c0e03eb9a9db2495af9a567fa1e1abee20f03ca0"
        val mikanMagnet = HashAndFormat.magnetOf(mikanHash, mikanRaw)!!
        assertEquals(
            "magnet:?xt=urn:btih:$mikanHash&dn=" + URLEncoder.encode(mikanNorm, "UTF-8").replace("+", "%20"),
            mikanMagnet,
        )
        assertEquals(mikanNorm, decodeDn(mikanMagnet))
        assertFalse("本地 dn 不得出现连续 %20%20", mikanMagnet.contains("%20%20"))
        assertEquals("规范化幂等", HashAndFormat.magnetOf(mikanHash, mikanNorm), mikanMagnet)

        val limeRaw = "Dune  Prophecy (Soundtrack from the HBO® Original Series) – Volume 1 (2024) Mp3 320kbps [PMEDIA] ⭐️"
        val limeNorm = "Dune Prophecy (Soundtrack from the HBO® Original Series) – Volume 1 (2024) Mp3 320kbps [PMEDIA] ⭐️"
        val limeHash = "711301da4c02999179c1a465f974607ef0a63266"
        val limeMagnet = HashAndFormat.magnetOf(limeHash, limeRaw)!!
        assertTrue(limeMagnet.startsWith("magnet:?xt=urn:btih:$limeHash&dn="))
        assertEquals(limeNorm, decodeDn(limeMagnet))
        assertFalse(limeMagnet.contains("%20%20"))
        assertEquals(HashAndFormat.magnetOf(limeHash, limeNorm), limeMagnet)

        val csvHash = "ed0da850c273e3e15a819bdcbbf418bc85107ec8"
        val csvMagnet = HashAndFormat.magnetOf(csvHash, "Dune (2021) [1080p] [WEBRip] ")!!
        assertEquals("Dune (2021) [1080p] [WEBRip]", decodeDn(csvMagnet))
        assertFalse("dn 不得带尾随空格编码", csvMagnet.endsWith("%20"))
        assertFalse(csvMagnet.contains("%20%20"))

        // 无 name / 仅空白 → 基础磁力（既有语义）。
        assertEquals("magnet:?xt=urn:btih:$csvHash", HashAndFormat.magnetOf(csvHash))
        assertEquals("magnet:?xt=urn:btih:$csvHash", HashAndFormat.magnetOf(csvHash, "   "))
        assertNull(HashAndFormat.magnetOf("not-a-hash", "X"))

        // 上游原始完整 magnet（含多空格 dn / Base32 / tracker）不经过 magnetOf，原样保留。
        val rawMagnet = "magnet:?xt=urn:btih:WD2Z2SVVPK66W2UXOPWWLAF3R233GF5D&dn=Raw%20%20Keep&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce"
        val dmhy = DmhyParser.parse(
            rss(
                dmhyItem(
                    title = "[Group]  Raw   Magnet\tTitle 1080p",
                    enclosureUrl = rawMagnet,
                    category = "动画",
                ),
            ),
        ).single()
        assertEquals("[Group] Raw Magnet Title 1080p", dmhy.title)
        assertEquals("上游原始 magnet 原样保留（dn/tr 不改写）", rawMagnet, dmhy.magnet)
        assertTrue(dmhy.magnet!!.contains("dn=Raw%20%20Keep"))
        assertEquals("b0f59d4ab57abdeb6a9773ed6580bb8eb7b317a3", dmhy.infoHash)
    }

    // ------------------------------------------------------------------
    // 3. Mikan / DMHY / Lime / TorrentsCSV：title 与本地生成 magnet dn
    // ------------------------------------------------------------------
    @Test
    fun mikanParser_realFixture_normalizesTitleAndGeneratedMagnetDn() {
        val specs = listOf(
            "mikan__Frieren.xml" to "c0e03eb9a9db2495af9a567fa1e1abee20f03ca0",
            "mikan__葬送的芙莉莲.xml" to "c0e03eb9a9db2495af9a567fa1e1abee20f03ca0",
        )
        val expectedAni = "[ANi] Sousou no Frieren S02 / 葬送的芙莉莲 第二季 - 38 [1080P][Baha][WEB-DL][AAC AVC][CHT][MP4]"
        var total = 0
        for ((name, hash) in specs) {
            val xml = fixture(name) ?: return
            val rawBlocks = Regex("(?is)<item\\b[^>]*>(.*?)</item>").findAll(xml).map { it.groupValues[1] }.toList()
            assertEquals("$name 真实条数", 100, rawBlocks.size)
            // 真实 raw 中该 hash 的标题确为双空格。
            val rawBlock = rawBlocks.first { it.contains(hash) }
            val rawTitle = xmlTag(rawBlock, "title").orEmpty()
            assertTrue("$name 真实 raw 标题应含 ` /  `", rawTitle.contains(" /  "))
            val items = MikanParser.parse(xml)
            assertEquals("$name Android 解析条数", 100, items.size)

            val ani = items.first { it.infoHash == hash }
            assertEquals(expectedAni, ani.title)
            assertEquals("动画", ani.type)
            assertEquals("mikan:$hash", ani.id)
            assertTrue(ani.magnet!!.startsWith("magnet:?xt=urn:btih:$hash&dn="))
            assertEquals("dn 使用规范化标题", expectedAni, decodeDn(ani.magnet!!))
            assertFalse("dn 不得含连续 %20%20", ani.magnet!!.contains("%20%20"))
            assertEquals(HashAndFormat.magnetOf(hash, expectedAni), ani.magnet)
            assertFalse("title 不得含连续空格", ani.title.contains("  "))

            // 全部条目：title 规范化；本地生成 magnet = hex + dn(规范化标题)；dn 可解码回 title。
            for (item in items) {
                assertNotNull(item.infoHash)
                assertEquals("$name title 应已规范化", HashAndFormat.normalizeTitle(item.title), item.title)
                assertFalse(item.title.contains("  "))
                assertEquals(HashAndFormat.magnetOf(item.infoHash, item.title), item.magnet)
                assertEquals(item.title, decodeDn(item.magnet!!))
            }
            total += items.size
        }
        assertEquals("两份 Frieren fixture 合计", 200, total)
    }

    @Test
    fun dmhyParser_multiSpaceTitle_normalizesTitleAndGeneratedMagnetDn() {
        val hex = "0123456789abcdef0123456789abcdef01234567"
        val torrentUrl = "https://share.dmhy.org/topics/download/637444_abc.torrent?xt=urn:btih:$hex&dn=ignored"
        val rawTitle = "[Group]  Multi   Space\tTitle  S01E01  1080p  "
        val xml = rss(
            dmhyItem(title = rawTitle, enclosureUrl = torrentUrl, length = "2048", category = "動畫"),
            // 原始磁力 enclosure：标题折叠，但 magnet 原样保留（dn 多空格不改写）。
            dmhyItem(
                title = "[Group]  Raw   Magnet   Title 1080p",
                enclosureUrl = "magnet:?xt=urn:btih:$hex&dn=Raw%20%20%20Keep&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce",
                length = "1",
                category = "其他",
            ),
        )
        val items = DmhyParser.parse(xml)
        assertEquals(2, items.size)

        val local = items[0]
        assertEquals("title 去首尾并折叠连续空白/Tab", "[Group] Multi Space Title S01E01 1080p", local.title)
        assertFalse(local.title.contains("  "))
        assertEquals("动画", local.type)
        assertEquals(hex, local.infoHash)
        assertEquals("dmhy:$hex", local.id)
        assertEquals(2048L, local.size)
        assertNotNull(local.magnet)
        assertTrue(local.magnet!!.startsWith("magnet:?xt=urn:btih:$hex&dn="))
        assertEquals("本地生成 dn 使用规范化标题", local.title, decodeDn(local.magnet!!))
        assertFalse("dn 不得含连续 %20%20", local.magnet!!.contains("%20%20"))
        assertEquals("dn 尾随空格不得编码为 %20", false, local.magnet!!.endsWith("%20"))
        assertEquals(HashAndFormat.magnetOf(hex, local.title), local.magnet)
        assertFalse("不得把 xt 的 dn=ignored 带入重建磁力", local.magnet!!.contains("ignored"))
        assertEquals("torrent enclosure 保留", torrentUrl, local.torrent)

        val rawMagnet = items[1]
        assertEquals("[Group] Raw Magnet Title 1080p", rawMagnet.title)
        assertEquals("原始 magnet 原样保留", "magnet:?xt=urn:btih:$hex&dn=Raw%20%20%20Keep&tr=udp%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce", rawMagnet.magnet)
        assertTrue(rawMagnet.magnet!!.contains("dn=Raw%20%20%20Keep"))
        // category=其他 时类型走标题回退：标题中独立词 Raw 命中 RE_TYPE_RAW → RAW。
        assertEquals("RAW", rawMagnet.type)
        assertNull("磁力 enclosure → torrent null", rawMagnet.torrent)
    }

    @Test
    fun limeParser_realFixture_normalizesTitleAndGeneratedMagnetDn() {
        val xml = fixture("limetorrents__Dune_2024.xml") ?: return
        val hash = "711301da4c02999179c1a465f974607ef0a63266"
        val expectedTitle =
            "Dune Prophecy (Soundtrack from the HBO® Original Series) – Volume 1 (2024) Mp3 320kbps [PMEDIA] ⭐️"
        assertTrue(
            "真实 raw 标题应含双空格 `Dune  Prophecy`",
            xml.contains("Dune  Prophecy (Soundtrack from the HBO® Original Series)"),
        )
        val items = LimeParser.parse(xml)
        assertTrue(items.isNotEmpty())
        val item = items.first { it.infoHash == hash }
        assertEquals(expectedTitle, item.title)
        assertFalse(item.title.contains("  "))
        assertEquals("limetorrents:$hash", item.id)
        assertEquals("limetorrents", item.source)
        assertEquals(listOf("limetorrents"), item.sources)
        assertEquals("音乐", item.type)
        assertEquals(FileType.AUDIO, HashAndFormat.detectFileType(item))
        assertEquals(161_272_999L, item.size)
        assertEquals(30, item.seeders)
        assertEquals(134, item.leechers)
        assertEquals("Music - Music", item.format)
        assertTrue(item.torrent!!.startsWith("https://itorrents.net/torrent/711301DA4C02999179C1A465F974607EF0A63266.torrent"))
        assertEquals(
            "https://www.limetorrents.fun/Dune-Prophecy-(Soundtrack-from-the-HBO®-Original-Series)-–-Volume-1-(2024)-Mp3-320kbps-[PMEDIA]-⭐️-torrent-18699442.html",
            item.href,
        )
        assertEquals("17 Nov 2024 01:06:10 +0200", item.createdAt)
        assertEquals(HashAndFormat.magnetOf(hash, expectedTitle), item.magnet)
        assertEquals("dn 使用规范化标题", expectedTitle, decodeDn(item.magnet!!))
        assertFalse("dn 不得含连续 %20%20", item.magnet!!.contains("%20%20"))
        assertTrue(item.magnet!!.startsWith("magnet:?xt=urn:btih:$hash&dn="))

        // 全部条目：title 规范化 + 本地生成 dn 与 title 一致。
        for (it in items) {
            assertEquals(it.title, HashAndFormat.normalizeTitle(it.title))
            assertFalse(it.title.contains("  "))
            assertEquals(it.title, decodeDn(it.magnet!!))
        }
    }

    @Test
    fun torrentsCsvParser_realFixture_trimsTrailingSpaceAndNormalizesMagnetDn() {
        val body = fixture("torrents_csv__Dune.json") ?: return
        val hash = "ed0da850c273e3e15a819bdcbbf418bc85107ec8"
        val rawName = "Dune (2021) [1080p] [WEBRip] "
        assertTrue("真实 raw 标题应带尾随空格", body.contains("\"name\":\"$rawName\""))
        val items = TorrentsCsvParser.parse(body)
        assertTrue(items.isNotEmpty())
        val item = items.first { it.infoHash == hash }
        assertEquals("Dune (2021) [1080p] [WEBRip]", item.title)
        assertFalse(item.title.endsWith(" "))
        assertFalse(item.title.contains("  "))
        assertEquals("torrents_csv:$hash", item.id)
        assertEquals("torrents_csv", item.source)
        assertEquals(2_947_989_023L, item.size)
        assertEquals(1253, item.seeders)
        assertEquals(407, item.leechers)
        assertEquals("2021-10-17T15:00:53Z", item.createdAt)
        assertEquals(HashAndFormat.magnetOf(hash, "Dune (2021) [1080p] [WEBRip]"), item.magnet)
        assertEquals("Dune (2021) [1080p] [WEBRip]", decodeDn(item.magnet!!))
        assertFalse("dn 不得带尾随 %20", item.magnet!!.endsWith("%20"))
        assertFalse(item.magnet!!.contains("%20%20"))

        // 全部条目规范化；数组响应形式与 {torrents:[...]} 形式等价（真实 fixture 内层解析结果一致）。
        for (it in items) {
            assertEquals(it.title, HashAndFormat.normalizeTitle(it.title))
            assertFalse(it.title.contains("  "))
            assertEquals(it.title, decodeDn(it.magnet!!))
        }
        val inner = Regex("\\{\"torrents\":(\\[.*\\])\\}", RegexOption.DOT_MATCHES_ALL)
            .find(body)?.groupValues?.get(1)
        if (inner != null) {
            val arrayItems = TorrentsCsvParser.parse(inner)
            assertEquals(items.map { it.id to it.title }, arrayItems.map { it.id to it.title })
        }
    }

    // ------------------------------------------------------------------
    // 4. YTS：unix 优先、时区、回退、排序、publisher
    // ------------------------------------------------------------------
    @Test
    fun ytsParser_realFixture_dunePartOneUnixPreferred_timezoneAndPublisher() {
        val body = fixture("yts__Dune.json") ?: return
        val hash = "ed0da850c273e3e15a819bdcbbf418bc85107ec8"
        val items = YtsParser.parse(body)
        assertEquals("真实 yts__Dune.json torrents 数", 45, items.size)
        val item = items.first { it.infoHash == hash }
        assertEquals("Dune: Part One (2021) [1080p] [web]", item.title)
        assertEquals("yts:$hash", item.id)
        assertEquals("YTS", item.publisher)
        assertEquals("电影", item.type)
        assertEquals("yts", item.source)
        assertEquals(listOf("yts"), item.sources)
        assertEquals(2_952_790_016L, item.size)
        assertEquals(100, item.seeders)
        assertEquals(100, item.leechers)
        assertEquals("https://yts.pw/torrent/download/ED0DA850C273E3E15A819BDCBBF418BC85107EC8", item.torrent)
        assertEquals("https://yts.pw/movies/dune-part-one-2021", item.href)
        assertEquals("1080p", item.format)
        // 阶段 35：unix 1634481754 优先 → 2021-10-17T14:42:34Z（raw date_uploaded 为 2021-10-17 16:42:34，旧实现快 2 小时）。
        assertEquals("2021-10-17T14:42:34Z", item.createdAt)
        assertEquals(1_634_481_754_000L, HashAndFormat.parseIsoMs(item.createdAt))
        assertEquals("回退返回原始 date_uploaded 字符串", "2021-10-17 16:42:34", HashAndFormat.ytsPublishedAt(null, "2021-10-17 16:42:34"))
        assertEquals(
            "旧路径（raw 当 UTC）恰好快 2 小时",
            7_200_000L,
            HashAndFormat.parseIsoMs("2021-10-17 16:42:34") - HashAndFormat.parseIsoMs(item.createdAt),
        )
        assertTrue(item.magnet!!.startsWith("magnet:?xt=urn:btih:$hash&dn="))
        assertEquals(item.title, decodeDn(item.magnet!!))

        // 全量：均有 date_uploaded_unix（>0）→ createdAt 为 ISO-8601 UTC Z；publisher 固定 YTS；title/dn 规范化。
        val isoUtc = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z$")
        for (it in items) {
            assertEquals("YTS", it.publisher)
            assertNotNull(it.createdAt)
            assertTrue("[$($it.id)] createdAt 应为 ISO-8601 UTC：${it.createdAt}", isoUtc.matches(it.createdAt!!))
            assertEquals(it.title, HashAndFormat.normalizeTitle(it.title))
            assertEquals(it.title, decodeDn(it.magnet!!))
        }
        // 实际最早 torrent（Dune 1984 720p bluray）：raw date_uploaded "2015-10-31 23:10:04"、unix 1446329404
        // → 2015-10-31T22:10:04Z（该日期 raw 与 unix 相差 +01:00，说明无时区本地串的偏移随夏令时变化，
        //   不能固定假设 +02:00；unix 才是权威值——这是阶段 35 采用 unix 优先的另一实证）。
        val earliest = items.minByOrNull { HashAndFormat.parseIsoMs(it.createdAt) }!!
        assertEquals("2015-10-31T22:10:04Z", earliest.createdAt)
    }

    @Test
    fun ytsPublishedAt_prefersUnix_fallsBackOnMissingOrInvalid_andHandlesCrossDay() {
        // 真实 Dune 样本。
        assertEquals("2021-10-17T14:42:34Z", HashAndFormat.ytsPublishedAt(1_634_481_754L, "2021-10-17 16:42:34"))
        // 跨日：raw 2021-10-17 00:30:00（+02:00）= 2021-10-16T22:30:00Z（UTC 日期回退一天）。
        assertEquals("2021-10-16T22:30:00Z", HashAndFormat.ytsPublishedAt(1_634_423_400L, "2021-10-17 00:30:00"))
        assertEquals(
            "旧路径（raw 当 UTC）与新值相差 +2 小时（跨日由 UNX 值决定）",
            2L * 3_600_000L,
            HashAndFormat.parseIsoMs("2021-10-17 00:30:00") - HashAndFormat.parseIsoMs("2021-10-16T22:30:00Z"),
        )
        // unix 缺失 / 0 / 负数 / 溢出 → 回退原始 date_uploaded（不抛异常）。
        val raw = "2021-10-17 16:42:34"
        assertEquals(raw, HashAndFormat.ytsPublishedAt(null, raw))
        assertEquals(raw, HashAndFormat.ytsPublishedAt(0L, raw))
        assertEquals(raw, HashAndFormat.ytsPublishedAt(-1L, raw))
        assertEquals(raw, HashAndFormat.ytsPublishedAt(Long.MAX_VALUE, raw))
        assertNull(HashAndFormat.ytsPublishedAt(null, null))
        assertNull(HashAndFormat.ytsPublishedAt(0L, null))
        // unix 为 1（>0）→ 合法 ISO UTC。
        assertEquals("1970-01-01T00:00:01Z", HashAndFormat.ytsPublishedAt(1L, raw))
    }

    @Test
    fun ytsDateSorting_usesCorrectedUnixInstant() {
        val rawDate = "2021-10-17 16:42:34"
        val dune = BtItem(
            id = "yts-dune",
            title = "Dune: Part One (2021) [1080p] [web]",
            source = "yts",
            publisher = "YTS",
            createdAt = HashAndFormat.ytsPublishedAt(1_634_481_754L, rawDate),
        )
        // 参照项：落在旧值 16:42:34Z 与新值 14:42:34Z 之间的正确 UTC 时间（15:00:00Z）。
        val other = BtItem(
            id = "yts-other",
            title = "Other (2021) [1080p] [web]",
            source = "yts",
            publisher = "YTS",
            createdAt = "2021-10-17T15:00:00Z",
        )
        val desc = HashAndFormat.sortItems(listOf(dune, other), SortField.DATE, SortOrder.DESC)
        assertEquals("新值 14:42:34Z 早于 15:00:00Z → DESC 时 other 在前（旧值 16:42:34Z 会排反）", listOf("yts-other", "yts-dune"), desc.map { it.id })
        val asc = HashAndFormat.sortItems(listOf(dune, other), SortField.DATE, SortOrder.ASC)
        assertEquals(listOf("yts-dune", "yts-other"), asc.map { it.id })
        // 若错误地使用旧 raw（当 UTC），dune 会排在 other 之前（锁定回归方向）。
        val legacyDune = dune.copy(createdAt = rawDate)
        assertEquals(
            listOf("yts-dune", "yts-other"),
            HashAndFormat.sortItems(listOf(legacyDune, other), SortField.DATE, SortOrder.DESC).map { it.id },
        )
    }

    @Test
    fun eztvPublisher_isEztv_andRepositoryWiring() {
        val eztv = functionSource("searchEztv", "// --- 12. BT4G (DHT RSS with direct magnet, size, format, date) ---")
        assertTrue("searchEztv 必须设 publisher = \"EZTV\"", eztv.contains("publisher = \"EZTV\""))
        val yts = functionSource("searchYts", "// --- 9. DMHY 直连 RSS ---")
        assertTrue("searchYts 解析委托 YtsParser", yts.contains("YtsParser.parse(body)"))
        assertFalse(
            "searchYts 不再内联解析日期（date_uploaded 移入 YtsParser）",
            stripKotlinComments(yts).contains("date_uploaded"),
        )
        val parser = mainSource("YtsParser.kt")
        assertTrue("YTS 品牌 publisher", parser.contains("publisher = \"YTS\""))
        assertTrue("YTS 优先 unix", parser.contains("HashAndFormat.ytsPublishedAt("))
        val unixIdx = parser.indexOf("t.lng(\"date_uploaded_unix\")")
        val rawIdx = parser.indexOf("t.str(\"date_uploaded\")")
        assertTrue("date_uploaded_unix 必须作为优先参数传入", unixIdx in 0 until rawIdx)
        assertTrue(parser.contains("HashAndFormat.normalizeTitle(rawTitle)"))
    }

    // ------------------------------------------------------------------
    // 5. Anime Garden publisher（fansub 优先 → publisher → 空串）
    // ------------------------------------------------------------------
    @Test
    fun animeGardenParser_realFixture_frierenPublisherUsesFansubName() {
        val body = fixture("animes__Frieren.json") ?: return
        val rawRoot = Json.parseToJsonElement(body).jsonObject
        val resources = rawRoot["resources"]!!.jsonArray
        assertEquals("真实 animes__Frieren.json 条数", 100, resources.size)
        val items = AnimeGardenParser.parse(body)
        assertEquals("Android 解析条数", 100, items.size)

        val dune = items.first { it.id == "animes:2468338" }
        val expectedTitle = "【喵萌奶茶屋】★01月新番★[葬送的芙莉蓮 / Sousou no Frieren][29-38][BDRip][1080p][繁日雙語]"
        assertEquals("喵萌奶茶屋", dune.publisher)
        assertEquals("8e4e8471b226e311eb7b3b77476eec7834052dbd", dune.infoHash)
        assertEquals(expectedTitle, dune.title)
        assertEquals("合集", dune.type)
        assertEquals(8_160_437_248L, dune.size)
        assertEquals("dmhy", dune.provider)
        assertEquals(listOf("animes"), dune.sources)
        assertEquals(listOf("dmhy"), dune.providers)
        assertEquals("2026-10-17T15:42:00.000Z", dune.createdAt)
        assertEquals(
            "https://share.dmhy.org/topics/view/729092_01_Sousou_no_Frieren_29-38_BDRip_1080p.html",
            dune.href,
        )
        assertEquals("上游原始 Base32 magnet 原样保留", "magnet:?xt=urn:btih:RZHII4NSE3RRD233HN3UO3XMPA2AKLN5", dune.magnet)
        assertEquals("animes:2468338", dune.id)
        // 真实 raw：fansub.name=喵萌奶茶屋、publisher.name=nekomoekissaten（raw 为双 s，优先采用 fansub）。
        val rawDune = resources.first { el -> el.jsonObject["id"]!!.jsonPrimitive.content == "2468338" }.jsonObject
        assertEquals("喵萌奶茶屋", rawDune["fansub"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("nekomoekissaten", rawDune["publisher"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("上游 publisher.name 不应被采用", "喵萌奶茶屋", HashAndFormat.animeGardenPublisher("喵萌奶茶屋", "nekomoekissaten"))

        // 全量：发布者 = fansub.name.trim() 非空优先，否则 publisher.name.trim()，否则空串；
        // title 规范化；type 原样采用（空白回退标题）；原始 magnet 保留。
        for ((idx, el) in resources.withIndex()) {
            val obj = el.jsonObject
            val item = items[idx]
            val fansub = obj["fansub"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val pub = obj["publisher"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val expectedPublisher = fansub.ifEmpty { pub }
            assertEquals("[$idx] publisher", expectedPublisher, item.publisher)
            val rawTitle = obj["title"]!!.jsonPrimitive.content
            val expectedTitle2 = HashAndFormat.normalizeTitle(rawTitle)
            assertEquals("[$idx] title 规范化", expectedTitle2, item.title)
            val rawType = obj["type"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            assertEquals("[$idx] type", HashAndFormat.animeGardenType(rawType, expectedTitle2), item.type)
            val rawMagnet = obj["magnet"]?.jsonPrimitive?.contentOrNull
            if (rawMagnet != null) {
                assertEquals("[$idx] 上游原始 magnet 原样保留", rawMagnet, item.magnet)
            } else {
                assertEquals("[$idx] 缺失 magnet → hash + 规范化标题", HashAndFormat.magnetOf(item.infoHash, item.title), item.magnet)
            }
            assertEquals("[$idx] id", "animes:${obj["id"]!!.jsonPrimitive.content}", item.id)
        }
    }

    @Test
    fun animeGardenParser_constructed_publisherFallbackTrimAndTitleNormalization() {
        val hexA = "a".repeat(40)
        val body = """
            {"resources":[
              {"id":1,"title":"A  Show   1080p","type":"动画","magnet":"magnet:?xt=urn:btih:$hexA&dn=Raw%20%20Keep",
               "fansub":{"name":"   "},"publisher":{"name":"  Pub Name  "}},
              {"id":2,"title":"B\tTitle","type":"","fansub":{"name":"  Fansub  "},"publisher":{"name":"Pub"}},
              {"id":3,"title":"C","fansub":null,"publisher":null},
              {"id":4,"title":"D","type":"  其他  ","fansub":{"name":""},"publisher":{"name":"P2"}},
              {"id":5,"title":"E\tTitle","type":"动画","fansub":{"name":"X"}},
              {"id":6,"title":"   ","type":"动画","fansub":{"name":"Y"}},
              {"title":"No Id 720p","publisher":{"name":"OnlyPublisher"}}
            ]}
        """.trimIndent()
        val items = AnimeGardenParser.parse(body)
        assertEquals("空白标题条目（id=6）跳过", 6, items.size)

        val a = items[0]
        assertEquals("animes:1", a.id)
        assertEquals("A Show 1080p", a.title)
        assertEquals("动画", a.type)
        assertEquals("fansub 仅空白 → publisher.name trim", "Pub Name", a.publisher)
        assertEquals("上游原始 magnet 原样保留（含多空格 dn）", "magnet:?xt=urn:btih:$hexA&dn=Raw%20%20Keep", a.magnet)
        assertEquals(hexA, a.infoHash)

        val b = items[1]
        assertEquals("animes:2", b.id)
        assertEquals("B Title", b.title)
        assertEquals("fansub.name trim 后非空优先", "Fansub", b.publisher)
        assertNull("无 magnet 且无 hash → magnet null", b.magnet)
        assertNull(b.infoHash)
        assertEquals("上游 type 空白 → 标题回退", "其他", b.type)

        val c = items[2]
        assertEquals("fansub/publisher 均缺失 → 空串", "", c.publisher)
        assertEquals("C", c.title)
        assertEquals("其他", c.type)

        val d = items[3]
        assertEquals("P2", d.publisher)
        assertEquals("上游 type trim 后原样采用（其他）", "其他", d.type)

        val e = items[4]
        assertEquals("animes:5", e.id)
        assertEquals("X", e.publisher)
        assertEquals("E Title", e.title)
        assertEquals("上游 type 原样采用", "动画", e.type)
        assertNull("无 magnet 且无 hash → magnet null", e.magnet)

        // 无 id：id 回退 hash ?: idx（原数组下标 idx=6；空白标题条目跳过不改变下标）。
        val noId = items[5]
        assertEquals("animes:6", noId.id)
        assertEquals("No Id 720p", noId.title)
        assertEquals("OnlyPublisher", noId.publisher)
        assertEquals("空白 type → 标题回退（720p → 电影）", "电影", noId.type)
        // 直接 helper 语义：trim、回退、空串。
        assertEquals("喵萌奶茶屋", HashAndFormat.animeGardenPublisher(" 喵萌奶茶屋 ", "nekomoekisaten"))
        assertEquals("nekomoekisaten", HashAndFormat.animeGardenPublisher("   ", " nekomoekisaten "))
        assertEquals("nekomoekisaten", HashAndFormat.animeGardenPublisher(null, " nekomoekisaten "))
        assertEquals("", HashAndFormat.animeGardenPublisher(null, null))
        assertEquals("", HashAndFormat.animeGardenPublisher("  ", "  "))
    }

    // ------------------------------------------------------------------
    // 6. 源码契约（接线 + Android 兼容 regex + 纯 Kotlin parser）
    // ------------------------------------------------------------------
    @Test
    fun sourceContract_phase35WiringAndRegexCompatibility() {
        val repo = mainSource("BtRepository.kt")
        val hash = mainSource("HashAndFormat.kt")

        // 统一出口：title 规范化必须位于 searchSource 的 safeItems 出口、且先于精准匹配过滤。
        assertTrue(
            "searchSource 出口必须对 title 规范化",
            repo.contains("title = HashAndFormat.normalizeTitle(item.title),"),
        )
        val normalizeIdx = repo.indexOf("title = HashAndFormat.normalizeTitle(item.title)")
        val preciseIdx = repo.indexOf("safeItems.filter { item -> HashAndFormat.isPreciseMatch(item.title, q) }")
        assertTrue("精准匹配过滤必须保留", preciseIdx > 0)
        assertTrue("title 规范化必须发生在精准匹配过滤之前", normalizeIdx in 0 until preciseIdx)
        assertTrue("safeItems 出口仍清洗 seeders/leechers", repo.contains("seeders = HashAndFormat.sanitizePeers(item.seeders),"))

        // 来源接线（解析委托纯 Kotlin parser）。
        assertTrue(functionSource("searchAnimes", "// --- 2. Nyaa RSS ---").contains("AnimeGardenParser.parse(body)"))
        assertTrue(functionSource("searchNyaa", "// --- 3. The Pirate Bay (apibay.org) ---").contains("HashAndFormat.magnetOf(hash, title)"))
        assertTrue(functionSource("searchLimeTorrents", "// --- 18. TorrentDownloads").contains("LimeParser.parse(xml)"))
        assertTrue(functionSource("searchTorrentsCsv", "// --- 8. YTS ---").contains("TorrentsCsvParser.parse(body)"))
        assertTrue(functionSource("searchYts", "// --- 9. DMHY 直连 RSS ---").contains("YtsParser.parse(body)"))

        // 四个指定来源/parser：标题用 normalizeTitle(rawTitle)，本地生成 dn 使用规范化后的 title。
        for (name in listOf("MikanParser.kt", "DmhyParser.kt", "LimeParser.kt", "TorrentsCsvParser.kt")) {
            val src = mainSource(name)
            assertTrue("$name 必须规范化标题", src.contains("val title = HashAndFormat.normalizeTitle(rawTitle)"))
            assertTrue("$name 本地生成 magnet 使用规范化标题", src.contains("HashAndFormat.magnetOf(hash, title)"))
        }
        val mikanSrc = mainSource("MikanParser.kt")
        assertTrue("MikanParser 不得依赖 Android", !mikanSrc.contains("import android.") && !mikanSrc.contains("import androidx"))
        assertTrue("MikanParser 不得依赖 okhttp", !mikanSrc.contains("okhttp"))
        assertTrue(
            "MikanParser type 使用规范化标题",
            mikanSrc.contains("type = HashAndFormat.animeSourceType(title)"),
        )
        // DmhyParser：磁力 enclosure 原样保留，非磁力才本地生成（dn 用规范化标题）。
        val dmhySrc = mainSource("DmhyParser.kt")
        assertTrue(
            dmhySrc.contains("val magnet = if (isMagnet) encUrl else hash?.let { HashAndFormat.magnetOf(hash, title) }"),
        )
        assertTrue("DmhyParser 空白标题检查在规范化前（原始标题非空）", dmhySrc.contains("val rawTitle = extractXmlTag(block, \"title\") ?: return@mapIndexedNotNull null"))

        // 新纯 Kotlin parser 不得依赖 Android/okhttp；上游原始 magnet 不改写。
        for (name in listOf("AnimeGardenParser.kt", "YtsParser.kt", "LimeParser.kt", "TorrentsCsvParser.kt")) {
            val src = mainSource(name)
            assertFalse("$name 不得依赖 android.*", src.contains("import android."))
            assertFalse("$name 不得依赖 androidx", src.contains("import androidx"))
            assertFalse("$name 不得依赖 okhttp", src.contains("import okhttp3"))
        }
        assertTrue("AnimeGardenParser 发布者 fansub 优先", mainSource("AnimeGardenParser.kt").contains("obj[\"fansub\"]?.asObjOrNull()?.str(\"name\")"))
        assertTrue("AnimeGardenParser 发布者 publisher 回退", mainSource("AnimeGardenParser.kt").contains("obj[\"publisher\"]?.asObjOrNull()?.str(\"name\")"))
        assertTrue("AnimeGardenParser 原始 magnet 原样保留", mainSource("AnimeGardenParser.kt").contains("magnet = magnet ?: HashAndFormat.magnetOf(hash, title)"))
        assertTrue("YtsParser 原始 torrent url 保留", mainSource("YtsParser.kt").contains("torrent = t.str(\"url\")"))

        // HashAndFormat：规范化/日期/发布者 helper 存在；fileType 规范固定顺序与集合。
        assertTrue(hash.contains("fun normalizeTitle(raw: String): String = SIZE_SPACE_REGEX.replace(raw, \" \").trim()"))
        assertTrue(hash.contains("val normalizedName = normalizeTitle(name.orEmpty())"))
        assertTrue(hash.contains("fun ytsPublishedAt(unixSeconds: Long?, dateUploaded: String?): String?"))
        assertTrue(hash.contains("if (unixSeconds != null && unixSeconds > 0L)"))
        assertTrue(hash.contains("fun animeGardenPublisher(fansubName: String?, publisherName: String?): String"))
        assertTrue(
            "VIDEO_CATS 必须包含 合集",
            hash.contains("private val FT_VIDEO_CATS: Set<String> = setOf(\"动画\", \"电影\", \"剧集\", \"日剧\", \"特摄\", \"raw\", \"合集\")"),
        )
        // 扩展名只允许末尾真实后缀（\s*$），不再用旧的 \b 后缀判断/非锚定 NON_VIDEO 正则。
        assertTrue(hash.contains("Regex(\"(?i)\\\\.(?:\" + exts.joinToString(\"|\") + \")\\\\s*$\")"))
        assertFalse("旧非锚定 \\.ext\\b 风格 video 特征正则不得回归", hash.contains("RE_FT_VIDEO_STRONG = "))
        assertFalse(hash.contains("RE_FT_NON_VIDEO_EXT = "))
        assertFalse(hash.contains("RE_FT_VIDEO = "))
        assertFalse(hash.contains("RE_FT_IMAGE_STRONG"))
        assertFalse(hash.contains("RE_FT_AUDIO_STRONG"))
        assertFalse(hash.contains("RE_FT_DOC_STRONG"))
        assertFalse(hash.contains("RE_FT_ARCHIVE_STRONG"))
        assertFalse(hash.contains("RE_FT_APP_STRONG"))

        // 规范集合逐项锁定（ASCII 精确串）。
        val detector = hash.substringAfter("fun detectFileType(item: BtItem): FileType {").substringBefore("fun filterItems(")
        val order = listOf(
            "\"video\" in fmt || \"movie\" in fmt || \"film\" in fmt || \"tv\" in fmt || \"anime\" in fmt",
            "\"image\" in fmt || \"picture\" in fmt || \"photo\" in fmt || \"pic\" in fmt",
            "\"audio\" in fmt || \"music\" in fmt || \"sound\" in fmt",
            "\"archive\" in fmt || \"compress\" in fmt",
            "\"document\" in fmt || \"doc\" in fmt || \"book\" in fmt || \"ebook\" in fmt",
            "\"application\" in fmt || \"app\" in fmt || \"software\" in fmt",
            "val nonVideoExt = RE_FT_NON_VIDEO_END.containsMatchIn(title)",
            "RE_FT_IMAGE_END.containsMatchIn(title) || RE_FT_IMAGE_WORDS.containsMatchIn(title) ->",
            "cat == \"音乐\" || RE_FT_AUDIO_END.containsMatchIn(title) ||",
            "cat == \"漫画\" || RE_FT_DOC_END.containsMatchIn(title) ||",
            "RE_FT_ARCHIVE_END.containsMatchIn(title) || RE_FT_ARCHIVE_WORDS.containsMatchIn(title) ->",
            "cat == \"游戏\" || RE_FT_APP_END.containsMatchIn(title) ||",
            "cat in FT_VIDEO_CATS || RE_FT_VIDEO_FALLBACK_END.containsMatchIn(title) ||",
            "else -> FileType.ALL",
        )
        var last = -1
        for (token in order) {
            val at = detector.indexOf(token)
            assertTrue("detectFileType 缺少/顺序错误: $token", at > last)
            last = at
        }
        // 关键词集合锁定（规范逐项）。
        val mustHave = listOf(
            "\"2160p\", \"1080[pi]\", \"720[pi]\", \"4k\", \"hevc\", \"x265\", \"x264\", \"av1\",",
            "\"bdrip\", \"web[\\\\s._-]?dl\", \"webrip\", \"remux\",",
            "\"480p\", \"uhd\", \"fhd\", \"h\\\\.?265\", \"h\\\\.?264\", \"hdtv\", \"dvdrip\", \"hdrip\",",
            "\"电影\", \"剧场版\", \"新番\", \"全集\", \"字幕\", \"生肉\", \"日剧\", \"美剧\", \"纪录片\", \"合集\",",
            "\"画集\", \"写真\", \"图包\", \"图集\", \"壁纸\", \"插画\", \"套图\", \"相册\", \"美图\", \"原图\", \"cg集\",",
            "\"artbook\", \"photobook\", \"pixiv\", \"fanbox\", \"wallpapers?\", \"images?\", \"pictures?\", \"gallery\", \"cosplay\", \"gravure\",",
            "\"无损\", \"原声\", \"专辑\", \"广播剧\", \"有声书\",",
            "\"flac\", \"mp3\", \"wav\", \"alac\", \"ape\", \"dsd\", \"ost\", \"soundtrack\", \"discography\", \"lossless\",",
            "\"hi-?res\", \"audiobook\", \"podcast\",",
            "\"电子书\", \"书籍\", \"杂志\", \"小说\", \"轻小说\", \"漫画\", \"文档\", \"教程\", \"教材\", \"讲义\",",
            "\"pdf\", \"epub\", \"mobi\", \"azw3\", \"ebooks?\", \"books?\", \"novel\", \"manga\", \"comics?\", \"magazine\",",
            "\"tutorial\", \"course\", \"manual\",",
            "\"压缩包\", \"合辑\", \"zip\", \"rar\", \"7z\", \"cbz\", \"cbr\", \"archive\"",
            "\"软件\", \"安装包\", \"系统\", \"镜像\", \"破解\", \"绿色版\", \"游戏\",",
            "\"ubuntu\", \"debian\", \"windows\", \"macos\", \"android\", \"apk\", \"exe\", \"msi\", \"dmg\", \"installer\",",
            "\"portable\", \"repack\", \"fitgirl\", \"dodi\", \"codex\", \"plaza\", \"gog\", \"steam\", \"switch\", \"nsp\", \"xci\",",
            "\"ps4\", \"ps5\", \"software\", \"games?\",",
        )
        for (token in mustHave) {
            assertTrue("HashAndFormat 关键词集合缺少: $token", hash.contains(token))
        }
        // 扩展名集合锁定。
        val exts = listOf(
            "\"jpeg\", \"jpg\", \"png\", \"gif\", \"webp\", \"bmp\", \"tiff\", \"psd\", \"heic\", \"avif\", \"svg\", \"ico\", \"raw\"",
            "\"flac\", \"mp3\", \"wav\", \"aac\", \"ape\", \"alac\", \"ogg\", \"opus\", \"m4a\", \"wma\", \"dsf\", \"dff\"",
            "\"pdf\", \"epub\", \"mobi\", \"azw3\", \"djvu\", \"txt\", \"doc\", \"docx\", \"ppt\", \"pptx\", \"xls\", \"xlsx\", \"rtf\"",
            "\"zip\", \"rar\", \"7z\", \"tar\", \"gz\", \"bz2\", \"xz\", \"cbz\", \"cbr\", \"cab\"",
            "\"exe\", \"msi\", \"apk\", \"ipa\", \"dmg\", \"pkg\", \"deb\", \"rpm\", \"appimage\", \"nsp\", \"xci\", \"cia\", \"vpk\"",
            "listOf(\"mp4\", \"mkv\", \"avi\", \"mov\", \"m2ts\")",
            "listOf(\"wmv\", \"flv\", \"webm\", \"ts\", \"mpg\", \"mpeg\", \"rmvb\", \"m4v\", \"vob\")",
        )
        for (token in exts) {
            assertTrue("HashAndFormat 扩展名集合缺少: $token", hash.contains(token))
        }
        // 扩展名证据只来自末尾真实后缀：新 fileType 块不使用 \b 后缀判断，也不使用 Android 不兼容 flag。
        val ftBlock = hash.substringAfter("// 阶段 35：fileType 判定统一").substringBefore("// 阶段 11：内容类型统一分类")
        val ftCode = stripKotlinComments(ftBlock)
        assertFalse("不得使用 UNICODE_CHARACTER_CLASS", ftCode.contains("UNICODE_CHARACTER_CLASS"))
        assertFalse("不得使用 (?U)", ftCode.contains("(?U)"))
        assertFalse("不得使用 CANON_EQ", ftCode.contains("CANON_EQ"))
        assertFalse("新 fileType 正则不得再用 \\b", ftCode.contains("\\\\b"))
        assertFalse("不得使用 Android 不兼容的内联 (?u) flag", ftCode.contains("(?u)"))
        // 英文关键词显式 ASCII 边界；中文关键词单独子串分支。
        assertTrue(ftBlock.contains("(?<![a-z0-9])(?:\" + ascii.joinToString(\"|\") + \")(?![a-z0-9])"))
        assertTrue("ASCII 边界必须限定 [a-z0-9]", ftBlock.contains("(?<![a-z0-9])"))
        assertTrue(ftBlock.contains("(?![a-z0-9])"))
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private data class Quad(val title: String, val type: String, val format: String?, val expected: FileType)

    private fun decodeDn(magnet: String): String {
        val dn = magnet.substringAfter("&dn=", "")
        require(dn.isNotEmpty()) { "magnet 缺少 dn: $magnet" }
        val raw = dn.substringBefore("&tr=")
        return URLDecoder.decode(raw, "UTF-8")
    }

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun rss(vararg items: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>Test</title>" +
            items.joinToString("") + "</channel></rss>"

    private fun dmhyItem(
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

    private fun fixture(name: String): String? =
        fixtureDir()?.let { dir -> File(dir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8) }

    private fun fixtureDir(): File? = listOf(
        File("bt-local-build-phase34/live-audit/raw"),
        File("../bt-local-build-phase34/live-audit/raw"),
        File("A:/DSH默认工作区/bt-local-build-phase34/live-audit/raw"),
        File(System.getProperty("user.dir") ?: ".", "bt-local-build-phase34/live-audit/raw"),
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

    /** 去掉 Kotlin 块注释与整行 `//` 注释（用于源码契约检查，避免说明文字误报）。 */
    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }

    private fun functionSource(name: String, nextMarker: String): String {
        val repo = mainSource("BtRepository.kt")
        val start = repo.indexOf("fun $name(").takeIf { it >= 0 }
            ?: error("找不到 BtRepository.$name")
        val end = repo.indexOf(nextMarker, start)
        require(end > start) { "找不到 BtRepository.$name 的下一分段 $nextMarker" }
        return repo.substring(start, end)
    }
}
