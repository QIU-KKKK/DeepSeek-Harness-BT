package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BtRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 15 源码契约 / 接线检查（读源码文本，配合 [NetworkPolicyTest] 的纯逻辑测试）：
 * - MainViewModel.fetchSource 必须在 withTimeoutOrNull(SOURCE_TIMEOUT_MS) 内调用 NetworkPolicy.withOneRetry，
 *   且 catch 必须经 friendlyMessage 展示——防止 helper 写好了却没接线；
 * - NetworkPolicy 为纯 Kotlin（不依赖 Android），且不引入 Android 不支持的 Regex flag；
 * - TokyoTosho 镜像列表含 tokyo-tosho.net、保留 .se、不含已失效的旧 .info 主机；
 * - fetchFirst 保持并行竞速、首个成功立即返回并取消其余请求（取消映射到 OkHttp Call.cancel）。
 */
class NetworkPolicyWiringPolicyTest {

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

    private fun viewModel(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)

    private fun repository(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)

    private fun networkPolicy(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/NetworkPolicy.kt").readText(Charsets.UTF_8)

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

    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val block = braceBlock(source, start)
        // 连签名一起返回（例如 `= suspendCancellableCoroutine {` 这类函数体前缀也要能看到）。
        val blockStart = source.indexOf(block, start)
        return source.substring(start, blockStart + block.length)
    }

    @Test
    fun everyRequestPathUsesTheSameReadyStateAndDraftNeverCommitsOnExit() {
        val vm = viewModel()
        val submit = extractFunction(vm, "fun startSearch(")
        assertTrue(submit.indexOf("network.submit {") in 0 until submit.indexOf("launchSearch("))
        for (entry in listOf("fun launchSearch(", "fun retrySource(", "fun retryFailedSources(")) {
            val body = extractFunction(vm, entry)
            assertTrue(entry, body.indexOf("if (!network.requireReady()) return") in 0 until body.indexOf("viewModelScope.launch"))
        }
        val fetch = extractFunction(vm, "suspend fun fetchSource(")
        val retry = braceBlock(fetch, fetch.indexOf("NetworkPolicy.withOneRetry"))
        assertTrue(retry.indexOf("token != searchToken") in 0 until retry.indexOf("repository.searchSource"))
        assertTrue(retry.contains("networkIssue != null"))
        for (entry in listOf("fun goHome()", "fun cancelSearch()")) {
            val body = extractFunction(vm, entry)
            assertTrue(body.contains("network.cancelQueued()"))
            assertTrue(body.contains("rebuildCoordinator.onNewSearchOrReset()"))
        }
        val change = extractFunction(vm, "fun cancelNetworkRequests()")
        assertTrue(change.contains("cancelSearch()") && change.contains("healthJob?.cancel()"))
        assertTrue(extractFunction(vm, "fun updatePrefs(").contains("network.invalidate()"))
        val health = extractFunction(vm, "fun runHealthCheck()")
        assertTrue(health.contains("network.checkHealth") && health.contains("prefs.enabledSources"))
        assertTrue(extractFunction(repository(), "suspend fun checkAllHealth(").contains("it.id in enabledSources"))
        val settings = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt").readText()
        val editor = extractFunction(settings, "fun ProxyEditor(")
        assertFalse(editor.contains("onDispose") || editor.contains("LaunchedEffect") || editor.contains("rememberSaveable"))
        assertTrue(editor.contains("viewModel.applyProxy(clear = true)") && editor.contains("confirmClear"))
        assertTrue(editor.contains("viewModel.discardProxy()") && editor.contains("viewModel.applyProxy()"))
        assertFalse(settings.contains("it.copy(proxyUrl ="))
        assertTrue(settings.contains("测速已启用源"))
        val root = sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/BtSearchApp.kt").readText()
        assertTrue(root.contains("viewModel::retryNetworkRead") && root.contains("viewModel::cancelSearch"))
    }

    @Test
    fun networkPolicy_isPureKotlin_onlyCoroutinesImports_noUnsupportedAndroidRegexFlags() {
        val source = networkPolicy()

        assertTrue(source.contains("package com.qiukkkk.btsearch.data"))
        assertTrue(source.contains("object NetworkPolicy"))
        assertTrue(source.contains("const val RETRY_BACKOFF_MS = 400L"))
        assertTrue(source.contains("fun isRetryableMessage("))
        assertTrue(source.contains("fun friendlyMessage("))
        assertTrue(source.contains("suspend fun <T> withOneRetry("))

        // 纯 Kotlin：只允许 kotlinx.coroutines.* 导入，不能出现 Android / Context 依赖。
        val imports = Regex("(?m)^import\\s+([^\\s]+)").findAll(source).map { it.groupValues[1] }.toList()
        assertTrue("NetworkPolicy 应依赖 kotlinx.coroutines", imports.isNotEmpty())
        assertTrue("NetworkPolicy 只允许 kotlinx.coroutines.* 导入，实际：$imports", imports.all { it.startsWith("kotlinx.coroutines.") })
        assertFalse(source.contains("import android."))
        assertFalse(source.contains("import androidx."))
        assertFalse(source.contains("android.content"))
        assertFalse(source.contains("android.app"))

        // Android 的 java.util.regex 不支持 CANON_EQ / UNICODE_CHARACTER_CLASS / (?U)(?c)(?x) 等；
        // 本文件只能用普通 Kotlin Regex 语法 + 内联 (?i)。
        val forbiddenFlags = listOf(
            "RegexOption",
            "java.util.regex",
            "CANON_EQ",
            "UNICODE_CHARACTER_CLASS",
            "UNICODE_CASE",
            "COMMENTS",
            "(?U)",
            "(?c)",
            "(?x)",
        )
        for (flag in forbiddenFlags) {
            assertFalse("NetworkPolicy 不得引入 Android 不兼容的 Regex flag/写法：$flag", source.contains(flag))
        }
        assertTrue("应使用 Android 支持的内联 (?i) 做大小写不敏感匹配", source.contains("(?i)"))
    }

