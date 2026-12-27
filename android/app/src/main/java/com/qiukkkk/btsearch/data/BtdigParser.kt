package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem

/**
 * 阶段 37：BTDig 搜索结果 HTML 的纯 Kotlin 解析器（不依赖 Android / 网络，可 JVM 单测）。
 *
 * 结果页（clearnet 与官方 onion 同一套模板）：
 *  - 每条结果是 `div.one_result`；
 *  - 标题 `.torrent_name`、磁力 `href="magnet:?xt=urn:btih:..."`、大小 `.torrent_size`、
 *    文件数 `.torrent_files`、详情链接在标题的 `<a href>`（onion 页为 onion 绝对地址或站内相对地址）。
 *
 * 字段语义保持 Android 既有 BTDig 分支：
 *  - id = `btdig:<规范化 40 位小写 hex>`，同 hash 去重保留首次出现；
 *  - magnet 为上游完整 magnet（dn 与全部 tracker 保留，仅做单遍 HTML 实体解码，如 `&amp;` → `&`）；
 *  - size 用既有 [HashAndFormat.parseSize]；type 用既有 [HashAndFormat.normalizeCategory]；
 *  - provider 与源名一致（btdig，阶段38 对齐插件/桌面）；createdAt / seeders / leechers / torrent
 *    保持 null（BTDig 不提供）。
 *  - 新增 href（下载原始 href 后按实际成功入口归一）与 fileCount（`.torrent_files` 整数）。
 *
 * 页面区分：
 *  - 验证页 → [SourceChallenges.BTDIG_CHALLENGE_MESSAGE]；
 *  - 合法 0 结果页（如真实 onion 页 `0 개의 결과가 있습니다`、常见 `No results found`）→ 空列表；
 *  - 其余无结果结构的页面、正文为空、或有结果块但全部无法解析 → `BTDig 返回异常页面`；
 *  - 无结果标记但命中限流文案的 HTTP 200 页面 → 既有 BTDig 限流文案。
 */
object BtdigParser {

    const val SOURCE = "btdig"
    const val ANOMALY_MESSAGE = "BTDig 返回异常页面"

    /** 与旧实现相同的块边界：从 one_result 开始，到下一条 one_result 或页尾。 */
    val BLOCK_RE = Regex("(?is)<div[^>]*class=[\"'][^\"']*one_result[^\"']*[\"'][^>]*>(.*?)(?=<div[^>]*class=[\"'][^\"']*one_result|$)")
    val NAME_RE = Regex("(?is)class=[\"'][^\"']*torrent_name[^\"']*[\"'][^>]*>(.*?)</div>")
    val SIZE_RE = Regex("(?is)class=[\"'][^\"']*torrent_size[^\"']*[\"'][^>]*>(.*?)</span>")
    val FILES_RE = Regex("(?is)class=[\"'][^\"']*torrent_files[^\"']*[\"'][^>]*>(.*?)</span>")
    private val MAGNET_HREF_RE = Regex("(?is)href=[\"'](magnet:\\?[^\"']+)[\"']")
    private val MAGNET_TEXT_RE = Regex("(?i)magnet:\\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\"'\\s<>]*")
    private val ANCHOR_HREF_RE = Regex("(?is)<a[^>]+href=[\"']([^\"']+)[\"']")
    private val TAG_RE = Regex("<[^>]+>")

    /** 合法 0 结果页的结果计数文案（仅在没有结果块 / magnet 时判断）。 */
    private val ZERO_RESULT_RE = Regex(
        "(?i)(" +
            "no results(?: found)?|nothing found|没有找到|未找到|找不到|无结果|" +
            "結果が見つかりません|該当する結果はありません|" +
            "\\b0\\s*(?:개의\\s*결과|results?|résultats?|resultados?|risultati|wyniki|ergebnisse|resultaten|" +
            "výsledk\\w*|результат\\w*|kết quả)|" +
            "0\\s*条(?:结果|记录)?|找到\\s*0\\s*(?:条|个|個)" +
            ")"
    )

    /** HTTP 200 的限流提示页（无结果标记时才判断）。 */
    private val RATE_LIMIT_RE = Regex("(?i)(too many requests|rate[\\s_-]*limit|触发限流)")

    private fun cleanHtmlText(raw: String): String =
        HashAndFormat.normalizeTitle(HashAndFormat.decodeHtmlEntities(TAG_RE.replace(raw, " ")))

