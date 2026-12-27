package com.qiukkkk.btsearch.data

/**
 * 阶段 19：来源筛选「回到全部源」时是否需要重新拉取全部启用源的纯策略。
 *
 * 背景：先选单源刷新后，perSource 只保留所选源的结果；若此时清除来源筛选（或移除最后一个选中源）
 * 只做本地 rebuild，界面会显示「全部源」但结果仍只有部分源。因此回到「全部源」前必须判断：
 * 之前确实有选中源 && 已搜索过 && 有生效关键词 → 重新拉全部启用源
 * （状态回到 LOADING、旧 perSource 被清理）。
 */
object SourceFilterPolicy {
    /** 对外「全部源」标签对应的 selectedSource 值。 */
    const val ALL_SOURCE_KEY = "all"

    /** 当前状态是否处于「有选中来源」而非全部源（兼容旧 selectedSource 字段）。 */
    fun hasSourceSelection(selectedSources: Set<String>, selectedSource: String): Boolean =
        selectedSources.isNotEmpty() || selectedSource != ALL_SOURCE_KEY

    /** 清除来源筛选回到全部源后：是否需要重新拉取全部启用源。 */
    fun needsRefetchAllAfterClear(
        hadSelection: Boolean,
        hasSearched: Boolean,
        activeQuery: String,
    ): Boolean = hadSelection && hasSearched && activeQuery.isNotBlank()

    /**
     * 多选来源芯片点击后：移除该源是否正好清空选中集合（回到全部源）且需要重新拉取全部启用源。
     * 仅「移除最后一个选中源」为 true；从全部源点选、或加入/移除后仍有选中源都为 false。
     */
    fun needsRefetchAllAfterToggle(
        currentSelected: Set<String>,
        sourceId: String,
        hasSearched: Boolean,
        activeQuery: String,
    ): Boolean =
        sourceId in currentSelected &&
            (currentSelected - sourceId).isEmpty() &&
            hasSearched &&
            activeQuery.isNotBlank()
}
