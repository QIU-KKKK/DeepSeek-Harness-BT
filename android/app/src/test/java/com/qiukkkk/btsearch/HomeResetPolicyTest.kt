package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.decodeSavedFilters
import com.qiukkkk.btsearch.data.editSavedFilters
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.qiukkkk.btsearch.data.HistoryChange
import com.qiukkkk.btsearch.data.HistorySnapshot
import com.qiukkkk.btsearch.data.PrefsStore
import com.qiukkkk.btsearch.vm.HistoryWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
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
import com.qiukkkk.btsearch.vm.HealthResultList
import com.qiukkkk.btsearch.vm.UiState
import com.qiukkkk.btsearch.vm.persistSavedFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * 阶段 19 R19-03：goHome() 漏清 fileType 的回归测试。
 *
 * 缺陷：goHome 重置 typeFilter/filterText/quickFilters/filterTokens/sizeRange/timeRange/matchMode，
 * 但漏了 fileType = FileType.ALL，回首页后旧文件类型继续隐式过滤下一次搜索。
 *
 * 修复：把首页清理字段抽成纯 Kotlin 的 UiState.clearedForHome()（新增 fileType = ALL），
 * goHome 只调用它；JVM 测试对全部清理字段/保留字段逐项断言，防止再次漏字段。
 */
class HomeResetPolicyTest {

    /** 仅替换持久介质。沿用生产 DataStore.edit、JSON、写入队列和版本检查。 */
    private class MemoryHistory : DataStore<Preferences> {
        private val lock = Mutex()
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            lock.withLock { transform(data.value).also { data.value = it } }
        suspend fun commit(change: HistoryChange) = PrefsStore.commitHistory(this, change)
    }

    @Test
    fun twentyInterleavingsDeleteOnlyTheClickedKeyAndRejectStaleClearEvenAtEqualCount() = runTest {
        repeat(20) {
            val disk = MemoryHistory()
            disk.commit(HistoryChange.Add("乙"))
            val initial = disk.commit(HistoryChange.Add("甲")).snapshot
            val left = MutableStateFlow(UiState())
            val right = MutableStateFlow(UiState())
            val release = CompletableDeferred<Unit>()
            val a = HistoryWriter(left, this) { operation ->
                release.await()
                disk.commit(operation)
            }
            val b = HistoryWriter(right, this, disk::commit)
            a.accept(initial)
            b.accept(initial)
            val removing = a.submit(HistoryChange.Remove("乙"))
            b.submit(HistoryChange.Add("丙")).join()
            release.complete(Unit)
            removing.join()
            assertEquals(listOf("丙", "甲"), left.value.history)
            val afterRemove = disk.data.value
            b.submit(HistoryChange.Remove("乙")).join()
            assertEquals(afterRemove, disk.data.value)
            assertTrue(right.value.snackbarMessage.orEmpty().contains("不存在"))
            assertEquals(left.value.history, right.value.history)
            val stale = left.value.historySnapshot
            b.submit(HistoryChange.Remove("甲")).join()
            b.submit(HistoryChange.Add("丁")).join()
            assertEquals(stale.clearCount, right.value.historySnapshot.clearCount)
            val beforeClear = disk.data.value
            a.submit(HistoryChange.Clear(stale)).join()
            assertEquals(beforeClear, disk.data.value)
            assertEquals(listOf("丁", "丙"), left.value.history)
            assertTrue(left.value.snackbarMessage.orEmpty().contains("未清空"))
            val confirmed = left.value.historySnapshot
            // 同一个词被移除又加入，显示内容相同，旧确认版本仍然失效。
            b.submit(HistoryChange.Remove("丁")).join()
            b.submit(HistoryChange.Add("丁")).join()
            a.submit(HistoryChange.Clear(confirmed)).join()
            assertEquals(confirmed.recent, left.value.history)
            assertTrue(left.value.historyRevision > confirmed.revision)
        }
        println("BT-04a cross-window rounds=20 wrong-removals=0 stale-clears=0")
    }

