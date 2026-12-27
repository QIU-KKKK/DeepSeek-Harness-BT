package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.RutorParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 20：
 * 1. Rutor 真实搜索页（rutor.info/search/0/0/100/0/Frieren，2026-12-27 抓取）前两条原始 row 的回归：
 *    size 是第四列 15.74&nbsp;GB / 4.71&nbsp;GB，而不是第一个 `<td align="right">` 的评论数 5 / 3；
 *    seed/leech、日期、标题、磁力、downgif 均不受影响。
 * 2. HashAndFormat.parseSize 对字面 NBSP / Unicode 空白的容错（Rutor 路径先实体解码再清洗，两者都覆盖）。
 * 3. 俄语动漫字幕组 AniLibria / AniBaza / AniDub 加入动画强特征：真实 Frieren [S02] 标题判动画；
 *    阶段 21 起 StudioBand 也加入动画强特征（真实第 2 条含 StudioBand，由剧集改判动画，见 Phase21AuditTest）；
 *    无任何组标记的 S02 / S01E01 保持剧集；普通电影/剧集/其他不误判；部分匹配不误判。
 * 4. Android 正则兼容源码扫描（RutorParser.kt / HashAndFormat.kt 不使用 Android 不支持的正则 flag）。
 */
class RutorPhase20Test {

    // ------------------------------------------------------------------
    // 1. 真实 Rutor HTML 行解析
    // ------------------------------------------------------------------
    @Test
    fun rutorRealRows_sizeFromSizeColumnNotComments() {
        val items = RutorParser.parseRutorHtml(REAL_RUTOR_ROWS)
        assertEquals("真实前两条 row 应解析出 2 条", 2, items.size)

        // 第一条：评论 5、大小 15.74 GB、做种 27、下载 1、05 Апр 26。
        val first = items[0]
        assertEquals("rutor:4be23e453cdc4c2915fc93dd5a8982dc70516cd2", first.id)
        assertEquals("rutor", first.source)
        assertEquals(listOf("rutor"), first.sources)
        assertEquals(FRIEREN_TITLE_1, first.title)
        assertEquals("4be23e453cdc4c2915fc93dd5a8982dc70516cd2", first.infoHash)
        assertEquals("15.74 GB 的字节数 16900696310", 16900696310L, first.size)
        assertEquals(HashAndFormat.parseSize("15.74 GB"), first.size)
        assertNotEquals("不能把第一条评论数 5 当大小（5 B）", 5L, first.size)
        assertEquals(27, first.seeders)
        assertEquals(1, first.leechers)
        assertEquals("2026-04-05T00:00:00.000Z", first.createdAt)
        assertEquals(
            "magnet:?xt=urn:btih:4be23e453cdc4c2915fc93dd5a8982dc70516cd2&dn=rutor.info" +
                "&tr=udp://opentor.net:6969&tr=http://retracker.local/announce",
            first.magnet,
        )
        assertEquals("https://d.rutor.info/download/1070124", first.torrent)
        assertEquals("https://rutor.info$TORRENT_PATH_1", first.href)
        assertEquals("真实标题含 AniBaza, AniLibria 应判动画（不能因 [S02] 判剧集）", "动画", first.type)

        // 第二条：评论 3、大小 4.71 GB、做种 10、下载 1、03 Апр 26（真实页面为 tum 行，标题含 StudioBand）。
        val second = items[1]
        assertEquals("rutor:f0fe605757ec6ae19df22c966790b3d9d72c6aeb", second.id)
        assertEquals(FRIEREN_TITLE_2, second.title)
        assertEquals("f0fe605757ec6ae19df22c966790b3d9d72c6aeb", second.infoHash)
        assertEquals("4.71 GB 的字节数 5057323991", 5057323991L, second.size)
        assertEquals(HashAndFormat.parseSize("4.71 GB"), second.size)
        assertNotEquals("不能把第二条评论数 3 当大小（3 B）", 3L, second.size)
        assertEquals(10, second.seeders)
        assertEquals(1, second.leechers)
        assertEquals("2026-04-03T00:00:00.000Z", second.createdAt)
        assertEquals(
            "magnet:?xt=urn:btih:f0fe605757ec6ae19df22c966790b3d9d72c6aeb&dn=rutor.info" +
                "&tr=udp://opentor.net:6969&tr=http://retracker.local/announce",
            second.magnet,
        )
        assertEquals("https://d.rutor.info/download/1070844", second.torrent)
        assertEquals("https://rutor.info$TORRENT_PATH_2", second.href)
        assertEquals("真实第二行标题含 StudioBand（阶段 21 动画强特征）→ 动画", "动画", second.type)
    }

