package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.failedSourceInfos
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.ui.screens.SearchProgressPolicy
import com.qiukkkk.btsearch.vm.RetryBatchPolicy
import com.qiukkkk.btsearch.vm.UiState
import com.qiukkkk.btsearch.vm.afterEmptyTargetsLaunch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 24：修复「重试全部失败源」绕过并发上限。
 *
 * 1) 纯 Kotlin 策略 [RetryBatchPolicy]：ERROR 快照顺序、批量置 LOADING/重置进度、缺失与未知 id 语义；
 * 2) 源码契约：正常搜索/单源重试/批量重试共用同一个类字段 Semaphore，所有 fetchSource 都在 withPermit 内；
 *    批量重试一次状态更新且不重排、supervisorScope、只登记一个父 Job、取消路径仍覆盖重试。
 */
class RetryBatch24Test {

    private fun status(
        id: String,
        state: SourceLoadState,
        count: Int = 0,
        latency: Long? = null,
        error: String = "",
    ): SourceStatus = SourceStatus(
        id = id,
        label = "label-$id",
        state = state,
        count = count,
        latencyMs = latency,
        error = error,
    )

    /* ============================== 纯 helper ============================== */

    @Test
    fun partialPagesRetryAlongsideFailures_andCancelRestoresRowsAndWarning() {
        val partial = status("clm", SourceLoadState.PARTIAL, count = 12, error = "第 2 页未取回")
        val failed = status("nyaa", SourceLoadState.ERROR, error = "请求超时")
        val statuses = listOf(partial, failed)
        val retryIds = RetryBatchPolicy.failedSourceIds(statuses)
        assertEquals(listOf("clm", "nyaa"), retryIds)
        val infos = failedSourceInfos(statuses)
        assertEquals(retryIds, infos.map { it.id })
        assertEquals(listOf(true, false), infos.map { it.partial })
        assertEquals(partial.error, infos.first().error)
        assertEquals(2, SearchProgressPolicy.completedCount(statuses))
        val original = UiState(sourceStatuses = statuses)
        val retry = original.withRetryStatuses(RetryBatchPolicy.markLoading(statuses, retryIds)).withSourcePermit("clm")
        assertEquals(emptyList<String>(), RetryBatchPolicy.failedSourceIds(retry.sourceStatuses))
        assertEquals(original, retry.afterSearchStop(false) { it })
        val success = status("clm", SourceLoadState.OK, count = 23)
        val settled = retry.withCompletedSource("clm", listOf(success, retry.sourceStatuses.last()))
        assertTrue(settled.activeRetryIds.isEmpty())
        assertEquals(listOf(success, failed), settled.afterSearchStop(false) { it }.sourceStatuses)
    }

    @Test
    fun twelveRetriesWithTenPermitsCancelBothRunningAndQueuedJobs() = runTest {
        val statuses = (1..12).map { status("s$it", SourceLoadState.ERROR, error = "请求超时") }
        val ids = RetryBatchPolicy.failedSourceIds(statuses)
        val original = UiState(sourceStatuses = statuses)
        var state = original.withRetryStatuses(RetryBatchPolicy.markLoading(statuses, ids))
        val gate = Semaphore(10)
        val requests = mutableListOf<String>()
        val allSubmitted = CompletableDeferred<Unit>()
        var submitted = 0
        val batch = launch {
            ids.forEach { id ->
                launch {
                    if (++submitted == ids.size) allSubmitted.complete(Unit)
                    gate.withPermit<Unit> {
                        state = state.withSourcePermit(id)
                        requests.add(id)
                        awaitCancellation()
                    }
                }
            }
        }
        try {
            allSubmitted.await()
            assertEquals(0, gate.availablePermits)
            assertEquals(10, requests.size)
            assertEquals(requests.toSet(), state.activeRetryIds)
            assertEquals(2, (state.retryFallbacks.keys - state.activeRetryIds).size)
            assertEquals("已完成 0/12 个来源，正在重试 10 个来源，2 个重试排队中…",
                SearchProgressPolicy.progressText(
                    state.sourceStatuses, retryingIds = state.retryFallbacks.keys, activeRetryIds = state.activeRetryIds,
                ))
        } finally {
            batch.cancelAndJoin()
        }
        assertEquals(10, requests.size)
        assertEquals(10, gate.availablePermits)
        val stopped = state.afterSearchStop(false) { it }
        assertEquals(original, stopped)
        assertEquals(ids, RetryBatchPolicy.failedSourceIds(stopped.sourceStatuses))
    }

