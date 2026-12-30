package com.qiukkkk.btsearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 18 静态契约（阶段 27 更新计数位置契约：计数已移出横向滚动区、固定在右侧）：
 * - 失败源入口必须在 SlimControlBar 横向滚动区最前（排序之前），不再被挤出初始视口；
 * - 失败源胶囊只保留一个（原右侧位置已删除），无失败时不渲染；
 * - 弹层每个失败源同时展示中文名与具体 error（两行、可截断、宽度受限）；
 * - 一键重试 / 单项重试回调、分隔线、48dp 触控与 warning 语义色保持。
 */
class FailedSourcesUiPolicyTest {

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

    /** 从 Kotlin 源码中截取某个函数/方法的花括号函数体（仅用于本仓库静态契约检查）。 */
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

    private fun searchScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
            .readText(Charsets.UTF_8)

    private fun slimBar(): String = extractFunction(searchScreen(), "private fun SlimControlBar(")

    private fun count(haystack: String, needle: String): Int {
        var index = 0
        var count = 0
        while (true) {
            val found = haystack.indexOf(needle, index)
            if (found < 0) return count
            count++
            index = found + needle.length
        }
    }

    @Test
    fun failedEntry_isFirstInScrollRow_beforeSort_andOnlyOneEntry() {
        val body = slimBar()

        val scrollIndex = body.indexOf(".horizontalScroll(rememberScrollState())")
        val scrollRowStart = body.lastIndexOf("Row(", scrollIndex)
        val scrollBlock = braceBlock(body, scrollRowStart)
        val scrollBlockStart = body.indexOf(scrollBlock, scrollRowStart)
        val scrollBlockEnd = scrollBlockStart + scrollBlock.length
        val failedConditionIndex = body.indexOf("if (failedSources.isNotEmpty())")
        val sortIndex = body.indexOf("onClickLabel = \"选择排序方式\"")
        val countIndex = body.indexOf("text = \"\${state.visibleResults.size} 条\"")
        val clearSecondaryIndex = body.indexOf("onClearSecondary")
        val derivedIdsIndex = body.indexOf(
            "val failedSources = remember(failedInfos) { failedInfos.map { it.id } }",
        )

        assertTrue("横向滚动区必须存在", scrollIndex >= 0)
        assertTrue("失败入口必须在横向滚动区内", failedConditionIndex > scrollIndex)
        assertTrue(
            "失败入口必须位于左侧滚动 Row 的块内",
            failedConditionIndex in scrollBlockStart until scrollBlockEnd,
        )
        assertTrue("失败入口必须位于排序胶囊之前（滚动区最前）", failedConditionIndex < sortIndex)
        assertTrue("结果计数仍保留", countIndex > sortIndex)
        // 阶段 27：计数不再属于横向滚动区，也不在滚动 Row 的源码块内（固定在右侧区域）。
        assertFalse(
            "阶段 27 起结果计数必须移出横向滚动区",
            countIndex in scrollBlockStart until scrollBlockEnd,
        )
        assertTrue("清空二次筛选回调仍保留", clearSecondaryIndex >= 0)
        assertTrue(
            "清空二次筛选胶囊仍留在左侧滚动区",
            clearSecondaryIndex in scrollBlockStart until scrollBlockEnd,
        )
        assertTrue("失败源 id 必须由失败展示列表派生", derivedIdsIndex >= 0)

        // 原右侧的重复失败胶囊已删除：整个控制条只有一处失败条件、一个菜单开关。
        assertEquals("失败源胶囊只能有一个", 1, count(body, "if (failedSources.isNotEmpty())"))
        assertEquals("失败菜单开关只能有一个", 1, count(body, "failedMenuExpanded = true"))
        assertEquals("失败菜单只能有一个", 1, count(body, "expanded = failedMenuExpanded"))
        assertEquals(
            "失败菜单关闭回调只能有一个",
            1,
            count(body, "onDismissRequest = { failedMenuExpanded = false }"),
        )
        assertEquals("「⚠ N源失败」文案只能出现一次", 1, count(body, "partialCount == 0 -> \"⚠ \${failedSources.size}源失败\""))
        assertEquals("一键重试入口只能出现一次", 1, count(body, "一键重试全部失败源"))
        assertEquals("单个失败源的菜单内容循环只能出现一次", 1, count(body, "failedInfos.forEach { info ->"))

        // 排序等原有顺序保持不变：排序在来源之前，来源在模式之前，模式在文件类型之前。
        assertTrue(body.indexOf("选择搜索源") > sortIndex)
        assertTrue(body.indexOf("切换匹配模式") > body.indexOf("选择搜索源"))
        assertTrue(body.indexOf("选择文件类型") > body.indexOf("切换匹配模式"))
        assertTrue("清空二次筛选仍在文件类型之后（滚动区末尾）", clearSecondaryIndex > body.indexOf("选择文件类型"))
        assertTrue("清空二次筛选现在位于计数之前（清空留滚动区、计数固定右侧）", clearSecondaryIndex < countIndex)
        assertTrue("计数源码位置在左侧滚动 Row 之后", countIndex > scrollBlockEnd)
    }

