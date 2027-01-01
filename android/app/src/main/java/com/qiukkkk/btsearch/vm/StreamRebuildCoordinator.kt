package com.qiukkkk.btsearch.vm

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.TimeRange

/**
 * 后台流式 rebuild 的不可变输入快照。
 * 只包含派生 [mergedPool] / [visibleItems] / [totalPoolCount] 所需的最小输入，
 * 绝不引用 [MainViewModel.perSource] 可变映射或 favorites/history/sourceStatuses 等无关状态。
 */
data class StreamRebuildInput(
    val searchToken: Long,
    val generation: Long,
    val sourceData: Map<String, List<BtItem>>,
    val sourceStatusOrder: List<String>,
    val selectedSources: Set<String>,
    val activeQuery: String,
    val matchMode: MatchMode,
    val typeFilter: String,
    val fileType: FileType,
    val sortField: SortField,
    val sortOrder: SortOrder,
    val filterText: String,
    val filterTokens: Set<String>,
    val quickFilters: Set<String>,
    val sizeRange: SizeRange,
    val timeRange: TimeRange,
    val grabbedKeys: Set<String>,
)

/**
 * 后台流式 rebuild 的纯派生输出。
 * 提交时仅回写这些派生字段并按最新 `cur.selectedKeys` 裁剪不可见项，
 * 不覆盖筛选、排序、收藏、历史、来源进度或提示消息。
 */
data class StreamRebuildOutput(
    val searchToken: Long,
    val generation: Long,
    val mergedPool: List<BtItem>,
    val visibleItems: List<BtItem>,
    val totalPoolCount: Int,
)

/**
 * 流式后台 rebuild 代次/脏标记协调器（线程安全，可独立 JVM 单测）。
 *
 * 状态转移规则：
 * - [onNewSearchOrReset]：新搜索/取消/回首页，递增 searchToken 与 generation，清 dirty 与当前 runId；
 * - [markDirty]：新来源结果到达（成功或失败），递增 generation 并置 dirty = true；
 * - [invalidateForSyncRebuild]：同步 UI 改筛选/排序/多选来源/已取用/重试时递增 generation，
 *   使任何在飞后台计算结果在提交阶段被判定为过期丢弃；
 * - [tryStartRun] / [takeSnapshotVersion] / [shouldRerunAfterAttempt] / [finishRun]：
 *   用 activeRunId 保护单一后台循环；若计算期间有新来源标脏，本轮结束后立即用新快照再跑一轮。
 */
class StreamRebuildCoordinator {
    data class SnapshotVersion(val searchToken: Long, val generation: Long)

    private val lock = Any()
    private var searchToken: Long = 0L
    private var generation: Long = 0L
    private var dirty: Boolean = false
    private var activeRunId: Long? = null
    private var nextRunId: Long = 0L

    fun currentToken(): Long = synchronized(lock) { searchToken }

    fun currentGeneration(): Long = synchronized(lock) { generation }

    fun isDirty(): Boolean = synchronized(lock) { dirty }

    fun onNewSearchOrReset(): Long = synchronized(lock) {
        searchToken++
        generation++
        dirty = false
        activeRunId = null
        searchToken
    }

    fun markDirty(): Long = synchronized(lock) {
        generation++
        dirty = true
        generation
    }

    fun invalidateForSyncRebuild(): Long = synchronized(lock) {
        generation++
        dirty = false
        generation
    }

    /** 若当前无在飞后台循环则抢占并返回一个唯一的 runId；否则返回 null（调用方已通过 [markDirty] 触发补跑）。 */
    fun tryStartRun(): Long? = synchronized(lock) {
        if (activeRunId != null) return@synchronized null
        val id = ++nextRunId
        activeRunId = id
        id
    }

    /** 原子读取当前版本并清除 dirty 标记；后续再有新来源到达时会重新置 dirty = true 并递增 generation。 */
    fun takeSnapshotVersion(): SnapshotVersion = synchronized(lock) {
        dirty = false
        SnapshotVersion(searchToken = searchToken, generation = generation)
    }

    /** 校验某次计算输出是否仍对应最新 token 与 generation。 */
    fun isCurrent(outputToken: Long, outputGeneration: Long): Boolean = synchronized(lock) {
        outputToken == searchToken && outputGeneration == generation
    }

