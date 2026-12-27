package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.FavoritesTransferPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 19 R19-01：收藏备份/导入首读竞态的纯策略 + 源码契约测试。
 *
 * 缺陷：收藏导出在 SAF 回调里才调用 exportFavoritesJson()；导入直接用当前 favorites（首读未完成时为空）作为合并基线。
 * Activity 被回收重建后返回的新 ViewModel 尚未完成首读时，可能导出空备份覆盖已有备份，或导入丢本机旧收藏。
 *
 * 契约：
 * - 点击「备份 JSON」时先校验 initialLoadDone，生成 JSON 快照存入 pendingFavoritesExport，再启动 CreateDocument；
 * - 回调只写 pending 快照（绝不重新生成），Uri 取消/写入成功/失败/异常都清空 pending，空 pending 只提示不写文件；
 * - launchExportFavorites / launchImportFavorites 前置 guard；导入回调内二次检查；ViewModel.importFavoritesJson 入口 guard。
 */
class FavoritesTransferPolicyTest {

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

    private fun mainActivity(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/MainActivity.kt").readText(Charsets.UTF_8)

    private fun viewModelSource(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)

    private fun favoritesScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/FavoritesScreen.kt").readText(Charsets.UTF_8)

    /* ============================== 纯策略 ============================== */

    @Test
    fun canTransfer_onlyAfterInitialLoadDone() {
        assertFalse("首读未完成禁止备份/导入", FavoritesTransferPolicy.canTransfer(false))
        assertTrue("首读完成（成功或失败）后允许", FavoritesTransferPolicy.canTransfer(true))
        assertTrue(FavoritesTransferPolicy.LOADING_MESSAGE.contains("收藏仍在加载"))
        assertTrue(FavoritesTransferPolicy.EXPORT_STALE_MESSAGE.contains("重新导出"))
    }

    @Test
    fun exportSnapshot_neverBuildsBeforeLoad_andRejectsBlank() {
        var built = 0
        assertNull(
            "首读未完成不能调用生成器（否则会生成空备份）",
            FavoritesTransferPolicy.exportSnapshot(false) {
                built++
                """{"version":1,"favorites":[]}"""
            },
        )
        assertEquals(0, built)

        val json = """{"version":1,"favorites":[{"id":"a"}]}"""
        assertEquals(json, FavoritesTransferPolicy.exportSnapshot(true) { built++; json })
        assertEquals(1, built)
        assertNull("空白快照视为无效", FavoritesTransferPolicy.exportSnapshot(true) { "   " })
        assertNull("生成器返回 null 视为无效", FavoritesTransferPolicy.exportSnapshot(true) { null })
    }

    @Test
    fun pendingSnapshot_isOnlyValidWhenNonBlank() {
        assertNull(FavoritesTransferPolicy.pendingSnapshotOrNull(null))
        assertNull(FavoritesTransferPolicy.pendingSnapshotOrNull(""))
        assertNull(FavoritesTransferPolicy.pendingSnapshotOrNull("  "))
        val json = """{"version":1,"favorites":[{"id":"a"}]}"""
        assertEquals(json, FavoritesTransferPolicy.pendingSnapshotOrNull(json))
    }

    /* ============================== MainActivity 导出回调 ============================== */

    @Test
    fun exportFavoritesCallback_writesPendingSnapshot_andNeverRegeneratesJson() {
        val activity = mainActivity()
        val start = activity.indexOf("private val exportFavoritesLauncher")
        val end = activity.indexOf("private val importFavoritesLauncher")
        assertTrue("找不到 exportFavoritesLauncher", start >= 0)
        assertTrue("找不到 exportFavoritesLauncher 结束位置", end > start)
        val callback = activity.substring(start, end)

        // 回调内绝不能再调用 exportFavoritesJson（新 Activity 的 ViewModel 可能尚未完成首读）。
        assertFalse("回调不得重新生成收藏 JSON", callback.contains("exportFavoritesJson"))
        assertFalse("回调不得重建 FavoritesBackup", callback.contains("FavoritesBackup("))
        assertTrue("回调必须写入 MIME application/json 的选择器", callback.contains("\"application/json\""))

        // 先取走快照并清空 pending：取消/成功/失败都不残留。
        val consumeIndex = callback.indexOf("FavoritesTransferPolicy.pendingSnapshotOrNull(pendingFavoritesExport)")
        val clearIndex = callback.indexOf("pendingFavoritesExport = null")
        assertTrue("回调必须消费 pending 快照", consumeIndex >= 0)
        assertTrue("回调必须清空 pending", clearIndex > consumeIndex)

        // 取消分支在写入前直接返回。
        val cancelIndex = callback.indexOf("if (uri == null)")
        val openIndex = callback.indexOf("openOutputStream(uri)")
        assertTrue(cancelIndex > clearIndex)
        assertTrue(openIndex > cancelIndex)

        // 空 pending：提示已失效、不写文件；该检查必须位于打开输出流之前。
        assertTrue(callback.contains("if (pending == null)"))
        val staleIndex = callback.indexOf("FavoritesTransferPolicy.EXPORT_STALE_MESSAGE")
        assertTrue("空 pending 必须提示重新导出", staleIndex > cancelIndex)
        assertTrue("空 pending 必须在写入前中止", staleIndex < openIndex)
        val staleRegion = callback.substring(staleIndex, openIndex)
        assertTrue("空 pending 必须 return，不能继续写文件", staleRegion.contains("return@registerForActivityResult"))

        // 写入使用 pending 快照、UTF-8 无 BOM；成功/失败提示与结果导出风格一致。
        assertTrue(callback.contains("pending.toByteArray(Charsets.UTF_8)"))
        assertTrue(callback.contains("收藏夹已备份导出"))
        assertTrue(callback.contains("备份失败："))
        assertTrue("打开输出流失败必须抛错而不是静默成功", callback.contains("?: throw IOException(\"无法打开目标文件\")"))
        assertFalse(callback.contains("FEFF"))
    }

    @Test
    fun launchExportFavorites_guardsLoad_thenCapturesSnapshotIntoPendingBeforeLaunch() {
        val body = extractFunction(mainActivity(), "private fun launchExportFavorites()")

        val guardIndex = body.indexOf("FavoritesTransferPolicy.canTransfer(viewModel.state.value.initialLoadDone)")
        assertTrue("点击备份时必须先检查 initialLoadDone", guardIndex >= 0)
        assertTrue("未完成首读必须提示「收藏仍在加载」", body.contains("FavoritesTransferPolicy.LOADING_MESSAGE"))

        val buildIndex = body.indexOf("viewModel.exportFavoritesJson()")
        val pendingIndex = body.indexOf("pendingFavoritesExport = json")
        val launchIndex = body.indexOf("exportFavoritesLauncher.launch(")
        assertTrue("必须生成收藏 JSON 快照", buildIndex > guardIndex)
        assertTrue("快照必须在启动选择器前存入 pending", pendingIndex > buildIndex)
        assertTrue("必须先捕获快照再 launch CreateDocument", launchIndex > pendingIndex)
        assertTrue("快照生成仍由 exportSnapshot 门禁包裹", body.contains("FavoritesTransferPolicy.exportSnapshot(viewModel.state.value.initialLoadDone)"))

        val afterLaunch = body.substring(launchIndex)
        assertFalse("选择器启动后不得再生成快照", afterLaunch.contains("exportFavoritesJson"))
        assertTrue("选择器启动失败/异常时必须清空 pending", Regex("pendingFavoritesExport = null").findAll(body).count() >= 2)
        assertTrue("建议文件名保持 bt-search-favorites-YYYYMMDD-HHmm.json", body.contains("bt-search-favorites-"))
    }

    /* ============================== MainActivity 导入 guard ============================== */

    @Test
    fun launchImportFavorites_blocksUntilInitialLoadDone() {
        val body = extractFunction(mainActivity(), "private fun launchImportFavorites()")
        val guardIndex = body.indexOf("FavoritesTransferPolicy.canTransfer(viewModel.state.value.initialLoadDone)")
        val pickerIndex = body.indexOf("importFavoritesLauncher.launch(")
        assertTrue("点击导入时必须先检查 initialLoadDone", guardIndex >= 0)
        assertTrue("guard 必须在打开选择器之前", pickerIndex > guardIndex)
        assertTrue(body.contains("FavoritesTransferPolicy.LOADING_MESSAGE"))
        val guardRegion = body.substring(0, pickerIndex)
        assertTrue("未就绪必须 return，不能启动选择器", guardRegion.contains("return"))
        assertTrue(
            "原有文件类型过滤保持",
            body.contains("arrayOf(\"application/json\", \"text/plain\", \"*/*\")"),
        )
    }

    @Test
    fun importFavoritesCallback_rechecksInitialLoadDone_beforeReadingOrMerging() {
        val activity = mainActivity()
        val start = activity.indexOf("private val importFavoritesLauncher")
        val end = activity.indexOf("override fun onCreate(")
        assertTrue(start >= 0)
        assertTrue(end > start)
        val callback = activity.substring(start, end)

        val guardIndex = callback.indexOf("FavoritesTransferPolicy.canTransfer(viewModel.state.value.initialLoadDone)")
        assertTrue("导入回调必须二次检查 initialLoadDone", guardIndex >= 0)
        val readIndex = callback.indexOf("openInputStream(uri)")
        val mergeIndex = callback.indexOf("viewModel.importFavoritesJson(json)")
        assertTrue("二次检查必须在读取文件之前", readIndex > guardIndex)
        assertTrue("二次检查必须在合并之前", mergeIndex > guardIndex)
        assertTrue(callback.contains("FavoritesTransferPolicy.LOADING_MESSAGE"))
        val guardRegion = callback.substring(guardIndex, readIndex)
        assertTrue("guard 分支必须 return，不能继续读取/合并", guardRegion.contains("return@registerForActivityResult"))
        assertTrue("空文件提示保持", callback.contains("所选文件为空"))
        assertTrue("导入失败提示保持", callback.contains("导入失败："))
    }

    /* ============================== ViewModel guard ============================== */

    @Test
    fun viewModel_exportFavoritesJson_returnsNullBeforeInitialLoadDone() {
        val vm = viewModelSource()
        assertTrue("导出函数签名必须可空，调用方才能区分未就绪与空备份", vm.contains("fun exportFavoritesJson(): String?"))
        val body = extractFunction(vm, "fun exportFavoritesJson(): String?")
        val guardIndex = body.indexOf("FavoritesTransferPolicy.canTransfer(s.initialLoadDone)")
        val encodeIndex = body.indexOf("json.encodeToString(backup)")
        assertTrue("导出快照函数入口必须有 initialLoadDone guard", guardIndex >= 0)
        assertTrue("guard 必须在生成 JSON 之前", encodeIndex > guardIndex)
        assertTrue("未就绪必须返回 null 而不是空备份", body.substring(0, encodeIndex).contains("return null"))
        assertTrue("就绪后仍生成 FavoritesBackup(version = 1) 快照", body.contains("FavoritesBackup("))
    }

    @Test
    fun viewModel_importFavoritesJson_guardsInitialLoadDone_beforeParsingAndMerging() {
        val body = extractFunction(viewModelSource(), "fun importFavoritesJson(raw: String)")
        val guardIndex = body.indexOf("FavoritesTransferPolicy.canTransfer(_state.value.initialLoadDone)")
        val parseIndex = body.indexOf("json.decodeFromString")
        val updateIndex = body.indexOf("_state.update { it.copy(favorites = merged) }")
        val persistIndex = body.indexOf("persistFavorites(merged)")
        assertTrue("importFavoritesJson 入口必须 guard initialLoadDone", guardIndex >= 0)
        assertTrue("绝不能把未初始化空列表当可信合并基线：guard 必须在解析前", guardIndex < parseIndex)
        assertTrue("guard 必须在状态更新前", guardIndex < updateIndex)
        assertTrue("guard 必须在写盘前", guardIndex < persistIndex)
        val guardRegion = body.substring(0, parseIndex)
        assertTrue("未就绪提示必须为统一文案", guardRegion.contains("showMessage(FavoritesTransferPolicy.LOADING_MESSAGE)"))
        assertTrue("未就绪必须 return", guardRegion.contains("return"))
        // 现有合并/去重/成功后标记 touched + 持久化保持。
        assertTrue(body.contains("before.forEach { seen.add(it.canonicalKey()) }"))
        assertTrue(body.contains("favoritesTouched = true"))
        assertTrue(persistIndex > updateIndex)
    }

    /* ============================== FavoritesScreen 禁用 ============================== */

    @Test
    fun favoritesScreen_backupAndImportButtons_areBoundToInitialLoadDone() {
        val screen = favoritesScreen()
        assertTrue("FavoritesHeader 调用必须传入 initialLoadDone", screen.contains("transferEnabled = state.initialLoadDone"))
        assertTrue("FavoritesHeader 必须有 transferEnabled 参数", screen.contains("transferEnabled: Boolean"))
        val header = extractFunction(screen, "private fun FavoritesHeader(")

        val importIndex = header.indexOf("FilledTonalButton(")
        val exportIndex = header.indexOf("OutlinedButton(")
        assertTrue("必须保留导入 JSON 按钮", importIndex >= 0)
        assertTrue("必须保留备份 JSON 按钮", exportIndex > importIndex)

        val importRegion = header.substring(importIndex, exportIndex)
        assertTrue(importRegion.contains("onClick = onImportFavorites"))
        assertTrue("导入按钮必须绑定 enabled = transferEnabled", importRegion.contains("enabled = transferEnabled"))
        assertTrue(importRegion.contains("Text(\"导入 JSON\""))

        val exportRegion = header.substring(exportIndex, header.indexOf("IconButton(", exportIndex))
        assertTrue(exportRegion.contains("onClick = onExportFavorites"))
        assertTrue("备份按钮必须绑定 enabled = transferEnabled", exportRegion.contains("enabled = transferEnabled"))
        assertTrue(exportRegion.contains("Text(\"备份 JSON\""))

        // 「导入 JSON」无条件显示（空收藏也能导入；仅禁用），备份按钮仍只在有收藏时出现。
        val flowIndex = header.indexOf("FlowRow(")
        val countBlockIndex = header.indexOf("if (favoritesCount > 0) {", flowIndex)
        assertTrue(countBlockIndex > flowIndex)
        assertTrue("导入按钮位于 favoritesCount > 0 之前（无条件显示）", importIndex < countBlockIndex)
        assertTrue("备份按钮位于 favoritesCount > 0 之内", exportIndex > countBlockIndex)
    }
}