    @Test
    fun twentyQueuedWriteSchedulesSerializeOneWindowPreserveTheOtherAndDropLateCallbacks() = runTest {
        repeat(20) {
            val disk = MemoryHistory()
            val left = MutableStateFlow(UiState())
            val right = MutableStateFlow(UiState())
            val finishFirst = CompletableDeferred<Unit>()
            var entered = 0
            val a = HistoryWriter(left, this) { op ->
                entered++
                val snapshot = disk.commit(op)
                if (entered == 1) finishFirst.await()
                snapshot
            }
            val b = HistoryWriter(right, this, disk::commit)
            val first = a.submit(HistoryChange.Add("a"))
            val second = a.submit(HistoryChange.Add("A"))
            val third = a.submit(HistoryChange.Remove("a"))
            assertEquals(1, entered)
            b.submit(HistoryChange.Add("b")).join()
            val newest = right.value.historySnapshot
            a.accept(newest)
            finishFirst.complete(Unit)
            first.join()
            second.join()
            third.join()
            assertEquals(3, entered)
            assertEquals(listOf("A", "b"), left.value.history)
            a.accept(newest)
            assertEquals(listOf("A", "b"), left.value.history)
            assertEquals(left.value.historySnapshot, disk.commit(HistoryChange.Remove("missing")).snapshot)
            a.submit(HistoryChange.Add("b")).join()
            assertEquals(listOf("b", "A"), left.value.history)
        }
        println("BT-04a queued schedules=20 lost-additions=0 resurrections=0")
    }

    @Test
    fun twentyCountsRespectPinsIgnoreTagsAndNeverClearAfterExternalPinChanges() = runTest {
        val tags = stringPreferencesKey("favorite_tags_json")
        repeat(20) {
            val disk = MemoryHistory()
            disk.edit { it[tags] = """["tag"]""" }
            disk.commit(HistoryChange.Add("A"))
            val original = disk.commit(HistoryChange.Add("a")).snapshot
            val pinned = disk.commit(HistoryChange.Pin("A", enabled = true)).snapshot
            assertEquals(2, original.clearCount)
            assertEquals(1, pinned.clearCount)
            assertEquals(listOf("A", "a"), pinned.visible)
            assertEquals(pinned, disk.commit(HistoryChange.Remove("A")).snapshot)
            assertEquals(pinned, disk.commit(HistoryChange.Clear(original)).snapshot)
            val result = disk.commit(HistoryChange.Clear(pinned))
            assertEquals(listOf("A"), result.snapshot.pinned)
            assertEquals(listOf("A"), result.snapshot.visible)
            assertEquals(0, result.snapshot.clearCount)
            assertTrue(result.message.orEmpty().contains("已清空 1 条"))
            assertEquals("""["tag"]""", disk.data.value[tags])
            assertEquals(result.snapshot, disk.commit(HistoryChange.Pin("a", enabled = true)).snapshot)
        }
        println("BT-04a counted clears=20 changed-pins-protected=20 tag-mutations=0")
    }

    @Test
    fun historyReadOrWriteFailureDoesNotEraseOriginalOrAnnounceSuccess() = runTest {
        val key = stringPreferencesKey("history_json")
        val disk = MemoryHistory()
        val state = MutableStateFlow(UiState(history = listOf("kept")))
        val bad = HistoryWriter(state, this, disk::commit)
        disk.edit { it[key] = """["unreadable",null]""" }
        val original = disk.data.value
        bad.submit(HistoryChange.Add("attempt")).join()
        assertEquals(original, disk.data.value)
        assertEquals(listOf("kept"), state.value.history)
        assertTrue(state.value.historyReadFailed)
        val refusing = HistoryWriter(state, this) { throw IOException("synthetic") }
        refusing.submit(HistoryChange.Clear(state.value.historySnapshot)).join()
        assertEquals(listOf("kept"), state.value.history)
        assertFalse(state.value.snackbarMessage.orEmpty().contains("已清空"))
        refusing.accept(HistorySnapshot(listOf("recovered")))
        assertFalse(state.value.historyReadFailed)
        assertEquals(listOf("recovered"), state.value.history)
    }

    @Test
    fun recentSearchWritesMustRecheckTheLatestStoredListInsteadOfReplacingItWithAStaleCopy() {
        val root = "app/src/main/java/com/qiukkkk/btsearch"
        val vm = sourceFile("$root/vm/MainViewModel.kt").readText()
        val prefs = sourceFile("$root/data/PrefsStore.kt").readText()
        assertFalse("旧窗口整表回写会丢掉外部新增", vm.contains("store.saveHistory(list)"))
        assertFalse("旧窗口同一词的大小写变体可能被一起删掉", vm.contains("it == kw || it == clean"))
        assertTrue("写入时需在事务中重新读取", prefs.contains("commitHistory("))
    }

