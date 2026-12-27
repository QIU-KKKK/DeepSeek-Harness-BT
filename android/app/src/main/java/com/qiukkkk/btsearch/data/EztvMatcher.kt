package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.MatchMode
import java.text.Normalizer
import java.util.Locale

/**
 * 阶段 25：EZTV 本地匹配统一规则（与插件 sources.js 的 eztvQueryMatches、桌面 server.py 的 _eztv_match 对齐）。
 *
 * EZTV API 会忽略关键词、只返回最新 100 条，因此必须先在本地过滤。旧实现把所有查询 token 当核心词做
 * 子串 OR 匹配，`The Last of Us` 中的 `the`/`us` 会命中 `The Other Bennet Sister`、`House`、`Because`
 * 等大量无关剧集。这里按「HARD 强约束 + SOFT 片名内容词 + 停用词」重写：
 *
 * 1. NFKC + lowercase；按 Unicode 字母/数字连续段切分（点/连字符/括号/下划线等都是分隔符）。
 * 2. 停用词只在查询还有内容词时忽略；整条查询都是停用词时，全部按普通 SOFT 词处理。
 * 3. HARD：年份、季、集数、技术规格；其余内容词是 SOFT。
 * 4. 普通 token 与标题 token 精确相等（不做子串匹配，避免 us→house、the→other）；
 *    含 CJK 的 token 做标题归一化字符串 contains；季 token 可命中 SxxExx；集数 token 可命中多集前缀。
 * 5. precise 要求所有内容 token 命中；broad 在存在 HARD 时也要求全部命中，否则任一 SOFT 命中即可。
 *
 * 只使用 Kotlin/Java 默认正则语法（`\p{L}`/`\p{N}` 字符类），不依赖 Android 不支持的 `(?U)` 等内联 flag。
 */
object EztvMatcher {

    /** 仅在查询还有其它内容词时忽略的英文虚词；不包含 us / it / last 等可能承载片名语义的词。 */
    val STOPWORDS: Set<String> = setOf(
        "the", "a", "an", "of", "and", "or", "to", "in", "on", "at", "for", "from", "with", "by",
        "vs", "v", "feat", "ft",
    )

    /** 技术/规格 HARD 标签（已是小写归一化形态；查询 token 同样先归一化再比对）。 */
    val HARD_TAGS: Set<String> = setOf(
        "480p", "576p", "720p", "1080p", "1080i", "2160p", "4k", "uhd", "hdr", "hdr10", "dv", "dovi",
        "x264", "x265", "h264", "h265", "hevc", "avc", "av1", "10bit", "8bit", "web", "webrip", "webdl",
        "bluray", "bdrip", "bdremux", "remux", "hdtv", "dvdrip", "aac", "ac3", "eac3", "dts", "truehd",
        "atmos", "mp4", "mkv", "avi", "flac", "mp3", "proper", "repack", "extended", "unrated", "internal", "dl",
    )

