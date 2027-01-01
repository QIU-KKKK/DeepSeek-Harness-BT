package com.qiukkkk.btsearch

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.qiukkkk.btsearch.data.FavoritesTransferPolicy
import com.qiukkkk.btsearch.data.FavoritesReadStatus
import com.qiukkkk.btsearch.data.decodeFavorites
import com.qiukkkk.btsearch.data.readFavoritesSafely
import com.qiukkkk.btsearch.data.prefsJson
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.vm.UiState
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.AccessDeniedException

/**
 * 阶段 19 R19-01：收藏备份/导入首读竞态的纯策略 + 源码契约测试。
 *
 * 缺陷：收藏导出在 SAF 回调里才调用 exportFavoritesJson()；导入直接用当前 favorites（首读未完成时为空）作为合并基线。
 * Activity 被回收重建后返回的新 ViewModel 尚未完成首读时，可能导出空备份覆盖已有备份，或导入丢本机旧收藏。
 *
 * 契约：
 * - 点击「备份 JSON」时先校验首读完成且收藏可用，生成 JSON 快照存入 pendingFavoritesExport，再启动 CreateDocument；
 * - 回调只写 pending 快照（绝不重新生成），Uri 取消/写入成功/失败/异常都清空 pending，空 pending 只提示不写文件；
 * - launchExportFavorites / launchImportFavorites 前置 guard；导入回调内二次检查；ViewModel.importFavoritesJson 入口 guard。
 */
class FavoritesTransferPolicyTest {

    private val oneGood = """{"id":"ok","source":"nyaa","title":"Local sample"}"""
    private val mixedRows = " [ $oneGood, {\"id\":\"bad\",\"title\":42} ] "

    @Test
    fun neverTransferTemporaryEmptyOnMixedData() = runTest {
        val original = mixedRows.toByteArray()
        val backups = mutableListOf<String>()
        val loaded = readFavoritesSafely({ String(original, Charsets.UTF_8) }, { backups.add(it) })
        val s = UiState(initialLoadDone = true).acceptFavoritesRead(0, loaded)
        assertEquals(81, original.size)
        assertEquals(listOf("Local sample"), s.favorites.map { it.title })
        assertEquals(FavoritesReadStatus.PARTIAL, s.favoritesReadStatus)
        assertEquals(1, s.invalidFavoritesCount)
        assertFalse(s.favoritesReady)
        assertTrue(s.hasOriginalFavorites)
        assertArrayEquals(original, loaded.original!!.toByteArray())
        assertArrayEquals(original, backups.single().toByteArray())
        var writes = 0
        val snapshot = FavoritesTransferPolicy.exportSnapshot(s.initialLoadDone, s.favoritesReadStatus) {
            writes++
            prefsJson.encodeToString(s.favorites)
        }
        assertNull(snapshot)
        assertEquals(0, writes)
    }

    @Test
    fun neverTransferTemporaryEmptyOnIoError() = runTest {
        val read = readFavoritesSafely({ throw IOException("synthetic read") }, { fail("no source to back up") })
        val s = UiState(initialLoadDone = true).acceptFavoritesRead(0, read)
        assertFalse(s.favoritesReady)
        assertFalse(s.hasOriginalFavorites)
        assertTrue(s.favoritesReadStatus.canRetry)
        assertEquals(FavoritesReadStatus.READ_ERROR, s.favoritesReadStatus)
        assertNull(read.original)
    }

