package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.SourceFilterPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 19 R19-02：清空来源筛选回到「全部源」时不补查缺失来源的纯策略 + 源码契约测试。
 *
 * 缺陷：单源刷新后 perSource 只有该源；清除来源筛选/移除最后一个选中源只做本地 rebuild，
 * 界面显示「全部源」但结果只含部分源，导出也缺源。
 *
 * 修复：回到「全部源」且此前确有选中源、已搜索、activeQuery 非空时调用 restartForCurrentQuery()，
 * 重新拉全部启用源（清空旧 perSource、全部启用源置 LOADING、取消旧搜索）；重复清除与全部源态不重取。
 */
class SourceFilterPolicyTest {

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

    private fun viewModelSource(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)

    private fun searchScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt").readText(Charsets.UTF_8)

    /* ============================== 纯策略 ============================== */

    @Test
    fun hasSourceSelection_distinguishesAllSourcesFromAnySelection() {
        assertFalse(SourceFilterPolicy.hasSourceSelection(emptySet(), "all"))
        assertFalse("旧字段也为 all 才算全部源", SourceFilterPolicy.hasSourceSelection(emptySet(), "all"))
        assertTrue("单选集合", SourceFilterPolicy.hasSourceSelection(setOf("nyaa"), "nyaa"))
        assertTrue("多选集合", SourceFilterPolicy.hasSourceSelection(setOf("nyaa", "clm"), "multi"))
        assertTrue("兼容旧状态：仅 selectedSource 非 all", SourceFilterPolicy.hasSourceSelection(emptySet(), "nyaa"))
    }

    @Test
    fun clearRefetchOnlyWhenThereWasSelectionAndActiveSearch() {
        assertTrue(
            "单源/多选筛选 → 清除，且有生效关键词：必须补查全部启用源",
            SourceFilterPolicy.needsRefetchAllAfterClear(hadSelection = true, hasSearched = true, activeQuery = "Frieren"),
        )
        assertFalse(
            "重复清除：当前已是全部源（hadSelection=false）不重复请求",
            SourceFilterPolicy.needsRefetchAllAfterClear(hadSelection = false, hasSearched = true, activeQuery = "Frieren"),
        )
        assertFalse(
            "未搜索过只本地清筛选",
            SourceFilterPolicy.needsRefetchAllAfterClear(hadSelection = true, hasSearched = false, activeQuery = "Frieren"),
        )
        assertFalse(
            "无 active query 只本地清筛选",
            SourceFilterPolicy.needsRefetchAllAfterClear(hadSelection = true, hasSearched = true, activeQuery = ""),
        )
        assertFalse(
            "active query 仅空白不算生效关键词",
            SourceFilterPolicy.needsRefetchAllAfterClear(hadSelection = true, hasSearched = true, activeQuery = "   "),
        )
    }

    @Test
    fun toggleRefetchOnlyWhenRemovingTheLastSelectedSource() {
        assertTrue(
            "单源选中 → 移除该源（回到全部源）：必须补查",
            SourceFilterPolicy.needsRefetchAllAfterToggle(setOf("nyaa"), "nyaa", hasSearched = true, activeQuery = "Frieren"),
        )
        assertFalse(
            "移除后仍有其它选中源：只本地过滤，不补查",
            SourceFilterPolicy.needsRefetchAllAfterToggle(setOf("nyaa", "clm"), "nyaa", hasSearched = true, activeQuery = "Frieren"),
        )
        assertFalse(
            "全部源态点选某源（新增）：走 ensureSourceFetched(id)，不是回到全部源",
            SourceFilterPolicy.needsRefetchAllAfterToggle(emptySet(), "nyaa", hasSearched = true, activeQuery = "Frieren"),
        )
        assertFalse(
            "未选中的源不会触发移除逻辑",
            SourceFilterPolicy.needsRefetchAllAfterToggle(setOf("clm"), "nyaa", hasSearched = true, activeQuery = "Frieren"),
        )
        assertFalse(
            "未搜索过不补查",
            SourceFilterPolicy.needsRefetchAllAfterToggle(setOf("nyaa"), "nyaa", hasSearched = false, activeQuery = "Frieren"),
        )
        assertFalse(
            "无 active query 不补查",
            SourceFilterPolicy.needsRefetchAllAfterToggle(setOf("nyaa"), "nyaa", hasSearched = true, activeQuery = ""),
        )
        assertFalse(
            "active query 仅空白不补查",
            SourceFilterPolicy.needsRefetchAllAfterToggle(setOf("nyaa"), "nyaa", hasSearched = true, activeQuery = "  "),
        )
    }

    /* ============================== ViewModel 契约 ============================== */

    @Test
    fun clearSelectedSources_clearsLocally_thenRefetchesAllOnlyWhenPolicySaysSo() {
        val body = extractFunction(viewModelSource(), "fun clearSelectedSources()")
        val beforeIndex = body.indexOf("val before = _state.value")
        val hadIndex = body.indexOf("SourceFilterPolicy.hasSourceSelection(before.selectedSources, before.selectedSource)")
        val policyIndex = body.indexOf("SourceFilterPolicy.needsRefetchAllAfterClear(")
        val updateIndex = body.indexOf("_state.update")
        val restartIndex = body.indexOf("restartForCurrentQuery()")
        assertTrue("必须先取旧状态判断是否真有选中源", beforeIndex >= 0 && hadIndex > beforeIndex)
        assertTrue("必须用纯策略判断是否需要补查", policyIndex > hadIndex)
        assertTrue("先本地清掉来源筛选", updateIndex > policyIndex)
        assertTrue("策略为真时调用 restartForCurrentQuery()", restartIndex > updateIndex)
        assertTrue(body.contains("if (needsRefetchAll)"))
        assertTrue(body.contains("selectedSources = emptySet()"))
        assertTrue(body.contains("selectedSource = SourceFilterPolicy.ALL_SOURCE_KEY"))
        assertFalse("clearSelectedSources 不得递归调用自身", body.contains("clearSelectedSources()"))
        assertFalse("不得在清理前重启（会按旧选中源再搜一次）", restartIndex < updateIndex)
    }

