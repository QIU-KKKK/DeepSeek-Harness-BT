package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem

/**
 * 阶段 34：AcgnX 末日动漫 RSS 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 体积语义对齐插件 `parseAcgnxRss` / 桌面 `src_acgnx`（真实 raw 的 description 形如 `... | 7.6GB | 季度全集 | ...`）：
 *  - 先取 description 的 pipe size（与插件 `ACGNX_SIZE_RE` 同口径 `\|\s*([\d.,]+\s*[KMGTP]i?B)\s*\|`），
 *    无则回退 title 的 pipe size（保持 Android 旧有的 title fallback）→ `parseSize(pipeSize)`；
 *    description/title 无 pipe 时，再识别 `[大小 1.5GB]` / `大小：1.5GB` 这类本地化尺寸标记
 *    （阶段 34 验收要求的兜底；阶段 32 真实 raw 全部是 pipe 形式、不触发此分支）；
 *  - 仅当没有 pipe size 时才使用 enclosure `length`，且 `length > 1024` 才生效
 *    （`1` 占位 / `<= 1024` → null，避免显示 1 B）；
 *  - magnet / torrent / hash / type / publisher / date / id 字段保持 Android 既有语义。
 */
object AcgnxParser {

    private val ITEM_REGEX = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
    private val ACGNX_SIZE_RE = Regex("(?i)\\|\\s*([\\d.,]+\\s*[KMGTP]i?B)\\s*\\|")
    // 阶段 34 兜底：`[大小 1.5GB]` / `[大小 52.0GB]` / `大小：1.5GB`（真实 raw 未出现，插件也不识别；
    // 仅在 description/title 无 pipe size 时生效，真实样本仍与插件/桌面同值）。
    private val ACGNX_SIZE_MARKER_RE = Regex("(?i)(?:大小|体积)\\s*[:：]?\\s*([\\d.,]+\\s*[KMGTP]i?B)")
    private val MAGNET_RE = Regex("(?i)magnet:\\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\"'\\s<>]*")
    private const val MIN_TRUSTED_ENCLOSURE_LENGTH = 1024L

    fun parse(xml: String): List<BtItem> = ITEM_REGEX.findAll(xml).mapIndexedNotNull { idx, match ->
        val block = match.groupValues[1]
        val title = extractXmlTag(block, "title") ?: return@mapIndexedNotNull null
        val href = extractXmlTag(block, "link")
        val pubDate = extractXmlTag(block, "pubDate")
        val category = extractXmlTag(block, "category").orEmpty()
        val author = extractXmlTag(block, "author").orEmpty()
        val desc = extractXmlTag(block, "description").orEmpty()

        val encUrl = extractXmlAttr(block, "enclosure", "url")
        val encLen = extractXmlAttr(block, "enclosure", "length")?.toLongOrNull()
        val magnet = when {
            encUrl?.startsWith("magnet:", ignoreCase = true) == true -> encUrl
            else -> MAGNET_RE.find(desc)?.value ?: MAGNET_RE.find(block)?.value
        }
        val torrent = encUrl?.takeIf { !it.startsWith("magnet:", ignoreCase = true) }
        val hash = HashAndFormat.infoHashOf(magnet)
        val pipeSize = ACGNX_SIZE_RE.find(desc)?.groupValues?.get(1)
            ?: ACGNX_SIZE_RE.find(title)?.groupValues?.get(1)
        val markerSize = ACGNX_SIZE_MARKER_RE.find(desc)?.groupValues?.get(1)
            ?: ACGNX_SIZE_MARKER_RE.find(title)?.groupValues?.get(1)
        val sizeText = pipeSize ?: markerSize
        // 与插件一致：有尺寸文本就只用它（pipe 优先）；没有时才用 enclosure length 且需 > 1024。
        val size = if (sizeText != null) {
            HashAndFormat.parseSize(sizeText)
        } else {
            encLen?.takeIf { it > MIN_TRUSTED_ENCLOSURE_LENGTH }
        }

        BtItem(
            id = "acgnx:${hash ?: idx}",
            title = title,
            source = "acgnx",
            sources = listOf("acgnx"),
            type = HashAndFormat.normalizeCategory(category, title),
            size = size,
            createdAt = pubDate,
            magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
            torrent = torrent,
            href = href,
            publisher = author,
            infoHash = hash,
        )
    }.toList()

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
