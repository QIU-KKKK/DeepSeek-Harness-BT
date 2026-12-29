package com.qiukkkk.btsearch.data

/**
 * 阶段 89：TokyoTosho RSS 响应有效性判定（纯函数，JVM 可单测）。
 *
 * 2026-12-29 实测：查询无结果时站点返回 **HTTP 200 但正文只有 RSS 尾部** `</channel> </rss>`
 * （17 字节，缺少开头的 `<rss>` / `<item>`）。旧的三端校验都要求响应含 `<rss` 或 `<item>`，
 * 于是把合法空结果当成「非 RSS」错误，用户搜不到结果时会看到红色的「源不可用」。
 *
 * 规则：
 *  - 含 `<rss` 或 `<item>` → 正常 RSS；
 *  - 含 `<html`（且没有 RSS 标记）→ 拦截页/错误页，判为无效；
 *  - 否则只要含 `</rss>` 或 `</channel>` → 合法空结果；
 *  - 其余（空串、任意垃圾）→ 无效。
 */
object TokyoToshoRssPolicy {

    private val RSS_HEAD = Regex("<(?:rss|item)[\\s>]", RegexOption.IGNORE_CASE)
    private val RSS_TAIL = Regex("</(?:rss|channel)>", RegexOption.IGNORE_CASE)
    private val HTML_PAGE = Regex("<html[\\s>]", RegexOption.IGNORE_CASE)

    /** 响应是否为可接受的 TokyoTosho RSS（含零结果时只返回尾部的响应）。 */
    fun looksLikeRss(text: String?): Boolean {
        val body = text.orEmpty()
        if (body.isBlank()) return false
        if (RSS_HEAD.containsMatchIn(body)) return true
        if (HTML_PAGE.containsMatchIn(body)) return false
        return RSS_TAIL.containsMatchIn(body)
    }

    /** 是否为零结果的合法空 RSS（只有尾部、没有任何条目，不能交给 XML 解析）。 */
    fun isEmptyRss(text: String?): Boolean {
        val body = text.orEmpty()
        if (body.isBlank()) return false
        if (RSS_HEAD.containsMatchIn(body)) return false
        if (HTML_PAGE.containsMatchIn(body)) return false
        return RSS_TAIL.containsMatchIn(body)
    }
}