    @Test
    fun absentOrGenuinelyEmptyIsReadyAndExistingRecordsNeedNoOptionalFields() = runTest {
        listOf(null, "[]", " \n[  ] ").forEach { raw ->
            val read = readFavoritesSafely({ raw }, { fail("healthy source") })
            val s = UiState(initialLoadDone = true).acceptFavoritesRead(0, read)
            assertTrue(s.favoritesReady)
            assertTrue(s.favorites.isEmpty())
            assertNull(s.beginFavoritesRetry())
            assertFalse(s.hasOriginalFavorites)
        }
        val legacy = """[{"id":"a","title":"历史收藏","source":"old","legacy":true},$oneGood]"""
        val read = decodeFavorites(legacy)
        assertEquals(FavoritesReadStatus.READY, read.status)
        assertEquals(listOf("a", "ok"), read.items.map { it.id })
        assertEquals(read.items, decodeFavorites(prefsJson.encodeToString(read.items)).items)
        assertNull(read.original)
    }

    @Test
    fun badJsonWrongRootAndEntirelyBadListsStayProtected() = runTest {
        listOf("", "  ", "null", "{}", "[$oneGood", "[null]", "[1, false, {}]", "[] garbage").forEach { raw ->
            val read = readFavoritesSafely({ raw }, { throw IOException("backup failed") })
            assertEquals(raw, read.original)
            val s = UiState(initialLoadDone = true).acceptFavoritesRead(0, read)
            assertEquals(FavoritesReadStatus.CORRUPT, s.favoritesReadStatus)
            assertEquals(raw.isNotEmpty(), s.hasOriginalFavorites)
            assertFalse(s.favoritesReady)
            assertTrue(s.favoritesReadStatus.canRetry)
        }
    }

    @Test
    fun mixedLegacyRowsWithUnexpectedTypesOrBlankIdentityNeverEnableWrites() {
        val malformed = listOf(
            """{"id":" ","title":"title","source":"src"}""",
            """{"id":"bad","title":"","source":"src"}""",
            """{"id":"bad","title":"title","source":42}""",
            """{"id":"bad","title":"title","source":"src","size":{}}""",
            "null", "[]", "true", "{}",
        )
        val raw = "[$oneGood," + malformed.joinToString(",") + "]"
        val read = decodeFavorites(raw)
        assertEquals(FavoritesReadStatus.PARTIAL, read.status)
        assertEquals(listOf("ok"), read.items.map { it.id })
        assertEquals(malformed.size, read.invalidCount)
        assertEquals(raw, read.original)
    }

    @Test
    fun retryRestoresOnlyFreshDataAndNeverReplaysRejectedActions() = runTest {
        val broken = UiState(initialLoadDone = true).acceptFavoritesRead(0, decodeFavorites(mixedRows))
        val reading = checkNotNull(broken.clearedForHome().beginFavoritesRetry())
        assertNull(reading.beginFavoritesRetry())
        assertFalse(reading.favoritesReady)
        assertFalse(reading.hasOriginalFavorites)
        assertSame(reading, reading.acceptFavoritesRead(0, decodeFavorites("[]")))
        val failed = reading.acceptFavoritesRead(1, readFavoritesSafely({ throw IOException() }, {}))
        val retry = checkNotNull(failed.beginFavoritesRetry())
        val restored = retry.acceptFavoritesRead(2, decodeFavorites("[$oneGood]"))
        assertTrue(restored.favoritesReady)
        assertFalse(restored.hasOriginalFavorites)
        assertEquals(0, restored.invalidFavoritesCount)
        assertEquals(listOf("ok"), restored.favorites.map { it.id })
        assertSame(restored, restored.acceptFavoritesRead(1, decodeFavorites(mixedRows)))
        assertSame(restored, restored.acceptFavoritesRead(2, decodeFavorites("[]")))
        assertNull(restored.beginFavoritesRetry())
        val retryBody = extractFunction(viewModelSource(), "fun retryReadFavorites()")
        assertTrue(retryBody.contains("beginFavoritesRetry() ?: return"))
        assertFalse(retryBody.contains("persistFavorites("))
        assertFalse(retryBody.contains("saveFavorites("))
    }

