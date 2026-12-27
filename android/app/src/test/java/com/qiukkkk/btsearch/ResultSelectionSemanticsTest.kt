package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.ui.screens.ResultSelectionSemantics
import com.qiukkkk.btsearch.ui.screens.resultSelectionSemantics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 19 R19-05：普通浏览模式结果卡恒读「未选中」的语义噪声修复。
 *
 * 缺陷：ResultItemRow 无条件 `semantics { selected = isSelected; stateDescription = "已选中"/"未选中" }`，
 * 普通模式下每张卡都声明「未选中」，TalkBack 噪声/误解。
 *
 * 修复：纯 Kotlin resultSelectionSemantics(inMultiSelect, isSelected) —— 普通模式返回 null，
 * Compose 仅在非 null（多选模式）时追加 selected/stateDescription；标题/内容/点击动作/长按「多选」语义保留。
 */
class ResultSelectionSemanticsTest {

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

    private fun searchScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt").readText(Charsets.UTF_8)

    /* ============================== 纯策略 ============================== */

    @Test
    fun normalBrowseMode_neverDeclaresSelectionState() {
        assertNull(
            "普通模式没有任何选中状态，不能声明 selected/stateDescription",
            resultSelectionSemantics(inMultiSelect = false, isSelected = false),
        )
        assertNull(
            "普通模式即使残留 isSelected=true 也不得声明选中态",
            resultSelectionSemantics(inMultiSelect = false, isSelected = true),
        )
    }

    @Test
    fun multiSelectMode_declaresSelectedAndReadableStateDescription() {
        assertEquals(
            ResultSelectionSemantics(selected = false, stateDescription = "未选中"),
            resultSelectionSemantics(inMultiSelect = true, isSelected = false),
        )
        assertEquals(
            ResultSelectionSemantics(selected = true, stateDescription = "已选中"),
            resultSelectionSemantics(inMultiSelect = true, isSelected = true),
        )
    }

    /* ============================== Compose 调用点契约 ============================== */

    @Test
    fun resultItemRow_appliesSelectionSemanticsOnlyWhenSelectionSemanticsIsNotNull() {
        val row = extractFunction(searchScreen(), "private fun ResultItemRow(")

        assertTrue(
            "选中语义必须由 resultSelectionSemantics(inMultiSelect, isSelected) 派生",
            row.contains("val selectionSemantics = resultSelectionSemantics(inMultiSelect, isSelected)"),
        )
        assertTrue("仅当 selectionSemantics 非空（多选模式）才追加语义", row.contains("if (selectionSemantics != null) {"))
        assertTrue(row.contains("Modifier.semantics {"))
        assertTrue(row.contains("selected = selectionSemantics.selected"))
        assertTrue(row.contains("stateDescription = selectionSemantics.stateDescription"))

        // 选中属性只能出现在条件块内，且每项只有一处赋值。
        assertEquals("ResultItemRow 只能有一处 stateDescription 赋值", 1, Regex("stateDescription\\s*=").findAll(row).count())
        assertEquals(
            "ResultItemRow 只能有一处 selected 赋值（条件块内）",
            1,
            Regex("(?m)^\\s*selected\\s*=").findAll(row).count(),
        )
        assertFalse("不得再无条件 selected = isSelected", row.contains("selected = isSelected"))
        assertFalse("不得再无条件写死 stateDescription 三目", row.contains("stateDescription = if (isSelected)"))

        // 普通模式（selectionSemantics == null）走空 Modifier 分支，不追加任何选中语义。
        val thenIndex = row.indexOf(".then(")
        assertTrue("必须通过 .then(...) 条件追加 semantics", thenIndex >= 0)
        val elseIndex = row.indexOf("} else {", thenIndex)
        val paddingIndex = row.indexOf(".padding(", thenIndex)
        assertTrue(elseIndex > thenIndex && paddingIndex > elseIndex)
        val elseRegion = row.substring(elseIndex, paddingIndex)
        assertTrue(elseRegion.contains("Modifier"))
        assertFalse("空分支不得声明 selected", elseRegion.contains("selected"))
        assertFalse("空分支不得声明 stateDescription", elseRegion.contains("stateDescription"))
    }

    @Test
    fun resultItemRow_keepsTitleContentClickAndLongClickSemantics() {
        val row = extractFunction(searchScreen(), "private fun ResultItemRow(")
        // 点击/长按动作与标签保持：普通模式点击查看详情、长按进入多选（文案「多选」保留是正确引导）。
        assertTrue(row.contains(".combinedClickable("))
        assertTrue(row.contains("onClickLabel = clickLabel"))
        assertTrue(row.contains("onLongClickLabel = \"多选\""))
        assertTrue(row.contains("onClick = onClick"))
        assertTrue(row.contains("onLongClick = onLongClick"))
        assertTrue(row.contains("\"取消选择\""))
        assertTrue(row.contains("\"选择\""))
        assertTrue(row.contains("\"查看详情\""))
        // 卡片内容（标题/来源/大小等）与复制磁力按钮不受影响。
        assertTrue(row.contains("text = annotatedTitle"))
        assertTrue(row.contains("onCopyMagnet"))
        assertTrue(row.contains("contentDescription = \"复制磁力\""))
    }
}
