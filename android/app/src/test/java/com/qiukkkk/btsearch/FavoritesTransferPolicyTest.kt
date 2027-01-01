package com.qiukkkk.btsearch

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.qiukkkk.btsearch.data.BackupProblem
import com.qiukkkk.btsearch.data.FavoriteImportRows
import com.qiukkkk.btsearch.data.FavoriteFileStage
import com.qiukkkk.btsearch.data.FavoriteFileTransfers
import java.io.InputStream
import com.qiukkkk.btsearch.data.FavoriteTagChange
import com.qiukkkk.btsearch.data.FavoritesSnapshot
import com.qiukkkk.btsearch.vm.FavoriteTagWriter
import com.qiukkkk.btsearch.data.FavoritesTransferPolicy
import com.qiukkkk.btsearch.data.FavoritesReadStatus
import com.qiukkkk.btsearch.data.PrefsStore
import com.qiukkkk.btsearch.data.decodeFavorites
import com.qiukkkk.btsearch.data.readFavoritesSafely
import com.qiukkkk.btsearch.data.prefsJson
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.vm.UiState
import com.qiukkkk.btsearch.vm.FavoritesWriter
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.nio.file.FileSystemException
import java.security.MessageDigest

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

    @Test
    fun slowProviderCancellationClosesOffTheCallerAndNeverReturnsACommitCandidate() = runBlocking {
        val caller = Thread.currentThread()
        val entered = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Thread>()
        val unblock = java.util.concurrent.CountDownLatch(1)
        var submitted = false
        val stream = object : InputStream() {
            override fun read(): Int = error("buffered reads only")
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                entered.complete(Unit)
                unblock.await(3, java.util.concurrent.TimeUnit.SECONDS)
                return -1
            }
            override fun close() {
                closed.complete(Thread.currentThread())
                unblock.countDown()
            }
        }
        val job = launch(Dispatchers.IO) {
            stream.use { FavoritesTransferPolicy.readBackup(it) }
            submitted = true
        }
        entered.await()
        val started = System.nanoTime()
        job.cancel()
        val closer = kotlinx.coroutines.withTimeoutOrNull(200) { closed.await() }
        job.join()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("BT-05b slow read close after cancel ${elapsedMs}ms, submitted=$submitted")
        assertFalse(submitted)
        assertTrue("取消应主动关闭阻塞流，耗时 ${elapsedMs}ms", closer != null)
        assertFalse("不能在界面线程关闭阻塞的提供器", caller === closer)
    }

    @Test
    fun slowTransfersOfferVisibleCancellationAndExplicitRetry() {
        val root = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt").readText()
        assertTrue("慢读缺少取消入口", root.contains("取消导入"))
        assertTrue("读失败缺少显式重试", root.contains("重试读取"))
        assertTrue("写失败必须允许使用原快照另存", root.contains("重新选择位置"))
        assertTrue("写入开始后可以收起进度，失败时必须重新显示", root.contains("后台继续") && root.contains("if (writing && minimized) return"))
        assertTrue("等待导入提交前要复查取消", extractFunction(viewModelSource(), "fun importFavoritesJson(").contains("ensureActive()"))
        val failBranch = extractFunction(viewModelSource(), "fun importFavoritesJson(").substringAfter("catch (error: BackupProblem)")
        assertTrue("迟到的解析错误不应覆盖下一次操作", failBranch.indexOf("ensureActive()") in 0 until failBranch.indexOf("showMessage("))
    }

    @Test
    fun noHashFavoritesKeepDifferentSourcesAndNormalizeBothIdentityParts() = runBlocking {
        val first = BtItem("ＡＢＣ", "原文一", " Source ")
        val otherSource = first.copy(source = "different")
        val same = first.copy(id = " abc ", source = "Ｓｏｕｒｃｅ", title = "另一标题")
        val disk = SharedFavorites()
        val writer = disk.writer(launchFixture(disk), this)
        checkNotNull(writer.add(listOf(first, otherSource, same), importing = true)).join()
        assertEquals(listOf(first, otherSource), disk.rows())
        assertEquals(first.canonicalKey(), same.canonicalKey())
        assertFalse(first.canonicalKey() == otherSource.canonicalKey())
        assertFalse(first.copy(source = "a:b", id = "c").canonicalKey() == first.copy(source = "a", id = "b:c").canonicalKey())
    }

    @Test
    fun filePickerNeverUsesUnboundedReadOrAnUncheckedExport() {
        val activity = mainActivity()
        val callback = activity.substringAfter("private val importFavoritesLauncher").substringBefore("private val originalFavoritesLauncher")
        assertFalse("必须限制实际读取量", callback.contains("readText()"))
        assertTrue("导出必须有字节上限", viewModelSource().contains("FavoritesTransferPolicy.encodeBackup("))
    }

    @Test
    fun mixedBackupsMustBeParsedByRowAndPreviewedBeforeAnyWrite() {
        val body = extractFunction(viewModelSource(), "fun importFavoritesJson(")
        assertFalse("逐行迁移，不能整批反序列化", body.contains("decodeFromString<List<BtItem>>"))
        assertFalse("必须验证备份版本", body.contains("decodeFromString<FavoritesBackup>"))
        assertTrue("必须预览部分导入", viewModelSource().contains("confirmFavoritesImport("))
    }

    @Test
    fun noOptimisticFavoriteOrSilentFailureBeforeDataStoreAcknowledges() {
        val vm = viewModelSource()
        for (name in listOf("toggleFavorite", "addFavoritesBatch", "clearFavorites", "removeFavoritesBatch", "importFavoritesJson")) {
            val body = extractFunction(vm, "fun $name(")
            assertFalse("$name 在写盘前抢先替换内存收藏", body.contains("copy(favorites ="))
        }
        assertFalse("收藏写入错误不得吞掉", vm.contains("runCatching { store.saveFavorites("))
    }

    @Test
    fun failedFavoriteWritesKeepBatchAndClearConfirmationAvailable() {
        val search = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt").readText()
        val batch = extractFunction(search, "onBatchFavorite = ")
        assertFalse("写入完成前清空了批量选择", batch.contains("clearSelection()"))
        val favorites = favoritesScreen()
        val confirm = favorites.substringAfter("viewModel.clearFavorites(confirmed)").substringBefore("colors =")
        assertFalse("写入完成前关闭了清空确认", confirm.contains("clearSnapshot = null"))
    }

    @Test
    fun rejectedFavoriteWritesOfferVisibleRetryWithoutReopeningAnImportFile() {
        val root = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt").readText()
        assertTrue("缺少明确的收藏失败提示", root.contains("收藏未保存"))
        assertTrue("缺少手动重试", root.contains("retryFavoritesWrite"))
        assertTrue(root.contains("重试保存") && root.contains("放弃"))
        assertTrue(root.contains("viewModel::discardFavoritesWrite"))
    }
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
        for ((name, action) in mapOf(
            "toggleFavorite" to "toggle(item, displayed)",
            "clearFavorites" to "clear(confirmed)",
            "addFavoritesBatch" to "add(items, importing = false)",
            "removeFavoritesBatch" to "remove(keys)",
            "importFavoritesJson" to "offerImport(plan)",
        )) {
            val body = extractFunction(vm, "fun $name(")
            val guard = body.indexOf("if (!requireFavoritesReady()) return")
            assertTrue(name, guard >= 0)
            assertTrue(name, body.indexOf("favoritesWriter.$action") > guard)
            assertFalse(name, body.contains("copy(favorites ="))
        }
        val submit = extractFunction(vm, "private fun submit(")
        assertTrue(submit.contains("!current.canEditFavorites") && submit.contains("pending != null"))
        assertTrue(vm.contains("FavoritesWriter(_state, viewModelScope, store::saveFavorites)"))
        val pref = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/PrefsStore.kt").readText()
        val read = extractFunction(pref, "suspend fun readFavorites()")
        assertFalse(read.contains("safeData"))
        assertFalse(read.contains("saveFavorites("))
        assertTrue(read.contains("backupCorruptOnce(KEY_FAVORITES_BACKUP"))
        assertTrue(extractFunction(pref, "suspend fun backupCorruptOnce(").contains("if (store[backupKey] == null)"))
        val search = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SearchScreen.kt").readText()
        val batch = extractFunction(search, "onBatchFavorite = ")
        assertTrue(batch.contains("if (viewModel.requireFavoritesReady())"))
        assertTrue(batch.contains("addFavoritesBatch(chosen)"))
        assertFalse(batch.contains("clearSelection()"))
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

    /** 只检测临时夹具目标的 Windows 占用状态。探测成功后才发起一次真实写入，操作本身不重试。 */
    private suspend fun checkFixtureReady(file: File, phase: String) {
        if (File.separatorChar != '\\') return
        // 给 Windows 文件系统留出释放刚关闭的夹具句柄的时间，实际提交不重试。
        delay(60L)
        val path = file.toPath()
        // Android 的编译桩只有标准 OpenOption。Windows 本地 JVM 运行时再取 JDK 的独占打开选项。
        val exclusive = Class.forName("com.sun.nio.file.ExtendedOpenOption").enumConstants.orEmpty()
            .filterIsInstance<java.nio.file.OpenOption>()
            .filter { it.toString() in setOf("NOSHARE_READ", "NOSHARE_WRITE", "NOSHARE_DELETE") }
        check(exclusive.size == 3) { "Windows JVM 不支持完整的独占打开检查" }
        val options = (exclusive + java.nio.file.StandardOpenOption.READ).toSet()
        var retries = 0
        while (true) {
            try {
                java.nio.file.Files.newByteChannel(path, options).use { }
                return
            } catch (failure: FileSystemException) {
                val occupied = failure.reason.orEmpty().let {
                    it.contains("另一个程序正在使用") || it.contains("used by another process", ignoreCase = true)
                }
                if (!occupied || failure.file != file.absolutePath || failure.otherFile != null || retries >= 3) {
                    throw AssertionError("$phase ${file.name} 夹具独占打开失败", failure)
                }
                retries++
                println("Windows fixture ${file.name} $phase ready check $retries/3")
                delay(10L * retries)
            }
        }
    }

    /** 仅构造测试原件。Windows 上只重试同一文件的 .tmp 原子替换，操作和故障注入均不走这里。 */
    private suspend fun seedFixture(file: File, raw: String, oldBackup: String? = null): Int {
        var retries = 0
        while (true) {
            try {
                if (file.exists()) checkFixtureReady(file, "构造原件")
                withStore(file) { store ->
                    store.edit {
                        it[favoritesKey] = raw
                        if (oldBackup != null) it[backupKey] = oldBackup
                    }
                }
                return retries
            } catch (failure: AccessDeniedException) {
                val path = file.absolutePath
                if (File.separatorChar != '\\' || failure.file != "$path.tmp" || failure.otherFile != path || retries >= 5) {
                    throw AssertionError("${file.name} 夹具初始化原子改名失败，已重试 $retries 次", failure)
                }
                // withStore 的 finally 已 cancelAndJoin，只有关闭旧实例后才允许下一次初始化。
                retries++
                println("Windows fixture ${file.name} rename retry $retries/5")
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
                    checkFixtureReady(file, "$case 恢复提交")
                    writes++
                    try {
                        store.edit { it[favoritesKey] = prefsJson.encodeToString(target) }
                    } catch (failure: IOException) {
                        throw AssertionError("$case ${file.name} 恢复后第 $writes 次提交失败", failure)
                    }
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
                                        failure.otherFile != path || retries >= 5) throw failure
                                    retries++
                                    println("Windows backup fixture ${file.name} rename retry $retries/5")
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

    private enum class Refusal { FULL, QUOTA, PERMISSION }

    /** 只包住本测试创建的 DataStore。真实事务已生成新值、提交前抛出故障，不改系统权限。 */
    private class RejectingStore(
        private val delegate: DataStore<Preferences>,
        var refusal: Refusal?,
    ) : DataStore<Preferences> by delegate {
        var attempted = 0
        var committed = 0

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            var changed = false
            val result = delegate.updateData { before ->
                val next = transform(before)
                changed = next != before
                if (changed) {
                    attempted++
                    when (refusal) {
                        Refusal.FULL -> throw FileSystemException("temporary", null, "No space left on device")
                        Refusal.QUOTA -> throw IOException("Storage quota exceeded")
                        Refusal.PERMISSION -> throw AccessDeniedException("temporary")
                        null -> Unit
                    }
                }
                next
            }
            if (changed) committed++
            return result
        }
    }

    private val originalRows = List(10) { BtItem("id-$it", "临时样本 $it", "local") }
    private val originalText = " \n" + prefsJson.encodeToString(originalRows) + "\n "
    private val addedA = BtItem("new-a", "临时新增 A", "local")
    private val addedB = addedA.copy(id = "new-b", title = "临时新增 B")
    private val selection = setOf(addedA.canonicalKey(), addedB.canonicalKey())

    /** 两个窗口共享同一个事务介质。仍使用生产的 DataStore.edit、JSON 解码和收藏写入器。 */
    private inner class SharedFavorites : DataStore<Preferences> {
        private val mutex = Mutex()
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(data.value).also { data.value = it } }
        suspend fun seed(rows: List<BtItem>) = edit { it[favoritesKey] = prefsJson.encodeToString(rows) }
        fun rows() = decodeFavorites(data.value[favoritesKey]).items
        fun writer(state: MutableStateFlow<UiState>, scope: CoroutineScope) =
            FavoritesWriter(state, scope) { PrefsStore.commitFavorites(this, it) }
    }

    @Test
    fun twentySharedFavoriteViewsDeleteOnlyTheChosenRowEvenAfterAnInsertionAndADuplicateClick() = runBlocking {
        repeat(20) {
            val disk = SharedFavorites()
            val (a, b, c) = originalRows
            disk.seed(listOf(b, a))
            val left = launchFixture(disk)
            val right = launchFixture(disk)
            val duplicate = launchFixture(disk)
            checkNotNull(disk.writer(right, this).toggle(c)).join()
            checkNotNull(disk.writer(left, this).removeOriginal(b)).join()
            assertEquals(listOf(c, a), disk.rows())
            assertEquals(disk.rows(), left.value.favorites)
            checkNotNull(disk.writer(duplicate, this).removeOriginal(b)).join()
            assertEquals(listOf(c, a), disk.rows())
            assertEquals(disk.rows(), duplicate.value.favorites)
            assertTrue(duplicate.value.snackbarMessage.orEmpty().contains("刷新"))
        }
    }

    @Test
    fun twentyInterleavedImportsKeepLaterAddsAndNeverReviveDeletedRows() = runBlocking {
        repeat(20) {
            val disk = SharedFavorites()
            val (a, b, c, d) = originalRows
            disk.seed(listOf(b, a))
            val importing = launchFixture(disk)
            val other = disk.writer(launchFixture(disk), this)
            checkNotNull(other.toggle(c)).join()
            checkNotNull(other.removeOriginal(b)).join()
            checkNotNull(disk.writer(importing, this).add(listOf(b, d, a, d), importing = true)).join()
            assertEquals(listOf(c, a, d), disk.rows())
            assertEquals(disk.rows(), importing.value.favorites)
            assertTrue(importing.value.snackbarMessage.orEmpty().contains("已导入 1 条"))
        }
    }

    @Test
    fun twentyEqualSizeReplacementsRequireASecondClearConfirmation() = runBlocking {
        repeat(20) {
            val disk = SharedFavorites()
            val (a, b, c) = originalRows
            disk.seed(listOf(b, a))
            val old = launchFixture(disk)
            disk.seed(listOf(c, a))
            val writer = disk.writer(old, this)
            checkNotNull(writer.clear()).join()
            assertEquals(listOf(c, a), disk.rows())
            assertEquals(disk.rows(), old.value.favorites)
            assertTrue(old.value.snackbarMessage.orEmpty().contains("重新确认"))
            checkNotNull(writer.clear()).join()
            assertTrue(disk.rows().isEmpty())
        }
    }

    @Test
    fun tagsAreNeverPersistedAsStaleWholeListsAndClearUsesTheConfirmedSnapshot() {
        val vm = viewModelSource()
        assertFalse("标签不能直接覆盖旧列表", vm.contains("store.saveFavoriteTags(list)"))
        assertFalse("清空须使用打开确认时的原件", favoritesScreen().contains("viewModel.clearFavorites()"))
        val screen = favoritesScreen()
        assertTrue(screen.contains("clearSnapshot = state.favoritesSnapshot"))
        assertTrue(screen.contains("\${confirmed.items.size}"))
        assertTrue(screen.contains("viewModel.clearFavorites(confirmed)"))
    }

    @Test
    fun twentyPickerAndFileReadsNeverReviveAnythingVisibleAtEitherBoundary() = runBlocking {
        repeat(20) {
            val disk = SharedFavorites()
            val (a, b, c, d) = originalRows
            disk.seed(listOf(b))
            val left = launchFixture(disk)
            val right = launchFixture(disk)
            val importing = disk.writer(left, this)
            val other = disk.writer(right, this)
            val opened = left.value.favoritesSnapshot
            checkNotNull(other.removeOriginal(b)).join()
            checkNotNull(other.toggle(a)).join()
            importing.accept(right.value.favoritesSnapshot)
            val reading = left.value.favoritesSnapshot
            val readingStarted = CompletableDeferred<Unit>()
            val readDone = CompletableDeferred<List<BtItem>>()
            val file = launch {
                readingStarted.complete(Unit)
                val incoming = readDone.await()
                checkNotNull(importing.add(incoming, importing = true, opened = opened, reading = reading)).join()
            }
            readingStarted.await()
            checkNotNull(other.toggle(c)).join()
            checkNotNull(other.removeOriginal(a)).join()
            importing.accept(right.value.favoritesSnapshot)
            readDone.complete(listOf(a, b, c, d))
            file.join()
            assertEquals(listOf(c, d), disk.rows())
            assertEquals(disk.rows(), left.value.favorites)
            assertTrue(left.value.snackbarMessage.orEmpty().contains("已导入 1 条"))
        }
        println("BT-04b 20 picker open, read start and delayed file returns")
    }

    @Test
    fun twentyOutOfOrderCommitsAndClicksUseDisplayedIntentsAndMonotonicRevisions() = runBlocking {
        repeat(20) {
            val disk = SharedFavorites()
            val (a, b, c, d) = originalRows
            disk.seed(listOf(a))
            val left = launchFixture(disk)
            val right = launchFixture(disk)
            val committed = CompletableDeferred<FavoritesSnapshot>()
            val release = CompletableDeferred<Unit>()
            val first = FavoritesWriter(left, this) {
                val result = checkNotNull(PrefsStore.commitFavorites(disk, it))
                committed.complete(result.snapshot)
                release.await()
                result
            }
            val second = disk.writer(right, this)
            val initial = left.value.favoritesSnapshot
            val late = checkNotNull(first.toggle(b))
            val earlier = committed.await()
            checkNotNull(second.toggle(c)).join()
            assertEquals(listOf(c, b, a), disk.rows())
            first.accept(right.value.favoritesSnapshot)
            release.complete(Unit)
            late.join()
            second.accept(earlier)
            assertEquals(disk.rows(), left.value.favorites)
            assertEquals(disk.rows(), right.value.favorites)
            checkNotNull(first.toggle(b, initial)).join() // 之前的空星再次点到，不能取消另一窗口的收藏。
            assertEquals(listOf(c, b, a), disk.rows())
            val opened = left.value.favoritesSnapshot
            checkNotNull(second.toggle(a)).join()
            first.accept(right.value.favoritesSnapshot)
            checkNotNull(first.toggle(a, opened)).join() // 之前的实心星迟到，不能重新收藏。
            assertEquals(listOf(c, b), disk.rows())
            checkNotNull(first.add(listOf(d, a, b), importing = true, opened = opened)).join()
            assertEquals(listOf(c, b, d), disk.rows())
            assertEquals(disk.rows(), left.value.favorites)
        }
        println("BT-04b 20 out-of-order completions, late clicks and picker returns")
    }

    @Test
    fun twentyBatchesAndClearRejectStaleTargetsEvenIfTheListReturnsToItsPreviousContents() = runBlocking {
        repeat(20) {
            val disk = SharedFavorites()
            val (a, b, c, d) = originalRows
            disk.seed(listOf(b, a))
            val left = launchFixture(disk)
            val first = disk.writer(left, this)
            val right = launchFixture(disk)
            val second = disk.writer(right, this)
            val confirmed = left.value.favoritesSnapshot
            checkNotNull(second.toggle(c)).join()
            checkNotNull(second.toggle(c)).join()
            checkNotNull(first.clear(confirmed)).join()
            assertEquals(listOf(b, a), disk.rows())
            assertTrue(left.value.snackbarMessage.orEmpty().contains("重新确认"))
            checkNotNull(second.add(listOf(c, d), importing = false)).join()
            checkNotNull(second.removeOriginal(b)).join()
            checkNotNull(first.remove(setOf(a.canonicalKey(), b.canonicalKey()))).join()
            assertEquals(listOf(c, d), disk.rows())
            assertTrue(left.value.snackbarMessage.orEmpty().contains("已移除 1 条"))
            assertTrue(left.value.snackbarMessage.orEmpty().contains("刷新"))
            val old = left.value.favorites.first()
            val replacement = old.copy(title = "同资源新记录")
            disk.seed(listOf(replacement, d))
            checkNotNull(first.removeOriginal(old)).join()
            assertEquals(listOf(replacement, d), disk.rows())
        }
        println("BT-04b 20 re-created snapshots, partial batch deletes and same-key replacements")
    }

    @Test
    fun twentyTagSchedulesRetainIndependentWritesAndNeverRemoveAReplacement() = runTest {
        repeat(20) {
            val disk = SharedFavorites()
            val left = MutableStateFlow(UiState())
            val right = MutableStateFlow(UiState())
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val first = FavoriteTagWriter(left, this) { change ->
                started.complete(Unit)
                release.await()
                PrefsStore.commitFavoriteTag(disk, change)
            }
            val other = FavoriteTagWriter(right, this) { PrefsStore.commitFavoriteTag(disk, it) }
            val a = first.submit(FavoriteTagChange("甲", false))
            started.await()
            val b = first.submit(FavoriteTagChange("乙", false))
            other.submit(FavoriteTagChange("先", false)).join()
            release.complete(Unit)
            a.join()
            b.join()
            assertEquals(listOf("乙", "甲", "先"), left.value.favoriteTags)
            val remove = FavoriteTagChange("乙", true, left.value.favoriteTagsAddedAt.getValue("乙"))
            other.submit(FavoriteTagChange("丙", false)).join()
            first.submit(remove).join()
            assertEquals(listOf("丙", "甲", "先"), left.value.favoriteTags)
            other.submit(remove).join()
            assertEquals(left.value.favoriteTags, right.value.favoriteTags)
            assertTrue(right.value.snackbarMessage.orEmpty().contains("刷新"))
            other.submit(FavoriteTagChange("乙", false)).join()
            first.submit(remove).join()
            assertEquals(listOf("乙", "丙", "甲", "先"), left.value.favoriteTags)
            assertTrue(left.value.snackbarMessage.orEmpty().contains("刷新"))
            val older = PrefsStore.commitFavoriteTag(disk, FavoriteTagChange("ABC", false))
            val exact = FavoriteTagChange("ABC", true, older.snapshot.addedAt.getValue("ABC"))
            other.submit(FavoriteTagChange("abc", false)).join()
            assertEquals(older.snapshot.tags, right.value.favoriteTags)
            other.submit(exact).join()
            other.submit(FavoriteTagChange("abc", false)).join()
            first.submit(exact).join()
            first.accept(older.snapshot)
            assertEquals("abc", left.value.favoriteTags.first())
            assertEquals(right.value.favoriteTags, left.value.favoriteTags)
            val raw = disk.data.value[stringPreferencesKey("favorite_tags_json")]!!
            assertEquals(left.value.favoriteTags, prefsJson.decodeFromString<List<String>>(raw))
        }
        println("BT-04b 20 queues, interleaved tag edits, duplicate clicks and exact/case replacements")
    }

    @Test
    fun corruptedExternalReplacementBlocksAllMutationsWithoutRewritingEitherBackup() = runBlocking {
        val tags = stringPreferencesKey("favorite_tags_json")
        val tagsBackup = stringPreferencesKey("favorite_tags_json_corrupt_backup")
        for (raw in listOf(mixedRows, "[", " ", "[null]")) {
            val disk = SharedFavorites()
            disk.seed(originalRows)
            val current = launchFixture(disk)
            val writer = disk.writer(current, this)
            disk.edit {
                it[favoritesKey] = raw
                it[backupKey] = "older"
                it[tags] = raw
                it[tagsBackup] = "older tags"
            }
            val before = disk.data.value
            checkNotNull(writer.toggle(addedA)).join()
            assertEquals(FavoritesReadStatus.CHANGED, current.value.favoritesReadStatus)
            assertNull(writer.clear())
            assertEquals(originalRows, current.value.favorites)
            val tagWriter = FavoriteTagWriter(current, this) { PrefsStore.commitFavoriteTag(disk, it) }
            tagWriter.submit(FavoriteTagChange("甲", false)).join()
            assertTrue(current.value.snackbarMessage.orEmpty().contains("未保存"))
            assertEquals(before, disk.data.value)
        }
    }

    @Test
    fun addedHybridConflictDuringImportNeverMergesAndDoesNotReplaceTheOriginal() = runBlocking {
        val a = "a".repeat(40)
        fun mixed(id: String, v2: Char) = BtItem(id, id, "local", infoHash = a,
            magnet = "magnet:?xt=urn:btih:$a&xt=urn:btmh:1220${v2.toString().repeat(64)}")
        val disk = SharedFavorites()
        val first = launchFixture(disk)
        val foreign = mixed("other", 'c')
        disk.seed(listOf(foreign))
        val writer = disk.writer(first, this)
        checkNotNull(writer.add(listOf(mixed("mine", 'b'), addedA), importing = true)).join()
        assertEquals(listOf(foreign), disk.rows())
        checkNotNull(writer.finishImport(checkNotNull(first.value.favoritesImportPreview), true)).join()
        assertEquals(listOf(foreign, addedA), disk.rows())
        assertTrue(first.value.snackbarMessage.orEmpty().contains("跳过 1 条资源标识冲突"))
    }

    /** 可选。仅使用显式指定的合成交换目录，不依赖生产设备或网络。 */
    @Test
    fun optionalThreeWayBackupExchangeUsesProductionStreamsWriterAndExport() = runBlocking {
        val folder = System.getenv("BT132_EXCHANGE")?.takeIf { it.isNotBlank() }?.let(::File)
        if (folder == null) {
            println("BT-05a exchange directory unset, optional fixtures skipped")
            return@runBlocking
        }
        check(folder.isDirectory)
        suspend fun read(file: File): FavoriteImportRows {
            val text = file.inputStream().use { FavoritesTransferPolicy.readBackup(it) }
            return FavoritesTransferPolicy.decodeBackup(text)
        }
        suspend fun importOnce(disk: SharedFavorites, decoded: FavoriteImportRows): Int {
            val state = launchFixture(disk)
            val plan = FavoritesTransferPolicy.plan(decoded, state.value.favoritesSnapshot)
            val before = disk.rows().size
            check(!plan.preview.needsConfirmation) { plan.preview.summary() }
            disk.writer(state, this).offerImport(plan)?.join()
            assertNull(state.value.favoritesWriteError)
            assertNull(state.value.favoritesImportPreview)
            return disk.rows().size - before
        }
        val seed = File(folder, "seed.json")
        val source = SharedFavorites()
        assertEquals(500, importOnce(source, read(seed)))
        val generated = File(folder, "a.json")
        // 同一批次重验保留首次导出时间，避免另两端验收时文件哈希变化。仍重新运行生产编码器。
        val previous = generated.takeIf { it.isFile }?.inputStream()?.use { FavoritesTransferPolicy.readBackup(it) }
        val encoded = if (previous == null) FavoritesTransferPolicy.encodeBackup(source.rows()) else {
            val stamp = prefsJson.decodeFromString<com.qiukkkk.btsearch.model.FavoritesBackup>(previous).exportedAt
            FavoritesTransferPolicy.encodeBackup(source.rows(), stamp)
        }
        if (previous != encoded) generated.writeText(encoded, Charsets.UTF_8)
        assertTrue(generated.length() > 2 * 1024 * 1024)
        val keys = source.rows().map { it.canonicalKey() }.toSet()
        assertEquals(500, keys.size)
        println("BT-05a seed to Android 500 rows, exportBytes=${generated.length()}")
        val parts = listOf("part1.json", "part2.json").map { File(folder, it) }
        if (parts.all { it.isFile }) {
            val split = SharedFavorites()
            parts.forEach { assertEquals(250, importOnce(split, read(it))) }
            assertEquals(keys, split.rows().map { it.canonicalKey() }.toSet())
            assertEquals(0, importOnce(split, read(generated)))
            println("BT-05a split Android 250 + 250, repeat 0")
        }
        val fixtures = mutableMapOf("a" to 500, "w" to 500, "p" to 500, "old-a" to 17, "old-p" to 499, "old-w" to 496)
        if (File(folder, "prior-a.json").isFile) {
            fixtures.putAll(mapOf("prior-a" to 500, "prior-p" to 500, "prior-w" to 500))
        }
        for ((name, expected) in fixtures) {
            val file = File(folder, "$name.json")
            if (!file.isFile) {
                check(!name.startsWith("prior-")) { "Missing previous-version fixture $name" }
                println("BT-05a $name to Android skipped, input absent")
                continue
            }
            val disk = SharedFavorites()
            val once = importOnce(disk, read(file))
            val twice = importOnce(disk, read(file))
            val result = disk.rows()
            File(folder, "a-from-$name.json").writeText(prefsJson.encodeToString(result), Charsets.UTF_8)
            val actual = result.map { it.canonicalKey() }.toSet()
            println("BT-05a $name to Android first=$once repeat=$twice unique=${actual.size} bytes=${file.length()}")
            assertEquals(name, expected, once)
            assertEquals(name, expected, actual.size)
            assertEquals(name, 0, twice)
            if (!name.startsWith("old-")) assertEquals(name, keys, actual)
        }
    }

    private inline fun invalidBackup(block: () -> Unit): String {
        try {
            block()
            fail("invalid input was accepted")
        } catch (failure: BackupProblem) {
            return failure.notice
        }
        error("unreachable")
    }

    @Test
    fun oldAndCurrentEnvelopesMigrateIndependentlyWithoutChangingDisplayText() {
        val hash = "b".repeat(40)
        val body = """[
            {"title":" 仅标题 "},
            {"id":4201,"title":"仅编号","source":"源","size":"1.5 GB","seeders":"42"},
            {"href":"https://example.invalid/item","title":"旧链接","size":"缺失"},
            {"title":"旧标识","info_hash":"$hash"},
            {"title":"另一个","id":"4201","source":"其它","provider":null,"providers":["一","二"]}
        ]"""
        val variants = listOf(body, """{"favorites":$body}""", """{"version":1,"favorites":$body}""", "\uFEFF$body")
        for (text in variants) {
            val decoded = FavoritesTransferPolicy.decodeBackup(text)
            assertEquals(0, decoded.invalid)
            val plan = FavoritesTransferPolicy.plan(decoded, FavoritesSnapshot(emptyList(), 0))
            val rows = plan.items
            assertEquals(5, rows.size)
            assertEquals(" 仅标题 ", rows[0].title)
            assertEquals(rows[0].title, rows[0].id)
            assertEquals("legacy", rows[0].source)
            assertEquals("4201", rows[1].id)
            assertEquals(1_610_612_736L, rows[1].size)
            assertEquals(42, rows[1].seeders)
            assertEquals(rows[2].href, rows[2].id)
            assertNull(rows[2].size)
            assertEquals("h:$hash", rows[3].canonicalKey())
            assertEquals(listOf("一", "二"), rows[4].providers)
            assertFalse(plan.preview.needsConfirmation)
        }
        for (version in listOf("0", "2", "1.1", "true", "null", "[]", "{}", "\"1\"")) {
            val warning = invalidBackup { FavoritesTransferPolicy.decodeBackup("""{"version":$version,"favorites":$body}""") }
            assertTrue(warning.contains("版本"))
        }
        for (malformed in listOf("", "  ", "[", "{}", "null", """{"favorites":null}""", """{"favorites":{}}""")) {
            invalidBackup { FavoritesTransferPolicy.decodeBackup(malformed) }
        }
    }

    @Test
    fun untrustedFieldsAndLinksAreCountedWithoutDemotingToTitleOnly() {
        val hash = "a".repeat(40)
        val other = "d".repeat(40)
        val invalid = listOf(
            "null", "[]", "0", "{}", """{"title":3}""", """{"title":" "}""", """{"title":"x","id":true}""",
            """{"title":"x","source":1}""", """{"title":"x","size":{}}""", """{"title":"x","providers":[0]}""",
            """{"title":"x","sources":{}}""", """{"title":"x","magnet":"magnet:?xt=urn:btih:bad"}""",
            """{"title":"x","href":"javascript:invalid"}""", """{"title":"x","torrent":"data:text/plain,not-a-link"}""",
            """{"title":"x","magnet":"javascript:invalid","infoHash":"$hash"}""", """{"title":"x","hash":[]}""",
        )
        val valid = listOf(
            """{"title":"good","infoHash":"$hash","magnet":"magnet:?xt=urn:btih:bad"}""",
            """{"title":"good-again","hash":"$hash"}""",
            """{"title":"conflict","hash":"$hash","infohash":"$other"}""",
            """{"title":"conflict2","infoHash":"$hash","magnet":"magnet:?xt=urn:btih:$other"}""",
        )
        val decoded = FavoritesTransferPolicy.decodeBackup((invalid + valid).joinToString(",", "[", "]"))
        val plan = FavoritesTransferPolicy.plan(decoded, FavoritesSnapshot(emptyList(), 0))
        assertEquals(invalid.size, plan.preview.invalid)
        assertEquals(2, plan.preview.conflicts)
        assertEquals(1, plan.preview.duplicates)
        assertEquals(1, plan.preview.count)
        assertTrue(plan.preview.needsConfirmation)
        assertTrue(plan.items.single().magnet.orEmpty().contains(hash))
        assertFalse(plan.items.single().magnet.orEmpty().contains("bad"))
    }

    /** 不报告文件长度，且即使文档有后续数据，也必须在第 16 MiB + 1 字节停止。 */
    private class UnknownLength(val total: Int) : InputStream() {
        private val prefix = """[{"title":"日文与 emoji 🐳"}]""".toByteArray()
        var consumed = 0
        override fun read(): Int = error("expected chunked reads")
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (consumed == total) return -1
            val count = minOf(length, total - consumed)
            bytes.fill(32, offset, offset + count)
            if (consumed < prefix.size) prefix.copyInto(bytes, offset, consumed, minOf(consumed + count, prefix.size))
            consumed += count
            return count
        }
    }

    @Test
    fun boundedUnknownLengthReadsCountUtf8BytesAndNeverSwallowCancellationOrPermissionErrors() = runBlocking {
        val limit = FavoritesTransferPolicy.MAX_BYTES
        assertEquals(16 * 1024 * 1024, limit)
        for (size in listOf(limit - 1, limit)) {
            val input = UnknownLength(size)
            val text = FavoritesTransferPolicy.readBackup(input)
            assertEquals(size, input.consumed)
            assertEquals("日文与 emoji 🐳", FavoritesTransferPolicy.decodeBackup(text).items.single().title)
        }
        for (size in listOf(limit + 1, limit * 3)) {
            val input = UnknownLength(size)
            assertTrue(invalidBackup { FavoritesTransferPolicy.readBackup(input) }.contains("16 MiB"))
            assertEquals(limit + 1, input.consumed)
        }
        invalidBackup { FavoritesTransferPolicy.readBackup(byteArrayOf(0xc3.toByte(), 0x28).inputStream()) }
        for (problem in listOf(SecurityException(), IOException(), CancellationException())) {
            val stream = object : InputStream() { override fun read(): Int = throw problem }
            try {
                FavoritesTransferPolicy.readBackup(stream)
                fail("provider exception was swallowed")
            } catch (failure: Exception) {
                assertSame(problem, failure)
            }
        }
        println("BT-05a bounded UTF-8 reads at max-1, max, max+1 and 3*max, unknown length and cancellation")
    }

    @Test
    fun outputStopsAtUtf8BoundaryAndPreservesOnlyVersionOneBackupFields() {
        val base = BtItem("fixed", "🐳", "legacy")
        fun exported(item: BtItem) = FavoritesTransferPolicy.encodeBackup(listOf(item), "fixed")
        val bytes = exported(base).toByteArray().size
        val limit = FavoritesTransferPolicy.MAX_BYTES
        for (size in listOf(limit - 1, limit, limit + 1)) {
            val padding = size - bytes
            val row = base.copy(title = base.title + "汉".repeat(padding / 3) + "x".repeat(padding % 3))
            if (size <= limit) {
                val encoded = exported(row)
                assertEquals(size, encoded.toByteArray().size)
                assertTrue(encoded.contains("\"version\"") && encoded.contains("\"favorites\""))
                assertFalse(encoded.startsWith("\uFEFF"))
            } else {
                assertTrue(invalidBackup { exported(row) }.contains("16 MiB"))
            }
        }
        println("BT-05a Android UTF-8 export at max-1, max, max+1")
    }

    @Test
    fun mixedOrOverCapacityImportsRequireTheExactPreviewAndKeepOriginalWhenCancelledOrStale() = runBlocking {
        val disk = SharedFavorites()
        val original = List(499) { BtItem("original-$it", "合成 $it", "local") }
        disk.seed(original)
        val state = launchFixture(disk)
        val writer = disk.writer(state, this)
        fun plan() = FavoritesTransferPolicy.plan(
            FavoritesTransferPolicy.decodeBackup("""[{"title":"甲"},{"title":"甲"},null,{"title":"乙"}]"""),
            state.value.favoritesSnapshot,
        )
        val raw = disk.data.value
        assertNull(writer.offerImport(plan()))
        val preview = checkNotNull(state.value.favoritesImportPreview)
        assertEquals(1, preview.count)
        assertEquals(1, preview.invalid)
        assertEquals(1, preview.duplicates)
        assertEquals(1, preview.overflow)
        assertEquals(raw, disk.data.value)
        assertNull(writer.finishImport(preview, false))
        assertEquals(raw, disk.data.value)
        assertNull(writer.offerImport(plan()))
        assertNull(writer.finishImport(preview, true))
        assertEquals(raw, disk.data.value)
        val fresh = checkNotNull(state.value.favoritesImportPreview)
        val replacement = listOf(addedA) + original.drop(1)
        disk.seed(replacement)
        checkNotNull(writer.finishImport(fresh, true)).join()
        assertEquals(replacement, disk.rows())
        assertNull(state.value.favoritesImportPreview)
        assertNull(writer.offerImport(plan()))
        val finalPreview = checkNotNull(state.value.favoritesImportPreview)
        checkNotNull(writer.finishImport(finalPreview, true)).join()
        assertNull(writer.finishImport(finalPreview, true))
        assertEquals(replacement, disk.rows().dropLast(1))
        assertEquals("甲", disk.rows().last().title)
        assertEquals(500, disk.rows().size)
        assertNull(writer.offerImport(plan()))
        assertNull(state.value.favoritesImportPreview)
        assertEquals(500, disk.rows().size)
        assertTrue(state.value.snackbarMessage.orEmpty().contains("超出容量"))
    }

    @Test
    fun transactionRechecksRoomAndPreservesAnOversizedLegacyCollection() = runBlocking {
        val disk = SharedFavorites()
        val original = List(499) { BtItem("row-$it", "样本 $it", "local") }
        val state = launchFixture(disk)
        val writer = disk.writer(state, this)
        disk.seed(original)
        checkNotNull(writer.add(listOf(addedA, addedB), importing = true)).join()
        assertEquals(original, disk.rows())
        val review = checkNotNull(state.value.favoritesImportPreview)
        assertEquals(1, review.count)
        assertEquals(1, review.overflow)
        checkNotNull(writer.finishImport(review, true)).join()
        assertEquals(original + addedA, disk.rows())
        val legacy = original + listOf(addedA, addedB)
        disk.seed(legacy)
        val backup = FavoritesTransferPolicy.encodeBackup(disk.rows())
        assertEquals(501, FavoritesTransferPolicy.decodeBackup(backup).items.size)
        val reopened = launchFixture(disk)
        assertNull(disk.writer(reopened, this).add(listOf(originalRows.first()), importing = true))
        assertEquals(legacy, disk.rows())
    }

    @Test
    fun twoSmallBatchesProduceAnAndroidBackupLargerThanTwoMiBWithAllKeysRecoverable() = runBlocking {
        val rows = List(500) {
            BtItem(id = "ID-$it", source = "test", title = "收藏 $it", href = "https://example.invalid/$it/" + "x".repeat(4224))
        }
        suspend fun apply(disk: SharedFavorites, text: String) {
            val state = launchFixture(disk)
            val raw = text.byteInputStream().use { FavoritesTransferPolicy.readBackup(it) }
            val decoded = FavoritesTransferPolicy.decodeBackup(raw)
            val plan = FavoritesTransferPolicy.plan(decoded, state.value.favoritesSnapshot)
            assertFalse(plan.preview.needsConfirmation)
            disk.writer(state, this).offerImport(plan)?.join()
        }
        val saved = SharedFavorites()
        rows.chunked(250).forEach { apply(saved, prefsJson.encodeToString(it)) }
        assertEquals(rows, saved.rows())
        val exported = FavoritesTransferPolicy.encodeBackup(saved.rows())
        assertTrue(exported.toByteArray().size > 2 * 1024 * 1024)
        val restored = SharedFavorites()
        apply(restored, exported)
        assertEquals(rows, restored.rows())
        val exact = restored.data.value
        apply(restored, exported)
        assertEquals(exact, restored.data.value)
        println("BT-05a Android two batches 250 + 250, round-trip 500 unique, repeat 0")
    }

    @Test
    fun providerIgnoringCloseForThreeSecondsCannotBlockCancellationOrOverwriteTheNextImport() = runBlocking {
        val messages = mutableListOf<String>()
        val transfer = FavoriteFileTransfers(this) { messages.add(it) }
        val disk = SharedFavorites()
        disk.seed(originalRows)
        val state = launchFixture(disk)
        val writer = disk.writer(state, this)
        val initial = state.value.favoritesSnapshot
        val main = Thread.currentThread()
        val entered = CompletableDeferred<Unit>()
        val ignoredClose = CompletableDeferred<Thread>()
        val bytes = """[{"title":"不能写入的旧回调"}]""".toByteArray()
        var deliveries = 0
        val stream = object : InputStream() {
            override fun read(): Int = error("buffered reads only")
            override fun read(dest: ByteArray, offset: Int, length: Int): Int {
                assertFalse(Thread.currentThread() === main)
                entered.complete(Unit)
                // 模拟确实不会响应关闭信号的文档提供器。超时后返回有内容的旧文件。
                java.util.concurrent.CountDownLatch(1).await(3, java.util.concurrent.TimeUnit.SECONDS)
                bytes.copyInto(dest, offset)
                return bytes.size
            }
            override fun close() {
                ignoredClose.complete(Thread.currentThread())
            }
        }
        suspend fun deliver(json: String) {
            deliveries++
            val plan = FavoritesTransferPolicy.plan(FavoritesTransferPolicy.decodeBackup(json), initial)
            writer.offerImport(plan)?.join()
        }
        val old = checkNotNull(transfer.importFile("读取失败", {
            stream.use { FavoritesTransferPolicy.readBackup(it) }
        }, ::deliver))
        entered.await()
        val token = checkNotNull(transfer.state.value)
        val start = System.nanoTime()
        transfer.cancel(token)
        val feedback = (System.nanoTime() - start) / 1_000_000
        assertTrue("主线程反馈超时 ${feedback}ms", feedback < 200)
        assertNull(transfer.state.value)
        assertTrue(messages.single().contains("已取消导入"))
        assertFalse(ignoredClose.await() === main)
        assertEquals(0, deliveries)
        assertEquals(originalRows, disk.rows())
        val recent = checkNotNull(transfer.importFile("另一个文件", {
            """[{"title":"当前导入"}]"""
        }, ::deliver))
        transfer.cancel(token) // 迟到的上一轮点击不得取消新的导入。
        recent.join()
        assertEquals(1, deliveries)
        assertEquals("当前导入", disk.rows().last().title)
        val afterNewImport = disk.data.value
        old.join()
        assertEquals(afterNewImport, disk.data.value)
        assertEquals(1, deliveries)
        assertEquals(1, messages.size)
        assertNull(transfer.state.value)
        println("BT-05b 3000ms provider ignored close, UI feedback ${feedback}ms, stale commits=0, next commits=1")
    }

    @Test
    fun cancellationDuringMergeAndDuringOpeningCannotPublishALateResultOrError() = runBlocking {
        repeat(20) {
            val messages = mutableListOf<String>()
            val transfer = FavoriteFileTransfers(this) { messages.add(it) }
            for (opening in listOf(true, false)) {
                val entered = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                var published = false
                val job = checkNotNull(transfer.importFile("错误不能迟到", {
                    if (opening) {
                        entered.complete(Unit)
                        withContext(NonCancellable) { release.await() }
                        throw IOException("late")
                    }
                    "[]"
                }) {
                    entered.complete(Unit)
                    withContext(Dispatchers.Default + NonCancellable) { release.await() }
                    currentCoroutineContext().ensureActive()
                    published = true
                })
                entered.await()
                val active = checkNotNull(transfer.state.value)
                assertEquals(if (opening) FavoriteFileStage.READ else FavoriteFileStage.VERIFY, active.stage)
                transfer.cancel(active)
                assertNull(transfer.state.value)
                release.complete(Unit)
                job.join()
                assertFalse(published)
                assertNull(transfer.state.value)
            }
            assertEquals(2, messages.size)
            assertTrue(messages.all { it.contains("已取消导入") })
        }
        println("BT-05b 20 open and merge cancellation schedules, no stale result or error")
    }

    @Test
    fun readFailuresRequireExplicitRetryAndRetainPickerAndReadSnapshots() = runBlocking {
        val main = Thread.currentThread()
        for (failure in listOf(SecurityException("revoked"), IOException("not readable"))) {
            val messages = mutableListOf<String>()
            val transfer = FavoriteFileTransfers(this) { messages.add(it) }
            val disk = SharedFavorites()
            val (a, b, c) = originalRows
            val opened = FavoritesSnapshot(listOf(a), 1L)
            val reading = FavoritesSnapshot(listOf(b), 2L)
            val state = launchFixture(disk)
            val writer = disk.writer(state, this)
            val payload = prefsJson.encodeToString(listOf(a, b, c))
            var attempts = 0
            var commits = 0
            checkNotNull(transfer.importFile("读取失败", {
                assertFalse(Thread.currentThread() === main)
                if (++attempts == 1) throw failure
                payload.byteInputStream().use { FavoritesTransferPolicy.readBackup(it) }
            }) { json ->
                val plan = withContext(Dispatchers.Default) {
                    assertFalse(Thread.currentThread() === main)
                    FavoritesTransferPolicy.plan(FavoritesTransferPolicy.decodeBackup(json), state.value.favoritesSnapshot, opened, reading)
                }
                assertSame(main, Thread.currentThread())
                checkNotNull(writer.offerImport(plan)).join()
                commits++
            }).join()
            val error = checkNotNull(transfer.state.value)
            assertEquals("读取失败", error.error)
            assertEquals(1, attempts)
            assertTrue(disk.rows().isEmpty())
            transfer.finishFailure(error, retryNow = true)
            transfer.finishFailure(error, retryNow = true)
            transfer.state.first { it == null }
            assertEquals(2, attempts)
            assertEquals(1, commits)
            assertEquals(listOf(c), disk.rows())
            assertTrue(messages.isEmpty())
        }
        println("BT-05b IOException and permission retry, same snapshots, 1 commit each")
    }

    @Test
    fun exportFailuresChooseANewDestinationWithTheSameSnapshotAndCannotCancelAfterWritingStarts() = runBlocking {
        val main = Thread.currentThread()
        val messages = mutableListOf<String>()
        val transfer = FavoriteFileTransfers(this) { messages.add(it) }
        val selections = mutableListOf<String>()
        var rows = originalRows
        var encoded = 0
        checkNotNull(transfer.prepareExport({
            assertFalse(Thread.currentThread() === main)
            encoded++
            FavoritesTransferPolicy.encodeBackup(rows)
        }) { selections += it }).join()
        val snapshot = selections.single()
        rows = listOf(addedA)
        val active = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        val write = checkNotNull(transfer.writeExport("写入失败", "未完成不能报成功", { selections += snapshot }) {
            assertFalse(Thread.currentThread() === main)
            active.complete(Unit)
            release.await()
            throw IOException("lost permission")
        })
        active.await()
        val writing = checkNotNull(transfer.state.value)
        assertFalse(writing.canCancel)
        transfer.cancel(writing)
        assertSame(writing, transfer.state.value)
        release.countDown()
        write.join()
        val error = checkNotNull(transfer.state.value)
        assertEquals("写入失败", error.error)
        assertTrue(messages.isEmpty())
        transfer.finishFailure(error, retryNow = true)
        transfer.finishFailure(error, retryNow = true)
        assertEquals(1, encoded)
        assertEquals(2, selections.size)
        assertSame(snapshot, selections.last())
        val saved = java.io.ByteArrayOutputStream()
        checkNotNull(transfer.writeExport("再次失败", "保存完成", { fail("unexpected retry") }) {
            assertFalse(Thread.currentThread() === main)
            saved.write(selections.last().toByteArray(Charsets.UTF_8))
        }).join()
        assertEquals(originalRows, FavoritesTransferPolicy.decodeBackup(saved.toString("UTF-8")).items)
        assertEquals(listOf("保存完成"), messages)
        assertNull(transfer.state.value)
        println("BT-05b original export snapshot reused exactly once after destination failure")
    }

    @Test
    fun lateEncodingCannotOpenPickerAndInvalidOrOversizedFilesNeverEnterTheWriter() = runBlocking {
        val messages = mutableListOf<String>()
        val transfer = FavoriteFileTransfers(this) { messages.add(it) }
        val active = CompletableDeferred<Unit>()
        val release = java.util.concurrent.CountDownLatch(1)
        var launched = 0
        val encode = checkNotNull(transfer.prepareExport({
            active.complete(Unit)
            release.await()
            "[]"
        }) { launched++ })
        active.await()
        transfer.cancel(checkNotNull(transfer.state.value))
        release.countDown()
        encode.join()
        assertEquals(0, launched)
        var delivered = false
        val input = UnknownLength(FavoritesTransferPolicy.MAX_BYTES * 2)
        checkNotNull(transfer.importFile("超长", { FavoritesTransferPolicy.readBackup(input) }) { delivered = true }).join()
        assertFalse(delivered)
        assertEquals(FavoritesTransferPolicy.MAX_BYTES + 1, input.consumed)
        assertTrue(messages.last().contains("16 MiB"))
        assertNull(transfer.state.value)
        checkNotNull(transfer.importFile("失效", { throw SecurityException() }) { delivered = true }).join()
        val problem = checkNotNull(transfer.state.value)
        transfer.finishFailure(problem, retryNow = false)
        transfer.finishFailure(problem, retryNow = true)
        assertNull(transfer.state.value)
        assertFalse(delivered)
    }

    @Test
    fun twoProcessWideReadsBoundTwentyCancellationsUntilTheRealProviderExitsAndBothSlotsRecover() = runBlocking {
        val active = java.util.concurrent.atomic.AtomicInteger()
        val peak = java.util.concurrent.atomic.AtomicInteger()
        val starts = java.util.concurrent.atomic.AtomicInteger()
        val deliveries = java.util.concurrent.atomic.AtomicInteger()
        val release = java.util.concurrent.CountDownLatch(1)
        val entered = List(2) { CompletableDeferred<Unit>() }
        val closed = CompletableDeferred<Unit>()
        fun blocked(index: Int) {
            starts.incrementAndGet()
            val live = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, live) }
            entered[index].complete(Unit)
            try {
                check(release.await(15, java.util.concurrent.TimeUnit.SECONDS)) { "provider watchdog" }
            } finally {
                active.decrementAndGet()
            }
        }
        val windows = List(3) { FavoriteFileTransfers(this) {} }
        val old = mutableListOf<kotlinx.coroutines.Job>()
        try {
            for (index in 0..1) {
                val window = windows[index]
                old += checkNotNull(window.importFile("provider", {
                    if (index == 0) {
                        blocked(0) // 尚未拿到文件流，模拟 openInputStream 不响应取消。
                        "[]"
                    } else {
                        val stream = object : InputStream() {
                            override fun read(): Int {
                                blocked(1)
                                return -1
                            }
                            override fun close() { closed.complete(Unit) } // 不唤醒 read。
                        }
                        stream.use { FavoritesTransferPolicy.readBackup(it) }
                    }
                }) { deliveries.incrementAndGet() })
                kotlinx.coroutines.withTimeout(5_000) { entered[index].await() }
                window.cancel(checkNotNull(window.state.value))
                assertNull(window.state.value)
            }
            kotlinx.coroutines.withTimeout(5_000) { closed.await() }
            repeat(20) { index ->
                val window = windows[index % windows.size]
                val waiting = checkNotNull(window.importFile("waiting", {
                    starts.incrementAndGet()
                    "[]"
                }) { deliveries.incrementAndGet() })
                val status = checkNotNull(kotlinx.coroutines.withTimeout(5_000) {
                    window.state.first { it?.stage == FavoriteFileStage.WAIT }
                })
                assertTrue(status.canCancel)
                window.cancel(status)
                waiting.join()
                assertNull(window.state.value)
                assertEquals(2, starts.get())
                assertEquals(2, active.get())
                assertEquals(0, deliveries.get())
            }
        } finally {
            release.countDown()
        }
        old.forEach { it.join() }
        assertEquals(2, peak.get())
        assertEquals(0, active.get())
        assertEquals(0, deliveries.get())
        val recovered = List(2) { CompletableDeferred<Unit>() }
        val finish = CompletableDeferred<Unit>()
        val fresh = windows.take(2).mapIndexed { index, window ->
            checkNotNull(window.importFile("restored", {
                starts.incrementAndGet()
                recovered[index].complete(Unit)
                finish.await()
                "[]"
            }) { deliveries.incrementAndGet() })
        }
        try {
            kotlinx.coroutines.withTimeout(5_000) { recovered.forEach { it.await() } }
        } finally {
            finish.complete(Unit)
        }
        fresh.forEach { it.join() }
        assertEquals(4, starts.get())
        assertEquals(2, deliveries.get())
        assertTrue(windows.all { it.state.value == null })
        println("BT-05b 2 blocked open/read across 3 windows, 20 cancelled waits, peak=2, stale=0, recovered=2")
    }

    private suspend fun launchFixture(data: DataStore<Preferences>): MutableStateFlow<UiState> {
        val initial = UiState(initialLoadDone = true, activeQuery = "本地测试", selectedKeys = selection)
        val read = readFavoritesSafely({ data.data.first()[favoritesKey] }, { fail("fixture unexpectedly damaged") })
        return MutableStateFlow(initial.acceptFavoritesRead(0, read))
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun threeRefusalsPreserveBytesAndSelectionThroughTwentyTogglesAndRestart() = runBlocking {
        val temp = TemporaryFolder()
        temp.create()
        try {
            for (fault in Refusal.entries) {
                val file = File(temp.root, "toggle-$fault.preferences_pb")
                val setupRetries = seedFixture(file, originalText, "previous backup")
                val before = file.readBytes()
                withStore(file) { real ->
                    val data = RejectingStore(real, fault)
                    val state = launchFixture(data)
                    val writer = FavoritesWriter(state, this) { PrefsStore.commitFavorites(data, it) }
                    repeat(20) { index ->
                        val item = if (index % 2 == 0) addedA else originalRows[index % 10]
                        val job = checkNotNull(writer.toggle(item))
                        assertTrue(state.value.favoritesWriteBusy)
                        assertEquals(originalRows, state.value.favorites)
                        assertNull(writer.clear())
                        job.join()
                        assertEquals(originalRows, state.value.favorites)
                        assertEquals(selection, state.value.selectedKeys)
                        assertNull(state.value.snackbarMessage)
                        assertTrue(state.value.favoritesWriteError != null)
                        assertFalse(state.value.favoritesWriteBusy || state.value.canEditFavorites)
                        assertNull(writer.add(listOf(addedB), importing = true))
                        assertEquals(index + 1, data.attempted)
                        assertEquals(0, data.committed)
                        assertEquals(originalText, data.data.first()[favoritesKey])
                        if (index < 19) {
                            writer.discard()
                            assertNull(writer.retry())
                            assertTrue(state.value.canEditFavorites)
                        }
                    }
                    // 最后一项故意不点放弃，模拟进程退出时仍有待处理操作。
                }
                val after = file.readBytes()
                assertArrayEquals(before, after)
                withStore(file) { real ->
                    val data = RejectingStore(real, null)
                    val state = launchFixture(data)
                    val reopened = FavoritesWriter(state, this) { PrefsStore.commitFavorites(data, it) }
                    assertEquals(originalRows, state.value.favorites)
                    assertTrue(state.value.canEditFavorites)
                    assertNull(reopened.retry())
                    assertEquals(0, data.attempted)
                    assertEquals("previous backup", real.data.first()[backupKey])
                }
                assertArrayEquals(before, file.readBytes())
                println("BT-01b $fault 20 rejected, 0 commits, reopened=10, setupRetries=$setupRetries " +
                    "before=${sha256(before)} after=${sha256(after)} reopened=${sha256(file.readBytes())}")
            }
        } finally {
            temp.delete()
        }
    }

    private enum class Change { ADD, CANCEL, BATCH, IMPORT, CLEAR, REMOVE_BATCH }

    @Test
    fun allFavoriteActionsRetryTheOriginalChangeOnceAfterRecovery() = runBlocking {
        val temp = TemporaryFolder()
        temp.create()
        try {
            for (fault in Refusal.entries) for (action in Change.entries) {
                val file = File(temp.root, "$action-$fault.preferences_pb")
                val setupRetries = seedFixture(file, originalText, "previous backup")
                val before = file.readBytes()
                val incoming = listOf(addedA, addedB, originalRows.first(), addedA)
                val expected = when (action) {
                    Change.ADD -> listOf(addedA) + originalRows
                    Change.CANCEL -> originalRows.drop(1)
                    Change.BATCH -> listOf(addedA, addedB) + originalRows
                    Change.IMPORT -> originalRows + listOf(addedA, addedB)
                    Change.CLEAR -> emptyList()
                    Change.REMOVE_BATCH -> originalRows.drop(2)
                }
                withStore(file) { real ->
                    val data = RejectingStore(real, fault)
                    val state = launchFixture(data)
                    var commitFailure: IOException? = null
                    val writer = FavoritesWriter(state, this) { edit ->
                        try {
                            PrefsStore.commitFavorites(data, edit)
                        } catch (failure: IOException) {
                            if (data.refusal == null) commitFailure = failure
                            throw failure
                        }
                    }
                    val first = when (action) {
                        Change.ADD -> writer.toggle(addedA)
                        Change.CANCEL -> writer.toggle(originalRows.first())
                        Change.BATCH -> writer.add(incoming, importing = false)
                        Change.IMPORT -> writer.add(incoming, importing = true)
                        Change.CLEAR -> writer.clear()
                        Change.REMOVE_BATCH -> writer.remove(originalRows.take(2).map { it.canonicalKey() }.toSet())
                    }
                    checkNotNull(first).join()
                    assertFalse(state.value.canEditFavorites)
                    assertNull(writer.toggle(originalRows.first()))
                    assertNull(writer.add(incoming, importing = false))
                    assertNull(writer.add(incoming, importing = true))
                    assertNull(writer.clear())
                    assertNull(writer.remove(selection))
                    checkNotNull(writer.retry()).join()
                    assertEquals(2, data.attempted)
                    assertEquals(0, data.committed)
                    assertEquals(selection, state.value.selectedKeys)
                    assertEquals(originalRows, state.value.favorites)
                    assertNull(state.value.snackbarMessage)
                    assertTrue(state.value.favoritesWriteError != null)
                    assertArrayEquals(before, file.readBytes())
                    checkFixtureReady(file, "$action/$fault 恢复提交")
                    data.refusal = null
                    val retry = checkNotNull(writer.retry())
                    assertNull(writer.retry())
                    writer.discard() // 提交已开始，不接受迟到的放弃或第二个重试。
                    retry.join()
                    commitFailure?.let { throw AssertionError("$action/$fault ${file.name} 恢复提交失败", it) }
                    assertNull(writer.retry())
                    assertEquals("$action/$fault", 3, data.attempted)
                    assertEquals("$action/$fault", 1, data.committed)
                    assertEquals(expected, state.value.favorites)
                    assertEquals(if (action == Change.BATCH) emptySet() else selection, state.value.selectedKeys)
                    assertTrue(state.value.canEditFavorites)
                    assertTrue(!state.value.snackbarMessage.isNullOrBlank())
                }
                withStore(file) { reopened ->
                    val state = launchFixture(reopened).value
                    assertTrue(state.favoritesReady)
                    assertEquals("$action/$fault", expected, state.favorites)
                    assertEquals("previous backup", reopened.data.first()[backupKey])
                }
                println("BT-01b $fault/$action 2 rejected, 1 commit, reopened=${expected.size}, setupRetries=$setupRetries")
            }
        } finally {
            temp.delete()
        }
    }

    @Test
    fun staleRetryDoesNotOverwriteAChangedOrDamagedDiskSnapshot() = runBlocking {
        val temp = TemporaryFolder()
        temp.create()
        try {
            for ((i, changed) in listOf("[$oneGood]", mixedRows, "[]", "[").withIndex()) {
                val file = File(temp.root, "change-$i.preferences_pb")
                seedFixture(file, originalText)
                withStore(file) { real ->
                    val data = RejectingStore(real, Refusal.PERMISSION)
                    val state = launchFixture(data)
                    val writer = FavoritesWriter(state, this) { PrefsStore.commitFavorites(data, it) }
                    checkNotNull(writer.clear()).join()
                    checkFixtureReady(file, "外部快照替换")
                    real.edit { it[favoritesKey] = changed }
                    val externalBytes = file.readBytes()
                    data.refusal = null
                    checkNotNull(writer.retry()).join()
                    assertEquals(FavoritesReadStatus.CHANGED, state.value.favoritesReadStatus)
                    assertFalse(state.value.favoritesReady)
                    assertEquals(originalRows, state.value.favorites)
                    assertNull(writer.retry())
                    assertEquals(0, data.committed)
                    assertArrayEquals(externalBytes, file.readBytes())
                    val loading = checkNotNull(state.value.beginFavoritesRetry())
                    val fresh = loading.acceptFavoritesRead(loading.favoritesReadId, decodeFavorites(real.data.first()[favoritesKey]))
                    assertEquals(decodeFavorites(changed).status, fresh.favoritesReadStatus)
                    assertEquals(decodeFavorites(changed).items, fresh.favorites)
                    assertEquals(changed, real.data.first()[favoritesKey])
                }
            }
        } finally {
            temp.delete()
        }
    }

    @Test
    fun conflictCannotBeStarredOrOverwriteAnOldOriginalAndMixedImportsKeepHealthyRows() = runTest {
        val a = "a".repeat(40)
        val b = "b".repeat(40)
        val bad = BtItem("mismatch", "冲突样例", "eztv", infoHash = a, magnet = "magnet:?xt=urn:btih:$b")
        val good = BtItem("okay", "正常样例", "eztv", infoHash = a, magnet = "magnet:?xt=urn:btih:$a")
        val json = prefsJson.encodeToString(listOf(bad))
        val originals = prefsJson.decodeFromString<List<BtItem>>(json)
        val state = MutableStateFlow(UiState(
            initialLoadDone = true, favoritesReadStatus = FavoritesReadStatus.READY, favorites = originals,
        ))
        var commits = 0
        val writer = FavoritesWriter(state, this) { edit ->
            assertEquals(state.value.favorites, edit.expected.items)
            commits++
            edit.applyTo(edit.expected)
        }
        assertTrue(originals.single().checked().identity.conflict)
        assertNull(originals.single().checked().magnet)
        assertEquals(json, prefsJson.encodeToString(originals))
        assertTrue(json.contains(a) && json.contains(b))
        assertFalse(json.contains("isolated") || json.contains("identity"))
        assertNull(writer.toggle(bad))
        assertNull(writer.add(listOf(bad), importing = false))
        assertEquals(0, commits)
        assertNull(writer.add(listOf(bad, good, good.copy(id = "duplicate")), importing = true))
        assertEquals(0, commits)
        checkNotNull(writer.finishImport(checkNotNull(state.value.favoritesImportPreview), true)).join()
        assertEquals(listOf(bad, good), state.value.favorites)
        val message = state.value.snackbarMessage.orEmpty()
        assertTrue(message, message.contains("已导入 1 条收藏") && message.contains("跳过 1 条资源标识冲突"))
        assertNull(writer.toggle(bad))
        assertEquals(1, commits)
        checkNotNull(writer.removeOriginal(bad)).join()
        assertEquals(listOf(good), state.value.favorites)
        assertEquals(2, commits)
    }

    @Test
    fun mixedHybridPairsAreRejectedAgainstBothStoredAndIncomingRows() = runTest {
        val a = "a".repeat(40)
        val x = "1220" + "c".repeat(64)
        val y = "1220" + "d".repeat(64)
        val ax = BtItem("ax", "AX", "local", infoHash = a, magnet = "magnet:?xt=urn:btih:$a&xt=urn:btmh:$x")
        val ay = ax.copy(id = "ay", magnet = "magnet:?xt=urn:btih:$a&xt=urn:btmh:$y")
        val b = "b".repeat(40)
        val bx = ax.copy(id = "bx", infoHash = b, magnet = "magnet:?xt=urn:btih:$b&xt=urn:btmh:$x")
        val good = ax.copy(id = "a", magnet = "magnet:?xt=urn:btih:$a")
        val state = MutableStateFlow(UiState(
            initialLoadDone = true, favoritesReadStatus = FavoritesReadStatus.READY, favorites = listOf(ax),
        ))
        val writer = FavoritesWriter(state, this) { it.applyTo(it.expected) }
        for (previous in listOf(ay, bx)) {
            state.value = state.value.copy(favorites = listOf(previous), visibleItems = listOf(ax, good))
            val visible = state.value.visibleResults
            assertTrue(visible.first().identity.conflict)
            assertNull(visible.first().magnet)
            assertEquals(good, visible.last())
            assertNull(writer.toggle(ax))
            assertNull(writer.add(listOf(ax), importing = true))
            assertEquals(listOf(previous), state.value.favorites)
            assertEquals(ax, state.value.visibleItems.first())
            state.value = state.value.copy(favorites = emptyList())
            assertEquals(ax, state.value.visibleResults.first())
        }
        checkNotNull(writer.add(listOf(ax, good, ay), importing = false)).join()
        assertEquals(listOf(good), state.value.favorites)
        assertTrue(state.value.snackbarMessage.orEmpty().contains("跳过 2 条资源标识冲突"))
    }

    @Test
    fun lateCommitDoesNotEraseNewSelectionAndCancellationIsNotAnIoError() = runTest {
        for (cancel in listOf(true, false)) {
            val state = MutableStateFlow(UiState(
                initialLoadDone = true, favoritesReadStatus = FavoritesReadStatus.READY,
                favorites = originalRows, selectedKeys = selection,
            ))
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Boolean>()
            val writer = FavoritesWriter(state, this) {
                started.complete(Unit)
                if (release.await()) it.applyTo(it.expected) else null
            }
            val job = checkNotNull(writer.add(listOf(addedA, addedB), importing = false))
            started.await()
            assertEquals(selection, state.value.selectedKeys)
            assertNull(state.value.snackbarMessage)
            assertEquals(originalRows, state.value.favorites)
            val later = setOf("later")
            state.value = state.value.copy(selectedKeys = later, query = "已输入其它文字")
            if (cancel) job.cancelAndJoin() else {
                release.complete(true)
                job.join()
            }
            assertTrue(state.value.canEditFavorites)
            assertEquals(later, state.value.selectedKeys)
            assertEquals("已输入其它文字", state.value.query)
            assertEquals(if (cancel) originalRows else listOf(addedA, addedB) + originalRows, state.value.favorites)
            assertNull(writer.retry())
            if (cancel) assertNull(state.value.snackbarMessage)
        }
    }

    @Test
    fun writerNeverStartsWhileReadIsUntrustedAndFirstEmptyCommitWorks() = runTest {
        for (status in FavoritesReadStatus.entries) for (loaded in listOf(true, false)) {
            val state = MutableStateFlow(UiState(initialLoadDone = loaded, favoritesReadStatus = status))
            var calls = 0
            val writer = FavoritesWriter(state, this) { edit ->
                calls++
                assertTrue(edit.expected.items.isEmpty())
                checkNotNull(edit.applyTo(edit.expected)).also { assertEquals(listOf(addedA), it.snapshot.items) }
            }
            val job = writer.toggle(addedA)
            if (loaded && status == FavoritesReadStatus.READY) {
                checkNotNull(job).join()
                assertEquals(1, calls)
                assertEquals(listOf(addedA), state.value.favorites)
            } else {
                assertNull(job)
                assertNull(writer.add(listOf(addedA), importing = true))
                assertNull(writer.add(listOf(addedA), importing = false))
                assertNull(writer.remove(selection))
                assertNull(writer.clear())
                assertEquals(0, calls)
            }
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

        val buildIndex = body.indexOf("viewModel.exportFavoritesJson(s)")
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
        val capture = callback.indexOf("val reading = viewModel.state.value.favoritesSnapshot")
        assertTrue("文件读取前必须保存可见原件", capture in (guardIndex + 1) until readIndex)
        val mergeIndex = callback.indexOf("viewModel.importFavoritesJson(json, opened, reading)")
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
        assertTrue("导出函数签名必须可空，调用方才能区分未就绪与空备份", vm.contains("fun exportFavoritesJson(s: UiState = _state.value): String?"))
        val body = extractFunction(vm, "fun exportFavoritesJson(s: UiState = _state.value): String?")
        val guardIndex = body.indexOf("if (!s.favoritesReady) return null")
        val encodeIndex = body.indexOf("FavoritesTransferPolicy.encodeBackup(s.favorites)")
        assertTrue("导出快照函数入口必须有 initialLoadDone guard", guardIndex >= 0)
        assertTrue("guard 必须在生成 JSON 之前", encodeIndex > guardIndex)
        assertTrue("未就绪必须返回 null 而不是空备份", body.substring(0, encodeIndex).contains("return null"))
        val policy = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/FavoritesTransferPolicy.kt").readText()
        assertTrue("就绪后仍生成 FavoritesBackup(version = 1) 快照", policy.contains("FavoritesBackup(version = 1,"))
    }

    @Test
    fun viewModel_importFavoritesJson_guardsInitialLoadDone_beforeParsingAndMerging() {
        val body = extractFunction(viewModelSource(), "fun importFavoritesJson(raw: String, opened: FavoritesSnapshot, reading: FavoritesSnapshot)")
        val guardIndex = body.indexOf("if (!requireFavoritesReady()) return")
        val parseIndex = body.indexOf("FavoritesTransferPolicy.decodeBackup(raw)")
        val persistIndex = body.indexOf("favoritesWriter.offerImport(plan)")
        assertTrue("importFavoritesJson 入口必须 guard initialLoadDone", guardIndex >= 0)
        assertTrue("绝不能把未初始化空列表当可信合并基线：guard 必须在解析前", guardIndex < parseIndex)
        assertFalse("导入不能先替换本机收藏", body.contains("copy(favorites ="))
        assertTrue("guard 与解析必须在提交前", persistIndex > parseIndex)
        val guardRegion = body.substring(0, parseIndex)
        assertTrue("未就绪提示必须为统一文案", extractFunction(viewModelSource(), "fun requireFavoritesReady()").contains("FavoritesTransferPolicy.LOADING_MESSAGE"))
        assertTrue("未就绪必须 return", guardRegion.contains("return"))
        val source = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/FavoritesTransferPolicy.kt").readText()
        val add = extractFunction(source, "internal fun plan(")
        assertTrue(add.contains("current.items.filterNot { it in conflicts }.mapTo(HashSet()) { it.canonicalKey() }"))
        assertTrue(add.contains("items.filterNot { it.identity.conflict || it in conflicts }"))
        assertTrue(add.contains("valid.filter { seen.add(it.canonicalKey()) }"))
        assertTrue(body.indexOf("FavoritesTransferPolicy.plan(decoded, initial, opened, reading)") in (parseIndex + 1) until persistIndex)
        assertTrue(extractFunction(viewModelSource(), "private fun submit(").contains("edit.targets.any { !it.hasFavoriteFields() }"))
    }

    /* ============================== FavoritesScreen 禁用 ============================== */

    @Test
    fun favoritesScreen_backupAndImportButtons_areBoundToInitialLoadDone() {
        val screen = favoritesScreen()
        assertTrue("FavoritesHeader 须同时受首读和未完成写入保护", screen.contains("transferEnabled = state.canEditFavorites"))
        assertTrue(viewModelSource().contains("favoritesReady && !favoritesWriteBusy && favoritesWriteError == null"))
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
