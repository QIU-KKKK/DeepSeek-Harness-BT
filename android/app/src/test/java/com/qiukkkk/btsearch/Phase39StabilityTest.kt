package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BtdigParser
import com.qiukkkk.btsearch.data.BtdigRoute
import com.qiukkkk.btsearch.data.BtdigSearch
import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.SearchBudgetPolicy
import com.qiukkkk.btsearch.data.SourceChallenges
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.ui.screens.SearchProgressPolicy
import com.qiukkkk.btsearch.vm.StreamRebuildCoordinator
import com.qiukkkk.btsearch.vm.StreamRebuildOutput
import com.qiukkkk.btsearch.vm.UiState
import com.qiukkkk.btsearch.vm.commitDerivedResults
import com.qiukkkk.btsearch.vm.commitFrozenStreamResults
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/**
 * 阶段 39：Android 端 3 条稳定性修复的 JVM 回归测试。
 *
 * F1 失败源原因归类为短中文（不泄露 IP / 端口 / 原始英文异常，保留 429/503/504、BTDig 人机验证与重试语义）；
 * F2 流式到达冻结当前可见列表（首卡不被新结果顶替）、pendingNewCount 累计、点击置顶胶囊才应用；
 * F3 BTDig clearnet 收紧超时预算 + 验证页立即失败 + 优先调度；搜索进度显示「N/M 个来源已完成」。
 */
class Phase39StabilityTest {

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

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

    private fun mainSource(relative: String): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/$relative").readText(Charsets.UTF_8)

    private val ipv4 = Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b")
    private val portLike = Regex("(?i)\\bport\\b|:\\d{2,5}\\b")
    private val rawEnglishLeak = Regex(
        "(?i)(exception|failed to connect|unable to resolve|timeout|refused|econn|hostname|socket|connection|http error|unexpected token|json)"
    )

    private fun assertNoLeak(label: String, text: String) {
        assertTrue("$label 文案不能为空", text.isNotBlank())
        assertFalse("$label 不得含 IPv4：$text", ipv4.containsMatchIn(text))
        assertFalse("$label 不得含端口字样：$text", portLike.containsMatchIn(text))
        assertFalse("$label 不得含原始英文异常片段：$text", rawEnglishLeak.containsMatchIn(text))
    }

    private fun item(id: String, title: String, source: String = "nyaa", hashChar: Char? = null): BtItem =
        BtItem(
            id = id,
            title = title,
            source = source,
            infoHash = hashChar?.toString()?.repeat(40),
        )

    private fun output(
        token: Long,
        generation: Long,
        visible: List<BtItem>,
        totalPoolCount: Int = visible.size,
    ): StreamRebuildOutput = StreamRebuildOutput(
        searchToken = token,
        generation = generation,
        mergedPool = visible,
        visibleItems = visible,
        totalPoolCount = totalPoolCount,
    )

    // ------------------------------------------------------------------
    // F1：异常归类 → 短中文，不泄露原始英文 / IP / 端口
    // ------------------------------------------------------------------

