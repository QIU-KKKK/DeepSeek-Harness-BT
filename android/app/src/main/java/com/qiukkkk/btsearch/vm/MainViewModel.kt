package com.qiukkkk.btsearch.vm

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.ClmMultiPagePolicy
import com.qiukkkk.btsearch.data.FavoriteAction
import com.qiukkkk.btsearch.data.FavoriteTagChange
import com.qiukkkk.btsearch.data.FavoriteTagCommit
import com.qiukkkk.btsearch.data.FavoriteTagsSnapshot
import com.qiukkkk.btsearch.data.FavoritesCommit
import com.qiukkkk.btsearch.data.FavoritesEdit
import com.qiukkkk.btsearch.data.FavoritesSnapshot
import com.qiukkkk.btsearch.data.FavoritesRead
import com.qiukkkk.btsearch.data.FavoritesReadStatus
import com.qiukkkk.btsearch.data.BackupProblem
import com.qiukkkk.btsearch.data.FavoriteImportPlan
import com.qiukkkk.btsearch.data.FavoriteImportPreview
import com.qiukkkk.btsearch.data.FavoriteImportRows
import com.qiukkkk.btsearch.data.FavoritesTransferPolicy
import com.qiukkkk.btsearch.data.hasFavoriteFields
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.HistoryChange
import com.qiukkkk.btsearch.data.HistoryCommit
import com.qiukkkk.btsearch.data.HistorySnapshot
import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.PrefsStore
import com.qiukkkk.btsearch.data.PrefsLoadResult
import com.qiukkkk.btsearch.data.ResultsExport
import com.qiukkkk.btsearch.data.SearchInputPolicy
import com.qiukkkk.btsearch.data.SavedFilterEdit
import com.qiukkkk.btsearch.data.SourceFilterPolicy
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.ALL_SOURCE_IDS
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.HealthResult
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SavedFilter
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.model.TimeRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/** DataStore 顺序写入完整设置。新快照已提交时，不再为旧快照的失败弹提示。 */
internal class PreferenceWriter(
    private val save: suspend (AppPrefs) -> Unit,
    private val notify: (String) -> Unit,
) {
    private var revision = 0L

    // 由 viewModelScope 在主线程调用，取消不能当成存储错误。
    suspend fun write(prefs: AppPrefs) {
        val id = ++revision
        try {
            save(prefs)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (id == revision) notify("设置未能保存到本机，本次使用仍然有效")
        }
    }
}

/**
 * 健康检查结果列表。
 *
 * 契约类型为 `List<HealthResult>`；额外重载 `get(sourceId: String)`，兼容界面按来源 id 直接索引
 * （`state.healthResults[src.id]`）的写法。按 Int 下标/迭代等 List 能力全部保留。
 */
class HealthResultList(private val items: List<HealthResult> = emptyList()) : List<HealthResult> by items {

    operator fun get(sourceId: String): HealthResult? = items.firstOrNull { it.id == sourceId }

    override fun equals(other: Any?): Boolean = when (other) {
        is HealthResultList -> items == other.items
        is List<*> -> items == other
        else -> false
    }

    override fun hashCode(): Int = items.hashCode()

    override fun toString(): String = items.toString()
}

/** 界面与探测共用同一份白名单。未测、未知和停用来源不能混入复测。 */
internal class HealthSummary(enabled: Set<String>, results: HealthResultList) {
    val enabledIds = ALL_SOURCE_IDS.intersect(enabled)
    val byId = results.filter { it.id in enabledIds }.distinctBy { it.id }.associateBy { it.id }
    val failed = byId.values.filterNot { it.ok }
    val failedIds = failed.mapTo(linkedSetOf()) { it.id }

    fun visibleSources(onlyFailed: Boolean) =
        if (onlyFailed && failedIds.isNotEmpty()) ALL_SOURCES.filter { it.id in failedIds } else ALL_SOURCES

    /** 只接受本次受邀来源的第一个回执。未参与或未返回的记录和原时间保持不变。 */
    fun merge(targets: Set<String>, received: List<HealthResult>): HealthResultList {
        val incoming = received.filter { it.id in targets }.distinctBy { it.id }.associateBy { it.id }
        return HealthResultList(enabledIds.mapNotNull { id ->
            val previous = byId[id]
            val row = incoming[id] ?: return@mapNotNull previous
            if (row.ok) row else row.copy(lastSuccessAtMs = previous?.lastSuccessAtMs)
        })
    }
}

/** 只有 DataStore 确认成功后才替换列表。写失败不把本次改动伪装为已保存或已移除。 */
internal suspend fun persistSavedFilter(
    item: SavedFilter,
    remove: Boolean,
    write: suspend (SavedFilter, Boolean) -> SavedFilterEdit,
): SavedFilterEdit? = try {
    write(item, remove)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

data class UiState(
    val query: String = "",
    val activeQuery: String = "",
    val selectedSource: String = "all",
    /**
     * 多选搜索源集合。
     * - 空集 `emptySet()` 代表「全部源」（[selectedSource] 同步为 `"all"`）；
     * - 单选 1 个源时为该源 id（[selectedSource] 同步为该 id）；
     * - 多选 >= 2 个源时 [selectedSource] 同步为 `"multi"`。
     */
    val selectedSources: Set<String> = emptySet(),
    val matchMode: MatchMode = MatchMode.BROAD,
    val typeFilter: String = "全部",
    val fileType: FileType = FileType.ALL,
    val sortField: SortField = SortField.DATE,
    val sortOrder: SortOrder = SortOrder.DESC,
    val filtersCollapsed: Boolean = false,
    val filterText: String = "",
    val quickFilters: Set<String> = emptySet(),
    val sizeRange: SizeRange = SizeRange.ALL,
    val timeRange: TimeRange = TimeRange.ALL,
    val hasSearched: Boolean = false,
    /**
     * 首次从本地存储恢复状态是否已完成（成功或失败都算）。
     * 界面据此区分「收藏/设置尚未加载完」与「确实为空」，避免冷启动/进程恢复时误清筛选词或误判空态。
     */
    val initialLoadDone: Boolean = false,
    val networkRead: NetworkReadStatus = NetworkReadStatus.LOADING,
    val searchQueued: Boolean = false,
    val proxyDraft: String? = null,
    val proxySaving: Boolean = false,
    val sourceStatuses: List<SourceStatus> = emptyList(),
    val mergedPool: List<BtItem> = emptyList(),
    val visibleItems: List<BtItem> = emptyList(),
    /** 阶段 39：后台已到达、但为保留用户正在看的列表锚点而暂未刷入 [visibleItems] 的新结果条数（>0 时显示置顶胶囊）。 */
    val pendingNewCount: Int = 0,
    /** 本轮搜索已拉取来源的原始结果总条数（各源求和，未去重），用于空态/多选提示。 */
    val totalPoolCount: Int = 0,
    val selectedKeys: Set<String> = emptySet(),
    val prefs: AppPrefs = AppPrefs(),
    val favorites: List<BtItem> = emptyList(),
    val favoritesRevision: Long = 0,
    val favoritesReadStatus: FavoritesReadStatus = FavoritesReadStatus.LOADING,
    val favoritesReadId: Long = 0L,
    val favoritesWriteBusy: Boolean = false,
    val favoritesWriteError: String? = null,
    val favoritesImportPreview: FavoriteImportPreview? = null,
    val invalidFavoritesCount: Int = 0,
    val hasOriginalFavorites: Boolean = false,
    val history: List<String> = emptyList(),
    val pinnedHistory: List<String> = emptyList(),
    val historyRevision: Long = 0,
    val historyReadFailed: Boolean = false,
    val favoriteTags: List<String> = emptyList(),
    val favoriteTagsRevision: Long = 0,
    val favoriteTagsAddedAt: Map<String, Long> = emptyMap(),
    val favoriteTagsReadFailed: Boolean = false,
    val savedFilters: List<SavedFilter> = emptyList(),
    val savedFilterBusy: Boolean = false,
    val savedFilterError: String? = null,
    val grabbedKeys: Set<String> = emptySet(),
    val healthResults: HealthResultList = HealthResultList(),
    val healthLoading: Boolean = false,
    val snackbarMessage: String? = null,
    /**
     * toggleFilterToken 维护的筛选 token。普通 token 为包含词，`-` 前缀为排除词；
     * 与 filterText 一起以空格 AND 语义送入 HashAndFormat.filterItems。
     */
    val filterTokens: Set<String> = emptySet(),
    /** 仅当前搜索在途重试的原状态。停止时用于恢复失败菜单或已成功的计数。 */
    internal val retryFallbacks: Map<String, SourceStatus> = emptyMap(),
    /** 已经拿到来源并发许可的重试；其余重试仍在等待队列。 */
    internal val activeRetryIds: Set<String> = emptySet(),
) {
    internal val historySnapshot: HistorySnapshot
        get() = HistorySnapshot(history, pinnedHistory, historyRevision)

    val networkIssue: String? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        when {
            networkRead == NetworkReadStatus.LOADING -> "正在读取网络设置"
            networkRead == NetworkReadStatus.FAILED -> "网络设置读取失败，已暂停联网"
            proxySaving -> "正在保存代理，联网已暂停"
            proxyDraft != null -> "代理修改未应用，请在设置中应用或放弃"
            !BtRepository.isValidProxy(prefs.proxyUrl) -> BtRepository.proxyError(prefs.proxyUrl)
            else -> null
        }
    }

    /** 是否仍有来源处于加载中。 */
    val isLoading: Boolean
        get() = sourceStatuses.any { it.state == SourceLoadState.LOADING }

    /** 重试开始时结果池未变，仅更新进度，避免同步全排打乱流式列表或作废在途快照。 */
    internal fun withRetryStatuses(statuses: List<SourceStatus>): UiState {
        val previous = sourceStatuses.associateBy { it.id }
        val fallbacks = buildMap {
            for (st in statuses) {
                if (st.state != SourceLoadState.LOADING) continue
                // 并发启动另一项重试时保留第一项的原始状态，不用 LOADING 覆盖。
                val before = retryFallbacks[st.id] ?: previous[st.id] ?: continue
                if (before.canRetry || before.state == SourceLoadState.OK) {
                    put(st.id, before)
                }
            }
        }
        return copy(sourceStatuses = statuses, pendingNewCount = 0, retryFallbacks = fallbacks)
    }

    internal fun withSourcePermit(id: String): UiState =
        if (id in retryFallbacks) copy(activeRetryIds = activeRetryIds + id) else this

    internal fun withCompletedSource(id: String, statuses: List<SourceStatus>): UiState =
        copy(
            sourceStatuses = statuses,
            retryFallbacks = if (id in retryFallbacks) retryFallbacks - id else retryFallbacks,
            activeRetryIds = if (id in activeRetryIds) activeRetryIds - id else activeRetryIds,
        )

    /** 停止时保留已经完成的来源。最后一批状态可能已更新，但结果仍在防抖或计算中。 */
    internal fun afterSearchStop(pendingRebuild: Boolean, rebuild: (UiState) -> UiState): UiState {
        if (!isLoading && !pendingRebuild) return this
        val stopped = sourceStatuses.map { st ->
            if (st.state == SourceLoadState.LOADING) {
                retryFallbacks[st.id] ?: st.copy(state = SourceLoadState.IDLE)
            } else st
        }
        return rebuild(copy(sourceStatuses = stopped, retryFallbacks = emptyMap(), activeRetryIds = emptySet(), pendingNewCount = 0))
    }

    /** 二次筛选（过滤词 / 快捷标签 / 体积 / 时间 / 文件类型）的生效项计数。 */
    val secondaryFilterCount: Int
        get() = (if (filterText.isNotBlank()) 1 else 0) +
            quickFilters.size +
            (if (sizeRange != SizeRange.ALL) 1 else 0) +
            (if (timeRange != TimeRange.ALL) 1 else 0) +
            (if (fileType != FileType.ALL) 1 else 0)

    internal fun currentFilter(): SavedFilter = SavedFilter(
        text = effectiveFilterText(filterText, filterTokens).trim(),
        quickFilters = quickFilters.mapTo(linkedSetOf()) { canonicalQuickFilter(it) ?: it },
        fileType = fileType,
        sizeRange = sizeRange,
        timeRange = timeRange,
    )

    /** 保留主查询和来源；忽略失效引用。旧 token 已随结果内关键词一起保存。 */
    internal fun usingSavedFilter(item: SavedFilter): UiState? {
        if (item !in savedFilters || item.saveDisabledReason(emptyList()) != null) return null
        return copy(
            filterText = item.text,
            filterTokens = emptySet(),
            quickFilters = item.quickFilters,
            fileType = item.fileType,
            sizeRange = item.sizeRange,
            timeRange = item.timeRange,
            pendingNewCount = 0,
        )
    }

    /** 主动提交即使同词也应用默认值。刷新或来源重启不更新输入框，保留手动选择。 */
    internal fun forSearchSubmission(setQueryField: Boolean): UiState {
        if (!setQueryField) return this
        return copy(
            sortField = prefs.defaultSort,
            sortOrder = prefs.defaultOrder,
            filtersCollapsed = prefs.collapseFiltersByDefault,
        )
    }

    /**
     * 阶段 19：返回首页时统一清理当前搜索/筛选/选中状态（纯函数，便于 JVM 测试逐字段断言，防止再漏字段）。
     *
     * 清理：输入词/生效词、来源筛选（回到全部源）、匹配模式、类型、文件类型、过滤词/快捷标签/token、
     * 大小/时间范围、搜索与结果池、来源状态、待提示计数、多选选中集合。
     * 保留（保持阶段 1–18 的返回首页行为）：prefs、收藏、历史/置顶、收藏标签、已取用、健康检查结果/loading、
     * Snackbar、initialLoadDone，以及用户当前选择的排序字段/顺序（新搜索提交时再读取默认偏好）。
     * 特别注意 [fileType] 必须回到 ALL：否则旧文件类型会继续隐式过滤下一次搜索。
     */
    fun clearedForHome(): UiState = copy(
        query = "",
        activeQuery = "",
        filtersCollapsed = false,
        selectedSource = SourceFilterPolicy.ALL_SOURCE_KEY,
        selectedSources = emptySet(),
        matchMode = MatchMode.BROAD,
        typeFilter = "全部",
        fileType = FileType.ALL,
        filterText = "",
        quickFilters = emptySet(),
        filterTokens = emptySet(),
        sizeRange = SizeRange.ALL,
        timeRange = TimeRange.ALL,
        hasSearched = false,
        sourceStatuses = emptyList(),
        retryFallbacks = emptyMap(),
        activeRetryIds = emptySet(),
        mergedPool = emptyList(),
        visibleItems = emptyList(),
        pendingNewCount = 0,
        totalPoolCount = 0,
        selectedKeys = emptySet(),
    )

    /* ------------------------- 界面兼容别名（与契约字段保持同一数据源） ------------------------- */

    /** 界面当前使用的命名：等价于 [isLoading]。 */
    val isSearching: Boolean get() = isLoading

    /** 界面当前使用的命名：等价于 [healthLoading]。 */
    val isCheckingHealth: Boolean get() = healthLoading

    internal val favoritesSnapshot: FavoritesSnapshot
        get() = FavoritesSnapshot(favorites, favoritesRevision)

    val favoritesReady: Boolean
        get() = FavoritesTransferPolicy.canTransfer(initialLoadDone, favoritesReadStatus)

    val canEditFavorites: Boolean
        get() = favoritesReady && !favoritesWriteBusy && favoritesWriteError == null && favoritesImportPreview == null

    /** 故障状态一次只接受一次重读。恢复后没有待重放的增删、导入或导出操作。 */
    internal fun beginFavoritesRetry(): UiState? {
        if (!initialLoadDone || !favoritesReadStatus.canRetry) return null
        return copy(
            favoritesReadStatus = FavoritesReadStatus.LOADING,
            favoritesReadId = favoritesReadId + 1,
            hasOriginalFavorites = false,
        )
    }

    internal fun acceptFavoritesRead(id: Long, read: FavoritesRead): UiState {
        if (favoritesReadId != id || favoritesReadStatus != FavoritesReadStatus.LOADING) return this
        return copy(
            favoritesReadStatus = read.status,
            favorites = read.items,
            favoritesRevision = read.revision,
            invalidFavoritesCount = read.invalidCount,
            hasOriginalFavorites = read.status.damaged && !read.original.isNullOrEmpty(),
        )
    }

    /** 界面 Snackbar 使用的命名：等价于 [snackbarMessage]。 */
    val message: String? get() = snackbarMessage

    /** 旧藏冲突只隔离呈现副本。收藏变化后重新校验，搜索池和备份均保留原件。 */
    val visibleResults: List<BtItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        HashAndFormat.againstFavorites(visibleItems, favorites)
    }

    /** 来源状态按 id 的映射视图。 */
    val allResults: Map<String, SourceStatus> get() = sourceStatuses.associateBy { it.id }

    /**
     * 未选中的其它来源已拉取到的结果条数合计（原始条数，未去重）。
     * 仅当 [selectedSources] 非空时才有意义；「全部源」态（空集）下恒为 0。
     * 供空态提示「其他源共有 N 条结果」直接判断，无需再访问 ViewModel 内部数据。
     */
    val otherSourcesTotalCount: Int
        get() = if (selectedSources.isEmpty()) {
            0
        } else {
            sourceStatuses.filter { it.id !in selectedSources }.sumOf { it.count }
        }
}

