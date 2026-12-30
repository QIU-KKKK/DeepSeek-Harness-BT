package com.qiukkkk.btsearch.ui.screens

import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus

/**
 * 阶段 39：搜索进度文案（纯 Kotlin，可 JVM 单测）。
 *
 * 搜索中不再只显示进度条 / “搜索中”：骨架屏与有结果时的顶部进度提示共用同一份文案
 * 「已完成 N/M 个来源…」，只剩 1 个来源仍在加载时追加它的名字（例如「等待 BitSearch」），
 * 让用户能看出是哪个源拖慢了整体收敛。
 */
object SearchProgressPolicy {

    /** 已完成来源数：成功或失败都算完成。 */
    fun completedCount(statuses: List<SourceStatus>): Int =
        statuses.count { it.state == SourceLoadState.OK || it.canRetry }

    /** 已取消的 IDLE 不再参与本轮重试。仅在状态尚未建立时使用兜底来源数。 */
    fun totalCount(statuses: List<SourceStatus>, fallbackTotal: Int = 0): Int =
        if (statuses.isNotEmpty()) statuses.count { it.state != SourceLoadState.IDLE }
        else fallbackTotal.coerceAtLeast(0)

    /** 进度文案：`已完成 N/M 个来源，等待 <唯一未完成来源名>…`（无来源时为 `搜索中…`）。 */
    fun progressText(
        statuses: List<SourceStatus>,
        fallbackTotal: Int = 0,
        retryingIds: Set<String> = emptySet(),
        activeRetryIds: Set<String> = retryingIds,
    ): String {
        val total = totalCount(statuses, fallbackTotal)
        if (total <= 0) return if (statuses.isEmpty()) "搜索中…" else "搜索已停止"
        val done = completedCount(statuses).coerceAtMost(total)
        val waiting = statuses.filter { it.state == SourceLoadState.LOADING }
        val failed = statuses.count { it.state == SourceLoadState.ERROR }
        val partial = statuses.count { it.state == SourceLoadState.PARTIAL }
        val queued = waiting.count { it.id in retryingIds && it.id !in activeRetryIds }
        val retries = waiting.count { it.id in retryingIds && it.id in activeRetryIds }
        return buildString {
            append("已完成 $done/$total 个来源")
            if (failed > 0) append("，$failed 个失败")
            if (partial > 0) append("，$partial 个部分返回")
            val label = waiting.singleOrNull()?.label?.trim().orEmpty()
            when {
                retries == 1 && label.isNotEmpty() -> append("，正在重试 $label")
                retries > 0 -> append("，正在重试 $retries 个来源")
                queued == 0 && label.isNotEmpty() -> append("，等待 $label")
            }
            if (queued > 0) append("，$queued 个重试排队中")
            append("…")
        }
    }
}