    /**
     * 一轮计算尝试结束后决定是否继续下一轮：
     * - 若仍处于同一 searchToken 且 dirty == true，则保留 activeRunId 并返回 true（立即重跑）；
     * - 否则若本协程仍持有该 runId，则释放 activeRunId 并返回 false（退出循环）。
     */
    fun shouldRerunAfterAttempt(token: Long, runId: Long): Boolean = synchronized(lock) {
        if (activeRunId != runId || token != searchToken) {
            if (activeRunId == runId) activeRunId = null
            return@synchronized false
        }
        if (dirty) {
            true
        } else {
            activeRunId = null
            false
        }
    }

    /** 协程退出/取消时的兜底释放（仅当仍持有同一 runId 时释放，防止误清下一轮 run）。 */
    fun finishRun(runId: Long) = synchronized(lock) {
        if (activeRunId == runId) activeRunId = null
    }
}

private val WHITESPACE_REGEX = Regex("\\s+")
private val KNOWN_SOURCE_IDS: Set<String> = ALL_SOURCES.map { it.id }.toSet()

/** 根据不可变快照 [input] 纯函数派生合并池、排序与可见列表。 */
fun computeStreamRebuild(input: StreamRebuildInput): StreamRebuildOutput {
    val selected: List<BtItem> = if (input.selectedSources.isEmpty()) {
        val ordered = input.sourceStatusOrder.mapNotNull { input.sourceData[it] }
        val known = input.sourceStatusOrder.toSet()
        val extra = input.sourceData.filterKeys { it !in known }.values
        (ordered + extra).flatten()
    } else {
        val ordered = ALL_SOURCES.mapNotNull { meta ->
            if (meta.id in input.selectedSources) input.sourceData[meta.id] else null
        }
        val extra = input.sourceData.filterKeys { it in input.selectedSources && it !in KNOWN_SOURCE_IDS }.values
        (ordered + extra).flatten()
    }
    // 先在本轮全部来源中识别混合冲突。隐藏一个来源或精准过滤不能让另一条冲突链接重新可用。
    val conflicts = HashAndFormat.conflictingHybrids(input.sourceData.values.asSequence().flatten().asIterable())
    val raw = HashAndFormat.isolateHybrids(selected, conflicts)
    fun mergeSorted(rows: List<BtItem>) =
        HashAndFormat.sortItems(HashAndFormat.mergeAndDedupe(rows), input.sortField, input.sortOrder)
    val sorted = mergeSorted(raw)
    // 原始合并池仍供切换模式使用。精准展示先按各来源标题筛选，避免同哈希的高优先级标题掩盖命中项。
    val precise = input.matchMode == MatchMode.PRECISE
    val matches = if (precise) HashAndFormat.prepareTitleFilter(input.activeQuery, input.matchMode) else null
    val candidates = if (matches == null) sorted else {
        val matching = raw.filter { matches(it.title) }
        if (matching.size == raw.size) sorted else mergeSorted(matching)
    }
    val visible = HashAndFormat.filterItems(
        list = candidates,
        typeFilter = input.typeFilter,
        filterText = effectiveFilterText(input.filterText, input.filterTokens),
        quickFilters = normalizeQuickFilters(input.quickFilters),
        sizeRange = input.sizeRange,
        timeRange = input.timeRange,
        grabbedKeys = input.grabbedKeys,
        searchQuery = if (precise) "" else input.activeQuery,
        matchMode = input.matchMode,
        fileType = input.fileType,
    )
    return StreamRebuildOutput(
        searchToken = input.searchToken,
        generation = input.generation,
        mergedPool = sorted,
        visibleItems = visible,
        totalPoolCount = input.sourceData.values.sumOf { it.size },
    )
}

/**
 * 仅提交派生字段到 [current]：
 * - 若 [output] 的 searchToken / generation 与协调器当前值不一致，返回 null（丢弃过期结果）；
 * - 否则仅更新 `mergedPool`、`visibleItems`、`totalPoolCount`，并基于 **最新** `current.selectedKeys` 裁剪不可见项，
 *   保留并发勾选、收藏、筛选、排序、来源进度、历史与提示消息等全部其它字段。
 */
fun commitDerivedResults(
    current: UiState,
    output: StreamRebuildOutput,
    coordinator: StreamRebuildCoordinator,
): UiState? {
    if (!coordinator.isCurrent(output.searchToken, output.generation)) return null
    val visibleKeys = output.visibleItems.mapTo(HashSet()) { it.canonicalKey() }
    val prunedSelection = if (current.selectedKeys.all { it in visibleKeys }) {
        current.selectedKeys
    } else {
        current.selectedKeys.filterTo(LinkedHashSet()) { it in visibleKeys }
    }
    return current.copy(
        mergedPool = output.mergedPool,
        visibleItems = output.visibleItems,
        selectedKeys = prunedSelection,
        totalPoolCount = output.totalPoolCount,
    )
}