    @Test
    fun failedEntry_isNotRenderedWhenNoFailures_equivalentToEmptyFailedInfos() {
        val search = searchScreen()
        val body = slimBar()

        // 入口整体包在失败条件内：没有失败源时不渲染、不占位。
        val condition = body.indexOf("if (failedSources.isNotEmpty())")
        val blockStart = body.indexOf('{', condition)
        val sortIndex = body.indexOf("// 1) 排序直选胶囊")
        assertTrue(condition >= 0)
        assertTrue(blockStart in 0..sortIndex)
        assertTrue("排序胶囊必须在失败条件块之后（无失败时直接成为第一个控件）", sortIndex > blockStart)

        // failedSources 由 failedInfos 派生，二者同源，空列表即等价于 failedInfos.isEmpty()。
        assertTrue(
            body.contains("val failedSources = remember(failedInfos) { failedInfos.map { it.id } }"),
        )
        assertEquals(
            "空列表条件判断必须只有一个",
            1,
            count(body, "if (failedSources.isNotEmpty())"),
        )

        // 调用点统一走纯 Kotlin 映射，不再自行把 ERROR 映射成 id。
        val searchBody = extractFunction(search, "fun SearchScreen(")
        assertEquals(1, count(searchBody, "failedSourceInfos(state.sourceStatuses)"))
        assertTrue(searchBody.contains("failedInfos = failedInfos"))
        assertFalse("旧调用点 failedSources = failedSources 必须移除", search.contains("failedSources = failedSources"))
        assertFalse(
            "调用点不应再手工 filter ERROR 生成失败源列表",
            searchBody.substring(
                searchBody.indexOf("val failedInfos = remember(state.sourceStatuses)"),
                searchBody.indexOf("SlimControlBar("),
            ).contains("SourceLoadState.ERROR"),
        )
        val sigStart = search.indexOf("private fun SlimControlBar(")
        val sigEnd = search.indexOf(") {", sigStart)
        val barSignature = search.substring(sigStart, sigEnd + 3)
        assertTrue(
            "SlimControlBar 入参为包含 label/error 的展示列表",
            barSignature.contains("failedInfos: List<FailedSourceInfo>"),
        )
        assertTrue("SlimControlBar 不能再接收纯 id 的 failedSources 入参", !barSignature.contains("failedSources: List<String>"))
    }

    @Test
    fun failedMenu_showsLabelAndErrorReason_withRetryCallbacksAndDivider() {
        val body = slimBar()
        val failedStart = body.indexOf("if (failedSources.isNotEmpty())")
        // 只截到排序胶囊注释之前：失败源块包含胶囊与菜单，不把后续排序/来源/计数混进区域。
        val sortCommentIndex = body.indexOf("// 1) 排序直选胶囊", failedStart)
        assertTrue("排序胶囊注释必须位于失败源块之后", sortCommentIndex > failedStart)
        val menuRegion = body.substring(failedStart, sortCommentIndex)

        // 顶部一键重试入口 + 分隔线 + 每个失败源两行（label / error）。
        assertTrue(menuRegion.contains("一键重试全部失败源 (\${failedSources.size})"))
        assertTrue(menuRegion.contains("重试全部异常来源 (\${failedSources.size})"))
        assertTrue(menuRegion.contains("HorizontalDivider(thickness = 0.5.dp)"))
        assertTrue(menuRegion.contains("failedInfos.forEach { info ->"))
        assertTrue("第一行必须是源中文名", menuRegion.contains("text = info.label"))
        assertTrue("第二行必须展示具体错误原因", menuRegion.contains("text = info.error"))
        assertTrue("整项点击单项重试", menuRegion.contains("onRetrySource(info.id)"))
        assertTrue("一键重试回调保持", menuRegion.contains("onRetryAllFailed()"))
        assertTrue("菜单关闭行为保持", menuRegion.contains("failedMenuExpanded = false"))
        // 原有重试图标保留：顶部一个 + 每个失败源一个。
        assertEquals(2, count(menuRegion, "Icons.Rounded.Refresh"))
        // 读屏可读出 label + error + 点击重试。
        assertTrue(menuRegion.contains("contentDescription = \"\${info.label}：\${info.error}，点击重试\""))
        assertTrue(menuRegion.contains("clearAndSetSemantics"))
    }

