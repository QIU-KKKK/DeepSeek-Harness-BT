package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.ResultsExportUi
import com.qiukkkk.btsearch.ui.screens.ToolbarStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 27 静态契约：2.0x 字号下 SlimControlBar 的结果计数「N 条」固定可见。
 *
 * - 结果计数移出 weight(1f).horizontalScroll(...) 的左侧滚动区，放进滚动区之外的固定右侧 Row，
 *   与导出按钮并列；固定右侧 = 结果计数 + 导出按钮（导出仍仅在 showExport 时显示）。
 * - 计数 maxLines=1 / softWrap=false 且带 start 6dp / end 2dp 的水平 padding，不压缩 48dp 导出按钮。
 * - 整个控制条仍只有一处 horizontalScroll；失败源胶囊仍在滚动区最前、排序之前（阶段 18 契约）；
 *   二次筛选清空胶囊仍留在滚动区内（阶段 1–26 行为不回退）。
 */
class Phase27UiPolicyTest {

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

    private fun searchScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
            .readText(Charsets.UTF_8)

    private fun slimBar(): String = extractFunction(searchScreen(), "private fun SlimControlBar(")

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

    /**
     * 左侧横向滚动 Row 的源码范围：定位唯一的 `.horizontalScroll(toolbarScroll)`，
     * 回退到它所属的 `Row(`，按花括号匹配拿到该 Row 的完整块范围（含首尾花括号）。
     */
    private fun scrollRowRange(body: String): IntRange {
        val scrollIndex = body.indexOf(".horizontalScroll(toolbarScroll)")
        require(scrollIndex >= 0) { "找不到左侧横向滚动区" }
        val rowStart = body.lastIndexOf("Row(", scrollIndex)
        require(rowStart >= 0) { "找不到横向滚动 Row 的起点" }
        return rowStart..braceRange(body, rowStart).last
    }

    @Test
    fun toolbarPagesOverlapAndReverseOnlyAtTheEnd() {
        assertEquals(null, ToolbarStep.at(0, 0, 360))
        assertEquals(null, ToolbarStep.at(0, Int.MAX_VALUE, 0))
        assertEquals(null, ToolbarStep.at(0, Int.MAX_VALUE, 360))
        for (viewport in listOf(1, 157, 264, 312)) {
            val maximum = 671 - viewport
            var offset = 0
            while (offset < maximum) {
                val direction = requireNotNull(ToolbarStep.at(offset, maximum, viewport))
                assertEquals(ToolbarStep.MORE, direction)
                val target = direction.target(offset, maximum, viewport)
                assertTrue(target > offset && target <= maximum)
                if (viewport > 1) assertTrue(target - offset < viewport)
                offset = target
            }
            val back = requireNotNull(ToolbarStep.at(offset, maximum, viewport))
            assertEquals(ToolbarStep.START, back)
            assertEquals(0, back.target(offset, maximum, viewport))
        }
    }

    @Test
    fun toolbarNavigationHasSeparateTouchAreaAndAccessibleLabels() {
        val body = slimBar()
        val scroll = scrollRowRange(body)
        val controls = body.substring(scroll)
        assertTrue(controls.contains(".focusGroup()"))
        assertTrue(controls.contains("contentDescription = \"文件类型，\${state.fileType.label}\""))
        val fixed = body.substring(scroll.last + 1)
        assertTrue(fixed.contains("widthIn(min = 48.dp).heightIn(min = 48.dp).then(navigation)"))
        assertTrue(fixed.contains("role = Role.Button, onClickLabel = direction.label"))
        assertTrue(fixed.contains("toolbarScroll.animateScrollTo(target"))
        assertTrue(fixed.contains("Icons.AutoMirrored.Rounded.ArrowForward"))
        assertTrue(fixed.contains("Icons.AutoMirrored.Rounded.ArrowBack"))
    }

    @Test
    fun slimControlBar_hasExactlyOneHorizontalScroll_onlyInLeftWeightedRow() {
        val body = slimBar()
        assertEquals(
            "整个 SlimControlBar 只能保留左侧一处横向滚动",
            1,
            Regex("horizontalScroll\\(").findAll(body).count(),
        )
        val scrollIndex = body.indexOf(".horizontalScroll(toolbarScroll)")
        val weightIndex = body.indexOf(".weight(1f)")
        assertTrue("weight(1f) 必须在横向滚动之前，把宽度让给右侧固定区域", weightIndex in 0 until scrollIndex)
        val scroll = scrollRowRange(body)
        assertTrue("weight(1f) 属于左侧滚动 Row", weightIndex in scroll)
        val leftBlock = body.substring(scroll)
        assertTrue("左侧滚动 Row 使用 weight(1f)", leftBlock.contains(".weight(1f)"))
        assertTrue("左侧滚动 Row 确实带 horizontalScroll", leftBlock.contains(".horizontalScroll(toolbarScroll)"))
        assertFalse(
            "右侧固定区域（滚动 Row 之外）不得出现横向滚动修饰符",
            body.substring(scroll.last + 1).contains("horizontalScroll("),
        )
    }