    @Test
    fun fetchSource_wiresOneRetryInsideTotalTimeout_andUsesFriendlyMessageInCatch() {
        val source = viewModel()
        assertTrue(
            "MainViewModel 必须导入 NetworkPolicy",
            source.contains("import com.qiukkkk.btsearch.data.NetworkPolicy"),
        )

        val body = extractFunction(source, "private suspend fun fetchSource(")

        // 1) 外层仍是 withTimeoutOrNull(SOURCE_TIMEOUT_MS)，重试块在其内部（总超时约束整次重试）。
        val timeoutStart = body.indexOf("withTimeoutOrNull(SOURCE_TIMEOUT_MS)")
        assertTrue("fetchSource 必须使用 withTimeoutOrNull(SOURCE_TIMEOUT_MS)", timeoutStart >= 0)
        assertTrue(
            "应为 val items = withTimeoutOrNull(SOURCE_TIMEOUT_MS) { ... }",
            Regex("val\\s+items\\s*=\\s*withTimeoutOrNull\\(SOURCE_TIMEOUT_MS\\)\\s*\\{").containsMatchIn(body),
        )
        val timeoutBlock = braceBlock(body, timeoutStart)

        // 2) 重试必须在总超时块内，并真正包住 repository.searchSource(...)，不能只停留在 helper。
        val retryIndex = timeoutBlock.indexOf("NetworkPolicy.withOneRetry {")
        assertTrue("重试调用必须位于 14s 总超时块内部", retryIndex >= 0)
        val searchIndex = timeoutBlock.indexOf(
            "repository.searchSource(sourceId, keyword, mode, mirrors, proxyUrl)",
        )
        assertTrue("searchSource 必须位于 withOneRetry 的 block 内", searchIndex > retryIndex)
        val retryBlock = braceBlock(timeoutBlock, retryIndex)
        assertTrue(
            "withOneRetry 的 block 必须直接调用 repository.searchSource(...)",
            retryBlock.contains("repository.searchSource(sourceId, keyword, mode, mirrors, proxyUrl)"),
        )

        // 3) 超时仍返回 null → 「请求超时」分支不变。
        assertTrue(body.contains("if (items == null)"))
        assertTrue(body.contains("error = \"请求超时\""))

        // 4) 取消（TimeoutCancellationException / 用户取消）仍原样传播。
        assertTrue(body.contains("catch (ce: CancellationException)"))
        assertTrue(body.contains("throw ce"))

        // 5) 阶段 39：catch 展示给来源状态的是异常归类后的短中文，而不是原始 e.message。
        assertTrue(
            "catch 必须用 NetworkPolicy.friendlyExceptionMessage 归类异常",
            body.contains("error = NetworkPolicy.friendlyExceptionMessage("),
        )
        assertTrue(
            "归类时必须传入是否配置了代理，供「代理不可用」判定",
            body.contains("proxyConfigured = BtRepository.parseProxy(proxyUrl) != null"),
        )
        assertTrue(
            "日志只允许来源和异常类型，禁止代理配置与原始异常",
            body.contains("Log.w(LOG_TAG, \"source \$sourceId failed: \${e.javaClass.name}\")"),
        )
        assertFalse(
            "不得再把 e.javaClass.simpleName 等原始英文异常名交给用户可见字段",
            body.contains("e.javaClass.simpleName"),
        )
        assertFalse(
            "不得再把原始 e.message 直接作为来源错误展示",
            Regex("error\\s*=\\s*e\\.message").containsMatchIn(body),
        )

        // 6) 既有流式/超时/并发常量未被本阶段改动。
        assertTrue(source.contains("const val SOURCE_TIMEOUT_MS = 14_000L"))
        assertTrue(source.contains("const val MAX_CONCURRENT_SOURCES = 10"))
        assertTrue(body.contains("perSource[sourceId] = rows"))
        assertTrue(body.contains("if (partial) SourceLoadState.PARTIAL else SourceLoadState.OK"))
        assertTrue("token 过期保护应保留（超时与 catch 两处）", body.split("if (token != searchToken) return").size - 1 >= 2)
        assertTrue(
            "失败清理旧结果的逻辑应保留",
            source.contains("if (newState == SourceLoadState.ERROR && !retained) perSource.remove(sourceId)"),
        )
        assertTrue(source.contains("retryFallbacks[sourceId]?.state == SourceLoadState.PARTIAL"))
        assertTrue(source.contains("!perSource[sourceId].isNullOrEmpty()"))
        assertTrue(source.contains("val state = if (retained) SourceLoadState.PARTIAL else newState"))
        assertTrue(source.contains("重试失败（\$error），保留上次 \${newItems.size} 条"))
        assertTrue(source.contains("applySourceResult(token, sourceId, state, newItems, latencyMs, warning)"))
        assertEquals(
            "异常归类应只在来源失败分支接线一次",
            1,
            Regex("NetworkPolicy\\.friendlyExceptionMessage\\(").findAll(source).count(),
        )
    }

