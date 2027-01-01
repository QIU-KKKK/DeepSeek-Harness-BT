package com.qiukkkk.btsearch.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import com.qiukkkk.btsearch.data.HashAndFormat
import java.text.Normalizer
import java.util.Locale

data class SourceMeta(
    val id: String,
    val label: String,
    val defaultInAll: Boolean,
    val hasSeeders: Boolean,
    val colorHex: Long,
    val priority: Int,
    val desc: String,
)

val ALL_SOURCES: List<SourceMeta> = listOf(
    SourceMeta("animes", "动漫花园", true, false, 0xFF3B82F6, 6, "Anime Garden 聚合（动漫花园/蜜柑/萌番组/ANi）"),
    SourceMeta("nyaa", "Nyaa", true, true, 0xFF06B6D4, 4, "Nyaa RSS（动画/生肉/音乐，带做种数与 .torrent）"),
    SourceMeta("tpb", "海盗湾", true, true, 0xFFA855F7, 2, "The Pirate Bay JSON（欧美影视/游戏/软件）"),
    SourceMeta("clm", "磁力猫", true, false, 0xFFF97316, 3, "磁力猫 v3.0 中文综合索引（支持自定义镜像）"),
    SourceMeta("knaben", "Knaben", true, true, 0xFF6366F1, 3, "Knaben 国际多站聚合（高速带实时做种数）"),
    SourceMeta("acgnx", "末日动漫", true, false, 0xFFEC4899, 5, "末日动漫资源库 AcgnX（中文动漫 RSS）"),
    SourceMeta("torrents_csv", "TorrentsCSV", true, true, 0xFF0D9488, 2, "开源 DHT 索引（带做种数）"),
    SourceMeta("yts", "YTS电影", true, true, 0xFFE11D48, 2, "YTS 高清电影（720p/1080p/2160p）"),
    SourceMeta("dmhy", "动漫花园直连", true, false, 0xFF2563EB, 5, "DMHY 官方 RSS 直连备胎"),
    SourceMeta("eztv", "EZTV", true, true, 0xFF14B8A6, 1, "EZTV 最新美剧流（英文剧集）"),
    SourceMeta("bt4g", "BT4G", true, false, 0xFF0EA5E9, 3, "BT4G DHT 综合磁力（支持中英文与文件类型）"),
    SourceMeta("solidtorrents", "SolidTorrents", true, true, 0xFF7C3AED, 3, "SolidTorrents JSON（高速带做种数）"),
    SourceMeta("bangumi_moe", "萌番组", true, true, 0xFFF43F5E, 5, "萌番组官方 API（中文动漫直链磁力）"),
    SourceMeta("mikan", "蜜柑计划", true, false, 0xFFFB923C, 5, "蜜柑计划官方 RSS（中文新番与合集）"),
    SourceMeta("tokyotosho", "TokyoTosho", true, false, 0xFF0891B2, 4, "TokyoTosho RSS（动漫/生肉/图包/音乐）"),
    SourceMeta("limetorrents", "LimeTorrents", true, true, 0xFF65A30D, 2, "LimeTorrents RSS（国际综合，带做种数）"),
    SourceMeta("torrentdownloads", "TorrentDownloads", true, true, 0xFF475569, 2, "TorrentDownloads RSS（高速带 infoHash 与做种数）"),
    SourceMeta("bitsearch", "BitSearch", true, true, 0xFFEAB308, 3, "BitSearch DHT 综合磁力（JSON，带做种/大小/时间）"),
    SourceMeta("btgoogle", "BTGoogle", true, true, 0xFF4F46E5, 2, "BTGoogle 元搜索聚合（带磁力/做种/日期）"),
    SourceMeta("animetosho", "AnimeTosho", true, true, 0xFFDB2777, 4, "AnimeTosho 动漫索引（精确体积/做种/文件数）"),
    SourceMeta("rutor", "Rutor", true, true, 0xFFDC2626, 2, "Rutor 俄文综合磁力站（带做种/大小/日期）"),
)

val DEFAULT_ALL_SOURCE_IDS: Set<String> = ALL_SOURCES.filter { it.defaultInAll }.map { it.id }.toSet()
val ALL_SOURCE_IDS: Set<String> = ALL_SOURCES.map { it.id }.toSet()
const val DEFAULT_CLM_MIRRORS = "clm19.vip, clm17.vip, clm9.in"
val CATEGORY_TYPES = listOf("全部", "动画", "漫画", "音乐", "电影", "剧集", "日剧", "RAW", "合集", "特摄", "游戏")

