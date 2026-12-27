package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.NetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * 阶段 15：NetworkPolicy 纯逻辑测试。
 * - isRetryableMessage / retryableStatusOf：429/503/504 与等价措辞可重试；普通 4xx/5xx、超时、解析、空白不可重试；
 * - friendlyMessage：区分 429/503/504，BTDig 专门文案，其他原样保留，幂等，空白兜底；
 * - withOneRetry：只重试一次、退避时长、可重试/不可重试/成功分支、取消（退避中 / block 中 / 直接抛 CancellationException）。
 * 退避用 runTest 虚拟时间验证，无需真实等待；另有一条真实时间取消测试确保 delay 真的可被取消。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NetworkPolicyTest {

    // ---------- 常量 ----------

    @Test
    fun retryBackoffConstant_is400ms() {
        assertEquals(400L, NetworkPolicy.RETRY_BACKOFF_MS)
    }

    // ---------- isRetryableMessage / retryableStatusOf 矩阵 ----------

    @Test
    fun isRetryableMessage_recognizes429Variants_asRateLimit() {
        val samples = listOf(
            "HTTP 429",
            "HTTP Error 429",
            "HTTPError: 429",
            "HTTP/1.1 429 Too Many Requests",
            "HTTP/2 429",
            "  http 429  ",
            "429 Too Many Requests",
            "rate limit exceeded",
            "Rate-Limit",
            "rate_limit",
            "rate limited",
            "too many requests",
            "请求过于频繁",
            "触发限流（429）",
            "触发限流",
            "BTDig 触发限流（429），请稍后重试",
        )
        for (msg in samples) {
            assertTrue("应识别为可重试 429：$msg", NetworkPolicy.isRetryableMessage(msg))
            assertEquals("应为 429：$msg", 429, NetworkPolicy.retryableStatusOf(msg))
        }
    }

    @Test
    fun isRetryableMessage_recognizes503And504Variants() {
        val samples = mapOf(
            "HTTP 503" to 503,
            "HTTP 504" to 504,
            "HTTP 503 Service Unavailable" to 503,
            "HTTP Error 503: Service Unavailable" to 503,
            "HTTP/1.1 503 Service Unavailable" to 503,
            "HTTP/2 504 Gateway Timeout" to 504,
            "HTTP Error 504: Gateway Timeout" to 504,
            "HTTP 504 Gateway Timeout" to 504,
            "503 Service Unavailable" to 503,
            "504 Gateway Timeout" to 504,
            "Service Unavailable" to 503,
            "service_unavailable" to 503,
            "temporarily unavailable" to 503,
            "服务暂不可用（HTTP 503），请稍后重试" to 503,
            "服务暂不可用（HTTP 504），请稍后重试" to 504,
            "服务暂不可用" to 503,
        )
        for ((msg, expected) in samples) {
            assertTrue("应识别为可重试：$msg", NetworkPolicy.isRetryableMessage(msg))
            assertEquals("状态码应为 $expected：$msg", expected, NetworkPolicy.retryableStatusOf(msg))
        }
    }

    @Test
    fun isRetryableMessage_rejectsPlainErrorsTimeoutsParseErrorsAndBlank() {
        val samples = listOf(
            "HTTP 500",
            "HTTP 502",
            "HTTP 404",
            "HTTP 403",
            "HTTP 401",
            "HTTP 400",
            "HTTP 501",
            "HTTP 418",
            "请求超时",
            "timeout",
            "Timeout",
            "Request timeout",
            "Read timed out",
            "SocketTimeoutException",
            "Gateway Timeout",
            "解析失败",
            "JSON parse error",
            "Unexpected token < in JSON at position 0",
            "TokyoTosho 返回非 RSS 页面",
            "HTTP 返回内容无效",
            "无可用镜像",
            "Failed to connect to example.com/1.2.3.4:443",
            "",
            "   ",
            "\n\t",
        )
        for (msg in samples) {
            assertFalse("不应重试：[$msg]", NetworkPolicy.isRetryableMessage(msg))
            assertNull("状态码应为 null：[$msg]", NetworkPolicy.retryableStatusOf(msg))
        }
        assertFalse(NetworkPolicy.isRetryableMessage(null))
        assertNull(NetworkPolicy.retryableStatusOf(null))
    }

    @Test
    fun explicitHttpStatusWinsOverWording_soPlain500And502AreNotRetried() {
        // 显式状态码优先：即便附带 unavailable / rate limit 字样，普通 4xx/5xx 也不重试。
        assertFalse(NetworkPolicy.isRetryableMessage("HTTP 500 Service Unavailable"))
        assertFalse(NetworkPolicy.isRetryableMessage("HTTP 502 Service Unavailable"))
        assertFalse(NetworkPolicy.isRetryableMessage("HTTP 502 rate limit"))
        assertFalse(NetworkPolicy.isRetryableMessage("HTTP 404 Too Many Requests"))
        assertFalse(NetworkPolicy.isRetryableMessage("HTTP 403 temporarily unavailable"))
        // 但显式 429/503/504 即使同时带 timeout 字样仍应重试（只有纯超时才不重试）。
        assertEquals(504, NetworkPolicy.retryableStatusOf("HTTP 504 Gateway Timeout"))
        assertEquals(503, NetworkPolicy.retryableStatusOf("timeout after HTTP 503"))
        assertEquals(429, NetworkPolicy.retryableStatusOf("HTTP 429 after read timed out"))
        assertTrue(NetworkPolicy.isRetryableMessage("timeout after HTTP 503"))
    }

    // ---------- friendlyMessage ----------

    @Test
    fun friendlyMessage_maps429And503And504_andPreservesActualStatusNumber() {
        assertEquals(
            "服务限流（HTTP 429），请稍后重试",
            NetworkPolicy.friendlyMessage("HTTP 429"),
        )
        assertEquals(
            "服务限流（HTTP 429），请稍后重试",
            NetworkPolicy.friendlyMessage("HTTP Error 429: Too Many Requests"),
        )
        assertEquals(
            "服务限流（HTTP 429），请稍后重试",
            NetworkPolicy.friendlyMessage("rate limit exceeded"),
        )
        assertEquals(
            "服务暂不可用（HTTP 503），请稍后重试",
            NetworkPolicy.friendlyMessage("HTTP 503"),
        )
        assertEquals(
            "服务暂不可用（HTTP 504），请稍后重试",
            NetworkPolicy.friendlyMessage("HTTP 504"),
        )
        assertEquals(
            "服务暂不可用（HTTP 504），请稍后重试",
            NetworkPolicy.friendlyMessage("HTTP Error 504: Gateway Timeout"),
        )
        assertEquals(
            "服务暂不可用（HTTP 503），请稍后重试",
            NetworkPolicy.friendlyMessage("Service Unavailable"),
        )
    }

    @Test
    fun friendlyMessage_keepsBtdigSpecificRateLimitWording() {
        val expected = "BTDig 触发限流（429），请稍后重试"
        assertEquals(expected, NetworkPolicy.friendlyMessage("BTDig 触发限流（429）"))
        assertEquals(expected, NetworkPolicy.friendlyMessage("BTDig 触发限流（429），请稍后重试"))
        assertEquals(expected, NetworkPolicy.friendlyMessage("btdig HTTP 429"))
        assertEquals(expected, NetworkPolicy.friendlyMessage("触发限流（429）"))
        assertEquals(expected, NetworkPolicy.friendlyMessage("btdig 搜索触发限流"))
        // 不含 btdig / 触发限流的 429 走通用限流文案，不能被误标成 BTDig。
        assertEquals(
            "服务限流（HTTP 429），请稍后重试",
            NetworkPolicy.friendlyMessage("HTTP 429 Too Many Requests"),
        )
    }

    @Test
    fun friendlyMessage_preservesOtherErrorsTrimmedAndFallsBackOnBlank() {
        assertEquals(
            "TokyoTosho 返回非 RSS 页面",
            NetworkPolicy.friendlyMessage("  TokyoTosho 返回非 RSS 页面  "),
        )
        assertEquals("HTTP 500", NetworkPolicy.friendlyMessage("HTTP 500"))
        assertEquals("HTTP 502 Bad Gateway", NetworkPolicy.friendlyMessage(" HTTP 502 Bad Gateway "))
        assertEquals("请求超时", NetworkPolicy.friendlyMessage("请求超时"))
        assertEquals("timeout", NetworkPolicy.friendlyMessage(" timeout "))
        assertEquals("SocketTimeoutException", NetworkPolicy.friendlyMessage("SocketTimeoutException"))

        val fallback = NetworkPolicy.FALLBACK_MESSAGE
        assertTrue("兜底文案不能为空", fallback.isNotBlank())
        assertEquals(fallback, NetworkPolicy.friendlyMessage(null))
        assertEquals(fallback, NetworkPolicy.friendlyMessage(""))
        assertEquals(fallback, NetworkPolicy.friendlyMessage("   "))
        assertEquals(fallback, NetworkPolicy.friendlyMessage("\n\t "))
    }

    @Test
    fun friendlyMessage_isIdempotent() {
        val samples = listOf(
            "HTTP 429",
            "HTTP Error 429",
            "HTTP 503",
            "HTTP 504",
            "HTTP Error 504: Gateway Timeout",
            "Service Unavailable",
            "rate limit",
            "触发限流（429）",
            "BTDig 触发限流（429），请稍后重试",
            "btdig HTTP 429",
            "HTTP 500",
            "HTTP 502",
            "请求超时",
            "解析失败",
            "  TokyoTosho 返回非 RSS 页面  ",
            "",
            "   ",
            null,
        )
        for (raw in samples) {
            val once = NetworkPolicy.friendlyMessage(raw)
            assertEquals("文案必须幂等：[$raw]", once, NetworkPolicy.friendlyMessage(once))
        }
    }

    // ---------- withOneRetry ----------

    @Test
    fun withOneRetry_retriesOnceAfter503_thenReturnsResult() = runTest {
        var calls = 0
        val result = NetworkPolicy.withOneRetry(delayMs = 20L) {
            calls++
            if (calls == 1) throw IllegalStateException("HTTP 503") else "ok"
        }
        assertEquals("首次 503 后成功应恰好调用 2 次", 2, calls)
        assertEquals("ok", result)
        assertEquals("首次可重试失败后应退避 delayMs", 20L, currentTime)
    }

    @Test
    fun withOneRetry_defaultDelay_is400ms() = runTest {
        var calls = 0
        val result = NetworkPolicy.withOneRetry {
            calls++
            if (calls == 1) throw IllegalStateException("HTTP 429") else "ok"
        }
        assertEquals("ok", result)
        assertEquals(2, calls)
        assertEquals("默认退避应为 RETRY_BACKOFF_MS=400ms", 400L, currentTime)
    }

    @Test
    fun withOneRetry_givesUpAfterSecond429_doesNotRetryThirdTime() = runTest {
        val first = IllegalStateException("HTTP 429")
        val second = IllegalStateException("HTTP 429")
        var calls = 0
        val caught = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 15L) {
                calls++
                if (calls == 1) throw first else throw second
            }
        }.exceptionOrNull()
        assertSame("第二次异常必须原样抛出", second, caught)
        assertEquals("最多只重试一次（共 2 次调用）", 2, calls)
        assertEquals(15L, currentTime)
    }

    @Test
    fun withOneRetry_givesUpAfterSecond503_doesNotRetryThirdTime() = runTest {
        var calls = 0
        val caught = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 10L) {
                calls++
                throw IllegalStateException("HTTP 503")
            }
        }.exceptionOrNull()
        assertEquals("连续 503 也最多调用 2 次", 2, calls)
        assertEquals("HTTP 503", caught?.message)
        assertEquals(10L, currentTime)
    }

    @Test
    fun withOneRetry_nonRetryable500_throwsImmediately_withoutDelay() = runTest {
        val boom = IllegalStateException("HTTP 500")
        var calls = 0
        val caught = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 10_000L) {
                calls++
                throw boom
            }
        }.exceptionOrNull()
        assertSame("不可重试异常必须原样抛出", boom, caught)
        assertEquals("不可重试异常不得重试", 1, calls)
        assertEquals("不可重试异常不得退避", 0L, currentTime)
    }

    @Test
    fun withOneRetry_parseError_throwsImmediately_withoutDelay() = runTest {
        val boom = IllegalStateException("TokyoTosho 返回非 RSS 页面")
        var calls = 0
        val caught = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 10_000L) {
                calls++
                throw boom
            }
        }.exceptionOrNull()
        assertSame(boom, caught)
        assertEquals(1, calls)
        assertEquals(0L, currentTime)
    }

    @Test
    fun withOneRetry_success_returnsImmediately_withoutDelay() = runTest {
        var calls = 0
        val result = NetworkPolicy.withOneRetry(delayMs = 10_000L) {
            calls++
            "ok"
        }
        assertEquals("ok", result)
        assertEquals("成功不得重试", 1, calls)
        assertEquals("成功不得退避", 0L, currentTime)
    }

    @Test
    fun withOneRetry_customPredicate_isHonored() = runTest {
        // 自定义谓词返回 false：即使消息是 503 也不重试、不退避。
        var deniedCalls = 0
        val denied = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 5L, isRetryable = { false }) {
                deniedCalls++
                throw IllegalStateException("HTTP 503")
            }
        }.exceptionOrNull()
        assertEquals(1, deniedCalls)
        assertEquals(0L, currentTime)
        assertEquals("HTTP 503", denied?.message)

        // 自定义谓词返回 true：普通错误消息也只重试一次。
        var allowedCalls = 0
        val result = NetworkPolicy.withOneRetry(delayMs = 5L, isRetryable = { it.message == "boom" }) {
            allowedCalls++
            if (allowedCalls == 1) throw IllegalStateException("boom") else "ok"
        }
        assertEquals("ok", result)
        assertEquals(2, allowedCalls)
        assertEquals(5L, currentTime)
    }

    @Test
    fun cancelDuringBackoff_throwsCancellationException_andNeverMakesSecondCall() = runTest {
        var calls = 0
        var cancellation: CancellationException? = null
        val job = launch {
            try {
                NetworkPolicy.withOneRetry(delayMs = 10_000L) {
                    calls++
                    throw IllegalStateException("HTTP 503")
                }
            } catch (e: CancellationException) {
                cancellation = e
                throw e
            }
        }
        runCurrent()
        assertEquals("应已进行第一次调用", 1, calls)
        assertTrue("首次 503 后应挂在退避 delay 中（尚未第二次调用）", job.isActive)
        job.cancel()
        advanceUntilIdle()
        job.join()
        assertNotNull("取消必须以 CancellationException 结束", cancellation)
        assertTrue(job.isCancelled)
        assertEquals("退避期间取消不得发起第二次调用", 1, calls)
    }

    @Test
    fun cancelDuringBlock_throwsCancellationException_andNeverRetries() = runTest {
        var calls = 0
        var cancellation: CancellationException? = null
        val started = CompletableDeferred<Unit>()
        val job = launch {
            try {
                NetworkPolicy.withOneRetry(delayMs = 10L) {
                    calls++
                    started.complete(Unit)
                    awaitCancellation()
                }
            } catch (e: CancellationException) {
                cancellation = e
                throw e
            }
        }
        started.await()
        assertEquals(1, calls)
        job.cancel()
        advanceUntilIdle()
        job.join()
        assertNotNull("block 阶段取消必须以 CancellationException 结束", cancellation)
        assertTrue(job.isCancelled)
        assertEquals("block 阶段取消不得发起第二次调用", 1, calls)
    }

    @Test
    fun cancellationExceptionThrownByBlock_isRethrownImmediately_withoutRetryOrDelay() = runTest {
        var calls = 0
        val stop = CancellationException("用户取消")
        val caught = runCatching {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 10_000L) {
                calls++
                throw stop
            }
        }.exceptionOrNull()
        assertSame("CancellationException 必须原样抛出", stop, caught)
        assertEquals("取消不得重试", 1, calls)
        assertEquals("取消不得退避", 0L, currentTime)
    }

    @Test
    fun totalTimeout_stillCapsRetryBackoff_andYieldsNull() = runTest {
        // 与 fetchSource 相同的组合方式：整个「含重试」调用受外层总超时约束。
        var calls = 0
        val result: Unit? = withTimeoutOrNull(100L) {
            NetworkPolicy.withOneRetry<Unit>(delayMs = 1_000L) {
                calls++
                throw IllegalStateException("HTTP 503")
            }
        }
        assertNull("总超时后应返回 null（fetchSource 按「请求超时」展示）", result)
        assertEquals("超时发生在退避中，尚未进行第二次调用", 1, calls)
        assertEquals("总超时应在外层 100ms 生效，而不是等满 1s 退避", 100L, currentTime)
    }

    @Test
    fun realBackoff_isCancellable_doesNotWaitFullDelay() = runBlocking {
        val calls = AtomicInteger(0)
        val job = launch(Dispatchers.Default) {
            runCatching {
                NetworkPolicy.withOneRetry<Unit>(delayMs = 30_000L) {
                    calls.incrementAndGet()
                    throw IllegalStateException("HTTP 429")
                }
            }
        }
        while (calls.get() == 0) delay(2)
        val startedAt = System.nanoTime()
        job.cancel()
        val joined = withTimeoutOrNull(2_000L) {
            job.join()
            true
        } ?: false
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
        assertTrue(
            "退避期间取消必须立即结束（实际 ${elapsedMs}ms，退避配置 30s）",
            joined && elapsedMs < 2_000,
        )
        assertEquals("取消后不得再尝试第二次", 1, calls.get())
    }
}
