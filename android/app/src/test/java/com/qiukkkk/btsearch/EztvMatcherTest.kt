package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.EztvMatcher
import com.qiukkkk.btsearch.model.MatchMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 25 建立、阶段 27 收紧 broad：EZTV 本地过滤统一规则（纯 Kotlin [EztvMatcher]）与 BtRepository 接线契约。
 *
 * 覆盖：
 * 1) 归一化/切分/NFKC/去重保序；
 * 2) 查询 token 分类：停用词（仅当还有内容词时忽略）、HARD（年份/季/集/技术规格）、SOFT；
 * 3) 单 token 匹配：Latin/数字精确 token、CJK contains、季/集前缀（多集）、规格/年份精确；
 * 4) 判定：阶段 27 起 broad 与 precise 在 matcher 内一致，所有内容 token（HARD + SOFT，忽略停用词后的
 *    全部）都必须命中；broad 不再有「无 HARD 时任一 SOFT 命中」的 OR 分支；
 * 5) 真实 EZTV 标题矩阵：The Last of Us S02E07 与 Other Bennet / Last Ship / The Last Leg / Slow Horses /
 *    Slow Cooking Show / House / Because / Dune 2024 / 1080p / S02 / 多集前缀 / Animal Oddballs 实测 6 条与 2 条；
 * 6) 接线：dispatcher 传 mode、searchEztv 使用 EztvMatcher、不再 broadMatchScore 预过滤，
 *    其它来源的 broadMatchScore 与 searchSource 全局 precise 出口保持不变；
 * 7) Android 正则兼容源码扫描（不使用 (?U)/UNICODE_CHARACTER_CLASS 等）。
 */
class EztvMatcherTest {

    private val lastOfUs = "The.Last.of.Us.S02E07.1080p.WEB.h264-ETHEL[EZTVx.to].mkv"
    private val otherBennet = "The.Other.Bennet.Sister.S01E03.1080p.WEB.h264-GROUP[EZTVx.to].mkv"
    private val lastShip = "The.Last.Ship.S02E07.1080p.WEB.h264-GROUP[EZTVx.to].mkv"
    private val slowHorses = "Slow.Horses.S04E01.1080p.WEB.h264-GROUP[EZTVx.to].mkv"
    private val house = "House.S02E07.1080p.WEB.h264-GROUP[EZTVx.to].mkv"
    private val because = "Because.S01E01.1080p.WEB.h264-GROUP[EZTVx.to].mkv"

    /**
     * 阶段 26 模拟器实测的 EZTV 标题样例（只读 QA 记录）：查询 `Animal Oddballs S01E02` 返回 6 条，
     * 加 `1080p` 返回 2 条。阶段 27 收紧 broad 只影响「无 HARD 且只命中部分 SOFT」的查询，
     * 这里所有内容词都命中，两种模式下的计数必须保持不变。
     */
    private val animalOddballsTitles = listOf(
        "Animal Oddballs S01E02 XviD-AFG EZTV",
        "Animal Oddballs S01E02 1080p HEVC x265-MeGusta EZTV",
        "Animal Oddballs S01E02 720p HEVC x265-MeGusta EZTV",
        "Animal Oddballs S01E02 480p x264-mSD EZTV",
        "Animal Oddballs S01E02 1080p WEB H264-SHIIIT EZTV",
        "Animal Oddballs S01E02 720p WEB H264-SHIIIT EZTV",
    )

    /* ============================== 归一化与切分 ============================== */

    @Test
    fun tokenize_specExample_producesExpectedTokens() {
        val expected = listOf("the", "last", "of", "us", "s02e07", "1080p", "web", "h264", "ethel", "eztvx", "to", "mkv")
        assertEquals(expected, EztvMatcher.tokenize(lastOfUs))
        assertEquals(
            "The Last of Us S02E07 1080p WEB h264-ETHEL[EZTVx.to].mkv 应切出同一组 token",
            expected,
            EztvMatcher.tokenize("The Last of Us S02E07 1080p WEB h264-ETHEL[EZTVx.to].mkv"),
        )
    }

    @Test
    fun tokenize_treatsDotsHyphensUnderscoresParensBracketsAsSeparators_andLowercases() {
        assertEquals(
            listOf("the", "last", "of", "us", "s02e07", "1080p", "web", "dl"),
            EztvMatcher.tokenize("THE.Last-of_us(S02E07) [1080P] WEB-DL"),
        )
    }

