package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.ResultsExport
import com.qiukkkk.btsearch.data.ResultsExportUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 12 静态契约：结果页「导出当前筛选结果为 txt」入口的可发现性、固定可达位置与
 * 点击瞬间快照 + SAF 写入链路。
 *
 * 这些断言读取源码文本，配合 [ResultsExportTest] 的纯逻辑测试，防止按钮被误移进
 * 横向滚动区、缩到 48dp 以下、或在选择器返回后才取当前状态（导致筛选错配）。
 */
class ResultsExportUiPolicyTest {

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

    private fun searchScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt")
            .readText(Charsets.UTF_8)

    @Test
    fun exportButtonPolicy_is48dp_visibleOnlyWithResults_andDiscoverable() {
        assertEquals(48, ResultsExportUi.BUTTON_SIZE_DP)
        assertTrue(ResultsExportUi.BAR_MIN_HEIGHT_DP >= 48)
        assertFalse("无结果时不显示导出按钮", ResultsExportUi.isVisible(0))
        assertFalse(ResultsExportUi.isVisible(-3))
        assertTrue(ResultsExportUi.isVisible(1))
        assertTrue(ResultsExportUi.isVisible(2500))

        val description = ResultsExportUi.CONTENT_DESCRIPTION
        assertTrue("读屏名称需说明用途", description.contains("导出"))
        assertTrue("读屏名称需说明格式", description.contains("txt"))
        assertEquals("text/plain", ResultsExport.MIME_TYPE)
    }

    @Test
    fun slimControlBar_keepsFiltersScrollable_andExportButtonOutsideScrollRegion() {
        val body = extractFunction(searchScreen(), "private fun SlimControlBar(")

        // 仅当有结果时显示，使用共享策略（Compose 与测试同一常量）。
        assertTrue(body.contains("val showExport = ResultsExportUi.isVisible(state.visibleResults.size)"))

        // 左侧原有控件放进 weight(1f) 的横向滚动 Row；整个控制条只有这一处横向滚动。
        val scrollIndex = body.indexOf(".horizontalScroll(rememberScrollState())")
        val weightIndex = body.indexOf(".weight(1f)")
        assertTrue("左侧控件区必须可横向滚动", scrollIndex >= 0)
        assertTrue("weight(1f) 必须在横向滚动之前，把宽度让给右侧固定区域（计数 + 导出按钮）", weightIndex in 0 until scrollIndex)
        assertEquals(
            "只有左侧控件区可以横向滚动（导出按钮不能进入滚动区）",
            1,
            Regex("horizontalScroll\\(").findAll(body).count(),
        )

        // 阶段 27：导出按钮位于左侧滚动 Row 与结果计数之外的固定右侧 Row 中，
        // 仍在 `if (showExport) {` 内，固定 48dp，图标 + 清晰读屏名称。
        // 这里定位到渲染导出按钮的那个 `if (showExport) {` 代码块（左侧 padding 已不再含 showExport 表达式）。
        val showExportIndex = body.indexOf("if (showExport) {")
        assertTrue("导出按钮需在左侧滚动 Row 之后渲染", showExportIndex > scrollIndex)
        val buttonIndex = body.indexOf("IconButton(", showExportIndex)
        assertTrue(buttonIndex > showExportIndex)
        val buttonRegion = body.substring(buttonIndex, minOf(body.length, buttonIndex + 700))
        assertTrue(buttonRegion.contains("onClick = onExportResults"))
        assertTrue(buttonRegion.contains("ResultsExportUi.BUTTON_SIZE_DP.dp"))
        assertTrue(buttonRegion.contains("Icons.Rounded.Download"))
        assertTrue(buttonRegion.contains("contentDescription = ResultsExportUi.CONTENT_DESCRIPTION"))
        assertFalse(buttonRegion.contains("horizontalScroll"))

        // 原控制条内容仍全部保留（阶段 1–11 不回退）：排序/来源/模式/文件类型/计数/失败源/清空。
        listOf(
            "选择排序方式",
            "选择搜索源",
            "切换匹配模式",
            "选择文件类型",
            "state.visibleResults.size",
            "failedSources.isNotEmpty()",
            "state.secondaryFilterCount > 0",
        ).forEach { marker ->
            assertTrue("SlimControlBar 丢失原有控件：$marker", body.contains(marker))
        }
    }