@Serializable
data class BtItem(
    val id: String,
    val title: String,
    val source: String,
    val provider: String = "",
    val sources: List<String> = emptyList(),
    val providers: List<String> = emptyList(),
    val type: String = "其他",
    val size: Long? = null,
    val createdAt: String? = null,
    val magnet: String? = null,
    val torrent: String? = null,
    val href: String? = null,
    val publisher: String = "",
    val seeders: Int? = null,
    val leechers: Int? = null,
    val infoHash: String? = null,
    val fileCount: Int? = null,
    val format: String? = null,
    @Transient internal val isolated: Boolean = false,
) {
    // 旧收藏保持原件。只在使用时计算可信身份，派生信息不进入序列化或备份。
    internal val identity by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (isolated) HashAndFormat.ResourceIdentity(conflict = true)
        else HashAndFormat.resolveIdentity(infoHash, magnet, title)
    }

    fun canonicalKey(): String = when {
        identity.conflict -> "conflict:$source:$id"
        identity.hash != null -> "h:${identity.hash}"
        identity.v2 != null -> "v2:${identity.v2}"
        else -> {
            fun part(raw: String) = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            val from = part(source.ifBlank { "legacy" })
            val value = part(id.ifBlank { href?.takeIf { it.isNotBlank() } ?: title })
            "i:${from.length}:$from:${value.length}:$value"
        }
    }

    /** 执行和展示使用独立的干净副本。冲突项只能查看或移除，不泄漏任一候选链接。 */
    internal fun checked(forceConflict: Boolean = false): BtItem {
        if (identity.conflict || forceConflict) {
            return copy(infoHash = null, magnet = null, torrent = null, href = null, isolated = true)
        }
        fun web(value: String?) = value?.takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }
        val safeTorrent = web(torrent)
        val safeHref = web(href)
        if (infoHash == identity.hash && magnet == identity.magnet && torrent == safeTorrent && href == safeHref) return this
        return copy(infoHash = identity.hash, magnet = identity.magnet, torrent = safeTorrent, href = safeHref)
    }
}

enum class SourceLoadState { IDLE, LOADING, OK, ERROR, PARTIAL }

data class SourceSearchResult(
    val rows: List<BtItem>,
    val missingPages: List<Int> = emptyList(),
)

data class SourceStatus(
    val id: String,
    val label: String,
    val state: SourceLoadState = SourceLoadState.IDLE,
    val count: Int = 0,
    val latencyMs: Long? = null,
    val error: String = "",
) {
    val canRetry: Boolean get() = state == SourceLoadState.ERROR || state == SourceLoadState.PARTIAL
}

data class HealthResult(
    val id: String,
    val label: String,
    val ok: Boolean,
    val latencyMs: Long,
    val detail: String,
    val checkedAtMs: Long = System.currentTimeMillis(),
    val lastSuccessAtMs: Long? = if (ok) checkedAtMs else null,
)

enum class SortField(val label: String) {
    SEEDERS("做种数"),
    DATE("时间"),
    SIZE("大小"),
    NAME("名称"),
}

enum class SortOrder(val label: String) { DESC("降序"), ASC("升序") }

enum class MatchMode(val label: String) { BROAD("广泛"), PRECISE("精准") }

enum class FileType(val label: String) {
    ALL("全部"),
    VIDEO("视频"),
    IMAGE("图片"),
    AUDIO("音频"),
    ARCHIVE("压缩包"),
    DOC("文档"),
    APP("软件/游戏"),
}

enum class SizeRange(val label: String) {
    ALL("全部"),
    LT_1G("<1GB"),
    G1_TO_5G("1–5GB"),
    G5_TO_20G("5–20GB"),
    GT_20G(">20GB"),
}

enum class TimeRange(val label: String, val days: Int?) {
    ALL("全部", null),
    D1("24小时", 1),
    D7("7天内", 7),
    D30("30天内", 30),
    D365("1年内", 365),
}

/** 结果内筛选的稳定标识和展示顺序。保存摘要与编辑面板共用同一份定义。 */
internal val QUICK_FILTER_TAGS = listOf(
    "1080p" to "1080p",
    "4k" to "4K",
    "hevc" to "HEVC",
    "batch" to "合集",
    "seeded" to "有种",
    "hideDead" to "隐藏死种",
    "seed5" to "≥5种",
    "seed20" to "≥20种",
    "ungrabbed" to "未取用",
)

