package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.CATEGORY_TYPES
import com.qiukkkk.btsearch.model.FileType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 11：内容类型统一分类（新增 电影 / 剧集、来源映射、高置信标题回退、合并去重类型优先级）。
 * 纯 JVM 测试，覆盖 lead 给定的全部样例 + 各来源实际 raw 形态 + 易误判边界。
 */
class CategoryClassificationTest {

    // ------------------------------------------------------------------
    // 类型枚举顺序（SearchScreen 的 CATEGORY_TYPES FlowRow 自动渲染，不再写死其他数组）
    // ------------------------------------------------------------------
    @Test
    fun categoryTypes_phase11OrderAndMembership() {
        assertEquals(
            listOf("全部", "动画", "漫画", "音乐", "电影", "剧集", "日剧", "RAW", "合集", "特摄", "游戏"),
            CATEGORY_TYPES,
        )
        assertEquals("类型列表不应有重复项", CATEGORY_TYPES.size, CATEGORY_TYPES.distinct().size)
        assertTrue(CATEGORY_TYPES.contains("电影"))
        assertTrue(CATEGORY_TYPES.contains("剧集"))
    }

    // ------------------------------------------------------------------
    // 标题回退：lead 指定样例 / 电影 / 剧集 / 动画
    // ------------------------------------------------------------------
    @Test
    fun titleFallback_movieSamples() {
        val movieTitles = listOf(
            "Dune Part Two (2024) [2160p] [WEBRip]",
            "Dune 2024 Extended 1080p",
            "The.Draw.2024.1080p",
            "Ghost in the Shell 1080p",
            "Some.Show.1080p.WEB-DL.x264",
            "The Movie 2024",
        )
        for (title in movieTitles) {
            assertEquals("应判为电影: $title", "电影", HashAndFormat.guessTypeFromTitle(title))
        }
    }

    @Test
    fun titleFallback_seriesSamples() {
        val seriesTitles = listOf(
            "The Last of Us S01E01 1080p",
            "Some Show s1e2 720p",
            "Some Show S01.E02 1080p",
            "Some Show Season 1 1080p",
            "Some Show Season 02 WEB-DL",
            "Some Show Episode 5 1080p",
            "Some Show EP05 1080p",
            "Show EP 12 1080p",
            "某剧 第12集 1080p",
            "某综艺 第十二期 1080p",
            "Show TV 1080p",
            "某剧 第二季 1080p",
            "某电视剧 2024 1080p",
            "某美剧 2024 1080p",
            "Some Series 2024 1080p",
        )
        for (title in seriesTitles) {
            assertEquals("应判为剧集: $title", "剧集", HashAndFormat.guessTypeFromTitle(title))
        }
    }

    @Test
    fun titleFallback_strongAnimeFeaturesOnly() {
        val animeTitles = listOf(
            "某动画 2024 1080p",
            "某動畫 2024 1080p",
            "[SubsPlease] Some Show S01E01 1080p",
            "[Erai-raws] Dune Part Two (2024) [1080p]",
            "[Erai raws] Some Show 1080p",
            "[ToonsHub] Some Show 1080p",
            "[HorribleSubs] Some Show 1080p",
            "Some Anime 2024 1080p",
            "Some Animation Movie 1080p",
            "Some Cartoon 720p",
            "Some 卡通 720p",
        )
        for (title in animeTitles) {
            assertEquals("应判为动画: $title", "动画", HashAndFormat.guessTypeFromTitle(title))
        }
    }

    @Test
    fun titleFallback_videoSpecsAloneAreNotAnime() {
        // 1080p/720p/webrip/bdrip/mp4/mkv 本身不算动画；没有年份/片名线索时按 videoish → 电影。
        val videoTitles = listOf(
            "Some.Show.2024.1080p.WEBRip.x264",
            "Some.Show.2024.720p.BDRip",
            "Some.Show.2024.mp4",
            "Some.Show.2024.mkv",
        )
        for (title in videoTitles) {
            val type = HashAndFormat.guessTypeFromTitle(title)
            assertTrue("不应判为动画: $title → $type", type != "动画")
            assertEquals("videoish 应兜底为电影: $title", "电影", type)
        }
    }

