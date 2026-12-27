package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.MatchMode
import java.text.Normalizer
import java.util.Locale

/**
 * 阶段 25 建立、阶段 27 收紧 broad：EZTV 本地匹配统一规则
 * （与插件 sources.js 的 eztvQueryMatches、桌面 server.py 的 _eztv_match 对齐）。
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
 * 5. 阶段 27：broad 与 precise 在 matcher 内一致 —— 所有内容 token（HARD + SOFT，即忽略停用词后的
 *    全部 token）都必须命中；删除「无 HARD 时任一个 SOFT 命中」的 OR 分支。`The Last of Us` 不再借
 *    `last` 命中 `The Last Ship` / `The Last Leg`，`slow horses` 不再命中 `Slow Cooking Show`。
 *    空查询 / 全停用词回退、含 HARD 的查询与单 token 查询语义不变；未知 mode 同样按 AND 判定。
 *    全局 precise 过滤（searchSource 出口）保持不变。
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
        /** HARD + SOFT，即 precise / broad 都必须全部命中的内容 token。 */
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
     * - broad（阶段 27 起与 precise 一致）：所有内容 token（HARD + SOFT）必须命中，不再有 OR 分支。
     * - 整条查询都是停用词时，它们全部按普通 SOFT 内容 token 处理，同样要求全部命中。
     */
    fun matches(title: String, query: String, mode: MatchMode): Boolean {
        val plan = classify(query)
        if (plan.tokens.isEmpty()) return true
        val normalizedTitle = normalize(title)
        val titleTokens = TOKEN_REGEX.findAll(normalizedTitle).map { it.value }.toSet()
        val matchesToken: (String) -> Boolean = { token ->
            tokenMatchesTitle(token, titleTokens, normalizedTitle)
        }
        // 阶段 27：broad 与 precise 在 matcher 内收敛为同一条 AND 判定（HARD + SOFT 全部内容 token），
        // 不再有「无 HARD 时任一 SOFT 命中即可」的 OR 分支；两种（及任何未来）mode 都不会放宽到 OR。
        return when (mode) {
            MatchMode.PRECISE, MatchMode.BROAD -> plan.content.all(matchesToken)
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
