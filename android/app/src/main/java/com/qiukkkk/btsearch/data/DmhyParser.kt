package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem

/**
 * 阶段 33 补：DMHY 直连 RSS 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 语义对齐插件 `parseDmhyRss` / 桌面 `src_dmhy`：
 *  - enclosure url 以 `magnet:` 开头时为磁力：`magnet` 原样保留（Base32 hash、dn、tracker 全部保留，不再用 hex 重建）；
 *    `torrent = null`；
 *  - 否则 enclosure 是 torrent 链接：`torrent = encUrl`（仅接受 http/https/协议相对 URL，对齐插件 safeHref），
 *    `magnet = hash?.let { HashAndFormat.magnetOf(hash, title) }`（无 hash → null）；
 *  - `hash = HashAndFormat.infoHashOf(encUrl)`（保持旧 Android 语义：从 enclosure 的 xt=urn:btih: 提取并归一为 40 位小写 hex）；
 *  - enclosure `length` 常用 "1" 占位：只有 `> 1024` 才作为 `size`，否则 null（避免显示 1 B）；
 *  - title / href / pubDate / author(publisher) / category 提取与旧 `BtRepository.searchDmhy` 一致，
 *    `type = normalizeCategory(category, title)`、`id = "dmhy:<hex hash 或 item 序号>"` 保持 Android 既有语义。
 */
object DmhyParser {

    private val ITEM_REGEX = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
    private const val MIN_TRUSTED_ENCLOSURE_LENGTH = 1024L

    fun parse(xml: String): List<BtItem> {
        return ITEM_REGEX.findAll(xml).mapIndexedNotNull { idx, match ->
            val block = match.groupValues[1]
            // 阶段 35：标题规范化（去首尾 + 折叠连续 Unicode 空白）；type 与本地生成 magnet dn 使用规范化标题，
            // 磁力 enclosure（isMagnet）仍原样保留上游完整 magnet（不改写 dn/tracker）。
            val rawTitle = extractXmlTag(block, "title") ?: return@mapIndexedNotNull null
            val title = HashAndFormat.normalizeTitle(rawTitle)
            val href = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val author = extractXmlTag(block, "author").orEmpty()
            val category = extractXmlTag(block, "category").orEmpty()
            val encUrl = extractXmlAttr(block, "enclosure", "url")
            // 阶段 33 补：length="1" 等占位值不是真实体积；插件/桌面只在 > 1024 时采用。
            val encLen = extractXmlAttr(block, "enclosure", "length")
                ?.toLongOrNull()
                ?.takeIf { it > MIN_TRUSTED_ENCLOSURE_LENGTH }
            val hash = HashAndFormat.infoHashOf(encUrl)
            val isMagnet = encUrl?.startsWith("magnet:", ignoreCase = true) == true
            // 磁力 enclosure 原样保留（Base32 + dn + tracker）；非磁力链接才有 torrent，磁力按 hex hash 生成 dn。
            val torrent = if (isMagnet) null else encUrl?.takeIf { isHttpTorrentLink(it) }
            val magnet = if (isMagnet) encUrl else hash?.let { HashAndFormat.magnetOf(hash, title) }
            BtItem(
                id = "dmhy:${hash ?: idx}",
                title = title,
                source = "dmhy",
                sources = listOf("dmhy"),
                type = HashAndFormat.normalizeCategory(category, title),
                size = encLen,
                createdAt = pubDate,
                magnet = magnet,
                torrent = torrent,
                href = href,
                publisher = author,
                infoHash = hash,
            )
        }.toList()
    }

    /** 非磁力 enclosure：仅 http(s) 或协议相对链接作为 torrent（与插件 safeHref 同口径；不把其它字符串塞进下载入口）。 */
    private fun isHttpTorrentLink(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("//")

    private fun extractXmlTag(block: String, tag: String): String? {
        val re = Regex("(?is)<$tag\\b[^>]*>(.*?)</$tag>")
        val raw = re.find(block)?.groupValues?.get(1) ?: return null
        val unwrapped = raw.trim()
            .removePrefix("<![CDATA[")
            .removeSuffix("]]>")
            .trim()
        return HashAndFormat.decodeHtmlEntities(unwrapped).takeIf { it.isNotEmpty() }
    }

    private fun extractXmlAttr(block: String, tag: String, attr: String): String? {
        val tagRe = Regex("(?is)<$tag\\b([^>]*)/?>")
        val attrs = tagRe.find(block)?.groupValues?.get(1) ?: return null
        val attrRe = Regex("(?i)\\b$attr\\s*=\\s*[\"']([^\"']+)[\"']")
        val raw = attrRe.find(attrs)?.groupValues?.get(1) ?: return null
        return HashAndFormat.decodeHtmlEntities(raw.trim()).takeIf { it.isNotEmpty() }
    }
}