    @Test
    fun failedMenu_textIsBounded_maxTwoLinesEllipsis_andMenuWidthCapped() {
        val body = slimBar()
        val failedStart = body.indexOf("if (failedSources.isNotEmpty())")
        val sortCommentIndex = body.indexOf("// 1) 排序直选胶囊", failedStart)
        assertTrue("排序胶囊注释必须位于失败源块之后", sortCommentIndex > failedStart)
        val menuRegion = body.substring(failedStart, sortCommentIndex)

        // 400px/2.0x 乃至超长 URL 错误：error 文本最多 2 行 + 省略号；label 单行省略。
        assertTrue("错误原因最多两行", menuRegion.contains("maxLines = 2"))
        assertTrue("错误原因需省略号截断", menuRegion.contains("overflow = TextOverflow.Ellipsis"))
        assertTrue("label 单行省略", Regex("text = info\\.label,[\\s\\S]*?maxLines = 1,[\\s\\S]*?overflow = TextOverflow\\.Ellipsis").containsMatchIn(menuRegion))
        // 菜单与文本均有宽度上限，超长 error 不会把菜单撑出屏幕。
        assertTrue(
            "文本列需有宽度上限",
            Regex("Modifier\\s*\\.widthIn\\(max = 256\\.dp\\)").containsMatchIn(menuRegion),
        )
        assertTrue(menuRegion.contains("modifier = Modifier.widthIn(max = 320.dp)"))
        assertTrue(menuRegion.contains("Modifier.padding(top = 2.dp)"))
    }

    @Test
    fun failedPill_keepsWarningStyle_48dpTouch_andShowsChevron() {
        val body = slimBar()
        val failedStart = body.indexOf("if (failedSources.isNotEmpty())")
        val menuIndex = body.indexOf("DropdownMenu(", failedStart)
        val pillRegion = body.substring(failedStart, menuIndex)

        assertTrue("至少 48dp 触控高度", pillRegion.contains(".heightIn(min = 48.dp)"))
        assertTrue("沿用 warning 语义色", pillRegion.contains("color = statusColors.warning"))
        assertTrue("沿用 warning 浅色底胶囊", pillRegion.contains("statusColors.warning.copy(alpha = 0.16f)"))
        assertTrue("完整文案", pillRegion.contains("⚠ \${failedSources.size}源失败"))
        assertTrue(pillRegion.contains("源部分返回"))
        assertTrue("单行不折行", pillRegion.contains("maxLines = 1"))
        assertTrue("加下拉箭头表示可点开", pillRegion.contains("Icons.Rounded.ArrowDropDown"))
        assertTrue("可点击语义", pillRegion.contains("role = Role.Button"))
        assertTrue("读屏点击说明", pillRegion.contains("查看失败源及原因") && pillRegion.contains("查看未完整返回的来源及原因"))
        assertTrue("点击展开失败菜单", pillRegion.contains("failedMenuExpanded = true"))
    }

    @Test
    fun failedSourceHelper_isPureKotlin_andMappingContractIsIntact() {
        val helper = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/FailedSources.kt")
            .readText(Charsets.UTF_8)
        val imports = helper.lines().map { it.trim() }.filter { it.startsWith("import ") }
        assertTrue(imports.isNotEmpty())
        imports.forEach { line ->
            assertTrue(
                "FailedSources.kt 只允许导入 model：$line",
                line.startsWith("import com.qiukkkk.btsearch.model."),
            )
        }
        listOf(
            "android.",
            "androidx.",
            "SharedPreferences",
            "OkHttp",
            "viewModelScope",
            "MainViewModel",
        ).forEach { forbidden ->
            assertFalse("纯 Kotlin helper 不应依赖 $forbidden", helper.contains(forbidden))
        }
        assertTrue(helper.contains("data class FailedSourceInfo("))
        assertTrue(helper.contains("val id: String"))
        assertTrue(helper.contains("val label: String"))
        assertTrue(helper.contains("val error: String"))
        assertTrue(helper.contains("fun failedSourceInfos(statuses: List<SourceStatus>): List<FailedSourceInfo>"))
        assertTrue(helper.contains(".filter { it.canRetry }"))
        assertTrue(helper.contains("ALL_SOURCES.firstOrNull { it.id == status.id }?.label"))
        assertTrue(helper.contains(".ifEmpty { status.id }"))
        assertTrue(helper.contains(".ifEmpty { FAILED_SOURCE_FALLBACK_ERROR }"))

        // 结果页调用的是这个纯 Kotlin 映射。
        val search = searchScreen()
        assertTrue(search.contains("import com.qiukkkk.btsearch.data.FailedSourceInfo"))
        assertTrue(search.contains("import com.qiukkkk.btsearch.data.failedSourceInfos"))
    }
}