/** 仅保存本地结果筛选。字段必填，不能将损坏的条目解码成宽泛的默认筛选。 */
@Serializable
data class SavedFilter(
    val text: String,
    val quickFilters: Set<String>,
    val fileType: FileType,
    val sizeRange: SizeRange,
    val timeRange: TimeRange,
) {
    companion object {
        const val LIMIT = 8
        const val TEXT_LIMIT = 256
    }

    val summary: String get() = buildList {
        if (text.isNotBlank()) add("「$text」")
        QUICK_FILTER_TAGS.forEach { (id, label) -> if (id in quickFilters) add(label) }
        if (fileType != FileType.ALL) add(fileType.label)
        if (sizeRange != SizeRange.ALL) add(sizeRange.label)
        if (timeRange != TimeRange.ALL) add(timeRange.label)
    }.joinToString(" · ")

    fun matches(other: SavedFilter): Boolean =
        text.equals(other.text, ignoreCase = true) && quickFilters == other.quickFilters &&
            fileType == other.fileType && sizeRange == other.sizeRange && timeRange == other.timeRange

    /** 在界面和 DataStore 事务内都要检查，防止旧窗口覆盖新方案。 */
    fun saveDisabledReason(existing: List<SavedFilter>): String? = when {
        text.length > TEXT_LIMIT -> "结果内关键词最多 $TEXT_LIMIT 个字符"
        text != text.trim() || quickFilters.any { key -> QUICK_FILTER_TAGS.none { it.first == key } } ->
            "这组筛选含有无效条件"
        text.isBlank() && quickFilters.isEmpty() && fileType == FileType.ALL &&
            sizeRange == SizeRange.ALL && timeRange == TimeRange.ALL -> "请先设置结果内筛选条件"
        existing.any { matches(it) } -> "这组筛选已保存"
        existing.size >= LIMIT -> "最多保存 $LIMIT 组，请先移除一组"
        else -> null
    }
}

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色"),
    @Deprecated("已解耦为 DARK + pureBlack=true，仅保留用于旧版 DataStore 反序列化兼容")
    AMOLED("纯黑 AMOLED"),
}

enum class AccentPreset(val label: String, val primaryHex: Long) {
    GEMINI_BLUE("星海蓝", 0xFF3B82F6),
    NEBULA_PURPLE("星云紫", 0xFF8B5CF6),
    EMERALD("翡翠绿", 0xFF10B981),
    SUNSET_ORANGE("落日橙", 0xFFF97316),
    ROSE("樱桃粉", 0xFFEC4899),
    TEAL("青瓷绿", 0xFF14B8A6),
    AMBER("琥珀金", 0xFFF59E0B),
    SLATE("极简灰", 0xFF64748B),
    // 八个既有枚举名是旧版 DataStore 中的实际值，保留旧色并追加与漫画一致的主色。
    SEA_BLUE("海蓝", 0xFF1D4ED8),
    JADE_TEAL("青碧", 0xFF0F766E),
    FOREST_GREEN("森绿", 0xFF15803D),
    WARM_ORANGE("暖橙", 0xFFC2410C),
    ROSE_RED("玫红", 0xFFBE123C),
}

enum class CardDensity(val label: String) { COMFORTABLE("舒适卡片"), COMPACT("极客紧凑") }

enum class CornerStyle(val label: String, val cardDp: Int, val chipDp: Int) {
    SHARP("利落", 10, 8),
    STANDARD("标准", 18, 12),
    ROUNDED("圆润", 26, 20),
}

enum class IconMode(val label: String) {
    SYSTEM("随暗黑自动切换"),
    LIGHT("固定浅色白底"),
    DARK("固定暗黑星空"),
}

