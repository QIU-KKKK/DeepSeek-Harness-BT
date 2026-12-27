package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.TimeRange
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 「导出当前筛选结果为 UTF-8 .txt」的纯 Kotlin 格式化器。
 *
 * 约束（与阶段 12 规格一致）：
 * - 不依赖 Android Context / 文件 I/O / 网络，可在 JVM 单测中直接验证；
 * - 只读：仅对传入的 [Request] 与 [BtItem] 列表做内存拼接，不读写收藏/已取用/历史/prefs；
 * - 输出顺序严格等于传入 [items] 的顺序（调用方传入已按当前筛选与排序得到的 visibleResults 全量）；
 * - 头部只写实际状态（空字段写「（无）」，不编造关键词或筛选条件）；
 * - 磁力：合法的原始 magnet 优先；否则在 infoHash 合法时用 magnetOf(infoHash, title) 生成；
 *   之后交给 enrich 回调（默认按 appendTrackers 走 HashAndFormat.enrichMagnet）；
 *   无合法磁力时输出 [NO_MAGNET] 占位，绝不输出假链接。
 */
object ResultsExport {

    /** SAF CreateDocument 使用的 MIME 类型。 */
    const val MIME_TYPE = "text/plain"

    /** 空结果提示（文本未生成 / 按钮兜底 / Snackbar 共用）。 */
    const val NO_RESULTS_NOTICE = "当前没有可导出的结果"

    /** 无可用磁力时的占位文案。 */
    const val NO_MAGNET = "（无可用磁力链接）"

    private const val NONE = "（无）"
    private const val NO_TITLE = "（无标题）"
    private const val UNKNOWN_FIELD = "-"
    private const val HEADER_SEPARATOR = "============================================================"