    @Test
    fun resultCount_isOutsideScrollRow_inFixedRightRegion_andBeforeExport() {
        val body = slimBar()
        val scroll = scrollRowRange(body)
        val countText = "text = \"\${state.visibleResults.size} 条\""
        val countIndex = body.indexOf(countText)
        assertTrue("结果计数文本必须保留", countIndex >= 0)
        assertEquals("结果计数文本只能出现一次", 1, count(body, countText))
        assertFalse("阶段 27：结果计数不得位于横向滚动 Row 内", countIndex in scroll)

        // 明确注释锚点：左侧滚动 Row 结束之后才出现「右侧固定区域」注释。
        val rightRegionComment = "// 右侧固定区域：结果计数 + 导出按钮"
        val rightCommentIndex = body.indexOf(rightRegionComment)
        assertTrue("必须存在右侧固定区域注释锚点", rightCommentIndex >= 0)
        assertEquals("右侧固定区域注释锚点只能出现一次", 1, count(body, rightRegionComment))
        assertTrue("右侧固定区域必须在左侧滚动 Row 之后", rightCommentIndex > scroll.last)
        assertTrue("结果计数必须位于右侧固定区域内", countIndex > rightCommentIndex)

        // 右侧独立 Row：紧接在左侧滚动 Row 之后的第一个 Row(，计数与导出都在它的花括号块内。
        val rightRowStart = body.indexOf("Row(", scroll.last + 1)
        assertTrue("右侧固定区域必须是独立 Row", rightRowStart > scroll.last)
        assertTrue("右侧固定 Row 必须在右侧区域注释之后", rightRowStart > rightCommentIndex)
        val rightRow = rightRowStart..braceRange(body, rightRowStart).last
        assertTrue("结果计数必须位于右侧固定 Row 内", countIndex in rightRow)
        assertFalse("右侧固定 Row 不得包含横向滚动", body.substring(rightRow).contains("horizontalScroll"))

        // 导出按钮仍在自身 if (showExport) { 门控中，且排在计数之后（计入同一右侧固定 Row）。
        val showExportIndex = body.indexOf("if (showExport) {", rightCommentIndex)
        assertTrue("渲染导出按钮的 if (showExport) { 必须位于右侧固定区域", showExportIndex > rightCommentIndex)
        assertTrue("计数必须位于导出按钮门控之前", countIndex < showExportIndex)
        assertTrue("导出按钮门控必须位于右侧固定 Row 内", showExportIndex in rightRow)
        assertTrue(
            "导出仍由共享策略门控：showExport = ResultsExportUi.isVisible(visibleResults.size)",
            body.contains("val showExport = ResultsExportUi.isVisible(state.visibleResults.size)"),
        )

        // 计数自身：单行不折行 + 水平 padding，且没有 weight（不挤压 48dp 导出按钮）。
        val countBlock = body.substring(countIndex, showExportIndex)
        assertTrue("计数必须单行（maxLines = 1）", countBlock.contains("maxLines = 1"))
        assertTrue("计数不得折行（softWrap = false），2.0x 下「N 条」完整显示", countBlock.contains("softWrap = false"))
        assertTrue(
            "计数需有水平 padding（start 6dp / end 2dp）与滚动区/导出按钮保持间距",
            Regex("Modifier\\s*\\.padding\\(start = 6\\.dp, end = 2\\.dp\\)").containsMatchIn(countBlock),
        )
        assertFalse("计数块内不得出现横向滚动", countBlock.contains("horizontalScroll"))
        assertFalse("计数不得使用 weight 挤压导出按钮", countBlock.contains(".weight("))

        // 导出按钮：仍在滚动区之外，48dp、下载图标、读屏名称与回调全部保持。
        val buttonIndex = body.indexOf("IconButton(", showExportIndex)
        assertTrue("导出按钮 IconButton 必须存在", buttonIndex > showExportIndex)
        assertTrue("导出按钮必须位于右侧固定 Row 内", buttonIndex in rightRow)
        val buttonRegion = body.substring(buttonIndex, rightRow.last + 1)
        assertTrue(buttonRegion.contains("onClick = onExportResults"))
        assertTrue(buttonRegion.contains("ResultsExportUi.BUTTON_SIZE_DP.dp"))
        assertTrue("导出按钮保持共享 48dp 常量", ResultsExportUi.BUTTON_SIZE_DP == 48)
        assertTrue(buttonRegion.contains("Icons.Rounded.Download"))
        assertTrue(buttonRegion.contains("contentDescription = ResultsExportUi.CONTENT_DESCRIPTION"))
        assertFalse(buttonRegion.contains("horizontalScroll"))
    }

    @Test
    fun leftScrollOrder_andClearSecondaryStayInsideScrollRow() {
        val body = slimBar()
        val scroll = scrollRowRange(body)
        val leftBlock = body.substring(scroll)
        val failedIndex = leftBlock.indexOf("if (failedSources.isNotEmpty())")
        val sortIndex = leftBlock.indexOf("选择排序方式")
        val sourceIndex = leftBlock.indexOf("选择搜索源")
        val modeIndex = leftBlock.indexOf("切换匹配模式")
        val fileTypeIndex = leftBlock.indexOf("选择文件类型")
        val clearIndex = leftBlock.indexOf("onClearSecondary")
        assertTrue("失败源入口必须在滚动区内", failedIndex >= 0)
        assertTrue("排序在失败源之后", sortIndex > failedIndex)
        assertTrue("来源在排序之后", sourceIndex > sortIndex)
        assertTrue("广泛/精准模式在来源之后", modeIndex > sourceIndex)
        assertTrue("文件类型在模式之后", fileTypeIndex > modeIndex)
        assertTrue("二次筛选清空回调仍在滚动区内", clearIndex >= 0)
        assertTrue("二次筛选清空仍在滚动区末尾（文件类型之后）", clearIndex > fileTypeIndex)
        assertFalse(
            "结果计数不再位于左侧滚动区",
            leftBlock.contains("state.visibleResults.size} 条"),
        )
    }
}