    @Test
    fun bothClearEntrancesRequireTheSameCountedConfirmationSnapshot() {
        val root = "app/src/main/java/com/qiukkkk/btsearch/ui/screens"
        val home = sourceFile("$root/SearchScreen.kt").readText()
        val settings = sourceFile("$root/SettingsScreen.kt").readText()
        assertFalse("首页不能点击后直接清空", home.contains("onClick = { onClearHistory() }"))
        assertTrue(home.contains("HistoryClearDialog(") && settings.contains("HistoryClearDialog("))
        assertTrue(home.contains("confirmed.clearCount") && home.contains("置顶搜索和收藏标签会保留"))
        assertTrue(home.contains("clearHistorySnapshot = history"))
        assertTrue(settings.contains("clearHistorySnapshot = state.historySnapshot"))
        assertTrue(home.contains("orderedHistory.getOrNull(index + 1) ?: orderedHistory.getOrNull(index - 1)"))
        assertTrue(home.contains("request.requestFocus()"))
        assertFalse("设置页也必须提交用户确认的范围", settings.contains("viewModel.clearHistory()"))
    }

    @Test
    fun savedFilters_saveOnlyLocalConditions_andApplyAcrossHomeAndRestart() {
        val old = dirtyState().copy(
            filterText = "  字幕 组  -英语  ",
            filterTokens = linkedSetOf("HEVC", "-cam ts"),
            quickFilters = setOf("ungrabbed", "4k", "seed5"),
            fileType = FileType.VIDEO,
            sizeRange = SizeRange.G1_TO_5G,
            timeRange = TimeRange.D7,
        )
        val item = old.currentFilter()
        assertEquals("字幕 组  -英语 HEVC -cam -ts", item.text)
        assertEquals("「字幕 组  -英语 HEVC -cam -ts」 · 4K · ≥5种 · 未取用 · 视频 · 1–5GB · 7天内", item.summary)
        val saved = editSavedFilters(emptyList(), item, remove = false)
        assertNull(saved.warning)
        val home = old.copy(savedFilters = saved.items).clearedForHome()
        assertEquals(0, home.secondaryFilterCount)
        assertEquals(listOf(item), home.savedFilters)
        val encoded = Json.encodeToString(saved.items)
        assertFalse(encoded.contains(old.activeQuery))
        assertFalse(encoded.contains("matchMode"))
        assertFalse(encoded.contains("selectedSources"))
        assertFalse(encoded.contains("sortField"))
        val after = UiState(savedFilters = decodeSavedFilters(encoded).items)
        assertEquals(0, after.secondaryFilterCount)
        val searching = after.copy(
            query = "new draft", activeQuery = "other query", hasSearched = true,
            selectedSource = "clm", selectedSources = setOf("clm"),
            sortField = SortField.SIZE, sortOrder = SortOrder.ASC, matchMode = MatchMode.PRECISE,
            typeFilter = "动画", filterTokens = setOf("-old"), filterText = "old",
            quickFilters = setOf("batch"), fileType = FileType.AUDIO,
            sizeRange = SizeRange.LT_1G, timeRange = TimeRange.D1, pendingNewCount = 6,
            grabbedKeys = setOf("grabbed"), favoriteTags = listOf("tag"),
        )
        val applied = requireNotNull(searching.usingSavedFilter(item))
        assertEquals(
            searching.copy(
                filterText = item.text, filterTokens = emptySet(), quickFilters = item.quickFilters,
                fileType = item.fileType, sizeRange = item.sizeRange, timeRange = item.timeRange, pendingNewCount = 0,
            ),
            applied,
        )
        assertEquals(item, applied.currentFilter())
    }

