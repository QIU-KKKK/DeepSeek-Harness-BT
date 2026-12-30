package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.CancellableDns
import com.qiukkkk.btsearch.data.withSourceCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 健康探测源码契约 / 接线检查（读源码文本）：
 * - 健康探测 tokyotosho 分支必须用 TOKYO_TOSHO_BASE_URLS 双镜像 + fetchFirst 竞速，只接受 RSS；
 * - 慢源（tokyotosho）健康超时 14s client / 15000ms 外层，普通源仍 6s / 6500ms；
 * - checkAllHealth 的错误 detail 必须经 NetworkPolicy.friendlyMessage 友好化（「探测超时」分支保留）；
 * - searchSource 的搜索 client 读超时 ≥13s，容纳 TokyoTosho 真实 10–12s 响应。
 */
class HealthProbePolicyTest {

    @Test fun timedOutOrStoppedDnsDoesNotBlockNextSourceOnSamePermit() = runBlocking {
        for (manual in listOf(false, true)) {
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val lookups = AtomicInteger()
            val dns = CancellableDns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    lookups.incrementAndGet()
                    if (hostname == "old.invalid") {
                        entered.complete(Unit)
                        try {
                            // 模拟不支持 interrupt 的系统 DNS。测试始终在 finally 中释放它。
                            while (release.count != 0L) {
                                try {
                                    check(release.await(6L, TimeUnit.SECONDS)) { "DNS 未释放" }
                                } catch (_: InterruptedException) {
                                    continue
                                }
                            }
                        } finally {
                            finished.countDown()
                        }
                    }
                    throw UnknownHostException(hostname)
                }
            })
            val base = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).dns(dns).addInterceptor(dns).build()
            val gate = Semaphore(1)
            suspend fun request(host: String) = gate.withPermit {
                val isolated = base.newBuilder().dispatcher(Dispatcher()).build()
                withSourceCancellation(isolated) { client ->
                    val request = Request.Builder().url("https://$host/").build()
                    client.newCall(request).execute().use { it.code }
                }
            }
            val old = async(Dispatchers.IO) {
                withTimeoutOrNull(if (manual) 8000L else 750L) { request("old.invalid") }
            }
            try {
                withTimeout(3000L) { entered.await() }
                val next = async(Dispatchers.IO) { runCatching { request("new.invalid") }.exceptionOrNull() }
                if (manual) old.cancel()
                val failure = withTimeout(3000L) { next.await() }
                assertTrue(failure is UnknownHostException)
                assertEquals("new.invalid", failure?.message)
                if (manual) {
                    assertTrue(runCatching { old.await() }.exceptionOrNull() is CancellationException)
                } else {
                    assertEquals(null, old.await())
                }
                assertEquals(1L, finished.count)
                assertEquals(2, lookups.get())
                assertEquals(1, gate.availablePermits)
            } finally {
                release.countDown()
                old.cancel()
            }
            assertTrue(finished.await(3, TimeUnit.SECONDS))
        }
    }

    @Test fun baseClientSharesTheSameResolverAndCallInterceptor() {
        val client = BtRepository().buildClient("")
        assertTrue(client.dns is CancellableDns)
        assertTrue(client.interceptors.any { it === client.dns })
        assertTrue(client.newBuilder().build().dns === client.dns)
    }

    // 真正运行 OkHttp 同步 execute，由本地拦截器阻塞；不访问 DNS 或站点。
    private class BlockingResponse : EventListener() {
        val entered = CompletableDeferred<Call>()
        val release = CountDownLatch(1)
        override fun canceled(call: Call) { release.countDown() }

        fun execute(client: OkHttpClient): Int {
            val local = client.newBuilder().eventListener(this).addInterceptor { chain ->
                entered.complete(chain.call())
                check(release.await(5, TimeUnit.SECONDS)) { "阻塞请求未收到取消信号" }
                if (chain.call().isCanceled()) throw IOException("Canceled")
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("ok".toResponseBody()).build()
            }.build()
            return local.newCall(Request.Builder().url("https://example.invalid/").build())
                .execute().use { it.code }
        }
    }

    @Test fun deadlineCancelsBlockingExecuteAndReturnsTimeoutInsteadOfIoError() = runBlocking {
        val response = BlockingResponse()
        val client = OkHttpClient()
        val result = async(Dispatchers.IO) {
            withTimeoutOrNull(750L) {
                withSourceCancellation(client) { response.execute(it) }
            }
        }
        val call = withTimeout(3000L) { response.entered.await() }
        assertEquals(null, withTimeout(3000L) { result.await() })
        assertTrue(call.isCanceled())
        assertEquals(0, client.dispatcher.runningCallsCount())
    }

    @Test fun userCancellationDoesNotCancelAnotherSourceSharingThePool() = runBlocking {
        val base = OkHttpClient()
        val first = BlockingResponse()
        val second = BlockingResponse()
        fun submit(response: BlockingResponse) = async(Dispatchers.IO) {
            val client = base.newBuilder().dispatcher(Dispatcher()).build()
            withSourceCancellation(client) { response.execute(it) }
        }
        val stopped = submit(first)
        val other = submit(second)
        try {
            val call = withTimeout(3000L) { first.entered.await() }
            val sibling = withTimeout(3000L) { second.entered.await() }
            stopped.cancel()
            withTimeout(3000L) { stopped.join() }
            assertTrue(runCatching { stopped.await() }.exceptionOrNull() is CancellationException)
            assertTrue(call.isCanceled())
            assertFalse(sibling.isCanceled())
            second.release.countDown()
            assertEquals(200, other.await())
        } finally {
            first.release.countDown()
            second.release.countDown()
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

    private fun viewModel(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)

    private fun repository(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)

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
            "tokyotosho 健康探测必须校验响应为 RSS（阶段 89 起统一走 TokyoToshoRssPolicy，含零结果的 RSS 尾部）",
            branch.contains("isValid = { TokyoToshoRssPolicy.looksLikeRss(it) }"),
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
        val deadline = braceBlock(body, body.indexOf("withTimeoutOrNull(probeTimeoutMs)"))
        assertTrue(deadline.contains("withSourceCancellation(probeClient)"))
        assertTrue(deadline.contains("probeSource(client, meta.id, mirrorList)"))
        val helper = extractFunction(repository(), "internal suspend fun <T> withSourceCancellation(")
        assertTrue(helper.contains("isolated.dispatcher.cancelAll()"))
        assertTrue(helper.contains("isolated.dispatcher.executorService.shutdown()"))
        assertTrue(helper.contains("watcher.cancel()"))
        assertTrue(extractFunction(repository(), "suspend fun searchSource(").contains("withSourceCancellation(isolatedClient)"))
    }

    @Test
    fun checkAllHealth_catchUsesFriendlyMessage_andKeepsTimeoutBranch() {
        val body = extractFunction(repository(), "suspend fun checkAllHealth(")

        assertTrue(
            "健康探测 catch 必须经 NetworkPolicy 异常归类（阶段 39）且截断 120 字符",
            body.contains("NetworkPolicy.friendlyExceptionMessage(") && body.contains(").take(120)"),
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
}
