package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus

/** 空白错误文案的兜底显示。 */
const val FAILED_SOURCE_FALLBACK_ERROR = "加载失败"

/**
 * 搜索页失败源弹层的一行数据：来源 id、可读中文名、具体错误原因。
 *
 * 纯 Kotlin 数据类（不依赖 Android / Compose），便于 JVM 单测直接验证映射规则。
 */
data class FailedSourceInfo(
    val id: String,
    val label: String,
    val error: String,
    val partial: Boolean = false,
)

/**
 * 把来源状态映射为失败源展示列表（阶段 18）。
 *
 * - 保留失败和部分返回的来源，严格保持 [statuses] 中的原始顺序；
 * - label 优先取内置 [ALL_SOURCES] 的中文名；未知 id 用状态自带的 label，仍为空则回退 id；
 * - error 去掉首尾空白；空串 / 全空白回退 [FAILED_SOURCE_FALLBACK_ERROR]；
 * - 不修改传入的列表或任何 [SourceStatus]（只读取）。
 */
fun failedSourceInfos(statuses: List<SourceStatus>): List<FailedSourceInfo> =
    statuses.asSequence()
        .filter { it.canRetry }
        .map { status ->
            FailedSourceInfo(
                id = status.id,
                label = ALL_SOURCES.firstOrNull { it.id == status.id }?.label
                    ?: status.label.trim().ifEmpty { status.id },
                error = status.error.trim().ifEmpty { FAILED_SOURCE_FALLBACK_ERROR },
                partial = status.state == SourceLoadState.PARTIAL,
            )
        }
        .toList()