    @Test
    fun tokenize_nfkcNormalizesFullWidthAndCompatibilityCharacters() {
        assertEquals(
            listOf("the", "last", "of", "us", "s02e07", "1080p"),
            EztvMatcher.tokenize("Ｔｈｅ．Ｌａｓｔ．ｏｆ．Ｕｓ．Ｓ０２Ｅ０７．１０８０ｐ"),
        )
        // NFKC 兼容字符：圆圈数字 ① → 1。
        assertEquals(listOf("1", "2", "3"), EztvMatcher.tokenize("① ② ③"))
    }

    @Test
    fun tokenizeAndClassify_dedupePreservingFirstSeenOrder() {
        val raw = "Us us US S02 s02 1080P 1080p"
        assertEquals(listOf("us", "s02", "1080p"), EztvMatcher.tokenize(raw))
        val plan = EztvMatcher.classify(raw)
        assertEquals(listOf("us", "s02", "1080p"), plan.tokens)
        assertEquals(listOf("s02", "1080p"), plan.hard)
        assertEquals(listOf("us"), plan.soft)
        assertTrue(plan.ignored.isEmpty())
    }

    /* ============================== 查询分类 ============================== */

    @Test
    fun stopwords_matchSpecExactly_andDoNotIncludeUsItLast() {
        assertEquals(
            setOf("the", "a", "an", "of", "and", "or", "to", "in", "on", "at", "for", "from", "with", "by", "vs", "v", "feat", "ft"),
            EztvMatcher.STOPWORDS,
        )
        assertEquals(18, EztvMatcher.STOPWORDS.size)
        assertFalse("us 不得进入停用词（否则 The Last of Us 片名语义丢失）", "us" in EztvMatcher.STOPWORDS)
        assertFalse("it 不得进入停用词", "it" in EztvMatcher.STOPWORDS)
        assertFalse("last 不得进入停用词", "last" in EztvMatcher.STOPWORDS)
    }

    @Test
    fun hardTags_matchSpecExactly() {
        assertEquals(
            setOf(
                "480p", "576p", "720p", "1080p", "1080i", "2160p", "4k", "uhd", "hdr", "hdr10", "dv", "dovi",
                "x264", "x265", "h264", "h265", "hevc", "avc", "av1", "10bit", "8bit", "web", "webrip", "webdl",
                "bluray", "bdrip", "bdremux", "remux", "hdtv", "dvdrip", "aac", "ac3", "eac3", "dts", "truehd",
                "atmos", "mp4", "mkv", "avi", "flac", "mp3", "proper", "repack", "extended", "unrated", "internal", "dl",
            ),
            EztvMatcher.HARD_TAGS,
        )
        assertEquals(47, EztvMatcher.HARD_TAGS.size)
    }

    @Test
    fun classify_allSpecTagsAreHard() {
        val query = EztvMatcher.HARD_TAGS.joinToString(" ")
        val plan = EztvMatcher.classify(query)
        assertEquals(EztvMatcher.HARD_TAGS.size, plan.tokens.size)
        assertTrue(plan.soft.isEmpty())
        assertTrue(plan.ignored.isEmpty())
        assertEquals(EztvMatcher.HARD_TAGS.toList(), plan.hard)
    }

    @Test
    fun classify_mixedQuery_keepsContentAndIgnoresStopwords() {
        val plan = EztvMatcher.classify("The Last of Us S02E07 1080p")
        assertEquals(listOf("the", "last", "of", "us", "s02e07", "1080p"), plan.tokens)
        assertEquals(listOf("s02e07", "1080p"), plan.hard)
        assertEquals(listOf("last", "us"), plan.soft)
        assertEquals(listOf("the", "of"), plan.ignored)
        assertEquals(listOf("s02e07", "1080p", "last", "us"), plan.content)
    }

    @Test
    fun classify_stopwordsIgnoredOnlyWhenContentWordExists() {
        val withHard = EztvMatcher.classify("the of 1080p")
        assertEquals(listOf("1080p"), withHard.hard)
        assertTrue(withHard.soft.isEmpty())
        assertEquals(listOf("the", "of"), withHard.ignored)

        val withSoft = EztvMatcher.classify("the of us")
        assertTrue(withSoft.hard.isEmpty())
        assertEquals(listOf("us"), withSoft.soft)
        assertEquals(listOf("the", "of"), withSoft.ignored)

        val allStop = EztvMatcher.classify("the of")
        assertTrue(allStop.hard.isEmpty())
        assertEquals(listOf("the", "of"), allStop.soft)
        assertTrue(allStop.ignored.isEmpty())
    }

