package com.qiukkkk.btsearch.vm

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus

/**
 * 阶段 24：批量重试失败源的纯 Kotlin 状态规划（不依赖 Android / 协程），便于 JVM 单测。
 *
 * 仅负责「哪些失败源要重试」与「一次状态更新后 sourceStatuses 变成什么」；
 * 并发限流、父子协程、取消与 rebuild 由 MainViewModel 负责。
 */
object RetryBatchPolicy {

    /**
     * 按 [statuses] 原顺序提取所有处于 [SourceLoadState.ERROR] 的来源 id：
     * - 忽略 OK / LOADING / IDLE；
     * - 重复 id 只保留第一次出现（状态列表本身不应重复，这里做防御）；
     * - 空列表返回空列表。
     */
    fun failedSourceIds(statuses: List<SourceStatus>): List<String> =
        statuses.asSequence()
            .filter { it.state == SourceLoadState.ERROR }
            .map { it.id }
            .distinct()
            .toList()

    /**
     * 批量重试开始时的 [SourceStatus] 规划：
     * - [failedIds] 中当前仍为 ERROR 的来源统一置为 LOADING，并重置 count=0、latencyMs=null、error=""；
     * - 保留 [statuses] 的顺序；非 ERROR 来源（OK / LOADING / IDLE 或当前已恢复的来源）原样返回、不重置进度，
     *   避免覆盖并发到达的新状态；
     * - 快照之后才出现、当前不在 [statuses] 中的 id 按 [failedIds] 顺序追加到末尾并置 LOADING，
     *   label 用 [labelFor]（默认取内置来源中文名，未知 id 回退 id）；
     * - 重复 id 不重复追加；[failedIds] 为空时原样返回 [statuses]。
     *
     * 纯函数：不修改传入列表/状态对象。
     */
    fun markLoading(
        statuses: List<SourceStatus>,
        failedIds: List<String>,
        labelFor: (String) -> String = { id -> ALL_SOURCES.firstOrNull { it.id == id }?.label ?: id },
    ): List<SourceStatus> {
        if (failedIds.isEmpty()) return statuses
        val targets = failedIds.toSet()
        val existingIds = statuses.mapTo(HashSet()) { it.id }
        val marked = statuses.map { status ->
            if (status.id in targets && status.state == SourceLoadState.ERROR) {
                status.copy(
                    state = SourceLoadState.LOADING,
                    count = 0,
                    latencyMs = null,
                    error = "",
                )
            } else {
                status
            }
        }
        val appended = failedIds.asSequence()
            .filter { it !in existingIds }
            .distinct()
            .map { id ->
                SourceStatus(
                    id = id,
                    label = labelFor(id),
                    state = SourceLoadState.LOADING,
                )
            }
            .toList()
        return marked + appended
    }
}
