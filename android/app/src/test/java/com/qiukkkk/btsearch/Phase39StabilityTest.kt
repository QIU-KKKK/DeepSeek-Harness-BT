package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.ui.screens.SearchProgressPolicy
import com.qiukkkk.btsearch.vm.RetryBatchPolicy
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
 * F1 失败源原因归类为短中文（不泄露 IP / 端口 / 原始英文异常，保留 429/503/504 与重试语义）；
 * F2 流式到达原位刷新、追加新卡，重试不提前重排，全部完成后按最终排序展示；
 * F3 搜索进度显示「N/M 个来源已完成」。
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
    fun wrappedNetworkCausesKeepTypedReasonsWithoutLeakingMessages() {
        val cases = listOf(
            UnknownHostException() to NetworkPolicy.NETWORK_UNAVAILABLE_MESSAGE,
            SSLHandshakeException("dns.example:443") to NetworkPolicy.TLS_FAILED_MESSAGE,
            java.security.cert.CertPathValidatorException() to NetworkPolicy.CERTIFICATE_FAILED_MESSAGE,
            SocketTimeoutException("tls.example:443") to NetworkPolicy.CONNECT_FAILED_MESSAGE,
            IOException("Unable to resolve host private.example") to NetworkPolicy.NETWORK_UNAVAILABLE_MESSAGE,
            IOException("certificate expired") to NetworkPolicy.TLS_FAILED_MESSAGE,
            IOException("read timed out") to NetworkPolicy.CONNECT_FAILED_MESSAGE,
        )
        for ((cause, expected) in cases) {
            val wrapped = IllegalStateException("private.example:443", IOException("transport", cause))
            assertEquals(expected, NetworkPolicy.friendlyExceptionMessage(wrapped))
            val proxied = if (expected == NetworkPolicy.CONNECT_FAILED_MESSAGE) NetworkPolicy.PROXY_UNAVAILABLE_MESSAGE else expected
            assertEquals(proxied, NetworkPolicy.friendlyExceptionMessage(wrapped, proxyConfigured = true))
        }
        val a = IOException("private.example:443")
        val b = IOException("private.example:80", a)
        a.initCause(b)
        assertEquals(NetworkPolicy.FAILED_MESSAGE, NetworkPolicy.friendlyExceptionMessage(a))
    }

    @Test
    fun certificateCausesOutrankHandshakeAndRemainSafeOnReclassification() {
        for (cause in listOf(
            java.security.cert.CertificateExpiredException("private.example:443"),
            java.security.cert.CertPathValidatorException("private.example:443"),
        )) {
            val handshake = SSLHandshakeException("handshake failed").apply { initCause(cause) }
            val result = NetworkPolicy.friendlyExceptionMessage(IOException("transport", handshake), true)
            assertEquals("证书校验失败", result)
            assertEquals(result, NetworkPolicy.friendlyExceptionMessage(IOException(result)))
        }
        assertEquals("安全连接失败", NetworkPolicy.friendlyExceptionMessage(SSLHandshakeException("protocol mismatch")))
    }

    @Test
    fun httpErrorsKeepOnlyStatusAndNeverRetryOrdinaryCodes() {
        for (code in listOf(400, 403, 404, 500, 502, 599)) {
            val raw = "HTTP/1.1 $code Service Unavailable https://private.example:443"
            assertNull(NetworkPolicy.retryableStatusOf(raw))
            val reason = NetworkPolicy.friendlyExceptionMessage(IOException(raw))
            assertEquals("请求失败（HTTP $code）", reason)
            assertEquals(reason, NetworkPolicy.friendlyExceptionMessage(IOException(reason)))
            assertEquals(reason, NetworkPolicy.friendlyExceptionMessage(IOException("transport", IOException(raw))))
            assertFalse(NetworkPolicy.isRetryableMessage(reason))
        }
    }

    @Test
    fun wrappedCausesDoNotEnableAdditionalRequests() = runBlocking {
        val wrapped = IOException("transport", SSLException("HTTP 503 private.example"))
        var attempts = 0
        val failure = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 0L) {
                attempts++
                throw wrapped
            }
        }.exceptionOrNull()
        assertTrue(failure === wrapped)
        assertEquals(1, attempts)
        assertEquals(NetworkPolicy.TLS_FAILED_MESSAGE, NetworkPolicy.friendlyExceptionMessage(failure))
    }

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
        assertEquals("请求失败（HTTP 500）", NetworkPolicy.friendlyExceptionMessage(cases[10].second))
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
            "SOCKS 代理仅允许本机回环地址（127.0.0.1 / ::1 / localhost）"
        )
        val classified = NetworkPolicy.friendlyExceptionMessage(loopbackOnly)
        assertEquals("代理不可用", classified)
        assertNoLeak("loopback-socks", classified)
        // 未配置代理的同样连接异常仍是「连接失败或超时」。
        assertEquals("连接失败或超时", NetworkPolicy.friendlyExceptionMessage(deadSocks, proxyConfigured = false))
    }

    @Test
    fun f1_rateLimitUnavailableAndDomainMessages_keepExistingSemantics() {
        // 429 / 503 / 504 统一为友好文案（含状态码数字）。
        assertEquals(
            NetworkPolicy.RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP 429")),
        )
        assertEquals(
            NetworkPolicy.RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP Error 429: Too Many Requests")),
        )
        assertEquals(
            NetworkPolicy.RATE_LIMIT_MESSAGE,
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("触发限流（429）")),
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
        // 既有中文领域文案原样保留（不误伤解析器 / 镜像错误）。
        for (domain in listOf(
            "请求超时",
            "BitSearch 返回异常页面",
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
            "BitSearch 返回异常页面",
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
            IllegalStateException("BitSearch 返回异常页面"),
            IllegalStateException("BitSearch 返回非 JSON"),
        )
        for (e in samples) {
            val once = NetworkPolicy.friendlyExceptionMessage(e)
            assertEquals("归类必须幂等：$once", once, NetworkPolicy.friendlyExceptionMessage(IllegalStateException(once)))
        }

        // 接线：搜索失败与健康探测失败都必须走异常归类，Log 也仅可记录异常类型。
        val vm = mainSource("vm/MainViewModel.kt")
        assertTrue(vm.contains("import android.util.Log"))
        assertTrue(vm.contains("error = NetworkPolicy.friendlyExceptionMessage("))
        assertTrue(vm.contains("proxyConfigured = BtRepository.parseProxy(proxyUrl) != null"))
        assertTrue(vm.contains("Log.w(LOG_TAG, \"source \$sourceId failed: \${e.javaClass.name}\")"))
        assertFalse(vm.lineSequence().any { "Log.w(" in it && ("e.message" in it || ", e)" in it) })
        assertFalse("不得再把原始 e.message 写进来源错误", Regex("error\\s*=\\s*e\\.message").containsMatchIn(vm))
        assertFalse("不得再把 e.javaClass.simpleName 写进用户可见字段", vm.contains("e.javaClass.simpleName"))

        val repo = mainSource("data/BtRepository.kt")
        assertTrue(repo.contains("import android.util.Log"))
        assertTrue(repo.contains("detail = NetworkPolicy.friendlyExceptionMessage("))
        assertTrue(repo.contains("Log.w(HEALTH_LOG_TAG, \"health probe \${meta.id} failed: \${e.javaClass.name}\")"))
        assertFalse(repo.lineSequence().any { "Log.w(" in it && ("e.message" in it || ", e)" in it) })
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
    // F3：搜索进度 N/M
    // ------------------------------------------------------------------

    @Test
    fun f3_progressText_showsCompletedOverTotal_andWaitingSource() {
        fun st(id: String, label: String, state: SourceLoadState) = SourceStatus(id = id, label = label, state = state)

        val waiting = st("bitsearch", "BitSearch", SourceLoadState.LOADING)
        val done19 = (1..19).map { st("ok$it", "源$it", SourceLoadState.OK) }
        val failed1 = st("bad", "坏源", SourceLoadState.ERROR)

        val statuses = done19 + failed1 + waiting
        assertEquals(20, SearchProgressPolicy.completedCount(statuses))
        assertEquals(21, SearchProgressPolicy.totalCount(statuses))
        val text = SearchProgressPolicy.progressText(statuses)
        assertEquals("已完成 20/21 个来源，1 个失败，等待 BitSearch…", text)
        assertTrue("进度提示必须体现 N/M 源已完成", text.contains("20/21"))

        // 两个来源仍在加载时不点名等待单个来源。
        val twoLoading = done19 + st("clm", "磁力猫", SourceLoadState.LOADING) + waiting
        assertEquals("已完成 19/21 个来源…", SearchProgressPolicy.progressText(twoLoading))
        // 全部完成。
        assertEquals("已完成 21/21 个来源，1 个失败…", SearchProgressPolicy.progressText(done19 + failed1 + st("ok20", "源20", SourceLoadState.OK)))
        // 状态为空时回退启用源总数；总数也为 0 时显示搜索中占位。
        assertEquals("已完成 0/21 个来源…", SearchProgressPolicy.progressText(emptyList(), fallbackTotal = 21))
        assertEquals("搜索中…", SearchProgressPolicy.progressText(emptyList(), fallbackTotal = 0))
        // IDLE（取消后的来源）既不算完成也不算等待。
        val withIdle = done19 + st("idle", "已取消", SourceLoadState.IDLE) + waiting
        assertEquals(19, SearchProgressPolicy.completedCount(withIdle))
        assertEquals("已完成 19/20 个来源，等待 BitSearch…", SearchProgressPolicy.progressText(withIdle))

        // 接线：有结果时进度条下方显示同一文案；骨架屏复用同一 helper（不再各写一份“搜索中”）。
        val screen = mainSource("ui/screens/SearchScreen.kt")
        assertTrue(screen.contains("text = SearchProgressPolicy.progressText("))
        assertEquals(2, screen.split("retryingIds = state.retryFallbacks.keys,").size - 1)
        assertTrue(screen.contains("progressText = SearchProgressPolicy.progressText("))
        assertTrue(screen.contains("fallbackTotal = state.prefs.enabledSources.size,"))
        assertFalse("不得只显示“搜索中”而无 N/M 进度", screen.contains("text = \"搜索中…\""))
    }

    // ------------------------------------------------------------------
    @Test
    fun retryProgress_ignoresStoppedAndSettledRetries_andReportsRemainingFailures() {
        val idle = SourceStatus("idle", "已停止", SourceLoadState.IDLE)
        val ok = SourceStatus("ok", "成功", SourceLoadState.OK)
        val a = SourceStatus("a", "来源甲", SourceLoadState.ERROR)
        val b = SourceStatus("b", "来源乙", SourceLoadState.ERROR)
        val c = SourceStatus("c", "来源丙", SourceLoadState.ERROR)
        val statuses = listOf(idle, ok, a, b, c)
        val retry = UiState(sourceStatuses = statuses).withRetryStatuses(
            RetryBatchPolicy.markLoading(statuses, listOf("a", "b"))
        )
        fun progress(s: UiState) = SearchProgressPolicy.progressText(
            s.sourceStatuses, fallbackTotal = 21, retryingIds = s.retryFallbacks.keys
        )
        assertEquals("已完成 2/4 个来源，1 个失败，正在重试 2 个来源…", progress(retry))
        val partial = retry.withCompletedSource("a", retry.sourceStatuses.map {
            if (it.id == "a") it.copy(state = SourceLoadState.OK) else it
        })
        assertEquals("已完成 3/4 个来源，1 个失败，正在重试 来源乙…", progress(partial))
        val stopped = partial.afterSearchStop(false) { it }
        assertEquals("已完成 4/4 个来源，2 个失败…", progress(stopped))
        assertEquals(0, SearchProgressPolicy.totalCount(listOf(idle), fallbackTotal = 21))
        assertEquals("搜索已停止", SearchProgressPolicy.progressText(listOf(idle)))
    }

    // F2（阶段107 更新）：流式到达保留已有首卡与原顺序，新来源批次追加在后面，
    // 不冻结、不累计 pendingNewCount、不提示点击置顶；整轮完成后应用最终排序。
    // ------------------------------------------------------------------

    @Test
    fun f2_streamingAppendsNewResultsBehind_andKeepsFirstCardWithoutPendingPill() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val loadingStatuses = listOf(SourceStatus(id = "nyaa", label = "Nyaa", state = SourceLoadState.LOADING))

        // 第一波（约 3.0s，103 条量级）：首卡 = Dune 2021。
        val first = item("dune2021", "Dune 2021.1080p.BluRay.x265.BG Audio-P2pRipTeam.mkv", hashChar = '1')
        coordinator.markDirty()
        val v1 = coordinator.takeSnapshotVersion()
        val state1 = commitFrozenStreamResults(
            current = UiState(activeQuery = "Dune", sourceStatuses = loadingStatuses),
            output = output(token, v1.generation, listOf(first)),
            coordinator = coordinator,
        )
        assertNotNull("首批结果应直接呈现", state1)
        assertEquals(listOf("dune2021"), state1!!.visibleItems.map { it.id })
        assertEquals(0, state1.pendingNewCount)

        // 第二波（约 5.5s，343 条量级）：排序后新结果排在旧首卡前面（Dune Part Three 2026）。
        val newTop = item("dune-part-three", "Dune Part Three 2026 1080p HD h264- ETHEL", hashChar = '2')
        val extra = item("dune-extra", "Dune 2021 4K", hashChar = '3')
        coordinator.markDirty()
        val v2 = coordinator.takeSnapshotVersion()
        val latest2 = listOf(newTop, first, extra)
        val state2 = commitFrozenStreamResults(
            current = state1.copy(sourceStatuses = loadingStatuses),
            output = output(token, v2.generation, latest2, totalPoolCount = 4),
            coordinator = coordinator,
        )!!
        // 已有首卡保持原位，新到批次按 output 顺序追加在后面；不冻结、不产生待点击置顶计数。
        assertEquals(listOf("dune2021", "dune-part-three", "dune-extra"), state2.visibleItems.map { it.id })
        assertEquals(first.canonicalKey(), state2.visibleItems.first().canonicalKey())
        assertEquals("追加式流式不再累计点击置顶计数", 0, state2.pendingNewCount)
        // 新结果已并入 mergedPool / totalPoolCount。
        assertEquals(listOf("dune-part-three", "dune2021", "dune-extra"), state2.mergedPool.map { it.id })
        assertEquals(4, state2.totalPoolCount)
        assertEquals("Dune", state2.activeQuery)

        // 第三波再来一条：已有 [first, newTop, extra] 顺序不变，新条目追加到最后。
        val third = item("dune-third", "Dune 2021 1080p REMUX", hashChar = '4')
        coordinator.markDirty()
        val v3 = coordinator.takeSnapshotVersion()
        val latest3 = listOf(newTop, first, third, extra)
        val state3 = commitFrozenStreamResults(
            current = state2.copy(sourceStatuses = loadingStatuses),
            output = output(token, v3.generation, latest3),
            coordinator = coordinator,
        )!!
        assertEquals(listOf("dune2021", "dune-part-three", "dune-extra", "dune-third"), state3.visibleItems.map { it.id })
        assertEquals(0, state3.pendingNewCount)

        // 最后一个来源完成（isLoading=false）：直接应用最终排序结果，首卡才换成最新排序第一。
        val doneStatuses = listOf(SourceStatus(id = "nyaa", label = "Nyaa", state = SourceLoadState.OK))
        val stateDone = state3.copy(sourceStatuses = doneStatuses)
        val completed = commitFrozenStreamResults(stateDone, output(token, v3.generation, latest3), coordinator)!!
        assertEquals(listOf("dune-part-three", "dune2021", "dune-third", "dune-extra"), completed.visibleItems.map { it.id })
        assertEquals(newTop.canonicalKey(), completed.visibleItems.first().canonicalKey())
        assertEquals(0, completed.pendingNewCount)

        // 接线：VM 流式提交走该函数；不再用同步 replace 的旧函数。
        val vm = mainSource("vm/MainViewModel.kt")
        assertTrue(vm.contains("commitFrozenStreamResults(cur, computed, rebuildCoordinator) ?: cur"))
        assertFalse("流式提交不得再用直接替换 visibleItems 的旧函数", vm.contains("commitDerivedResults(cur, computed, rebuildCoordinator) ?: cur"))
        assertTrue(vm.contains("fun applyPendingResults()"))
    }

    @Test
    fun retryDuringStream_keepsArrivalOrderAndSelection_untilLastSourceFinishes() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val version = coordinator.takeSnapshotVersion()
        val first = item("early", "Early", hashChar = '1')
        val top = item("top", "Top", hashChar = '2')
        val slow = SourceStatus("slow", "Slow", SourceLoadState.LOADING)
        val failed = SourceStatus("nyaa", "Nyaa", SourceLoadState.ERROR)
        val state = UiState(
            sourceStatuses = listOf(slow, failed),
            visibleItems = listOf(first, top),
            mergedPool = listOf(top, first),
            selectedKeys = setOf(first.canonicalKey()),
            pendingNewCount = 3,
        )
        val loading = RetryBatchPolicy.markLoading(state.sourceStatuses, listOf(failed.id))
        val retry = state.withRetryStatuses(loading)
        assertEquals(state.copy(sourceStatuses = loading, pendingNewCount = 0, retryFallbacks = mapOf(failed.id to failed)), retry)
        assertTrue(retry.sourceStatuses.all { it.state == SourceLoadState.LOADING })
        val incoming = item("late", "Late", hashChar = '3')
        val result = output(token, version.generation, listOf(top, incoming, first))
        val partial = commitFrozenStreamResults(retry, result, coordinator)!!
        assertEquals(listOf(first, top, incoming), partial.visibleItems)
        assertEquals(state.selectedKeys, partial.selectedKeys)
        val done = partial.withCompletedSource(failed.id, loading.map { it.copy(state = SourceLoadState.OK) })
        assertEquals(result.visibleItems, commitFrozenStreamResults(done, result, coordinator)!!.visibleItems)
    }

    @Test
    fun streaming_refreshesMergedMetadataInPlace_andPrunesFilteredRowsAndSelection() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val version = coordinator.takeSnapshotVersion()
        val first = item("a", "First", hashChar = '1').copy(seeders = 1)
        val other = item("b", "Other", hashChar = '2')
        val removed = item("removed", "Filtered", hashChar = '3')
        val newTop = item("new", "Added", hashChar = '4')
        val richer = first.copy(id = "a2", source = "bitsearch", seeders = 30, torrent = "https://example.org/file.torrent")
        val merged = HashAndFormat.mergeAndDedupe(listOf(first, richer)).single()
        val state = UiState(
            sourceStatuses = listOf(SourceStatus("slow", "Slow", SourceLoadState.LOADING)),
            visibleItems = listOf(first, removed, other),
            selectedKeys = setOf(first.canonicalKey(), removed.canonicalKey()),
        )
        val latest = output(token, version.generation, listOf(newTop, other, merged))
            .copy(mergedPool = listOf(newTop, other, merged, removed), totalPoolCount = 5)
        val next = commitFrozenStreamResults(state, latest, coordinator)!!
        assertEquals(listOf(merged, other, newTop), next.visibleItems)
        assertEquals(30, next.visibleItems.first().seeders)
        assertEquals(richer.torrent, next.visibleItems.first().torrent)
        assertEquals(setOf("nyaa", "bitsearch"), next.visibleItems.first().sources.toSet())
        assertEquals(setOf(first.canonicalKey()), next.selectedKeys)
        assertEquals(latest.mergedPool, next.mergedPool)
        val empty = commitFrozenStreamResults(next, latest.copy(visibleItems = emptyList()), coordinator)!!
        assertTrue(empty.visibleItems.isEmpty())
        assertTrue(empty.selectedKeys.isEmpty())
    }

    @Test
    fun streaming_keepsHashlessDuplicateRowsAndAppendsNewOccurrencesInBatchOrder() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val version = coordinator.takeSnapshotVersion()
        val first = item("same", "One")
        val second = item("same", "Two")
        val third = item("same", "Three")
        val other = item("other", "Other")
        val fresh = item("fresh", "Fresh")
        val state = UiState(
            sourceStatuses = listOf(SourceStatus("slow", "Slow", SourceLoadState.LOADING)),
            visibleItems = listOf(first, other, second),
        )
        val updated = first.copy(seeders = 9)
        val latest = output(token, version.generation, listOf(fresh, updated, second, third, other))
        val next = commitFrozenStreamResults(state, latest, coordinator)!!
        assertEquals(listOf(updated, other, second, fresh, third), next.visibleItems)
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
    fun f2_scrolledDownAppendAndSelectionPruning_unchanged() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val x = item("x", "X", hashChar = '1')
        val y = item("y", "Y", hashChar = '2')
        val z = item("z", "Z", hashChar = '3')
        val gone = item("gone", "Gone", hashChar = '9')
        val loadingStatuses = listOf(SourceStatus(id = "nyaa", label = "Nyaa", state = SourceLoadState.LOADING))

        // 用户已下滑：当前可见 [y, x]（顺序/锚点固定），勾选了 x 与一个不再可见的 got。
        val scrolled = UiState(
            activeQuery = "Dune",
            sourceStatuses = loadingStatuses,
            visibleItems = listOf(y, x),
            mergedPool = listOf(y, x),
            selectedKeys = setOf(x.canonicalKey(), gone.canonicalKey()),
        )
        coordinator.markDirty()
        val v = coordinator.takeSnapshotVersion()
        // 新结果 z 在最新排序中排在最前——流式追加期间不插到前面：已可见的 [y, x] 保持原位，z 追加在后面。
        val out = output(token, v.generation, listOf(z, x, y), totalPoolCount = 5)
        val next = commitFrozenStreamResults(scrolled, out, coordinator)!!
        assertEquals("已下滑时已有可见项顺序保持，新结果追加在后面", listOf("y", "x", "z"), next.visibleItems.map { it.id })
        assertEquals("追加式流式不再累计点击置顶计数", 0, next.pendingNewCount)
        assertEquals(listOf("z", "x", "y"), next.mergedPool.map { it.id })
        assertEquals(5, next.totalPoolCount)
        // 勾选按合并后的可见项裁剪：x 保留，已不可见的 gone 被移除。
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
    @Test
    fun phase96RejectsUntrustedSuffix() {
        for (raw in listOf("BitSearch 返回错误：private-detail", "验证失败 private-detail")) {
            assertEquals(NetworkPolicy.FAILED_MESSAGE, NetworkPolicy.friendlyExceptionMessage(IllegalStateException(raw)))
        }
    }
}