    @Test
    fun savedFilters_trimAndCaseFoldWithoutRewritingWhitespace_limitAndRemoveByValue() {
        val first = UiState(filterText = "  A  b ", quickFilters = linkedSetOf("4k", "hevc")).currentFilter()
        val duplicate = first.copy(text = "a  B", quickFilters = linkedSetOf("hevc", "4k"))
        assertEquals("A  b", first.text)
        assertNotNull(duplicate.saveDisabledReason(listOf(first)))
        assertNull(first.copy(text = "A b").saveDisabledReason(listOf(first)))
        assertNull(first.copy(timeRange = TimeRange.D7).saveDisabledReason(listOf(first)))
        val repeated = editSavedFilters(listOf(first), duplicate, remove = false)
        assertNotNull(repeated.warning)
        assertEquals(listOf(first), repeated.items)
        var entries = listOf(first)
        for (i in 2..8) entries = editSavedFilters(entries, first.copy(text = "group $i"), remove = false).items
        assertEquals(8, entries.size)
        assertEquals("group 8", entries.first().text)
        assertEquals(first, entries.last())
        val overflow = editSavedFilters(entries, first.copy(text = "extra"), remove = false)
        assertNotNull(overflow.warning)
        assertEquals(entries, overflow.items)
        val removed = editSavedFilters(entries, entries[2], remove = true)
        assertEquals(entries.take(2) + entries.drop(3), removed.items)
        val stale = editSavedFilters(removed.items, entries[2], remove = true)
        assertEquals(removed.items, stale.items)
        assertNotNull(stale.warning)
        val state = dirtyState().copy(savedFilters = stale.items)
        assertNull(state.usingSavedFilter(entries[2]))
    }

    @Test
    fun savedFilters_emptyUnknownOversizeAndCorruptDataNeverClearTheActiveFilter() {
        val blank = UiState(filterText = "   ").currentFilter()
        val valid = blank.copy(text = "🎬".repeat(128))
        assertNull(valid.saveDisabledReason(emptyList()))
        val bad = listOf(blank, valid.copy(text = valid.text + "a"), valid.copy(quickFilters = setOf("unknown")))
        for (item in bad) {
            assertNotNull(item.saveDisabledReason(emptyList()))
            assertNull(dirtyState().copy(savedFilters = listOf(item)).usingSavedFilter(item))
        }
        val good = Json.encodeToString(valid)
        val unknownEnum = good.replace("\"fileType\":\"ALL\"", "\"fileType\":\"FUTURE\"")
        assertTrue(unknownEnum != good)
        val parsed = decodeSavedFilters("[{},null,$unknownEnum,$good,$good]")
        assertTrue(parsed.corrupt)
        assertEquals(listOf(valid), parsed.items)
        assertTrue(decodeSavedFilters("{").corrupt)
        assertTrue(decodeSavedFilters("[]".repeat(17000)).corrupt)
        assertFalse(decodeSavedFilters(null).corrupt)
        assertEquals(emptyList<SavedFilter>(), decodeSavedFilters(null).items)
    }

    @Test
    fun savedFilters_failedWriteNeverClaimsSuccess_andNeverSwallowsCancellation() = runBlocking {
        val item = UiState(quickFilters = setOf("ungrabbed")).currentFilter()
        assertEquals("未取用", item.summary)
        for (remove in listOf(false, true)) {
            assertNull(persistSavedFilter(item, remove) { _, _ -> throw IOException("no space") })
            val cancelled = runCatching {
                persistSavedFilter(item, remove) { _, _ -> throw CancellationException() }
            }.exceptionOrNull()
            assertTrue(cancelled is CancellationException)
        }
        val result = persistSavedFilter(item, false) { filter, remove -> editSavedFilters(emptyList(), filter, remove) }
        assertEquals(listOf(item), result?.items)
    }