    private val YEAR_REGEX = Regex("^(19|20)\\d{2}$")
    private val SEASON_REGEX = Regex("^s\\d{1,2}$")
    private val EPISODE_REGEX = Regex("^s\\d{1,2}e\\d{1,3}$")
    private val X_EPISODE_REGEX = Regex("^\\d{1,2}x\\d{1,2}$")
    // 显式 Unicode 字母/数字连续段；不用 (?U) / UNICODE_CHARACTER_CLASS（Android 的 Pattern 不支持）。
    private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}]+")

    /** 查询 token 分类结果：全部去重保序；[ignored] 是「因已有内容词而被忽略」的停用词。 */
    data class QueryPlan(
        val tokens: List<String>,
        val hard: List<String>,
        val soft: List<String>,
        val ignored: List<String>,
    ) {
        /** HARD + SOFT，即必须参与匹配判定的内容 token。 */
        val content: List<String> get() = hard + soft
    }

    /** NFKC + lowercase；保留标点/空白，供 CJK token 的 contains 匹配使用。 */
    fun normalize(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    /**
     * 归一化并按 Unicode 字母/数字连续段切分 token；去重保序。
     * 例：`The.Last.of.Us.S02E07.1080p.WEB.h264-ETHEL[EZTVx.to].mkv`
     * → the,last,of,us,s02e07,1080p,web,h264,ethel,eztvx,to,mkv。
     */
    fun tokenize(raw: String): List<String> =
        TOKEN_REGEX.findAll(normalize(raw)).map { it.value }.distinct().toList()

    /** 查询分类：年份/集数/季/技术规格 → HARD；其余内容词 → SOFT；停用词按是否有内容词决定忽略或降为 SOFT。 */
    fun classify(query: String): QueryPlan {
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return QueryPlan(emptyList(), emptyList(), emptyList(), emptyList())
        val hasContentWord = tokens.any { it !in STOPWORDS }
        val hard = ArrayList<String>()
        val soft = ArrayList<String>()
        val ignored = ArrayList<String>()
        for (token in tokens) {
            if (hasContentWord && token in STOPWORDS) {
                ignored.add(token)
                continue
            }
            if (isHardToken(token)) hard.add(token) else soft.add(token)
        }
        return QueryPlan(tokens, hard, soft, ignored)
    }

    /** 单 token 是否属于 HARD（年份 / 季 / 集数 / 技术规格）。 */
    fun isHardToken(token: String): Boolean =
        YEAR_REGEX.matches(token) ||
            SEASON_REGEX.matches(token) ||
            EPISODE_REGEX.matches(token) ||
            X_EPISODE_REGEX.matches(token) ||
            token in HARD_TAGS

    /**
     * 统一 EZTV 匹配入口。
     *
     * - 空查询 / 无 token（含只有标点）→ true，不误伤调用方。
     * - precise：所有内容 token 必须命中。
     * - broad：存在 HARD 时所有内容 token 必须命中；否则任一 SOFT 命中即可（保留广泛模式的宽松语义）。
     */
    fun matches(title: String, query: String, mode: MatchMode): Boolean {
        val plan = classify(query)
        if (plan.tokens.isEmpty()) return true
        val normalizedTitle = normalize(title)
        val titleTokens = TOKEN_REGEX.findAll(normalizedTitle).map { it.value }.toSet()
        val matchesToken: (String) -> Boolean = { token ->
            tokenMatchesTitle(token, titleTokens, normalizedTitle)
        }
        return when (mode) {
            MatchMode.PRECISE -> plan.content.all(matchesToken)
            MatchMode.BROAD -> if (plan.hard.isNotEmpty()) {
                plan.content.all(matchesToken)
            } else {
                plan.soft.any(matchesToken)
            }
        }
    }

    /** 单 token 与标题的匹配规则（供 [matches] 使用，单独公开便于三端规则逐条核对）。 */
    fun tokenMatchesTitle(token: String, titleTokens: Set<String>, normalizedTitle: String): Boolean {
        if (containsCjk(token)) return normalizedTitle.contains(token)
        if (SEASON_REGEX.matches(token)) {
            // S02 命中标题里的独立 S02，以及 S02E07 / S02E07E08 这类季集 token。
            return titleTokens.any { it == token || it.startsWith(token + "e") }
        }
        if (EPISODE_REGEX.matches(token) || X_EPISODE_REGEX.matches(token)) {
            // S02E07 精确命中，也命中 S02E07E08 这类多集前缀 token；1x02 同理。
            return titleTokens.any { it == token || it.startsWith(token) }
        }
        // 普通 Latin/数字 token、年份、规格标签：只做精确 token 相等，绝不做子串匹配。
        return token in titleTokens
    }

    private fun containsCjk(token: String): Boolean =
        token.any { ch ->
            ch in '\u3400'..'\u9fff' || ch in '\u3040'..'\u30ff' || ch in '\uac00'..'\ud7af'
        }
}