    @Test
    fun classify_allStopwordQuery_treatsEveryTokenAsSoft() {
        val query = "The A An Of And Or To In On At For From With By Vs V Feat Ft"
        val plan = EztvMatcher.classify(query)
        assertEquals(18, plan.tokens.size)
        assertEquals(plan.tokens, plan.soft)
        assertTrue(plan.hard.isEmpty())
        assertTrue(plan.ignored.isEmpty())
    }

    @Test
    fun classify_usItLast_areSoftContentWords() {
        val plan = EztvMatcher.classify("us it last")
        assertEquals(listOf("us", "it", "last"), plan.tokens)
        assertEquals(listOf("us", "it", "last"), plan.soft)
        assertTrue(plan.hard.isEmpty())
        assertTrue(plan.ignored.isEmpty())
    }

    @Test
    fun classify_yearSeasonEpisodeBoundaries() {
        val years = EztvMatcher.classify("1899 1900 1999 2000 2024 2099 2100 0999 20245")
        assertEquals(listOf("1900", "1999", "2000", "2024", "2099"), years.hard)
        assertEquals(listOf("1899", "2100", "0999", "20245"), years.soft)

        val seasons = EztvMatcher.classify(
            "s0 s02 s123 s02e07 s2e7 s02e123 s02e1234 s02e 1x02 01x02 12x12 123x02 1x123",
        )
        assertEquals(
            listOf("s0", "s02", "s02e07", "s2e7", "s02e123", "1x02", "01x02", "12x12"),
            seasons.hard,
        )
        assertEquals(
            listOf("s123", "s02e1234", "s02e", "123x02", "1x123"),
            seasons.soft,
        )
    }

    @Test
    fun classify_onlyExactSpecTagsAreHard_notLookalikes() {
        val plan = EztvMatcher.classify("1080 1080P 720p60 x264 X265 web-dl blu-ray 10bit 10-bit")
        assertEquals(listOf("1080p", "x264", "x265", "web", "dl", "10bit"), plan.hard)
        assertEquals(listOf("1080", "720p60", "blu", "ray", "10", "bit"), plan.soft)
    }

    /* ============================== 真实 EZTV 标题矩阵 ============================== */

    @Test
    fun theLastOfUsEpisodeQuery_matchesRelatedTitle_inBothModes() {
        assertMatch(lastOfUs, "The Last of Us S02E07", true)
    }

    @Test
    fun theLastOfUsEpisodeQuery_rejectsCommonEnglishWordPollution_inBothModes() {
        val query = "The Last of Us S02E07"
        assertMatch(otherBennet, query, false, "the 命中 Other Bennet")
        assertMatch(lastShip, query, false, "只有 last + s02e07，缺 us")
        assertMatch(slowHorses, query, false, "完全不同")
        assertMatch(house, query, false, "us 只是 house 的子串，不是独立 token")
        assertMatch(because, query, false, "us 只是 because 的子串，不是独立 token")
    }

    @Test
    fun theLastOfUsEpisodeQuery_acceptsCaseSeparatorsAndMultiEpisodePrefix() {
        val query = "The Last of Us S02E07"
        listOf(
            "THE LAST OF US S02E07 1080p WEB h264-GROUP",
            "The-Last-of-Us-S02E07-1080p-WEB",
            "Ｔｈｅ．Ｌａｓｔ．ｏｆ．Ｕｓ．Ｓ０２Ｅ０７．１０８０ｐ",
            "The.Last.of.Us.S02E07E08.1080p.WEB.h264-GROUP[EZTVx.to].mkv",
            "The.Last.of.Us.S02E07.720p.HDTV.x264-GROUP",
        ).forEach { title -> assertMatch(title, query, true) }
    }

    @Test
    fun theLastOfUsEpisodeQuery_rejectsOtherEpisodesOrSeasons() {
        val query = "The Last of Us S02E07"
        listOf(
            "The.Last.of.Us.S02E06.1080p.WEB.h264-GROUP",
            "The.Last.of.Us.S02E08.1080p.WEB.h264-GROUP",
            "The.Last.of.Us.S03E07.1080p.WEB.h264-GROUP",
            "The.Last.of.Us.S01E07.1080p.WEB.h264-GROUP",
            "The.Last.of.Us.S02.1080p.WEB.h264-GROUP",
        ).forEach { title -> assertMatch(title, query, false) }
    }

