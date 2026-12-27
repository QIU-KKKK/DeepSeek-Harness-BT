package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BtRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 16 源码契约 / 接线检查（读源码文本，配合 [SourceChallengesTest] 的纯逻辑测试）：
 * - 阶段 37 起 BTDig 搜索走 BtdigSearch + client.proxy 路由；BtdigParser 取得 HTML 后、
 *   解析结果块之前必须检测 BTDig 验证页并抛用户可见错误（不得静默返回 []）；
 * - 健康探测 btdig 专用分支必须读正文，并复用解析器区分验证页 / 异常页 / 合法 0 结果（不再只看 isSuccessful）；
 * - 健康探测 tokyotosho 分支必须用 TOKYO_TOSHO_BASE_URLS 双镜像 + fetchFirst 竞速，只接受 RSS；
 * - 慢源（tokyotosho）健康超时 14s client / 15000ms 外层，普通源仍 6s / 6500ms；
 * - checkAllHealth 的错误 detail 必须经 NetworkPolicy.friendlyMessage 友好化（「探测超时」分支保留）；
 * - searchSource 的搜索 client 读超时 ≥13s，容纳 TokyoTosho 真实 10–12s 响应；
 * - 新增挑战识别器为纯 Kotlin，且相关正则不引入 Android 不支持的 flag。
 */
class HealthProbePolicyTest {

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

    private fun sourceChallenges(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/SourceChallenges.kt").readText(Charsets.UTF_8)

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
        val blockStart = source.indexOf(block, start)
        return source.substring(start, blockStart + block.length)
    }

    @Test
    fun searchBtdig_detectsChallengeAfterFetch_andBeforeParsing() {
        val repo = repository()
        val body = extractFunction(repo, "private suspend fun searchBtdig(")

        // 阶段 37：搜索改走 provider 负责路由 + BtdigSearch 协调器；原始 HTML 获取保持可取消。
        assertTrue("searchBtdig 必须按本次 client.proxy 选择路由", body.contains("BtdigSearch.search(client.proxy, query)"))
        assertTrue("searchBtdig 必须使用关闭重定向的 BTDig 专用 client", body.contains("BtdigRoute.noRedirectClient(client)"))
        assertTrue("searchBtdig 必须保留可取消的 HTML 获取（阶段38 专用 GET）", body.contains("execBtDigGetSuspend(dedicated, url)"))
        assertFalse("searchBtdig 不得再硬编码 clearnet 搜索地址", body.contains("https://btdig.com"))
        // 读取正文后在解析结果块之前调用挑战检测（阶段 37 抽到 BtdigParser，由 BtdigSearch 调用）。
        val parser = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/BtdigParser.kt").readText(Charsets.UTF_8)
        assertTrue("BtdigParser 必须调用 SourceChallenges.throwIfBtDigChallengePage(raw)", parser.contains("SourceChallenges.throwIfBtDigChallengePage(raw)"))
        val detectIndex = parser.indexOf("SourceChallenges.throwIfBtDigChallengePage(raw)")
        val parseIndex = parser.indexOf("BLOCK_RE.findAll(raw)")
        assertTrue("挑战检测必须在 BLOCK_RE.findAll 解析之前", detectIndex >= 0 && parseIndex > detectIndex)
        // 不再把验证页当作「0 条结果」静默成功：emptyList() 只允许出现在合法 0 结果分支，
        // 且必须在挑战检测之后。
        val zeroIndex = parser.indexOf("ZERO_RESULT_RE.containsMatchIn(raw)")
        val emptyIndex = parser.indexOf("return emptyList()")
        assertTrue("只有合法 0 结果页可返回空列表", zeroIndex >= 0 && emptyIndex > zeroIndex)
        assertTrue("验证页不得走到 emptyList() 分支", emptyIndex > detectIndex)
        assertTrue("正常结果仍需返回解析后的 items", parser.contains("return items"))
        assertTrue("合法 0 结果与异常页必须区分", parser.contains("ZERO_RESULT_RE.containsMatchIn(raw)"))
        assertTrue("异常页必须显式抛错", parser.contains("throw IllegalStateException(ANOMALY_MESSAGE)"))
        // 检测失败路径确实抛出用户可见消息（在纯 Kotlin helper 中，搜索与健康探测共用同一文案）。
        val helper = sourceChallenges()
        assertTrue(
            "验证页必须抛 IllegalStateException(SourceChallenges.BTDIG_CHALLENGE_MESSAGE)",
            helper.contains("throw IllegalStateException(BTDIG_CHALLENGE_MESSAGE)"),
        )
        assertTrue(helper.contains("const val BTDIG_CHALLENGE_MESSAGE = \"BTDig 需要完成人机验证，当前不可用\""))
    }

