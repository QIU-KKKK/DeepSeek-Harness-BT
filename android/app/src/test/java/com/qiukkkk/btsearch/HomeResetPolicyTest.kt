package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.HealthResult
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.model.TimeRange
import com.qiukkkk.btsearch.vm.HealthResultList
import com.qiukkkk.btsearch.vm.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