    @Test
    fun theLastOfUsTitleOnly_broadAndPreciseBothRequireAllContentWords() {
        val query = "The Last of Us"
        assertMatch("The.Last.of.Us.S02E07.1080p.WEB.h264-GROUP", query, true)
        // 阶段 27：broad 不再放宽为 OR。只有 last、缺 us 的标题在 broad / precise 下都不命中。
        assertMatch(lastShip, query, false, "Last Ship 只有 last，缺 us")
        assertMatch("The.Last.Leg.S01E01.1080p.WEB", query, false, "Last Leg 只有 last，缺 us")
        assertBroad("The.Last.Ship.S02E07.1080p.WEB.h264-GROUP", query, false, "broad 不再因 last 命中")
        assertPrecise("The.Last.Ship.S02E07.1080p.WEB.h264-GROUP", query, false)
        assertBroad("Last.Week.Tonight.S01E01.1080p.WEB", query, false, "broad 不再因 last 命中")
        assertPrecise("Last.Week.Tonight.S01E01.1080p.WEB", query, false)
        // 同时含 last 与 us 的标题仍然命中（us 作为独立 token）。
        assertMatch("Last.Us.S01E01.1080p.WEB", query, true, "last + us 都有")
        // House / Because / Other Bennet 不再被 the / us 子串误中。
        assertMatch(house, query, false)
        assertMatch(because, query, false)
        assertMatch(otherBennet, query, false)
    }

    @Test
    fun softOnlyBroad_requiresAllContentWords_sameAsPrecise() {
        val query = "slow horses"
        assertMatch(slowHorses, query, true)
        // 阶段 27：broad 不再因只共享 slow 就命中 Slow Cooking Show。
        assertBroad("Slow.Cooking.Show.S01E01.1080p.WEB.h264-GROUP", query, false, "缺 horses")
        assertPrecise("Slow.Cooking.Show.S01E01.1080p.WEB.h264-GROUP", query, false)
        assertBroad("Horses.S01E01.1080p.WEB", query, false, "缺 slow")
        assertPrecise("Horses.S01E01.1080p.WEB", query, false)
        assertMatch("Fast.And.Furious.2024.1080p.WEB", query, false)
        assertMatch("Horse.Racing.2024.1080p.WEB", query, false, "horse != horses")
        // 单 token 查询仍精确命中该 token（broad / precise 一致）。
        assertMatch("Slow.Cooking.Show.S01E01.1080p.WEB.h264-GROUP", "slow", true)
        assertMatch("Slow.Cooking.Show.S01E01.1080p.WEB.h264-GROUP", "speed", false)
        assertMatch("Speed.1994.1080p.WEB.h264-GROUP", "speed", true)
    }

    @Test
    fun broadWithHardToken_requiresEveryContentToken() {
        val query = "Slow Horses 1080p"
        assertMatch(slowHorses, query, true)
        assertMatch("Slow.Horses.S04E01.720p.WEB.h264-GROUP", query, false, "规格不符")
        assertMatch("Slow.Cooking.Show.S01E01.1080p.WEB.h264-GROUP", query, false, "缺 horses")
        assertMatch("Horses.S01E01.1080p.WEB.h264-GROUP", query, false, "缺 slow")
        assertMatch("Slow.Horses.S04E01.WEB.h264-GROUP", query, false, "缺 1080p")
    }

    @Test
    fun hardPresenceTurnsBroadIntoAllContent_forTitleWithStopwords() {
        val query = "The Last of Us 1080p"
        assertMatch(lastOfUs, query, true)
        assertMatch("The.Last.Ship.S02E07.1080p.WEB.h264-GROUP", query, false)
        assertMatch("House.S02E07.1080p.WEB", query, false)
        assertMatch("The.Last.of.Us.S02E07.720p.WEB", query, false)
    }

    @Test
    fun dune2024_requiresTitleAndYearInBothModes() {
        val query = "Dune 2024"
        assertMatch("Dune.2024.1080p.WEB.h264-GROUP", query, true)
        assertMatch("Dune.Part.Two.2024.2160p.WEB.h264-GROUP", query, true)
        assertMatch("Dune.2024.2160p.WEB", query, true)
        assertMatch("Dune.2021.1080p.WEB.h264-GROUP", query, false, "只有 Dune 2021")
        assertMatch("2024.1080p.WEB.h264-GROUP", query, false, "只有 2024 没有 dune")
        assertMatch("Dune.1080p.WEB.h264-GROUP", query, false, "只有 Dune 没有 2024")
    }