    @Test
    fun healthProbe_btdigReadsBodyAndDetectsChallenge_notJustStatusCode() {
        val repo = repository()
        val body = extractFunction(repo, "private suspend fun probeSource(")

        // 阶段 37：btdig 探测有专用分支，与搜索共用同一 proxy→onion/clearnet 路由。
        assertTrue(body.contains("if (sourceId == \"btdig\") {"))
        assertTrue("健康探测 btdig 必须走专用 helper", body.contains("return probeBtdig(client)"))
        assertFalse("probeSource 不得再硬编码 btdig.com", body.contains("https://btdig.com/search"))

        val probe = extractFunction(repo, "private fun probeBtdig(")
        assertTrue("探测 URL 必须按本次 client.proxy 选择", probe.contains("getRequest(BtdigRoute.probeUrl(client))"))
        // 原有 HTTP 状态校验保留。
        assertTrue(probe.contains("if (!resp.isSuccessful) throw IllegalStateException("))
        val htmlIndex = probe.indexOf("val html = resp.body?.string().orEmpty()")
        val parseIndex = probe.indexOf("BtdigParser.parse(html, BtdigRoute.baseUrlFor(client))")
        val returnIndex = probe.indexOf("return \"HTTP ${'$'}{resp.code}\"")
        assertTrue("健康探测 btdig 必须读取响应正文", htmlIndex >= 0)
        assertTrue("健康探测 btdig 必须复用解析器校验验证页/异常页", parseIndex > htmlIndex)
        assertTrue("正文校验必须在返回成功（HTTP code）之前", returnIndex > parseIndex)
    }

    @Test
    fun healthProbe_tokyoTosho_usesBothMirrorsWithFetchFirst_andRssValidator() {
        val repo = repository()
        val body = extractFunction(repo, "private suspend fun probeSource(")

        val branchStart = body.indexOf("if (sourceId == \"tokyotosho\") {")
        assertTrue("probeSource 必须有 tokyotosho 专用分支", branchStart >= 0)
        val branch = braceBlock(body, branchStart)
        assertTrue("tokyotosho 健康探测必须复用 fetchFirst 并行竞速", branch.contains("fetchFirst("))
        assertTrue(
            "tokyotosho 健康探测必须使用 TOKYO_TOSHO_BASE_URLS 双镜像常量",
            branch.contains("TOKYO_TOSHO_BASE_URLS.map { it + urlEnc(\"frieren\") }"),
        )
        assertTrue(
            "tokyotosho 健康探测必须校验响应为 RSS（<rss 或 <item）",
            branch.contains("isValid = { it.contains(\"<rss\", ignoreCase = true) || it.contains(\"<item\", ignoreCase = true) }"),
        )
        assertTrue("RSS 校验成功返回 HTTP 200", branch.contains("return \"HTTP 200\""))
        assertFalse("tokyotosho 探测分支不得再出现单 .se 镜像硬编码", branch.contains("tokyotosho.se"))

        // 旧的单镜像硬编码请求已移除，且 tokyotosho 不再走单请求 getRequest 分支。
        assertFalse(body.contains("https://www.tokyotosho.se/rss.php?terms=frieren"))
        assertFalse(body.contains("\"tokyotosho\" -> getRequest("))
        assertTrue("probeSource 必须为 suspend（fetchFirst 为挂起函数）", repo.contains("private suspend fun probeSource("))
        // 运行时镜像常量仍是 .se + tokyo-tosho.net 两项。
        val mirrors = BtRepository.TOKYO_TOSHO_BASE_URLS
        assertEquals(2, mirrors.size)
        assertTrue(mirrors[0].contains("www.tokyotosho.se"))
        assertTrue(mirrors[1].contains("tokyo-tosho.net"))
    }

    @Test
    fun healthTimeouts_slowSourceGets14sAnd15000ms_standardSourceStays6sAnd6500ms() {
        // 普通来源保持 6s / 6500ms。
        assertEquals(6L, BtRepository.HEALTH_PROBE_TIMEOUT_SEC)
        assertEquals(6_500L, BtRepository.HEALTH_PROBE_TIMEOUT_MS)
        // TokyoTosho 慢源至少 14s client / 15000ms 外层。
        assertTrue(BtRepository.HEALTH_TOKYOTOSHO_TIMEOUT_SEC >= 14L)
        assertTrue(BtRepository.HEALTH_TOKYOTOSHO_TIMEOUT_MS >= 15_000L)
        assertTrue(
            "慢源超时必须明显长于普通源",
            BtRepository.HEALTH_TOKYOTOSHO_TIMEOUT_MS > BtRepository.HEALTH_PROBE_TIMEOUT_MS,
        )

        val body = extractFunction(repository(), "suspend fun checkAllHealth(")
        // 按 sourceId 选择 client 与超时，而不是把全部探测拉长。
        assertTrue(body.contains("val isSlowSource = meta.id == \"tokyotosho\""))
        assertTrue(
            "普通源 client 必须使用 6s 常量",
            body.contains("buildClient(proxyUrl, timeoutSec = HEALTH_PROBE_TIMEOUT_SEC)"),
        )
        assertTrue(
            "慢源 client 必须使用 14s 常量",
            body.contains("buildClient(proxyUrl, timeoutSec = HEALTH_TOKYOTOSHO_TIMEOUT_SEC)"),
        )
        assertTrue(
            "按 isSlowSource 选择 probeClient",
            body.contains("(if (isSlowSource) slowProbeClient else fastProbeClient).newBuilder()"),
        )
        assertTrue(
            "按 isSlowSource 选择外层超时",
            body.contains("if (isSlowSource) HEALTH_TOKYOTOSHO_TIMEOUT_MS else HEALTH_PROBE_TIMEOUT_MS"),
        )
        assertTrue(body.contains("withTimeoutOrNull(probeTimeoutMs)"))
        assertFalse("不得再保留全部来源统一的 6500ms 外层超时", body.contains("withTimeoutOrNull(6500L)"))
        assertFalse("不得再保留全部来源统一的 6s client", body.contains("buildClient(proxyUrl, timeoutSec = 6L)"))

        // 新超时下取消 watcher / finally 清理仍完整。
        assertTrue(body.contains("awaitCancellation()"))
        assertTrue(body.contains("runCatching { probeClient.dispatcher.cancelAll() }"))
        assertTrue(body.contains("runCatching { probeClient.dispatcher.executorService.shutdown() }"))
        assertTrue(body.contains("cancelWatcher.cancel()"))
        assertTrue("finally 清理块仍存在", body.contains("} finally {"))
    }

