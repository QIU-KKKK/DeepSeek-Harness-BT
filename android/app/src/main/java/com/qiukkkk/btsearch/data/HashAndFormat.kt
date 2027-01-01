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
    private val V2_TOPIC = Regex("1220[0-9a-f]{64}")
    // 阶段 31：数字 token 允许小数点与逗号混排（"1,234.5 GB" / "15,74 GB" / "1,234 GB"）。
    // 单位补齐与插件/桌面一致的 P/PiB（1024^5）；单位仍可选，保留 Android 既有纯数字按 B 的语义。
    private val SIZE_REGEX = Regex("(?i)^\\s*(\\d+(?:[.,]\\d+)*)\\s*(pib|pb|tib|tb|gib|gb|mib|mb|kib|kb|b)?\\s*$")
    // 逗号约定（与插件 parseSize / 桌面 _parse_size 一致）：整个数字 token 形如 `\d+,\d{1,2}`
    // （无小数点、逗号后 1–2 位）→ 小数逗号；其余（"1,234.5" / "1,234" 等）逗号按千分位删除。
    private val SIZE_DECIMAL_COMMA_REGEX = Regex("^\\d+,\\d{1,2}$")
    // Android 的 `\s` 默认只匹配 ASCII 空白：HTML 里的字面 NBSP / 数字实体（&#160;）需先归一为普通空格，
    // 旧实现会让 "15.74\u00A0GB" 这类输入整段失配返回 null。显式 Unicode 空白类，不用 (?U) 等 Android 不兼容 flag。
    private val SIZE_SPACE_REGEX = Regex("[\\s\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+")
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
    // ------------------------------------------------------------------
    // 阶段 35：fileType 判定统一（三端 canonical 规范：bt-local-build-phase35/FILETYPE-SPEC.md）。
    // 只使用 Android 兼容的 java.util.regex 语法（无 UNICODE_CHARACTER_CLASS / CANON_EQ / (?U)）；
    // 扩展名证据只取标题**末尾真实后缀**（`\.(ext)\s*$`），英文关键词用显式 ASCII 边界
    // `(?<![a-z0-9]) … (?![a-z0-9])`，中文关键词直接子串匹配。
    // ------------------------------------------------------------------
    private fun ftEndExtRegex(exts: List<String>): Regex =
        Regex("(?i)\\.(?:" + exts.joinToString("|") + ")\\s*$")

    /** 关键词集合：含非 ASCII 字符的（中文）按子串匹配；纯 ASCII 的按规范加显式 ASCII 边界。 */
    private fun ftKeywordRegex(patterns: List<String>): Regex {
        val plain = patterns.filter { p -> p.any { it.code > 127 } }
        val ascii = patterns.filter { p -> p.none { it.code > 127 } }
        val parts = ArrayList<String>(2)
        if (plain.isNotEmpty()) parts.add("(?:" + plain.joinToString("|") + ")")
        if (ascii.isNotEmpty()) parts.add("(?<![a-z0-9])(?:" + ascii.joinToString("|") + ")(?![a-z0-9])")
        return Regex(parts.joinToString("|"))
    }

    /** VIDEO_CATS（cat 已 trim + lowercase）：含 合集。 */
    private val FT_VIDEO_CATS: Set<String> = setOf("动画", "电影", "剧集", "日剧", "特摄", "raw", "合集")

    private val FT_IMAGE_EXT = listOf("jpeg", "jpg", "png", "gif", "webp", "bmp", "tiff", "psd", "heic", "avif", "svg", "ico", "raw")
    private val FT_AUDIO_EXT = listOf("flac", "mp3", "wav", "aac", "ape", "alac", "ogg", "opus", "m4a", "wma", "dsf", "dff")
    private val FT_DOC_EXT = listOf("pdf", "epub", "mobi", "azw3", "djvu", "txt", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "rtf")
    private val FT_ARCHIVE_EXT = listOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "cbz", "cbr", "cab")
    private val FT_APP_EXT = listOf("exe", "msi", "apk", "ipa", "dmg", "pkg", "deb", "rpm", "appimage", "nsp", "xci", "cia", "vpk")
    private val FT_VIDEO_STRONG_EXT = listOf("mp4", "mkv", "avi", "mov", "m2ts")
    private val FT_VIDEO_FALLBACK_EXT = listOf("wmv", "flv", "webm", "ts", "mpg", "mpeg", "rmvb", "m4v", "vob")
    private val FT_NON_VIDEO_EXT = FT_IMAGE_EXT + FT_AUDIO_EXT + FT_DOC_EXT + FT_ARCHIVE_EXT + FT_APP_EXT + listOf("iso")

    private val RE_FT_VIDEO_STRONG_END = ftEndExtRegex(FT_VIDEO_STRONG_EXT)
    private val RE_FT_VIDEO_FALLBACK_END = ftEndExtRegex(FT_VIDEO_FALLBACK_EXT)
    private val RE_FT_IMAGE_END = ftEndExtRegex(FT_IMAGE_EXT)
    private val RE_FT_AUDIO_END = ftEndExtRegex(FT_AUDIO_EXT)
    private val RE_FT_DOC_END = ftEndExtRegex(FT_DOC_EXT)
    private val RE_FT_ARCHIVE_END = ftEndExtRegex(FT_ARCHIVE_EXT)
    private val RE_FT_APP_END = ftEndExtRegex(FT_APP_EXT)
    private val RE_FT_NON_VIDEO_END = ftEndExtRegex(FT_NON_VIDEO_EXT)

    private val FT_VIDEO_STRONG_WORD_PATTERNS = listOf(
        "2160p", "1080[pi]", "720[pi]", "4k", "hevc", "x265", "x264", "av1",
        "bdrip", "web[\\s._-]?dl", "webrip", "remux",
    )
    private val FT_VIDEO_FALLBACK_WORD_PATTERNS = FT_VIDEO_STRONG_WORD_PATTERNS + listOf(
        "480p", "uhd", "fhd", "h\\.?265", "h\\.?264", "hdtv", "dvdrip", "hdrip",
        "电影", "剧场版", "新番", "全集", "字幕", "生肉", "日剧", "美剧", "纪录片", "合集",
    )
    private val FT_IMAGE_WORD_PATTERNS = listOf(
        "画集", "写真", "图包", "图集", "壁纸", "插画", "套图", "相册", "美图", "原图", "cg集",
        "artbook", "photobook", "pixiv", "fanbox", "wallpapers?", "images?", "pictures?", "gallery", "cosplay", "gravure",
    )
    private val FT_AUDIO_WORD_PATTERNS = listOf(
        "无损", "原声", "专辑", "广播剧", "有声书",
        "flac", "mp3", "wav", "alac", "ape", "dsd", "ost", "soundtrack", "discography", "lossless",
        "hi-?res", "audiobook", "podcast",
    )
    private val FT_DOC_WORD_PATTERNS = listOf(
        "电子书", "书籍", "杂志", "小说", "轻小说", "漫画", "文档", "教程", "教材", "讲义",
        "pdf", "epub", "mobi", "azw3", "ebooks?", "books?", "novel", "manga", "comics?", "magazine",
        "tutorial", "course", "manual",
    )
    private val FT_ARCHIVE_WORD_PATTERNS = listOf("压缩包", "合辑", "zip", "rar", "7z", "cbz", "cbr", "archive")
    private val FT_APP_WORD_PATTERNS = listOf(
        "软件", "安装包", "系统", "镜像", "破解", "绿色版", "游戏",
        "ubuntu", "debian", "windows", "macos", "android", "apk", "exe", "msi", "dmg", "installer",
        "portable", "repack", "fitgirl", "dodi", "codex", "plaza", "gog", "steam", "switch", "nsp", "xci",
        "ps4", "ps5", "software", "games?",
    )

    private val RE_FT_VIDEO_STRONG_WORDS = ftKeywordRegex(FT_VIDEO_STRONG_WORD_PATTERNS)
    private val RE_FT_VIDEO_FALLBACK_WORDS = ftKeywordRegex(FT_VIDEO_FALLBACK_WORD_PATTERNS)
    private val RE_FT_IMAGE_WORDS = ftKeywordRegex(FT_IMAGE_WORD_PATTERNS)
    private val RE_FT_AUDIO_WORDS = ftKeywordRegex(FT_AUDIO_WORD_PATTERNS)
    private val RE_FT_DOC_WORDS = ftKeywordRegex(FT_DOC_WORD_PATTERNS)
    private val RE_FT_ARCHIVE_WORDS = ftKeywordRegex(FT_ARCHIVE_WORD_PATTERNS)
    private val RE_FT_APP_WORDS = ftKeywordRegex(FT_APP_WORD_PATTERNS)

    // ------------------------------------------------------------------
    // 阶段 11：内容类型统一分类（新增 电影 / 剧集 + 高置信标题回退）
    //
    // 兼容性：只使用 java.util.regex.Pattern（Kotlin Regex）默认支持的语法，
    // 绝不使用 UNICODE_CHARACTER_CLASS / CANON_EQ / (?U) 等 Android 不兼容 flag。
    // 英文 token 统一用显式 ASCII 边界 `(?<![a-z0-9]) … (?![a-z0-9])`，而不是 java 的 `\b`：
    //   * 避免依赖 \w 的 Unicode 语义（Android 默认 \w 为 ASCII，中文邻接处行为容易踩坑）；
    //   * 保证 "Ghost" 不命中 ost、"Erai-raws" 不命中 raw、"S01E01" 不被拆坏。
    // 标题先经 simplifyForType 做小写 + 常用繁→简映射（動畫→动画、日劇→日剧、電影→电影…），
    // 但保留连字符/方括号，所以发布组 [Erai-raws] 仍能整体匹配。
    // ------------------------------------------------------------------
    private val RE_TYPE_TOKEN_SPLIT = Regex("[^a-z0-9]+")
    private val RE_TYPE_MANGA = Regex("漫画|漫畫|(?<![a-z0-9])(?:manga|comics?)(?![a-z0-9])")
    // 阶段 30：Knaben "Books"/"Books / EBooks" 类别的标题漫画特征（卷号）。
    // 只认显式的 v01-14 / vol. 1 / volume 2 这类卷号标记；不把泛化的中文「卷」当特征，避免把小说误判为漫画。
    private val RE_TYPE_MANGA_VOLUME = Regex(
        "(?<![a-z0-9])(?:v\\d{1,3}(?:\\s*[-~–—]\\s*v?\\d{1,3})?" +
            "|vol(?:ume)?\\.?\\s*\\d{1,3}(?:\\s*[-~–—]\\s*(?:vol(?:ume)?\\.?\\s*)?\\d{1,3})?)(?![a-z0-9])",
    )
    // 阶段 26：拆分「明确音乐主题」与「音频格式证据」。
    // 明确音乐主题（音乐/音樂、独立 ost/album/soundtrack/music）始终优先；
    // 音频格式证据（独立 flac/mp3/lossless）只有在没有视频规格时才判音乐，
    // 避免 "[H-Enc] 葬送的芙莉莲 ... (BDRip 1080p HEVC FLAC)" 这类带视频证据的动画被误判为音乐。
    private val RE_TYPE_MUSIC_EXPLICIT = Regex("音乐|音樂|(?<![a-z0-9])(?:ost|album|soundtrack|music)(?![a-z0-9])")
    private val RE_TYPE_MUSIC_FORMAT = Regex("(?<![a-z0-9])(?:flac|mp3|lossless)(?![a-z0-9])")
    private val RE_TYPE_BATCH = Regex("合集|全集|季度全集|全季|全\\s*\\d+\\s*[集话話期]|(?<![a-z0-9])(?:batch|complete)(?![a-z0-9])")
    // 阶段 31：与插件/桌面统一为 j-drama / jdrama / dorama（ASCII 边界；中文 日剧/真人 保持）。
    private val RE_TYPE_JDRAMA = Regex("日剧|日劇|真人|(?<![a-z0-9])(?:j-?drama|dorama)(?![a-z0-9])")
    // 只有独立的 raw 才算 RAW：Erai-raws / raw 1080p 以外的 "raws" 不命中。
    private val RE_TYPE_RAW = Regex("生肉|(?<![a-z0-9])raw(?![a-z0-9])")
    // 阶段 33：三端统一精确词表 —— 中文 特摄/特攝/假面骑士/假面騎士/奥特曼/奧特曼/超级战队/超級戰隊
    // + ASCII 边界英文 ultraman/kamen rider/super sentai/tokusatsu；裸 rider / sentai 不命中
    // （"Easy Rider 1969 1080p" 不得误判特摄）。分类前会经 simplifyForType 小写 + 繁→简，
    // 所以 TRAD_TO_SIMP 同步补齐「級/隊/奧」，保证「超級戰隊」「奧特曼」等繁体词仍命中。
    private val RE_TYPE_TOKUSATSU = Regex("特摄|特攝|假面骑士|假面騎士|奥特曼|奧特曼|超级战队|超級戰隊|(?<![a-z0-9])(?:ultraman|kamen\\s*rider|super\\s*sentai|tokusatsu)(?![a-z0-9])")
    // 动画强特征：中文 动画/動畫/卡通、英文独立词 anime/animation/cartoon，或明确动漫发布组
    // （含俄语动漫字幕组 AniLibria / AniBaza / AniDub，以及阶段 21 加入的 StudioBand：
    //   StudioBand / Studio Band / studio-band 等由 studio[\s._-]*band 命中；独立/ASCII 边界、大小写不敏感由 simplifyForType 小写保证。
    //   ASCII 边界保证 StudioBandit / Studio Bandits 不命中）。
    // 1080p/720p/webrip/bdrip/mp4/mkv 本身不再算动画。
    private val RE_TYPE_ANIME = Regex("动画|動畫|卡通|(?<![a-z0-9])(?:anime|animation|cartoon|subsplease|erai[-_ ]?raws|toonshub|horriblesubs|anilibria|anibaza|anidub|studio[\\s._-]*band)(?![a-z0-9])")
    // 剧集：SxxExx（含 S01.E01 与可选版本后缀 S01E20v2）、Season N、Episode N、EPxx、第N集/第N话/第N期、第N季、
    // 独立 TV/Series，以及与插件一致的 剧集/电视剧/美剧/英剧/韩剧/连续剧 中文词（繁→简由 simplifyForType 处理）。
    // 阶段 30：版本后缀只放宽 v\\d+，其后仍不得紧跟字母数字（S01E20x / S01E20v2x 不命中）；
    // e 后 1..3 位集数保持与插件/桌面一致（S01E200 仍按三位集数命中，不是本轮新增行为）。
    private val RE_TYPE_SERIES = Regex(
        "(?<![a-z0-9])s\\d{1,2}\\s*\\.?\\s*e\\d{1,3}(?=(?:v\\d+)?(?![a-z0-9]))" +
            // 独立季标记 S05 / S2（SxxExx 已由上一条覆盖；不匹配 PS5 这类前缀为字母的串）。
            "|(?<![a-z0-9])s\\d{1,2}(?![a-z0-9])" +
            "|(?<![a-z0-9])season\\s*\\.?\\s*\\d{1,2}(?![a-z0-9])" +
            // 阶段 31：序数季（2nd Season / 3rd Season，与插件/桌面一致；仅 1–2 位数字 + 空白 + season）。
            "|(?<![a-z0-9])\\d{1,2}(?:st|nd|rd|th)\\s+season(?![a-z0-9])" +
            "|(?<![a-z0-9])episode\\s*\\.?\\s*\\d{1,4}(?![a-z0-9])" +
            "|(?<![a-z0-9])ep\\.?\\s*\\d{1,4}(?![a-z0-9])" +
            // 阶段 31：中文数字/全角字符集统一为三端超集（含 万/萬、千、零、〇、两/兩）。
            "|第\\s*[0-9０-９一二三四五六七八九十百千万萬千零〇两兩]+\\s*[集话話期]" +
            "|第\\s*[0-9０-９一二三四五六七八九十百千万萬千零〇两兩]+\\s*季" +
            "|剧集|电视剧|美剧|英剧|韩剧|连续剧" +
            "|(?<![a-z0-9])(?:tv|series)(?![a-z0-9])",
    )
    // 游戏（最终对齐版）：
    //  - 明确游戏（无条件）：中文 游戏/遊戲、pc game(s)、fitgirl、switch nsp/nsp/xci；
    //  - 泛化词（仅非视频规格时）：repack、独立词 switch；裸 game(s) 已移除（PC Game/FitGirl 已覆盖），
    //    避免 "Game of Thrones (2011)" 这类无季标记剧名落游戏；
    //  - 剧集/动画/日剧等判定在游戏之前，所以 "Game of Thrones S05" 先命中独立季标记 → 剧集。
    //  - "Dune Part Two 2024 REPACK 2160p BluRay"：repack 是泛化词但有视频规格 → 不判游戏 → 电影。
    private val RE_TYPE_GAME = Regex("游戏|遊戲|(?<![a-z0-9])(?:pc\\s*games?|fitgirl|switch\\s*nsp|nsp|xci)(?![a-z0-9])")
    private val RE_TYPE_GAME_WEAK = Regex("(?<![a-z0-9])(?:repack|switch)(?![a-z0-9])")
    private val RE_TYPE_MOVIE_WORD = Regex("电影|電影|(?<![a-z0-9])(?:movies?|films?)(?![a-z0-9])")
    private val RE_TYPE_YEAR = Regex("(?<![0-9])(?:19[0-9]{2}|20[0-9]{2})(?![0-9])")
    // 资源规格 / 视频强特征（不含裸 "web"/"iso" 这类过于宽泛的词）。
    // 阶段 31 最终对齐：补独立 `hdr` token（ASCII 边界，与桌面 _VIDEOISH_RE 一致；只认精确 hdr，不加 hdr10）。
    // `hdr` 后仍不得紧跟字母数字，故 HDR10 / HDR10+ / HDRip 不会命中该 token（HDRip 仍由既有 hdrip 覆盖）。
    private val RE_TYPE_VIDEO_SPEC = Regex("(?<![a-z0-9])(?:2160p|1080[pi]|720[pi]|480p|4k|uhd|blu-?ray|bdrip|brrip|web-?rip|web-?dl|webdl|remux|dvdrip|hdtv|hdrip|x264|x265|h\\.?264|h\\.?265|hevc|av1|avc|10bit|mp4|mkv|avi|m4v|wmv|flv|webm|m2ts|1920x1080|1280x720|3840x2160|hdr)(?![a-z0-9])")
    // 图片/音频/文档后缀优先排除电影误判（如 "Wallpaper Pack 4K.png"、"OST FLAC"）。
    private val RE_TYPE_NON_VIDEO_EXT = Regex("\\.(?:png|jpe?g|webp|gif|bmp|svg|tiff?|psd|flac|mp3|wav|ape|alac|ogg|m4a|wma|dsf|dff|pdf|epub|mobi|azw3|djvu|cbr|cbz)\\b")

    /** 分类专用轻量归一化：小写 + 常用繁→简（复用搜索用的映射表），保留标点与发布组名。 */
    private fun simplifyForType(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        var needsMap = false
        for (ch in lower) {
            if (TRAD_TO_SIMP.containsKey(ch)) {
                needsMap = true
                break
            }
        }
        if (!needsMap) return lower
        return buildString(lower.length) {
            for (ch in lower) append(TRAD_TO_SIMP[ch] ?: ch)
        }
    }

    /** 强动画特征（用于来源类别为 TV / Movie 时决定是否优先判为动画）。 */
    private fun isStrongAnimeTitle(title: String): Boolean = RE_TYPE_ANIME.containsMatchIn(simplifyForType(title))

    /**
     * 阶段 33：标题是否命中统一特摄词表（纯 Kotlin，供 Nyaa 4_*、TPB 205/208、Knaben TV 等类别优先判断）。
     * 阶段 34：特摄覆盖只用于 TV/Series/Live-Action 类别及标题回退；Knaben Movies 等明确电影类别不覆盖。
     * 命中：中文 特摄/特攝/假面骑士/假面騎士/奥特曼/奧特曼/超级战队/超級戰隊（含繁简混写经 simplifyForType 归一）；
     * ASCII 边界英文 ultraman / kamen rider / super sentai / tokusatsu。
     * 不命中：裸 rider / sentai（"Easy Rider 1969 1080p"、"Rider 1080p"、"Sentai 1080p"）。
     */
    fun isTokusatsuTitle(title: String): Boolean = RE_TYPE_TOKUSATSU.containsMatchIn(simplifyForType(title))

    /**
     * 阶段 30：标题是否含漫画特征（供 Knaben "Books" 类别拆分，纯 Kotlin 可单测）。
     * 命中：中文 漫画/漫畫、独立词 manga/comic/comics、卷号 v01-14 / v2 / vol. 1 / volume 2（含区间）。
     * 不命中：普通小说标题（含「第一卷」这类中文卷字也不用，避免宽泛误判）、仅含 "v" 的普通单词。
     */
    fun hasMangaTitleCue(title: String): Boolean {
        val t = simplifyForType(title)
        return RE_TYPE_MANGA.containsMatchIn(t) || RE_TYPE_MANGA_VOLUME.containsMatchIn(t)
    }

    /**
     * 高置信标题回退：只在来源没有给出明确类型（raw 为 "Video"/"Other"/空）时使用。
     * 顺序：漫画 → 音乐 → 合集 → RAW → 特摄 → 日剧 → 动画 → 剧集 → 游戏 → 电影 → 其他。
     *  - 1080p/720p/webrip/bdrip/mp4/mkv 本身不再算动画；
     *  - 英文 "drama" 不再判日剧（只有中文 日剧/日劇/真人 或 j-drama）；
     *  - 动画/日剧等更明确的类型优先于剧集，剧集优先于电影。
     */
    fun guessTypeFromTitle(title: String): String {
        val t = simplifyForType(title)
        if (t.isBlank()) return "其他"
        return when {
            RE_TYPE_MANGA.containsMatchIn(t) -> "漫画"
            RE_TYPE_MUSIC_EXPLICIT.containsMatchIn(t) ||
                (RE_TYPE_MUSIC_FORMAT.containsMatchIn(t) && !RE_TYPE_VIDEO_SPEC.containsMatchIn(t)) -> "音乐"
            RE_TYPE_BATCH.containsMatchIn(t) -> "合集"
            RE_TYPE_RAW.containsMatchIn(t) -> "RAW"
            RE_TYPE_TOKUSATSU.containsMatchIn(t) -> "特摄"
            RE_TYPE_JDRAMA.containsMatchIn(t) -> "日剧"
            RE_TYPE_ANIME.containsMatchIn(t) -> "动画"
            RE_TYPE_SERIES.containsMatchIn(t) -> "剧集"
            RE_TYPE_GAME.containsMatchIn(t) ||
                (RE_TYPE_GAME_WEAK.containsMatchIn(t) && !RE_TYPE_VIDEO_SPEC.containsMatchIn(t)) -> "游戏"
            isMovieTitle(t) -> "电影"
            else -> "其他"
        }
    }

    private fun isMovieTitle(simplifiedLower: String): Boolean {
        // 图片/音频/文档类后缀明确不是电影（先于 "movie"/规格词判断）。
        if (RE_TYPE_NON_VIDEO_EXT.containsMatchIn(simplifiedLower)) return false
        if (RE_TYPE_MOVIE_WORD.containsMatchIn(simplifiedLower)) return true
        // 4 位年份（1900–2099）+ 资源规格，或 videoish 兜底（且非剧集/动画等更高优先类型）。
        if (RE_TYPE_YEAR.containsMatchIn(simplifiedLower) && RE_TYPE_VIDEO_SPEC.containsMatchIn(simplifiedLower)) return true
        return RE_TYPE_VIDEO_SPEC.containsMatchIn(simplifiedLower)
    }

    /**
     * 统一来源分类 + 标题回退。
     *
     * 来源给出明确类别时优先按来源映射（Nyaa/DMHY/ACGNX/Knaben/LimeTorrents/TorrentDownloads/TPB/YTS/EZTV…），
     * 只有来源没有明确类型时才回退 [guessTypeFromTitle]：
     *  - 明确来源（raw 非空）：合集、动画、音乐、日剧、RAW、特摄、游戏、漫画（books/comics/manga）、
     *    电影（movie/film）、剧集（tv/television/series）；
     *    其中 movie / tv 在标题带强动画特征（含动漫发布组）时判为动画；
     *    阶段 34：特摄标题覆盖只作用于 tv/series 分支，movie/film 等明确电影类别保持 强动画→动画、否则→电影；
     *  - raw 为 "Video"/"Other"/"Audio"-like 的泛化格式时：只有能映射到明确内容的才采用，否则回退标题；
     *  - raw 为空：直接标题回退。
     */
    fun normalizeCategory(raw: String, title: String): String {
        val r = raw.trim()
        if (r.isEmpty()) return guessTypeFromTitle(title)
        val low = r.lowercase(Locale.ROOT)
        val toks = low.split(RE_TYPE_TOKEN_SPLIT).filter { it.isNotEmpty() }.toSet()
        val simp = simplifyForType(r)

        val rawBatch = "合集" in simp || "全集" in simp || "季度全集" in r || "batch" in toks || "complete" in toks
        val rawAnime = "动画" in simp || "卡通" in simp || "anime" in toks || "animation" in toks || "cartoon" in toks
        val rawMusic = "音乐" in simp || "music" in toks || "audio" in toks
        val rawJdrama = "日剧" in simp || "真人" in simp || "live action" in low ||
            "j-drama" in low || "jdrama" in toks
        // TokyoTosho RSS 的真实类别是 "Raws"（复数），旧逻辑只认独立 raw → 回退标题；
        // 阶段 26 与桌面/插件统一：Raws / RAW / Raw 等类别都归 RAW，Batch/Complete 仍归合集。
        val rawRaw = "生肉" in simp || "raw" in toks || "raws" in toks
        val rawTokusatsu = "特摄" in simp || "特攝" in r || "tokusatsu" in toks
        val rawGame = "游戏" in simp || "game" in toks || "games" in toks || "gaming" in toks
        val rawManga = "漫画" in simp || "manga" in toks || "comic" in toks || "comics" in toks
        // 阶段 30：Knaben "Books"/"Books / EBooks" 不再一律归漫画：
        // 标题带漫画特征（hasMangaTitleCue）→ 漫画，否则 → 其他（不落回标题的电影/动画/剧集猜测）。
        val rawBooks = "book" in toks || "books" in toks
        val rawMovie = "电影" in simp || "movie" in toks || "movies" in toks || "film" in toks || "films" in toks
        val rawSeries = "剧集" in simp || "tv" in toks || "television" in toks || "series" in toks

        // 阶段 26 最终对齐：来源类别 RAW / 合集优先于 anime / TV / movie。
        // 组合类别 "Anime / Raw" → RAW、"Anime / Batch" → 合集；普通 "Anime" 仍为动画。
        return when {
            rawRaw -> "RAW"
            rawBatch -> "合集"
            rawAnime -> "动画"
            rawMusic -> "音乐"
            rawJdrama -> "日剧"
            rawTokusatsu -> "特摄"
            rawGame -> "游戏"
            rawManga -> "漫画"
            rawBooks -> if (hasMangaTitleCue(title)) "漫画" else "其他"
            // Knaben 的 "Movies / HD"、"TV / HD" 等：标题带强动画特征（含发布组）时归动画，否则电影/剧集。
            // 阶段 34 统一策略：特摄覆盖只用于 TV/Series 类别（rawSeries）及标题回退；
            // 明确电影类别（Knaben Movies、TPB 201/202/207、YTS 非动画等）→ 强动画特征保持动画，否则电影。
            // rawRaw/rawBatch/rawAnime/rawMusic/rawJdrama/rawGame/rawManga/rawBooks 的优先级不变。
            rawMovie -> if (isStrongAnimeTitle(title)) "动画" else "电影"
            // 阶段 33：TV / Series 类别标题命中特摄词表时特摄优先于强动画/剧集（阶段 34 保留）。
            rawSeries -> when {
                isTokusatsuTitle(title) -> "特摄"
                isStrongAnimeTitle(title) -> "动画"
                else -> "剧集"
            }
            else -> guessTypeFromTitle(title)
        }
    }

    /**
     * The Pirate Bay 数字类别（apibay `category`）→ 统一内容类型：
     *  - 1xx 音频 → 音乐；4xx 游戏 → 游戏；602 Comics → 漫画（与插件/桌面一致）；
     *  - 201/202/207（Movies / HD Movies 等）→ 电影；
     *  - 205/208（TV shows / HD TV shows）→ 标题命中特摄词表时 特摄，否则 剧集（阶段 33）；
     *  - 其余 2xx（尤其 212，真实 apibay 剧集 "The Last of Us S02E03…"、"Dune.Prophecy.2024.S01…"）→ 高置信标题回退；
     *  - 3xx 应用 / 5xx / 6xx 其余 / 非数字类别 → 高置信标题回退（非数字含 tv/series → 剧集，movie/film → 电影）。
     */
    fun tpbTypeFromCategory(rawCat: String, title: String): String {
        val c = rawCat.trim()
        val n = c.toIntOrNull()
        if (n != null) {
            return when {
                n in 100..199 -> "音乐"
                n == 201 || n == 202 || n == 207 -> "电影"
                n == 205 || n == 208 -> if (isTokusatsuTitle(title)) "特摄" else "剧集"
                n in 200..299 -> guessTypeFromTitle(title)
                n in 400..499 -> "游戏"
                n == 602 -> "漫画"
                else -> guessTypeFromTitle(title)
            }
        }
        val low = c.lowercase(Locale.ROOT)
        val toks = low.split(RE_TYPE_TOKEN_SPLIT).filter { it.isNotEmpty() }.toSet()
        return when {
            "tv" in toks || "series" in toks || "television" in toks -> "剧集"
            "movie" in toks || "movies" in toks || "film" in toks || "films" in toks -> "电影"
            else -> guessTypeFromTitle(title)
        }
    }

    /**
     * 阶段 33：Nyaa RSS `nyaa:categoryId` → 统一内容类型（与插件 mapNyaaCategory / 桌面 _nyaa_type 对齐）。
     *  - 1_4 → RAW；1_* → 动画；2_* → 音乐；3_* → 漫画；6_2 → 游戏（均不变）；
     *  - 4_* 为 Live Action：标题命中统一特摄词表 → 特摄（真实 Nyaa 4_4 `[DBD-Raws][奥美迦奥特曼/Ultraman Omega]...`
     *    归特摄），否则 → 日剧；
     *  - 其它类别沿用 [normalizeCategory]（raw 为空时回退标题）。
     */
    fun nyaaTypeFromCategory(catId: String, catName: String, title: String): String {
        val c = catId.trim()
        return when {
            c == "1_4" -> "RAW"
            c.startsWith("1_") -> "动画"
            c.startsWith("2_") -> "音乐"
            c.startsWith("3_") -> "漫画"
            c.startsWith("4_") -> if (isTokusatsuTitle(title)) "特摄" else "日剧"
            c == "6_2" -> "游戏"
            else -> normalizeCategory(catName, title)
        }
    }

    /**
     * 阶段 22：SolidTorrents 数字 category → 通用格式（BtItem.format）。
     *
     * 真实 API（2026-12-27 `category=all&sort=seeders` 核对）：
     * 1=General/Other、2=Movies、3=TV、4=Anime、5=Software、6=Games、
     * 7=Music、9=Books/Documents、10=Adult/XXX；8 未确认。
     * 统一映射（与插件/桌面一致）：2/3/4→Video；5/6→Application；7→Audio；9→Document；
     * 1/8/10/未知/null→null —— 不把 General/Adult 硬标成 Image/Archive/Audio。
     */
    fun solidFormatFromCategory(cat: Int?): String? = when (cat) {
        2, 3, 4 -> "Video"
        5, 6 -> "Application"
        7 -> "Audio"
        9 -> "Document"
        else -> null
    }

    /**
     * 阶段 22/23：SolidTorrents 数字 category → 统一内容类型。
     *  - 4 → 动画；7 → 音乐；6 → 游戏；
     *  - 2 → 强动画标题判动画，否则电影；3 → 强动画标题判动画，否则剧集；
     *  - 5（Software/Apps）→ 固定「其他」，不调用标题启发式：Windows 11 ISO / PC Game 等软件标题
     *    不得被误分到电影 / 游戏（format 仍由 solidFormatFromCategory 映射为 Application）；
     *  - 1/8/9/10/未知/null → 高置信标题回退（成人 10 不强制归应用）。
     *    1（General）中的 Ubuntu ISO 也因 `.iso` 不是视频证据而归「其他」；
     *    仅当年份 + 画质/片源规格等视频证据齐全时才判电影（如 Some.Movie.2024.1080p.BluRay.ISO）。
     */
    fun solidTypeFromCategory(cat: Int?, title: String): String = when (cat) {
        4 -> "动画"
        7 -> "音乐"
        6 -> "游戏"
        5 -> "其他"
        2 -> if (isStrongAnimeTitle(title)) "动画" else "电影"
        3 -> if (isStrongAnimeTitle(title)) "动画" else "剧集"
        else -> guessTypeFromTitle(title)
    }

    /** YTS：genres 含 animation/anime → 动画，否则 电影（不再落其他）。 */
    fun ytsTypeFromGenres(genres: Iterable<String>): String {
        val joined = genres.joinToString(" ").lowercase(Locale.ROOT)
        return if ("animation" in joined || "anime" in joined) "动画" else "电影"
    }

    /**
     * 纯动画来源（萌番组 / 蜜柑计划 / AnimeTosho）没有可依赖的类别时的统一策略（与插件 animeSourceType 一致）：
     * 先按高置信标题规则分类；若得到通用视频兜底类型（电影 / 剧集 / 其他）则回退为「动画」，
     * 但明确题材类型（音乐 / 漫画 / 合集 / RAW / 特摄 / 游戏 / 日剧…）必须原样保留。
     * 例：OST Album FLAC → 音乐；S01 Complete / 全集 → 合集；Show RAW 1080p → RAW；
     *     普通 S01E01 → 动画；动画电影 / 普通影片 / 无法识别标题 → 动画。
     */
    fun animeSourceType(title: String): String {
        val guessed = guessTypeFromTitle(title)
        return if (guessed == "电影" || guessed == "剧集" || guessed == "其他") "动画" else guessed
    }

    /**
     * 阶段 33：Anime Garden 上游 `type` → 统一类型（与插件 `r.type || '其他'` / 桌面 `r.get('type') or '其他'` 对齐）。
     * 上游非空类型原样采用（trim 后；包括「其他」，不得再落标题回退成「电影」）；
     * 仅空白/缺失时才回退 [guessTypeFromTitle]（空标题最终兜底「其他」）。
     */
    fun animeGardenType(upstreamType: String?, title: String): String {
        val raw = upstreamType?.trim().orEmpty()
        if (raw.isNotEmpty()) return raw
        return guessTypeFromTitle(title).ifBlank { "其他" }
    }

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
        // 阶段 33：补齐特摄词表涉及的繁体字，避免「超級戰隊」被部分简化成「超級战隊」后无法命中词表。
        '級' to '级', '隊' to '队', '奧' to '奥',
    )
    private val SEARCH_SEP_REGEX = Regex("[._\\-\\[\\]()（）【】《》·:]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val NON_COMPACT_REGEX = Regex("[^a-z0-9\\u4e00-\\u9fff\\u3400-\\u4dbf\\u3040-\\u30ff]")
    private val BROAD_STOPWORDS: Set<String> = setOf(
        "1080p", "720p", "2160p", "4k",
        "x264", "x265", "hevc", "h264", "h265",
        "aac", "mp4", "mkv", "bdrip", "webrip", "webdl",
    )

    private fun normalizedLiteral(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    fun normalizeForSearch(text: String): String {
        if (text.isBlank()) return ""
        val nfkc = normalizedLiteral(text)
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

    fun isPreciseMatch(title: String, query: String): Boolean =
        prepareTitleFilter(query, MatchMode.PRECISE)?.invoke(title) ?: true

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

    private class SearchTerm(val text: String, broad: Boolean) {
        val compact = when {
            broad -> compactText(text)
            text.length >= 2 && !NON_COMPACT_REGEX.containsMatchIn(text) -> text
            else -> ""
        }
        val grams = if (broad && text.length >= 3 && text.any { isCjkChar(it) }) text.windowed(2) else emptyList()

        fun matches(title: String, compactTitle: String): Boolean =
            title.contains(text) || (compact.length >= 2 && compactTitle.contains(compact)) ||
                grams.any { title.contains(it) }
    }

    // 列表只判断是否命中。广泛匹配中附加词不能独立得分，任一核心词或中文二元组命中即可。
    internal fun prepareTitleFilter(query: String, mode: MatchMode): ((String) -> Boolean)? {
        val tokens = tokenizeQuery(query)
        val broad = mode == MatchMode.BROAD
        if (tokens.isEmpty()) {
            if (broad || query.isBlank()) return null
            val literal = normalizedLiteral(query).trim()
            return { title -> normalizedLiteral(title).contains(literal) }
        }
        val core = if (broad) tokens.filterNot { it in BROAD_STOPWORDS }.ifEmpty { tokens } else tokens
        val terms = core.map { SearchTerm(it, broad) }
        return { title ->
            val normalized = normalizeForSearch(title)
            // 精准模式仅跨规范化分隔符连接，不允许把 A+B、A/B 等标题误判为 AB。
            val compact = if (broad) compactText(normalized) else normalized.replace(" ", "")
            if (broad) terms.any { it.matches(normalized, compact) }
            else terms.all { it.matches(normalized, compact) }
        }
    }

    fun normalizeInfoHash(raw: String?): String? {
        val input = raw?.trim() ?: return null
        val cleaned = if (input.startsWith("urn:btih:", ignoreCase = true)) input.substring(9).trim() else input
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

    const val IDENTITY_CONFLICT = "资源标识冲突"

    internal data class ResourceIdentity(
        val hash: String? = null,
        val v2: String? = null,
        val magnet: String? = null,
        val conflict: Boolean = false,
    ) {
        val hybrid: Boolean get() = hash != null && v2 != null

        // 源内去重必须保留相同 v1、不同 v2 的配对，待聚合时对照全部来源。
        fun admit(seen: MutableSet<String>): Boolean =
            conflict || (magnet != null && seen.add("$hash:$v2"))
    }

    private class Topics {
        var hash: String? = null
        var v2: String? = null
        var malformed = false
        var conflict = false
    }

    private fun decodeField(raw: String): String? = try {
        if ('%' in raw || '+' in raw) URLDecoder.decode(raw, "UTF-8") else raw
    } catch (_: IllegalArgumentException) {
        null
    }

    /** 先拆参数，再逐个解码一次。不能把 dn、tr 中嵌入的 &xt= 当作独立声明，也不能只看首个 xt。 */
    private fun topics(raw: String): Topics {
        val result = Topics()
        val query = raw.substringAfter('?', "").substringBefore('#')
        for (part in query.splitToSequence('&')) {
            val key = decodeField(part.substringBefore('='))
            if (key == null) {
                result.malformed = true
                continue
            }
            val name = key.trim().removePrefix("amp;")
            if (!name.equals("xt", ignoreCase = true)) continue
            val value = decodeField(part.substringAfter('=', ""))
            if (value == null) {
                result.malformed = true
                continue
            }
            val topic = value.trim()
            if (name != key || topic != value) result.malformed = true
            when {
                topic.startsWith("urn:btih:", ignoreCase = true) -> {
                    val tail = topic.substring(9)
                    val hash = if (tail.length == 40 || tail.length == 32) normalizeInfoHash(tail) else null
                    when {
                        hash == null -> result.malformed = true
                        result.hash != null && result.hash != hash -> result.conflict = true
                        else -> result.hash = hash
                    }
                }
                topic.startsWith("urn:btmh:", ignoreCase = true) -> {
                    val v2 = topic.substring(9).lowercase(Locale.ROOT)
                    when {
                        !V2_TOPIC.matches(v2) || v2.drop(4).all { it == '0' } -> result.malformed = true
                        result.v2 != null && result.v2 != v2 -> result.conflict = true
                        else -> result.v2 = v2
                    }
                }
                else -> result.malformed = true
            }
            if (result.conflict) break
        }
        return result
    }

    /** 也供 DMHY 的 HTTP enclosure 读取 xt。是否允许执行链接由 resolveIdentity 另外判定。 */
    fun infoHashOf(magnet: String?): String? {
        if (magnet.isNullOrBlank()) return null
        val parsed = topics(magnet)
        return parsed.hash.takeUnless { parsed.conflict }
    }

    internal fun resolveIdentity(declared: String?, link: String?, title: String = ""): ResourceIdentity {
        val stated = normalizeInfoHash(declared)
        // 部分来源把展示名中的 tab 原样放在 dn 内。编码该字符，避免破坏其余合法的 tracker。
        val raw = link?.trim().orEmpty().replace("\t", "%09")
        val parsed = if (raw.startsWith("magnet:?", ignoreCase = true)) topics(raw) else Topics()
        if (parsed.conflict || (stated != null && (
                (parsed.hash != null && stated != parsed.hash) || (parsed.hash == null && parsed.v2 != null)
            ))) return ResourceIdentity(conflict = true)
        val hash = stated ?: parsed.hash
        val v2 = parsed.v2
        val preserve = (parsed.hash != null || v2 != null) && !parsed.malformed &&
            raw.none { it.isISOControl() || it == '\u2028' || it == '\u2029' || it == '#' }
        val magnet = when {
            preserve -> raw
            hash != null -> magnetOf(hash, title) + if (v2 == null) "" else "&xt=urn:btmh:$v2"
            v2 != null -> "magnet:?xt=urn:btmh:$v2"
            else -> null
        }
        return ResourceIdentity(hash, v2, magnet)
    }

    /** 双向核对所有混合记录，先收集冲突再隔离，两边都不按到达顺序选赢家。单独的 v1/v2 不受牵连。 */
    internal fun conflictingHybrids(items: Iterable<BtItem>): Set<BtItem> {
        val hybrids = items.filter { it.identity.hybrid }
        if (hybrids.size < 2) return emptySet()
        val byV1 = HashMap<String, BtItem>()
        val byV2 = HashMap<String, BtItem>()
        val conflicts = HashSet<BtItem>()
        for (item in hybrids) {
            val v1 = checkNotNull(item.identity.hash)
            val v2 = checkNotNull(item.identity.v2)
            val firstV1 = byV1.getOrPut(v1) { item }
            val firstV2 = byV2.getOrPut(v2) { item }
            if (firstV1.identity.v2 != v2) {
                conflicts.add(firstV1)
                conflicts.add(item)
            }
            if (firstV2.identity.hash != v1) {
                conflicts.add(firstV2)
                conflicts.add(item)
            }
        }
        // 相同配对可能来自多个站点，包括在第一次冲突之前已经到达的重复记录。
        if (conflicts.isEmpty()) return emptySet()
        val badPairs = conflicts.mapTo(HashSet()) { it.identity.hash to it.identity.v2 }
        return hybrids.filterTo(HashSet()) { (it.identity.hash to it.identity.v2) in badPairs }
    }

    internal fun isolateHybrids(items: List<BtItem>, conflicts: Set<BtItem> = conflictingHybrids(items)): List<BtItem> =
        if (conflicts.isEmpty()) items else items.map { if (it in conflicts) it.checked(forceConflict = true) else it }

    /** 外部收藏或迟到的来源改变对应关系时，只隔离当前呈现的副本。保留原始池供后续重新校验。 */
    internal fun againstFavorites(items: List<BtItem>, favorites: List<BtItem>): List<BtItem> {
        if (favorites.isEmpty() || items.none { it.identity.hybrid }) return items
        val conflicts = conflictingHybrids((items.asSequence() + favorites.asSequence()).asIterable())
        return isolateHybrids(items, conflicts)
    }

    /** 详情可能在同一资源合并前打开，不能依赖主行来源或 id 判定原来的一对主题仍可信。 */
    internal fun detailProjection(opened: BtItem, visible: List<BtItem>): BtItem {
        val identity = opened.identity
        val unavailable = identity.hybrid && visible.none {
            it.identity.hash == identity.hash && it.identity.v2 == identity.v2
        }
        return opened.checked(forceConflict = unavailable)
    }

    /** 同时返回真实参与复制的行，禁止给冲突行或缺链接行打已取用标记。 */
    internal fun copyableMagnets(items: List<BtItem>, appendTrackers: Boolean): List<Pair<BtItem, String>> =
        isolateHybrids(items).mapNotNull { item ->
            item.identity.magnet?.let { link -> enrichMagnet(link, appendTrackers)?.let { item to it } }
        }

    /**
     * 阶段 35：标题规范化（三端统一）——去除首尾空白并把连续 Unicode 空白折叠为单个 ASCII 空格。
     * 使用显式 Unicode White_Space 字符类（与 [SIZE_SPACE_REGEX] 相同的 Android 兼容写法，
     * 不用 UNICODE_CHARACTER_CLASS / (?U) 等 Android 不支持的 regex flag）。
     * 例："[ANi] A /  葬送的芙莉莲 - 38" → "[ANi] A / 葬送的芙莉莲 - 38"；NBSP/U+3000/tab/换行同样折叠。
     * 所有来源标题在 BtRepository.searchSource 统一出口经此规范化（精准匹配过滤之前）。
     */
    fun normalizeTitle(raw: String): String = SIZE_SPACE_REGEX.replace(raw, " ").trim()

    fun magnetOf(infoHash: String?, name: String? = null): String? {
        val hash = normalizeInfoHash(infoHash) ?: return null
        val base = "magnet:?xt=urn:btih:$hash"
        // 阶段 35：本地生成的 dn 统一使用规范化标题；上游原始完整 magnet 不经过此函数、原样保留。
        val normalizedName = normalizeTitle(name.orEmpty())
        if (normalizedName.isEmpty()) return base
        val encoded = URLEncoder.encode(normalizedName, "UTF-8").replace("+", "%20")
        return "$base&dn=$encoded"
    }

    /**
     * 阶段 33：与 JavaScript `encodeURIComponent` 等价的 UTF-8 百分号编码（供 BangumiMoe 路径段等使用）。
     * 空格 → `%20`（不是 `+`）；保留 `A-Z a-z 0-9 - _ . ! ~ * ' ( )` 不转义。
     * java.net.URLEncoder 会额外转义 `~ ! ' ( )` 并保留 `*`，因此这里把 `%7E/%21/%27/%28/%29` 还原为字面字符。
     */
    fun encodeUriComponent(raw: String): String {
        val encoded = URLEncoder.encode(raw, "UTF-8")
        val out = StringBuilder(encoded.length)
        var i = 0
        while (i < encoded.length) {
            val ch = encoded[i]
            when {
                ch == '+' -> {
                    out.append("%20")
                    i += 1
                }
                ch == '%' && i + 2 < encoded.length -> {
                    val hex = encoded.substring(i + 1, i + 3).uppercase(Locale.ROOT)
                    val literal = when (hex) {
                        "7E" -> "~"
                        "21" -> "!"
                        "27" -> "'"
                        "28" -> "("
                        "29" -> ")"
                        else -> null
                    }
                    if (literal != null) {
                        out.append(literal)
                        i += 3
                    } else {
                        out.append(encoded, i, i + 3)
                        i += 3
                    }
                }
                else -> {
                    out.append(ch)
                    i += 1
                }
            }
        }
        return out.toString()
    }

    /**
     * 阶段 33：BangumiMoe `.torrent` 下载地址（与插件 `parseBangumiMoeJson` 同一规则）：
     * `https://bangumi.moe/download/torrent/<encodeURIComponent(_id)>/<encodeURIComponent(title)>.torrent`。
     * `_id` 缺失/空白 → null；标题按传入值编码（不额外 trim，保持 Android 条目 title 语义）。
     */
    fun bangumiMoeTorrentUrl(id: String?, title: String): String? {
        val rawId = id?.takeIf { it.isNotBlank() } ?: return null
        return "https://bangumi.moe/download/torrent/${encodeUriComponent(rawId)}/${encodeUriComponent(title)}.torrent"
    }

    fun enrichMagnet(magnet: String?, appendTrackers: Boolean): String? {
        val trimmed = resolveIdentity(null, magnet).magnet ?: return null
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
        // 先把 Unicode 空白（NBSP / 窄空格等）归一为 ASCII 空格，保留逗号交给下面的统一逗号规则。
        val cleaned = text.replace(SIZE_SPACE_REGEX, " ").trim()
        val match = SIZE_REGEX.matchEntire(cleaned) ?: return null
        val token = match.groupValues[1]
        val numText = if (SIZE_DECIMAL_COMMA_REGEX.matches(token)) {
            token.replace(',', '.')
        } else {
            token.replace(",", "")
        }
        val num = numText.toDoubleOrNull() ?: return null
        if (num < 0.0 || !num.isFinite()) return null
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        val multiplier = when (unit) {
            "pib", "pb" -> 1024.0 * 1024.0 * 1024.0 * 1024.0 * 1024.0
            "tib", "tb" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "gib", "gb" -> 1024.0 * 1024.0 * 1024.0
            "mib", "mb" -> 1024.0 * 1024.0
            "kib", "kb" -> 1024.0
            "b", "" -> 1.0
            else -> return null
        }
        val bytes = num * multiplier
        // 非负 / 有限，并拒绝超出 Long 精确表示范围的溢出值（roundToLong 会钳制到 Long.MAX_VALUE）。
        if (!bytes.isFinite() || bytes < 0.0 || bytes >= Long.MAX_VALUE.toDouble()) return null
        return bytes.roundToLong()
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

    /**
     * 阶段 35：YTS 上传时间（时区修正）。
     * YTS 的 `date_uploaded` 是无时区本地串（语义 +02:00），旧实现先取它并被 parseIsoMs 当 UTC，
     * 导致固定快 2 小时。改为优先 `date_uploaded_unix`（> 0）→ `Instant.ofEpochSecond(...).toString()`
     * （ISO-8601 UTC）；仅 unix 缺失/非法（null、<= 0、溢出）时回退原始 `date_uploaded`。
     */
    fun ytsPublishedAt(unixSeconds: Long?, dateUploaded: String?): String? {
        if (unixSeconds != null && unixSeconds > 0L) {
            runCatching { return Instant.ofEpochSecond(unixSeconds).toString() }
        }
        return dateUploaded
    }

    /**
     * 阶段 35：Anime Garden 发布者——`fansub.name.trim()` 非空优先，否则 `publisher.name.trim()`，否则空串。
     * 真实 Frieren 样本（id 2468338）：fansub.name="喵萌奶茶屋"、publisher.name="nekomoekisaten" → "喵萌奶茶屋"。
     */
    fun animeGardenPublisher(fansubName: String?, publisherName: String?): String {
        val fansub = fansubName?.trim().orEmpty()
        if (fansub.isNotEmpty()) return fansub
        return publisherName?.trim().orEmpty()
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

    private val HTML_ENTITY_RE = Regex("&(amp|lt|gt|quot|apos|nbsp|#x[0-9a-fA-F]+|#[0-9]+);")

    /**
     * 阶段 26：单遍 HTML/XML 实体解码（不依赖 Android Html），供 BtRepository 与 KnabenParser 共用。
     * 支持 amp/lt/gt/quot/apos/nbsp 与十进制/十六进制数字实体（0..0xFFFF）。
     * 单遍扫描保证 `&amp;lt;` → `&lt;`（只解一层，不二次解码），普通 `&` 原样保留。
     * Knaben 标题只调用一次：先解码，再用于 title / type / magnet 的 dn 兜底。
     */
    fun decodeHtmlEntities(text: String): String = HTML_ENTITY_RE.replace(text) { m ->
        when (val body = m.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            "nbsp" -> " "
            else -> {
                val cp = if (body.startsWith("#x")) {
                    body.substring(2).toIntOrNull(16)
                } else {
                    body.substring(1).toIntOrNull()
                }
                if (cp != null && cp in 0..0xFFFF) cp.toChar().toString() else m.value
            }
        }
    }

    fun mergeAndDedupe(list: List<BtItem>): List<BtItem> {
        if (list.isEmpty()) return emptyList()

        val result = ArrayList<BtItem>(list.size)
        val hashIndex = LinkedHashMap<String, Int>()

        for (rawItem0 in isolateHybrids(list)) {
            // 合并前统一清洗：即便上游解析遗漏或缓存中残留异常值，也保证进入排序/筛选的只有合法值或 null。
            val rawItem = rawItem0.copy(
                seeders = sanitizePeers(rawItem0.seeders),
                leechers = sanitizePeers(rawItem0.leechers),
            )
            val normalizedItem = rawItem.checked()
            val normHash = normalizedItem.identity.hash
            if (normHash == null && normalizedItem.identity.v2 == null) {
                result.add(normalizedItem)
                continue
            }

            val key = normalizedItem.canonicalKey()
            val existingIdx = hashIndex[key]
            if (existingIdx == null) {
                val initSources = normalizedItem.sources.ifEmpty { listOf(normalizedItem.source) }.distinct()
                val initProviders = normalizedItem.providers.ifEmpty {
                    listOfNotNull(normalizedItem.provider.takeIf { it.isNotBlank() })
                }.distinct()
                hashIndex[key] = result.size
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

    private fun mergeTwo(a: BtItem, b: BtItem, hash: String?): BtItem {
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

        val mergedMagnet = when {
            a.identity.v2 != null && b.identity.v2 == null -> a.magnet
            b.identity.v2 != null && a.identity.v2 == null -> b.magnet
            else -> pickBetterMagnet(a.magnet, b.magnet) ?: magnetOf(hash, primary.title)
        }
        val mergedTorrent = primary.torrent?.takeIf { it.isNotBlank() }
            ?: secondary.torrent?.takeIf { it.isNotBlank() }
        val mergedHref = primary.href?.takeIf { it.isNotBlank() }
            ?: secondary.href?.takeIf { it.isNotBlank() }
        val mergedPublisher = primary.publisher.ifBlank { secondary.publisher }
        val mergedTitle = primary.title.ifBlank { secondary.title }
        val mergedType = mergeCategoryType(primary, secondary, mergedTitle)
        val mergedFormat = primary.format?.takeIf { it.isNotBlank() }
            ?: secondary.format?.takeIf { it.isNotBlank() }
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

    /**
     * 合并去重时的类型策略：**来源明确类型 > 标题回退**。
     *
     * BtItem 不持久化「类型来自来源还是标题」标记，这里用纯函数反推：
     *  - 若某条目的 type 与「仅按该标题做高置信回退」的结果不同，说明该 type 来自来源类别
     *    （如 Nyaa 4_* → 日剧、YTS Animation → 动画、EZTV → 剧集），视为「来源明确类型」；
     *  - 来源明确类型优先于任何标题回退类型（即使回退类型来自更高优先级的源）；
     *  - 两者都是来源明确类型时沿用原行为：按 SOURCE_PRIORITY 选出的 primary 优先；
     *  - 都没有来源明确类型时：primary 的非「其他」type > secondary 的非「其他」type > 合并标题回退 > 其他。
     * 旧行为「primary 非其他优先」在两边同为标题回退时保持不变。
     */
    private fun isSourceCategoryType(item: BtItem): Boolean =
        item.type.isNotBlank() && item.type != "其他" && item.type != guessTypeFromTitle(item.title)

    private fun mergeCategoryType(primary: BtItem, secondary: BtItem, mergedTitle: String): String {
        if (isSourceCategoryType(primary)) return primary.type
        if (isSourceCategoryType(secondary)) return secondary.type
        if (primary.type.isNotBlank() && primary.type != "其他") return primary.type
        if (secondary.type.isNotBlank() && secondary.type != "其他") return secondary.type
        return guessTypeFromTitle(mergedTitle).ifBlank { "其他" }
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

    /**
     * 阶段 35：fileType 判定（三端 canonical 规范，顺序/集合不可变）。
     *
     * 1) format 优先：fmt = trim(lowercase(format))，按
     *    video → image → audio → archive → doc → app 顺序做普通子串匹配，命中即返回（不得继续用标题/type 覆盖）；
     * 2) 高优先级视频：标题末尾未命中 NON_VIDEO_EXT（含 .iso），且
     *    末尾强视频后缀 / 强视频关键词 / VIDEO_CATS（含 合集）任一命中 → video；
     * 3) image → audio → doc → archive → app → video 回退（type/末尾后缀/回退关键词）→ FileType.ALL（未知）。
     *
     * 扩展名只认标题末尾真实后缀（`\.(ext)\s*$`）：`.AAC-AnimesForAll`、`.x265-Group` 不是扩展名证据；
     * `aac`/`opus` 仅在末尾真实后缀时归 audio；`.iso` 只阻止第 2 步直接判视频，媒体 type/关键词仍可在
     * 回退步判 video（如 `Dune 2024 2160p.iso` + type=电影 → video；`Ubuntu 24.04.iso` → app 的 ubuntu 命中）。
     * 保留 FileType 枚举与返回语义：未知返回 [FileType.ALL]。
     */
    fun detectFileType(item: BtItem): FileType {
        val fmt = item.format.orEmpty().trim().lowercase(Locale.ROOT)
        val cat = item.type.trim().lowercase(Locale.ROOT)
        val title = normalizeTitle(item.title).lowercase(Locale.ROOT)

        // 1) format 优先（普通子串、固定顺序）
        if (fmt.isNotEmpty()) {
            when {
                "video" in fmt || "movie" in fmt || "film" in fmt || "tv" in fmt || "anime" in fmt ->
                    return FileType.VIDEO
                "image" in fmt || "picture" in fmt || "photo" in fmt || "pic" in fmt ->
                    return FileType.IMAGE
                "audio" in fmt || "music" in fmt || "sound" in fmt ->
                    return FileType.AUDIO
                "archive" in fmt || "compress" in fmt ->
                    return FileType.ARCHIVE
                "document" in fmt || "doc" in fmt || "book" in fmt || "ebook" in fmt ||
                    "pdf" in fmt || "text" in fmt -> return FileType.DOC
                "application" in fmt || "app" in fmt || "software" in fmt ||
                    "game" in fmt || "program" in fmt -> return FileType.APP
            }
        }

        // 2) 高优先级视频：末尾真实非视频后缀（含 iso）保护
        val nonVideoExt = RE_FT_NON_VIDEO_END.containsMatchIn(title)
        if (!nonVideoExt && (
                RE_FT_VIDEO_STRONG_END.containsMatchIn(title) ||
                    RE_FT_VIDEO_STRONG_WORDS.containsMatchIn(title) ||
                    cat in FT_VIDEO_CATS
                )
        ) {
            return FileType.VIDEO
        }

        // 3) 其余类型（顺序不可变）
        return when {
            RE_FT_IMAGE_END.containsMatchIn(title) || RE_FT_IMAGE_WORDS.containsMatchIn(title) ->
                FileType.IMAGE
            cat == "音乐" || RE_FT_AUDIO_END.containsMatchIn(title) ||
                RE_FT_AUDIO_WORDS.containsMatchIn(title) -> FileType.AUDIO
            cat == "漫画" || RE_FT_DOC_END.containsMatchIn(title) ||
                RE_FT_DOC_WORDS.containsMatchIn(title) -> FileType.DOC
            RE_FT_ARCHIVE_END.containsMatchIn(title) || RE_FT_ARCHIVE_WORDS.containsMatchIn(title) ->
                FileType.ARCHIVE
            cat == "游戏" || RE_FT_APP_END.containsMatchIn(title) ||
                RE_FT_APP_WORDS.containsMatchIn(title) -> FileType.APP
            cat in FT_VIDEO_CATS || RE_FT_VIDEO_FALLBACK_END.containsMatchIn(title) ||
                RE_FT_VIDEO_FALLBACK_WORDS.containsMatchIn(title) -> FileType.VIDEO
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

        val tokens = filterText.trim().split(MULTI_SPACE_REGEX).filter { it.isNotEmpty() }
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
        val titleFilter = prepareTitleFilter(searchQuery, matchMode)
        val quickIds = quickFilters.map { it.lowercase(Locale.ROOT) }
        val restrictType = typeFilter.isNotBlank() && typeFilter != "全部"

        return list.filter { item ->
            if (restrictType && item.type != typeFilter) {
                return@filter false
            }

            if (titleFilter != null && !titleFilter(item.title)) {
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

            for (qf in quickIds) {
                val ok = when (qf) {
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