    @Test
    fun realSample_animalOddballs_countsStaySixAndTwo_inBothModes() {
        for (mode in MatchMode.entries) {
            val six = animalOddballsTitles.filter { EztvMatcher.matches(it, "Animal Oddballs S01E02", mode) }
            assertEquals("$mode：Animal Oddballs S01E02 应保持 6 条（阶段 26 实测）", 6, six.size)
            val two = animalOddballsTitles.filter { EztvMatcher.matches(it, "Animal Oddballs S01E02 1080p", mode) }
            assertEquals("$mode：Animal Oddballs S01E02 1080p 应保持 2 条（阶段 26 实测）", 2, two.size)
            assertTrue("$mode：只保留含 1080p 的两条", two.all { it.contains("1080p") })
        }
        // 同一批标题里不相关的记录仍不命中。
        assertMatch("Animal.Oddballs.S01E03.1080p.WEB.h264-GROUP", "Animal Oddballs S01E02", false)
        assertMatch("Other.Show.S01E02.1080p.WEB.h264-GROUP", "Animal Oddballs S01E02", false)
    }

    @Test
    fun broadAndPrecise_areEquivalent_forContentTokenMatching() {
        val titles = listOf(
            lastOfUs, lastShip, slowHorses,
            "The.Last.Leg.S01E01.1080p.WEB",
            "Last.Week.Tonight.S01E01.1080p.WEB",
            "Slow.Cooking.Show.S01E01.1080p.WEB.h264-GROUP",
            "Speed.1994.1080p.WEB.h264-GROUP",
            house, because, otherBennet,
            "Dune.2024.1080p.WEB.h264-GROUP", "Dune.2021.1080p.WEB.h264-GROUP",
            "Of.Mice.2024.1080p.WEB", "Of.And.Mice.2024.1080p.WEB",
            "The.Show.S01E01.1080p.WEB", "The.A.Show.S01E01.1080p.WEB",
            "三体.S01E01.1080p.WEB", "三体前传.S01E01.1080p.WEB",
            "Animal Oddballs S01E02 1080p HEVC x265-MeGusta EZTV",
        )
        val queries = listOf(
            "The Last of Us", "The Last of Us S02E07", "slow horses", "speed",
            "Dune 2024", "the a", "of and", "us", "the", "三体 前传",
            "Animal Oddballs S01E02", "Animal Oddballs S01E02 1080p", "",
        )
        for (title in titles) for (query in queries) {
            assertEquals(
                "阶段 27 broad 与 precise 必须一致 title=[$title] query=[$query]",
                EztvMatcher.matches(title, query, MatchMode.PRECISE),
                EztvMatcher.matches(title, query, MatchMode.BROAD),
            )
        }
    }

    @Test
    fun yearToken_matchesOnlyAsExactFourDigitToken() {
        assertMatch("Show.2024.1080p.WEB", "2024", true)
        assertMatch("Show.20245.1080p.WEB", "2024", false)
        assertMatch("Show.2024.1080p.WEB", "202", false)
        assertMatch("Show.2024.1080p.WEB", "2024 1080p", true)
        assertMatch("Show.2024.720p.WEB", "2024 1080p", false)
        assertMatch("Show.2024.1080p.WEB", "2024 1080i", false)
    }

    @Test
    fun specQuery_1080p_matchesOnlyExactSpecToken() {
        val query = "1080p"
        assertMatch("Show.1080p.WEB.h264-GROUP", query, true)
        assertMatch("Show.1080P.WEB.h264-GROUP", query, true)
        assertMatch("Show.１０８０ｐ.WEB.h264-GROUP", query, true)
        assertMatch("Show.1080p60.WEB.h264-GROUP", query, false)
        assertMatch("Show.1080i.WEB.h264-GROUP", query, false)
        assertMatch("Show.720p.WEB.h264-GROUP", query, false)
        assertMatch("Show.1080.WEB.h264-GROUP", query, false)
    }

    @Test
    fun multipleHardSpecs_allRequiredInBroadAndPrecise() {
        val query = "1080p WEB"
        assertMatch("Show.S01E01.1080p.WEB-DL.h264-GROUP", query, true)
        assertMatch("Show.S01E01.1080p.WEB-DL.HEVC-GROUP", query, true)
        assertMatch("Show.S01E01.1080p.BluRay.x264-GROUP", query, false)
        assertMatch("Show.S01E01.720p.WEB-DL.h264-GROUP", query, false)
    }

