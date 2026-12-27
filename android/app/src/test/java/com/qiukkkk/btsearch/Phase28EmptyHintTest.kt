package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.ui.screens.SearchEmptyHintPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 28 验收：空结果态 EZTV「仅最新 100 条」提示。
 *
 * - 纯 helper 真值矩阵：筛选空态、其它源有结果、显式来源优先、全部源看启用源、
 *   取消/全失败/加载中/无启用源（非正常完成）均不显示；
 * - 源码契约：调用处用 helper 计算并带正常完成守卫；EmptyResultsPlaceholder 条件渲染，
 *   完整统一文案仅出现一次、位于 if (showEztvHint) 内，居中可换行、无单行/省略限制，
 *   空态列可纵向滚动（2.0x 字号不裁剪），原有空态文案与「查看全部源 / 切到广泛模式 / 清空所有筛选」保留。
 */
class Phase28EmptyHintTest {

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
    private val others = setOf("nyaa", "dmhy")

    @Test
    fun eztvHint_followsExplicitSelection_orEnabledSourcesWhenAllSources() {
        // 单选 {eztv}：无筛选 / 0 结果 → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, setOf("eztv", "nyaa"), hasFilters = false, totalPoolCount = 0),
        )
        // 只选其他源：即使 enabledSources 含 eztv，也不显示（显式集合优先）。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(others, setOf("eztv", "nyaa"), hasFilters = false, totalPoolCount = 0),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("nyaa"), setOf("eztv"), hasFilters = false, totalPoolCount = 0),
        )
        // 多选含 eztv → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("eztv", "nyaa"), setOf("nyaa"), hasFilters = false, totalPoolCount = 0),
        )
        // 未显式选择（全部源）：看 enabledSources 是否含 eztv。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), setOf("eztv", "nyaa"), hasFilters = false, totalPoolCount = 0),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), others, hasFilters = false, totalPoolCount = 0),
        )
    }

    @Test
    fun eztvHint_hiddenByFilters_orWhenOtherSourcesHaveResults() {
        // hasFilters=true（筛选空态）：单选 eztv 与全部源都不显示。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, eztvOnly, hasFilters = true, totalPoolCount = 0),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), eztvOnly, hasFilters = true, totalPoolCount = 0),
        )
        // 其他源已有结果（totalPoolCount>0）：即使无筛选、选中 eztv 也不显示。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, eztvOnly, hasFilters = false, totalPoolCount = 1),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("eztv", "nyaa"), setOf("eztv", "nyaa"), hasFilters = false, totalPoolCount = 3),
        )
        // 多选含 eztv、无筛选、无任何结果 → true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(setOf("eztv", "nyaa"), setOf("eztv", "nyaa"), hasFilters = false, totalPoolCount = 0),
        )
    }

    @Test
    fun eztvHint_hiddenUnlessSearchCompletedNormally() {
        // 取消（IDLE）、全部源失败（无 OK）、加载中（LOADING）、无启用源（sourceStatuses 为空）在调用处
        // 都折算为 searchCompletedNormally=false，即使其余条件全部满足也不显示。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                eztvOnly, eztvOnly, hasFilters = false, totalPoolCount = 0, searchCompletedNormally = false,
            ),
        )
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                emptySet(), setOf("eztv", "nyaa"), hasFilters = false, totalPoolCount = 0, searchCompletedNormally = false,
            ),
        )
        // 正常完成且至少一个来源成功（默认参数 true）→ 按其余条件返回 true。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(
                eztvOnly, eztvOnly, hasFilters = false, totalPoolCount = 0, searchCompletedNormally = true,
            ),
        )
    }

    @Test
    fun eztvHint_boundaryEmptySets() {
        // 显式集合与启用源都为空 → 没有任何来源参与，不显示。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(emptySet(), emptySet(), hasFilters = false, totalPoolCount = 0),
        )
        // 显式选中 eztv 时 enabledSources 不参与判断（设置里停用也不影响显式单选/多选）。
        assertTrue(
            SearchEmptyHintPolicy.shouldShowEztvHint(eztvOnly, emptySet(), hasFilters = false, totalPoolCount = 0),
        )
        // 显式只选其他源、启用源为空 → 不显示。
        assertFalse(
            SearchEmptyHintPolicy.shouldShowEztvHint(others, emptySet(), hasFilters = false, totalPoolCount = 0),
        )
    }

    @Test
    fun helper_isPlainKotlin_withoutAndroidDependencies_andUsesRealEztvId() {
        val helper = sourceText("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchEmptyHintPolicy.kt")
        assertFalse("helper 不得依赖 Android import", helper.contains("import android"))
        assertFalse("helper 不得依赖 AndroidX import", helper.contains("import androidx"))
        assertTrue("helper 必须提供 shouldShowEztvHint", helper.contains("fun shouldShowEztvHint("))
        assertTrue("显式来源集合非空时优先判断 selectedSources", helper.contains("if (selectedSources.isNotEmpty()) {"))
        assertEquals("eztv", SearchEmptyHintPolicy.EZTV_SOURCE_ID)
        assertTrue("EZTV_SOURCE_ID 必须是真实来源 id", ALL_SOURCES.any { it.id == SearchEmptyHintPolicy.EZTV_SOURCE_ID })
    }

    @Test
    fun callSite_computesShowEztvHintWithHelper_andGuardsNormalCompletion() {
        val search = searchScreen()
        val callIndex = search.indexOf("EmptyResultsPlaceholder(")
        val definitionStart = search.indexOf("private fun EmptyResultsPlaceholder(")
        assertTrue("必须存在 EmptyResultsPlaceholder 定义", definitionStart >= 0)
        assertTrue("必须存在 EmptyResultsPlaceholder 调用", callIndex in 0 until definitionStart)
        val args = callArguments(search, "EmptyResultsPlaceholder(", 0)

        assertTrue(
            "调用处必须用 helper 计算 showEztvHint",
            args.contains("showEztvHint = SearchEmptyHintPolicy.shouldShowEztvHint("),
        )
        assertTrue("helper 入参 selectedSources 来自 state.selectedSources", args.contains("selectedSources = state.selectedSources"))
        assertTrue("helper 入参 enabledSources 来自 state.prefs.enabledSources", args.contains("enabledSources = state.prefs.enabledSources"))
        assertTrue("helper 入参 hasFilters 来自 activeFilterCount > 0", args.contains("hasFilters = activeFilterCount > 0"))
        assertTrue(
            "helper 入参 totalPoolCount 来自 state.otherSourcesTotalCount",
            args.contains("totalPoolCount = state.otherSourcesTotalCount"),
        )
        assertTrue("调用处必须传入正常完成守卫", args.contains("searchCompletedNormally = searchCompletedNormally"))
        // 原调用参数保持不变。
        assertTrue(args.contains("hasFilters = activeFilterCount > 0"))
        assertTrue(args.contains("isPreciseMode = state.matchMode == MatchMode.PRECISE"))
        assertTrue(args.contains("hasSelectedSources = state.selectedSources.isNotEmpty()"))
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
        assertTrue("守卫要求存在来源状态", guard.contains("state.sourceStatuses.isNotEmpty()"))
        assertTrue("守卫排除取消/加载中（IDLE/LOADING）", guard.contains("SourceLoadState.LOADING") && guard.contains("SourceLoadState.IDLE"))
        assertTrue("守卫要求至少一个来源成功(OK)", guard.contains("state.sourceStatuses.any { it.state == SourceLoadState.OK }"))
        assertTrue(
            "守卫不得把全部源失败(无 OK)或加载中当作正常完成",
            guard.contains("none") && guard.contains("LOADING") && guard.contains("IDLE"),
        )
    }

    @Test
    fun placeholder_conditionallyShowsWrappedCenteredHint_andKeepsExistingEmptyActions() {
        val search = searchScreen()
        val definitionStart = search.indexOf("private fun EmptyResultsPlaceholder(")
        val body = extractFunction(search, "private fun EmptyResultsPlaceholder(")
        val signature = search.substring(definitionStart, search.indexOf('{', definitionStart))
        assertTrue("EmptyResultsPlaceholder 必须新增 showEztvHint: Boolean 参数", signature.contains("showEztvHint: Boolean,"))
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