enum class NetworkReadStatus { LOADING, FAILED, READY }

/** 仅由主线程操作。延迟恢复期间只保留最后一次主动提交，不缓存重试、测速或任何传输对象。 */
internal class NetworkGate(
    private val state: MutableStateFlow<UiState>,
    private val cancelRequests: () -> Unit,
    private val save: suspend (AppPrefs) -> Unit,
) {
    private var pending: (() -> Unit)? = null
    private var reading = false
    private var revision = 0L

    private fun notice(message: String) = state.update { it.copy(snackbarMessage = message) }

    suspend fun restore(load: suspend () -> PrefsLoadResult) {
        if (reading || state.value.networkRead == NetworkReadStatus.READY) return
        reading = true
        state.update { it.copy(networkRead = NetworkReadStatus.LOADING) }
        val restored = try {
            load().takeIf { it.healthy }?.prefs
        } catch (cancelled: CancellationException) {
            cancelQueued()
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            reading = false
        }
        val submit = pending
        pending = null
        state.update { current ->
            if (restored == null) current.copy(networkRead = NetworkReadStatus.FAILED, searchQueued = false)
            else current.copy(
                networkRead = NetworkReadStatus.READY,
                searchQueued = false,
                prefs = restored,
                sortField = if (!current.hasSearched) restored.defaultSort else current.sortField,
                sortOrder = if (!current.hasSearched) restored.defaultOrder else current.sortOrder,
                matchMode = restored.defaultMatchMode,
            )
        }
        // 读取失败或旧代理无效时丢弃请求。修正或重读后仍须用户重新提交。
        if (state.value.networkIssue == null) submit?.invoke()
    }

    fun submit(action: () -> Unit) {
        if (state.value.networkRead == NetworkReadStatus.LOADING) {
            pending = action
            state.update { it.copy(searchQueued = true) }
        } else if (requireReady()) action()
    }

    fun cancelQueued() {
        pending = null
        if (state.value.searchQueued) state.update { it.copy(searchQueued = false) }
    }

    fun requireReady(): Boolean {
        val issue = state.value.networkIssue ?: return true
        notice(issue)
        return false
    }

    /** 先推进代次，再取消实际调用。旧测速即使忽略取消，也不能改写新进度或提示。 */
    fun invalidate(retainEnabled: Set<String> = emptySet()) {
        revision++
        cancelQueued()
        cancelRequests()
        state.update { current ->
            current.copy(
                healthLoading = false,
                healthResults = HealthResultList(current.healthResults.filter { it.id in retainEnabled }),
            )
        }
    }

    fun editProxy(value: String) {
        val current = state.value
        if (current.networkRead != NetworkReadStatus.READY || current.proxySaving) return
        val draft = value.takeUnless { it == current.prefs.proxyUrl }
        if (draft == current.proxyDraft) return
        if (current.proxyDraft == null) invalidate()
        state.update { it.copy(proxyDraft = draft) }
    }

    fun discardProxy() {
        if (!state.value.proxySaving) state.update { it.copy(proxyDraft = null) }
    }

    suspend fun applyProxy(clear: Boolean) {
        val current = state.value
        if (current.networkRead != NetworkReadStatus.READY || current.proxySaving) return
        val value = if (clear) "" else current.proxyDraft ?: return
        if (!clear && (value.isEmpty() || !BtRepository.isValidProxy(value))) {
            notice(if (value.isEmpty()) "请明确选择清除代理" else BtRepository.proxyError(value))
            return
        }
        if (value == current.prefs.proxyUrl) {
            discardProxy()
            return
        }
        invalidate()
        state.update { it.copy(proxySaving = true, proxyDraft = value) }
        val next = current.prefs.copy(proxyUrl = value)
        try {
            save(next)
        } catch (cancelled: CancellationException) {
            state.update { it.copy(proxySaving = false) }
            throw cancelled
        } catch (_: Exception) {
            state.update { it.copy(proxySaving = false, snackbarMessage = "代理未保存，联网已暂停，请重试或放弃修改") }
            return
        }
        state.update { it.copy(
            prefs = next, proxySaving = false, proxyDraft = null,
            snackbarMessage = if (clear) "代理已清除" else "代理已应用",
        ) }
    }

    /** 非空快照代表一次明确的复测，旧界面回调绝不能退化成全测。 */
    suspend fun checkHealth(
        failedSnapshot: HealthResultList? = null,
        probe: suspend (AppPrefs) -> List<HealthResult>,
    ) {
        val before = state.value
        if (before.healthLoading || !requireReady()) return
        if (failedSnapshot != null && failedSnapshot !== before.healthResults) return
        val prefs = before.prefs
        val summary = HealthSummary(prefs.enabledSources, before.healthResults)
        val targets = if (failedSnapshot == null) summary.enabledIds else summary.failedIds
        if (targets.isEmpty()) {
            notice(if (failedSnapshot == null) "请先启用至少一个搜索来源" else "当前没有需要复测的异常来源")
            return
        }
        val id = revision
        state.update { it.copy(healthLoading = true) }
        try {
            // 只收窄本次探测，不修改真实来源配置、关键词或搜索任务。
            val results = probe(prefs.copy(enabledSources = targets))
            currentCoroutineContext().ensureActive()
            if (id != revision) return
            val merged = summary.merge(targets, results)
            val received = results.map { it.id }.intersect(targets).size
            val action = if (failedSnapshot == null) "测速" else "复测"
            val message = if (received < targets.size) {
                "${action}未完成，收到 $received/${targets.size} 个结果，未返回的来源保留原记录"
            } else {
                "${action}完成：${merged.count { it.ok }}/${summary.enabledIds.size} 个来源可用"
            }
            state.update { it.copy(healthResults = merged, healthLoading = false, snackbarMessage = message) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (id == revision) notice("测速失败，请检查网络设置后重试")
        } finally {
            if (id == revision && state.value.healthLoading) state.update { it.copy(healthLoading = false) }
        }
    }
}

/**
 * 只在主线程接收操作。已确认的收藏一直是界面、导出和后续操作的基线。
 * 一次只保留一个待提交快照，随 ViewModel 销毁，不在后台或重启后重放。
 */
internal class FavoritesWriter(
    private val state: MutableStateFlow<UiState>,
    private val scope: CoroutineScope,
    private val save: suspend (FavoritesEdit) -> FavoritesCommit?,
) {
    private class Change(
        val edit: FavoritesEdit,
        val readId: Long,
        val action: String,
        val selection: Set<String>,
        val query: String,
    )

    private var pending: Change? = null
    private var reviewing: FavoriteImportPlan? = null

    /** 同进程其它窗口可实时更新，迟到的旧版本不能覆盖较新的提交。 */
    fun accept(snapshot: FavoritesSnapshot?) {
        state.update { current ->
            when {
                current.favoritesReadStatus != FavoritesReadStatus.READY -> current
                snapshot == null -> current.copy(favoritesReadStatus = FavoritesReadStatus.CHANGED)
                snapshot.revision < current.favoritesRevision -> current
                else -> current.copy(favorites = snapshot.items, favoritesRevision = snapshot.revision)
            }
        }
    }

    /** 星标的方向由用户看见的那一帧决定，迟到或重复的取消不能反向新增。 */
    fun toggle(item: BtItem, displayed: FavoritesSnapshot = state.value.favoritesSnapshot): Job? {
        if (!state.value.canEditFavorites) return null
        val key = item.canonicalKey()
        val original = displayed.items
        val conflicts = HashAndFormat.conflictingHybrids(original + item)
        if (item.identity.conflict || item in conflicts) {
            state.update { it.copy(snackbarMessage = HashAndFormat.IDENTITY_CONFLICT + "，未加入收藏") }
            return null
        }
        val removed = original.filter { it !in conflicts && it.canonicalKey() == key }
        return if (removed.isNotEmpty()) {
            submit(FavoritesEdit(displayed, FavoriteAction.UNSTAR, removed), "取消收藏")
        } else {
            submit(FavoritesEdit(displayed, FavoriteAction.STAR, listOf(item.checked())), "加入收藏")
        }
    }

    /** 从收藏原件移除用户点中的单条记录，不能用冲突候选的任意一个 hash 删除别的条目。 */
    fun removeOriginal(original: BtItem): Job? =
        submit(FavoritesEdit(state.value.favoritesSnapshot, FavoriteAction.REMOVE_ORIGINAL, listOf(original)), "取消收藏")

    fun add(
        items: List<BtItem>,
        importing: Boolean,
        opened: FavoritesSnapshot = state.value.favoritesSnapshot,
        reading: FavoritesSnapshot = opened,
    ): Job? {
        val current = state.value
        if (!current.canEditFavorites || items.isEmpty()) return null
        val plan = FavoritesTransferPolicy.plan(
            FavoriteImportRows(items), current.favoritesSnapshot, opened, reading, importing,
        )
        if (importing) return offerImport(plan)
        val rejected = plan.preview.conflicts
        if (plan.items.isEmpty()) {
            val message = if (rejected > 0) "未新增收藏，已跳过 $rejected 条资源标识冲突记录" else "所选条目已在收藏夹中"
            state.update { it.copy(snackbarMessage = message) }
            return null
        }
        val edit = FavoritesEdit(current.favoritesSnapshot, FavoriteAction.BATCH, plan.items, rejected, plan.preview.duplicates)
        return submit(edit, "批量收藏 ${plan.items.size} 条", current.selectedKeys)
    }

    fun offerImport(plan: FavoriteImportPlan): Job? {
        val current = state.value
        if (!current.canEditFavorites || reviewing != null) return null
        val preview = plan.preview
        if (plan.items.isEmpty()) {
            state.update { it.copy(snackbarMessage = preview.summary()) }
            return null
        }
        if (!preview.needsConfirmation) return saveImport(plan)
        reviewing = plan
        state.update { it.copy(favoritesImportPreview = preview) }
        return null
    }

    fun finishImport(preview: FavoriteImportPreview, confirmed: Boolean): Job? {
        val plan = reviewing?.takeIf { it.preview === preview } ?: return null
        reviewing = null
        state.update { it.copy(favoritesImportPreview = null) }
        if (!confirmed) return null
        val current = state.value
        if (!current.canEditFavorites || current.favoritesSnapshot != plan.original) {
            state.update { it.copy(snackbarMessage = "收藏已变化，未导入，请重新选择备份文件") }
            return null
        }
        return saveImport(plan)
    }

    private fun saveImport(plan: FavoriteImportPlan): Job? {
        val preview = plan.preview
        val edit = FavoritesEdit(
            plan.original, FavoriteAction.IMPORT, plan.items, preview.conflicts, preview.duplicates,
            reviewed = preview.takeIf { it.needsConfirmation },
        )
        return submit(edit, "导入 ${plan.items.size} 条收藏")
    }

    fun remove(keys: Set<String>): Job? {
        val current = state.value
        if (!current.canEditFavorites) return null
        val targets = keys.mapNotNull { it.trim().takeIf { k -> k.isNotBlank() } }.toSet()
        if (targets.isEmpty()) return null
        val conflicts = HashAndFormat.conflictingHybrids(current.favorites)
        val removed = current.favorites.filter { it !in conflicts && it.canonicalKey() in targets }
        if (removed.isEmpty()) {
            state.update { it.copy(snackbarMessage = "所选条目不在收藏夹中，请刷新列表") }
            return null
        }
        return submit(FavoritesEdit(current.favoritesSnapshot, FavoriteAction.REMOVE_BATCH, removed), "移除 ${removed.size} 条收藏")
    }

    fun clear(confirmed: FavoritesSnapshot = state.value.favoritesSnapshot): Job? {
        if (confirmed.items.isEmpty()) return null
        return submit(FavoritesEdit(confirmed, FavoriteAction.CLEAR), "清空 ${confirmed.items.size} 条收藏")
    }

    private fun submit(
        edit: FavoritesEdit,
        action: String,
        selection: Set<String> = emptySet(),
    ): Job? {
        val current = state.value
        if (!current.canEditFavorites || pending != null) return null
        if (edit.targets.any { !it.hasFavoriteFields() }) {
            state.update { it.copy(snackbarMessage = "收藏记录不完整，未修改本机收藏") }
            return null
        }
        val change = Change(edit, current.favoritesReadId, action, selection, current.activeQuery)
        pending = change
        return write(change)
    }

    fun retry(): Job? {
        val change = pending ?: return null
        val current = state.value
        if (current.favoritesWriteBusy || current.favoritesWriteError == null) return null
        if (!current.favoritesReady || current.favoritesReadId != change.readId || current.favoritesSnapshot != change.edit.expected) {
            discard()
            state.update { it.copy(snackbarMessage = "收藏原件已变动，未重试，请重新确认") }
            return null
        }
        return write(change, strict = true)
    }

    fun discard() {
        if (state.value.favoritesWriteBusy || pending == null) return
        pending = null
        state.update { it.copy(favoritesWriteError = null) }
    }

    private fun write(change: Change, strict: Boolean = false): Job {
        state.update { it.copy(favoritesWriteBusy = true, favoritesWriteError = null) }
        return scope.launch {
            val result = try {
                save(change.edit.copy(strict = strict))
            } catch (cancelled: CancellationException) {
                pending = null
                state.update { it.copy(favoritesWriteBusy = false) }
                throw cancelled
            } catch (_: Exception) {
                state.update {
                    it.copy(
                        favoritesWriteBusy = false,
                        favoritesWriteError = "“${change.action}”未能写入本机。请检查剩余空间和写入权限，再重试保存。放弃后保留原有收藏。",
                    )
                }
                return@launch
            }
            pending = null
            state.update { latest ->
                if (result == null || latest.favoritesReadStatus != FavoritesReadStatus.READY) {
                    latest.copy(
                        favoritesWriteBusy = false,
                        favoritesReadStatus = FavoritesReadStatus.CHANGED,
                        snackbarMessage = "收藏原件已变动，请到收藏页重新读取后再操作",
                    )
                } else {
                    val sameBatch = result.changed && change.selection.isNotEmpty() && latest.activeQuery == change.query &&
                        latest.selectedKeys == change.selection
                    val snapshot = if (result.snapshot.revision < latest.favoritesRevision) latest.favoritesSnapshot else result.snapshot
                    latest.copy(
                        favorites = snapshot.items,
                        favoritesRevision = snapshot.revision,
                        favoritesWriteBusy = false,
                        selectedKeys = if (sameBatch) emptySet() else latest.selectedKeys,
                        snackbarMessage = if (result.review == null) result.message else null,
                    )
                }
            }
            result?.review?.let { offerImport(it) }
        }
    }
}

internal class FavoriteTagWriter(
    private val state: MutableStateFlow<UiState>,
    private val scope: CoroutineScope,
    private val commit: suspend (FavoriteTagChange) -> FavoriteTagCommit,
) {
    private val writes = Mutex()

    fun accept(snapshot: FavoriteTagsSnapshot?, message: String? = null) {
        state.update { current ->
            when {
                snapshot == null -> current.copy(favoriteTagsReadFailed = true)
                snapshot.revision < current.favoriteTagsRevision -> current
                else -> current.copy(
                    favoriteTags = snapshot.tags,
                    favoriteTagsRevision = snapshot.revision,
                    favoriteTagsAddedAt = snapshot.addedAt,
                    favoriteTagsReadFailed = false,
                    snackbarMessage = message ?: current.snackbarMessage,
                )
            }
        }
    }

    fun submit(change: FavoriteTagChange): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        writes.withLock {
            try {
                val result = commit(change)
                accept(result.snapshot, result.message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.update { it.copy(snackbarMessage = "未保存收藏标签，请检查本机存储后重试") }
            }
        }
    }
}

/** 由主线程按点击顺序入队。事务处理最新原件，较晚返回的旧快照不能覆盖已观察到的新版本。 */
internal class HistoryWriter(
    private val state: MutableStateFlow<UiState>,
    private val scope: CoroutineScope,
    private val commit: suspend (HistoryChange) -> HistoryCommit,
) {
    private val writes = Mutex()

    fun accept(snapshot: HistorySnapshot?, message: String? = null) {
        state.update { current ->
            when {
                snapshot == null -> current.copy(historyReadFailed = true)
                snapshot.revision < current.historyRevision -> current
                else -> current.copy(
                    history = snapshot.recent,
                    pinnedHistory = snapshot.pinned,
                    historyRevision = snapshot.revision,
                    historyReadFailed = false,
                    snackbarMessage = message ?: current.snackbarMessage,
                )
            }
        }
    }

    fun submit(change: HistoryChange): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        writes.withLock {
            try {
                val result = commit(change)
                accept(result.snapshot, result.message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.update { it.copy(snackbarMessage = "最近搜索未能保存，请重新读取后再试", historyReadFailed = true) }
            }
        }
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val store = PrefsStore(application)
    private val preferenceWriter = PreferenceWriter(store::savePrefs, ::showMessage)
    private val repository = BtRepository()

    private val _state = MutableStateFlow(UiState())
    private val favoritesWriter = FavoritesWriter(_state, viewModelScope, store::saveFavorites)
    private var favoritesObserver: Job? = null
    private val favoriteTagWriter = FavoriteTagWriter(_state, viewModelScope, store::editFavoriteTag)
    private var favoriteTagsObserver: Job? = null
    private val historyWriter = HistoryWriter(_state, viewModelScope, store::editHistory)
    private var historyObserver: Job? = null
    private val network = NetworkGate(_state, ::cancelNetworkRequests, store::savePrefs)
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** 本轮搜索各来源的原始结果（按来源 id），并发安全；合并池由它派生。 */
    private val perSource = ConcurrentHashMap<String, List<BtItem>>()

    /** 保留给界面滚动状态回调的兼容标记（阶段 39 起置顶与已下滑都冻结可见列表，点击置顶胶囊才应用 pending）。 */
    private var userPinnedAtTop: Boolean = true

    private var searchJob: Job? = null
    private var prefsRestartJob: Job? = null
    private var healthJob: Job? = null
    private var streamRebuildJob: Job? = null
    private var streamRebuildToken: Long = -1L
    private val auxiliaryJobs = mutableListOf<Job>()

    /**
     * 阶段 24：所有来源请求共用的并发闸门。
     * 正常搜索（launchSearch）、单源重试（retrySource / ensureSourceFetched）与批量重试（retryFailedSources）
     * 必须共用同一个实例；每次搜索各自 new 一个 Semaphore 会让不同批次叠加，超过 [MAX_CONCURRENT_SOURCES]。
     */
    private val sourceFetchSemaphore = Semaphore(MAX_CONCURRENT_SOURCES)

    /** 流式 rebuild 代次/脏标记协调器：隔离过期后台结果并避免计算期间新到来源被漏掉。 */
    private val rebuildCoordinator = StreamRebuildCoordinator()

    /** 代际令牌：每次新搜索/取消/回首页都会自增，旧任务回写被丢弃。 */
    private val searchToken: Long get() = rebuildCoordinator.currentToken()

    private var originalFavorites: String? = null
    private var grabbedTouched = false

    private val validSourceIds: Set<String> = ALL_SOURCES.map { it.id }.toSet()

    // 收藏 JSON 使用统一的有界传输策略。

    init {
        viewModelScope.launch {
            store.corruptWarningFlow.collect { warning ->
                showMessage(warning)
            }
        }
        retryHistoryRead()
        retryFavoriteTagsRead()
        // 普通偏好只读一次。最近及置顶搜索持续订阅，接收同一进程其他窗口的变化。
        viewModelScope.launch {
            val loadedPrefsResult = try {
                store.prefsLoadFlow.first()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PrefsLoadResult(AppPrefs(), healthy = false)
            }
            readFavorites(_state.value.favoritesReadId)
            val loadedFilters = runCatching { store.savedFiltersFlow.first() }.getOrNull()
            val loadedGrabbed = runCatching { store.grabbedFlow.first() }.getOrNull()
            _state.update { s ->
                s.copy(
                    savedFilters = loadedFilters.orEmpty(),
                    savedFilterError = if (loadedFilters == null) "读取常用筛选失败，可稍后重试" else null,
                    grabbedKeys = if (!grabbedTouched && loadedGrabbed != null) loadedGrabbed.toSet() else s.grabbedKeys,
                )
            }
            // 仅在内存中做兼容迁移，不能因为读取或迁移而覆盖旧的来源与代理原件。
            network.restore { loadedPrefsResult }
            // 首次恢复流程结束（成功或失败）：界面据此区分「尚未加载」与「确实为空」。
            _state.update { s -> if (s.initialLoadDone) s else s.copy(initialLoadDone = true) }
        }
    }

    /* =============================================================================================
     * 查询输入与搜索
     * =========================================================================================== */

    fun onQueryChange(v: String) {
        _state.update { it.copy(query = SearchInputPolicy.normalizeQueryInput(v)) }
    }

    /**
     * 发起搜索。
     * - kwOverride 为空时使用输入框当前内容；
     * - sourceOverride 为空时沿用当前来源范围：多选/单选集合非空则只搜所选来源，
     *   否则（selectedSource 为 "all"）搜全部启用源。
     * 每个来源并发流式拉取，完成一个立即回填 sourceStatuses / mergedPool / visibleItems。
     */
    fun startSearch(kwOverride: String? = null, sourceOverride: String? = null) {
        val s = _state.value
        val keyword = SearchInputPolicy.normalizeQuery(kwOverride ?: s.query)
        if (keyword.isEmpty()) {
            showMessage("请输入搜索关键词")
            return
        }
        val targetSource = SearchInputPolicy.normalizeTargetSource(sourceOverride ?: s.selectedSource, validSourceIds)
        if (s.networkRead == NetworkReadStatus.LOADING && kwOverride != null) onQueryChange(keyword)
        network.submit {
            launchSearch(
                keyword = keyword,
                targetSource = targetSource,
                setQueryField = true,
                recordHistory = true,
            )
        }
    }

    /** 用当前 activeQuery + 当前来源范围/排序来源重新搜索（筛选模式或启用源变化时调用）。 */
    private fun restartForCurrentQuery() {
        val s = _state.value
        val keyword = SearchInputPolicy.normalizeQuery(s.activeQuery)
        if (keyword.isEmpty()) return
        // 多选集合非空时沿用所选来源（单选同样走 multi 分支，按其集合精确拉取）；
        // 否则沿用旧的 selectedSource 语义。
        val targetSource = when {
            s.selectedSources.isNotEmpty() -> "multi"
            s.selectedSource == "all" || s.selectedSource in validSourceIds -> s.selectedSource
            else -> "all"
        }
        launchSearch(
            keyword = keyword,
            targetSource = targetSource,
            setQueryField = false,
            recordHistory = false,
        )
    }

    private fun launchSearch(
        keyword: String,
        targetSource: String,
        setQueryField: Boolean,
        recordHistory: Boolean,
    ) {
        if (!network.requireReady()) return
        userPinnedAtTop = true
        val s = _state.value
        val prefs = s.prefs
        val enabledIds = ALL_SOURCES.filter { it.id in prefs.enabledSources }.map { it.id }
        val requested = targetSource.trim()
        val explicitSingle = requested != "all" && requested != "multi" && requested in validSourceIds
        // 本次请求实际覆盖的来源（按 ALL_SOURCES 顺序）及搜索后同步的选中集合。
        val selectedIds = when {
            requested == "multi" -> ALL_SOURCES.filter { it.id in s.selectedSources && (s.selectedSources.size == 1 || it.id in prefs.enabledSources) }.map { it.id }
            explicitSingle -> listOf(requested)
            else -> emptyList()
        }
        val selectedCoversAll = requested == "multi" && selectedIds.size >= ALL_SOURCES.size
        val targets: List<String> = when {
            explicitSingle -> listOf(requested)
            requested == "multi" && selectedIds.isNotEmpty() && !selectedCoversAll -> selectedIds
            else -> enabledIds // "all"、无有效多选集合、或选择覆盖全部源时，等价于全部启用源
        }
        val nextSelectedSources: Set<String> = when {
            explicitSingle -> setOf(requested)
            requested == "multi" && selectedIds.isNotEmpty() && !selectedCoversAll -> selectedIds.toSet()
            else -> emptySet()
        }

        // 取消上一轮搜索与挂起的重试/延时重启，并通过令牌使旧结果失效。
        // 阶段 21（审计次级）：必须先做这一步再判断 targets 是否为空——用户把来源全部停用后，
        // 400ms 去抖重启会命中空 targets；若先 return，旧 searchJob 仍会在飞并继续回写旧 token 的结果/loading。
        searchJob?.cancel()
        searchJob = null
        prefsRestartJob?.cancel()
        prefsRestartJob = null
        streamRebuildJob?.cancel()
        streamRebuildJob = null
        streamRebuildToken = -1L
        cancelAuxiliaryJobs()
        val token = rebuildCoordinator.onNewSearchOrReset()
        perSource.clear()

        if (targets.isEmpty()) {
            // 没有任何可搜索来源：旧任务已取消、令牌已推进、perSource 已清空。这里清空旧 sourceStatuses（含 LOADING）
            // 与旧结果池，避免旧 loading 卡住或继续展示已停用来源的旧结果，再提示启用来源。
            _state.update { cur ->
                cur.forSearchSubmission(setQueryField).afterEmptyTargetsLaunch(
                    keyword = keyword,
                    setQueryField = setQueryField,
                    nextSelectedSources = nextSelectedSources,
                )
            }
            showMessage("请先在设置中启用至少一个搜索来源")
            return
        }

        val statuses = targets.map { id ->
            SourceStatus(id = id, label = labelOf(id), state = SourceLoadState.LOADING)
        }

        _state.update { cur ->
            cur.forSearchSubmission(setQueryField).copy(
                query = if (setQueryField) keyword else cur.query,
                activeQuery = keyword,
                selectedSource = selectedSourceOf(nextSelectedSources),
                selectedSources = nextSelectedSources,
                hasSearched = true,
                sourceStatuses = statuses,
                retryFallbacks = emptyMap(),
                activeRetryIds = emptySet(),
                mergedPool = emptyList(),
                visibleItems = emptyList(),
                pendingNewCount = 0,
                totalPoolCount = 0,
                selectedKeys = emptySet(),
            )
        }
        if (recordHistory) addHistoryInternal(keyword)

        // 原始候选池统一按 BROAD 拉取保留全量，精准/广泛模式在 filterVisible 中毫秒级本地无损派生切换。
        val mode = MatchMode.BROAD
        val mirrors = prefs.clmMirrors
        val proxyUrl = prefs.proxyUrl
        searchJob = viewModelScope.launch {
            // supervisorScope：单个来源失败不取消其它来源的并发流式拉取；
            // 共享 sourceFetchSemaphore 限制正常搜索 + 单源重试 + 批量重试合计同时在飞请求数。
            supervisorScope {
                targets.forEach { id ->
                    launch {
                        sourceFetchSemaphore.withPermit {
                            fetchSource(token, id, keyword, mode, mirrors, proxyUrl)
                        }
                    }
                }
            }
        }
    }

    /** 拉取单个来源并把结果流式回填到状态。 */
    private suspend fun fetchSource(
        token: Long,
        sourceId: String,
        keyword: String,
        mode: MatchMode,
        mirrors: String,
        proxyUrl: String,
    ) {
        if (token != searchToken || _state.value.networkIssue != null) return
        _state.update { it.withSourcePermit(sourceId) }
        val startedAt = SystemClock.elapsedRealtime()
        try {
            val items = withTimeoutOrNull(SOURCE_TIMEOUT_MS) {
                // 阶段 15：429/503/504 首次失败后退避重试一次；整个「含重试」的调用仍受 14s 总超时约束，
                // 超时返回 null（下方按「请求超时」展示），取消时 CancellationException 原样向上传播。
                NetworkPolicy.withOneRetry {
                    if (token != searchToken || _state.value.networkIssue != null) throw CancellationException("网络设置已变更")
                    repository.searchSource(sourceId, keyword, mode, mirrors, proxyUrl)
                }
            }
            if (token != searchToken) return
            if (items == null) {
                applySourceStatus(
                    token = token,
                    sourceId = sourceId,
                    newState = SourceLoadState.ERROR,
                    count = 0,
                    latencyMs = SystemClock.elapsedRealtime() - startedAt,
                    error = "请求超时",
                )
                return
            }
            val partial = items.missingPages.isNotEmpty()
            val rows = if (partial && _state.value.retryFallbacks[sourceId]?.state == SourceLoadState.PARTIAL) {
                ClmMultiPagePolicy.mergePages(listOf(items.rows, perSource[sourceId].orEmpty()))
            } else items.rows
            perSource[sourceId] = rows
            applySourceStatus(
                token = token,
                sourceId = sourceId,
                newState = if (partial) SourceLoadState.PARTIAL else SourceLoadState.OK,
                count = rows.size,
                latencyMs = SystemClock.elapsedRealtime() - startedAt,
                error = if (partial) "第 ${items.missingPages.joinToString("、")} 页未取回，已保留 ${rows.size} 条" else "",
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (token != searchToken) return
            // 原始网络异常可能含连接地址或凭据，不写入日志和用户提示。
            Log.w(LOG_TAG, "source $sourceId failed: ${e.javaClass.name}")
            applySourceStatus(
                token = token,
                sourceId = sourceId,
                newState = SourceLoadState.ERROR,
                count = 0,
                latencyMs = SystemClock.elapsedRealtime() - startedAt,
                error = NetworkPolicy.friendlyExceptionMessage(
                    e,
                    proxyConfigured = BtRepository.parseProxy(proxyUrl) != null,
                ),
            )
        }
    }

    private fun applySourceStatus(
        token: Long,
        sourceId: String,
        newState: SourceLoadState,
        count: Int,
        latencyMs: Long?,
        error: String,
    ) {
        if (token != searchToken) return
        // 只有同一查询的部分结果可在重试失败后保留，普通失败仍清空旧数据。
        val retained = newState == SourceLoadState.ERROR &&
            _state.value.retryFallbacks[sourceId]?.state == SourceLoadState.PARTIAL &&
            !perSource[sourceId].isNullOrEmpty()
        if (newState == SourceLoadState.ERROR && !retained) perSource.remove(sourceId)
        val newItems = perSource[sourceId].orEmpty()
        val state = if (retained) SourceLoadState.PARTIAL else newState
        val warning = if (retained) "重试失败（$error），保留上次 ${newItems.size} 条" else error
        applySourceResult(token, sourceId, state, newItems, latencyMs, warning)
    }

    /**
     * 来源完成（成功/失败）后的统一回填：流式追加状态机。
     * - 始终先更新 sourceStatuses（perSource 已由调用方写入/清空）；
     * - 阶段107：列表为空（首批结果）时由后台 rebuild 直接呈现；列表非空时保留已有 visibleItems 顺序，
     *   新到来源批次按当前排序整理后追加在后面（不再冻结页面、不再累计 pendingNewCount/显示置顶胶囊）；
     * - 整轮搜索结束后统一应用最终排序/筛选结果（见 [commitFrozenStreamResults]）。
     */
    private fun applySourceResult(
        token: Long,
        sourceId: String,
        newState: SourceLoadState,
        newItems: List<BtItem>,
        latencyMs: Long?,
        error: String,
    ) {
        if (token != searchToken) return
        _state.update { cur ->
            val exists = cur.sourceStatuses.any { it.id == sourceId }
            val newStatuses = if (exists) {
                cur.sourceStatuses.map { st ->
                    if (st.id == sourceId) {
                        st.copy(state = newState, count = newItems.size, latencyMs = latencyMs, error = error)
                    } else {
                        st
                    }
                }
            } else {
                cur.sourceStatuses + SourceStatus(
                    id = sourceId,
                    label = labelOf(sourceId),
                    state = newState,
                    count = newItems.size,
                    latencyMs = latencyMs,
                    error = error,
                )
            }
            // 来源状态立即更新（来源条/进度响应迅速）；合并排序过滤做 80ms 尾沿合并，避免 22 源密集返回时主线程连续全量重排。
            cur.withCompletedSource(sourceId, newStatuses)
        }
        scheduleStreamRebuild()
    }

    /**
     * 流式结果到达后的轻量重建：
     * - 80ms 内多次到达只做一次后台 rebuild，使用不可变输入快照并在 Default 线程纯函数计算；
     * - 通过 [rebuildCoordinator] 维护代次与脏标记：计算期间若新来源到达，本轮结束后自动用最新快照补跑；
     * - 提交阶段校验 searchToken 与 generation，仅回写派生字段并基于最新 `cur.selectedKeys` 裁剪，
     *   绝不覆盖新的筛选/排序/收藏/历史/来源进度/提示消息或并发勾选。
     */
    private fun scheduleStreamRebuild() {
        val token = searchToken
        rebuildCoordinator.markDirty()
        val runId = rebuildCoordinator.tryStartRun() ?: return
        streamRebuildToken = token
        streamRebuildJob = viewModelScope.launch {
            try {
                var waitDebounce = true
                while (true) {
                    if (waitDebounce) {
                        delay(STREAM_REBUILD_DEBOUNCE_MS)
                        waitDebounce = false
                    }
                    if (token != searchToken) break
                    val snapshot = captureRebuildSnapshot(token)
                    val computed = withContext(Dispatchers.Default) {
                        computeStreamRebuild(snapshot)
                    }
                    if (token != searchToken) break
                    _state.update { cur ->
                        // 阶段107：流式期间已有结果保持原位，新来源批次追加在后面，不显示点击置顶胶囊；完成后应用最终排序。
                        commitFrozenStreamResults(cur, computed, rebuildCoordinator) ?: cur
                    }
                    if (!rebuildCoordinator.shouldRerunAfterAttempt(token, runId)) {
                        break
                    }
                }
            } finally {
                rebuildCoordinator.finishRun(runId)
                if (streamRebuildToken == token) streamRebuildJob = null
            }
        }
    }

    /** 取消进行中的搜索，保留已返回的部分结果。 */
    fun cancelSearch() {
        val hadLoading = _state.value.isLoading || _state.value.searchQueued
        network.cancelQueued()
        val pendingRebuild = streamRebuildJob?.isActive == true
        rebuildCoordinator.onNewSearchOrReset()
        searchJob?.cancel()
        searchJob = null
        prefsRestartJob?.cancel()
        streamRebuildJob?.cancel()
        streamRebuildJob = null
        streamRebuildToken = -1L
        cancelAuxiliaryJobs()
        _state.update { s -> s.afterSearchStop(pendingRebuild, ::rebuild) }
        if (hadLoading) showMessage("已取消搜索")
    }

    /** 仅重试单个失败来源，不打断其它来源/已有结果。 */
    fun retrySource(sourceId: String) {
        if (!network.requireReady()) return
        val id = sourceId.trim()
        if (id !in validSourceIds) return
        val s = _state.value
        if (!s.hasSearched || s.activeQuery.isBlank()) {
            if (s.query.isNotBlank()) {
                startSearch(sourceOverride = id)
            } else {
                showMessage("请先输入关键词开始搜索")
            }
            return
        }
        // 已在加载的来源不重复发起（重复点击/并发入口不叠加同源请求）。
        if (s.sourceStatuses.any { it.id == id && it.state == SourceLoadState.LOADING }) return
        val keyword = s.activeQuery.trim()
        val token = searchToken
        // 清理已完成的辅助任务，避免列表无限增长。
        auxiliaryJobs.removeAll { it.isCompleted }

        _state.update { cur ->
            val exists = cur.sourceStatuses.any { it.id == id }
            val newStatuses = if (exists) {
                cur.sourceStatuses.map { st ->
                    if (st.id == id) {
                        st.copy(state = SourceLoadState.LOADING, count = 0, latencyMs = null, error = "")
                    } else {
                        st
                    }
                }
            } else {
                cur.sourceStatuses + SourceStatus(id = id, label = labelOf(id), state = SourceLoadState.LOADING)
            }
            cur.withRetryStatuses(newStatuses)
        }

        val mode = MatchMode.BROAD
        val mirrors = _state.value.prefs.clmMirrors
        val proxyUrl = _state.value.prefs.proxyUrl
        val job = viewModelScope.launch {
            if (token != searchToken) return@launch
            sourceFetchSemaphore.withPermit {
                fetchSource(token, id, keyword, mode, mirrors, proxyUrl)
            }
        }
        auxiliaryJobs.add(job)
    }

    /** 重试当前所有处于 ERROR 状态的来源；没有失败源时直接返回。 */
    fun retryFailedSources() {
        if (!network.requireReady()) return
        // 先按 sourceStatuses 原顺序快照全部 ERROR 来源；没有失败源时不做任何事。
        val s = _state.value
        val failedIds = RetryBatchPolicy.failedSourceIds(s.sourceStatuses)
            .filter { it in s.prefs.enabledSources || s.selectedSources == setOf(it) }
        if (failedIds.isEmpty()) return
        // 前置条件与 retrySource 保持一致：无生效搜索时按当前输入重新发起搜索，没有关键词则提示。
        if (!s.hasSearched || s.activeQuery.isBlank()) {
            if (s.query.isNotBlank()) {
                startSearch(sourceOverride = "all")
            } else {
                showMessage("请先输入关键词开始搜索")
            }
            return
        }
        val keyword = s.activeQuery.trim()
        val token = searchToken
        // 清理已完成的辅助任务，避免列表无限增长；整批只登记一个父 Job。
        auxiliaryJobs.removeAll { it.isCompleted }

        // 一次更新全部失败源的进度，待 fetchSource 回填或清空对应结果后再走流式提交。
        _state.update { cur ->
            val newStatuses = RetryBatchPolicy.markLoading(cur.sourceStatuses, failedIds, ::labelOf)
            cur.withRetryStatuses(newStatuses)
        }

        val mode = MatchMode.BROAD
        val prefs = _state.value.prefs
        val mirrors = prefs.clmMirrors
        val proxyUrl = prefs.proxyUrl
        val job = viewModelScope.launch {
            // 旧批次/已取消搜索的令牌失效后不再启动新请求。
            if (token != searchToken) return@launch
            // supervisorScope：单个来源失败/超时不会取消同批其它来源；
            // 每个来源仍经共享 sourceFetchSemaphore 限流，与正常搜索/单源重试合计不超过 10 路。
            supervisorScope {
                failedIds.forEach { id ->
                    launch {
                        sourceFetchSemaphore.withPermit {
                            fetchSource(token, id, keyword, mode, mirrors, proxyUrl)
                        }
                    }
                }
            }
        }
        auxiliaryJobs.add(job)
    }

    /** 返回首页（清空当前搜索与结果，保留收藏/历史/取用/设置）。 */
    fun goHome() {
        network.cancelQueued()
        rebuildCoordinator.onNewSearchOrReset()
        searchJob?.cancel()
        searchJob = null
        prefsRestartJob?.cancel()
        streamRebuildJob?.cancel()
        streamRebuildJob = null
        streamRebuildToken = -1L
        cancelAuxiliaryJobs()
        perSource.clear()
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.clearedForHome()) }
    }

    /**
     * 切换来源芯片（兼容旧入口）：
     * - `"all"` → [clearSelectedSources]（回到全部源）；
     * - 具体来源 id → [selectOnlySource]（单选该源，本地零等待过滤，必要时静默补查）。
     * 多选请使用 [toggleSelectedSource]。
     */
    fun selectSource(src: String) {
        val target = src.trim()
        if (target == "all") {
            clearSelectedSources()
        } else {
            selectOnlySource(target)
        }
    }

    /**
     * 多选搜索源状态机（芯片点击）：
     * - 当前为「全部源」（集合空）→ 选中该源（单选）；
     * - 已选中该源 → 移除；移除后集合为空即自然回到「全部源」；
     * - 未选中该源 → 加入；加入后若覆盖全部 [ALL_SOURCES] 则归一为「全部源」（空集）。
     * 全程本地过滤零等待（仅当新勾选的源尚未拉取过、且有当前搜索词、且不在加载中时静默补查该源）。
     */
    fun toggleSelectedSource(sourceId: String) {
        val id = sourceId.trim()
        if (id !in validSourceIds) return
        userPinnedAtTop = true
        val before = _state.value
        // 阶段 19：移除最后一个选中源 = 回到「全部源」。若已搜索且有生效关键词，仅本地 rebuild 会留下
        // 单源刷新时的部分结果，必须重新拉取全部启用源（见下方 restartForCurrentQuery）。
        val returnedToAll = SourceFilterPolicy.needsRefetchAllAfterToggle(
            currentSelected = before.selectedSources.filterTo(LinkedHashSet()) { it in validSourceIds },
            sourceId = id,
            hasSearched = before.hasSearched,
            activeQuery = before.activeQuery,
        )
        var added = false
        _state.update { s ->
            val current = s.selectedSources.filterTo(LinkedHashSet()) { it in validSourceIds }
            val next: Set<String>
            val isAdding: Boolean
            when {
                current.isEmpty() -> {
                    // 「全部源」态下点击某源 → 单选该源。
                    next = setOf(id)
                    isAdding = true
                }
                id in current -> {
                    next = current - id
                    isAdding = false
                }
                else -> {
                    val joined = current + id
                    // 覆盖全部源时归一为「全部源」空集。
                    next = if (ALL_SOURCES.all { it.id in joined }) emptySet() else joined
                    isAdding = true
                }
            }
            added = isAdding
            rebuild(
                s.copy(
                    selectedSources = next,
                    selectedSource = selectedSourceOf(next),
                    pendingNewCount = 0,
                )
            )
        }
        if (returnedToAll) {
            restartForCurrentQuery()
        } else if (added) {
            ensureSourceFetched(id)
        }
    }

    /** 仅选中一个来源（本地立即生效；若该源尚未拉取且已有搜索词则静默补查）。 */
    fun selectOnlySource(sourceId: String) {
        val id = sourceId.trim()
        if (id !in validSourceIds) return
        userPinnedAtTop = true
        _state.update { s ->
            rebuild(
                s.copy(
                    selectedSources = setOf(id),
                    selectedSource = id,
                    pendingNewCount = 0,
                )
            )
        }
        ensureSourceFetched(id)
    }

    /**
     * 一键只保留「有结果」的来源：
     * - 有结果的来源非空且未覆盖全部源 → 将其设为多选集合并本地 rebuild；
     * - 没有任何来源有结果 → 保持现状并提示；
     * - 全部来源都有结果 → 等价于全部源，归一为「全部源」空集。
     */
    fun selectSourcesWithResults() {
        val nonEmptyKeys = perSource.filterValues { it.isNotEmpty() }.keys.filter { it in validSourceIds }
        userPinnedAtTop = true
        if (nonEmptyKeys.isEmpty()) {
            _state.update { s -> rebuild(s.copy(pendingNewCount = 0)) }
            showMessage("当前没有其他来源有结果，保持全部来源")
            return
        }
        if (nonEmptyKeys.size >= ALL_SOURCES.size) {
            _state.update { s ->
                rebuild(
                    s.copy(
                        selectedSources = emptySet(),
                        selectedSource = "all",
                        pendingNewCount = 0,
                    )
                )
            }
            return
        }
        // 按 ALL_SOURCES 顺序保存集合，便于 UI 稳定展示。
        val ordered = ALL_SOURCES.map { it.id }.filter { it in nonEmptyKeys }.toSet()
        _state.update { s ->
            rebuild(
                s.copy(
                    selectedSources = ordered,
                    selectedSource = selectedSourceOf(ordered),
                    pendingNewCount = 0,
                )
            )
        }
    }

    /** 清空多选，回到「全部源」。 */
    fun clearSelectedSources() {
        userPinnedAtTop = true
        val before = _state.value
        val hadSelection = SourceFilterPolicy.hasSourceSelection(before.selectedSources, before.selectedSource)
        val needsRefetchAll = SourceFilterPolicy.needsRefetchAllAfterClear(
            hadSelection = hadSelection,
            hasSearched = before.hasSearched,
            activeQuery = before.activeQuery,
        )
        _state.update { s ->
            rebuild(
                s.copy(
                    selectedSources = emptySet(),
                    selectedSource = SourceFilterPolicy.ALL_SOURCE_KEY,
                    pendingNewCount = 0,
                )
            )
        }
        if (needsRefetchAll) {
            // 阶段 19：之前确实有选中源且现在回到「全部源」→ 按 activeQuery 重新拉取全部启用源；
            // launchSearch 会取消上一轮搜索、清空旧 perSource、把全部启用源置为 LOADING。
            // 已在「全部源」时重复清除 hadSelection=false，不触发任何请求；无搜索词/未搜索只本地清筛选。
            restartForCurrentQuery()
        }
    }

    fun setMatchMode(m: MatchMode) {
        userPinnedAtTop = true
        val before = _state.value
        if (before.matchMode == m) {
            _state.update { s -> rebuild(s.copy(pendingNewCount = 0)) }
            return
        }
        _state.update { s -> rebuild(s.copy(matchMode = m, pendingNewCount = 0)) }
        if (perSource.isEmpty() && before.hasSearched && before.activeQuery.isNotBlank() && !before.isLoading) {
            restartForCurrentQuery()
        }
    }

    /* =============================================================================================
     * 过滤、排序与二次筛选
     * =========================================================================================== */

    fun setTypeFilter(t: String) {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(typeFilter = t, pendingNewCount = 0)) }
    }

    /**
     * 便捷排序选择：
     * - 点击当前排序字段：翻转升/降序；
     * - 切换到其它字段：名称默认升序，其余字段默认降序（时间/做种/大小默认最新/最多/最大优先）。
     * 立即应用积压的新结果并回到顶部。
     */
    fun selectSort(field: SortField) {
        userPinnedAtTop = true
        _state.update { s ->
            val nextOrder = if (s.sortField == field) {
                if (s.sortOrder == SortOrder.DESC) SortOrder.ASC else SortOrder.DESC
            } else {
                if (field == SortField.NAME) SortOrder.ASC else SortOrder.DESC
            }
            rebuild(s.copy(sortField = field, sortOrder = nextOrder, pendingNewCount = 0))
        }
    }

    fun toggleFilterBar() {
        _state.update { it.copy(filtersCollapsed = !it.filtersCollapsed) }
    }

    fun setSort(field: SortField, order: SortOrder = state.value.sortOrder) {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(sortField = field, sortOrder = order, pendingNewCount = 0)) }
    }

    fun toggleSortOrder() {
        userPinnedAtTop = true
        _state.update { s ->
            val next = if (s.sortOrder == SortOrder.DESC) SortOrder.ASC else SortOrder.DESC
            rebuild(s.copy(sortOrder = next, pendingNewCount = 0))
        }
    }

    fun setFilterText(text: String) {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(filterText = text, pendingNewCount = 0)) }
    }

    internal fun saveCurrentFilter() = changeSavedFilter(state.value.currentFilter(), remove = false)

    internal fun deleteSavedFilter(item: SavedFilter) = changeSavedFilter(item, remove = true)

    private fun changeSavedFilter(item: SavedFilter, remove: Boolean) {
        if (!state.value.initialLoadDone || state.value.savedFilterBusy) return
        _state.update { it.copy(savedFilterBusy = true, savedFilterError = null) }
        viewModelScope.launch {
            val result = persistSavedFilter(item, remove, store::updateSavedFilters)
            _state.update { s ->
                s.copy(
                    savedFilters = result?.items ?: s.savedFilters,
                    savedFilterBusy = false,
                    savedFilterError = if (result == null) {
                        if (remove) "移除失败，请重试" else "未能保存到本机，请重试"
                    } else result.warning,
                )
            }
        }
    }

    internal fun applySavedFilter(item: SavedFilter): Boolean {
        val current = state.value
        if (current.savedFilterBusy) return false
        val filtered = current.usingSavedFilter(item) ?: return false
        userPinnedAtTop = true
        _state.value = rebuild(filtered)
        return true
    }

    fun toggleQuickFilter(id: String) {
        val key = id.trim()
        if (key.isEmpty()) return
        userPinnedAtTop = true
        _state.update { s ->
            val next = if (key in s.quickFilters) s.quickFilters - key else s.quickFilters + key
            rebuild(s.copy(quickFilters = next, pendingNewCount = 0))
        }
    }

    /**
     * 切换一个筛选 token（点击标签/发布者触发）。
     * - exclude = false：若未包含则加入包含词；再次点击则移除（若之前以排除形式存在也一并移除）。
     * - exclude = true：加入 `-token` 排除词；再次点击移除。
     */
    fun toggleFilterToken(token: String, exclude: Boolean = false) {
        val clean = token.trim().trimStart('-').trim()
        if (clean.isEmpty()) return
        val include = clean
        val excluded = "-$clean"
        userPinnedAtTop = true
        _state.update { s ->
            val next = s.filterTokens.toMutableSet()
            if (exclude) {
                if (!next.remove(excluded)) {
                    next.remove(include)
                    next.add(excluded)
                }
            } else {
                if (!next.remove(include)) {
                    next.remove(excluded)
                    next.add(include)
                }
            }
            rebuild(s.copy(filterTokens = next, pendingNewCount = 0))
        }
    }

    fun setSizeRange(r: SizeRange) {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(sizeRange = r, pendingNewCount = 0)) }
    }

    fun setTimeRange(r: TimeRange) {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(timeRange = r, pendingNewCount = 0)) }
    }

    fun setFileType(ft: FileType) {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(fileType = ft, pendingNewCount = 0)) }
    }

    fun refreshCurrentSearch() {
        val cur = _state.value
        if (cur.activeQuery.isNotBlank()) {
            restartForCurrentQuery()
        }
    }

    fun clearSecondaryFilters() {
        userPinnedAtTop = true
        val before = _state.value
        _state.update { s ->
            rebuild(
                s.copy(
                    filterText = "",
                    quickFilters = emptySet(),
                    filterTokens = emptySet(),
                    sizeRange = SizeRange.ALL,
                    timeRange = TimeRange.ALL,
                    typeFilter = "全部",
                    fileType = FileType.ALL,
                    matchMode = MatchMode.BROAD,
                    pendingNewCount = 0,
                )
            )
        }
        if (perSource.isEmpty() && before.hasSearched && before.activeQuery.isNotBlank() && !before.isLoading) {
            restartForCurrentQuery()
        }
    }

    /* =============================================================================================
     * 双缓冲流式呈现控制
     * =========================================================================================== */

    /** 由界面通知：用户当前是否停留在列表顶部（跟随最新结果）。仅更新内部标记。 */
    fun setUserPinnedAtTop(pinned: Boolean) {
        userPinnedAtTop = pinned
    }

    /** 兼容旧调用：阶段107 起流式结果直接追加在后面、不再有待应用的置顶提示；保留为无副作用的清零重建。 */
    fun applyPendingResults() {
        userPinnedAtTop = true
        _state.update { s -> rebuild(s.copy(pendingNewCount = 0)) }
    }

    /* =============================================================================================
     * 多选
     * =========================================================================================== */

    fun toggleSelect(item: BtItem) {
        toggleSelectedKey(item.canonicalKey())
    }

    /** 兼容界面直接传 canonicalKey 的调用。 */
    fun toggleSelect(key: String) {
        toggleSelectedKey(key)
    }

    private fun toggleSelectedKey(key: String) {
        if (key.isBlank()) return
        _state.update { s ->
            val next = if (key in s.selectedKeys) s.selectedKeys - key else s.selectedKeys + key
            s.copy(selectedKeys = next)
        }
    }

    /** 全选当前可见项；若可见项已全部选中则取消它们的选中。 */
    fun toggleSelectAllVisible() {
        _state.update { s ->
            val visibleKeys = s.visibleResults.map { it.canonicalKey() }.toSet()
            if (visibleKeys.isEmpty()) return@update s
            val next = if (s.selectedKeys.containsAll(visibleKeys)) {
                s.selectedKeys - visibleKeys
            } else {
                s.selectedKeys + visibleKeys
            }
            s.copy(selectedKeys = next)
        }
    }

    fun clearSelection() {
        _state.update { s -> if (s.selectedKeys.isEmpty()) s else s.copy(selectedKeys = emptySet()) }
    }

    /* =============================================================================================
     * 已取用记录
     * =========================================================================================== */

    /** 兼容界面单条标记调用（viewModel.markGrabbed(item)）。 */
    fun markGrabbed(item: BtItem) {
        markGrabbed(listOf(item))
    }

    fun markGrabbed(items: List<BtItem>) {
        val keys = HashAndFormat.isolateHybrids(items).filterNot { it.identity.conflict }.map { it.canonicalKey() }
        if (keys.isEmpty()) return
        val before = _state.value
        val mergedSet = LinkedHashSet(before.grabbedKeys).apply { addAll(keys) }
        if (mergedSet.size == before.grabbedKeys.size) return
        grabbedTouched = true
        userPinnedAtTop = true
        _state.update { s ->
            val next = LinkedHashSet(s.grabbedKeys).apply { addAll(keys) }
            if (next == s.grabbedKeys) s else rebuild(s.copy(grabbedKeys = next, pendingNewCount = 0))
        }
        persistGrabbed(_state.value.grabbedKeys.toList())
    }

    fun clearGrabbed() {
        grabbedTouched = true
        userPinnedAtTop = true
        _state.update { s ->
            if (s.grabbedKeys.isEmpty()) s else rebuild(s.copy(grabbedKeys = emptySet(), pendingNewCount = 0))
        }
        persistGrabbed(emptyList())
        showMessage("已清空已取用记录")
    }

    /* =============================================================================================
     * 收藏夹
     * =========================================================================================== */

    private suspend fun readFavorites(id: Long) {
        val read = store.readFavorites()
        val current = _state.value
        val next = current.acceptFavoritesRead(id, read)
        if (next === current) return
        originalFavorites = read.original
        _state.value = next
        favoritesObserver?.cancel()
        if (read.status == FavoritesReadStatus.READY) {
            favoritesObserver = viewModelScope.launch {
                store.favoritesFlow.collect { snapshot ->
                    if (_state.value.favoritesReadId == id) favoritesWriter.accept(snapshot)
                }
            }
        }
    }

    fun retryReadFavorites() {
        val next = _state.value.beginFavoritesRetry() ?: return
        _state.value = next
        viewModelScope.launch { readFavorites(next.favoritesReadId) }
    }

    /** 与常规备份严格分开，只允许用户明确另存已读到的损坏原件。 */
    internal fun originalFavoritesSnapshot(): String? {
        val s = _state.value
        return originalFavorites?.takeIf { s.initialLoadDone && s.hasOriginalFavorites && s.favoritesReadStatus.damaged }
    }

    internal fun requireFavoritesReady(): Boolean {
        val s = _state.value
        if (s.canEditFavorites) return true
        showMessage(when {
            s.favoritesWriteBusy -> "正在保存收藏，请稍候"
            s.favoritesWriteError != null -> "请先重试保存或放弃上一次操作"
            s.favoritesImportPreview != null -> "请先确认或取消待导入的收藏"
            s.initialLoadDone && s.favoritesReadStatus.canRetry -> "收藏暂不可修改，请到收藏页重新读取"
            else -> FavoritesTransferPolicy.LOADING_MESSAGE
        })
        return false
    }

    fun retryFavoritesWrite() {
        favoritesWriter.retry()
    }

    fun discardFavoritesWrite() {
        favoritesWriter.discard()
    }

    internal fun toggleFavorite(item: BtItem, displayed: FavoritesSnapshot) {
        if (!requireFavoritesReady()) return
        favoritesWriter.toggle(item, displayed)
    }

    fun removeFavorite(original: BtItem) {
        if (!requireFavoritesReady()) return
        favoritesWriter.removeOriginal(original)
    }

    fun addFavoritesBatch(items: List<BtItem>) {
        if (!requireFavoritesReady()) return
        favoritesWriter.add(items, importing = false)
    }

    internal fun clearFavorites(confirmed: FavoritesSnapshot) {
        if (!requireFavoritesReady()) return
        favoritesWriter.clear(confirmed)
    }

    fun removeFavoritesBatch(keys: Set<String>) {
        if (!requireFavoritesReady()) return
        favoritesWriter.remove(keys)
    }

    /* =============================================================================================
     * 搜索历史
     * =========================================================================================== */

    fun retryHistoryRead() {
        historyObserver?.cancel()
        historyObserver = viewModelScope.launch {
            store.historyFlow.collect { snapshot -> historyWriter.accept(snapshot) }
        }
    }

    private fun addHistoryInternal(keyword: String) {
        val kw = SearchInputPolicy.normalizeQuery(keyword)
        if (kw.isNotEmpty()) historyWriter.submit(HistoryChange.Add(kw))
    }

    fun removeHistory(kw: String) {
        historyWriter.submit(HistoryChange.Remove(kw))
    }

    internal fun clearHistory(confirmed: HistorySnapshot) {
        historyWriter.submit(HistoryChange.Clear(confirmed))
    }

    fun setHistoryPinned(keyword: String, enabled: Boolean) {
        historyWriter.submit(HistoryChange.Pin(keyword, enabled))
    }

    fun retryFavoriteTagsRead() {
        favoriteTagsObserver?.cancel()
        favoriteTagsObserver = viewModelScope.launch {
            store.favoriteTagsFlow.collect { snapshot -> favoriteTagWriter.accept(snapshot) }
        }
    }

    fun addFavoriteTag(tag: String) {
        if (tag.isNotBlank()) favoriteTagWriter.submit(FavoriteTagChange(tag, remove = false))
    }

    fun removeFavoriteTag(tag: String, addedAt: Long) {
        if (tag.isNotBlank()) favoriteTagWriter.submit(FavoriteTagChange(tag, remove = true, addedAt = addedAt))
    }

    /* =============================================================================================
     * 收藏导出 / 导入（JSON）
     * =========================================================================================== */

    /**
     * 生成收藏备份 JSON 快照。
     * 首读完成前返回 null：此时 [UiState.favorites] 只是初始空列表，绝不能当作可信备份写出。
     */
    fun exportFavoritesJson(s: UiState = _state.value): String? {
        if (!s.favoritesReady) return null
        return FavoritesTransferPolicy.encodeBackup(s.favorites)
    }

    /* =============================================================================================
     * 当前筛选结果导出（UTF-8 .txt）
     * =========================================================================================== */

    /**
     * 在点击导出的瞬间同步生成文本快照：
     * - 数据源是 [UiState.visibleResults] 全量（筛选与排序后的所有已加载结果，不是视口内条目）；
     * - 头部状态来自同一份 [UiState] 快照，关键词用实际生效的 activeQuery；
     * - 磁力复用当前 enrichMagnet（与单条复制/分享一致，按 appendTrackers 追加公共 Tracker）；
     * - 只读：不写收藏/已取用/历史/prefs，不发请求，不修改结果池。
     *
     * @return 结果为空时返回 null（调用方提示「当前没有可导出的结果」且不启动选择器）。
     */
    fun buildResultsExportSnapshot(
        nowMillis: Long = System.currentTimeMillis(),
    ): ResultsExport.Snapshot? {
        val s = _state.value
        val items = s.visibleResults.toList()
        if (items.isEmpty()) return null
        val request = ResultsExport.Request(
            exportedAtMillis = nowMillis,
            // 只写实际生效的搜索关键词：输入框里尚未提交的新词（state.query）不算。
            query = s.activeQuery,
            matchMode = s.matchMode,
            selectedSources = s.selectedSources.toSet(),
            typeFilter = s.typeFilter,
            fileType = s.fileType,
            filterText = effectiveFilterText(s.filterText, s.filterTokens),
            quickFilters = s.quickFilters.toSet(),
            sizeRange = s.sizeRange,
            timeRange = s.timeRange,
            sortField = s.sortField,
            sortOrder = s.sortOrder,
            isSearching = s.isSearching,
            appendTrackers = s.prefs.appendTrackers,
        )
        return ResultsExport.createSnapshot(request, items) { magnet -> enrichMagnet(magnet) }
    }

    internal suspend fun importFavoritesJson(raw: String, opened: FavoritesSnapshot, reading: FavoritesSnapshot) {
        // 首读未完成时 favorites 只是初始空列表：把它当合并基线会丢掉本机旧收藏，必须直接拒绝合并。
        state.first { !it.favoritesWriteBusy }
        if (!requireFavoritesReady()) return
        val initial = state.value.favoritesSnapshot
        val plan = try {
            withContext(Dispatchers.Default) {
                val decoded = FavoritesTransferPolicy.decodeBackup(raw)
                FavoritesTransferPolicy.plan(decoded, initial, opened, reading)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: BackupProblem) {
            currentCoroutineContext().ensureActive()
            showMessage("导入失败：${error.notice}")
            return
        }
        state.first { !it.favoritesWriteBusy }
        // 文件提供器或后台解析允许晚到。最后一次挂起恢复后，在主线程交给不可取消的保存操作前核对。
        currentCoroutineContext().ensureActive()
        if (!requireFavoritesReady()) return
        favoritesWriter.offerImport(plan)
    }

    internal fun confirmFavoritesImport(preview: FavoriteImportPreview, confirmed: Boolean) {
        favoritesWriter.finishImport(preview, confirmed)
    }

    /* =============================================================================================
     * 偏好设置
     * =========================================================================================== */

    fun retryNetworkRead() {
        if (_state.value.networkRead != NetworkReadStatus.FAILED) return
        viewModelScope.launch { network.restore { store.prefsLoadFlow.first() } }
    }

    fun editProxy(value: String) = network.editProxy(value)
    fun discardProxy() = network.discardProxy()
    fun applyProxy(clear: Boolean = false) {
        viewModelScope.launch { network.applyProxy(clear) }
    }

    private fun cancelNetworkRequests() {
        healthJob?.cancel()
        healthJob = null
        cancelSearch()
    }

    fun updatePrefs(transform: (AppPrefs) -> AppPrefs) {
        if (!network.requireReady()) return
        val before = _state.value
        val newPrefs = transform(before.prefs)
        if (newPrefs == before.prefs) return
        // 代理只能通过显式提交入口变更，不能跟随其它偏好或离开设置页隐式写入。
        if (newPrefs.proxyUrl != before.prefs.proxyUrl) {
            showMessage("请在代理设置中确认修改")
            return
        }
        // 默认排序和折叠仅影响下一次新搜索，不改当前结果、待取用计数或滚动锚点。
        val defaultsChanged = newPrefs.defaultMatchMode != before.prefs.defaultMatchMode
        val enabledChanged = newPrefs.enabledSources != before.prefs.enabledSources
        if (newPrefs.clmMirrors != before.prefs.clmMirrors) network.invalidate()
        else if (enabledChanged) network.invalidate(newPrefs.enabledSources)

        if (defaultsChanged) userPinnedAtTop = true
        _state.update { current ->
            val s = if (enabledChanged) {
                val selected = current.selectedSources.intersect(newPrefs.enabledSources)
                current.copy(selectedSources = selected, selectedSource = selectedSourceOf(selected))
            } else current
            if (defaultsChanged) {
                rebuild(
                    s.copy(
                        prefs = newPrefs,
                        matchMode = newPrefs.defaultMatchMode,
                        pendingNewCount = 0,
                    )
                )
            } else {
                s.copy(prefs = newPrefs)
            }
        }
        persistPrefs(newPrefs)

        // 启用源变化：短暂去抖后按当前关键词重新并发拉取（适配设置页连续开关多个源）。
        if (enabledChanged) {
            schedulePrefsRestartIfNeeded()
        }
    }

    /**
     * 启用源变化后：短暂去抖，再按当前关键词重新并发拉取。
     * 供 updatePrefs 与 resetPrefsToDefaults 共用（设置页连续开关多个源 / 一键恢复默认源集合）。
     * 已搜索过且当前有生效关键词才重启；去抖期间取消旧的挂起重启，避免连续切换时重复拉取。
     */
    private fun schedulePrefsRestartIfNeeded() {
        val cur = _state.value
        if (cur.hasSearched && cur.activeQuery.isNotBlank()) {
            prefsRestartJob?.cancel()
            prefsRestartJob = viewModelScope.launch {
                delay(PREFS_RESTART_DEBOUNCE_MS)
                val s = _state.value
                if (s.hasSearched && s.activeQuery.isNotBlank()) restartForCurrentQuery()
            }
        }
    }

    /**
     * 一键恢复普通偏好，保留代理、收藏、历史和取用记录。
     */
    fun resetPrefsToDefaults() {
        if (!network.requireReady()) return
        val before = _state.value
        // 代理须由用户单独清除，重置普通偏好不能导致当前请求转为直连。
        val defaults = AppPrefs(
            sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION,
            proxyUrl = before.prefs.proxyUrl,
            customAccentHex = before.prefs.customAccentHex,
            savedThemeColors = before.prefs.savedThemeColors,
        )
        val enabledChanged = defaults.enabledSources != before.prefs.enabledSources
        if (defaults.clmMirrors != before.prefs.clmMirrors) network.invalidate()
        else if (enabledChanged) network.invalidate(defaults.enabledSources)
        userPinnedAtTop = true
        _state.update { s ->
            rebuild(
                s.copy(
                    prefs = defaults,
                    sortField = defaults.defaultSort,
                    sortOrder = defaults.defaultOrder,
                    matchMode = defaults.defaultMatchMode,
                    pendingNewCount = 0,
                )
            )
        }
        showMessage("已恢复默认设置")
        persistPrefs(defaults)
        // 与 updatePrefs 同一语义：启用源集合变化后，若当前有已搜索的关键词，去抖后按当前来源范围重新拉取，
        // 避免搜索页继续只显示重置前旧来源的结果。
        if (enabledChanged) schedulePrefsRestartIfNeeded()
    }

    /* =============================================================================================
     * 健康检查（一键测速）
     * =========================================================================================== */

    fun runHealthCheck() {
        if (_state.value.healthLoading) return
        healthJob = viewModelScope.launch {
            network.checkHealth { prefs ->
                repository.checkAllHealth(prefs.clmMirrors, prefs.proxyUrl, prefs.enabledSources)
            }
        }
    }

    fun recheckFailedSources(snapshot: HealthResultList) {
        if (_state.value.healthLoading) return
        healthJob = viewModelScope.launch {
            network.checkHealth(failedSnapshot = snapshot) { prefs ->
                repository.checkAllHealth(prefs.clmMirrors, prefs.proxyUrl, prefs.enabledSources)
            }
        }
    }

    /* =============================================================================================
     * 磁力链接补全 / Tracker 追加
     * =========================================================================================== */

    /** 按当前偏好追加公共 Tracker（纯函数，与 HashAndFormat.enrichMagnet 契约一致）。 */
    fun enrichMagnet(magnet: String?): String? =
        HashAndFormat.enrichMagnet(magnet, _state.value.prefs.appendTrackers)

    fun actionMagnet(item: BtItem): String? = enrichMagnet(item.identity.magnet)

    fun copyMagnetBatch(items: List<BtItem>, emptyMessage: String, copy: (String, String) -> Unit): Boolean {
        val checked = HashAndFormat.isolateHybrids(items)
        val copied = HashAndFormat.copyableMagnets(checked, _state.value.prefs.appendTrackers)
        val conflicts = checked.count { it.identity.conflict }
        if (copied.isEmpty()) {
            showMessage(if (conflicts > 0) HashAndFormat.IDENTITY_CONFLICT + "，没有可复制的磁力链接" else emptyMessage)
            return false
        }
        val warning = if (conflicts == 0) "" else "，已跳过 $conflicts 条资源标识冲突记录"
        copy(copied.joinToString("\n") { it.second }, "已复制 ${copied.size} 条磁力链接$warning")
        markGrabbed(copied.map { it.first })
        return true
    }

    /**
     * 界面补全入口：用 infoHash + 标题推导磁力链接并追加 Tracker，随后回写结果池，
     * 让对应卡片/详情立即拿到可用的 magnet。
     */
    fun enrichMagnet(item: BtItem) {
        if (item.identity.conflict) {
            showMessage(HashAndFormat.IDENTITY_CONFLICT)
            return
        }
        val enriched = actionMagnet(item)
        if (enriched.isNullOrBlank()) {
            showMessage("该条目缺少 InfoHash，无法补全磁力链接")
            return
        }
        val key = item.canonicalKey()
        fun matches(row: BtItem) = row.canonicalKey() == key && row.identity.v2 == item.identity.v2
        var changed = false
        userPinnedAtTop = true
        for ((srcId, list) in perSource) {
            if (list.any { matches(it) && it.magnet != enriched }) {
                perSource[srcId] = list.map { if (matches(it)) it.copy(magnet = enriched) else it }
                changed = true
            }
        }
        _state.update { s ->
            val patchedPool = if (s.mergedPool.any { matches(it) && it.magnet != enriched }) {
                changed = true
                s.mergedPool.map { if (matches(it)) it.copy(magnet = enriched) else it }
            } else {
                s.mergedPool
            }
            rebuild(s.copy(mergedPool = patchedPool, pendingNewCount = 0))
        }
        if (changed) {
            showMessage(
                if (_state.value.prefs.appendTrackers) "已补全磁力链接并追加公共 Tracker"
                else "已补全磁力链接"
            )
        } else {
            showMessage("该条目已是最新磁力链接")
        }
    }

    /* =============================================================================================
     * 提示消息
     * =========================================================================================== */

    fun showMessage(msg: String) {
        _state.update { it.copy(snackbarMessage = msg.ifBlank { null }) }
    }

    fun clearMessage() {
        _state.update { it.copy(snackbarMessage = null) }
    }

    /* =============================================================================================
     * 内部辅助
     * =========================================================================================== */

    private fun labelOf(sourceId: String): String =
        ALL_SOURCES.firstOrNull { it.id == sourceId }?.label ?: sourceId

    /** 由多选集合派生对外的 [UiState.selectedSource]：空集→"all"，单选→该源 id，多选→"multi"。 */
    private fun selectedSourceOf(selected: Set<String>): String = when {
        selected.isEmpty() -> "all"
        selected.size == 1 -> selected.first()
        else -> "multi"
    }

    /**
     * 按需补查单个来源（静默）：该源已有本地数据、无搜索词、或正在加载时直接返回；
     * 否则调用 [retrySource] 只拉这一个源，不打断其它来源与已有结果。
     */
    private fun ensureSourceFetched(sourceId: String) {
        if (perSource.containsKey(sourceId)) return
        val s = _state.value
        if (s.activeQuery.isBlank()) return
        if (s.sourceStatuses.any { it.id == sourceId && it.state == SourceLoadState.LOADING }) return
        retrySource(sourceId)
    }

    /** 在发起后台计算前截取只读不可变输入快照（原子清除 dirty 标记）。 */
    private fun captureRebuildSnapshot(expectedToken: Long): StreamRebuildInput {
        val version = rebuildCoordinator.takeSnapshotVersion()
        val s = _state.value
        val sourceCopy: Map<String, List<BtItem>> = perSource.toMap()
        return StreamRebuildInput(
            searchToken = if (version.searchToken == expectedToken) version.searchToken else expectedToken,
            generation = version.generation,
            sourceData = sourceCopy,
            sourceStatusOrder = s.sourceStatuses.map { it.id },
            selectedSources = s.selectedSources.toSet(),
            activeQuery = s.activeQuery,
            matchMode = s.matchMode,
            typeFilter = s.typeFilter,
            fileType = s.fileType,
            sortField = s.sortField,
            sortOrder = s.sortOrder,
            filterText = s.filterText,
            filterTokens = s.filterTokens.toSet(),
            quickFilters = s.quickFilters.toSet(),
            sizeRange = s.sizeRange,
            timeRange = s.timeRange,
            grabbedKeys = s.grabbedKeys.toSet(),
        )
    }

    /** 由 perSource 原始结果派生合并池、排序后的 mergedPool 与过滤后的 visibleItems。 */
    private fun rebuild(s: UiState): UiState {
        // 同步 UI 重建推进代次并清除 dirty，避免在飞后台旧任务随后用旧快照覆盖本次结果。
        val gen = rebuildCoordinator.invalidateForSyncRebuild()
        val input = StreamRebuildInput(
            searchToken = searchToken,
            generation = gen,
            sourceData = perSource.toMap(),
            sourceStatusOrder = s.sourceStatuses.map { it.id },
            selectedSources = s.selectedSources.toSet(),
            activeQuery = s.activeQuery,
            matchMode = s.matchMode,
            typeFilter = s.typeFilter,
            fileType = s.fileType,
            sortField = s.sortField,
            sortOrder = s.sortOrder,
            filterText = s.filterText,
            filterTokens = s.filterTokens.toSet(),
            quickFilters = s.quickFilters.toSet(),
            sizeRange = s.sizeRange,
            timeRange = s.timeRange,
            grabbedKeys = s.grabbedKeys.toSet(),
        )
        val output = computeStreamRebuild(input)
        val visibleKeys = output.visibleItems.mapTo(HashSet()) { it.canonicalKey() }
        val prunedSelection = if (s.selectedKeys.all { it in visibleKeys }) {
            s.selectedKeys
        } else {
            s.selectedKeys.filterTo(LinkedHashSet()) { it in visibleKeys }
        }
        return s.copy(
            mergedPool = output.mergedPool,
            visibleItems = output.visibleItems,
            selectedKeys = prunedSelection,
            totalPoolCount = output.totalPoolCount,
        )
    }

    private fun cancelAuxiliaryJobs() {
        auxiliaryJobs.forEach { it.cancel() }
        auxiliaryJobs.clear()
    }

    private fun persistPrefs(p: AppPrefs) {
        viewModelScope.launch { preferenceWriter.write(p) }
    }

    private fun persistGrabbed(list: List<String>) {
        viewModelScope.launch { runCatching { store.saveGrabbed(list) } }
    }

    private companion object {
        const val LOG_TAG = "BtSearch"
        const val PREFS_RESTART_DEBOUNCE_MS = 400L
        const val MAX_CONCURRENT_SOURCES = 10
        const val SOURCE_TIMEOUT_MS = 14_000L
        const val STREAM_REBUILD_DEBOUNCE_MS = 80L
    }
}