    @Test
    fun seasonQuery_s02_matchesBareSeasonAndEpisodeTokens() {
        val query = "S02"
        assertMatch(lastOfUs, query, true)
        assertMatch("Show.S02.1080p.WEB.h264-GROUP", query, true)
        assertMatch("Show.S02E07E08.1080p.WEB.h264-GROUP", query, true)
        assertMatch("SHOW.S02E07.1080P.WEB", query, true)
        assertMatch("Show.S03E01.1080p.WEB.h264-GROUP", query, false)
        assertMatch("Show.S020.1080p.WEB.h264-GROUP", query, false)
        assertMatch("Show.S02X.1080p.WEB", query, false)
    }

    @Test
    fun stopwordsIgnoredWithSeasonHard_requiresSeasonOnly() {
        val query = "The Last of Us S02"
        assertMatch(lastOfUs, query, true)
        assertMatch("The.Last.of.Us.S03E01.1080p.WEB", query, false)
        assertMatch(otherBennet, query, false)
    }

    @Test
    fun episodeQuery_s02e07_matchesExactAndMultiEpisodePrefix_notSiblingEpisodes() {
        val query = "S02E07"
        assertMatch(lastOfUs, query, true)
        assertMatch("Show.S02E07E08.1080p.WEB.h264-GROUP", query, true)
        assertMatch("Show.S02E070.1080p.WEB.h264-GROUP", query, true)
        assertMatch("SHOW.S02E07.1080P.WEB", query, true)
        assertMatch("Show.S02E06.1080p.WEB.h264-GROUP", query, false)
        assertMatch("Show.S02E08.1080p.WEB.h264-GROUP", query, false)
        assertMatch("Show.S02.1080p.WEB.h264-GROUP", query, false)
        // 零填充不同的集数 token 不相等：规则是精确/前缀，不做数值归一化。
        assertMatch("Show.S02E07.1080p.WEB.h264-GROUP", "S02E7", false)
    }

    @Test
    fun alternativeEpisodeToken_1x02_matchesExactAndPrefix() {
        val query = "1x02"
        assertMatch("Show.1x02.1080p.WEB.h264-GROUP", query, true)
        assertMatch("Show.1x02x03.1080p.WEB.h264-GROUP", query, true)
        assertMatch("Show.01x02.1080p.WEB.h264-GROUP", query, false)
        assertMatch("Show.1x03.1080p.WEB.h264-GROUP", query, false)
    }

    /* ============================== 停用词与子串陷阱 ============================== */

    @Test
    fun usToken_isExactTokenMatch_neverSubstringOfHouseOrBecause() {
        val query = "us"
        assertMatch(lastOfUs, query, true)
        assertMatch(house, query, false)
        assertMatch(because, query, false)
        assertMatch("The.Usual.Suspects.S01E01.1080p.WEB", query, false)
        assertMatch(otherBennet, query, false)
        assertMatch("The.House.of.Us.S01E01.1080p.WEB", query, true)
        assertMatch("US.S01E01.1080p.WEB", "US", true)
    }

    @Test
    fun theToken_onlyStopword_isSoftToken_andNeverSubstringOfOther() {
        val query = "the"
        assertMatch("The.Last.of.Us.S02E07.1080p.WEB", query, true)
        assertMatch("Other.Bennet.Sister.S01E03.1080p.WEB", query, false)
        assertMatch(otherBennet, query, true, "The.Other... 有独立 token the")
        assertMatch(because, query, false)
        assertMatch("Mother.S01E01.1080p.WEB", query, false)
        assertMatch("THE.S01E01.1080p.WEB", "THE", true)
    }

    @Test
    fun allStopwordQuery_isTreatedAsOrdinarySoftTokens_allRequired() {
        val query = "the a"
        // 阶段 27：全部是停用词时按普通 SOFT 内容 token 处理，broad 也要求 the 与 a 同时命中。
        assertBroad("The.Show.S01E01.1080p.WEB", query, false, "缺 a")
        assertPrecise("The.Show.S01E01.1080p.WEB", query, false)
        assertBroad("A.Show.S01E01.1080p.WEB", query, false, "缺 the")
        assertPrecise("A.Show.S01E01.1080p.WEB", query, false)
        assertMatch("The.A.Show.S01E01.1080p.WEB", query, true)
        assertMatch("Other.Show.S01E01.1080p.WEB", query, false)
        // 全部是停用词：按普通 SOFT，broad 与 precise 均要求全部命中（不再任一命中）。
        assertBroad("Of.Mice.2024.1080p.WEB", "of and", false, "缺 and")
        assertPrecise("Of.Mice.2024.1080p.WEB", "of and", false)
        assertMatch("Of.And.Mice.2024.1080p.WEB", "of and", true)
        assertMatch("Of.Mice.2024.1080p.WEB", "the a", false)
    }

