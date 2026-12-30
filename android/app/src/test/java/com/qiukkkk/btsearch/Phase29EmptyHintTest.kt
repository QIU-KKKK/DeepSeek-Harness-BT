package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.ui.screens.SearchEmptyHintPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 29 验收：统一 EZTV 空结果提示（与插件/桌面端同步的「只看原始无结果，不看二次筛选/精准模式」）。
 *
 * 新规则（当且仅当同时成立）：
 * - `searchCompletedNormally == true`：全部来源终态且至少一个 OK（取消、全部源失败、请求级失败、
 *   加载中、无启用源等在调用处均折算为 false）；
 * - `totalPoolCount == 0`：本轮所有已拉取来源的**原始**结果总数（state.totalPoolCount，不受二次筛选
 *   / 体积 / 时间 / 广泛精准等影响）；来源原本有结果、只是被过滤清空（> 0）→ 不显示；
 * - EZTV 在实际来源范围内：显式 selectedSources 非空时看其是否含 eztv，为空时看 enabledSources。
 *
 * 与阶段 28 的差异：`hasFilters` 参数已移除；filters / 精准模式不再隐藏提示。本类保留阶段 28 的
 * 文案/样式/按钮/verticalScroll/守卫等历史覆盖，并新增 helper 无过滤入参、调用处传 state.totalPoolCount
 * （不是 otherSourcesTotalCount）等契约。
 */
class Phase29EmptyHintTest {
    @Test
    fun allFailedHeadingRequiresEverySourceToHaveFailed() {
        val error = SourceStatus("a", "A", SourceLoadState.ERROR)
        assertFalse(SearchEmptyHintPolicy.allSourcesFailed(emptyList()))
        assertTrue(SearchEmptyHintPolicy.allSourcesFailed(listOf(error)))
        for (state in SourceLoadState.values()) {
            val statuses = listOf(error, SourceStatus("b", "B", state))
            assertEquals(state == SourceLoadState.ERROR, SearchEmptyHintPolicy.allSourcesFailed(statuses))
        }
    }


    @Test
    fun eztvHintRequiresItsOwnSuccessfulEmptyResponse_evenWhenAnotherSourceSucceeded() {
        val other = SourceStatus("a", "A", SourceLoadState.OK)
        val eztv = SourceStatus("eztv", "EZTV", SourceLoadState.OK)
        assertFalse(SearchEmptyHintPolicy.completedWithEmptyEztv(emptyList()))
        assertFalse(SearchEmptyHintPolicy.completedWithEmptyEztv(listOf(other)))
        for (state in SourceLoadState.values()) {
            assertEquals(state == SourceLoadState.OK,
                SearchEmptyHintPolicy.completedWithEmptyEztv(listOf(other, eztv.copy(state = state))))
            assertEquals(state == SourceLoadState.OK || state == SourceLoadState.ERROR,
                SearchEmptyHintPolicy.completedWithEmptyEztv(listOf(eztv, other.copy(state = state))))
        }
        assertFalse(SearchEmptyHintPolicy.completedWithEmptyEztv(listOf(eztv, other.copy(count = 3))))
        assertFalse(SearchEmptyHintPolicy.completedWithEmptyEztv(listOf(eztv.copy(count = 1))))
    }

    @Test
    fun partialFailuresOfferRetryWithSameCountAsMenu_andRetainOtherActions() {
        val search = searchScreen()
        val args = callArguments(search, "EmptyResultsPlaceholder(", 0)
        assertTrue(args.contains("failedCount = failedInfos.size"))
        assertTrue(args.contains("onRetry = { viewModel.retryFailedSources() }"))
        assertTrue(args.contains("hasStoppedSources = state.sourceStatuses.any { it.state == SourceLoadState.IDLE }"))
        val body = extractFunction(search, "private fun EmptyResultsPlaceholder(")
        val branch = body.indexOf("if (failedCount > 0) {")
        assertTrue(branch >= 0)
        val retry = body.substring(braceRange(body, branch))
        assertTrue(retry.contains("\$failedCount 个来源请求失败"))
        assertTrue(retry.contains("Button(onClick = onRetry)"))
        assertTrue(retry.contains("if (allFailed) return@Column"))
        assertTrue(body.indexOf("if (hasSelectedSources) {") > branch)
    }

    private val eztvHintText =
        "提示：EZTV 只收录最新 100 条，旧剧集可能不在列表中；可切换其他来源或稍后重试。"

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

    private fun sourceText(relative: String): String =
        sourceFile(relative).readText(Charsets.UTF_8)

    private fun searchScreen(): String =
        sourceText("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")

