package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import java.util.Locale

/**
 * 阶段 20：把 Rutor HTML 行解析抽成纯 Kotlin 函数，便于 JVM 单测用真实页面锁定行为。
 *
 * 解析语义与阶段 1–19 的 `BtRepository.searchRutor` 保持一致，未改变取值路径：
 *  - 行：`<tr class="gai|tum">`；块内先按 HTML 实体解码（`&nbsp;` → 普通空格）。
 *  - 标题：块内第一个 `href="/torrent/<id>/<slug>"` 锚文本，去标签 + 压缩空白。
 *  - 磁力：块内第一个 `href="magnet:?..."`；`infoHashOf` 解析不出 40 位/32 位 infoHash 的行跳过。
 *  - 大小（阶段 21，与插件/桌面同一策略）：遍历行内所有右对齐 `<td align="right">...</td>`，
 *    只取文本中带「数字 + 容量单位」的单元格并解析；评论列 `<td align="right">5<img .../></td>` 只有纯数字、
 *    没有单位，不参与。标题等其它列即使自身出现 "5 GB" 也不会被误取；没有任何带单位的右对齐单元格时为 null。
 *  - 做种/下载：`span.green` / `span.red` 内提取数字并走 `HashAndFormat.parsePeerText` 清洗。
 *  - 日期：首个 `<td>` 文本，如 `05 Апр 26` → `2026-04-05T00:00:00.000Z`（两位年份按 20xx）。
 *  - 种子文件：`a.downgif[href]`，`//` 补 `https:`，其余原样（与旧 Android 行为一致）。
 *
 * 空白类显式写出 Unicode NBSP 等（不使用 Android 运行时不支持的正则 flag，统一用显式字符类），
 * 因此即便上游没有把 `&nbsp;` 实体解码成 ASCII 空格，大小/日期仍能正确解析。
 */
object RutorParser {

    // Kotlin 源码里的 \uXXXX 会编译成真实字符；与 HashAndFormat 的既有 Android 兼容写法一致。
    private const val SPACE_CLASS = "\\s\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000"

    val RUTOR_ROW_RE = Regex("(?is)<tr[^>]*class=[\"'](?:gai|tum)[\"'][^>]*>(.*?)</tr>")
    val RUTOR_TITLE_RE = Regex("(?i)<a[^>]*href=[\"'](/torrent/\\d+/[^\"']*)[\"'][^>]*>(.*?)</a>")
    val RUTOR_MAGNET_RE = Regex("(?i)href=[\"'](magnet:\\?[^\"']+)[\"']")
    val RUTOR_SIZE_RE = Regex("(?i)(\\d+(?:[.,]\\d+)?)[$SPACE_CLASS]*(TB|GB|MB|KB|GiB|MiB|KiB|TiB)")
    /** 阶段 21：Rutor 以 `<td align="right">` 同时承载评论数与体积，大小只能从这些单元格里带单位的那个取。 */
    val RUTOR_RIGHT_TD_RE = Regex("(?is)<td\\b[^>]*\\balign\\s*=\\s*(?:[\"']right[\"']|right(?=[\\s/>]))[^>]*>(.*?)</td>")
    val RUTOR_SEED_RE = Regex("(?is)<span[^>]*class=[\"']green[\"'][^>]*>(.*?)</span>")
    val RUTOR_LEECH_RE = Regex("(?is)<span[^>]*class=[\"']red[\"'][^>]*>(.*?)</span>")
    val RUTOR_DATE_RE = Regex("(?is)<td[^>]*>(.*?)</td>")
    val RUTOR_DOWNGIF_RE = Regex("(?i)<a[^>]*class=[\"']downgif[\"'][^>]*href=[\"']([^\"']+)[\"']")
    val RUTOR_MONTHS = mapOf(
        "янв" to 1, "фев" to 2, "мар" to 3, "апр" to 4, "май" to 5, "июн" to 6,
        "июл" to 7, "авг" to 8, "сен" to 9, "окт" to 10, "ноя" to 11, "дек" to 12,
    )

    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val NUMERIC_HEX_ENTITY_RE = Regex("&#x([0-9a-fA-F]+);")
    private val NUMERIC_DEC_ENTITY_RE = Regex("&#(\\d+);")
    private val RUTOR_DATE_TEXT_RE = Regex("(\\d{1,2})[$SPACE_CLASS]+([А-Яа-яЁё]{3,})[$SPACE_CLASS]+(\\d{2})")