    @Test
    fun savedFilters_reuseAfterGoingHome_rebuildsLocallyWithoutStartingAnotherSearch() {
        val home = dirtyState().clearedForHome()
        assertEquals("", home.filterText)
        assertTrue(home.quickFilters.isEmpty())
        val root = "app/src/main/java/com/qiukkkk/btsearch"
        val ui = sourceFile("$root/ui/screens/SearchScreen.kt").readText()
        val vm = sourceFile("$root/vm/MainViewModel.kt").readText()
        assertTrue("返回首页后需要可复用的常用筛选入口", ui.contains("常用筛选"))
        assertTrue(ui.contains("保存当前筛选"))
        assertTrue(ui.contains("viewModel.applySavedFilter("))
        val apply = extractFunction(vm, "fun applySavedFilter(")
        assertEquals(1, Regex("rebuild\\(").findAll(apply).count())
        listOf("restartForCurrentQuery", "launchSearch", "retrySource", "ensureSourceFetched", "clearSecondaryFilters").forEach {
            assertFalse("套用本地筛选不得重取来源或改变主搜索条件", apply.contains(it))
        }
    }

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

    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val braceOpen = source.indexOf('{', start)
        require(braceOpen >= 0) { "找不到函数体：$signatureStart" }
        var depth = 0
        var i = braceOpen
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(braceOpen, i + 1)
                }
            }
            i++
        }
        error("函数花括号未闭合：$signatureStart")
    }

    private fun dirtyState(): UiState {
        val favorite = BtItem(id = "fav1", title = "Favorite", source = "nyaa")
        val result = BtItem(id = "r1", title = "Result", source = "clm")
        return UiState(
            query = " typed ",
            activeQuery = "Frieren",
            selectedSource = "multi",
            selectedSources = setOf("nyaa", "clm"),
            matchMode = MatchMode.PRECISE,
            typeFilter = "动画",
            fileType = FileType.VIDEO,
            sortField = SortField.SEEDERS,
            sortOrder = SortOrder.ASC,
            filterText = "1080p",
            quickFilters = setOf("4k", "seeded"),
            sizeRange = SizeRange.G1_TO_5G,
            timeRange = TimeRange.D7,
            hasSearched = true,
            initialLoadDone = true,
            sourceStatuses = listOf(SourceStatus("nyaa", "Nyaa", SourceLoadState.OK, 3)),
            mergedPool = listOf(result),
            visibleItems = listOf(result),
            pendingNewCount = 2,
            totalPoolCount = 3,
            selectedKeys = setOf(result.canonicalKey()),
            prefs = AppPrefs(appendTrackers = false, favSort = "title"),
            favorites = listOf(favorite),
            history = listOf("Frieren"),
            pinnedHistory = listOf("Frieren"),
            favoriteTags = listOf("anime"),
            grabbedKeys = setOf(favorite.canonicalKey()),
            healthResults = HealthResultList(listOf(HealthResult("nyaa", "Nyaa", true, 120, "HTTP 200"))),
            healthLoading = true,
            snackbarMessage = "hello",
            filterTokens = setOf("1080p", "-cam"),
        )
    }

    @Test
    fun clearedForHome_resetsEverySearchFilterAndSelectionField_includingFileType() {
        val cleared = dirtyState().clearedForHome()

        assertEquals("query", "", cleared.query)
        assertEquals("activeQuery", "", cleared.activeQuery)
        assertEquals("selectedSource", "all", cleared.selectedSource)
        assertEquals("selectedSources", emptySet<String>(), cleared.selectedSources)
        assertEquals("matchMode", MatchMode.BROAD, cleared.matchMode)
        assertEquals("typeFilter", "全部", cleared.typeFilter)
        assertEquals("fileType 必须回到 ALL，否则旧文件类型继续隐式过滤下一次搜索", FileType.ALL, cleared.fileType)
        assertEquals("filterText", "", cleared.filterText)
        assertEquals("quickFilters", emptySet<String>(), cleared.quickFilters)
        assertEquals("filterTokens", emptySet<String>(), cleared.filterTokens)
        assertEquals("sizeRange", SizeRange.ALL, cleared.sizeRange)
        assertEquals("timeRange", TimeRange.ALL, cleared.timeRange)
        assertFalse("hasSearched", cleared.hasSearched)
        assertTrue("sourceStatuses", cleared.sourceStatuses.isEmpty())
        assertTrue("mergedPool", cleared.mergedPool.isEmpty())
        assertTrue("visibleItems", cleared.visibleItems.isEmpty())
        assertEquals("pendingNewCount", 0, cleared.pendingNewCount)
        assertEquals("totalPoolCount", 0, cleared.totalPoolCount)
        assertTrue("selectedKeys", cleared.selectedKeys.isEmpty())
        assertFalse("首页不是搜索中", cleared.isLoading)
        assertEquals("首页无二次筛选生效项", 0, cleared.secondaryFilterCount)
    }

    @Test
    fun clearedForHome_preservesPreferencesFavoritesHistoryAndCurrentSort() {
        val before = dirtyState()
        val cleared = before.clearedForHome()

        assertEquals("prefs", before.prefs, cleared.prefs)
        assertEquals("favorites", before.favorites, cleared.favorites)
        assertEquals("history", before.history, cleared.history)
        assertEquals("pinnedHistory", before.pinnedHistory, cleared.pinnedHistory)
        assertEquals("favoriteTags", before.favoriteTags, cleared.favoriteTags)
        assertEquals("grabbedKeys", before.grabbedKeys, cleared.grabbedKeys)
        assertEquals("healthResults", before.healthResults, cleared.healthResults)
        assertEquals("healthLoading", before.healthLoading, cleared.healthLoading)
        assertEquals("snackbarMessage", before.snackbarMessage, cleared.snackbarMessage)
        assertTrue("initialLoadDone", cleared.initialLoadDone)
        // 保持现有返回首页行为：排序字段/顺序不清（首页后的下一次搜索沿用用户当前排序）。
        assertEquals("sortField", before.sortField, cleared.sortField)
        assertEquals("sortOrder", before.sortOrder, cleared.sortOrder)
    }

    @Test
    fun clearedForHome_isIdempotent_andNeverMutatesOriginalState() {
        val before = dirtyState()
        val once = before.clearedForHome()
        val twice = once.clearedForHome()
        assertEquals(once, twice)
        assertEquals("原状态不得被修改", "Frieren", before.activeQuery)
        assertEquals(FileType.VIDEO, before.fileType)
        assertEquals(setOf("nyaa", "clm"), before.selectedSources)
        // 全新的默认 UiState 清理后仍是默认值（幂等基线）。
        assertEquals(UiState().copy(initialLoadDone = true), UiState(initialLoadDone = true).clearedForHome())
    }

    @Test
    fun viewModel_goHome_usesClearedForHome_andNoLongerHandListsFields() {
        val vm = sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)
        val body = extractFunction(vm, "fun goHome()")
        assertTrue("goHome 必须统一走 s.clearedForHome()", body.contains("rebuild(s.clearedForHome())"))
        assertFalse("避免再次漏字段：goHome 不得手写字段清理列表", body.contains("typeFilter = \"全部\""))
        assertFalse(body.contains("fileType = "))
        assertFalse(body.contains("filterText = \"\""))
        assertFalse(body.contains("selectedSources = emptySet()"))
        // 现有取消/清池/回顶行为保持。
        assertTrue(body.contains("rebuildCoordinator.onNewSearchOrReset()"))
        assertTrue(body.contains("searchJob?.cancel()"))
        assertTrue(body.contains("prefsRestartJob?.cancel()"))
        assertTrue(body.contains("streamRebuildJob?.cancel()"))
        assertTrue(body.contains("cancelAuxiliaryJobs()"))
        assertTrue(body.contains("perSource.clear()"))
        assertTrue(body.contains("userPinnedAtTop = true"))

        // helper 自身必须包含全部清理字段（含 fileType = ALL）。
        val helperStart = vm.indexOf("fun clearedForHome(): UiState")
        val helperEnd = vm.indexOf("界面兼容别名", helperStart)
        assertTrue(helperStart >= 0 && helperEnd > helperStart)
        val helper = vm.substring(helperStart, helperEnd)
        listOf(
            "query = \"\"",
            "activeQuery = \"\"",
            "selectedSource = SourceFilterPolicy.ALL_SOURCE_KEY",
            "selectedSources = emptySet()",
            "matchMode = MatchMode.BROAD",
            "typeFilter = \"全部\"",
            "fileType = FileType.ALL",
            "filterText = \"\"",
            "quickFilters = emptySet()",
            "filterTokens = emptySet()",
            "sizeRange = SizeRange.ALL",
            "timeRange = TimeRange.ALL",
            "hasSearched = false",
            "sourceStatuses = emptyList()",
            "mergedPool = emptyList()",
            "visibleItems = emptyList()",
            "pendingNewCount = 0",
            "totalPoolCount = 0",
            "selectedKeys = emptySet()",
        ).forEach { marker ->
            assertTrue("clearedForHome 丢失清理字段：$marker", helper.contains(marker))
        }
    }
}