    @Test
    fun titleFallback_musicRawBatchJdramaTokusatsuGame() {
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("OST Album FLAC"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("某动画 OST FLAC"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Band Album 2024 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some OST 2024"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("Show RAW 1080p"))
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("某番 生肉 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Frieren S01 Complete 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("Some Show Batch 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("某剧 全集 1080p"))
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("某动画 全12集 1080p"))
        assertEquals("日剧", HashAndFormat.guessTypeFromTitle("某日剧 Drama 1080p"))
        assertEquals("日剧", HashAndFormat.guessTypeFromTitle("某日劇 真人版 1080p"))
        assertEquals("特摄", HashAndFormat.guessTypeFromTitle("特摄 假面骑士 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Cyberpunk 2077 PC Game 2024 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Some Game FitGirl Repack"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Switch 游戏 NSP"))
        assertEquals("漫画", HashAndFormat.guessTypeFromTitle("Some Manga 2024"))
        assertEquals("漫画", HashAndFormat.guessTypeFromTitle("某漫画 1080p"))
        assertEquals("漫画", HashAndFormat.guessTypeFromTitle("Some Comic 2024"))
    }

    @Test
    fun titleFallback_guardsAgainstFalsePositives() {
        // Ghost 含 "ost" 但不是音乐；"Erai-raws" 不是 RAW（含连字符，词边界不命中 raw）。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Ghost in the Shell 1080p"))
        assertFalse(HashAndFormat.guessTypeFromTitle("Ghost in the Shell 1080p") == "音乐")
        // generic English drama 不再判日剧；有 1080p 时按电影兜底，没有任何规格时为其他。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Drama 1080p"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Drama"))
        // Game of Thrones 是剧集，不是游戏。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S01E01 1080p"))
        // 发布组名 Erai-raws 本身不命中独立 raw；但标题另有独立 RAW 时按 RAW（RAW 优先于动画）。
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("[Erai-raws] Show RAW 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[Erai-raws] Show 1080p"))
        // 图片/音频/文档后缀不被 4K/年份规格误判成电影。
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Frieren Artbook Wallpaper Pack 4K.png"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Python Guide 2026.pdf"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Ubuntu 24.04.2 desktop amd64.iso"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle(""))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Random Title"))
    }

