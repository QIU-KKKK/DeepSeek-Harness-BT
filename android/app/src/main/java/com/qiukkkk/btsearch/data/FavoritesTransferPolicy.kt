package com.qiukkkk.btsearch.data

/** 启动流程完成不保证收藏读成功。只有 READY 的列表（包括真空库）能用作写入基线。 */
enum class FavoritesReadStatus {
    LOADING, READY, READ_ERROR, CORRUPT, PARTIAL, CHANGED;

    val damaged: Boolean get() = this == CORRUPT || this == PARTIAL
    val canRetry: Boolean get() = this == READ_ERROR || this == CHANGED || damaged
}

/**
 * 阶段 19：收藏备份/导入的首读门禁与 SAF 快照策略（纯 Kotlin，无 Android/IO 依赖）。
 *
 * 背景：MainViewModel 的收藏首次磁盘读取在协程中完成，完成前 UiState.favorites 只是初始空列表。
 * 若在首读完成前导出，会写出「空备份」覆盖已有备份；若此时导入，会把空列表当作合并基线，
 * 只保留新导入项而丢掉本机已有收藏。读取失败或部分损坏时也不能将临时列表当作原件。
 */
object FavoritesTransferPolicy {
    /** 首读未完成时对用户的统一提示（导出/导入前置 guard、导入回调二次检查、ViewModel 入口共用）。 */
    const val LOADING_MESSAGE = "收藏仍在加载，请稍后再试"

    /** 选择器返回时 pending 快照丢失（Activity 重建）提示：绝不写入错配内容。 */
    const val EXPORT_STALE_MESSAGE = "收藏导出内容已失效，请重新导出"

    fun canTransfer(initialLoadDone: Boolean, status: FavoritesReadStatus): Boolean =
        initialLoadDone && status == FavoritesReadStatus.READY

    /**
     * 点击备份瞬间生成待写入 JSON 快照。
     * 首读未完成或生成结果为空/纯空白时返回 null（调用方提示且不启动选择器）。
     */
    fun exportSnapshot(initialLoadDone: Boolean, status: FavoritesReadStatus, buildJson: () -> String?): String? {
        if (!canTransfer(initialLoadDone, status)) return null
        return buildJson()?.takeIf { it.isNotBlank() }
    }

    /**
     * 取走 SAF 回调待写入的快照：null/空白都视为「内容已失效」，调用方只能提示、不得写文件。
     * 非空时返回原快照字符串。
     */
    fun pendingSnapshotOrNull(pending: String?): String? =
        pending?.takeIf { it.isNotBlank() }
}
