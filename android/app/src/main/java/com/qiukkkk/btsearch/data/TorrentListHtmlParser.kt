package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/**
 * 阶段 37：SolidTorrents / BitSearch 同站 HTML 搜索结果页（`.torrent-result-card`）纯 Kotlin 解析器。
 *
 * 背景：两个站点的 JSON API 共用免费额度（200 次/天）；额度耗尽时 API 返回 HTTP 429 JSON
 * （`limit.resetAt`），但同站 HTML 搜索页仍为 HTTP 200。此时由 [SolidBitsearchSearch] 回退到本解析器。
 *
 * 字段来源（真实页面样本 `bt-local-build-phase37/source-probe/solid-search.html` / `bitsearch-search.html`）：
 *  - 标题：卡片内第一个 `<h3>` 中第一个 `<a>` 的锚文本 → 去标签 → HTML 实体单遍解码 → [HashAndFormat.normalizeTitle]；
 *  - listingId：`data-listed-torrent` 属性，缺失回退详情链接 `/torrent/<listingId>`；
 *  - 类别/大小/日期：`<div class="torrent-result-meta ... mb-3">` 元信息块内 `<i class="fas ..."></i><span>...</span>`
 *    按固定顺序为类别、大小、日期（真实 live 页面 `Softwares/Mac` 的分类图标也是 `fa-download`，与大小图标相同，
 *    不能按图标区分；找不到该块时才退回图标启发式）；
 *  - seeders/leechers：`data-swarm-field="seeders|leechers"` 的文本 → [HashAndFormat.parsePeerText] 统一清洗；
 *  - hash：`/download/torrent/<HASH>` 优先，回退 magnet 的 `xt=urn:btih:`；统一 [HashAndFormat.normalizeInfoHash] 为 40 位小写 hex；
 *  - magnet：`href="magnet:?..."` 属性原样保留（HTML 实体单遍解码后即含 `dn` 与全部 `tr` tracker，不重建）；
 *  - torrent：`/download/torrent/<HASH>?title=...` → 绝对 URL（实际成功域名）；
 *  - href：`/torrent/<listingId>` 详情链接 → 绝对 URL（实际成功域名）。
 *
 * 类别语义（与现有 Solid JSON 数字 category 对齐，BitSearch 使用同一套决策）：
 *  - Movies→2、TV→3、Anime→4、Softwares→5、Games→6、Music/AudioBook→7（AudioBook 三端统一按 7）、
 *    Ebook/Course→9、XXX→10、Other→1；取类别文本 `/` 前的首段判定，因此 `Other/Audio` 属于 Other=1，
 *    不会因为子类含 Audio 被误归 7；`AudioBook/Fiction` 首段为 AudioBook → 7。
 *  - 数字再交由 [HashAndFormat.solidFormatFromCategory] / [HashAndFormat.solidTypeFromCategory] 决定 format/type，
 *    从而与 API 路径（[SolidTorrentsParser]）完全一致（如 5=Software 固定「其他」、2/3 强动画标题判动画）。
 *  - 未识别类别文本：与 JSON 非数字类别路径一致，format 保留原文、type 走 [HashAndFormat.normalizeCategory]。
 *  - 类别缺失：format=null、type 走高置信标题回退 [HashAndFormat.guessTypeFromTitle]。
 *
 * 结果判定：
 *  - 合法 0 结果页（`No results found` 或 `Found <...>0</...> results`）返回空列表；
 *  - 挑战/验证页（Cloudflare 等标记）抛 `IllegalStateException("<Site> 返回验证页")`；
 *  - 其它结构异常（无卡片、无 0 结果标记、卡片全部无法解析）抛 `IllegalStateException("<Site> 返回异常页面")`；
 *  - 单张卡片缺标题/合法 hash/magnet 时跳过该卡；同源按 hash 去重（保留首次出现）。
 *
 * 仅使用 Kotlin/Java 通用正则（内联 `(?i)`/`(?s)`，不使用 Android 不支持的正则 flag）。
 */
object TorrentListHtmlParser {

    const val SOURCE_SOLID = "solidtorrents"
    const val SOURCE_BITSEARCH = "bitsearch"

    /** 卡片起始标签（class 含 `torrent-result-card` 的 `<div>`），不会匹配 `<style>` 里的 `.torrent-result-card` 规则。 */
    private val CARD_OPEN_RE =
        Regex("(?i)<div\\b[^>]*\\bclass\\s*=\\s*[\"'][^\"']*\\btorrent-result-card\\b[^\"']*[\"'][^>]*>")

