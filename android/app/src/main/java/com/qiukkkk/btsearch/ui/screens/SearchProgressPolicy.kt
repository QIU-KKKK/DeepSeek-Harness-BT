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
        statuses.count { it.state == SourceLoadState.OK || it.state == SourceLoadState.ERROR }

    /** 本轮来源总数；状态列表为空时退回调用方给出的兜底总数（如已启用来源数）。 */
    fun totalCount(statuses: List<SourceStatus>, fallbackTotal: Int = 0): Int =
        if (statuses.isNotEmpty()) statuses.size else fallbackTotal.coerceAtLeast(0)

    /** 进度文案：`已完成 N/M 个来源，等待 <唯一未完成来源名>…`（无来源时为 `搜索中…`）。 */
    fun progressText(statuses: List<SourceStatus>, fallbackTotal: Int = 0): String {
        val total = totalCount(statuses, fallbackTotal)
        if (total <= 0) return "搜索中…"
        val done = completedCount(statuses).coerceAtMost(total)
        val waiting = statuses.filter { it.state == SourceLoadState.LOADING }
        val waitSuffix = if (waiting.size == 1) {
            val label = waiting[0].label.trim()
            if (label.isNotEmpty()) "，等待 $label" else ""
        } else {
            ""
        }
        return "已完成 $done/$total 个来源$waitSuffix…"
    }
}