    // ------------------------------------------------------------------
    // 来源明确类别：normalizeCategory(raw, title)
    // ------------------------------------------------------------------
    @Test
    fun sourceCategories_preservedLikeOldRawMapping() {
        // Nyaa 类别经 BtRepository 显式映射；这里验证 raw 字符串本身（DMHY/ACGNX/TokyoTosho 等）仍按旧规则。
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", "Some Show 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("動畫", "Some Show 1080p"))
        assertEquals("RAW", HashAndFormat.normalizeCategory("RAW", "Some Show 1080p"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Music", "Some Show 1080p"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("音樂", "Some Show 1080p"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Audio", "Some Show 1080p"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("Manga", "Some Show 1080p"))
        assertEquals("漫画", HashAndFormat.normalizeCategory("漫畫", "Some Show 1080p"))
        assertEquals("日剧", HashAndFormat.normalizeCategory("日劇", "Some Show 1080p"))
        assertEquals("日剧", HashAndFormat.normalizeCategory("Live Action", "Some Show 1080p"))
        assertEquals("特摄", HashAndFormat.normalizeCategory("特攝", "Some Show 1080p"))
        assertEquals("游戏", HashAndFormat.normalizeCategory("遊戲", "Some Show 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("季度全集", "Some Show 1080p"))
        assertEquals("合集", HashAndFormat.normalizeCategory("Batch", "Some Show 1080p"))
    }

    @Test
    fun sourceCategories_genericEnglishDramaDoesNotBecomeJdrama() {
        // 只有中文 日剧/日劇/真人（或 j-drama）才算日剧；泛化 Drama/TV 来源分别按标题/剧集。
        val raw = "Drama"
        assertEquals("电影", HashAndFormat.normalizeCategory(raw, "Some Drama 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", "Some Drama S01E01 1080p"))
    }

    @Test
    fun sourceCategories_knabenRealCategoryStrings() {
        // 实测 Knaben API v1 的 category 为字符串："Movies / HD"、"TV"、"Anime / Subbed"、
        // "Audio / Lossless"、"Books"、"PC / Games"、"XXX / Video" 等。
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Dune Part Two (2024) [1080p] [WEBRip] 88"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / UHD", "Dune Part Two (2024) [2160p]"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / SD", "Some Movie 2024"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Movies / HD", "Ghost in the Shell 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime", "Dune Part Two (2024) [1080p] [WEBRip]"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Anime / Subbed", "Dune Part Two (2024) [1080p] [WEBRip]"))
        // 阶段 26 最终对齐：RAW/合集类别优先于 anime，组合类别 "Anime / ... / raw" → RAW。
        assertEquals("RAW", HashAndFormat.normalizeCategory("Anime / Literature / raw", "Some Book"))
        // TV / Movie 类目遇到强动画标题（含动漫发布组）→ 动画。
        assertEquals("动画", HashAndFormat.normalizeCategory("TV / HD", "[SubsPlease] Dune Part Two (2024) [1080p]"))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", "[Erai-raws] Some Show S01E01 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[ToonsHub] Some Movie (2024) 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", "The Last of Us S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / HD", "The Last of Us S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV / SD", "The Last of Us S01E01 1080p"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Audio / Lossless", "Some Album 2024"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Audio / MP3", "Some Song 2024"))
        // 阶段 30：Knaben "Books"/"Books / EBooks" 仅标题带漫画特征才归漫画，普通书籍/小说 → 其他。
        assertEquals("其他", HashAndFormat.normalizeCategory("Books", "Some Book 2024"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Books / EBooks", "Some Book 2024"))
        assertEquals("游戏", HashAndFormat.normalizeCategory("PC / Games", "Some Game 2024"))
        // 非明确类目回退到标题规则。
        assertEquals("电影", HashAndFormat.normalizeCategory("XXX / Video", "Some Movie 2024 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("XXX / Video", "Some Show S01E01 1080p"))
        assertEquals("其他", HashAndFormat.normalizeCategory("PC / Software", "Some Utility 2024"))
        // 无 category（空）时直接标题回退。
        assertEquals("电影", HashAndFormat.normalizeCategory("", "Dune Part Two (2024) [2160p] [WEBRip]"))
    }

    @Test
    fun sourceCategories_videoOnlyFormatUsesTitleFallback() {
        // SolidTorrents format "Video"、BT4G format "Video"、TorrentsCSV 无格式：只能走高置信标题回退。
        assertEquals("剧集", HashAndFormat.normalizeCategory("Video", "The Last of Us S01E01 1080p"))
        assertEquals("电影", HashAndFormat.normalizeCategory("Video", "Dune Part Two (2024) [2160p] [WEBRip]"))
        assertEquals("音乐", HashAndFormat.normalizeCategory("Video", "Some Music Album FLAC"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Video", "Some Random Title"))
        // 明确的音频格式仍保留音乐。
        assertEquals("音乐", HashAndFormat.normalizeCategory("Audio", "Some Random Title"))
        // 文档/图片/应用格式没有明确内容类型 → 不覆盖标题线索，也不硬塞成动画。
        assertEquals("其他", HashAndFormat.normalizeCategory("Document", "Some Utility 2024"))
        assertEquals("其他", HashAndFormat.normalizeCategory("Application", "Some Utility 2024"))
    }

    // ------------------------------------------------------------------
    // 来源字段映射 helper（可 JVM 测试，BtRepository 直接调用）
    // ------------------------------------------------------------------
    @Test
    fun tpbCategoryMapping_phase11() {
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("201", "Some Movie 2024"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("202", "Some Movie 2024"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("207", "Some Movie 2024"))
        // 阶段 30：只有 201/202/207 直接→电影；209/212 等其余 2xx 走标题回退。
        assertEquals("其他", HashAndFormat.tpbTypeFromCategory("209", "Some Utility 2024"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("209", "Some Movie 2024"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("212", "The Last of Us S02E03 The Path 2160p"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("205", "Some Show S01E01"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("208", "Some Show S01E01"))
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("205", "Some Anime-ish Title 1080p"))
        assertEquals("音乐", HashAndFormat.tpbTypeFromCategory("101", "Some Mix"))
        assertEquals("游戏", HashAndFormat.tpbTypeFromCategory("401", "Some Game"))
        assertEquals("漫画", HashAndFormat.tpbTypeFromCategory("602", "Some Comic"))
        // 3xx 应用 / 5xx / 6xx 其他 → 标题回退。
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("301", "Some Movie 2024 1080p"))
        assertEquals("其他", HashAndFormat.tpbTypeFromCategory("301", "Some Utility 2024"))
        // 非数字防御分支。
        assertEquals("剧集", HashAndFormat.tpbTypeFromCategory("TV", "Some Show"))
        assertEquals("电影", HashAndFormat.tpbTypeFromCategory("Movies", "Some Film"))
    }

    @Test
    fun ytsGenresMapping_phase11() {
        assertEquals("电影", HashAndFormat.ytsTypeFromGenres(listOf("Action", "Drama")))
        assertEquals("电影", HashAndFormat.ytsTypeFromGenres(listOf("Sci-Fi", "Thriller")))
        assertEquals("电影", HashAndFormat.ytsTypeFromGenres(emptyList()))
        assertEquals("动画", HashAndFormat.ytsTypeFromGenres(listOf("Animation", "Action")))
        assertEquals("动画", HashAndFormat.ytsTypeFromGenres(listOf("anime")))
        assertEquals("动画", HashAndFormat.ytsTypeFromGenres(listOf("Action", "Animation")))
    }

    // ------------------------------------------------------------------
    // 纯动画来源（萌番组 / 蜜柑计划 / AnimeTosho）：animeSourceType
    // ------------------------------------------------------------------
    @Test
    fun animeSourceType_preservesExplicitThemesAndFallsBackToAnime() {
        // 明确题材必须保留（与插件 animeSourceType 对齐）。
        assertEquals("音乐", HashAndFormat.animeSourceType("OST Album FLAC"))
        assertEquals("音乐", HashAndFormat.animeSourceType("某动画 OST FLAC"))
        assertEquals("漫画", HashAndFormat.animeSourceType("Some Manga 2024"))
        assertEquals("合集", HashAndFormat.animeSourceType("Frieren S01 Complete 1080p"))
        assertEquals("合集", HashAndFormat.animeSourceType("某动画 全集 1080p"))
        assertEquals("RAW", HashAndFormat.animeSourceType("Show RAW 1080p"))
        assertEquals("特摄", HashAndFormat.animeSourceType("特摄 假面骑士 1080p"))
        assertEquals("游戏", HashAndFormat.animeSourceType("Some Game FitGirl Repack"))
        assertEquals("日剧", HashAndFormat.animeSourceType("某日剧 Drama 1080p"))

        // 通用视频兜底类型（电影 / 剧集 / 其他）在纯动画来源回退为动画。
        assertEquals("动画", HashAndFormat.animeSourceType("Show S01E01 1080p"))
        assertEquals("动画", HashAndFormat.animeSourceType("The Last of Us Season 1 1080p"))
        assertEquals("动画", HashAndFormat.animeSourceType("动画电影 2024 1080p"))
        assertEquals("动画", HashAndFormat.animeSourceType("Some Movie 2024 1080p"))
        assertEquals("动画", HashAndFormat.animeSourceType("Dune Part Two (2024) [2160p] [WEBRip]"))
        assertEquals("动画", HashAndFormat.animeSourceType("Some Random Title"))
        assertEquals("动画", HashAndFormat.animeSourceType(""))
        assertEquals("动画", HashAndFormat.animeSourceType("Some Show 1080p"))
    }

    @Test
    fun gameVersusSeries_phase11Regression() {
        // 防回退：剧名里的 Game 不能让剧集被游戏规则劫持；PC Game 仍归游戏。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game.of.Thrones.S01E01.1080p.WEB-DL"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones Season 1 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("PC Game 2024"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("PC Game 2024 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Cyberpunk 2077 PC Game 2024 1080p"))
        // 纯动画来源遇到剧集特征 → 动画（来源属性兜底），但普通综合源仍是剧集。
        assertEquals("动画", HashAndFormat.animeSourceType("Game of Thrones S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", "Game of Thrones S01E01 1080p"))
    }

    @Test
    fun repackSwitchAndStandaloneSeason_phase11FinalAlignment() {
        // 泛化 repack：有视频规格时不得劫持电影；无视频规格时才归游戏。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune Part Two 2024 REPACK 2160p BluRay"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune Part Two 2024 REPACK 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Some Repack 2024"))

        // 明确游戏无条件优先于视频规格。
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("PC Game 2024 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Cyberpunk 2077 PC Game 2024 1080p"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Some Game FitGirl Repack"))
        assertEquals("游戏", HashAndFormat.guessTypeFromTitle("Nintendo Switch Game 2024"))
        // 泛化 switch 有视频规格时不算游戏。
        assertNotEquals("游戏", HashAndFormat.guessTypeFromTitle("Switch 1080p"))

        // 独立季标记 S05 / S2 → 剧集（保留 SxxExx）。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S05"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S05 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Show S2 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Show.S02.1080p.WEB-DL"))
        // 裸 game(s) 不再判游戏；无季标记/无视频规格的 (2011) 剧名至少不得为游戏（当前回退为其他）。
        assertNotEquals("游戏", HashAndFormat.guessTypeFromTitle("Game of Thrones (2011)"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Game of Thrones (2011)"))
        assertNotEquals("游戏", HashAndFormat.guessTypeFromTitle("Game of Thrones"))

        // 中文 第N话 / 第N季 → 剧集。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("某剧 第5话 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("某剧 第5季 1080p"))
        // 原有 SxxExx 不受影响。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Game of Thrones S01E01 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Show S01.E02 1080p"))
    }

    // ------------------------------------------------------------------
    // 合并去重：来源明确类型 > 标题回退
    // ------------------------------------------------------------------
    @Test
    fun mergeAndDedupe_explicitSourceTypeBeatsHigherPriorityTitleFallback() {
        val hash = "9".repeat(40)
        // clm（优先级 3）没有来源类别，只能按标题回退 → 电影（非来源明确类型）。
        val clmItem = BtItem(
            id = "clm:1",
            title = "Spirited Away (2001) [1080p]",
            source = "clm",
            type = HashAndFormat.guessTypeFromTitle("Spirited Away (2001) [1080p]"),
            magnet = "magnet:?xt=urn:btih:$hash",
            infoHash = hash,
        )
        assertEquals("电影", clmItem.type)
        // yts（优先级 2）来源 genres 明确给出 Animation → 动画；标题回退本身会得到电影。
        val ytsItem = BtItem(
            id = "yts:1",
            title = "Spirited Away (2001) [1080p]",
            source = "yts",
            type = HashAndFormat.ytsTypeFromGenres(listOf("Animation", "Adventure")),
            magnet = "magnet:?xt=urn:btih:$hash",
            infoHash = hash,
        )
        assertEquals("动画", ytsItem.type)

        val merged = HashAndFormat.mergeAndDedupe(listOf(clmItem, ytsItem)).single()
        assertEquals("来源明确类型（动画）不应被 clm 的标题回退覆盖", "动画", merged.type)
        assertEquals("primary 仍按来源优先级保持 clm", "clm", merged.source)
    }

    @Test
    fun mergeAndDedupe_sourceCategoryTypeForJdramaNotOverwrittenByMovieTitle() {
        val hash = "8".repeat(40)
        // Nyaa 4_* → 日剧（来源明确）；标题裸 "Some Drama 1080p" 回退结果是电影（非明确）。
        val nyaa = BtItem(
            id = "nyaa:1",
            title = "Some Drama 1080p",
            source = "nyaa",
            type = "日剧",
            magnet = "magnet:?xt=urn:btih:$hash",
            infoHash = hash,
        )
        val others = listOf(
            BtItem(
                id = "tpb:1",
                title = "Some Drama 1080p",
                source = "tpb",
                type = HashAndFormat.tpbTypeFromCategory("201", "Some Drama 1080p"),
                magnet = "magnet:?xt=urn:btih:$hash",
                infoHash = hash,
            ),
            BtItem(
                id = "clm:1",
                title = "Some Drama 1080p",
                source = "clm",
                type = HashAndFormat.guessTypeFromTitle("Some Drama 1080p"),
                magnet = "magnet:?xt=urn:btih:$hash",
                infoHash = hash,
            ),
        )
        for (other in others) {
            val merged = HashAndFormat.mergeAndDedupe(listOf(other, nyaa)).single()
            assertEquals("来源类别 日剧 不应被标题回退 电影 覆盖 (other=${other.source})", "日剧", merged.type)
        }
    }

    @Test
    fun mergeAndDedupe_explicitSourceTypesKeepSourcePriorityOrder() {
        val hash = "7".repeat(40)
        // 两个来源都是明确类别：沿用原行为，由 SOURCE_PRIORITY 决定的 primary 优先。
        val nyaa = BtItem(
            id = "nyaa:2",
            title = "Some Show S01E01 1080p",
            source = "nyaa",
            type = "动画", // Nyaa 1_* 动画（与标题回退的 剧集 不同 → 明确）
            magnet = "magnet:?xt=urn:btih:$hash",
            infoHash = hash,
        )
        val eztv = BtItem(
            id = "eztv:2",
            title = "Some Show S01E01 1080p",
            source = "eztv",
            type = "剧集", // EZTV 来源明确 → 剧集
            magnet = "magnet:?xt=urn:btih:$hash",
            infoHash = hash,
        )
        // nyaa 优先级 4 > eztv 1 → primary 为 nyaa → 动画。
        val merged = HashAndFormat.mergeAndDedupe(listOf(eztv, nyaa)).single()
        assertEquals("动画", merged.type)
        assertEquals("nyaa", merged.source)
        // 反向输入顺序结果一致。
        val mergedReverse = HashAndFormat.mergeAndDedupe(listOf(nyaa, eztv)).single()
        assertEquals("动画", mergedReverse.type)
    }

    @Test
    fun mergeAndDedupe_legacyUnknownTypesFallBackToTitleHeuristic() {
        // 旧缓存/旧条目 type 为「其他」且两边都无明确类别：合并标题可高置信分类则升级，否则保持其他。
        val h1 = "6".repeat(40)
        val movieA = BtItem(id = "a", title = "Dune Part Two (2024) [2160p]", source = "bitsearch", infoHash = h1)
        val movieB = BtItem(id = "b", title = "Dune Part Two (2024) [2160p]", source = "clm", infoHash = h1)
        val movieMerged = HashAndFormat.mergeAndDedupe(listOf(movieA, movieB)).single()
        assertEquals("电影", movieMerged.type)

        val h2 = "5".repeat(40)
        val unknownA = BtItem(id = "c", title = "Some Random Title", source = "bitsearch", infoHash = h2)
        val unknownB = BtItem(id = "d", title = "Some Random Title", source = "clm", infoHash = h2)
        val unknownMerged = HashAndFormat.mergeAndDedupe(listOf(unknownA, unknownB)).single()
        assertEquals("其他", unknownMerged.type)
    }

    // ------------------------------------------------------------------
    // 文件类型检测：新增的内容类型同样是视频（不改动原有标题特征规则）
    // ------------------------------------------------------------------
    @Test
    fun detectFileType_newContentTypesAreVideo() {
        val movie = BtItem(id = "m", title = "Dune Part Two", source = "yts", type = "电影")
        val series = BtItem(id = "s", title = "The Last of Us", source = "eztv", type = "剧集")
        val untyped = BtItem(id = "u", title = "Dune Part Two (2024) [2160p]", source = "bitsearch", type = "其他")
        assertEquals(FileType.VIDEO, HashAndFormat.detectFileType(movie))
        assertEquals(FileType.VIDEO, HashAndFormat.detectFileType(series))
        assertEquals("原有标题强特征规则不变", FileType.VIDEO, HashAndFormat.detectFileType(untyped))
        // 非视频后缀仍优先排除，即便类型是电影。
        val poster = BtItem(id = "p", title = "Dune Part Two Poster 4K.png", source = "yts", type = "电影")
        assertEquals(FileType.IMAGE, HashAndFormat.detectFileType(poster))
    }
}