    @Test
    fun cancelledReadOrBackupIsNeverReportedAsDamage() = runTest {
        for (cancelWhileBackingUp in listOf(false, true)) {
            try {
                readFavoritesSafely(
                    readRaw = { if (cancelWhileBackingUp) mixedRows else throw CancellationException() },
                    backupOnce = { throw CancellationException() },
                )
                fail("cancellation must propagate")
            } catch (_: CancellationException) {
                // Expected.
            }
        }
    }

    @Test
    fun everyMutationChecksReadinessBeforeChangingTheList() {
        val vm = viewModelSource()
        for (name in listOf("toggleFavorite", "clearFavorites", "addFavoritesBatch", "removeFavoritesBatch", "importFavoritesJson")) {
            val body = extractFunction(vm, "fun $name(")
            val guard = body.indexOf("if (!requireFavoritesReady()) return")
            assertTrue(name, guard >= 0)
            assertTrue(name, body.indexOf("copy(favorites =") > guard)
            assertTrue(name, body.indexOf("persistFavorites(") > guard)
        }
        val persist = extractFunction(vm, "private fun persistFavorites(")
        assertTrue(persist.contains("if (!_state.value.favoritesReady) return"))
        val pref = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/PrefsStore.kt").readText()
        val read = extractFunction(pref, "suspend fun readFavorites()")
        assertFalse(read.contains("safeData"))
        assertFalse(read.contains("saveFavorites("))
        assertTrue(read.contains("backupCorruptOnce(KEY_FAVORITES_BACKUP"))
        assertTrue(extractFunction(pref, "suspend fun backupCorruptOnce(").contains("if (store[backupKey] == null)"))
        val search = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt").readText()
        val batch = extractFunction(search, "onBatchFavorite = ")
        assertTrue(batch.contains("if (viewModel.requireFavoritesReady())"))
        assertTrue(batch.indexOf("clearSelection()") > batch.indexOf("addFavoritesBatch("))
        assertTrue(search.contains("onClick = onToggleFavorite, enabled = favoritesReady"))
    }

    @Test
    fun recoveryScreenOffersRetryAndSeparateOriginalOnlyNoOrdinaryEmptyActions() {
        val screen = favoritesScreen()
        val guard = screen.indexOf("if (!state.favoritesReady)")
        assertTrue(guard >= 0 && screen.indexOf("FavoritesReadNotice(state,") > guard)
        assertTrue(screen.indexOf("FavoritesHeader(") > guard)
        val notice = extractFunction(screen, "private fun FavoritesReadNotice(")
        assertTrue(notice.contains("重新读取"))
        assertTrue(notice.contains("另存原件"))
        assertTrue(notice.contains("if (state.hasOriginalFavorites)"))
        assertFalse(notice.contains("onImportFavorites"))
        assertFalse(notice.contains("onRequestClearFavorites"))
        val activity = mainActivity()
        val callback = activity.substring(activity.indexOf("private val originalFavoritesLauncher"), activity.indexOf("private fun launchOriginalFavoritesExport"))
        val write = callback.indexOf("openOutputStream(uri)")
        assertTrue(callback.indexOf("pendingOriginalFavorites = null") in 0 until write)
        assertTrue(callback.indexOf("if (uri == null)") in 0 until write)
        assertTrue(callback.indexOf("if (original.isNullOrEmpty())") in 0 until write)
        assertTrue(callback.contains("original.toByteArray(Charsets.UTF_8)"))
        assertFalse(callback.contains("exportFavoritesJson"))
        assertFalse(callback.contains("pendingFavoritesExport"))
    }

    // 使用与应用一致的 Preferences 文件与键。只在本测试创建的目录中造数据。
    private val favoritesKey = stringPreferencesKey("favorites_json")
    private val backupKey = stringPreferencesKey("favorites_json_corrupt_backup")