    @Test
    fun retryQueueCountsOnlyRequestsThatAcquiredSharedPermitsAsRunning() {
        val statuses = (1..12).map { status("s$it", SourceLoadState.ERROR) }
        val ids = RetryBatchPolicy.failedSourceIds(statuses)
        val pending = UiState(sourceStatuses = statuses).withRetryStatuses(RetryBatchPolicy.markLoading(statuses, ids))
        val running = ids.take(10).fold(pending) { state, id -> state.withSourcePermit(id) }
        fun progress(s: UiState) = SearchProgressPolicy.progressText(
            s.sourceStatuses, retryingIds = s.retryFallbacks.keys, activeRetryIds = s.activeRetryIds,
        )
        assertEquals("已完成 0/12 个来源，12 个重试排队中…", progress(pending))
        assertEquals("已完成 0/12 个来源，正在重试 10 个来源，2 个重试排队中…", progress(running))
        val fetch = extractFunction(viewModelSource(), "private suspend fun fetchSource(")
        val permit = fetch.indexOf("_state.update { it.withSourcePermit(sourceId) }")
        val guard = fetch.indexOf("if (token != searchToken || _state.value.networkIssue != null) return")
        assertTrue(guard in 0 until permit && permit < fetch.indexOf("repository.searchSource("))
        assertTrue(running.clearedForHome().activeRetryIds.isEmpty())
        assertTrue(running.afterEmptyTargetsLaunch("new", true, emptySet()).activeRetryIds.isEmpty())
    }

    @Test
    fun stoppingPartialBatch_restoresOnlyUnfinishedFailures_andKeepsFreshResults() {
        val failedA = status("a", SourceLoadState.ERROR, latency = 100, error = "请求超时")
        val failedB = status("b", SourceLoadState.ERROR, latency = 200, error = "连接失败")
        val slow = status("slow", SourceLoadState.LOADING)
        val original = UiState(sourceStatuses = listOf(failedA, failedB, slow))
        val batch = original.withRetryStatuses(
            RetryBatchPolicy.markLoading(original.sourceStatuses, listOf("a", "b"))
        )
        assertTrue(failedSourceInfos(batch.sourceStatuses).isEmpty())
        val recovered = status("a", SourceLoadState.OK, count = 1, latency = 50)
        val partial = batch.withCompletedSource("a", listOf(recovered) + batch.sourceStatuses.drop(1))
        assertEquals(mapOf("b" to failedB), partial.retryFallbacks)
        val stopped = partial.afterSearchStop(pendingRebuild = false) { it }
        assertEquals(listOf(recovered, failedB, slow.copy(state = SourceLoadState.IDLE)), stopped.sourceStatuses)
        assertFalse(stopped.isSearching)
        assertTrue(stopped.retryFallbacks.isEmpty())
        assertEquals("连接失败", failedSourceInfos(stopped.sourceStatuses).single().error)
        assertEquals(listOf("b"), RetryBatchPolicy.failedSourceIds(stopped.sourceStatuses))
    }