    @Test
    fun tokyoToshoMirrors_replaceDeadInfoWithNet_andKeepSe() {
        val mirrors = BtRepository.TOKYO_TOSHO_BASE_URLS
        assertEquals("TokyoTosho 应保留两个镜像", 2, mirrors.size)
        assertEquals("https://www.tokyotosho.se/rss.php?terms=", mirrors[0])
        assertEquals("https://tokyo-tosho.net/rss.php?terms=", mirrors[1])
        assertTrue(mirrors.any { it.contains("www.tokyotosho.se/rss.php?terms=") })
        assertTrue(mirrors.any { it.contains("tokyo-tosho.net/rss.php?terms=") })
        assertTrue(mirrors.none { it.contains("www.tokyotosho.info") })
        assertTrue(mirrors.none { it.contains("tokyotosho.info") })

        val source = repository()
        assertFalse("BtRepository 源码不应再出现已失效的旧 .info 镜像主机", source.contains("tokyotosho.info"))
        assertTrue(source.contains("https://www.tokyotosho.se/rss.php?terms="))
        assertTrue(source.contains("https://tokyo-tosho.net/rss.php?terms="))

        // searchTokyoTosho 必须从统一常量构造列表（.se + tokyo-tosho.net），并保留 RSS 校验。
        val body = extractFunction(source, "private suspend fun searchTokyoTosho(")
        assertTrue(
            "searchTokyoTosho 必须使用 TOKYO_TOSHO_BASE_URLS 常量列表",
            body.contains("TOKYO_TOSHO_BASE_URLS.map { it + urlEnc(query) }"),
        )
        assertTrue(body.contains("fetchFirst("))
        assertTrue(
            "searchTokyoTosho 的 RSS 校验自阶段 89 起统一走 TokyoToshoRssPolicy（含零结果的 RSS 尾部）",
            body.contains("isValid = { TokyoToshoRssPolicy.looksLikeRss(it) }"),
        )
        assertTrue(
            "零结果 RSS 尾部必须在逐条解析前返回空列表",
            body.contains("if (TokyoToshoRssPolicy.isEmptyRss(content)) return emptyList()"),
        )
    }

    @Test
    fun fetchFirst_keepsParallelRacing_firstSuccessAbortsTheRest() {
        val source = repository()
        // fetchFirst 的参数里有默认 lambda `isValid = { true }`，不能从签名后的第一个 '{' 开始截取；
        // 这里直接从函数体 `= coroutineScope {` 起定位。
        val signatureStart = source.indexOf("private suspend fun fetchFirst(")
        require(signatureStart >= 0) { "找不到签名：private suspend fun fetchFirst(" }
        val bodyStart = source.indexOf("): String = coroutineScope {", signatureStart)
        require(bodyStart >= 0) { "找不到 fetchFirst 的函数体" }
        val body = braceBlock(source, bodyStart)

        // 所有镜像并行启动（不是串行逐个尝试）。
        assertTrue("应并行启动全部镜像", body.contains("val jobs = urls.map { url ->"))
        assertTrue(body.contains("launch(Dispatchers.IO) {"))
        // 首个通过校验的响应完成 winner 并立即 await 返回。
        assertTrue(body.contains("winner.complete(body)"))
        assertTrue(body.contains("winner.await()"))
        // await 之后在 finally 中取消其余镜像任务。
        val awaitIndex = body.indexOf("winner.await()")
        val cancelIndex = body.indexOf("jobs.forEach { it.cancel() }")
        assertTrue("winner.await() 后必须取消其余任务", awaitIndex >= 0 && cancelIndex > awaitIndex)
        val finallyIndex = body.lastIndexOf("} finally {", cancelIndex)
        assertTrue("取消其余任务必须在 finally 中执行", finallyIndex in 0 until cancelIndex)

        // 协程取消会映射到 OkHttp 的 Call.cancel()，让阻塞中的落败镜像立即中断。
        val suspendBody = extractFunction(source, "private suspend fun execGetSuspend(")
        assertTrue(suspendBody.contains("suspendCancellableCoroutine"))
        assertTrue(suspendBody.contains("cont.invokeOnCancellation { runCatching { call.cancel() } }"))
        assertTrue(suspendBody.contains("client.newCall(getRequest(url))"))
    }
}