    @Test
    fun checkAllHealth_catchUsesFriendlyMessage_andKeepsTimeoutBranch() {
        val body = extractFunction(repository(), "suspend fun checkAllHealth(")

        assertTrue(
            "健康探测 catch 必须经 NetworkPolicy.friendlyMessage 且截断 120 字符",
            body.contains("NetworkPolicy.friendlyMessage(e.message ?: e.javaClass.simpleName).take(120)"),
        )
        assertFalse(
            "不得再把原始 e.message 直接作为健康 detail",
            Regex("detail\\s*=\\s*e\\.message").containsMatchIn(body),
        )
        // 超时分支保持原文案；取消仍原样抛出。
        assertTrue(body.contains("detail = \"探测超时\""))
        assertTrue(body.contains("catch (ce: CancellationException)"))
        assertTrue(body.contains("throw ce"))
        // 其余 21 个来源只执行「探测超时」或「HTTP code」分支，友好化只作用于 catch 里的异常 detail。
        assertTrue("健康探测成功分支仍返回 HTTP code", body.contains("detail = detail"))
    }

    @Test
    fun searchSource_clientReadTimeoutIsAtLeast13s_forTokyoToshoRealLatency() {
        assertTrue(
            "搜索派生 client 的读超时至少 13s（TokyoTosho 实测约 10–12s）",
            BtRepository.SEARCH_CLIENT_TIMEOUT_SEC >= 13L,
        )
        val body = extractFunction(repository(), "suspend fun searchSource(")
        assertTrue(
            "searchSource 必须用 SEARCH_CLIENT_TIMEOUT_SEC 构建派生 client",
            body.contains("buildClient(proxyUrl, timeoutSec = SEARCH_CLIENT_TIMEOUT_SEC)"),
        )
        assertFalse("searchSource 不得再使用旧 10s 读超时", body.contains("buildClient(proxyUrl, timeoutSec = 10L)"))

        // 外层 14s 总超时与重试接线保持阶段 15 不变（全局不被拉长）。
        val vm = viewModel()
        assertTrue(vm.contains("const val SOURCE_TIMEOUT_MS = 14_000L"))
        assertTrue(vm.contains("const val MAX_CONCURRENT_SOURCES = 10"))
        val fetchBody = extractFunction(vm, "private suspend fun fetchSource(")
        assertTrue(fetchBody.contains("withTimeoutOrNull(SOURCE_TIMEOUT_MS)"))
        assertTrue(fetchBody.contains("NetworkPolicy.withOneRetry {"))
    }

    @Test
    fun sourceChallenges_isPureKotlin_andRegexesUseOnlyAndroidCompatibleSyntax() {
        val helper = sourceChallenges()
        assertTrue(helper.contains("package com.qiukkkk.btsearch.data"))
        assertTrue(helper.contains("object SourceChallenges"))
        assertTrue(helper.contains("fun isBtDigChallengePage(html: String?): Boolean"))
        assertTrue(helper.contains("fun throwIfBtDigChallengePage(html: String?)"))
        assertFalse(helper.contains("import android."))
        assertFalse(helper.contains("import androidx."))
        // 纯 Kotlin：不依赖任何 Android / Context / 协程 / IO。
        val imports = Regex("(?m)^import\\s+([^\\s]+)").findAll(helper).map { it.groupValues[1] }.toList()
        assertTrue("SourceChallenges 应为无依赖纯 Kotlin，实际 imports=$imports", imports.isEmpty())

        // 与插件规则一致的大小写不敏感：只允许内联 (?i)，不出现 Android 不支持的 flag / 选项。
        val forbidden = listOf(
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
        for ((name, source) in listOf("SourceChallenges.kt" to helper, "BtRepository.kt" to repository())) {
            for (flag in forbidden) {
                assertFalse("$name 不得引入 Android 不兼容的正则写法：$flag", source.contains(flag))
            }
        }
        assertTrue("挑战正则必须使用内联 (?i)", helper.contains("(?i)("))
    }
}