    @Test
    fun ignoredStopwords_doNotCountTowardBroadMatch() {
        val query = "the house"
        assertMatch("The.Other.Show.S01E01.1080p.WEB", query, false)
        assertMatch("The.Show.S01E01.1080p.WEB", query, false)
        assertMatch("House.S01E01.1080p.WEB", query, true)
    }

    @Test
    fun emptyOrTokenlessQuery_alwaysMatches() {
        val title = "Any.Title.S01E01.1080p"
        for (query in listOf("", "   ", "\t\n", "...", "---", "[](){}", "·。·", "!!! ???")) {
            assertMatch(title, query, true)
            assertMatch("", query, true)
        }
        assertMatch("", "the", false, "非空查询遇到空标题不应无条件放行")
    }

    /* ============================== CJK / 季集前缀 ============================== */

    @Test
    fun cjkToken_matchesByNormalizedTitleContains() {
        assertMatch("三体.2024.S01E01.1080p.WEB", "三体", true)
        assertMatch("三体前传.S01E01.1080p.WEB", "三体", true)
        assertMatch("其他剧.S01E01.1080p.WEB", "三体", false)
        assertMatch("ワンピース.第1000話.1080p.WEB", "ワンピース", true)
        assertMatch("오징어게임.S01E01.1080p.WEB", "오징어게임", true)
        assertMatch("三体.2024.S01E01.1080p.WEB", "三体 2024", true)
        assertMatch("三体.2024.S01E01.1080p.WEB", "三体 2025", false)
    }

    @Test
    fun cjkWithHardToken_requiresCjkContainsAndHardMatch() {
        val query = "三体 S02E07"
        assertMatch("三体.S02E07.1080p.WEB", query, true)
        assertMatch("三体前传.S02E07.1080p.WEB", query, true)
        assertMatch("三体.S02E08.1080p.WEB", query, false)
        assertMatch("其他剧.S02E07.1080p.WEB", query, false)
    }

    @Test
    fun cjkOnlyBroad_requiresAllTokens_sameAsPrecise() {
        val query = "三体 前传"
        assertMatch("三体前传.S01E01.1080p.WEB", query, true)
        assertBroad("三体.S01E01.1080p.WEB", query, false, "缺 前传")
        assertPrecise("三体.S01E01.1080p.WEB", query, false)
        assertBroad("前传.S01E01.1080p.WEB", query, false, "缺 三体")
        assertMatch("其他剧.S01E01.1080p.WEB", query, false)
    }

    /* ============================== BtRepository 接线契约（源码扫描） ============================== */

    @Test
    fun repository_eztvDispatchesWithMatchMode() {
        val repo = readRepository()
        assertTrue(
            "searchSource 的 eztv 分支必须把 mode 传给 searchEztv",
            repo.contains("\"eztv\" -> searchEztv(client, q, mode)"),
        )
        assertFalse(
            "不得再调用不带 mode 的旧签名",
            repo.contains("\"eztv\" -> searchEztv(client, q)"),
        )
        // 其它分支保持原样（抽查）。
        assertTrue(repo.contains("\"clm\" -> searchClm(client, q, mode, mirrors)"))
        assertTrue(repo.contains("\"animes\" -> searchAnimes(client, q)"))
    }

    @Test
    fun repository_searchEztv_usesUnifiedMatcher_andDropsLegacyPrefilter() {
        // 去掉注释后再扫描，避免说明「已移除旧 broadMatchScore 预过滤」的注释被误判为残留代码。
        val fn = stripKotlinComments(extractFunction(readRepository(), "private fun searchEztv("))
        assertTrue(
            "searchEztv 必须接收 MatchMode",
            fn.contains("private fun searchEztv(client: OkHttpClient, query: String, mode: MatchMode)"),
        )
        assertTrue(
            "EZTV 本地过滤必须委托统一纯 Kotlin 匹配器",
            fn.contains("EztvMatcher.matches(title, query, mode)"),
        )
        assertFalse("旧 broadMatchScore 预过滤必须移除", fn.contains("broadMatchScore"))
        assertFalse("不得在 EZTV 分支另起 isPreciseMatch 过滤", fn.contains("isPreciseMatch"))
        assertFalse("旧 hasQuery + broadMatchScore 短路不得回归", fn.contains("hasQuery"))
        assertTrue(
            "EZTV 接口 URL 保持不变",
            fn.contains("https://eztvx.to/api/get-torrents?limit=100&page=1"),
        )
    }