    private val TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    private val FILE_STAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)

    /**
     * 快捷筛选 id → 中文标签。顺序与结果页筛选面板（QUICK_FILTER_TAGS）一致；
     * 大小写不敏感匹配，未知 id 原样（折叠为单行后）列出，避免漏报筛选条件。
     */
    private val QUICK_FILTER_LABELS: List<Pair<String, String>> = listOf(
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

    /**
     * 导出的全部状态输入。默认值与 UiState 默认值一致，便于测试按需覆盖。
     */
    data class Request(
        /** 点击导出瞬间的本地时间戳（毫秒），同时决定头部时间与文件名。 */
        val exportedAtMillis: Long,
        /** 实际生效的搜索关键词（调用方传 activeQuery），可为空。 */
        val query: String = "",
        val matchMode: MatchMode = MatchMode.BROAD,
        /** 空集 = 全部源；非空为所选来源 id 集合。 */
        val selectedSources: Set<String> = emptySet(),
        val typeFilter: String = "全部",
        val fileType: FileType = FileType.ALL,
        /** 二次筛选词（含 filterText 与 filterTokens 合并后的表达式）。 */
        val filterText: String = "",
        val quickFilters: Set<String> = emptySet(),
        val sizeRange: SizeRange = SizeRange.ALL,
        val timeRange: TimeRange = TimeRange.ALL,
        val sortField: SortField = SortField.DATE,
        val sortOrder: SortOrder = SortOrder.DESC,
        /** 搜索仍在进行中（结果只是当前已加载部分）。 */
        val isSearching: Boolean = false,
        /** 当前「自动追加公共 Tracker」偏好，供默认 enrich 使用。 */
        val appendTrackers: Boolean = true,
        val zoneId: ZoneId = ZoneId.systemDefault(),
    )

    /** 点击瞬间生成的只读快照：文本 + 条数 + 建议文件名 + 时间戳。 */
    data class Snapshot(
        val text: String,
        val count: Int,
        val fileName: String,
        val exportedAtMillis: Long,
    )

    /** 头部导出时间：`YYYY-MM-DD HH:mm:ss`（指定时区，本地时区由调用方传入）。 */
    fun timestamp(exportedAtMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(exportedAtMillis).atZone(zoneId).format(TIMESTAMP_FORMATTER)

    /** SAF 建议文件名：`bt-results-YYYYMMDD-HHmm.txt`，月日时分补零，本地时间。 */
    fun fileName(exportedAtMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
        "bt-results-${Instant.ofEpochMilli(exportedAtMillis).atZone(zoneId).format(FILE_STAMP_FORMATTER)}.txt"

    /**
     * 点击瞬间调用：按传入条目（应已是当前筛选与排序后的全量 visibleResults）同步生成内存快照。
     * 纯函数；不修改传入列表，也不产生任何持久化或网络副作用。
     *
     * @param enrich 磁力补全回调；默认按 [Request.appendTrackers] 复用 HashAndFormat.enrichMagnet。
     */
    fun createSnapshot(
        request: Request,
        items: List<BtItem>,
        enrich: (String) -> String? = { magnet ->
            HashAndFormat.enrichMagnet(magnet, request.appendTrackers)
        },
    ): Snapshot = Snapshot(
        text = format(request, items, enrich),
        count = items.size,
        fileName = fileName(request.exportedAtMillis, request.zoneId),
        exportedAtMillis = request.exportedAtMillis,
    )

    /**
     * 生成完整导出文本（UTF-8 无 BOM 由写入方负责；本函数只返回 String）。
     * 大列表用单个 StringBuilder 顺序拼接，不做逐条 I/O。
     */
    fun format(
        request: Request,
        items: List<BtItem>,
        enrich: (String) -> String? = { magnet ->
            HashAndFormat.enrichMagnet(magnet, request.appendTrackers)
        },
    ): String {
        val zone = request.zoneId
        val sb = StringBuilder(512 + items.size * 320)
        sb.append("BT搜索结果导出\n")
        sb.append("导出时间：").append(timestamp(request.exportedAtMillis, zone)).append('\n')
        sb.append("结果条数：").append(items.size).append('\n')
        sb.append("关键词：").append(oneLine(request.query).ifBlank { NONE }).append('\n')
        sb.append("搜索模式：").append(request.matchMode.label).append('\n')
        sb.append("已选来源：").append(sourceSummary(request.selectedSources)).append('\n')
        sb.append("类型筛选：").append(oneLine(request.typeFilter).ifBlank { "全部" }).append('\n')
        sb.append("文件类型：").append(request.fileType.label).append('\n')
        sb.append("二次筛选词：").append(oneLine(request.filterText).ifBlank { NONE }).append('\n')
        sb.append("快捷筛选：").append(quickFilterSummary(request.quickFilters)).append('\n')
        sb.append("大小范围：").append(request.sizeRange.label).append('\n')
        sb.append("时间范围：").append(request.timeRange.label).append('\n')
        sb.append("排序：").append(request.sortField.label).append(" · ")
            .append(request.sortOrder.label).append('\n')
        sb.append("范围：").append(scopeNote(request.isSearching, items.size)).append('\n')
        sb.append(HEADER_SEPARATOR).append("\n\n")

        if (items.isEmpty()) {
            sb.append(NO_RESULTS_NOTICE).append('\n')
            return sb.toString()
        }

        items.forEachIndexed { index, item ->
            if (index > 0) sb.append('\n')
            appendItem(sb, index + 1, item, request.appendTrackers, enrich)
        }
        return sb.toString()
    }

    /**
     * 范围说明：搜索中必须如实写明只是「当前已加载」的部分结果；普通状态写明是
     * 「当前筛选与排序后的全部已加载结果」（包括视口外条目，不含未加载来源的未来结果）。
     */
    fun scopeNote(isSearching: Boolean, count: Int): String =
        if (isSearching) {
            "当前已加载的筛选结果，搜索仍在进行中（已加载 $count 条）"
        } else {
            "当前筛选与排序后的全部已加载结果（共 $count 条）"
        }

    /**
     * 标题/头部字段单行化：换行、制表符、C0/C1 控制字符以及任意空白连续段折叠为一个空格，
     * 并去掉首尾空白，保证一条记录不会被字段内的换行拆行。
     */
    fun oneLine(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        var pendingSpace = false
        for (ch in text) {
            val code = ch.code
            val separator = ch.isWhitespace() || code < 0x20 || code in 0x7F..0x9F ||
                ch == '\u2028' || ch == '\u2029'
            if (separator) {
                if (sb.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    sb.append(' ')
                    pendingSpace = false
                }
                sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    /**
     * 解析单条条目的最终磁力（不含 "磁力：" 前缀）：
     * 1) 原始 magnet 必须是 `magnet:?` 开头、含合法 btih 且不含控制字符，才视为合法并优先保留；
     * 2) 否则 infoHash 合法（40 hex / 32 base32）时用 HashAndFormat.magnetOf(infoHash, title) 生成；
     * 3) 仍无法得到时返回 null（调用方输出 NO_MAGNET）。
     * 4) 合法磁力再交给 enrich 补全；回调返回 null/空白时回退到未补全的合法磁力。
     */
    fun resolveMagnet(
        item: BtItem,
        appendTrackers: Boolean,
        enrich: (String) -> String? = { magnet -> HashAndFormat.enrichMagnet(magnet, appendTrackers) },
    ): String? {
        val raw = item.magnet?.trim().orEmpty()
        val rawLooksLikeMagnet = raw.startsWith("magnet:?", ignoreCase = true)
        val rawHasNoControl = raw.none { ch ->
            val code = ch.code
            code < 0x20 || code in 0x7F..0x9F
        }
        val rawValid = rawLooksLikeMagnet && rawHasNoControl && HashAndFormat.infoHashOf(raw) != null
        val base = if (rawValid) raw else HashAndFormat.magnetOf(item.infoHash, item.title) ?: return null
        return enrich(base)?.trim()?.takeIf { it.isNotBlank() } ?: base
    }

    private fun appendItem(
        sb: StringBuilder,
        number: Int,
        item: BtItem,
        appendTrackers: Boolean,
        enrich: (String) -> String?,
    ) {
        sb.append(number).append(". ").append(oneLine(item.title).ifBlank { NO_TITLE }).append('\n')
        sb.append("来源：").append(sourceLabel(item.source))
            .append(" · 类型：").append(oneLine(item.type).ifBlank { UNKNOWN_FIELD }).append('\n')
        val date = HashAndFormat.fmtDate(item.createdAt)
            .let { if (it.isBlank() || it == "—") UNKNOWN_FIELD else it }
        sb.append("大小：").append(sizeText(item.size))
            .append(" · 做种：").append(peerText(item.seeders))
            .append(" · 下载：").append(peerText(item.leechers))
            .append(" · 日期：").append(date).append('\n')
        val magnet = resolveMagnet(item, appendTrackers, enrich) ?: NO_MAGNET
        sb.append("磁力：").append(magnet).append('\n')
    }

    private fun sizeText(size: Long?): String =
        if (size == null || size < 0L) UNKNOWN_FIELD else HashAndFormat.fmtSize(size)

    /** 做种/下载统一走现有 sanitizePeers：0 保留，负数/超上限（异常）视为未知输出 "-"。 */
    private fun peerText(value: Int?): String =
        HashAndFormat.sanitizePeers(value)?.toString() ?: UNKNOWN_FIELD

    private fun sourceLabel(raw: String): String {
        val id = raw.trim()
        if (id.isEmpty()) return UNKNOWN_FIELD
        return ALL_SOURCES.firstOrNull { it.id == id }?.label ?: oneLine(id).ifBlank { UNKNOWN_FIELD }
    }

    private fun sourceSummary(selected: Set<String>): String {
        if (selected.isEmpty()) return "全部源"
        val labels = ArrayList<String>(selected.size)
        ALL_SOURCES.forEach { meta ->
            if (meta.id in selected) labels.add(meta.label)
        }
        selected.forEach { raw ->
            if (ALL_SOURCES.none { it.id == raw }) {
                oneLine(raw).takeIf { it.isNotBlank() }?.let { labels.add(it) }
            }
        }
        return labels.joinToString("、").ifBlank { "全部源" }
    }

    private fun quickFilterSummary(selected: Set<String>): String {
        if (selected.isEmpty()) return NONE
        val raw = selected.map { it.trim() }.filter { it.isNotEmpty() }
        if (raw.isEmpty()) return NONE
        val labels = ArrayList<String>(raw.size)
        QUICK_FILTER_LABELS.forEach { (id, label) ->
            if (raw.any { it.equals(id, ignoreCase = true) || it == label }) labels.add(label)
        }
        raw.forEach { value ->
            val known = QUICK_FILTER_LABELS.any { (id, label) ->
                value.equals(id, ignoreCase = true) || value == label
            }
            if (!known) labels.add(oneLine(value))
        }
        return labels.joinToString("、").ifBlank { NONE }
    }
}

/**
 * 结果页导出按钮的纯常量布局策略（Compose 与 JVM 契约测试共用）。
 * 按钮位于控制条右侧固定区域、不参与横向滚动；仅当有结果时显示，触控尺寸 48dp。
 */
object ResultsExportUi {
    const val BUTTON_SIZE_DP = 48
    const val BAR_MIN_HEIGHT_DP = 48
    const val CONTENT_DESCRIPTION = "导出当前筛选结果为 txt"

    fun isVisible(resultCount: Int): Boolean = resultCount > 0
}