    /**
     * 把上游详情 href 归一到本次实际入口 [baseUrl]：
     *  - 站内相对路径 `/...` → base + path；
     *  - btdig.com（含子域）或官方 onion（含语言子域）的绝对地址 → 换成 base + path；
     *  - 其它域名 / 非 http(s) / magnet → null（不把第三方或垃圾链接写进结果）。
     */
    fun resolveHref(rawHref: String?, baseUrl: String): String? {
        val href = rawHref?.trim().orEmpty()
        if (href.isEmpty()) return null
        val base = baseUrl.trimEnd('/')
        // 协议相对 URL（//host/...）一律丢弃，尤其 //evil.example 不能被当成本站相对路径拼接。
        if (href.startsWith("//")) return null
        if (href.startsWith("/")) return base + href
        val lower = href.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val rest = href.substringAfter("://")
        val slash = rest.indexOf('/')
        val authority = if (slash >= 0) rest.substring(0, slash) else rest
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
        val official = host == BtdigRoute.ONION_HOST || host.endsWith("." + BtdigRoute.ONION_HOST) ||
            host == BtdigRoute.CLEARNET_HOST || host.endsWith("." + BtdigRoute.CLEARNET_HOST)
        if (!official) return null
        val path = if (slash >= 0) rest.substring(slash) else "/"
        return base + path
    }

    /** 解析 BTDig 搜索结果 HTML。[baseUrl] 应由 [BtdigRoute.baseUrlForProxy] / [BtdigRoute.baseUrlFor] 给出。 */
    fun parse(html: String?, baseUrl: String = BtdigRoute.CLEARNET_BASE): List<BtItem> {
        val raw = html.orEmpty()
        if (raw.isBlank()) throw IllegalStateException(ANOMALY_MESSAGE)
        SourceChallenges.throwIfBtDigChallengePage(raw)

        val blocks = BLOCK_RE.findAll(raw).toList()
        if (blocks.isEmpty()) {
            if (ZERO_RESULT_RE.containsMatchIn(raw)) return emptyList()
            if (RATE_LIMIT_RE.containsMatchIn(raw)) throw IllegalStateException(NetworkPolicy.BTDIG_RATE_LIMIT_MESSAGE)
            throw IllegalStateException(ANOMALY_MESSAGE)
        }

        val seen = HashSet<String>()
        val items = ArrayList<BtItem>()
        for (block in blocks) {
            val snippet = block.groupValues[1]
            val nameBlock = NAME_RE.find(snippet)
            val title = nameBlock?.groupValues?.get(1)?.let { cleanHtmlText(it) }
                ?.takeIf { it.isNotBlank() }
                ?: continue
            val magnet = MAGNET_HREF_RE.find(snippet)?.groupValues?.get(1)
                ?.let { HashAndFormat.decodeHtmlEntities(it).trim() }
                ?.takeIf { it.isNotEmpty() }
                ?: MAGNET_TEXT_RE.find(snippet)?.value?.let { HashAndFormat.decodeHtmlEntities(it).trim() }
                ?: continue
            val hash = HashAndFormat.infoHashOf(magnet) ?: continue
            if (!seen.add(hash)) continue

            val sizeText = SIZE_RE.find(snippet)?.groupValues?.get(1)?.let { cleanHtmlText(it) }
            val size = HashAndFormat.parseSize(sizeText)
            val fileCount = FILES_RE.find(snippet)?.groupValues?.get(1)
                ?.let { cleanHtmlText(it).filter { ch -> ch.isDigit() } }
                ?.takeIf { it.isNotEmpty() }
                ?.toIntOrNull()
            val rawHref = nameBlock?.let { ANCHOR_HREF_RE.find(it.value)?.groupValues?.get(1) }
                ?: ANCHOR_HREF_RE.find(snippet)?.groupValues?.get(1)
            val href = rawHref?.let { HashAndFormat.decodeHtmlEntities(it) }
                ?.let { resolveHref(it, baseUrl) }

            items.add(
                BtItem(
                    id = "$SOURCE:$hash",
                    title = title,
                    source = SOURCE,
                    provider = SOURCE,
                    sources = listOf(SOURCE),
                    type = HashAndFormat.normalizeCategory("", title),
                    size = size,
                    magnet = magnet,
                    href = href,
                    infoHash = hash,
                    fileCount = fileCount,
                )
            )
        }
        // 有 one_result 外壳但没有任何可解析条目时，不能静默当作 0 结果。
        if (items.isEmpty()) throw IllegalStateException(ANOMALY_MESSAGE)
        return items
    }
}