    @Test
    fun overlappingSingleRetries_restorePriorSuccess_andLatestFailure_withoutLeakingAcrossSearches() {
        val error = status("a", SourceLoadState.ERROR, error = "请求超时")
        val success = status("b", SourceLoadState.OK, count = 5, latency = 140)
        val loadingA = status("a", SourceLoadState.LOADING)
        val loadingB = status("b", SourceLoadState.LOADING)
        val retry = UiState(sourceStatuses = listOf(error, success))
            .withRetryStatuses(listOf(loadingA, success))
            .withRetryStatuses(listOf(loadingA, loadingB))
        assertEquals(listOf(error, success), retry.afterSearchStop(false) { it }.sourceStatuses)
        val latest = error.copy(error = "服务暂不可用", latencyMs = 503)
        val completed = retry.withCompletedSource("a", listOf(latest, loadingB))
        val again = completed.withRetryStatuses(listOf(loadingA, loadingB))
        assertEquals(listOf(latest, success), again.afterSearchStop(true) { it }.sourceStatuses)
        assertTrue(again.clearedForHome().retryFallbacks.isEmpty())
        assertTrue(again.afterEmptyTargetsLaunch("new", true, emptySet()).retryFallbacks.isEmpty())
    }

    @Test
    fun stoppingDuringFinalDebounce_flushesLastBatch_evenWithoutLoadingSources() {
        val last = BtItem(id = "last", title = "Last", source = "nyaa")
        val finished = UiState(sourceStatuses = listOf(status("nyaa", SourceLoadState.OK, count = 1)))
        assertFalse(finished.isSearching)
        val flushed = finished.afterSearchStop(pendingRebuild = true) { state ->
            state.copy(visibleItems = listOf(last), mergedPool = listOf(last), totalPoolCount = 1)
        }
        assertEquals(listOf(last), flushed.visibleItems)
        assertEquals(1, flushed.totalPoolCount)
        assertSame(flushed, flushed.afterSearchStop(false) { error("已提交且无加载时不应重复计算") })
    }

    @Test
    fun stopSnapshotsPendingWorkBeforeCancellation_andNewSearchResetsFallbacks() {
        val vm = viewModelSource()
        val stop = extractFunction(vm, "fun cancelSearch(")
        val pending = stop.indexOf("val pendingRebuild = streamRebuildJob?.isActive == true")
        assertTrue(pending >= 0 && pending < stop.indexOf("streamRebuildJob?.cancel()"))
        assertTrue(stop.contains("s.afterSearchStop(pendingRebuild, ::rebuild)"))
        assertTrue(extractFunction(vm, "private fun launchSearch(").contains("retryFallbacks = emptyMap()"))
        val settle = extractFunction(vm, "private fun applySourceResult(")
        val guard = settle.indexOf("if (token != searchToken) return")
        assertTrue(guard >= 0 && guard < settle.indexOf("cur.withCompletedSource(sourceId, newStatuses)"))
    }

    @Test
    fun failedSourceIds_selectsOnlyError_inOriginalOrder_ignoringOtherStates() {
        val statuses = listOf(
            status("ok-1", SourceLoadState.OK, count = 3),
            status("err-1", SourceLoadState.ERROR, error = "timeout"),
            status("loading-1", SourceLoadState.LOADING),
            status("idle-1", SourceLoadState.IDLE),
            status("err-2", SourceLoadState.ERROR, error = "boom"),
            status("ok-2", SourceLoadState.OK, count = 0),
            status("err-3", SourceLoadState.ERROR, error = "http 500"),
        )

        assertEquals(
            listOf("err-1", "err-2", "err-3"),
            RetryBatchPolicy.failedSourceIds(statuses),
        )
    }

    @Test
    fun failedSourceIds_emptyInputOrNoError_returnsEmpty() {
        assertTrue(RetryBatchPolicy.failedSourceIds(emptyList()).isEmpty())
        val noError = listOf(
            status("ok", SourceLoadState.OK, count = 2),
            status("loading", SourceLoadState.LOADING),
            status("idle", SourceLoadState.IDLE),
        )
        assertTrue(RetryBatchPolicy.failedSourceIds(noError).isEmpty())
    }

