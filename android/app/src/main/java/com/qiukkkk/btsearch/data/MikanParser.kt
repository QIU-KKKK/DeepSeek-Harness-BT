package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem

/**
 * 阶段 34：蜜柑计划 RSS 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 体积语义对齐插件 `parseMikanRss`：
 *  - `contentLength` 先经 `parseSize`（插件 `parseSize(contentLen)` 先、无 contentLen 才 encLen；
 *    contentLength 是站点给出的真实内容字节数，实时 raw 无占位值，合法小值也保留，不误伤有效小文件）；
 *  - 没有可用 contentLength 时才回退 enclosure `length`，且 `length > 1024` 才生效（`1` 占位 / `<=1024` → null）。
 * 其余字段（id 去重、hash 提取、type、magnet/torrent/href/date）保持 Android 既有语义。
 */
object MikanParser {

    private val ITEM_REGEX = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
    private val HEX40_REGEX = Regex("([0-9a-fA-F]{40})")
    private const val MIN_TRUSTED_ENCLOSURE_LENGTH = 1024L

    fun parse(xml: String): List<BtItem> {
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        for (m in ITEM_REGEX.findAll(xml)) {
            val block = m.groupValues[1]
            // 阶段 35：标题规范化（去首尾 + 折叠连续 Unicode 空白），type 与本地生成 magnet dn 均使用规范化标题。
            val rawTitle = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val title = HashAndFormat.normalizeTitle(rawTitle)
            val link = extractXmlTag(block, "link")
            val encUrl = extractXmlAttr(block, "enclosure", "url")
            val encLen = extractXmlAttr(block, "enclosure", "length")?.toLongOrNull()
            val contentLen = HashAndFormat.parseSize(extractXmlTag(block, "contentLength"))
            val pubDate = extractXmlTag(block, "pubDate")
            val hash = HashAndFormat.normalizeInfoHash(
                HEX40_REGEX.find(encUrl.orEmpty())?.groupValues?.get(1)
                    ?: HEX40_REGEX.find(link.orEmpty())?.groupValues?.get(1)
            ) ?: continue
            if (!seen.add(hash)) continue
            items.add(
                BtItem(
                    id = "mikan:$hash",
                    title = title,
                    source = "mikan",
                    sources = listOf("mikan"),
                    type = HashAndFormat.animeSourceType(title),
                    size = contentLen ?: encLen?.takeIf { it > MIN_TRUSTED_ENCLOSURE_LENGTH },
                    createdAt = pubDate,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    torrent = encUrl,
                    href = link,
                    infoHash = hash,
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

    private fun extractXmlAttr(block: String, tag: String, attr: String): String? {
        val tagRe = Regex("(?is)<$tag\\b([^>]*)/?>")
        val attrs = tagRe.find(block)?.groupValues?.get(1) ?: return null
        val attrRe = Regex("(?i)\\b$attr\\s*=\\s*[\"']([^\"']+)[\"']")
        val raw = attrRe.find(attrs)?.groupValues?.get(1) ?: return null
        return HashAndFormat.decodeHtmlEntities(raw.trim()).takeIf { it.isNotEmpty() }
    }
}