    /** 用于按 `<div>` 层级截取单张卡片，避免最后一张卡片把页脚/脚本内容吃进来。 */
    private val DIV_TAG_RE = Regex("(?i)<div\\b|</div\\s*>")

    private val CHALLENGE_RE = Regex(
        "(?i)(cf-chl|challenge-platform|Just a moment|Attention Required|Verify you are human|" +
            "cf-browser-verification|Enable JavaScript and cookies to continue|Access Denied)"
    )

    private val ZERO_RESULT_RE = Regex(
        "(?i)(No results found|Found\\s*<[^>]*>\\s*0\\s*<[^>]*>\\s*results)"
    )

    private val TITLE_BLOCK_RE = Regex("(?is)<h3\\b[^>]*>(.*?)</h3>")
    private val ANCHOR_BODY_RE = Regex("(?is)<a\\b[^>]*>(.*?)</a>")
    private val HTML_TAG_RE = Regex("(?s)<[^>]*>")

    private val LISTING_ID_ATTR_RE = Regex("(?i)data-listed-torrent\\s*=\\s*[\"']([^\"']+)[\"']")
    private val DETAIL_HREF_RE = Regex("(?i)href\\s*=\\s*([\"'])(/torrent/[^\\r\\n]*?)\\1")
    private val TORRENT_HREF_RE = Regex("(?i)href\\s*=\\s*([\"'])(/download/torrent/[^\\r\\n]*?)\\1")
    private val MAGNET_HREF_RE = Regex("(?i)href\\s*=\\s*([\"'])(magnet:\\?[^\\r\\n]*?)\\1")
    private val DOWNLOAD_HASH_RE = Regex("(?i)/download/torrent/([0-9A-Fa-f]{40})")

    /**
     * 类别/大小/日期元信息块：`<div class="torrent-result-meta ... mb-3">`（块内只有 span，无嵌套 div）。
     * 真实 live 页面（2026-12-27）`Softwares/Mac` 的分类图标也是 `fa-download`，与大小图标相同，
     * 因此不能按图标猜类别/大小，必须在块内按「类别、大小、日期」的固定位置读取。
     */
    private val META_BLOCK_RE = Regex(
        "(?is)<div\\b[^>]*class\\s*=\\s*[\"'][^\"']*\\btorrent-result-meta\\b[^\"']*\\bmb-3\\b[^\"']*[\"'][^>]*>(.*?)</div>"
    )

    /** 文本元信息项：`<i class="fas fa-video ..."></i><span>Other/Audio</span>`。 */
    private val META_ITEM_RE = Regex("(?is)<i\\s+class\\s*=\\s*[\"']fas\\s+([^\"']+)[\"']\\s*></i>\\s*<span>([^<]*)</span>")
    private val SEEDERS_RE = Regex("(?is)data-swarm-field\\s*=\\s*[\"']seeders[\"'][^>]*>\\s*([^<]*)<")
    private val LEECHERS_RE = Regex("(?is)data-swarm-field\\s*=\\s*[\"']leechers[\"'][^>]*>\\s*([^<]*)<")