@Serializable
data class AppPrefs(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pureBlack: Boolean = false,
    val dynamicColor: Boolean = true,
    val accentPreset: AccentPreset = AccentPreset.GEMINI_BLUE,
    val customAccentHex: String = DEFAULT_CUSTOM_ACCENT,
    val useCustomAccent: Boolean = false,
    val savedThemeColors: List<String> = emptyList(),
    val cardDensity: CardDensity = CardDensity.COMFORTABLE,
    val fontScale: Float = 1.0f,
    val cornerStyle: CornerStyle = CornerStyle.STANDARD,
    val iconMode: IconMode = IconMode.SYSTEM,
    val enabledSources: Set<String> = DEFAULT_ALL_SOURCE_IDS,
    val sourcesDefaultsVersion: Int = 0,
    val clmMirrors: String = DEFAULT_CLM_MIRRORS,
    val proxyUrl: String = "",
    val appendTrackers: Boolean = true,
    val defaultSort: SortField = SortField.DATE,
    val defaultOrder: SortOrder = SortOrder.DESC,
    val defaultMatchMode: MatchMode = MatchMode.BROAD,
    /**
     * 收藏排序方式，取值与插件/桌面的 `bt-fav-sort` 一致：recent / title / size / seeders。
     * 用 String 而非枚举存储：旧版本 JSON 缺失该字段时使用默认值 "recent"；
     * 未来出现未知取值也不会让整个 AppPrefs 反序列化失败，UI 侧统一回退「最近收藏」。
     */
    val favSort: String = "recent",
    val liquidGlassBottomBar: Boolean = true,
    val glassFrostEnabled: Boolean = true,
    val glassFrostPercent: Int = 50,
    val panelGradientEnabled: Boolean = true,
    val searchGrid: Boolean = false,
    val searchGridColumns: Int = 2,
    val favoritesGrid: Boolean = false,
    val favoritesGridColumns: Int = 2,
    val autoHideBars: Boolean = false,
    val collapseFiltersByDefault: Boolean = false,
)

internal const val DEFAULT_CUSTOM_ACCENT = "#7C3AED"
internal const val MAX_THEME_COLORS = 24
private val rgbHex = Regex("#?[0-9a-fA-F]{6}")

internal fun normalizeThemeColor(value: String): String? =
    value.trim().takeIf(rgbHex::matches)?.let { "#" + it.removePrefix("#").uppercase() }

internal fun AppPrefs.withCustomAccent(value: String): AppPrefs {
    val color = normalizeThemeColor(value) ?: return this
    return copy(customAccentHex = color, useCustomAccent = true, dynamicColor = false)
}

internal fun AppPrefs.saveThemeColor(value: String): AppPrefs {
    val color = normalizeThemeColor(value) ?: return this
    if (savedThemeColors.size >= MAX_THEME_COLORS || color in savedThemeColors) return this
    return copy(savedThemeColors = listOf(color) + savedThemeColors)
}

internal fun AppPrefs.removeThemeColor(value: String): AppPrefs {
    val color = normalizeThemeColor(value) ?: return this
    return copy(savedThemeColors = savedThemeColors - color)
}

/** 布局属于页面。档位只保存用户选择，旋转、分屏和系统字号只改变当前能排下的列数。 */
internal enum class LayoutPage(val label: String) {
    SEARCH("搜索结果"),
    FAVORITES("收藏");

    fun usesGrid(prefs: AppPrefs): Boolean =
        if (this == SEARCH) prefs.searchGrid else prefs.favoritesGrid

    fun preferredColumns(prefs: AppPrefs): Int =
        normalizeColumns(if (this == SEARCH) prefs.searchGridColumns else prefs.favoritesGridColumns)

    fun setGrid(prefs: AppPrefs, enabled: Boolean): AppPrefs =
        if (this == SEARCH) prefs.copy(searchGrid = enabled) else prefs.copy(favoritesGrid = enabled)

    fun setColumns(prefs: AppPrefs, count: Int): AppPrefs =
        if (this == SEARCH) prefs.copy(searchGridColumns = normalizeColumns(count))
        else prefs.copy(favoritesGridColumns = normalizeColumns(count))

    fun visibleColumns(prefs: AppPrefs, widthDp: Float, fontScale: Float): Int {
        if (!usesGrid(prefs) || !widthDp.isFinite() || widthDp <= 0f) return 1
        // 三个 48dp 触控目标加边距。放大字体时给标题、体积和来源留出更多宽度。
        val scale = if (fontScale.isFinite()) fontScale.coerceIn(1f, 2f) else 2f
        val minWidth = 160f + 72f * (scale - 1f)
        val fit = ((widthDp - 2 * SIDE_DP + GAP_DP) / (minWidth + GAP_DP)).toInt()
        return fit.coerceIn(1, preferredColumns(prefs))
    }

    companion object {
        const val SIDE_DP = 12
        const val GAP_DP = 8
        val OPTIONS = 2..5
        fun normalizeColumns(count: Int): Int = if (count in OPTIONS) count else OPTIONS.first
    }
}

@Serializable
data class FavoritesBackup(
    val version: Int = 1,
    val exportedAt: String = "",
    val favorites: List<BtItem> = emptyList(),
)