    /** 关闭后重新打开同一文件，防止只验证进程内缓存。 */
    private suspend fun <T> withStore(
        file: File,
        migrations: List<DataMigration<Preferences>> = emptyList(),
        test: suspend (DataStore<Preferences>) -> T,
    ): T {
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + job),
                migrations = migrations,
                produceFile = { file },
            )
            return test(store)
        } finally {
            job.cancelAndJoin()
        }
    }

    /** 仅构造测试原件。Windows 上只重试同一文件的 .tmp 原子替换，操作和故障注入均不走这里。 */
    private suspend fun seedFixture(file: File, raw: String, oldBackup: String? = null): Int {
        var retries = 0
        while (true) {
            try {
                withStore(file) { store ->
                    store.edit {
                        it[favoritesKey] = raw
                        if (oldBackup != null) it[backupKey] = oldBackup
                    }
                }
                return retries
            } catch (failure: AccessDeniedException) {
                val path = file.absolutePath
                if (File.separatorChar != '\\' || failure.file != "$path.tmp" || failure.otherFile != path || retries >= 2) {
                    throw failure
                }
                // withStore 的 finally 已 cancelAndJoin，只有关闭旧实例后才允许下一次初始化。
                retries++
                println("Windows fixture ${file.name} rename retry $retries/2")
                delay(50L * retries)
            }
        }
    }

    /**
     * 生产 readFavoritesSafely / UiState 门禁 + 独立 DataStore 集成测试。
     * 五个操作提供不同的测试写入目标，实际界面的入口接线另由 everyMutationChecksReadinessBeforeChangingTheList 核对。
     */
    @Test
    fun sixReadFailuresBlockFiveMutationsAndKeepOriginalAcrossReopen() = runBlocking {
        val folders = TemporaryFolder()
        folders.create()
        try {
            val initial = List(10) { BtItem(id = "id-$it", source = "legacy", title = "样本 $it") }
            val rows = initial.joinToString(",\n") { prefsJson.encodeToString(it) }
            val valid = "[\n$rows\n]"
            val cases = linkedMapOf(
                "null 行" to "[ $rows, null ]",
                "空标题" to """[ $rows, {"id":"x","source":"legacy","title":"  "} ]""",
                "错误类型" to """[ $rows, {"id":"x","source":"legacy","title":false} ]""",
                "截断" to valid.dropLast(1),
                "首读异常" to valid,
                "备份异常" to "[ $rows, {} ]",
            )
            val extra = BtItem(id = "new", source = "local", title = "新条目")
            val operations = linkedMapOf(
                "加星" to listOf(extra) + initial,
                "取消" to initial.drop(1),
                "批量" to listOf(extra, extra.copy(id = "new-2")) + initial,
                "导入" to initial + extra,
                "清空" to emptyList(),
            )
            var count = 0
            var seedRetries = 0
            for ((fault, raw) in cases) for ((action, target) in operations) {
                val case = "$fault / $action"
                val file = File(folders.root, "case-${count++}.preferences_pb")
                val oldBackup = if (fault == "空标题") "previous backup" else null
                seedRetries += seedFixture(file, raw, oldBackup)

                var readFailures = 0
                var backupAttempts = 0
                var backupFailures = 0
                var writes = 0
                val failFirstRead = object : DataMigration<Preferences> {
                    override suspend fun shouldMigrate(currentData: Preferences): Boolean {
                        readFailures++
                        throw IOException("synthetic first read")
                    }
                    override suspend fun migrate(currentData: Preferences): Preferences = currentData
                    override suspend fun cleanUp() = Unit
                }
                suspend fun attempt(state: UiState, store: DataStore<Preferences>) {
                    if (!state.favoritesReady) return
                    writes++
                    store.edit { it[favoritesKey] = prefsJson.encodeToString(target) }
                }
                val migrations = if (fault == "首读异常") listOf(failFirstRead) else emptyList()
                val blocked = withStore(file, migrations) { store ->
                    val read = readFavoritesSafely(
                        readRaw = { store.data.first()[favoritesKey] },
                        backupOnce = { original ->
                            backupAttempts++
                            // Windows may briefly lock the fixture during the atomic rename.
                            // Never retry the injected failure or any other I/O failure.
                            var retries = 0
                            while (true) {
                                try {
                                    store.edit {
                                        if (it[backupKey] == null) it[backupKey] = original
                                        if (fault == "备份异常") {
                                            backupFailures++
                                            throw IOException("synthetic backup transaction")
                                        }
                                    }
                                    break
                                } catch (failure: AccessDeniedException) {
                                    val path = file.absolutePath
                                    if (File.separatorChar != '\\' || failure.file != "$path.tmp" ||
                                        failure.otherFile != path || retries >= 2) throw failure
                                    retries++
                                    println("Windows backup fixture ${file.name} rename retry $retries/2")
                                    delay(50L * retries)
                                }
                            }
                        },
                    )
                    val expectedStatus = when (fault) {
                        "首读异常" -> FavoritesReadStatus.READ_ERROR
                        "截断" -> FavoritesReadStatus.CORRUPT
                        else -> FavoritesReadStatus.PARTIAL
                    }
                    assertEquals(case, expectedStatus, read.status)
                    assertEquals(case, if (fault == "首读异常") 1 else 0, readFailures)
                    assertEquals(case, if (fault == "首读异常") 0 else 1, backupAttempts)
                    assertEquals(case, if (fault == "备份异常") 1 else 0, backupFailures)
                    if (expectedStatus == FavoritesReadStatus.PARTIAL) {
                        assertEquals(case, initial, read.items)
                        assertEquals(case, 1, read.invalidCount)
                    }
                    val state = UiState(initialLoadDone = true).acceptFavoritesRead(0, read)
                    assertNull(case, FavoritesTransferPolicy.exportSnapshot(true, read.status) {
                        error("$case generated an unsafe export")
                    })
                    attempt(state, store)
                    assertEquals(case, 0, writes)
                    state
                }

                withStore(file) { store ->
                    val disk = store.data.first()
                    assertArrayEquals(case, raw.toByteArray(), disk[favoritesKey]!!.toByteArray())
                    val expectedBackup = when (fault) {
                        "首读异常", "备份异常" -> null
                        else -> oldBackup ?: raw
                    }
                    assertEquals(case, expectedBackup, disk[backupKey])
                }
                // 独立的恢复夹具。应用重读本身不得改写原件或重放此前操作。
                if (raw != valid) seedRetries += seedFixture(file, valid)
                withStore(file) { store ->
                    val loading = checkNotNull(blocked.beginFavoritesRetry())
                    attempt(loading, store)
                    val read = readFavoritesSafely({ store.data.first()[favoritesKey] }, { fail(case) })
                    val recovered = loading.acceptFavoritesRead(loading.favoritesReadId, read)
                    assertTrue(case, recovered.favoritesReady)
                    assertEquals(case, initial, recovered.favorites)
                    assertEquals(case, 0, writes)
                    attempt(recovered, store)
                    assertEquals(case, 1, writes)
                }
                withStore(file) { store ->
                    val after = decodeFavorites(store.data.first()[favoritesKey])
                    assertEquals(case, FavoritesReadStatus.READY, after.status)
                    assertEquals(case, target, after.items)
                }
            }
            assertEquals(30, count)
            println("Favorites read matrix: $count cases, $seedRetries fixture rename retries")
        } finally {
            folders.delete()
        }
    }

    @Test
    fun genuineEmptyStoreAllowsFirstFavoriteAndPersistsAcrossReopen() = runBlocking {
        val folders = TemporaryFolder()
        folders.create()
        try {
            val first = BtItem(id = "first", source = "test", title = "首条")
            var seedRetries = 0
            listOf(null, "[]").forEachIndexed { index, seed ->
                val file = File(folders.root, "empty-$index.preferences_pb")
                if (seed != null) seedRetries += seedFixture(file, seed)
                withStore(file) { store ->
                    val loaded = readFavoritesSafely({ store.data.first()[favoritesKey] }, { fail("fresh store") })
                    val s = UiState(initialLoadDone = true).acceptFavoritesRead(0, loaded)
                    assertTrue(s.favoritesReady)
                    assertTrue(s.favorites.isEmpty())
                    store.edit { it[favoritesKey] = prefsJson.encodeToString(listOf(first) + s.favorites) }
                }
                withStore(file) { store ->
                    val snapshot = store.data.first()
                    assertEquals(listOf(first), decodeFavorites(snapshot[favoritesKey]).items)
                    assertNull(snapshot[backupKey])
                }
            }
            println("First favorite: 2 cases, $seedRetries fixture rename retries")
        } finally {
            folders.delete()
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
        for (status in FavoritesReadStatus.entries) {
            assertFalse("首读未完成禁止备份/导入", FavoritesTransferPolicy.canTransfer(false, status))
            assertEquals(status == FavoritesReadStatus.READY, FavoritesTransferPolicy.canTransfer(true, status))
        }
        assertTrue(FavoritesTransferPolicy.LOADING_MESSAGE.contains("收藏仍在加载"))
        assertTrue(FavoritesTransferPolicy.EXPORT_STALE_MESSAGE.contains("重新导出"))
    }

    @Test
    fun exportSnapshot_neverBuildsBeforeLoad_andRejectsBlank() {
        var built = 0
        assertNull(
            "首读未完成不能调用生成器（否则会生成空备份）",
            FavoritesTransferPolicy.exportSnapshot(false, FavoritesReadStatus.READY) {
                built++
                """{"version":1,"favorites":[]}"""
            },
        )
        assertEquals(0, built)

        val json = """{"version":1,"favorites":[{"id":"a"}]}"""
        assertEquals(json, FavoritesTransferPolicy.exportSnapshot(true, FavoritesReadStatus.READY) { built++; json })
        assertEquals(1, built)
        assertNull("空白快照视为无效", FavoritesTransferPolicy.exportSnapshot(true, FavoritesReadStatus.READY) { "   " })
        assertNull("生成器返回 null 视为无效", FavoritesTransferPolicy.exportSnapshot(true, FavoritesReadStatus.READY) { null })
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

        val guardIndex = body.indexOf("viewModel.requireFavoritesReady()")
        assertTrue("点击备份时必须先检查 initialLoadDone", guardIndex >= 0)
        assertTrue("未完成首读必须提示「收藏仍在加载」", extractFunction(viewModelSource(), "fun requireFavoritesReady()").contains("FavoritesTransferPolicy.LOADING_MESSAGE"))

        val buildIndex = body.indexOf("viewModel.exportFavoritesJson()")
        val pendingIndex = body.indexOf("pendingFavoritesExport = json")
        val launchIndex = body.indexOf("exportFavoritesLauncher.launch(")
        assertTrue("必须生成收藏 JSON 快照", buildIndex > guardIndex)
        assertTrue("快照必须在启动选择器前存入 pending", pendingIndex > buildIndex)
        assertTrue("必须先捕获快照再 launch CreateDocument", launchIndex > pendingIndex)
        assertTrue("快照生成仍由 exportSnapshot 门禁包裹", body.contains("FavoritesTransferPolicy.exportSnapshot(s.initialLoadDone, s.favoritesReadStatus)"))

        val afterLaunch = body.substring(launchIndex)
        assertFalse("选择器启动后不得再生成快照", afterLaunch.contains("exportFavoritesJson"))
        assertTrue("选择器启动失败/异常时必须清空 pending", Regex("pendingFavoritesExport = null").findAll(body).count() >= 2)
        assertTrue("建议文件名保持 bt-search-favorites-YYYYMMDD-HHmm.json", body.contains("bt-search-favorites-"))
    }

    /* ============================== MainActivity 导入 guard ============================== */

    @Test
    fun launchImportFavorites_blocksUntilInitialLoadDone() {
        val body = extractFunction(mainActivity(), "private fun launchImportFavorites()")
        val guardIndex = body.indexOf("viewModel.requireFavoritesReady()")
        val pickerIndex = body.indexOf("importFavoritesLauncher.launch(")
        assertTrue("点击导入时必须先检查 initialLoadDone", guardIndex >= 0)
        assertTrue("guard 必须在打开选择器之前", pickerIndex > guardIndex)
        assertTrue(extractFunction(viewModelSource(), "fun requireFavoritesReady()").contains("FavoritesTransferPolicy.LOADING_MESSAGE"))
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
        val end = activity.indexOf("private val originalFavoritesLauncher")
        assertTrue(start >= 0)
        assertTrue(end > start)
        val callback = activity.substring(start, end)

        val guardIndex = callback.indexOf("viewModel.requireFavoritesReady()")
        assertTrue("导入回调必须二次检查 initialLoadDone", guardIndex >= 0)
        val readIndex = callback.indexOf("openInputStream(uri)")
        val mergeIndex = callback.indexOf("viewModel.importFavoritesJson(json)")
        assertTrue("二次检查必须在读取文件之前", readIndex > guardIndex)
        assertTrue("二次检查必须在合并之前", mergeIndex > guardIndex)
        assertTrue(callback.contains("if (!viewModel.requireFavoritesReady()) return@registerForActivityResult"))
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
        val guardIndex = body.indexOf("if (!s.favoritesReady) return null")
        val encodeIndex = body.indexOf("json.encodeToString(backup)")
        assertTrue("导出快照函数入口必须有 initialLoadDone guard", guardIndex >= 0)
        assertTrue("guard 必须在生成 JSON 之前", encodeIndex > guardIndex)
        assertTrue("未就绪必须返回 null 而不是空备份", body.substring(0, encodeIndex).contains("return null"))
        assertTrue("就绪后仍生成 FavoritesBackup(version = 1) 快照", body.contains("FavoritesBackup("))
    }

    @Test
    fun viewModel_importFavoritesJson_guardsInitialLoadDone_beforeParsingAndMerging() {
        val body = extractFunction(viewModelSource(), "fun importFavoritesJson(raw: String)")
        val guardIndex = body.indexOf("if (!requireFavoritesReady()) return")
        val parseIndex = body.indexOf("json.decodeFromString")
        val updateIndex = body.indexOf("_state.update { it.copy(favorites = merged) }")
        val persistIndex = body.indexOf("persistFavorites(merged)")
        assertTrue("importFavoritesJson 入口必须 guard initialLoadDone", guardIndex >= 0)
        assertTrue("绝不能把未初始化空列表当可信合并基线：guard 必须在解析前", guardIndex < parseIndex)
        assertTrue("guard 必须在状态更新前", guardIndex < updateIndex)
        assertTrue("guard 必须在写盘前", guardIndex < persistIndex)
        val guardRegion = body.substring(0, parseIndex)
        assertTrue("未就绪提示必须为统一文案", extractFunction(viewModelSource(), "fun requireFavoritesReady()").contains("FavoritesTransferPolicy.LOADING_MESSAGE"))
        assertTrue("未就绪必须 return", guardRegion.contains("return"))
        // 既有合并/去重保持，拒绝不完整记录。
        assertTrue(body.contains("before.forEach { seen.add(it.canonicalKey()) }"))
        assertTrue(body.contains("imported.any { !it.hasFavoriteFields() }"))
        assertTrue(persistIndex > updateIndex)
    }

    /* ============================== FavoritesScreen 禁用 ============================== */

    @Test
    fun favoritesScreen_backupAndImportButtons_areBoundToInitialLoadDone() {
        val screen = favoritesScreen()
        assertTrue("FavoritesHeader 调用必须传入可信读取状态", screen.contains("transferEnabled = state.favoritesReady"))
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