    /** 从 [fromIndex] 起（含）第一个 '{' 开始，返回从该 '{' 到匹配 '}' 的闭区间（含两端）。 */
    private fun braceRange(source: String, fromIndex: Int): IntRange {
        val open = source.indexOf('{', fromIndex)
        require(open >= 0) { "找不到 '{'：fromIndex=$fromIndex" }
        var depth = 0
        var i = open
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return open..i
                }
            }
            i++
        }
        error("花括号未闭合：fromIndex=$fromIndex")
    }

    /** 从 Kotlin 源码中截取某个函数的花括号函数体（仅用于本仓库静态契约检查）。 */
    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        return source.substring(braceRange(source, start))
    }

    /** 从 [fromIndex] 起查找 [callStart]，返回从该调用的 '(' 到匹配 ')' 的实参区（含两端）。 */
    private fun callArguments(source: String, callStart: String, fromIndex: Int): String {
        val start = source.indexOf(callStart, fromIndex)
        require(start >= 0) { "找不到调用：$callStart（fromIndex=$fromIndex）" }
        val open = source.indexOf('(', start)
        var depth = 0
        var i = open
        while (i < source.length) {
            when (source[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return source.substring(open, i + 1)
                }
            }
            i++
        }
        error("调用括号未闭合：$callStart")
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

    private val eztvOnly = setOf("eztv")
    private val enabledBoth = setOf("eztv", "nyaa")
    private val others = setOf("nyaa", "dmhy")

    @Test
    fun eztvHint_trueForExplicitSelectionContainingEztv_whenRawPoolEmpty() {
        // 单选 {eztv}：原始 0 条、正常完成 → true。
        // 阶段 28 在 hasFilters=true（精准模式/二次筛选）时曾隐藏此提示；阶段 29 起 helper 不再有过滤入参，
        // 是否筛选/精准模式不再影响本判定（调用处契约见 callSite 测试）。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, enabledBoth, totalPoolCount = 0),
        )
        // 多选含 eztv → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("eztv", "nyaa"), setOf("nyaa"), totalPoolCount = 0),
        )
        // 显式选中 eztv 时 enabledSources 不参与判断（设置里停用也不影响显式单选/多选）。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, emptySet(), totalPoolCount = 0),
        )
        // 正常完成显式传 true、以及默认参数不传 → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                eztvOnly, eztvOnly, totalPoolCount = 0, searchCompletedNormally = true,
            ),
        )
    }

    @Test
    fun eztvHint_trueOnlyWhenAllSourcesScopeEnablesEztv() {
        // 未显式选择（全部源）：看 enabledSources 是否含 eztv。
        assertTrue(SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), enabledBoth, totalPoolCount = 0))
        assertTrue(SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), eztvOnly, totalPoolCount = 0))
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), others, totalPoolCount = 0))
        // 显式集合与启用源都为空 → 没有任何来源参与，不显示。
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), emptySet(), totalPoolCount = 0))
    }

    @Test
    fun eztvHint_falseWhenExplicitSelectionExcludesEztv_evenIfEnabled() {
        // 显式只选其他源：即使 enabledSources 含 eztv，也不显示（显式集合优先）。
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(others, enabledBoth, totalPoolCount = 0))
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(setOf("nyaa"), setOf("eztv"), totalPoolCount = 0))
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(others, emptySet(), totalPoolCount = 0))
    }

    @Test
    fun eztvHint_falseWhenSourceRawPoolHasResults() {
        // 本轮来源原始结果总数 > 0：即使当前可见结果为 0（被二次筛选/精准过滤清空）也不显示提示。
        // 阶段 29 调用处传 state.totalPoolCount（原始总数，不受过滤影响），因此这些场景 totalPoolCount > 0。
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, eztvOnly, totalPoolCount = 1))
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("eztv", "nyaa"), setOf("eztv", "nyaa"), totalPoolCount = 3),
        )
        assertFalse(SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), enabledBoth, totalPoolCount = 1))
        // 原始总数为 0 的对照 → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("eztv", "nyaa"), setOf("eztv", "nyaa"), totalPoolCount = 0),
        )
    }

    @Test
    fun eztvHint_falseUnlessSearchCompletedNormally() {
        // 取消（IDLE）、全部源失败（无 OK）、请求级失败、加载中（LOADING）、无启用源在调用处都折算为
        // searchCompletedNormally=false，即使其余条件全部满足也不显示。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                eztvOnly, eztvOnly, totalPoolCount = 0, searchCompletedNormally = false,
            ),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                emptySet(), enabledBoth, totalPoolCount = 0, searchCompletedNormally = false,
            ),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                emptySet(), others, totalPoolCount = 0, searchCompletedNormally = false,
            ),
        )
        // 正常完成（默认参数 true）且其余条件满足 → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                eztvOnly, eztvOnly, totalPoolCount = 0, searchCompletedNormally = true,
            ),
        )
    }

    @Test
    fun helper_hasNoFilterParameters_orFilterInputs_andOnlyRawPoolGate() {
        val helper = sourceText("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchEmptyHintPolicy.kt")
        val signature = callArguments(helper, "fun shouldShowEztvHint(", 0)
        val body = extractFunction(helper, "fun shouldShowEztvHint(")

        // 签名：只保留来源范围 + 原始总数 + 正常完成守卫，hasFilters 已移除。
        assertTrue("签名必须保留 selectedSources", signature.contains("selectedSources: Set<String>"))
        assertTrue("签名必须保留 enabledSources", signature.contains("enabledSources: Set<String>"))
        assertTrue("签名必须保留 totalPoolCount: Int", signature.contains("totalPoolCount: Int"))
        assertTrue("签名必须保留 searchCompletedNormally 默认参数", signature.contains("searchCompletedNormally: Boolean = true"))
        assertFalse("签名参数列表不得含 hasFilters", signature.contains("hasFilters"))
        assertFalse("签名参数列表不得含 activeFilterCount", signature.contains("activeFilterCount"))
        assertEquals("helper 不得有 hasFilters 入参（签名只出现一次 selectedSources 等 4 个参数）", 1, count(signature, "selectedSources:"))
        assertEquals("helper 不得有额外的过滤/模式入参", 4, count(signature, ":"))

        // helper 函数体不得再接触任何过滤/精准/可见结果输入：只看原始池 totalPoolCount。
        assertFalse("helper 体不得再含 hasFilters", body.contains("hasFilters"))
        assertFalse("helper 体不得含 activeFilterCount", body.contains("activeFilterCount"))
        assertFalse("helper 体不得含 secondaryFilterCount", body.contains("secondaryFilterCount"))
        assertFalse("helper 体不得含 matchMode/MatchMode/PRECISE", body.contains("matchMode") || body.contains("MatchMode") || body.contains("PRECISE"))
        assertFalse("helper 体不得含 visibleResults（可见结果不等于原始总数）", body.contains("visibleResults"))
        assertFalse("helper 体不得含 mergedPool", body.contains("mergedPool"))
        assertFalse("helper 体不得含 filtered 相关判断", body.contains("filtered"))

        // 逻辑：非正常完成 → false；原始总数 > 0 → false；EZTV 显式来源优先、空集看启用源。
        assertTrue("必须先守卫正常完成", body.contains("if (!searchCompletedNormally) return false"))
        assertTrue("必须按原始总数 > 0 隐藏", body.contains("if (totalPoolCount > 0) return false"))
        assertTrue("显式来源集合非空时优先判断 selectedSources", body.contains("if (selectedSources.isNotEmpty()) {"))
        assertTrue("显式来源集合判断 EZTV_SOURCE_ID in selectedSources", body.contains("EZTV_SOURCE_ID in selectedSources"))
        assertTrue("全部源时判断 EZTV_SOURCE_ID in enabledSources", body.contains("EZTV_SOURCE_ID in enabledSources"))
    }

    @Test
    fun helper_isPlainKotlin_withoutAndroidDependencies_andUsesRealEztvId() {
        val helper = sourceText("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchEmptyHintPolicy.kt")
        assertFalse("helper 不得依赖 Android import", helper.contains("import android"))
        assertFalse("helper 不得依赖 AndroidX import", helper.contains("import androidx"))
        assertTrue("helper 必须提供 shouldShowEztvHint", helper.contains("fun shouldShowEztvHint("))
        assertEquals("eztv", SearchEmptyHintPolicy.EZTV_SOURCE_ID)
        assertTrue("EZTV_SOURCE_ID 必须是真实来源 id", ALL_SOURCES.any { it.id == SearchEmptyHintPolicy.EZTV_SOURCE_ID })
    }

    @Test
    fun callSite_passesRawTotalPoolCount_andNormalGuard_neverFilters() {
        val search = searchScreen()
        val callIndex = search.indexOf("EmptyResultsPlaceholder(")
        val definitionStart = search.indexOf("private fun EmptyResultsPlaceholder(")
        assertTrue("必须存在 EmptyResultsPlaceholder 定义", definitionStart >= 0)
        assertTrue("必须存在 EmptyResultsPlaceholder 调用", callIndex in 0 until definitionStart)
        val args = callArguments(search, "EmptyResultsPlaceholder(", 0)
        val hintArgs = callArguments(search, "SearchEmptyHintPolicy.shouldShowEztvHint(", callIndex)

        // helper 入参：只用来源范围 + 本轮原始总数 + 正常完成守卫。
        assertTrue(
            "调用处必须用 helper 计算 showEztvHint",
            args.contains("showEztvHint = SearchEmptyHintPolicy.shouldShowEztvHint("),
        )
        assertTrue("helper 入参 selectedSources 来自 state.selectedSources", hintArgs.contains("selectedSources = state.selectedSources"))
        assertTrue("helper 入参 enabledSources 来自 state.prefs.enabledSources", hintArgs.contains("enabledSources = state.prefs.enabledSources"))
        assertTrue(
            "helper 入参 totalPoolCount 来自 state.totalPoolCount（本轮所有已拉取来源的原始总数，不受筛选影响）",
            hintArgs.contains("totalPoolCount = state.totalPoolCount"),
        )
        assertFalse(
            "helper 入参不得使用 otherSourcesTotalCount（未选中来源计数；全部源/仅选 EZTV 时恒为 0）",
            hintArgs.contains("otherSourcesTotalCount"),
        )
        assertTrue("调用处必须传入正常完成守卫", hintArgs.contains("searchCompletedNormally = searchCompletedNormally"))
        assertFalse("helper 入参不得含 hasFilters", hintArgs.contains("hasFilters"))
        assertFalse("helper 入参不得含 activeFilterCount", hintArgs.contains("activeFilterCount"))
        assertFalse(
            "helper 入参不得含 matchMode/精准模式",
            hintArgs.contains("matchMode") || hintArgs.contains("MatchMode") || hintArgs.contains("PRECISE"),
        )
        assertFalse("helper 入参不得含 visibleResults/mergedPool", hintArgs.contains("visibleResults") || hintArgs.contains("mergedPool"))
        assertEquals("helper 入参只应有 4 个命名参数", 4, count(hintArgs, " = "))

        // 原 EmptyResultsPlaceholder 参数保持不变：hasFilters/isPreciseMode 仍用于空态标题与按钮，但不进入 hint 判定。
        assertTrue(args.contains("hasFilters = activeFilterCount > 0"))
        assertTrue(args.contains("isPreciseMode = state.matchMode == MatchMode.PRECISE"))
        assertTrue(args.contains("hasSelectedSources = state.selectedSources.isNotEmpty()"))
        assertTrue(args.contains("totalPoolCount = state.otherSourcesTotalCount"))
        assertTrue(args.contains("onClearFilters = { viewModel.clearSecondaryFilters() }"))
        assertTrue(args.contains("onSwitchToBroad = { viewModel.setMatchMode(MatchMode.BROAD) }"))
        assertTrue(args.contains("onClearSelectedSources = { viewModel.clearSelectedSources() }"))

        // 守卫：仅在 !isSearching 且 visibleResults 为空的普通空态进入；取消/全失败/加载中/无启用源均不显示提示。
        val ifCondition = "if (state.visibleResults.isEmpty() && !state.isSearching)"
        val ifConditionIndex = search.lastIndexOf(ifCondition, callIndex)
        assertTrue("调用必须位于 !isSearching 且无结果的判断块内", ifConditionIndex >= 0)
        val guardStart = search.lastIndexOf("val searchCompletedNormally", callIndex)
        assertTrue("调用前必须计算 searchCompletedNormally", guardStart > ifConditionIndex)
        val guard = search.substring(guardStart, callIndex)
        assertTrue("仅在 EZTV 确实成功且各源已完成时显示提示",
            guard.contains("SearchEmptyHintPolicy.completedWithEmptyEztv(state.sourceStatuses)"))
    }

    @Test
    fun placeholder_conditionallyShowsWrappedCenteredHint_andKeepsExistingEmptyActions() {
        val search = searchScreen()
        val definitionStart = search.indexOf("private fun EmptyResultsPlaceholder(")
        val body = extractFunction(search, "private fun EmptyResultsPlaceholder(")
        val signature = search.substring(definitionStart, search.indexOf('{', definitionStart))
        assertTrue("EmptyResultsPlaceholder 必须保留 hasFilters: Boolean 参数", signature.contains("hasFilters: Boolean,"))
        assertTrue("EmptyResultsPlaceholder 必须保留 showEztvHint: Boolean 参数", signature.contains("showEztvHint: Boolean,"))
        assertTrue("提示需要 TextAlign.Center", search.contains("import androidx.compose.ui.text.style.TextAlign"))

        // 完整统一文案：全文件仅出现一次，且位于 if (showEztvHint) { ... } 块内（不会在其它状态误显示）。
        assertEquals("统一提示文案必须原文出现且只出现一次", 1, count(search, eztvHintText))
        val hintIfIndex = body.indexOf("if (showEztvHint) {")
        assertTrue("空态必须有 if (showEztvHint) 条件渲染", hintIfIndex >= 0)
        val hintBlockRange = braceRange(body, hintIfIndex)
        val hintBlock = body.substring(hintBlockRange)
        assertTrue("完整提示文案必须位于条件块内", hintBlock.contains(eztvHintText))
        assertTrue("提示使用 bodySmall 样式", hintBlock.contains("style = MaterialTheme.typography.bodySmall"))
        assertTrue("提示颜色使用 onSurfaceVariant", hintBlock.contains("color = MaterialTheme.colorScheme.onSurfaceVariant"))
        assertTrue("提示居中显示 textAlign = TextAlign.Center", hintBlock.contains("textAlign = TextAlign.Center"))
        assertTrue("提示带 24dp 水平 padding", hintBlock.contains("padding(horizontal = 24.dp)"))
        assertTrue("提示允许占满可用宽度（换行居中）", hintBlock.contains(".fillMaxWidth()"))
        assertTrue("提示上方有 Spacer", hintBlock.contains("Spacer(modifier = Modifier.height("))
        assertFalse("提示不得限制单行（maxLines = 1）", hintBlock.contains("maxLines = 1"))
        assertFalse("提示不得禁用换行（softWrap = false）", hintBlock.contains("softWrap = false"))
        assertFalse("提示不得省略截断（TextOverflow）", hintBlock.contains("TextOverflow"))
        assertFalse("提示不得带固定高度", hintBlock.contains("heightIn("))
        assertEquals("if (showEztvHint) 仅出现一次", 1, count(body, "if (showEztvHint)"))

        // 提示在标题下方、原有按钮之前；原有空态标题与按钮/动作全部保留。
        assertTrue("原有空态标题「未找到相关资源」保留", body.contains("\"未找到相关资源\""))
        assertTrue("原有空态标题「当前筛选条件下暂无结果」保留", body.contains("\"当前筛选条件下暂无结果\""))
        assertTrue("原有空态标题「当前所选源暂无结果」保留", body.contains("\"当前所选源暂无结果\""))
        assertTrue(
            "原有「其他源共有 N 条」标题保留",
            body.contains("\"当前所选源暂无结果，其他源共有 \$totalPoolCount 条\""),
        )
        val clearSourcesIf = body.indexOf("if (hasSelectedSources) {")
        val preciseIf = body.indexOf("if (isPreciseMode) {")
        val filtersIf = body.indexOf("if (hasFilters) {")
        assertTrue("空态按钮块顺序保持：查看全部源 → 切到广泛模式 → 清空所有筛选", clearSourcesIf > hintBlockRange.last && preciseIf > clearSourcesIf && filtersIf > preciseIf)
        assertTrue("保留查看全部源按钮与回调", body.contains("Button(onClick = onClearSelectedSources)"))
        assertTrue("保留查看全部源文案", body.contains("Text(\"查看全部源\")"))
        assertTrue("保留切到广泛模式按钮与回调", body.contains("FilledTonalButton(onClick = onSwitchToBroad)"))
        assertTrue("保留切到广泛模式文案", body.contains("Text(\"切到广泛模式\")"))
        assertTrue("保留清空所有筛选按钮与回调", body.contains("TextButton(onClick = onClearFilters)"))
        assertTrue("保留清空所有筛选文案", body.contains("Text(\"清空所有筛选\")"))
        assertTrue("原有精确模式条件保留", body.contains("if (isPreciseMode) {"))
        assertTrue("原有筛选条件保留", body.contains("if (hasFilters) {"))
        assertTrue("原有选中来源条件保留", body.contains("if (hasSelectedSources) {"))

        // 2.0x 字号 / 小屏：空态 Column 不设固定高度，改为纵向滚动，提示与按钮完整可达。
        assertTrue(
            "空态 Column 必须可纵向滚动",
            Regex("Column\\(\\s*modifier = Modifier\\.verticalScroll\\(rememberScrollState\\(\\)\\),").containsMatchIn(body),
        )
        assertFalse("空态 Column 不得使用 fillMaxHeight/固定高度裁剪", body.contains("fillMaxHeight()") || body.contains("heightIn("))
        assertFalse("空态标题不设 maxLines=1 截断（大字体可换行）", body.contains("maxLines = 1"))
    }
}