    @Test
    fun toggleSelectedSource_removingLastSourceRestartsAll_otherwiseEnsureOnlyNewSource() {
        val body = extractFunction(viewModelSource(), "fun toggleSelectedSource(sourceId: String)")
        val helperIndex = body.indexOf("SourceFilterPolicy.needsRefetchAllAfterToggle(")
        val updateIndex = body.indexOf("_state.update")
        val restartIndex = body.indexOf("restartForCurrentQuery()")
        val ensureIndex = body.indexOf("ensureSourceFetched(id)")
        assertTrue("必须用纯策略判断是否移除最后一个选中源", helperIndex >= 0)
        assertTrue("判断必须在状态更新前取旧选中集合", helperIndex < updateIndex)
        assertTrue("更新后回到全部源时调用 restartForCurrentQuery()", restartIndex > updateIndex)
        assertTrue("新增来源仍走 ensureSourceFetched(id)", ensureIndex > updateIndex)
        assertTrue(body.contains("if (returnedToAll) {"))
        assertTrue(body.contains("} else if (added) {"))
        assertFalse("toggle 不得递归调用 clearSelectedSources", body.contains("clearSelectedSources()"))
        assertFalse("toggle 不得递归调用 toggleSelectedSource", body.contains("toggleSelectedSource("))
    }

    @Test
    fun restartForCurrentQuery_refetchesAllEnabledSources_whenSelectionIsCleared() {
        val vm = viewModelSource()
        val restart = extractFunction(vm, "private fun restartForCurrentQuery()")
        // 清空选中集合后：selectedSources 为空、selectedSource == "all" → targetSource = "all"。
        assertTrue(restart.contains("s.selectedSources.isNotEmpty() -> \"multi\""))
        assertTrue(restart.contains("s.selectedSource == \"all\" || s.selectedSource in validSourceIds -> s.selectedSource"))
        assertTrue(restart.contains("else -> \"all\""))
        assertTrue(restart.contains("launchSearch("))
        assertTrue(restart.contains("setQueryField = false"))
        assertTrue(restart.contains("recordHistory = false"))
        assertFalse("restartForCurrentQuery 不得回到 clearSelectedSources 形成递归", restart.contains("clearSelectedSources"))

        val launch = extractFunction(vm, "private fun launchSearch(")
        // "all" → targets = 全部启用源；每个目标初始 LOADING；旧 perSource 清空；逐源 fetchSource。
        assertTrue(launch.contains("val enabledIds = ALL_SOURCES.filter { it.id in prefs.enabledSources }.map { it.id }"))
        assertTrue(launch.contains("else -> enabledIds"))
        val clearIndex = launch.indexOf("perSource.clear()")
        val statusIndex = launch.indexOf("SourceStatus(id = id, label = labelOf(id), state = SourceLoadState.LOADING)")
        val fetchIndex = launch.indexOf("fetchSource(token, id, keyword, mode, mirrors, proxyUrl)")
        assertTrue("重启必须清掉旧 perSource（单源刷新残留不能留到「全部源」）", clearIndex >= 0)
        assertTrue("全部启用源必须进入 LOADING", statusIndex > clearIndex)
        assertTrue("全部启用源必须逐个发起请求", fetchIndex > statusIndex)
        assertTrue(launch.contains("SearchBudgetPolicy.prioritizedLaunchOrder(targets).forEach { id ->"))
        // 重启先取消旧搜索并换 token，旧源的迟到结果不会回填进「全部源」结果。
        assertTrue(launch.contains("searchJob?.cancel()"))
        assertTrue(launch.contains("val token = rebuildCoordinator.onNewSearchOrReset()"))
        assertTrue(launch.contains("state = SourceLoadState.LOADING"))
    }

    /* ============================== 入口接线 ============================== */

    @Test
    fun allUiPathsBackToAllSources_routeThroughClearSelectedSources() {
        val search = searchScreen()
        // 来源胶囊右侧清除按钮 / 空态「查看全部源」 / 来源选择器「全部源」。
        assertTrue(search.contains("onClearSelectedSources = { viewModel.clearSelectedSources() }"))
        assertTrue(search.contains("onClearSelected = { viewModel.clearSelectedSources() }"))
        assertTrue(search.contains("onToggleSource = { id -> viewModel.toggleSelectedSource(id) }"))

        val picker = extractFunction(search, "private fun SourcePickerBottomSheet(")
        val allLabelIndex = picker.indexOf("Text(\"全部源\"")
        assertTrue("来源选择器保留「全部源」入口", allLabelIndex >= 0)
        val buttonStart = picker.lastIndexOf("TextButton(", allLabelIndex)
        assertTrue(buttonStart >= 0)
        assertTrue(
            "选择器「全部源」必须走 onClearSelected（同一 clearSelectedSources 路径）",
            picker.substring(buttonStart, allLabelIndex).contains("onClick = onClearSelected"),
        )

        val empty = extractFunction(search, "private fun EmptyResultsPlaceholder(")
        assertTrue(empty.contains("Button(onClick = onClearSelectedSources)"))
        assertTrue(empty.contains("Text(\"查看全部源\")"))

        // 兼容入口 selectSource("all") 仍路由到 clearSelectedSources。
        val selectSource = extractFunction(viewModelSource(), "fun selectSource(src: String)")
        assertTrue(selectSource.contains("clearSelectedSources()"))
    }
}