/**
 * 阶段107：流式到达时的「追加在后面」提交（纯函数，可独立 JVM 单测）。
 *
 * - 搜索仍在加载且已有可见结果：保留仍匹配条目的相对顺序，原位更新合并后的内容、移除失效项，
 *   把最新 [output] 中尚未展示的条目（批次内已按当前排序整理）追加到末尾；不再冻结页面、
 *   不再累计 pendingNewCount，也不显示「点击置顶」胶囊（pendingNewCount 恒为 0）；
 * - 首批结果（visibleItems 为空）直接呈现 [output].visibleItems；
 * - 整轮搜索结束（current.isLoading == false）：应用 [output].visibleItems 的最终全量排序/筛选结果；
 * - 过期输出（searchToken / generation 不一致）返回 null，与 [commitDerivedResults] 相同；
 * - selectedKeys 按合并后的可见项裁剪，追加期间不会误删已有勾选。
 */
fun commitFrozenStreamResults(
    current: UiState,
    output: StreamRebuildOutput,
    coordinator: StreamRebuildCoordinator,
): UiState? {
    if (!coordinator.isCurrent(output.searchToken, output.generation)) return null
    val nextVisible: List<BtItem> = if (current.isLoading && current.visibleItems.isNotEmpty()) {
        // 使用与 LazyColumn 一致的出现次序键，无哈希且 id 重复的结果仍各占一行。
        val remaining = LinkedHashMap<String, BtItem>(output.visibleItems.size)
        HashAndFormat.stableItemKeys(output.visibleItems).forEachIndexed { index, key ->
            remaining[key] = output.visibleItems[index]
        }
        buildList(output.visibleItems.size) {
            for (key in HashAndFormat.stableItemKeys(current.visibleItems)) {
                remaining.remove(key)?.let { add(it) }
            }
            addAll(remaining.values)
        }
    } else {
        output.visibleItems
    }
    val visibleKeys = nextVisible.mapTo(HashSet()) { it.canonicalKey() }
    val prunedSelection = if (current.selectedKeys.all { it in visibleKeys }) {
        current.selectedKeys
    } else {
        current.selectedKeys.filterTo(LinkedHashSet()) { it in visibleKeys }
    }
    return current.copy(
        mergedPool = output.mergedPool,
        visibleItems = nextVisible,
        selectedKeys = prunedSelection,
        totalPoolCount = output.totalPoolCount,
        pendingNewCount = 0,
    )
}

/** filterText 与 filterTokens 合并成 HashAndFormat.filterItems 可识别的空白分隔 AND/-排除 表达式。 */
internal fun effectiveFilterText(filterText: String, filterTokens: Set<String>): String {
    if (filterTokens.isEmpty()) return filterText
    val sb = StringBuilder(filterText.trim())
    for (raw in filterTokens) {
        val t = raw.trim()
        if (t.isEmpty()) continue
        if (sb.isNotEmpty()) sb.append(' ')
        if (t.startsWith("-")) {
            val body = t.substring(1).trim()
            val parts = body.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
            // 排除多词 token 时给每个词都加 "-"，避免首个词被当成必须包含词。
            sb.append(parts.joinToString(" ") { "-$it" })
        } else {
            sb.append(t)
        }
    }
    return sb.toString()
}

/** 把快捷筛选 id/展示名统一映射到 HashAndFormat.filterItems 认可的规范 id。 */
internal fun canonicalQuickFilter(raw: String): String? = when (raw.trim().lowercase()) {
    "1080p" -> "1080p"
    "4k" -> "4k"
    "hevc" -> "hevc"
    "batch", "合集" -> "batch"
    "seeded", "有种" -> "seeded"
    "hidedead", "隐藏死种" -> "hideDead"
    "seed5", "≥5种" -> "seed5"
    "seed20", "≥20种" -> "seed20"
    "ungrabbed", "未取用" -> "ungrabbed"
    else -> null
}

internal fun normalizeQuickFilters(raw: Set<String>): Set<String> =
    raw.mapNotNull { canonicalQuickFilter(it) }.toSet()