    private val DATE_RE = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4})$")
    private val ORIGIN_RE = Regex("(?i)^(https?://[^/?#]+)")

    private val NON_CATEGORY_ICONS = setOf(
        "fa-download", "fa-calendar", "fa-arrow-up", "fa-arrow-down",
        "fa-clock", "fa-eye", "fa-comments", "fa-comment",
    )

    /**
     * 解析同站 HTML 搜索页。
     *
     * @param html 页面正文（HTTP 200）
     * @param source [SOURCE_SOLID] 或 [SOURCE_BITSEARCH]，决定 id 前缀与 source/sources 字段
     * @param baseUrl 实际成功响应页面的 URL（含 `https://<实际成功域名>`），绝对 URL 一律用它的 origin
     */
    fun parse(html: String, source: String, baseUrl: String): List<BtItem> {
        val label = labelOf(source)
        val starts = CARD_OPEN_RE.findAll(html).map { it.range.first }.toList()
        if (starts.isEmpty()) {
            if (CHALLENGE_RE.containsMatchIn(html)) throw IllegalStateException("$label 返回验证页")
            if (ZERO_RESULT_RE.containsMatchIn(html)) return emptyList()
            throw IllegalStateException("$label 返回异常页面")
        }
        val origin = originOf(baseUrl)
        val seen = HashSet<String>()
        val items = ArrayList<BtItem>(starts.size)
        for (start in starts) {
            val block = cardBlock(html, start)
            val item = parseCard(block, source, origin) ?: continue
            val key = item.infoHash ?: item.id
            if (seen.add(key)) items.add(item)
        }
        if (items.isEmpty()) throw IllegalStateException("$label 返回异常页面")
        return items
    }

    /** 站点展示名（错误文案用）。 */
    fun labelOf(source: String): String = when (source) {
        SOURCE_SOLID -> "SolidTorrents"
        SOURCE_BITSEARCH -> "BitSearch"
        else -> source
    }

    /**
     * 类别文本 → Solid 数字 category（与现有 API 数字语义一致）。
     * 取 `/` 前的首段，因此 `Other/Audio` → Other → 1，`AudioBook/Fiction` → AudioBook → 7，`Ebook/Course/Ebook` → 9。
     * 未识别/空 → null（由调用方决定回退）。
     */
    fun categoryNumberOf(categoryText: String?): Int? {
        val raw = categoryText?.let { cleanText(it) }?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val head = raw.substringBefore('/').trim().lowercase(Locale.ROOT)
        val normalized = head.replace(Regex("[\\s_-]+"), " ")
        return when (normalized) {
            "movies", "movie", "films", "film" -> 2
            "tv", "tv show", "tv shows", "tv series", "television", "series", "show", "shows" -> 3
            "anime" -> 4
            "softwares", "software", "apps", "app", "applications", "application", "programs", "program" -> 5
            "games", "game", "gaming" -> 6
            "music", "audio", "audiobook", "audiobooks", "audio book", "audio books", "podcast", "podcasts" -> 7
            "ebook", "ebooks", "e-book", "e-books", "course", "courses", "books", "book",
            "document", "documents", "docs", "doc" -> 9
            "xxx", "adult", "porn", "erotic" -> 10
            "other", "others", "general" -> 1
            else -> null
        }
    }

    private fun parseCard(block: String, source: String, origin: String): BtItem? {
        // 标题：卡片内第一个 h3 的第一个 a 锚文本。
        val h3 = TITLE_BLOCK_RE.find(block) ?: return null
        val anchorBody = ANCHOR_BODY_RE.find(h3.groupValues[1])?.groupValues?.get(1) ?: return null
        val title = cleanText(anchorBody)
        if (title.isEmpty()) return null

        // magnet：保留上游完整内容（含 dn 与全部 tr），只做单遍实体解码。
        val magnet = MAGNET_HREF_RE.find(block)?.groupValues?.get(2)
            ?.let { HashAndFormat.decodeHtmlEntities(it.trim()) }
            ?.takeIf { it.startsWith("magnet:?", ignoreCase = true) }
            ?: return null
        val magnetHash = HashAndFormat.infoHashOf(magnet) ?: return null

        // 下载链接与 hash：下载链接里的 40 位 hex 优先，回退 magnet。
        val torrentRaw = TORRENT_HREF_RE.find(block)?.groupValues?.get(2)
            ?.let { HashAndFormat.decodeHtmlEntities(it.trim()) }
        val downloadHash = torrentRaw
            ?.let { DOWNLOAD_HASH_RE.find(it)?.groupValues?.get(1) }
            ?.let { HashAndFormat.normalizeInfoHash(it) }
        val hash = downloadHash ?: magnetHash

        // listingId：data-listed-torrent 优先，回退详情链接路径段。
        val detailRaw = DETAIL_HREF_RE.find(block)?.groupValues?.get(2)
            ?.let { HashAndFormat.decodeHtmlEntities(it.trim()) }
        val listingId = LISTING_ID_ATTR_RE.find(block)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?: detailRaw?.substringAfter("/torrent/", "")
                ?.substringBefore('?')?.substringBefore('#')?.trim()?.takeIf { it.isNotEmpty() }
        val href = detailRaw?.let { absoluteUrl(origin, it) }
        val torrent = torrentRaw?.let { absoluteUrl(origin, it) }

        // 元信息项：类别 / 大小 / 日期。
        // 优先按 `mb-3` 元信息块内固定顺序（类别、大小、日期）读取——分类图标可能是 fa-download（Softwares/Mac），
        // 与大小图标相同，按图标区分会把两者对调。只有找不到该块时才退回图标启发式。
        val metaBlockHtml = META_BLOCK_RE.find(block)?.groupValues?.get(1)
        val metas = META_ITEM_RE.findAll(metaBlockHtml ?: block)
            .map { m -> m.groupValues[1].trim() to cleanText(m.groupValues[2]) }
            .toList()
        val categoryText: String?
        val sizeText: String?
        val dateText: String?
        if (metaBlockHtml != null) {
            categoryText = metas.getOrNull(0)?.second
            sizeText = metas.getOrNull(1)?.second
            dateText = metas.getOrNull(2)?.second
        } else {
            categoryText = metas.firstOrNull { firstIcon(it.first) !in NON_CATEGORY_ICONS }?.second
            sizeText = metas.firstOrNull { it.first.contains("fa-download", ignoreCase = true) }?.second
            dateText = metas.firstOrNull { it.first.contains("fa-calendar", ignoreCase = true) }?.second
        }

        val categoryNumber = categoryNumberOf(categoryText)
        val format: String?
        val type: String
        if (categoryNumber != null) {
            format = HashAndFormat.solidFormatFromCategory(categoryNumber)
            type = HashAndFormat.solidTypeFromCategory(categoryNumber, title)
        } else {
            val rawCategory = categoryText?.trim().orEmpty()
            if (rawCategory.isNotEmpty()) {
                format = rawCategory
                type = HashAndFormat.normalizeCategory(rawCategory, title)
            } else {
                format = null
                type = HashAndFormat.guessTypeFromTitle(title)
            }
        }

        val seeders = HashAndFormat.parsePeerText(SEEDERS_RE.find(block)?.groupValues?.get(1))
        val leechers = HashAndFormat.parsePeerText(LEECHERS_RE.find(block)?.groupValues?.get(1))

        return BtItem(
            id = "$source:${listingId ?: hash}",
            title = title,
            source = source,
            sources = listOf(source),
            type = type,
            size = HashAndFormat.parseSize(sizeText),
            createdAt = dateToUtcIso(dateText),
            magnet = magnet,
            torrent = torrent,
            href = href,
            seeders = seeders,
            leechers = leechers,
            infoHash = hash,
            format = format,
        )
    }

    /** 从卡片起始位置按 `<div>` 层级找到闭合标签，返回整张卡片 HTML。 */
    private fun cardBlock(html: String, start: Int): String {
        var depth = 0
        var pos = start
        while (pos < html.length) {
            val m = DIV_TAG_RE.find(html, pos) ?: return html.substring(start)
            if (m.value.startsWith("</", ignoreCase = true)) {
                depth -= 1
                if (depth <= 0) return html.substring(start, m.range.last + 1)
            } else {
                depth += 1
            }
            pos = m.range.last + 1
        }
        return html.substring(start)
    }

    private fun firstIcon(iconClasses: String): String =
        iconClasses.trim().split(Regex("\\s+")).firstOrNull()?.lowercase(Locale.ROOT).orEmpty()

    /** 去标签 → HTML 实体单遍解码 → [HashAndFormat.normalizeTitle]（去首尾 + 折叠连续 Unicode 空白）。 */
    private fun cleanText(raw: String): String =
        HashAndFormat.normalizeTitle(HashAndFormat.decodeHtmlEntities(HTML_TAG_RE.replace(raw, " ")))

    /** `MM/DD/YYYY`（月/日可 1-2 位，真实样本 `12/3/2018`）→ UTC ISO（`YYYY-MM-DDT00:00:00Z`）；非法 → null。 */
    private fun dateToUtcIso(text: String?): String? {
        val m = DATE_RE.matchEntire(text?.trim().orEmpty()) ?: return null
        return try {
            val month = m.groupValues[1].toInt()
            val day = m.groupValues[2].toInt()
            val year = m.groupValues[3].toInt()
            LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toString()
        } catch (e: Exception) {
            null
        }
    }

    /** 把 `/path` 或协议相对 URL 转成绝对 URL；origin 取实际成功页面的协议+主机，空格编码为 `%20`。 */
    private fun absoluteUrl(origin: String, raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val lower = t.lowercase(Locale.ROOT)
        val result = when {
            lower.startsWith("http://") || lower.startsWith("https://") -> t
            t.startsWith("//") -> "https:$t"
            origin.isEmpty() -> t
            t.startsWith("/") -> origin + t
            else -> "$origin/$t"
        }
        return result.replace(" ", "%20")
    }

    /** 从完整页面 URL 取 `scheme://host[:port]`；非 http(s) 输入原样（trim 尾部 `/`）。 */
    private fun originOf(baseUrl: String): String {
        val t = baseUrl.trim()
        val m = ORIGIN_RE.find(t) ?: return t.trimEnd('/')
        return m.groupValues[1].trimEnd('/')
    }
}
