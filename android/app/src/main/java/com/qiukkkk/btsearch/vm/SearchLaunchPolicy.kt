package com.qiukkkk.btsearch.vm

import com.qiukkkk.btsearch.data.SourceFilterPolicy

/**
 * 阶段 21（审计次级）：`launchSearch` 计算后没有任何可搜索来源（例如用户在搜索进行中把来源全部停用，
 * 400ms 去抖重启命中空 targets）时的状态收敛，纯函数便于 JVM 测试逐字段断言。
 *
 * 调用前 ViewModel 必须已经取消旧 searchJob / prefsRestartJob / streamRebuildJob / 辅助任务、
 * 推进 rebuildCoordinator 代次令牌并清空 perSource——本函数只负责把可见状态收敛到「无搜索在飞」：
 *  - 旧 `sourceStatuses` 全部丢弃，绝不残留 LOADING；
 *  - 旧结果池/可见列表/待提示计数/勾选集合清空（与发起新搜索时的清理策略一致，避免继续展示已停用来源的旧结果）；
 *  - 输入词/生效词与来源筛选按本次请求归一，其它设置/收藏/历史/健康检查等状态原样保留；
 *  - `hasSearched` 保持不变：全新关键词因无启用来源无法开始时仍停在首页；已有搜索被停用时保留「已搜索」语义并显示空结果。
 */
fun UiState.afterEmptyTargetsLaunch(
    keyword: String,
    setQueryField: Boolean,
    nextSelectedSources: Set<String>,
): UiState = copy(
    query = if (setQueryField) keyword else query,
    activeQuery = keyword,
    selectedSource = when {
        nextSelectedSources.isEmpty() -> SourceFilterPolicy.ALL_SOURCE_KEY
        nextSelectedSources.size == 1 -> nextSelectedSources.first()
        else -> "multi"
    },
    selectedSources = nextSelectedSources,
    sourceStatuses = emptyList(),
    retryFallbacks = emptyMap(),
    activeRetryIds = emptySet(),
    mergedPool = emptyList(),
    visibleItems = emptyList(),
    pendingNewCount = 0,
    totalPoolCount = 0,
    selectedKeys = emptySet(),
)
