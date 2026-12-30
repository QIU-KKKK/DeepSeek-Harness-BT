package com.qiukkkk.btsearch.ui.screens

import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus

/**
 * 阶段 29：空结果状态下 EZTV「仅最新 100 条」提示的显示策略（与插件/桌面端统一的「只看原始无结果」）。
 *
 * 纯 Kotlin、无 Android 依赖，便于 JVM 单测覆盖真值矩阵；界面侧见 SearchScreen 的
 * EmptyResultsPlaceholder 调用处与空态占位。
 *
 * 与阶段 28 的差异：不再接收 hasFilters / activeFilterCount / 精准模式等过滤状态；
 * 是否被二次筛选或精准过滤清空与提示无关，只看本轮**原始**结果总数是否为 0。
 */
object SearchEmptyHintPolicy {

    /** 无启用源、主动取消、仍有请求在途或有来源成功，都不能判作全部请求失败。 */
    fun allSourcesFailed(statuses: List<SourceStatus>): Boolean =
        statuses.isNotEmpty() && statuses.all { it.state == SourceLoadState.ERROR }

    /** 来源状态先于合并池更新。EZTV 自身须已成功，且不能有其他来源刚返回非空结果。 */
    fun completedWithEmptyEztv(statuses: List<SourceStatus>): Boolean =
        statuses.any { it.id == EZTV_SOURCE_ID && it.state == SourceLoadState.OK } &&
            statuses.none {
                it.state == SourceLoadState.LOADING || it.state == SourceLoadState.IDLE ||
                    it.state == SourceLoadState.PARTIAL || it.count > 0
            }

    const val EZTV_SOURCE_ID: String = "eztv"

    /**
     * 是否显示 EZTV 空态提示。当且仅当以下条件同时成立时返回 true：
     * - [searchCompletedNormally] 为 true（取消、全部源失败、请求级失败、加载中、无启用源等
     *   其它占位，调用处均折算为 false）——不是正常的空结果完成态 → false；
     * - [totalPoolCount] 为 0（本轮所有已拉取来源的**原始**结果总数，不受二次筛选/体积/时间/
     *   广泛精准等影响）；来源原本有结果、只是当前可见结果为 0（`totalPoolCount > 0`）→ false；
     * - EZTV 实际参与本次搜索范围：显式选择（[selectedSources] 非空）时只看
     *   [selectedSources]；全部源（[selectedSources] 为空）时看 [enabledSources]。
     */
    fun shouldShowEztvHint(
        selectedSources: Set<String>,
        enabledSources: Set<String>,
        totalPoolCount: Int,
        searchCompletedNormally: Boolean = true,
    ): Boolean {
        if (!searchCompletedNormally) return false
        if (totalPoolCount > 0) return false
        val eztvParticipates = if (selectedSources.isNotEmpty()) {
            EZTV_SOURCE_ID in selectedSources
        } else {
            EZTV_SOURCE_ID in enabledSources
        }
        return eztvParticipates
    }
}
