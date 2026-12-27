package com.qiukkkk.btsearch.ui.screens

/**
 * 阶段 28：空结果状态下 EZTV「仅最新 100 条」提示的显示策略。
 *
 * 纯 Kotlin、无 Android 依赖，便于 JVM 单测覆盖真值矩阵；界面侧见 SearchScreen 的
 * EmptyResultsPlaceholder 调用处与空态占位。
 */
object SearchEmptyHintPolicy {

    const val EZTV_SOURCE_ID: String = "eztv"

    /**
     * 是否显示 EZTV 空态提示。仅在「搜索完成且没有任何结果」的普通空态返回 true：
     * - 有筛选条件（筛选空态）→ false；
     * - 其它来源已有结果（[totalPoolCount] > 0）→ false；
     * - EZTV 必须实际参与本次搜索范围：显式选择（[selectedSources] 非空）时只看
     *   [selectedSources]；全部源（[selectedSources] 为空）时看 [enabledSources]；
     * - [searchCompletedNormally] 为 false（取消、全部源失败、加载中、无启用源等其它占位）→ false。
     */
    fun shouldShowEztvHint(
        selectedSources: Set<String>,
        enabledSources: Set<String>,
        hasFilters: Boolean,
        totalPoolCount: Int,
        searchCompletedNormally: Boolean = true,
    ): Boolean {
        if (!searchCompletedNormally) return false
        if (hasFilters) return false
        if (totalPoolCount > 0) return false
        val eztvParticipates = if (selectedSources.isNotEmpty()) {
            EZTV_SOURCE_ID in selectedSources
        } else {
            EZTV_SOURCE_ID in enabledSources
        }
        return eztvParticipates
    }
}