    @Test
    fun f1_dnsTimeoutRefusedTlsProxyAndOther_areClassifiedAsShortChinese() {
        val cases: List<Pair<String, Throwable>> = listOf(
            // 审计证据原文：飞行模式 / DNS 失败
            "dns" to UnknownHostException("Unable to resolve host \"api.animes.garden\": No address associated with hostname"),
            // 审计证据原文：死 SOCKS（本机回环 IP + 端口 + 毫秒数）
            "socks-refused" to ConnectException(
                "failed to connect to /127.0.0.1 (port 9) from /127.0.0.1 (port 43560) after 13000ms: " +
                    "isConnected failed: ECONNREFUSED (Connection refused)"
            ),
            // 审计证据原文：单源丢包（域名 + fake-IP + 本机 IP + 端口）
            "drop-timeout" to SocketTimeoutException(
                "failed to connect to torrents-csv.com/198.18.1.211 (port 443) from /10.0.2.16 (port 56306) after 13000ms"
            ),
            "timeout-message" to SocketTimeoutException("timeout"),
            "timeout-null-message" to SocketTimeoutException(),
            "okhttp-call-timeout" to InterruptedIOException("timeout"),
            "tls-handshake" to SSLHandshakeException("java.security.cert.CertificateException: chain not trusted"),
            "tls-generic" to SSLException("Trust anchor for certification path not found."),
            "generic-io" to IOException("unexpected end of stream"),
            "generic-runtime" to IllegalStateException("Unexpected token < in JSON at position 0"),
            "http-500" to IllegalStateException("HTTP 500"),
            "http-302-location" to IllegalStateException("HTTP 302（Location: https://evil.example/redirect）"),
            "unknown-source" to IllegalArgumentException("Unknown source: some_source"),
        )
        for ((label, error) in cases) {
            val message = NetworkPolicy.friendlyExceptionMessage(error)
            assertNoLeak(label, message)
        }

        assertEquals(
            NetworkPolicy.NETWORK_UNAVAILABLE_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(cases.first { it.first == "dns" }.second),
        )
        assertEquals("网络不可用（无法解析域名）", NetworkPolicy.friendlyExceptionMessage(cases[0].second))
        assertEquals(NetworkPolicy.CONNECT_FAILED_MESSAGE, NetworkPolicy.friendlyExceptionMessage(cases[1].second))
        assertEquals("连接失败或超时", NetworkPolicy.friendlyExceptionMessage(cases[2].second))
        assertEquals("连接失败或超时", NetworkPolicy.friendlyExceptionMessage(cases[3].second))
        assertEquals("连接失败或超时", NetworkPolicy.friendlyExceptionMessage(cases[4].second))
        assertEquals("连接失败或超时", NetworkPolicy.friendlyExceptionMessage(cases[5].second))
        assertEquals("安全连接失败", NetworkPolicy.friendlyExceptionMessage(cases[6].second))
        assertEquals("安全连接失败", NetworkPolicy.friendlyExceptionMessage(cases[7].second))
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(cases[8].second))
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(cases[9].second))
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(cases[10].second))
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(cases[11].second))
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(cases[12].second))
        // null 异常 / 空消息兜底也不能是英文。
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(null))
        assertEquals("加载失败", NetworkPolicy.friendlyExceptionMessage(IOException()))
    }

    @Test
    fun f1_proxyRelatedErrors_mapToProxyUnavailable_withoutLeakingAddressOrPort() {
        val deadSocks = ConnectException(
            "failed to connect to /127.0.0.1 (port 9) from /127.0.0.1 (port 43560) after 13000ms: " +
                "isConnected failed: ECONNREFUSED (Connection refused)"
        )
        // 已配置代理时的连接被拒 / 超时 → 代理不可用。
        val viaProxy = NetworkPolicy.friendlyExceptionMessage(deadSocks, proxyConfigured = true)
        assertEquals("代理不可用", viaProxy)
        assertNoLeak("dead-socks", viaProxy)
        assertEquals(
            "代理不可用",
            NetworkPolicy.friendlyExceptionMessage(SocketTimeoutException("timeout"), proxyConfigured = true),
        )
        // 消息里直接提到代理 / SOCKS → 代理不可用。
        assertEquals(
            "代理不可用",
            NetworkPolicy.friendlyExceptionMessage(IOException("SOCKS proxy handshake failed")),
        )
        assertEquals(
            "代理不可用",
            NetworkPolicy.friendlyExceptionMessage(IOException("Unable to connect through HTTP proxy")),
        )
        // 回环 SOCKS 校验失败的领域文案含 IP / localhost → 归类为代理不可用，不透传原文。
        val loopbackOnly = IllegalStateException(
            "BTDig 的 SOCKS 代理仅允许本机回环地址（127.0.0.1 / ::1 / localhost）"
        )
        val classified = NetworkPolicy.friendlyExceptionMessage(loopbackOnly)
        assertEquals("代理不可用", classified)
        assertNoLeak("loopback-socks", classified)
        // 未配置代理的同样连接异常仍是「连接失败或超时」。
        assertEquals("连接失败或超时", NetworkPolicy.friendlyExceptionMessage(deadSocks, proxyConfigured = false))
    }

    @Test
    fun f1_rateLimitUnavailableChallengeAndDomainMessages_keepExistingSemantics() {
        // 429 / 503 / 504 文案不变（含状态码数字）。
        assertEquals(
            NetworkPolicy.RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP 429")),
        )
        assertEquals(
            NetworkPolicy.RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP Error 429: Too Many Requests")),
        )
        assertEquals(
            NetworkPolicy.BTDIG_RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("BTDig 触发限流（429）")),
        )
        assertEquals(
            NetworkPolicy.BTDIG_RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException(BtdigParser.ANOMALY_MESSAGE + " HTTP 429 btdig")),
        )
        assertEquals(
            "服务暂不可用（HTTP 503），请稍后重试",
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP 503")),
        )
        assertEquals(
            "服务暂不可用（HTTP 504），请稍后重试",
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP 504")),
        )
        assertEquals(
            "服务暂不可用（HTTP 503），请稍后重试",
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("Service Unavailable")),
        )
        // BTDig 人机验证文案原样保留（中文、无 IP/端口）。
        assertEquals(
            "BTDig 需要完成人机验证，当前不可用",
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException(SourceChallenges.BTDIG_CHALLENGE_MESSAGE)),
        )
        // 既有中文领域文案原样保留（不误伤解析器 / 镜像错误）。
        for (domain in listOf(
            "请求超时",
            BtdigParser.ANOMALY_MESSAGE,
            "BitSearch 返回非 JSON",
            "BitSearch 返回错误",
            "所有镜像均不可达",
            "无可用镜像",
            "HTTP 返回内容无效",
            "TokyoTosho 返回非 RSS 页面",
        )) {
            assertEquals(
                "领域中文文案应保留：$domain",
                domain,
                NetworkPolicy.friendlyExceptionMessage(IllegalStateException(domain)),
            )
        }
        // BTDig 验证页在 BtdigSearch 协调器里仍是立即抛出的同一个文案。
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                BtdigSearch.search(null, "Dune") {
                    "<html><body><h1>One more step</h1><div class=\"g-recaptcha\"></div></body></html>"
                }
            }
        }
        assertEquals(SourceChallenges.BTDIG_CHALLENGE_MESSAGE, ex.message)
        assertEquals(ex.message, NetworkPolicy.friendlyExceptionMessage(ex))
    }

    @Test
    fun f1_friendlyMessageAndRetryableBehavior_unchanged() {
        // 既有字符串 friendlyMessage 语义不变（阶段 15 兼容）。
        assertEquals("HTTP 500", NetworkPolicy.friendlyMessage("HTTP 500"))
        assertEquals("timeout", NetworkPolicy.friendlyMessage(" timeout "))
        assertEquals("SocketTimeoutException", NetworkPolicy.friendlyMessage("SocketTimeoutException"))
        assertEquals("TokyoTosho 返回非 RSS 页面", NetworkPolicy.friendlyMessage("  TokyoTosho 返回非 RSS 页面  "))
        assertEquals(NetworkPolicy.FALLBACK_MESSAGE, NetworkPolicy.friendlyMessage(null))

        // isRetryableMessage 行为不变：只对 429/503/504（及等价措辞）返回 true。
        for (retryable in listOf("HTTP 429", "HTTP 503", "HTTP 504", "rate limit", "Service Unavailable")) {
            assertTrue("应可重试：$retryable", NetworkPolicy.isRetryableMessage(retryable))
        }
        for (notRetryable in listOf(
            null,
            "",
            "HTTP 500",
            "HTTP 403 temporarily unavailable",
            "timeout",
            "请求超时",
            "failed to connect to /127.0.0.1 (port 9) from /127.0.0.1 (port 43560) after 13000ms: ECONNREFUSED",
            SourceChallenges.BTDIG_CHALLENGE_MESSAGE,
        )) {
            assertFalse("不应重试：$notRetryable", NetworkPolicy.isRetryableMessage(notRetryable))
        }
        assertEquals(429, NetworkPolicy.retryableStatusOf("HTTP 429"))
        assertEquals(503, NetworkPolicy.retryableStatusOf("HTTP 503"))
        assertEquals(504, NetworkPolicy.retryableStatusOf("HTTP 504"))
        assertNull(NetworkPolicy.retryableStatusOf("HTTP 500"))
    }

    @Test
    fun f1_classificationIsIdempotent_andWiredInViewModelAndRepository() {
        val samples = listOf(
            UnknownHostException("Unable to resolve host \"api.animes.garden\": No address associated with hostname"),
            ConnectException("failed to connect to /127.0.0.1 (port 9) from /127.0.0.1 (port 43560) after 13000ms"),
            SSLHandshakeException("handshake failed"),
            IOException("boom"),
            IllegalStateException("HTTP 429"),
            IllegalStateException("HTTP 503"),
            IllegalStateException("HTTP 504"),
            IllegalStateException(SourceChallenges.BTDIG_CHALLENGE_MESSAGE),
            IllegalStateException(BtdigParser.ANOMALY_MESSAGE),
        )
        for (e in samples) {
            val once = NetworkPolicy.friendlyExceptionMessage(e)
            assertEquals("归类必须幂等：$once", once, NetworkPolicy.friendlyExceptionMessage(IllegalStateException(once)))
        }

        // 接线：搜索失败与健康探测失败都必须走异常归类，原始异常只进 Log。
        val vm = mainSource("vm/MainViewModel.kt")
        assertTrue(vm.contains("import android.util.Log"))
        assertTrue(vm.contains("error = NetworkPolicy.friendlyExceptionMessage("))
        assertTrue(vm.contains("proxyConfigured = BtRepository.parseProxy(proxyUrl) != null"))
        assertTrue(vm.contains("Log.w(LOG_TAG, \"source \$sourceId failed: \${e.javaClass.name}: \${e.message}\", e)"))
        assertFalse("不得再把原始 e.message 写进来源错误", Regex("error\\s*=\\s*e\\.message").containsMatchIn(vm))
        assertFalse("不得再把 e.javaClass.simpleName 写进用户可见字段", vm.contains("e.javaClass.simpleName"))

        val repo = mainSource("data/BtRepository.kt")
        assertTrue(repo.contains("import android.util.Log"))
        assertTrue(repo.contains("detail = NetworkPolicy.friendlyExceptionMessage("))
        assertTrue(repo.contains("Log.w(HEALTH_LOG_TAG, \"health probe \${meta.id} failed: \${e.javaClass.name}: \${e.message}\", e)"))
        assertFalse(
            "健康探测不得再直出原始异常消息",
            repo.contains("friendlyMessage(e.message ?: e.javaClass.simpleName)"),
        )

        // NetworkPolicy 仍是纯 Kotlin（只依赖 kotlinx.coroutines）。
        val policy = mainSource("data/NetworkPolicy.kt")
        val imports = Regex("(?m)^import\\s+([^\\s]+)").findAll(policy).map { it.groupValues[1] }.toList()
        assertTrue("NetworkPolicy 只允许 kotlinx.coroutines.* 导入，实际：$imports", imports.all { it.startsWith("kotlinx.coroutines.") })
        assertFalse(policy.contains("import android."))
        assertFalse(policy.contains("(?U)") || policy.contains("(?c)") || policy.contains("(?x)"))
    }

    // ------------------------------------------------------------------
    // F3：BTDig clearnet 快速失败与收紧预算 / 优先调度 / 进度 N/M
    // ------------------------------------------------------------------

    @Test
    fun f3_btdigClearnetBudgetsAreTighter_whileOnionAndOtherSourcesUnchanged() {
        assertTrue(SearchBudgetPolicy.isClearnetBtdig("btdig", socksProxy = false))
        assertFalse(SearchBudgetPolicy.isClearnetBtdig("btdig", socksProxy = true))
        assertFalse(SearchBudgetPolicy.isClearnetBtdig("nyaa", socksProxy = false))

        // BTDig clearnet：5s 连接/读写 + 6s callTimeout（6–8s 量级，远小于 14s 外层兜底）。
        assertEquals(5L, SearchBudgetPolicy.clientTimeoutSec("btdig", socksProxy = false))
        assertEquals(6L, SearchBudgetPolicy.callTimeoutSec("btdig", socksProxy = false))
        assertTrue(SearchBudgetPolicy.callTimeoutSec("btdig", socksProxy = false) in 6L..8L)
        assertTrue(SearchBudgetPolicy.clientTimeoutSec("btdig", socksProxy = false) <= SearchBudgetPolicy.callTimeoutSec("btdig", socksProxy = false))

        // SOCKS / Orbot（onion）保持阶段 38 的 13s / 17s，行为不变。
        assertEquals(13L, SearchBudgetPolicy.clientTimeoutSec("btdig", socksProxy = true))
        assertEquals(17L, SearchBudgetPolicy.callTimeoutSec("btdig", socksProxy = true))
        assertEquals(13L, SearchBudgetPolicy.BTDIG_ONION_CLIENT_TIMEOUT_SEC)
        assertEquals(17L, SearchBudgetPolicy.BTDIG_ONION_CALL_TIMEOUT_SEC)
        // 其它来源（含无代理）保持 13s / 17s。
        for (id in listOf("nyaa", "tokyotosho", "clm", "torrents_csv", "solidtorrents", "bitsearch")) {
            for (socks in listOf(false, true)) {
                assertEquals(13L, SearchBudgetPolicy.clientTimeoutSec(id, socks))
                assertEquals(17L, SearchBudgetPolicy.callTimeoutSec(id, socks))
            }
        }

        // 接线：searchSource 只对 BTDig clearnet 收紧 client 超时，且仍按 client.proxy 选择 onion / clearnet。
        val repo = mainSource("data/BtRepository.kt")
        assertTrue(repo.contains("val btdigClearnet = SearchBudgetPolicy.isClearnetBtdig(sourceId, BtdigRoute.isSocks(baseCallClient.proxy))"))
        assertTrue(repo.contains("connectTimeout(SearchBudgetPolicy.BTDIG_CLEARNET_CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)"))
        assertTrue(repo.contains("readTimeout(SearchBudgetPolicy.BTDIG_CLEARNET_READ_TIMEOUT_SEC, TimeUnit.SECONDS)"))
        assertTrue(repo.contains("writeTimeout(SearchBudgetPolicy.BTDIG_CLEARNET_WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)"))
        assertTrue(repo.contains("callTimeout(SearchBudgetPolicy.BTDIG_CLEARNET_CALL_TIMEOUT_SEC, TimeUnit.SECONDS)"))
        assertTrue("BTDig 搜索路由保持阶段 38/37 不变", repo.contains("BtdigSearch.search(client.proxy, query)"))
        assertTrue("BTDig 仍校验仅回环 SOCKS", repo.contains("BtdigRoute.requireLoopbackSocks(client.proxy)"))
        assertTrue(
            "BTDig 仍使用禁止重定向的专用 client",
            repo.contains("val dedicated = BtdigRoute.noRedirectClient(client)"),
        )
        // 原 13s 通用搜索预算未被缩短。
        assertTrue(repo.contains("const val SEARCH_CLIENT_TIMEOUT_SEC = 13L"))
    }

    @Test
    fun f3_btdigClearnetChallengeFailsImmediately_withSingleFetchAndNoRetry() = runBlocking {
        val challenge = "<html><body><h1>One more step</h1><p>Please complete the security check</p>" +
            "<div class=\"g-recaptcha\"></div></body></html>"
        val fetches = AtomicInteger(0)
        val requested = AtomicReference("")
        val startedAt = System.nanoTime()
        val ex = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                BtdigSearch.search(null, "Dune") { url ->
                    fetches.incrementAndGet()
                    requested.set(url)
                    challenge
                }
            }
        }
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        assertEquals(1, fetches.get())
        assertEquals("https://btdig.com/search?q=Dune&p=0", requested.get())
        assertEquals(SourceChallenges.BTDIG_CHALLENGE_MESSAGE, ex.message)
        // 纯内存 fake fetcher：验证页识别必须在一次取回后立即抛出，不等待任何超时 / 重试。
        assertTrue("验证页应立即失败（实际 ${elapsedMs}ms）", elapsedMs < 2_000L)

        // 与 ViewModel 相同的外层 withOneRetry：人机验证页不可重试，只发起一次取回。
        val fetchesWithRetry = AtomicInteger(0)
        val exWithRetry = assertThrows(IllegalStateException::class.java) {
            runBlocking {
                NetworkPolicy.withOneRetry(delayMs = 5L) {
                    BtdigSearch.search(null, "Dune") { url ->
                        fetchesWithRetry.incrementAndGet()
                        requested.set(url)
                        challenge
                    }
                }
            }
        }
        assertEquals("验证页不触发一次重试，只取回一次", 1, fetchesWithRetry.get())
        assertEquals(SourceChallenges.BTDIG_CHALLENGE_MESSAGE, exWithRetry.message)

        // HTTP 代理 / 无代理都走 clearnet 验证页快失败；SOCKS 仍走官方 onion 且保持挑战语义。
        val socks = java.net.Proxy(
            java.net.Proxy.Type.SOCKS,
            java.net.InetSocketAddress.createUnresolved("127.0.0.1", 9050),
        )
        val onionUrl = AtomicReference("")
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                BtdigSearch.search(socks, "Dune") { url ->
                    onionUrl.set(url)
                    challenge
                }
            }
        }
        assertTrue("SOCKS 仍走官方 onion", onionUrl.get().startsWith(BtdigRoute.ONION_BASE + "/search?"))
        assertTrue(onionUrl.get().contains(BtdigRoute.ONION_HOST))
        // 证明预算常量只收紧 clearnet：onion 常量为 13s / 17s。
        assertEquals(13L, SearchBudgetPolicy.clientTimeoutSec("btdig", socksProxy = true))
    }

    @Test
    fun f3_btdigPriorityLaunchOrder_onlyMovesBtdigToFront_andWiring() {
        val targets = listOf("animes", "nyaa", "btdig", "tpb", "clm")
        val original = targets.toList()
        val ordered = SearchBudgetPolicy.prioritizedLaunchOrder(targets)
        assertEquals(listOf("btdig", "animes", "nyaa", "tpb", "clm"), ordered)
        assertEquals("不得修改入参（来源状态 / 失败列表顺序不变）", original, targets)
        assertEquals("无 BTDig 时顺序完全不变", listOf("nyaa", "tpb"), SearchBudgetPolicy.prioritizedLaunchOrder(listOf("nyaa", "tpb")))
        assertEquals(emptyList<String>(), SearchBudgetPolicy.prioritizedLaunchOrder(emptyList()))
        assertEquals("不得增删来源", targets.toSet(), ordered.toSet())
        assertEquals(targets.size, ordered.size)

        // 接线：launchSearch 按优先顺序启动协程，但 targets 本身仍由 enabledIds / selectedIds 原顺序派生。
        val vm = mainSource("vm/MainViewModel.kt")
        assertTrue(vm.contains("import com.qiukkkk.btsearch.data.SearchBudgetPolicy"))
        assertTrue(vm.contains("SearchBudgetPolicy.prioritizedLaunchOrder(targets).forEach { id ->"))
        assertTrue(
            "批量重试全部失败源同样优先排队 BTDig（否则失败源多时仍会落入第二波）",
            vm.contains("SearchBudgetPolicy.prioritizedLaunchOrder(failedIds).forEach { id ->"),
        )
        assertTrue(vm.contains("val targets: List<String> = when {"))
        assertFalse("不得靠重排 targets 实现优先调度", vm.contains("val targets: List<String> = SearchBudgetPolicy"))
    }

    @Test
    fun f3_progressText_showsCompletedOverTotal_andWaitingSource() {
        fun st(id: String, label: String, state: SourceLoadState) = SourceStatus(id = id, label = label, state = state)

        val btdig = st("btdig", "BTDig", SourceLoadState.LOADING)
        val done20 = (1..20).map { st("ok$it", "源$it", SourceLoadState.OK) }
        val failed1 = st("bad", "坏源", SourceLoadState.ERROR)

        val statuses = done20 + failed1 + btdig
        assertEquals(21, SearchProgressPolicy.completedCount(statuses))
        assertEquals(22, SearchProgressPolicy.totalCount(statuses))
        val text = SearchProgressPolicy.progressText(statuses)
        assertEquals("已完成 21/22 个来源，等待 BTDig…", text)
        assertTrue("进度提示必须体现 N/M 源已完成", text.contains("21/22"))

        // 两个来源仍在加载时不点名等待单个来源。
        val twoLoading = done20 + st("clm", "磁力猫", SourceLoadState.LOADING) + btdig
        assertEquals("已完成 20/22 个来源…", SearchProgressPolicy.progressText(twoLoading))
        // 全部完成。
        assertEquals("已完成 22/22 个来源…", SearchProgressPolicy.progressText(done20 + failed1 + st("ok21", "源21", SourceLoadState.OK)))
        // 状态为空时回退启用源总数；总数也为 0 时显示搜索中占位。
        assertEquals("已完成 0/22 个来源…", SearchProgressPolicy.progressText(emptyList(), fallbackTotal = 22))
        assertEquals("搜索中…", SearchProgressPolicy.progressText(emptyList(), fallbackTotal = 0))
        // IDLE（取消后的来源）既不算完成也不算等待。
        val withIdle = done20 + st("idle", "已取消", SourceLoadState.IDLE) + btdig
        assertEquals(20, SearchProgressPolicy.completedCount(withIdle))
        assertEquals("已完成 20/22 个来源，等待 BTDig…", SearchProgressPolicy.progressText(withIdle))

        // 接线：有结果时进度条下方显示同一文案；骨架屏复用同一 helper（不再各写一份“搜索中”）。
        val screen = mainSource("ui/screens/SearchScreen.kt")
        assertTrue(screen.contains("text = SearchProgressPolicy.progressText(state.sourceStatuses),"))
        assertTrue(screen.contains("progressText = SearchProgressPolicy.progressText("))
        assertTrue(screen.contains("fallbackTotal = state.prefs.enabledSources.size,"))
        assertFalse("不得只显示“搜索中”而无 N/M 进度", screen.contains("text = \"搜索中…\""))
    }

    // ------------------------------------------------------------------
    // F2：流式到达保留首卡 + pendingNewCount + 点击置顶才应用
    // ------------------------------------------------------------------

    @Test
    fun f2_streamingAtTop_preservesFirstCard_andAccumulatesPending() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()

        // 第一波（约 3.0s，103 条量级）：首卡 = Dune 2021。
        val first = item("dune2021", "Dune 2021.1080p.BluRay.x265.BG Audio-P2pRipTeam.mkv", hashChar = '1')
        coordinator.markDirty()
        val v1 = coordinator.takeSnapshotVersion()
        val state1 = commitFrozenStreamResults(
            current = UiState(activeQuery = "Dune"),
            output = output(token, v1.generation, listOf(first)),
            coordinator = coordinator,
        )
        assertNotNull("首批结果应直接呈现", state1)
        assertEquals(listOf("dune2021"), state1!!.visibleItems.map { it.id })
        assertEquals(0, state1.pendingNewCount)

        // 第二波（约 5.5s，343 条量级）：新结果排在旧首卡前面（Dune Part Three 2026）。
        val newTop = item("dune-part-three", "Dune Part Three 2026 1080p HD h264- ETHEL", hashChar = '2')
        val extra = item("dune-extra", "Dune 2021 4K", hashChar = '3')
        coordinator.markDirty()
        val v2 = coordinator.takeSnapshotVersion()
        val latest2 = listOf(newTop, first, extra)
        val state2 = commitFrozenStreamResults(
            current = state1,
            output = output(token, v2.generation, latest2, totalPoolCount = 4),
            coordinator = coordinator,
        )!!
        // 首卡不被新结果顶替：visibleItems 完全冻结，顺序与身份都不变。
        assertEquals("置顶未拖动时首卡不得被替换", listOf("dune2021"), state2.visibleItems.map { it.id })
        assertEquals(first.canonicalKey(), state2.visibleItems.first().canonicalKey())
        assertEquals("新到结果条数应进入 pendingNewCount", 2, state2.pendingNewCount)
        // 新结果已并入 mergedPool / totalPoolCount（点击置顶后无需再请求）。
        assertEquals(listOf("dune-part-three", "dune2021", "dune-extra"), state2.mergedPool.map { it.id })
        assertEquals(4, state2.totalPoolCount)
        // 其它状态不被覆盖。
        assertEquals("Dune", state2.activeQuery)

        // 第三波再来一条：首卡仍不变，pendingNewCount 按「相对当前可见列表的新增总数」累计为 3。
        val third = item("dune-third", "Dune 2021 1080p REMUX", hashChar = '4')
        coordinator.markDirty()
        val v3 = coordinator.takeSnapshotVersion()
        val latest3 = listOf(newTop, first, third, extra)
        val state3 = commitFrozenStreamResults(
            current = state2,
            output = output(token, v3.generation, latest3),
            coordinator = coordinator,
        )!!
        assertEquals(listOf("dune2021"), state3.visibleItems.map { it.id })
        assertEquals(3, state3.pendingNewCount)

        // 用户点击「↑ 有 3 条新结果 · 点击置顶」→ applyPendingResults / 同步 rebuild：
        // 以最新 mergedPool 重建 visibleItems，首卡才换成最新排序的第一条，pending 归零。
        val applied = commitDerivedResults(state3.copy(pendingNewCount = 0), output(token, v3.generation, latest3), coordinator)!!
        assertEquals(listOf("dune-part-three", "dune2021", "dune-third", "dune-extra"), applied.visibleItems.map { it.id })
        assertEquals(newTop.canonicalKey(), applied.visibleItems.first().canonicalKey())
        assertEquals(0, applied.pendingNewCount)

        // 接线：VM 流式提交走冻结函数；SearchScreen 点击胶囊才调用 applyPendingResults。
        val vm = mainSource("vm/MainViewModel.kt")
        assertTrue(vm.contains("commitFrozenStreamResults(cur, computed, rebuildCoordinator) ?: cur"))
        assertFalse("流式提交不得再用直接替换 visibleItems 的旧函数", vm.contains("commitDerivedResults(cur, computed, rebuildCoordinator) ?: cur"))
        assertTrue(vm.contains("fun applyPendingResults()"))
        assertTrue(vm.contains("_state.update { s -> rebuild(s.copy(pendingNewCount = 0)) }"))
    }

    @Test
    fun f2_emptyListFirstResult_appliesImmediately_andStaleOutputIsDropped() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val a = item("a", "Alpha", hashChar = 'a')
        val b = item("b", "Beta", hashChar = 'b')

        // 列表为空（新搜索 / 首批结果）：直接呈现，无 pending。
        coordinator.markDirty()
        val v1 = coordinator.takeSnapshotVersion()
        val out1 = output(token, v1.generation, listOf(a, b))
        val state = commitFrozenStreamResults(UiState(activeQuery = "q"), out1, coordinator)!!
        assertEquals(listOf("a", "b"), state.visibleItems.map { it.id })
        assertEquals(0, state.pendingNewCount)

        // 过期 token / generation 的输出不得提交（防止旧搜索回写）。
        val staleToken = output(999L, v1.generation, listOf(item("old", "Old", hashChar = 'f')))
        assertNull(commitFrozenStreamResults(state, staleToken, coordinator))
        coordinator.markDirty()
        val v2 = coordinator.takeSnapshotVersion()
        val staleGen = output(token, v2.generation - 1, listOf(item("old", "Old", hashChar = 'f')))
        assertNull(commitFrozenStreamResults(state, staleGen, coordinator))

        // 新搜索重置后 visibleItems 空 → 再次直接呈现首批。
        coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val v3 = coordinator.takeSnapshotVersion()
        val fresh = commitFrozenStreamResults(
            current = UiState(activeQuery = "q2", visibleItems = emptyList(), pendingNewCount = 0),
            output = output(coordinator.currentToken(), v3.generation, listOf(item("c", "Gamma", hashChar = 'c'))),
            coordinator = coordinator,
        )!!
        assertEquals(listOf("c"), fresh.visibleItems.map { it.id })
        assertEquals(0, fresh.pendingNewCount)
    }

    @Test
    fun f2_scrolledDownFreezeAndSelectionPruning_unchanged() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val x = item("x", "X", hashChar = '1')
        val y = item("y", "Y", hashChar = '2')
        val z = item("z", "Z", hashChar = '3')
        val gone = item("gone", "Gone", hashChar = '9')

        // 用户已下滑：当前可见 [y, x]（顺序/锚点固定），勾选了 x 与一个不再可见的 got。
        val scrolled = UiState(
            activeQuery = "Dune",
            visibleItems = listOf(y, x),
            mergedPool = listOf(y, x),
            selectedKeys = setOf(x.canonicalKey(), gone.canonicalKey()),
        )
        coordinator.markDirty()
        val v = coordinator.takeSnapshotVersion()
        // 新结果 z 排在头部且 x/y 顺序变化 —— 冻结期间不得改动 visibleItems。
        val out = output(token, v.generation, listOf(z, x, y), totalPoolCount = 5)
        val next = commitFrozenStreamResults(scrolled, out, coordinator)!!
        assertEquals("已下滑时的冻结行为不变：可见项与顺序保持", listOf("y", "x"), next.visibleItems.map { it.id })
        assertEquals("新结果累计到 pendingNewCount", 1, next.pendingNewCount)
        assertEquals(listOf("z", "x", "y"), next.mergedPool.map { it.id })
        assertEquals(5, next.totalPoolCount)
        // 勾选按冻结后的可见项裁剪：x 保留，已不可见的 gone 被移除。
        assertEquals(setOf(x.canonicalKey()), next.selectedKeys)
        assertEquals("不应改动 favorites/history 等其它状态", scrolled.favorites, next.favorites)
    }

    @Test
    fun f2_searchScreenReusesSingleTopCapsule_andAppliesPendingOnlyOnClick() {
        val screen = mainSource("ui/screens/SearchScreen.kt")
        // 文案精确匹配需求；只出现一处（不重复提示）。
        val pillText = "text = \"↑ 有 \$count 条新结果 · 点击置顶\""
        assertEquals("置顶胶囊文案只能定义一次", 1, Regex(Regex.escape(pillText)).findAll(screen).count())
        assertTrue(screen.contains(pillText))
        assertFalse("不得再引入第二套“新增 N 条”提示文案", screen.contains("新增 \$count 条结果"))
        assertFalse(screen.contains("新增 N 条结果"))

        // 唯一悬浮位置：回顶按钮与置顶胶囊互斥（pending 时不再渲染回顶圆钮）。
        assertTrue(screen.contains("val pendingPillVisible = hasResultsState && hasPendingNew && state.selectedKeys.isEmpty()"))
        assertTrue(screen.contains("val backToTopVisible = hasResultsState && showBackToTop && state.selectedKeys.isEmpty() && !hasPendingNew"))
        assertTrue(screen.contains("val floatingTopVisible = pendingPillVisible || backToTopVisible"))
        assertFalse("不得再保留旧的第二个回顶可见性分支", screen.contains("else if (backToTopVisible)"))

        // 胶囊点击才应用 pending 并回顶；applyPendingResults 只在胶囊点击处理中调用一次。
        val onApplyBlock = screen.substringAfter("val onApplyPendingClick: () -> Unit = {").substringBefore("val onBackToTopClick")
        assertTrue(onApplyBlock.contains("viewModel.applyPendingResults()"))
        assertTrue(onApplyBlock.contains("listState.animateScrollToItem(0)") && onApplyBlock.contains("listState.scrollToItem(0)"))
        assertEquals("applyPendingResults 只能由置顶胶囊点击触发", 1, Regex("viewModel\\.applyPendingResults\\(\\)").findAll(screen).count())
        // 旧的「未拖动时强制 scrollToItem(0,0)」不再作为流式替换手段：列表可见项冻结后无需滚动拉回。
        val vm = mainSource("vm/MainViewModel.kt")
        assertTrue("VM 不得在来源到达时自动清 pending 并覆盖可见项", !vm.contains("commitDerivedResults(cur, computed"))
        // 回顶按钮仍存在（无 pending 时复用旧 UI）。
        assertTrue(screen.contains("private fun BackToTopButton("))
        assertTrue(screen.contains("BackToTopButton(onClick = onBackToTopClick)"))
        assertTrue(screen.contains("NewResultsPill(count = state.pendingNewCount, onClick = onApplyPendingClick)"))
        // 唯一置顶胶囊：1 处定义 + 2 处调用（有动画 / 系统关闭动画两条渲染分支），无第三处。
        assertEquals(3, Regex("NewResultsPill\\(").findAll(screen).count())
        // 原有回顶按钮同样只保留 1 处定义 + 2 处调用，且都被 !hasPendingNew / else 分支包住。
        assertEquals(3, Regex("BackToTopButton\\(").findAll(screen).count())
    }
}
