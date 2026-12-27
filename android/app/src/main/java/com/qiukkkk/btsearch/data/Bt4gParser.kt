package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem

/**
 * 阶段 31：BT4G RSS → BtItem 的纯 Kotlin 解析器（JVM 可单测，不依赖 android/okhttp）。
 *
 * 真实 description 结构为 `title<br>size<br>format<br>hash`。parts 遍历顺序与语义对齐插件
 * `parseBt4gRss` / 桌面 `src_bt4g`：
 *  - hash：`HashAndFormat.normalizeInfoHash` 命中的 part 跳过（记录第一个作为 descHash）；
 *  - size：仅完整匹配 `^[\d.,]+\s*[KMGTP]?i?B$`（大小写不敏感、必须带 B 结尾单位）的 part，
 *    再用 `HashAndFormat.parseSize` 解析；纯数字（年份/编号）不会被当成大小；
 *  - title：与标题相同的 part 跳过（忽略大小写，同插件）；
 *  - format：第一个剩余 part，原样保留 `Anime` / `Archive file` / `Other` / `Movie` 等，不设关键词白名单。
 * type 统一由标题 `HashAndFormat.guessTypeFromTitle` 判定（与插件/桌面一致），不再把 format 传给
 * `normalizeCategory`。
 *
 * 其余字段保持阶段 30 及以前的语义：id 用 `bt4g:<hash>`（无 hash 时用 item 序号）；link 中 magnet 优先，
 * 否则从 desc 提取 magnet，否则用 descHash + 标题生成；按 hash（否则 magnet）去重；href 只接受 http(s) guid；
 * title 为空 / 无可用 magnet 的条目跳过。HTTP 请求与「HTML 非 RSS」异常仍由 `BtRepository.searchBt4g` 负责。
 */
object Bt4gParser {

    private val ITEM_REGEX = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
    private val BR_REGEX = Regex("(?i)<br\\s*/?>")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val MAGNET_REGEX = Regex("(?i)magnet:\\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\"'\\s<>]*")

    /**
     * size part 的识别口径：插件 `parseBt4gRss`、桌面 `src_bt4g` 与本解析器一致，必须是带 B 结尾单位的
     * 完整字符串；Android `parseSize` 允许无单位纯数字（历史行为），因此这里不能直接用它来识别 size。
     */
    private val SIZE_PART_REGEX = Regex("^[\\d.,]+\\s*[KMGTP]?i?B$", RegexOption.IGNORE_CASE)

    fun parse(xml: String): List<BtItem> {
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        for ((idx, m) in ITEM_REGEX.findAll(xml).withIndex()) {
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val link = extractXmlTag(block, "link")
            val guid = extractXmlTag(block, "guid")
            val pubDate = extractXmlTag(block, "pubDate")
            val desc = extractXmlTag(block, "description").orEmpty()
            val parts = desc.split(BR_REGEX).map { cleanHtmlText(it) }.filter { it.isNotBlank() }
            // 插件/桌面比较 title 时基于空白折叠后的标题；description 的 title part 经 cleanHtmlText 会把连续空白
            // 折成单空格（真实样本 2 条：`www.UIndex.org    -    ...` / `...pics   Request   ...`）。比较基准同样
            // 用 cleanHtmlText(title)，避免把 title part 误当 format；title 字段本身仍保留旧 Android 解析语义。
            val titleKey = cleanHtmlText(title)

            var sizePart: String? = null
            var formatStr: String? = null
            var descHash: String? = null
            for (part in parts) {
                val partHash = HashAndFormat.normalizeInfoHash(part)
                if (partHash != null) {
                    if (descHash == null) descHash = partHash
                    continue
                }
                if (sizePart == null && SIZE_PART_REGEX.matches(part)) {
                    sizePart = part
                    continue
                }
                // 与插件/桌面一致：跳过标题本身；title 不在 description 时，第一个剩余 part 即 format。
                if (formatStr == null && !part.equals(titleKey, ignoreCase = true)) {
                    formatStr = part
                }
            }

            val magnet = link?.takeIf { it.startsWith("magnet:", ignoreCase = true) }
                ?: MAGNET_REGEX.find(desc)?.value
            val hash = HashAndFormat.infoHashOf(magnet) ?: descHash
            val finalMagnet = magnet ?: HashAndFormat.magnetOf(hash, title) ?: continue
            val dedupeKey = hash ?: finalMagnet
            if (!seen.add(dedupeKey)) continue
            items.add(
                BtItem(
                    id = "bt4g:${hash ?: idx}",
                    title = title,
                    source = "bt4g",
                    sources = listOf("bt4g"),
                    type = HashAndFormat.guessTypeFromTitle(title),
                    size = HashAndFormat.parseSize(sizePart),
                    createdAt = pubDate,
                    magnet = finalMagnet,
                    href = guid?.takeIf { it.startsWith("http") },
                    infoHash = hash,
                    format = formatStr,
                )
            )
        }
        return items
    }

    private fun extractXmlTag(block: String, tag: String): String? {
        val re = Regex("(?is)<$tag\\b[^>]*>(.*?)</$tag>")
        val raw = re.find(block)?.groupValues?.get(1) ?: return null
        val unwrapped = raw.trim()
            .removePrefix("<![CDATA[")
            .removeSuffix("]]>")
            .trim()
        return HashAndFormat.decodeHtmlEntities(unwrapped).takeIf { it.isNotEmpty() }
    }

    /** 与旧 `BtRepository.cleanHtmlText` 完全一致：去标签 → 解实体 → 空白折叠，保留既有标题/part 文本语义。 */
    private fun cleanHtmlText(raw: String): String =
        HashAndFormat.decodeHtmlEntities(HTML_TAG_REGEX.replace(raw, " "))
            .replace(WHITESPACE_REGEX, " ")
            .trim()
}