    @Test
    fun rutorRealRows_htmlContainsCommentCellBeforeSizeCell() {
        // 防御性：fixture 本身必须保留真实结构（第一个 td align=right 是评论数、第二个才是大小）。
        val firstRow = REAL_RUTOR_ROWS.substringBefore("<tr class=\"tum\">")
        val rightCells = Regex("<td align=\"right\">(.*?)</td>").findAll(firstRow).map { it.groupValues[1] }.toList()
        assertEquals(2, rightCells.size)
        assertTrue("第一个右对齐列应是评论数 5 后跟图标", rightCells[0].startsWith("5<img"))
        assertEquals("15.74&nbsp;GB", rightCells[1])
    }

    // ------------------------------------------------------------------
    // 2. parseSize 的 NBSP / Unicode 空白
    // ------------------------------------------------------------------
    @Test
    fun parseSize_handlesLiteralNbspAndUnicodeSpaces() {
        assertEquals(16900696310L, HashAndFormat.parseSize("15.74 GB"))
        // 字面 U+00A0（HTML &#160; 解码结果 / 未归一空白）此前会因 Android/Java 默认 \s 仅 ASCII 而返回 null。
        assertEquals(16900696310L, HashAndFormat.parseSize("15.74\u00A0GB"))
        assertEquals(16900696310L, HashAndFormat.parseSize("  15.74\u00A0 GB  "))
        assertEquals(5057323991L, HashAndFormat.parseSize("4.71\u202FGB"))
        assertEquals(HashAndFormat.parseSize("1.5 TB"), HashAndFormat.parseSize("1.5\u00A0TB"))
        assertEquals(HashAndFormat.parseSize("1024.5 MB"), HashAndFormat.parseSize("1,024.5 MB"))
        assertEquals(1024L, HashAndFormat.parseSize("1\u00A0KiB"))
        assertEquals(1024L * 1024L * 1024L, HashAndFormat.parseSize("1 GiB"))
        // 非法输入仍为 null，既有行为不变。
        assertNull(HashAndFormat.parseSize(null))
        assertNull(HashAndFormat.parseSize(""))
        assertNull(HashAndFormat.parseSize("   "))
        assertNull(HashAndFormat.parseSize("abc"))
        assertNull(HashAndFormat.parseSize("15.74 XB"))
    }

    @Test
    fun rutorRows_numericNbspAndLiteralNbspStillParse() {
        // 原始页面的 &nbsp; → decodeHtmlEntities 变成 ASCII 空格（既有路径，不受影响）。
        val plain = RutorParser.parseRutorHtml(REAL_RUTOR_ROWS)
        assertEquals(listOf(16900696310L, 5057323991L), plain.map { it.size })

        // 变体 A：数字实体 &#160; 解码为字面 NBSP，尺寸/日期仍正确。
        val numericEntity = RutorParser.parseRutorHtml(
            REAL_RUTOR_ROWS.replace("15.74&nbsp;GB", "15.74&#160;GB").replace("4.71&nbsp;GB", "4.71&#160;GB")
        )
        assertEquals(listOf(16900696310L, 5057323991L), numericEntity.map { it.size })
        assertEquals(listOf("2026-04-05T00:00:00.000Z", "2026-04-03T00:00:00.000Z"), numericEntity.map { it.createdAt })
        assertEquals(listOf(27, 10), numericEntity.map { it.seeders })
        assertEquals(listOf(1, 1), numericEntity.map { it.leechers })

        // 变体 B：整页所有 &nbsp; 直接换成字面 U+00A0（不经过实体解码），显式 Unicode 空白类兜底。
        val rawNbsp = RutorParser.parseRutorHtml(REAL_RUTOR_ROWS.replace("&nbsp;", "\u00A0"))
        assertEquals(listOf(16900696310L, 5057323991L), rawNbsp.map { it.size })
        assertEquals(listOf("2026-04-05T00:00:00.000Z", "2026-04-03T00:00:00.000Z"), rawNbsp.map { it.createdAt })
        assertEquals(listOf(27, 10), rawNbsp.map { it.seeders })
        assertEquals(listOf(1, 1), rawNbsp.map { it.leechers })
        assertEquals(listOf(FRIEREN_TITLE_1, FRIEREN_TITLE_2), rawNbsp.map { it.title })
    }