    @Test
    fun failedSourceIds_duplicateErrorIds_keepFirstSeenOrder() {
        val statuses = listOf(
            status("err-a", SourceLoadState.ERROR),
            status("ok-b", SourceLoadState.OK),
            status("err-c", SourceLoadState.ERROR),
            status("err-a", SourceLoadState.ERROR),
        )
        assertEquals(listOf("err-a", "err-c"), RetryBatchPolicy.failedSourceIds(statuses))
    }

    @Test
    fun markLoading_marksAllFailedAsLoading_resetsProgress_andKeepsOrderAndOtherSources() {
        val statuses = listOf(
            status("a", SourceLoadState.OK, count = 5, latency = 12L),
            status("b", SourceLoadState.ERROR, count = 3, latency = 99L, error = "timeout"),
            status("c", SourceLoadState.IDLE),
            status("d", SourceLoadState.ERROR, count = 2, latency = 50L, error = "boom"),
            status("e", SourceLoadState.LOADING),
        )

        // 故意乱序传入失败 id：输出必须仍按 sourceStatuses 原顺序排列。
        val result = RetryBatchPolicy.markLoading(statuses, listOf("d", "b"))

        assertEquals(listOf("a", "b", "c", "d", "e"), result.map { it.id })
        assertEquals(5, result.size)
        // 非失败源原样保留（状态、count、latency、error 均不变）。
        assertEquals(statuses[0], result[0])
        assertEquals(statuses[2], result[2])
        assertEquals(statuses[4], result[4])
        // 失败源全部 LOADING，且旧 count/latency/error 被清空。
        listOf(1, 3).forEach { index ->
            val marked = result[index]
            assertEquals(SourceLoadState.LOADING, marked.state)
            assertEquals(0, marked.count)
            assertNull(marked.latencyMs)
            assertEquals("", marked.error)
            assertEquals(statuses[index].id, marked.id)
            assertEquals(statuses[index].label, marked.label)
        }
        assertEquals(
            statuses[1].copy(state = SourceLoadState.LOADING, count = 0, latencyMs = null, error = ""),
            result[1],
        )
        assertEquals(
            statuses[3].copy(state = SourceLoadState.LOADING, count = 0, latencyMs = null, error = ""),
            result[3],
        )
    }

    @Test
    fun markLoading_onlyCurrentErrorEntriesAreRewritten_nonErrorTargetsStayUntouched() {
        val statuses = listOf(
            status("ok", SourceLoadState.OK, count = 7, latency = 11L),
            status("loading", SourceLoadState.LOADING, count = 2, latency = 3L, error = "stale"),
            status("idle", SourceLoadState.IDLE),
        )

        val result = RetryBatchPolicy.markLoading(statuses, listOf("ok", "loading", "idle"))

        // 并发期间已恢复/已在加载的来源不得被旧快照覆盖成 LOADING 或重置进度。
        assertEquals(statuses, result)
    }

    @Test
    fun markLoading_missingUnknownIds_areAppendedAsLoading_withLabelLookup_andNoDuplicates() {
        val failed = status("a", SourceLoadState.ERROR, count = 9, latency = 8L, error = "old error")
        val labelFor: (String) -> String = { id ->
            when (id) {
                "ghost" -> "幽灵源"
                else -> "标签-$id"
            }
        }

        val result = RetryBatchPolicy.markLoading(
            statuses = listOf(failed),
            failedIds = listOf("a", "ghost", "ghost", "zzz"),
            labelFor = labelFor,
        )

        // 原来源保持在最前，缺失 id 按失败 id 顺序追加到末尾，重复 id 只追加一次。
        assertEquals(listOf("a", "ghost", "zzz"), result.map { it.id })
        assertEquals(3, result.size)
        assertEquals(SourceLoadState.LOADING, result[0].state)
        assertEquals(0, result[0].count)
        assertNull(result[0].latencyMs)
        assertEquals("", result[0].error)

        val ghost = result.first { it.id == "ghost" }
        assertEquals("幽灵源", ghost.label)
        assertEquals(SourceLoadState.LOADING, ghost.state)
        assertEquals(0, ghost.count)
        assertNull(ghost.latencyMs)
        assertEquals("", ghost.error)

        val zzz = result.first { it.id == "zzz" }
        assertEquals("标签-zzz", zzz.label)
        assertEquals(SourceLoadState.LOADING, zzz.state)
        assertEquals(0, zzz.count)
        assertNull(zzz.latencyMs)
        assertEquals("", zzz.error)
    }

