package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.TimeRange
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

object HashAndFormat {

    val PUBLIC_TRACKERS: List<String> = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.bittor.pw:1337/announce",
        "http://tracker.gbitt.info:80/announce",
    )

    private const val MAX_TRACKERS = 10
    private const val MAX_MAGNET_LENGTH = 1800
    private const val GB = 1024L * 1024L * 1024L
    const val MAX_PEER_COUNT = 10_000_000

    private val HEX40_REGEX = Regex("^[0-9a-fA-F]{40}$")
    private val BASE32_32_REGEX = Regex("^[A-Za-z2-7]{32}$")
    private val MAGNET_BTIH_REGEX = Regex("(?i)(?:^|[?&])xt=urn:btih:([A-Za-z0-9]{32,40})")
    private val SIZE_REGEX = Regex("(?i)^\\s*(\\d+(?:\\.\\d+)?)\\s*(tib|tb|gib|gb|mib|mb|kib|kb|b)?\\s*$")
    private val DATE_FALLBACK_REGEX = Regex("(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})")
    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val HOST_VALID_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)+$")

    private val RE_4K = Regex("(?i)(?:2160p|\\b4k\\b|\\buhd\\b)")
    private val RE_1080P = Regex("(?i)(?:1080[pi]|\\bfhd\\b)")
    private val RE_720P = Regex("(?i)720[pi]")
    private val RE_AV1 = Regex("(?i)\\bav1\\b")
    private val RE_HEVC = Regex("(?i)(?:hevc|x265|h\\.?265)")
    private val RE_10BIT = Regex("(?i)(?:10[\\s._-]?bit|hi10p)")
    private val RE_REMUX = Regex("(?i)remux")
    private val RE_BDRIP = Regex("(?i)(?:bdrip|blu[\\s._-]?ray|bdmv)")
    private val RE_WEBDL = Regex("(?i)(?:web[\\s._-]?dl|webrip)")
    private val RE_HDR = Regex("(?i)(?:hdr10|hdr|dolby[\\s._-]?vision|\\bdv\\b)")
    private val RE_ZH_SUB = Regex("(?i)(?:简繁|繁简|双语|简日|繁日|中字|简体|繁体|\\bchs\\b|\\bcht\\b)")
    private val RE_BATCH = Regex("(?i)(?:合集|全集|batch|complete|全\\d+[话集话期]|\\bs\\d{1,2}\\b|season|\\b01-\\d{2}\\b)")
    private val RE_FT_VIDEO = Regex("(?i)(?:\\.(?:mp4|mkv|avi|wmv|mov|flv|webm|m2ts|ts|mpg|mpeg|rmvb)\\b|\\b(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|fhd|hevc|x265|h\\.?265|x264|h\\.?264|av1|bdrip|webrip|web[\\s._-]?dl|remux|blu[\\s._-]?ray|dvdrip|hdrip|hdtv|mp4|mkv|avi|mov|m2ts)\\b|电影|剧场版|新番|全集|字幕|生肉|日剧|美剧|纪录片|合集)")
    private val RE_FT_VIDEO_STRONG = Regex("(?i)(?:\\.(?:mkv|mp4|avi|mov|m2ts)\\b|\\b(?:2160p|1080[pi]|720[pi]|4k|hevc|x265|x264|av1|bdrip|web[\\s._-]?dl|webrip|remux)\\b)")
    private val RE_FT_IMAGE_STRONG = Regex("(?i)(?:\\.(?:jpg|jpeg|png|webp|gif|bmp|tiff|psd|heic|avif)\\b|画集|写真|图包|图集|壁纸|插画|套图|相册|美图|原图|\\b(?:cg集|artbook|photobook|pixiv|fanbox|wallpapers?|images?|pictures?|gallery|cosplay|gravure)\\b)")
    private val RE_FT_AUDIO_STRONG = Regex("(?i)(?:\\.(?:flac|mp3|wav|ape|alac|ogg|m4a|wma|dsf|dff)\\b|无损|原声|专辑|广播剧|有声书|\\b(?:flac|mp3|wav|alac|ape|dsd|ost|soundtrack|discography|lossless|hi-?res|audiobook|podcast)\\b)")
    private val RE_FT_DOC_STRONG = Regex("(?i)(?:\\.(?:pdf|epub|mobi|azw3|djvu|txt|doc|docx|ppt|pptx|xls|xlsx|rtf)\\b|电子书|书籍|杂志|小说|轻小说|漫画|文档|教程|教材|讲义|\\b(?:pdf|epub|mobi|azw3|ebooks?|books?|novel|manga|comics?|magazine|tutorial|course|manual)\\b)")
    private val RE_FT_ARCHIVE_STRONG = Regex("(?i)(?:\\.(?:zip|rar|7z|tar|gz|bz2|xz|cbz|cbr|cab)\\b|压缩包|合辑|\\b(?:zip|rar|7z|cbz|cbr|archive)\\b)")
    private val RE_FT_APP_STRONG = Regex("(?i)(?:\\.(?:exe|msi|apk|ipa|dmg|pkg|deb|rpm|appimage|nsp|xci|cia|vpk)\\b|软件|安装包|系统|镜像|破解|绿色版|游戏|\\b(?:ubuntu|debian|windows|macos|android|apk|exe|msi|dmg|installer|portable|repack|fitgirl|dodi|codex|plaza|gog|steam|switch|nsp|xci|ps4|ps5|software|games?)\\b)")
    private val RE_FT_NON_VIDEO_EXT = Regex("(?i)\\.(?:png|jpe?g|gif|webp|bmp|tiff?|psd|heic|avif|flac|mp3|wav|ape|alac|ogg|m4a|wma|dsf|dff|pdf|epub|mobi|azw3|djvu|txt|docx?|pptx?|xlsx?|rtf|zip|rar|7z|tar|gz|bz2|xz|cbz|cbr|cab|iso|exe|msi|apk|ipa|dmg|pkg|deb|rpm|appimage|nsp|xci|cia|vpk)\\b")

    private val SOURCE_PRIORITY: Map<String, Int> = ALL_SOURCES.associate { it.id to it.priority }
    private val DEFAULT_MIRRORS: List<String> = listOf("clm19.vip", "clm17.vip", "clm9.in")

    private val TRAD_TO_SIMP: Map<Char, Char> = mapOf(
        '偽' to '伪', '蓮' to '莲', '畫' to '画', '進' to '进', '擊' to '击',
        '貓' to '猫', '動' to '动', '語' to '语', '雙' to '双', '簡' to '简',
        '劇' to '剧', '場' to '场', '國' to '国', '學' to '学', '輩' to '辈',
        '園' to '园', '樂' to '乐', '視' to '视', '頻' to '频', '載' to '载',
        '資' to '资', '檔' to '档', '錄' to '录', '選' to '选', '總' to '总',
        '漢' to '汉', '體' to '体', '廣' to '广', '準' to '准', '連' to '连',
        '遊' to '游', '戲' to '戏', '終' to '终', '戰' to '战', '龍' to '龙',
        '劍' to '剑', '戀' to '恋', '愛' to '爱', '夢' to '梦', '風' to '风',
        '雲' to '云', '電' to '电', '腦' to '脑', '網' to '网',
    )
    private val SEARCH_SEP_REGEX = Regex("[._\\-\\[\\]()（）【】《》·:]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val NON_COMPACT_REGEX = Regex("[^a-z0-9\\u4e00-\\u9fff\\u3400-\\u4dbf\\u3040-\\u30ff]")
    private val BROAD_STOPWORDS: Set<String> = setOf(
        "1080p", "720p", "2160p", "4k",
        "x264", "x265", "hevc", "h264", "h265",
        "aac", "mp4", "mkv", "bdrip", "webrip", "webdl",
    )

    fun normalizeForSearch(text: String): String {
        if (text.isBlank()) return ""
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val mapped = buildString(nfkc.length) {
            for (ch in nfkc) {
                append(TRAD_TO_SIMP[ch] ?: ch)
            }
        }
        return SEARCH_SEP_REGEX.replace(mapped, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun compactText(norm: String): String {
        if (norm.isEmpty()) return ""
        return NON_COMPACT_REGEX.replace(norm.lowercase(Locale.ROOT), "")
    }

    fun tokenizeQuery(query: String): List<String> {
        val norm = normalizeForSearch(query)
        if (norm.isEmpty()) return emptyList()
        return norm.split(' ').filter { it.isNotEmpty() }.distinct()
    }

    fun isPreciseMatch(title: String, query: String): Boolean {
        val tokens = tokenizeQuery(query)
        if (tokens.isEmpty()) return true
        val normTitle = normalizeForSearch(title)
        val compTitle = compactText(normTitle)
        return tokens.all { tok ->
            val compTok = compactText(tok)
            normTitle.contains(tok) || (compTok.length >= 2 && compTitle.contains(compTok))
        }
    }

    fun broadMatchScore(title: String, query: String): Int {
        val tokens = tokenizeQuery(query)
        if (tokens.isEmpty()) return 1
        val rawCore = tokens.filterNot { it in BROAD_STOPWORDS }
        val coreTokens = rawCore.ifEmpty { tokens }
        val extraTokens = if (rawCore.isEmpty()) emptyList() else tokens.filter { it in BROAD_STOPWORDS }

        val normTitle = normalizeForSearch(title)
        val compTitle = compactText(normTitle)

        var coreScore = 0
        for (tok in coreTokens) {
            val compTok = compactText(tok)
            if (normTitle.contains(tok) || (compTok.length >= 2 && compTitle.contains(compTok))) {
                coreScore += 10
            } else if (tok.length >= 3 && tok.any { isCjkChar(it) }) {
                var gramScore = 0
                for (gram in tok.windowed(2)) {
                    if (normTitle.contains(gram)) {
                        gramScore += 3
                        if (gramScore >= 6) {
                            gramScore = 6
                            break
                        }
                    }
                }
                coreScore += gramScore
            }
        }
        if (coreScore == 0) return 0

        var extraScore = 0
        for (tok in extraTokens) {
            val compTok = compactText(tok)
            if (normTitle.contains(tok) || (compTok.length >= 2 && compTitle.contains(compTok))) {
                extraScore += 1
            }
        }
        return coreScore + extraScore
    }

    fun isRelevantItem(title: String, query: String, mode: MatchMode): Boolean = when (mode) {
        MatchMode.PRECISE -> isPreciseMatch(title, query)
        MatchMode.BROAD -> broadMatchScore(title, query) > 0
    }

    private fun isCjkChar(ch: Char): Boolean = ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF'

    fun normalizeInfoHash(raw: String?): String? {
        val cleaned = raw?.trim()
            ?.removePrefix("urn:btih:")
            ?.removePrefix("URN:BTIH:")
            ?.trim()
            ?: return null
        if (cleaned.isEmpty()) return null

        if (HEX40_REGEX.matches(cleaned)) {
            val lower = cleaned.lowercase(Locale.ROOT)
            return if (lower.all { it == '0' }) null else lower
        }

        if (BASE32_32_REGEX.matches(cleaned)) {
            val bytes = decodeBase32(cleaned.uppercase(Locale.ROOT)) ?: return null
            if (bytes.size != 20) return null
            val hex = buildString(40) {
                for (b in bytes) {
                    val v = b.toInt() and 0xFF
                    append(HEX_CHARS[v ushr 4])
                    append(HEX_CHARS[v and 0x0F])
                }
            }
            return if (hex.all { it == '0' }) null else hex
        }

        return null
    }

    private const val HEX_CHARS = "0123456789abcdef"

    private fun decodeBase32(input: String): ByteArray? {
        val out = ByteArray((input.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var idx = 0
        for (ch in input) {
            val value = when (ch) {
                in 'A'..'Z' -> ch - 'A'
                in '2'..'7' -> ch - '2' + 26
                else -> return null
            }
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                if (idx < out.size) {
                    out[idx++] = ((buffer ushr bitsLeft) and 0xFF).toByte()
                }
            }
        }
        return if (idx == out.size) out else null
    }

    fun infoHashOf(magnet: String?): String? {
        if (magnet.isNullOrBlank()) return null
        val match = MAGNET_BTIH_REGEX.find(magnet) ?: return null
        return normalizeInfoHash(match.groupValues[1])
    }

    fun magnetOf(infoHash: String?, name: String? = null): String? {
        val hash = normalizeInfoHash(infoHash) ?: return null
        val base = "magnet:?xt=urn:btih:$hash"
        val trimmedName = name?.trim().orEmpty()
        if (trimmedName.isEmpty()) return base
        val encoded = URLEncoder.encode(trimmedName, "UTF-8").replace("+", "%20")
        return "$base&dn=$encoded"
    }

    fun enrichMagnet(magnet: String?, appendTrackers: Boolean): String? {
        val trimmed = magnet?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (!appendTrackers) return trimmed

        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed

        val prefix = trimmed.substring(0, qIdx + 1)
        val query = trimmed.substring(qIdx + 1)
        val parts = query.split('&').filter { it.isNotEmpty() }

        val nonTrParts = mutableListOf<String>()
        val seenTrackers = LinkedHashSet<String>()
        val keptTrParams = mutableListOf<String>()

        for (part in parts) {
            val eqIdx = part.indexOf('=')
            val key = if (eqIdx >= 0) part.substring(0, eqIdx) else part
            val rawVal = if (eqIdx >= 0) part.substring(eqIdx + 1) else ""
            if (key.equals("tr", ignoreCase = true)) {
                val decoded = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal).trim()
                val normKey = decoded.lowercase(Locale.ROOT)
                if (decoded.isNotEmpty() && seenTrackers.add(normKey) && keptTrParams.size < MAX_TRACKERS) {
                    keptTrParams.add("tr=" + encodeTracker(decoded))
                }
            } else {
                nonTrParts.add(part)
            }
        }

        val sb = StringBuilder(prefix)
        nonTrParts.forEachIndexed { index, part ->
            if (index > 0) sb.append('&')
            sb.append(part)
        }

        var trCount = 0
        for (trParam in keptTrParams) {
            val sep = if (sb.length > prefix.length) "&" else ""
            if (sb.length + sep.length + trParam.length > MAX_MAGNET_LENGTH) break
            sb.append(sep).append(trParam)
            trCount++
        }

        for (tracker in PUBLIC_TRACKERS) {
            if (trCount >= MAX_TRACKERS) break
            val normKey = tracker.lowercase(Locale.ROOT)
            if (!seenTrackers.add(normKey)) continue
            val trParam = "tr=" + encodeTracker(tracker)
            val sep = if (sb.length > prefix.length) "&" else ""
            if (sb.length + sep.length + trParam.length > MAX_MAGNET_LENGTH) break
            sb.append(sep).append(trParam)
            trCount++
        }

        return sb.toString()
    }

    private fun encodeTracker(tracker: String): String =
        URLEncoder.encode(tracker, "UTF-8").replace("+", "%20")

    fun parseSize(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val cleaned = text.replace(",", "").trim()
        val match = SIZE_REGEX.matchEntire(cleaned) ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        if (num < 0.0 || !num.isFinite()) return null
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        val multiplier = when (unit) {
            "tib", "tb" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "gib", "gb" -> 1024.0 * 1024.0 * 1024.0
            "mib", "mb" -> 1024.0 * 1024.0
            "kib", "kb" -> 1024.0
            "b", "" -> 1.0
            else -> return null
        }
        return (num * multiplier).roundToLong()
    }

    fun fmtSize(bytes: Long?): String {
        if (bytes == null || bytes < 0L) return "—"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val tb = gb * 1024.0
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < mb -> String.format(Locale.US, "%.1f KB", bytes / kb)
            bytes < gb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes < tb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            else -> String.format(Locale.US, "%.2f TB", bytes / tb)
        }
    }

    fun parseIsoMs(iso: String?): Long {
        val raw = iso?.trim().orEmpty()
        if (raw.isEmpty()) return 0L

        raw.toLongOrNull()?.let { num ->
            if (num <= 0L) return 0L
            return if (num < 10_000_000_000L) num * 1000L else num
        }

        runCatching { return Instant.parse(raw).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
        runCatching { return ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        runCatching {
            val normalized = raw.replace(' ', 'T')
            return LocalDateTime.parse(normalized).toInstant(ZoneOffset.UTC).toEpochMilli()
        }
        runCatching {
            if (raw.length >= 10) {
                return LocalDate.parse(raw.substring(0, 10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        }
        DATE_FALLBACK_REGEX.find(raw)?.let { m ->
            runCatching {
                val y = m.groupValues[1].toInt()
                val mo = m.groupValues[2].toInt()
                val d = m.groupValues[3].toInt()
                return LocalDate.of(y, mo, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            }
        }
        return 0L
    }

    fun fmtDate(iso: String?): String {
        val ms = parseIsoMs(iso)
        if (ms <= 0L) return "—"
        return Instant.ofEpochMilli(ms)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    /**
     * 列表卡片用的紧凑日期：当年只显示 `MM-DD`，跨年显示 `YY-MM-DD`；
     * 无有效日期返回空串（与上方 [fmtDate] 的占位符区分开）。
     */
    fun fmtShortDate(iso: String?, currentYear: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): String {
        val full = fmtDate(iso)
        if (full.isEmpty() || full == "未知时间" || full.length < 10) return ""
        val y = full.substring(0, 4).toIntOrNull() ?: return ""
        return if (y == currentYear) full.substring(5, 10) else full.substring(2, 10)
    }

    fun extractSpecTags(title: String): List<String> {
        if (title.isBlank()) return emptyList()
        val tags = ArrayList<String>(6)

        when {
            RE_4K.containsMatchIn(title) -> tags.add("4K")
            RE_1080P.containsMatchIn(title) -> tags.add("1080p")
            RE_720P.containsMatchIn(title) -> tags.add("720p")
        }

        if (RE_AV1.containsMatchIn(title)) {
            tags.add("AV1")
        } else if (RE_HEVC.containsMatchIn(title)) {
            tags.add("HEVC")
        }

        if (RE_10BIT.containsMatchIn(title)) tags.add("10bit")

        when {
            RE_REMUX.containsMatchIn(title) -> tags.add("Remux")
            RE_BDRIP.containsMatchIn(title) -> tags.add("BDRip")
            RE_WEBDL.containsMatchIn(title) -> tags.add("WEB-DL")
        }

        if (RE_HDR.containsMatchIn(title)) tags.add("HDR")
        if (RE_ZH_SUB.containsMatchIn(title)) tags.add("简繁")

        return tags.take(4)
    }

    /**
     * 做种/下载数统一清洗：只接受 `0..MAX_PEER_COUNT` 的非负整数。
     * 负值、超过上限一律视为未知（null）；0 是明确的「死种」必须保留。
     */
    fun sanitizePeers(v: Int?): Int? = v?.takeIf { it in 0..MAX_PEER_COUNT }

    /**
     * Long 原值版本：JSON 里的 2^32+（如 4294967327 / 4294967324）必须先按 Long 校验范围再转 Int，
     * 不能先 `toInt()`（会截断成 31 / 28 等小正数）；超限、负数、超 Long 范围的值一律 → null。
     */
    fun sanitizePeersWide(v: Long?): Int? =
        v?.takeIf { it in 0L..MAX_PEER_COUNT.toLong() }?.toInt()

    /**
     * 文本来源（RSS/HTML/正则捕获）解析：只接受纯十进制非负整数文本（允许首尾空白）。
     * 负数、小数、科学计数法、十六进制、非数字字符、超出上限或 Long 溢出的值 → null。
     */
    fun parsePeerText(raw: String?): Int? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty() || !text.all { it in '0'..'9' }) return null
        return sanitizePeersWide(text.toLongOrNull())
    }

    /**
     * JSON 字段解析（seeders/leechers 等）：
     * - JSON 数字：按原始文本严格解析，4294967327 这类 > Int 的大数按 Long 校验后 → null，绝不截断；
     *   负数（-1 / -5）、浮点数（12.5 / 3.0）、科学计数法、布尔、null → null；
     * - JSON 字符串：仅接受纯十进制非负整数字符串（如 "42" / " 7 "），其余 → null。
     */
    fun parsePeerJson(el: JsonElement?): Int? {
        val p = el as? JsonPrimitive ?: return null
        // JsonPrimitive 对数字/布尔/JsonNull 都保留原始字面量；字符串则取内容，
        // 两种情况都用同一套「纯数字文本」规则，避免浮点数被 longOrNull 之外的宽松转换误收。
        return parsePeerText(p.content)
    }

    fun mergeAndDedupe(list: List<BtItem>): List<BtItem> {
        if (list.isEmpty()) return emptyList()

        val result = ArrayList<BtItem>(list.size)
        val hashIndex = LinkedHashMap<String, Int>()

        for (rawItem0 in list) {
            // 合并前统一清洗：即便上游解析遗漏或缓存中残留异常值，也保证进入排序/筛选的只有合法值或 null。
            val rawItem = rawItem0.copy(
                seeders = sanitizePeers(rawItem0.seeders),
                leechers = sanitizePeers(rawItem0.leechers),
            )
            val normHash = normalizeInfoHash(rawItem.infoHash) ?: infoHashOf(rawItem.magnet)
            val normalizedItem = if (normHash != null && rawItem.infoHash != normHash) {
                rawItem.copy(infoHash = normHash)
            } else {
                rawItem
            }

            if (normHash == null) {
                result.add(normalizedItem)
                continue
            }

            val existingIdx = hashIndex[normHash]
            if (existingIdx == null) {
                val initSources = normalizedItem.sources.ifEmpty { listOf(normalizedItem.source) }.distinct()
                val initProviders = normalizedItem.providers.ifEmpty {
                    listOfNotNull(normalizedItem.provider.takeIf { it.isNotBlank() })
                }.distinct()
                hashIndex[normHash] = result.size
                result.add(
                    normalizedItem.copy(
                        infoHash = normHash,
                        sources = initSources,
                        providers = initProviders,
                    )
                )
            } else {
                result[existingIdx] = mergeTwo(result[existingIdx], normalizedItem, normHash)
            }
        }

        return result
    }

    private fun mergeTwo(a: BtItem, b: BtItem, hash: String): BtItem {
        val prioA = SOURCE_PRIORITY[a.source] ?: 0
        val prioB = SOURCE_PRIORITY[b.source] ?: 0
        val primary = if (prioB > prioA) b else a
        val secondary = if (prioB > prioA) a else b

        val mergedSources = LinkedHashSet<String>().apply {
            addAll(a.sources.ifEmpty { listOf(a.source) })
            addAll(b.sources.ifEmpty { listOf(b.source) })
        }.filter { it.isNotBlank() }

        val mergedProviders = LinkedHashSet<String>().apply {
            addAll(a.providers.ifEmpty { listOfNotNull(a.provider.takeIf { it.isNotBlank() }) })
            addAll(b.providers.ifEmpty { listOfNotNull(b.provider.takeIf { it.isNotBlank() }) })
        }.filter { it.isNotBlank() }

        val mergedSeeders = maxNullableInt(a.seeders, b.seeders)
        val mergedLeechers = maxNullableInt(a.leechers, b.leechers)
        val mergedSize = maxNullableLong(a.size, b.size)
        val mergedFileCount = maxNullableInt(a.fileCount, b.fileCount)

        val msA = parseIsoMs(a.createdAt)
        val msB = parseIsoMs(b.createdAt)
        val mergedCreatedAt = when {
            msA >= msB && !a.createdAt.isNullOrBlank() -> a.createdAt
            !b.createdAt.isNullOrBlank() -> b.createdAt
            else -> a.createdAt
        }

        val mergedMagnet = pickBetterMagnet(a.magnet, b.magnet) ?: magnetOf(hash, primary.title)
        val mergedTorrent = primary.torrent?.takeIf { it.isNotBlank() }
            ?: secondary.torrent?.takeIf { it.isNotBlank() }
        val mergedHref = primary.href?.takeIf { it.isNotBlank() }
            ?: secondary.href?.takeIf { it.isNotBlank() }
        val mergedPublisher = primary.publisher.ifBlank { secondary.publisher }
        val mergedType = if (primary.type.isNotBlank() && primary.type != "其他") {
            primary.type
        } else {
            secondary.type.ifBlank { "其他" }
        }
        val mergedFormat = primary.format?.takeIf { it.isNotBlank() }
            ?: secondary.format?.takeIf { it.isNotBlank() }
        val mergedTitle = primary.title.ifBlank { secondary.title }
        val mergedProvider = primary.provider.ifBlank { secondary.provider }

        return primary.copy(
            title = mergedTitle,
            provider = mergedProvider,
            sources = mergedSources,
            providers = mergedProviders,
            type = mergedType,
            size = mergedSize,
            createdAt = mergedCreatedAt,
            magnet = mergedMagnet,
            torrent = mergedTorrent,
            href = mergedHref,
            publisher = mergedPublisher,
            seeders = mergedSeeders,
            leechers = mergedLeechers,
            infoHash = hash,
            fileCount = mergedFileCount,
            format = mergedFormat,
        )
    }

    private fun pickBetterMagnet(m1: String?, m2: String?): String? {
        val s1 = m1?.trim().orEmpty()
        val s2 = m2?.trim().orEmpty()
        if (s1.isEmpty()) return s2.ifEmpty { null }
        if (s2.isEmpty()) return s1
        val tr1 = s1.contains("&tr=", ignoreCase = true) || s1.contains("?tr=", ignoreCase = true)
        val tr2 = s2.contains("&tr=", ignoreCase = true) || s2.contains("?tr=", ignoreCase = true)
        return when {
            tr1 && !tr2 -> s1
            tr2 && !tr1 -> s2
            s2.length > s1.length -> s2
            else -> s1
        }
    }

    private fun maxNullableInt(a: Int?, b: Int?): Int? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }

    private fun maxNullableLong(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }

    fun sortItems(list: List<BtItem>, field: SortField, order: SortOrder): List<BtItem> {
        if (list.size <= 1) return list
        val dir = if (order == SortOrder.ASC) 1 else -1
        val dateMsMap: Map<BtItem, Long?>? = if (field == SortField.DATE) {
            HashMap<BtItem, Long?>(list.size).apply {
                for (item in list) {
                    put(item, parseIsoMs(item.createdAt).takeIf { it > 0L })
                }
            }
        } else {
            null
        }

        return list.sortedWith { a, b ->
            val cmp = when (field) {
                SortField.SEEDERS -> compareNullable(a.seeders, b.seeders, dir)
                SortField.DATE -> compareNullable(dateMsMap?.get(a), dateMsMap?.get(b), dir)
                SortField.SIZE -> {
                    val sa = a.size?.takeIf { it > 0L }
                    val sb = b.size?.takeIf { it > 0L }
                    compareNullable(sa, sb, dir)
                }
                SortField.NAME -> {
                    val na = a.title.trim().lowercase(Locale.ROOT).ifEmpty { null }
                    val nb = b.title.trim().lowercase(Locale.ROOT).ifEmpty { null }
                    compareNullable(na, nb, dir)
                }
            }
            if (cmp != 0) cmp else a.title.compareTo(b.title, ignoreCase = true)
        }
    }

    private fun <T : Comparable<T>> compareNullable(a: T?, b: T?, dir: Int): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b) * dir
    }

    fun detectFileType(item: BtItem): FileType {
        val fmt = item.format.orEmpty().lowercase(Locale.ROOT)
        val cat = item.type.lowercase(Locale.ROOT)
        val title = item.title

        if (fmt.isNotBlank()) {
            when {
                "video" in fmt || "movie" in fmt || "tv" in fmt -> return FileType.VIDEO
                "image" in fmt || "pic" in fmt || "photo" in fmt -> return FileType.IMAGE
                "audio" in fmt || "music" in fmt -> return FileType.AUDIO
                "archive" in fmt || "compress" in fmt -> return FileType.ARCHIVE
                "doc" in fmt || "book" in fmt || "text" in fmt -> return FileType.DOC
                "app" in fmt || "soft" in fmt || "game" in fmt || "program" in fmt -> return FileType.APP
            }
        }

        // 视频强特征（分辨率/编码/封装后缀）或视频类 cat 优先判为视频，避免被宽泛中文词（游戏/漫画/音乐）劫持；
        // 仅当不存在明确的非视频后缀时才生效，防止「4K Wallpaper.png」这类被误判为视频。
        val strongVideo = RE_FT_VIDEO_STRONG.containsMatchIn(title)
        val videoCat = cat == "动画" || cat == "日剧" || cat == "特摄" || cat == "raw"
        val nonVideoExt = RE_FT_NON_VIDEO_EXT.containsMatchIn(title)
        if ((strongVideo || videoCat) && !nonVideoExt) return FileType.VIDEO

        return when {
            RE_FT_IMAGE_STRONG.containsMatchIn(title) -> FileType.IMAGE
            cat == "音乐" || RE_FT_AUDIO_STRONG.containsMatchIn(title) -> FileType.AUDIO
            cat == "漫画" || RE_FT_DOC_STRONG.containsMatchIn(title) -> FileType.DOC
            RE_FT_ARCHIVE_STRONG.containsMatchIn(title) -> FileType.ARCHIVE
            cat == "游戏" || RE_FT_APP_STRONG.containsMatchIn(title) -> FileType.APP
            videoCat || RE_FT_VIDEO.containsMatchIn(title) -> FileType.VIDEO
            else -> FileType.ALL
        }
    }

    fun filterItems(
        list: List<BtItem>,
        typeFilter: String,
        filterText: String,
        quickFilters: Set<String>,
        sizeRange: SizeRange,
        timeRange: TimeRange,
        grabbedKeys: Set<String>,
        searchQuery: String = "",
        matchMode: MatchMode = MatchMode.BROAD,
        fileType: FileType = FileType.ALL,
    ): List<BtItem> {
        if (list.isEmpty()) return emptyList()

        val tokens = filterText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val includeTerms = mutableListOf<String>()
        val excludeTerms = mutableListOf<String>()
        for (t in tokens) {
            if (t.startsWith("-") && t.length > 1) {
                excludeTerms.add(t.substring(1).lowercase(Locale.ROOT))
            } else {
                includeTerms.add(t.lowercase(Locale.ROOT))
            }
        }

        val nowMs = System.currentTimeMillis()
        val maxAgeMs = timeRange.days?.let { it * 86_400_000L }
        val hasSearchQuery = searchQuery.isNotBlank()

        return list.filter { item ->
            if (hasSearchQuery && !isRelevantItem(item.title, searchQuery, matchMode)) {
                return@filter false
            }

            if (typeFilter.isNotBlank() && typeFilter != "全部" && item.type != typeFilter) {
                return@filter false
            }

            if (fileType != FileType.ALL && detectFileType(item) != fileType) {
                return@filter false
            }

            if (includeTerms.isNotEmpty() || excludeTerms.isNotEmpty()) {
                val haystack = "${item.title} ${item.publisher} ${item.provider} ${item.source}"
                    .lowercase(Locale.ROOT)
                if (includeTerms.any { it !in haystack }) return@filter false
                if (excludeTerms.any { it in haystack }) return@filter false
            }

            for (qf in quickFilters) {
                val ok = when (qf.lowercase(Locale.ROOT)) {
                    "1080p" -> RE_1080P.containsMatchIn(item.title)
                    "4k" -> RE_4K.containsMatchIn(item.title)
                    "hevc" -> RE_HEVC.containsMatchIn(item.title)
                    "batch" -> item.type == "合集" || RE_BATCH.containsMatchIn(item.title)
                    "seeded" -> (item.seeders ?: 0) > 0
                    // 隐藏死种：保留做种数未知（null）的源结果，只剔除明确为 0/负的已知死种。
                    "hidedead" -> item.seeders == null || item.seeders > 0
                    "seed5" -> item.seeders != null && item.seeders >= 5
                    "seed20" -> item.seeders != null && item.seeders >= 20
                    "ungrabbed" -> item.canonicalKey() !in grabbedKeys
                    else -> true
                }
                if (!ok) return@filter false
            }

            if (sizeRange != SizeRange.ALL) {
                val sz = item.size ?: return@filter false
                val okSize = when (sizeRange) {
                    SizeRange.ALL -> true
                    SizeRange.LT_1G -> sz < GB
                    SizeRange.G1_TO_5G -> sz in GB..(5L * GB)
                    SizeRange.G5_TO_20G -> sz in (5L * GB)..(20L * GB)
                    SizeRange.GT_20G -> sz > 20L * GB
                }
                if (!okSize) return@filter false
            }

            if (maxAgeMs != null) {
                val ms = parseIsoMs(item.createdAt)
                if (ms <= 0L || (nowMs - ms) > maxAgeMs) return@filter false
            }

            true
        }
    }

    fun parseMirrors(input: String): List<String> {
        val result = LinkedHashSet<String>()
        for (raw in input.split(Regex("[,;\\s]+"))) {
            val cleaned = raw.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
                .trim()
                .lowercase(Locale.ROOT)
            if (cleaned.isEmpty()) continue
            if (isSafePublicHost(cleaned)) {
                result.add(cleaned)
            }
        }
        return if (result.isEmpty()) DEFAULT_MIRRORS else result.toList()
    }

    private fun isSafePublicHost(host: String): Boolean {
        if (host.contains(':') || host.contains('[') || host.contains(']')) return false
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan")
        ) {
            return false
        }
        val ipMatch = IPV4_REGEX.matchEntire(host)
        if (ipMatch != null) {
            val a = ipMatch.groupValues[1].toIntOrNull() ?: return false
            val b = ipMatch.groupValues[2].toIntOrNull() ?: return false
            val c = ipMatch.groupValues[3].toIntOrNull() ?: return false
            val d = ipMatch.groupValues[4].toIntOrNull() ?: return false
            if (a > 255 || b > 255 || c > 255 || d > 255) return false
            if (a == 0 || a == 10 || a == 127) return false
            if (a == 169 && b == 254) return false
            if (a == 192 && b == 168) return false
            if (a == 172 && b in 16..31) return false
            if (a == 100 && b in 64..127) return false
            if (a >= 224) return false
            return true
        }
        return HOST_VALID_REGEX.matches(host)
    }

    /**
     * 为 Compose 列表生成稳定且唯一的 key：
     * - 首次出现的条目直接使用 `canonicalKey()`（不拼接列表下标），避免插入/重排时因位置变化触发整行重建或跳动；
     * - 若同一列表中出现重复 `canonicalKey()`（例如无 Hash 条目冲突），仅对重复项追加独立于列表下标的 `#dupN` 后缀。
     */
    fun stableItemKeys(items: List<BtItem>): List<String> {
        val seen = HashMap<String, Int>(items.size)
        return items.map { item ->
            val base = item.canonicalKey()
            val count = seen[base] ?: 0
            seen[base] = count + 1
            if (count == 0) base else "$base#dup$count"
        }
    }
}