    // ------------------------------------------------------------------
    // 3. 俄语动漫字幕组 → 动画（真实 Frieren [S02] + 独立组名样例）
    // ------------------------------------------------------------------
    @Test
    fun realFrierenTitleWithAniBazaAndAniLibria_isAnime() {
        assertEquals("动画", HashAndFormat.guessTypeFromTitle(FRIEREN_TITLE_1))
        assertEquals("动画", HashAndFormat.normalizeCategory("", FRIEREN_TITLE_1))
        // 来源明确给 TV / Movies 时，强动画标题仍优先判动画（既有 normalizeCategory 语义）。
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", FRIEREN_TITLE_1))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV / HD", FRIEREN_TITLE_1))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", FRIEREN_TITLE_1))
        // 纯动画来源阶段 13/19 逻辑不回退：明确题材保留，通用视频类型回退动画。
        assertEquals("动画", HashAndFormat.animeSourceType(FRIEREN_TITLE_1))
        assertEquals("合集", HashAndFormat.animeSourceType("Frieren S01 Complete 1080p"))
        assertEquals("音乐", HashAndFormat.animeSourceType("OST Album FLAC"))
    }

    @Test
    fun russianFansubGroupSamples_areAnime_caseInsensitive() {
        val animeTitles = listOf(
            "Frieren S02 1080p AniLibria",
            "[AniLibria] Sousou no Frieren S02 1080p",
            "Frieren S02 1080p [AniBaza]",
            "Frieren S02 1080p AniDUB",
            "Frieren S02 1080p от AniLibria.TV | D, L | AniBaza, AniDUB",
            "anilibria Frieren S02 1080p",
            "FRIEREN S02 1080P ANIBAZA",
            "Frieren S02 1080p AniDub",
            "Frieren S02 1080p ANIDUB / AniLibria",
            "AniLibria, AniBaza, AniDUB — Frieren S02 1080p",
        )
        for (title in animeTitles) {
            assertEquals("应判为动画: $title", "动画", HashAndFormat.guessTypeFromTitle(title))
            assertEquals("normalizeCategory(\"TV\") 也应判为动画: $title", "动画", HashAndFormat.normalizeCategory("TV", title))
        }
        // 明确的更高优先级题材仍保留（合集/音乐 先于动画）。
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("[AniLibria] Frieren S01 Complete 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("AniLibria OST FLAC"))
    }

    @Test
    fun withoutFansubGroup_keepsExistingSeriesMovieOtherRules() {
        // 无动漫组标记的既有契约保持。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Frieren S02 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Frieren S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Frieren S01E01 1080p WEBRip x264"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("The Last of Us S02 1080p"))
        // 阶段 21：真实第二行标题含 StudioBand → 动画；无任何组标记的 S02 仍由上一行 "Frieren S02 1080p" 覆盖为剧集。
        assertEquals("动画", HashAndFormat.guessTypeFromTitle(FRIEREN_TITLE_2))
        assertEquals(
            "剧集",
            HashAndFormat.guessTypeFromTitle(
                "Провожающая в последний путь Фрирен / Sousou no Frieren [S02] (2026) WEBRip-HEVC 1080p от VLDeshka | D, L | DreamCast"
            ),
        )
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", "Frieren S02 1080p"))
        // 普通电影 / 其他不误判。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune Part Two (2024) 1080p"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Movie 2024 1080p"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Random Title"))
        // 既有发布组/番剧规则不回退。
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[SubsPlease] Frieren S02 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[Erai-raws] Frieren S02 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("Some Anime 2024 1080p"))
    }

    @Test
    fun russianGroupTokens_requireAsciiWordBoundary() {
        // 仅部分匹配（AniLibrian / AniBazaars / AniDubstep / AniDubbed）不得命中动画强特征。
        val nearMisses = listOf(
            "AniLibrian S02 1080p",
            "AniBazaars S02 1080p",
            "AniDubstep S02 1080p",
            "AniDubbed S02 1080p",
            "Metallica AniDifranco S02 1080p",
        )
        for (title in nearMisses) {
            assertNotEquals("部分匹配不应判动画: $title", "动画", HashAndFormat.guessTypeFromTitle(title))
            assertEquals("应保持既有 S02 → 剧集: $title", "剧集", HashAndFormat.guessTypeFromTitle(title))
        }
        // 普通单词/常见标题不误判。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S01E01 1080p"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Ghost in the Shell 1080p"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Python Guide 2026.pdf"))
    }

    // ------------------------------------------------------------------
    // 4. Android 正则兼容源码扫描
    // ------------------------------------------------------------------
    @Test
    fun androidRegexSources_avoidUnsupportedFlags() {
        val rutor = readMainSource("RutorParser.kt")
        val hash = readMainSource("HashAndFormat.kt")
        val forbidden = listOf("(?U)", "(?u)", "(?c)", "UNICODE_CHARACTER_CLASS", "CANON_EQ")
        for ((name, source) in listOf("RutorParser.kt" to rutor, "HashAndFormat.kt" to hash)) {
            val code = stripKotlinComments(source)
            for (flag in forbidden) {
                assertFalse("$name 代码不应使用 Android 运行时不兼容的正则 flag/常量: $flag", code.contains(flag))
            }
        }
        // RutorParser 显式写 Unicode 空白类，parseSize 同样显式归一 NBSP（不依赖 \s 的 Unicode 语义）。
        assertTrue("RutorParser 应显式包含 \\u00A0", rutor.contains("\\u00A0"))
        assertTrue("RutorParser 应显式包含 \\u202F", rutor.contains("\\u202F"))
        assertTrue("HashAndFormat.parseSize 应显式归一 NBSP", hash.contains("SIZE_SPACE_REGEX"))
        // 动画强特征已包含三个俄语字幕组与阶段 21 的 StudioBand，且仍使用 ASCII 边界组。
        assertTrue(hash.contains("anilibria|anibaza|anidub"))
        assertTrue(hash.contains("anidub|studio[\\\\s._-]*band"))
        assertTrue(
            "动画强特征应保持 (?<![a-z0-9])(?:...)(?![a-z0-9]) 边界形式",
            hash.contains("(?<![a-z0-9])(?:anime|animation|cartoon|subsplease|erai[-_ ]?raws|toonshub|horriblesubs|anilibria|anibaza|anidub|studio[\\\\s._-]*band)(?![a-z0-9])"),
        )
    }

    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }

    /**
     * 阶段 21：源码定位与阶段 17 [LauncherAliasLifecyclePolicyTest.sourceFile] 一致，尝试多个候选路径，
     * 兼容手动 JUnitCore 从仓库根目录（A:\DSH默认工作区）或模块目录（bt-search-android）运行、以及 Gradle 单测（app）。
     */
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

    /** 源码契约扫描：读取主源码 `app/src/main/java/com/qiukkkk/btsearch/data/<fileName>`。 */
    private fun readMainSource(fileName: String): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/$fileName").readText(Charsets.UTF_8)

    companion object {
        private const val FRIEREN_TITLE_1 =
            "Провожающая в последний путь Фрирен / Sousou no Frieren [S02] (2026) WEBRip 1080p от MoscowGolem | D, L | DreamCast, StudioBand, AniBaza, AniLibria, Red Head Sound"
        private const val FRIEREN_TITLE_2 =
            "Провожающая в последний путь Фрирен / Sousou no Frieren [S02] (2026) WEBRip-HEVC 1080p от VLDeshka | D, L | StudioBand, DreamCast"
        private const val TORRENT_PATH_1 =
            "/torrent/1070124/provozhajuwaja-v-poslednij-put-friren_sousou-no-frieren-s02-2026-webrip-1080p-ot-moscowgolem-d-l-dreamcast-studioband-anibaza-anilibria-red-head-sound"
        private const val TORRENT_PATH_2 =
            "/torrent/1070844/provozhajuwaja-v-poslednij-put-friren_sousou-no-frieren-s02-2026-webrip-hevc-1080p-ot-vldeshka-d-l-studioband-dreamcast"

        // 原始来源：https://rutor.info/search/0/0/100/0/Frieren （2026-12-27 抓取；真实前两行原样照抄，未改写实体/属性/空白）。
        private const val REAL_RUTOR_ROWS = """<tr class="gai"><td>05&nbsp;Апр&nbsp;26</td><td ><a class="downgif" href="//d.rutor.info/download/1070124"><img src="//cdnbunny.org/i/d.gif" alt="D" /></a><a href="magnet:?xt=urn:btih:4be23e453cdc4c2915fc93dd5a8982dc70516cd2&dn=rutor.info&tr=udp://opentor.net:6969&tr=http://retracker.local/announce"><img src="//cdnbunny.org/i/m.png" alt="M" /></a>
<a href="/torrent/1070124/provozhajuwaja-v-poslednij-put-friren_sousou-no-frieren-s02-2026-webrip-1080p-ot-moscowgolem-d-l-dreamcast-studioband-anibaza-anilibria-red-head-sound">Провожающая в последний путь Фрирен / Sousou no Frieren [S02] (2026) WEBRip 1080p от MoscowGolem | D, L | DreamCast, StudioBand, AniBaza, AniLibria, Red Head Sound </a></td> <td align="right">5<img src="//cdnbunny.org/i/com.gif" alt="C" /></td>
<td align="right">15.74&nbsp;GB</td><td align="center"><span class="green"><img src="//cdnbunny.org/t/arrowup.gif" alt="S" />&nbsp;27</span>&nbsp;<img src="//cdnbunny.org/t/arrowdown.gif" alt="L" /><span class="red">&nbsp;1</span></td></tr><tr class="tum"><td>03&nbsp;Апр&nbsp;26</td><td ><a class="downgif" href="//d.rutor.info/download/1070844"><img src="//cdnbunny.org/i/d.gif" alt="D" /></a><a href="magnet:?xt=urn:btih:f0fe605757ec6ae19df22c966790b3d9d72c6aeb&dn=rutor.info&tr=udp://opentor.net:6969&tr=http://retracker.local/announce"><img src="//cdnbunny.org/i/m.png" alt="M" /></a>
<a href="/torrent/1070844/provozhajuwaja-v-poslednij-put-friren_sousou-no-frieren-s02-2026-webrip-hevc-1080p-ot-vldeshka-d-l-studioband-dreamcast">Провожающая в последний путь Фрирен / Sousou no Frieren [S02] (2026) WEBRip-HEVC 1080p от VLDeshka | D, L | StudioBand, DreamCast </a></td> <td align="right">3<img src="//cdnbunny.org/i/com.gif" alt="C" /></td>
<td align="right">4.71&nbsp;GB</td><td align="center"><span class="green"><img src="//cdnbunny.org/t/arrowup.gif" alt="S" />&nbsp;10</span>&nbsp;<img src="//cdnbunny.org/t/arrowdown.gif" alt="L" /><span class="red">&nbsp;1</span></td></tr>"""
    }
}