    /** 解析 Rutor 搜索页 HTML（真实页面结构：`tr.gai` / `tr.tum`）。解析失败的行跳过，不抛异常。 */
    fun parseRutorHtml(html: String): List<BtItem> {
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        for (m in RUTOR_ROW_RE.findAll(html)) {
            val block = decodeHtmlEntities(m.groupValues[1])
            val titleMatch = RUTOR_TITLE_RE.find(block) ?: continue
            val torrentPath = titleMatch.groupValues[1]
            val title = cleanHtmlText(titleMatch.groupValues[2]).takeIf { it.isNotBlank() } ?: continue

            val magnet = RUTOR_MAGNET_RE.find(block)?.groupValues?.get(1)
            val identity = HashAndFormat.resolveIdentity(null, magnet)
            if (!identity.admit(seen)) continue
            val hash = identity.hash

            // 阶段 21：只从右对齐单元格里找带容量单位的那个，评论列的纯数字不参与，标题里的 "5 GB" 也不会误取。
            val size = parseRutorSize(block)
            val seeders = RUTOR_SEED_RE.find(block)?.groupValues?.get(1)?.let { extractDigits(it) }
            val leechers = RUTOR_LEECH_RE.find(block)?.groupValues?.get(1)?.let { extractDigits(it) }
            val createdAt = RUTOR_DATE_RE.find(block)?.groupValues?.get(1)?.let { parseRutorDate(it) }
            val downgif = RUTOR_DOWNGIF_RE.find(block)?.groupValues?.get(1)?.let {
                if (it.startsWith("//")) "https:$it" else it
            }

            items.add(
                BtItem(
                    id = "rutor:${hash ?: identity.v2 ?: items.size}",
                    title = title,
                    source = "rutor",
                    sources = listOf("rutor"),
                    type = HashAndFormat.normalizeCategory("", title),
                    size = size,
                    createdAt = createdAt,
                    magnet = identity.magnet,
                    torrent = downgif,
                    href = "https://rutor.info$torrentPath",
                    seeders = seeders,
                    leechers = leechers,
                    infoHash = hash,
                    isolated = identity.conflict,
                ).checked()
            )
        }
        return items
    }

    /**
     * 从做种/下载数 HTML 片段提取数字文本并走统一清洗；带负号的 "-5" 会被识别为负数并丢弃为 null，
     * 避免旧实现用 `\\d+` 把 "-5" 截成 5。
     */
    internal fun extractDigits(text: String): Int? =
        Regex("-?\\d+").find(HTML_TAG_RE.replace(text, " "))?.value?.let { HashAndFormat.parsePeerText(it) }

    /**
     * 阶段 21：Rutor 大小按列取值。
     * 遍历 `block` 内所有 `<td align="right">...</td>`，对每个单元格去标签/实体解码后，只接受
     * [RUTOR_SIZE_RE] 命中的「数字 + 容量单位」并按 [HashAndFormat.parseSize] 解析；纯数字（评论数）跳过。
     * 返回首个可解析的大小；没有带单位的单元格或单位无法解析时返回 null（不再回退整行扫描）。
     */
    internal fun parseRutorSize(block: String): Long? {
        for (cell in RUTOR_RIGHT_TD_RE.findAll(block)) {
            val text = cleanHtmlText(cell.groupValues[1])
            val match = RUTOR_SIZE_RE.find(text) ?: continue
            val parsed = HashAndFormat.parseSize("${match.groupValues[1]} ${match.groupValues[2]}")
            if (parsed != null) return parsed
        }
        return null
    }

    internal fun parseRutorDate(text: String): String? {
        val m = RUTOR_DATE_TEXT_RE.find(text.trim()) ?: return null
        val day = m.groupValues[1].toIntOrNull() ?: return null
        val month = RUTOR_MONTHS[m.groupValues[2].lowercase(Locale.ROOT).take(3)] ?: return null
        val yy = m.groupValues[3].toIntOrNull() ?: return null
        val year = 2000 + yy
        return String.format(Locale.US, "%04d-%02d-%02dT00:00:00.000Z", year, month, day)
    }

    private fun cleanHtmlText(raw: String): String =
        decodeHtmlEntities(HTML_TAG_RE.replace(raw, " "))
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun decodeHtmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace(NUMERIC_HEX_ENTITY_RE) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 0..0xFFFF) cp.toChar().toString() else m.value
        }
        .replace(NUMERIC_DEC_ENTITY_RE) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 0..0xFFFF) cp.toChar().toString() else m.value
        }
}