    @Test
    fun repository_otherSourcesKeepLegacyBroadScore_andGlobalPreciseExit() {
        val repo = readRepository()
        val broadCalls = Regex("HashAndFormat\\.broadMatchScore\\(").findAll(repo).count()
        assertEquals("仅其它来源保留 2 处 broadMatchScore 调用", 2, broadCalls)
        assertTrue(repo.contains("items.filter { HashAndFormat.broadMatchScore(it.title, query) > 0 }"))
        assertTrue(repo.contains("result.filter { HashAndFormat.broadMatchScore(it.title, query) > 0 }"))
        assertTrue(
            "searchSource 出口的全局 precise 过滤保留",
            repo.contains("safeItems.filter { item -> HashAndFormat.isPreciseMatch(item.title, q) }"),
        )
        // HashAndFormat 的既有匹配函数保持不动（EZTV 不改变其它来源语义）。
        val hash = readSource("HashAndFormat.kt")
        assertTrue(hash.contains("fun isPreciseMatch(title: String, query: String): Boolean"))
        assertTrue(hash.contains("fun broadMatchScore(title: String, query: String): Int"))
        assertTrue(hash.contains("fun isRelevantItem(title: String, query: String, mode: MatchMode): Boolean"))
    }

    @Test
    fun eztvMatcher_source_isAndroidRegexCompatible() {
        val raw = readSource("EztvMatcher.kt")
        val code = stripKotlinComments(raw)
        assertTrue("必须 NFKC 归一化", raw.contains("Normalizer.Form.NFKC"))
        assertTrue("必须 Locale.ROOT 小写", raw.contains("Locale.ROOT"))
        assertTrue("按 Unicode 字母/数字切分", code.contains("\\p{L}") && code.contains("\\p{N}"))
        // CJK 范围（中日韩）必须显式覆盖，且源码不使用 Android Pattern 不支持的 flag。
        for (range in listOf("\\u3400", "\\u9fff", "\\u3040", "\\u30ff", "\\uac00", "\\ud7af")) {
            assertTrue("缺少 CJK 范围 $range", raw.contains(range))
        }
        for (flag in listOf("(?U)", "(?u)", "(?c)", "UNICODE_CHARACTER_CLASS", "CANON_EQ")) {
            assertFalse("Android 不支持的 regex flag：$flag", code.contains(flag))
        }
    }

    /* ============================== 断言与源码定位辅助 ============================== */

    private fun assertBroad(title: String, query: String, expected: Boolean, hint: String = "") {
        val actual = EztvMatcher.matches(title, query, MatchMode.BROAD)
        val msg = "BROAD ${if (hint.isEmpty()) "" else "[$hint] "}title=[$title] query=[$query]"
        if (expected) assertTrue(msg, actual) else assertFalse(msg, actual)
    }

    private fun assertPrecise(title: String, query: String, expected: Boolean, hint: String = "") {
        val actual = EztvMatcher.matches(title, query, MatchMode.PRECISE)
        val msg = "PRECISE ${if (hint.isEmpty()) "" else "[$hint] "}title=[$title] query=[$query]"
        if (expected) assertTrue(msg, actual) else assertFalse(msg, actual)
    }

    private fun assertMatch(title: String, query: String, expected: Boolean, hint: String = "") {
        assertBroad(title, query, expected, hint)
        assertPrecise(title, query, expected, hint)
    }

    private fun readRepository(): String = readSource("BtRepository.kt")

    private fun readSource(fileName: String): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/$fileName").readText(Charsets.UTF_8)

    /** 从 [fromIndex] 起（含）第一个 '{' 开始，返回与之匹配的花括号块内容（含首尾花括号）。 */
    private fun braceBlock(source: String, fromIndex: Int): String {
        val open = source.indexOf('{', fromIndex)
        require(open >= 0) { "找不到 '{'：fromIndex=$fromIndex" }
        var depth = 0
        var i = open
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(open, i + 1)
                }
            }
            i++
        }
        error("花括号未闭合：fromIndex=$fromIndex")
    }

    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val block = braceBlock(source, start)
        val blockStart = source.indexOf(block, start)
        return source.substring(start, blockStart + block.length)
    }

    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }

    /**
     * 源码定位兼容手动 JUnitCore 从模块目录（bt-search-android）或仓库根目录（A:\DSH默认工作区）运行，
     * 以及 Gradle 单测（app）的工作目录。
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
}