    @Test
    fun markLoading_emptyFailedIds_isNoOp() {
        val statuses = listOf(
            status("ok", SourceLoadState.OK, count = 1),
            status("err", SourceLoadState.ERROR, count = 2, latency = 3L, error = "err"),
        )
        assertSame(statuses, RetryBatchPolicy.markLoading(statuses, emptyList()))
    }

    @Test
    fun markLoading_defaultLabel_usesBuiltInSourceName_andFallsBackToId() {
        val known = ALL_SOURCES.first()
        val result = RetryBatchPolicy.markLoading(
            statuses = emptyList(),
            failedIds = listOf(known.id, "r24-unknown-id"),
        )
        assertEquals(listOf(known.id, "r24-unknown-id"), result.map { it.id })
        assertEquals(known.label, result[0].label)
        assertEquals("r24-unknown-id", result[1].label)
        result.forEach {
            assertEquals(SourceLoadState.LOADING, it.state)
            assertEquals(0, it.count)
            assertNull(it.latencyMs)
            assertEquals("", it.error)
        }
    }

    /* ============================== 源码契约 ============================== */

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("bt-search-android/$relative"),
            File("../$relative"),
            File("../bt-search-android/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    private fun viewModelSource(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)

    /** 从 [fromIndex] 起（含）第一个 '{' 开始，返回与之匹配的花括号块内容（含首尾花括号）。 */
    private fun braceBlock(source: String, fromIndex: Int): String {
        val open = source.indexOf('{', fromIndex)
        require(open >= 0) { "找不到 '{'：fromIndex=$fromIndex" }
        var depth = 0
        var i = open
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(open, i + 1)
                }
            }
            i++
        }
        error("花括号未闭合：fromIndex=$fromIndex")
    }

    /** 截取签名及其完整花括号函数体（用于本仓库静态契约检查）。 */
    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val block = braceBlock(source, start)
        val blockStart = source.indexOf(block, start)
        return source.substring(start, blockStart + block.length)
    }

    private fun count(haystack: String, needle: String): Int {
        var index = 0
        var result = 0
        while (true) {
            val found = haystack.indexOf(needle, index)
            if (found < 0) return result
            result++
            index = found + needle.length
        }
    }

    private val fetchCall = "fetchSource(token, id, keyword, mode, mirrors, proxyUrl)"

    @Test
    fun sharedSemaphore_isSingleClassField_andLaunchSearchNoLongerCreatesItsOwn() {
        val vm = viewModelSource()
        val launch = extractFunction(vm, "private fun launchSearch(")
        val single = extractFunction(vm, "fun retrySource(")
        val batch = extractFunction(vm, "fun retryFailedSources(")

        assertEquals(
            "MainViewModel 必须声明类字段级共享 Semaphore",
            1,
            count(vm, "private val sourceFetchSemaphore = Semaphore(MAX_CONCURRENT_SOURCES)"),
        )
        assertEquals(
            "MainViewModel 只能构造一个 Semaphore 实例（所有搜索/重试批次共用）",
            1,
            Regex("Semaphore\\s*\\(").findAll(vm).count(),
        )
        listOf(
            "launchSearch" to launch,
            "retrySource" to single,
            "retryFailedSources" to batch,
        ).forEach { (name, body) ->
            assertFalse("$name 不得再新建 Semaphore", body.contains("Semaphore("))
            assertTrue("$name 必须引用共享 sourceFetchSemaphore", body.contains("sourceFetchSemaphore"))
        }
    }

    @Test
    fun allFetchSourcePaths_areWrappedInSharedSemaphoreWithPermit() {
        val vm = viewModelSource()
        assertEquals("fetchSource 只应有 1 处定义 + 3 条受控调用", 4, count(vm, "fetchSource("))
        assertEquals("正常搜索/单源重试/批量重试各一条 fetchSource 调用", 3, count(vm, fetchCall))

        listOf(
            "launchSearch" to extractFunction(vm, "private fun launchSearch("),
            "retrySource" to extractFunction(vm, "fun retrySource("),
            "retryFailedSources" to extractFunction(vm, "fun retryFailedSources("),
        ).forEach { (name, body) ->
            val permitIdx = body.indexOf("sourceFetchSemaphore.withPermit {")
            assertTrue("$name 必须通过共享 sourceFetchSemaphore.withPermit 限流", permitIdx >= 0)
            val permitBlock = braceBlock(body, permitIdx)
            assertTrue("$name 的 fetchSource 必须位于 withPermit 内", permitBlock.contains(fetchCall))
            assertEquals("$name 只能有一处 fetchSource 调用", 1, count(body, fetchCall))
        }
    }

    @Test
    fun retryFailedSources_snapshotsErrorIdsFirst_thenPreconditions_thenOneAtomicUpdateWithoutReordering() {
        val batch = extractFunction(viewModelSource(), "fun retryFailedSources(")

        val snapshotIdx = batch.indexOf("val failedIds = RetryBatchPolicy.failedSourceIds(s.sourceStatuses)")
        val emptyIdx = batch.indexOf("if (failedIds.isEmpty()) return")
        val precondIdx = batch.indexOf("if (!s.hasSearched || s.activeQuery.isBlank())")
        val clearIdx = batch.indexOf("auxiliaryJobs.removeAll { it.isCompleted }")
        val updateIdx = batch.indexOf("_state.update { cur ->")
        val jobIdx = batch.indexOf("val job = viewModelScope.launch {")

        assertTrue("必须先用纯 helper 快照 ERROR 来源 id", snapshotIdx >= 0)
        assertTrue("没有失败源必须直接返回，不得进入提示/状态更新/任务启动", emptyIdx > snapshotIdx)
        assertTrue("activeQuery 前置条件必须在空集合判断之后", precondIdx > emptyIdx)
        assertTrue("清理已完成辅助任务必须在状态更新之前", clearIdx > precondIdx)
        assertTrue("批量重试必须一次性更新状态", updateIdx > clearIdx)
        assertTrue("状态更新后才创建唯一的父 Job", jobIdx > updateIdx)

        assertEquals("整批只能有一次 _state.update", 1, count(batch, "_state.update {"))
        assertFalse("批量开始重试时不能提前全排", batch.contains("rebuild("))
        assertTrue(
            "批量 LOADING/reset 必须由纯 helper 规划",
            batch.contains("val newStatuses = RetryBatchPolicy.markLoading(cur.sourceStatuses, failedIds, ::labelOf)"),
        )
        assertTrue(
            "保留 retrySource 的状态更新语义：pendingNewCount 归零",
            batch.contains("cur.withRetryStatuses(newStatuses)"),
        )
        assertTrue("无生效搜索时用 activeQuery 对应的输入词重新搜索", batch.contains("val keyword = s.activeQuery.trim()"))
        assertTrue(batch.contains("startSearch(sourceOverride = \"all\")"))
        assertTrue(batch.contains("showMessage(\"请先输入关键词开始搜索\")"))
        assertTrue("批量保持 BROAD 拉取", batch.contains("val mode = MatchMode.BROAD"))
    }

    @Test
    fun retryFailedSources_isBatch_notARetrySourceLoop_andSnapshotsMirrorsAndProxy() {
        val batch = extractFunction(viewModelSource(), "fun retryFailedSources(")
        assertFalse("批量重试不得再循环调用 retrySource", batch.contains("retrySource("))
        assertFalse(batch.contains("for (id in failedIds) retrySource"))
        assertTrue(
            "每个失败源用 forEach 启动子协程",
            batch.contains("failedIds.forEach { id ->"),
        )
        assertEquals("每个失败源只调用一次 fetchSource", 1, count(batch, fetchCall))
        assertTrue(batch.contains("val mirrors = prefs.clmMirrors"))
        assertTrue(batch.contains("val proxyUrl = prefs.proxyUrl"))
    }

    @Test
    fun retryBatch_usesSupervisorScope_registersOnlyOneParentJob_andChecksTokenBeforeLaunch() {
        val batch = extractFunction(viewModelSource(), "fun retryFailedSources(")
        assertTrue("单个来源失败不得取消同批其它来源", batch.contains("supervisorScope {"))
        assertEquals("整批只能有一个 supervisorScope", 1, count(batch, "supervisorScope {"))

        val jobIdx = batch.indexOf("val job = viewModelScope.launch {")
        assertTrue("整批只能启动一个父协程", jobIdx >= 0)
        assertEquals("不得为每个失败源单独 viewModelScope.launch", 1, count(batch, "viewModelScope.launch {"))

        val jobBlock = braceBlock(batch, jobIdx)
        val guardIdx = jobBlock.indexOf("if (token != searchToken) return@launch")
        val scopeIdx = jobBlock.indexOf("supervisorScope {")
        val forEachIdx = jobBlock.indexOf("failedIds.forEach { id ->")
        assertTrue("父协程必须先校验 token，避免旧批次启动", guardIdx >= 0)
        assertTrue("token 校验必须在 supervisorScope 之前", scopeIdx > guardIdx)
        assertTrue("子协程必须来自 failedIds.forEach", forEachIdx > scopeIdx)
        assertTrue("子协程仍要经共享 Semaphore", jobBlock.contains("sourceFetchSemaphore.withPermit {"))
        assertTrue("子协程在 withPermit 内调用 fetchSource", braceBlock(jobBlock, jobBlock.indexOf("sourceFetchSemaphore.withPermit {")).contains(fetchCall))

        assertEquals("整批只能登记一次 auxiliaryJobs.add(job)", 1, count(batch, "auxiliaryJobs.add(job)"))
        assertTrue("登记前清理已完成任务", batch.contains("auxiliaryJobs.removeAll { it.isCompleted }"))
        val addIdx = batch.indexOf("auxiliaryJobs.add(job)")
        assertTrue("父 Job 必须在 supervisorScope 声明之后登记，且仅登记父 Job", addIdx > jobIdx && addIdx > scopeIdx)
        assertFalse("不得把子 Job 单独加入 auxiliaryJobs", batch.contains("auxiliaryJobs.add(launch"))
    }

    @Test
    fun retrySource_keepsImmediateLoadingWithoutReordering_thenSingleJob_gatedBySharedSemaphore() {
        val single = extractFunction(viewModelSource(), "fun retrySource(")
        assertTrue("拒绝全部、空值和未知来源", single.contains("if (id !in validSourceIds) return"))
        assertTrue(
            "已在加载的来源不重复发起同源请求",
            single.contains("if (s.sourceStatuses.any { it.id == id && it.state == SourceLoadState.LOADING }) return"),
        )
        assertTrue(
            "保持即时置 LOADING 并重置进度",
            single.contains("st.copy(state = SourceLoadState.LOADING, count = 0, latencyMs = null, error = \"\")"),
        )
        assertTrue(single.contains("cur.withRetryStatuses(newStatuses)"))
        assertFalse("单源开始重试时不能提前全排", single.contains("rebuild("))

        val updateIdx = single.indexOf("_state.update { cur ->")
        val jobIdx = single.indexOf("val job = viewModelScope.launch {")
        assertTrue("必须先同步写入 LOADING，再创建后台任务", updateIdx in 0 until jobIdx)
        assertTrue(single.contains("auxiliaryJobs.removeAll { it.isCompleted }"))
        assertTrue(single.contains("auxiliaryJobs.add(job)"))
        assertTrue("父任务启动前校验 token", single.contains("if (token != searchToken) return@launch"))
        assertTrue(single.contains("startSearch(sourceOverride = id)"))
        assertTrue(single.contains("showMessage(\"请先输入关键词开始搜索\")"))
    }

    @Test
    fun ensureSourceFetched_stillSilentlyRetriesSingleSource() {
        val ensure = extractFunction(viewModelSource(), "private fun ensureSourceFetched(")
        assertTrue("已有本地数据的来源直接返回", ensure.contains("if (perSource.containsKey(sourceId)) return"))
        assertTrue("无搜索词直接返回", ensure.contains("if (s.activeQuery.isBlank()) return"))
        assertTrue(
            "正在加载的来源直接返回（不重复发起）",
            ensure.contains("if (s.sourceStatuses.any { it.id == sourceId && it.state == SourceLoadState.LOADING }) return"),
        )
        assertTrue("静默补查仍委托 retrySource", ensure.contains("retrySource(sourceId)"))
        assertFalse("静默补查不得弹提示", ensure.contains("showMessage("))
    }

    @Test
    fun cancelPaths_stillCancelAuxiliaryJobs_andBothRetryPathsRegisterTheirJob() {
        val vm = viewModelSource()
        val cancel = extractFunction(vm, "private fun cancelAuxiliaryJobs()")
        assertTrue(cancel.contains("auxiliaryJobs.forEach { it.cancel() }"))
        assertTrue(cancel.contains("auxiliaryJobs.clear()"))

        assertTrue(extractFunction(vm, "private fun launchSearch(").contains("cancelAuxiliaryJobs()"))
        assertTrue(extractFunction(vm, "fun cancelSearch()").contains("cancelAuxiliaryJobs()"))
        assertTrue(extractFunction(vm, "fun goHome()").contains("cancelAuxiliaryJobs()"))

        // 两个重试入口都必须把 Job 放进 auxiliaryJobs，取消/新搜索/返回首页才能取消整批。
        assertTrue(extractFunction(vm, "fun retrySource(").contains("auxiliaryJobs.add(job)"))
        assertTrue(extractFunction(vm, "fun retryFailedSources(").contains("auxiliaryJobs.add(job)"))
    }

    @Test
    fun retryBatchPolicy_isPureKotlin_withOnlyModelImports() {
        val helper = sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/RetryBatchPolicy.kt")
            .readText(Charsets.UTF_8)
        assertTrue(helper.contains("package com.qiukkkk.btsearch.vm"))
        assertTrue(helper.contains("object RetryBatchPolicy"))
        assertTrue(helper.contains("fun failedSourceIds(statuses: List<SourceStatus>): List<String>"))
        assertTrue(helper.contains("fun markLoading("))

        val imports = Regex("(?m)^import\\s+([^\\s]+)").findAll(helper).map { it.groupValues[1] }.toList()
        assertTrue(imports.isNotEmpty())
        assertTrue(
            "RetryBatchPolicy 只允许导入 model：$imports",
            imports.all { it.startsWith("com.qiukkkk.btsearch.model.") },
        )
        listOf(
            "import android.",
            "import androidx.",
            "SharedPreferences",
            "OkHttp",
            "viewModelScope",
            "kotlinx.coroutines",
        ).forEach { forbidden ->
            assertFalse("纯 Kotlin helper 不应依赖 $forbidden", helper.contains(forbidden))
        }

        // ViewModel 的批量路径确实使用该 helper。
        val vm = viewModelSource()
        assertTrue(vm.contains("RetryBatchPolicy.failedSourceIds(s.sourceStatuses)"))
        assertTrue(vm.contains("RetryBatchPolicy.markLoading(cur.sourceStatuses, failedIds, ::labelOf)"))
    }
}