    @Test
    fun exportCallback_isWiredThroughBtSearchAppToMainActivity() {
        val search = searchScreen()
        val searchHead = search.substring(search.indexOf("fun SearchScreen(")).take(700)
        assertTrue(searchHead.contains("onExportResults: () -> Unit"))
        assertTrue(search.contains("onExportResults = onExportResults"))

        val app = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt")
            .readText(Charsets.UTF_8)
        // BtSearchApp 参数、两处 AppTabContent 调用、AppTabContent 参数、SearchScreen 调用。
        assertTrue(Regex("onExportResults").findAll(app).count() >= 5)
        assertTrue(app.contains("onExportResults: () -> Unit"))
        assertTrue(app.contains("onExportResults = onExportResults"))

        val activity = sourceFile("app/src/main/java/com/qiukkkk/btsearch/MainActivity.kt")
            .readText(Charsets.UTF_8)
        assertTrue(activity.contains("onExportResults = ::launchExportResults"))
    }

    @Test
    fun mainActivity_snapshotsAtClick_thenWritesUtf8OnlyAfterUserConfirms() {
        val activity = sourceFile("app/src/main/java/com/qiukkkk/btsearch/MainActivity.kt")
            .readText(Charsets.UTF_8)

        // SAF：text/plain；建议文件名来自快照（本地时间 bt-results-YYYYMMDD-HHmm.txt）。
        assertTrue(activity.contains("ActivityResultContracts.CreateDocument(ResultsExport.MIME_TYPE)"))

        val launchBody = extractFunction(activity, "private fun launchExportResults()")
        val buildIndex = launchBody.indexOf("viewModel.buildResultsExportSnapshot()")
        val pendingIndex = launchBody.indexOf("pendingResultsExport = snapshot")
        val launchIndex = launchBody.indexOf("exportResultsLauncher.launch(snapshot.fileName)")
        assertTrue("点击时必须先同步生成快照", buildIndex >= 0)
        assertTrue("快照必须保存进 pending 字段", pendingIndex > buildIndex)
        assertTrue("必须先存快照再打开选择器", launchIndex > pendingIndex)
        assertTrue("空结果必须提示且不启动选择器", launchBody.contains("viewModel.showMessage(ResultsExport.NO_RESULTS_NOTICE)"))
        assertTrue(launchBody.contains("if (snapshot == null"))

        // 回调：取消（uri == null）直接返回、清空 pending；写入只发生在确认后，且 UTF-8 无 BOM。
        val callbackStart = activity.indexOf("ActivityResultContracts.CreateDocument(ResultsExport.MIME_TYPE)")
        val callback = activity.substring(
            callbackStart,
            activity.indexOf("private val exportFavoritesLauncher", callbackStart),
        )
        val cancelIndex = callback.indexOf("if (uri == null)")
        val openIndex = callback.indexOf("openOutputStream(uri)")
        assertTrue(cancelIndex >= 0)
        assertTrue("取消分支必须在写入之前", cancelIndex < openIndex)
        assertTrue(callback.contains("pendingResultsExport = null"))
        assertTrue(callback.contains("Charsets.UTF_8"))
        assertTrue(callback.contains("已导出 \${pending.count} 条结果"))
        assertTrue(callback.contains("导出失败："))
        assertTrue("Activity 重建丢失 pending 时不得写入", callback.contains("导出内容已失效，请重新导出"))
        assertFalse("不得写 BOM", callback.contains("FEFF"))
        assertFalse("不得在回调里重新读取当前筛选结果", callback.contains("buildResultsExportSnapshot"))
    }

    @Test
    fun formatter_isPureKotlinWithoutAndroidStorageOrNetworkImports() {
        val source = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/ResultsExport.kt")
            .readText(Charsets.UTF_8)
        val imports = source.lines()
            .map { it.trim() }
            .filter { it.startsWith("import ") }
        assertTrue(imports.isNotEmpty())
        imports.forEach { line ->
            assertTrue(
                "ResultsExport.kt 只允许纯 Kotlin/Java 时间与模型导入，发现：$line",
                line.startsWith("import java.time.") ||
                    line.startsWith("import java.util.") ||
                    line.startsWith("import com.qiukkkk.btsearch.model."),
            )
        }
        // 格式化/快照路径不包含任何存储、偏好或网络调用。
        listOf(
            "openOutputStream",
            "SharedPreferences",
            "PrefsStore",
            "BtRepository",
            "OkHttp",
            "viewModelScope",
            "android.",
        ).forEach { forbidden ->
            assertFalse("ResultsExport.kt 不应出现 $forbidden", source.contains(forbidden))
        }
    }
}
