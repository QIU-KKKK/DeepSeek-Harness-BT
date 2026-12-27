package com.qiukkkk.btsearch.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * 阶段 15：网络限流 / 服务暂不可用的统一识别、一次短退避重试与友好错误文案。
 *
 * 纯 Kotlin（只依赖 kotlinx.coroutines），不接触 Android Context / 网络实现，便于 JVM 单测。
 * 口径与 DSH 插件、Windows 桌面客户端（阶段 14）一致：
 * - 只对 HTTP 429 / 503 / 504（及等价措辞）重试一次；
 * - 普通 4xx/5xx、纯超时、解析错误不重试；
 * - 展示文案区分具体状态码（503/504 各自保留数字），BTDig 限流保留专门措辞。
 */
object NetworkPolicy {

    /** 首次可重试失败后、第二次尝试前的固定退避时长（毫秒）；测试可传入更小值。 */
    const val RETRY_BACKOFF_MS = 400L

    /** 原始消息为空 / 仅空白时的兜底文案。 */
    const val FALLBACK_MESSAGE = "加载失败，请稍后重试"

    /** 阶段 39：异常归类后的兜底文案（短中文，绝不含 IP / 端口 / 原始英文异常）。 */
    const val FAILED_MESSAGE = "加载失败"

    /** 阶段 39：网络异常归类文案（用户可见，短中文）。 */
    const val NETWORK_UNAVAILABLE_MESSAGE = "网络不可用（无法解析域名）"
    const val CONNECT_FAILED_MESSAGE = "连接失败或超时"
    const val PROXY_UNAVAILABLE_MESSAGE = "代理不可用"
    const val TLS_FAILED_MESSAGE = "安全连接失败"

    const val RATE_LIMIT_MESSAGE = "服务限流（HTTP 429），请稍后重试"

    const val BTDIG_RATE_LIMIT_MESSAGE = "BTDig 触发限流（429），请稍后重试"

    /** 服务暂不可用文案，保留实际状态码（HTTP 503 / HTTP 504）。 */
    fun unavailableMessage(status: Int): String = "服务暂不可用（HTTP $status），请稍后重试"

    // 「HTTP 429」「HTTP Error 429」「HTTP/1.1 503」「HTTPError: 429」「HTTP2 429」等状态码写法。
    // 只使用内联 (?i)（JVM 与 Android 的 Pattern 均支持），不引入 Android 不支持的 flag。
    private val HTTP_STATUS_RE =
        Regex("(?i)\\bhttp(?:\\s*error)?(?:\\s*/?\\s*\\d(?:\\.\\d)?)?[\\s:]+(\\d{3})\\b")

    // 没有 HTTP 前缀时的限流信号：触发限流（429）/（429）/ 429 Too Many Requests / rate limit / too many requests / 请求过于频繁。
    private val RATE_LIMIT_RE =
        Regex("(?i)(触发限流|（\\s*429\\s*）|\\(\\s*429\\s*\\)|\\b429\\s+too\\s+many\\s+requests\\b|\\brate[\\s_-]*limit(?:ed|ing)?\\b|\\btoo\\s+many\\s+requests\\b|请求过于频繁)")

    // 没有 HTTP 前缀时的 504 信号：504 Gateway Timeout（需在「暂不可用」之前单独识别，保留 504 数字）。
    private val GATEWAY_TIMEOUT_RE =
        Regex("(?i)\\b504\\s+gateway\\s+timeout\\b")

    // 没有 HTTP 前缀时的「暂不可用」信号：503 Service Unavailable、service unavailable、temporarily unavailable、服务暂不可用。
    private val UNAVAILABLE_RE =
        Regex("(?i)(\\b503\\s+service\\s+unavailable\\b|\\bservice[\\s_-]*unavailable\\b|\\btemporarily\\s+unavailable\\b|服务暂不可用)")

    // 阶段 39：异常归类用的纯文本特征（只用内联 (?i)，不引入 Android 不支持的 flag / 导入）。
    private val CJK_RE = Regex("[\\u4e00-\\u9fff]")
    private val IPV4_RE = Regex("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b")
    private val URL_RE = Regex("(?i)(https?://|location\\s*:)")
    private val ADDRESS_PORT_RE = Regex("(?i)(\\bport\\s*\\d+|:\\d{2,5}\\b)")
    private val DNS_FAIL_RE = Regex(
        "(?i)(unable to resolve host|no address associated with hostname|unknownhost|" +
            "nodename nor servname|name or service not known|failed to resolve|\\bdns\\b)"
    )
    private val PROXY_RE = Regex("(?i)(\\bproxy\\b|\\bsocks\\b|socks5|socks代理|socks 代理|代理不可用)")
    private val TLS_RE = Regex(
        "(?i)(\\bssl\\b|\\btls\\b|sslhandshake|sslexception|certificate|certpath|handshake|" +
            "trust anchor|pkix|hostname\\b.*\\bnot verified)"
    )
    private val TIMEOUT_RE = Regex("(?i)(timed out|timeout|time out)")
    private val CONNECT_FAIL_RE = Regex(
        "(?i)(failed to connect|connect failed|connection refused|econnrefused|connection reset|" +
            "econnreset|broken pipe|no route to host|network is unreachable|isconnected failed|unreachable)"
    )

    /** 429 的展示文案：BTDig 专门措辞 / 通用限流措辞（friendlyMessage 与异常归类共用）。 */
    private fun rateLimitMessage(text: String): String =
        if (text.contains("btdig", ignoreCase = true) || text.contains("触发限流")) {
            BTDIG_RATE_LIMIT_MESSAGE
        } else {
            RATE_LIMIT_MESSAGE
        }

    /**
     * 识别限流 / 暂不可用，返回 429 / 503 / 504；其它错误返回 null。
     *
     * 显式 HTTP 状态码优先：消息里一旦出现「HTTP <code>」，只有 429/503/504 可重试，
     * 普通 4xx/5xx（HTTP 500/502/404/403 等）直接判为不可重试，避免被附带文案里的
     * unavailable / rate limit 字样误导。没有显式状态码时才按措辞识别；
     * 纯超时（无任何限流 / 暂不可用信号）、解析错误、空消息都不重试。
     */
    fun retryableStatusOf(message: String?): Int? {
        val text = message?.trim().orEmpty()
        if (text.isEmpty()) return null
        HTTP_STATUS_RE.find(text)?.let { match ->
            val code = match.groupValues[1].toIntOrNull()
            return if (code == 429 || code == 503 || code == 504) code else null
        }
        if (RATE_LIMIT_RE.containsMatchIn(text)) return 429
        if (GATEWAY_TIMEOUT_RE.containsMatchIn(text)) return 504
        if (UNAVAILABLE_RE.containsMatchIn(text)) return 503
        return null
    }

    /** 该错误消息是否值得做一次短退避重试（仅限流 / 服务暂不可用）。 */
    fun isRetryableMessage(message: String?): Boolean = retryableStatusOf(message) != null

    /**
     * 把限流 / 暂不可用错误统一成可读文案；其它错误 trim 后原样保留（幂等）。
     * 429 且含 btdig / 触发限流 时保留 BTDig 专门措辞；空白消息返回 [FALLBACK_MESSAGE]。
     */
    fun friendlyMessage(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return FALLBACK_MESSAGE
        val status = retryableStatusOf(text)
        if (status == 429) return rateLimitMessage(text)
        if (status == 503 || status == 504) return unavailableMessage(status)
        return text
    }

    /**
     * 阶段 39：把捕获到的异常归类为简短中文原因（用户可见），不返回 IP、端口或原始英文异常。
     *
     * 归类优先级：
     * 1. 既有语义：429 / 503 / 504 与 BTDig 限流文案、BTDig 人机验证文案原样保留（与 friendlyMessage 一致）；
     * 2. 无网络 / DNS 解析失败 → [NETWORK_UNAVAILABLE_MESSAGE]；
     * 3. 证书 / TLS → [TLS_FAILED_MESSAGE]；
     * 4. 代理相关（消息含 proxy/socks，或已配置代理时的连接/超时类异常，或回环 SOCKS 校验失败）→ [PROXY_UNAVAILABLE_MESSAGE]；
     * 5. 连接被拒 / 超时 / 不可达 → [CONNECT_FAILED_MESSAGE]；
     * 6. 其余：只保留「短、纯中文且不含 IP/端口/URL」的既有领域文案（如「BTDig 返回异常页面」），
     *    其它一律 [FAILED_MESSAGE]。
     *
     * 原始异常文本只应写日志，不得直接交给本函数以外的用户可见字段；[friendlyMessage] 的旧字符串语义保持不变。
     */
    fun friendlyExceptionMessage(error: Throwable?, proxyConfigured: Boolean = false): String {
        val text = error?.message?.trim().orEmpty()
        if (text.isNotEmpty()) {
            val status = retryableStatusOf(text)
            if (status == 429) return rateLimitMessage(text)
            if (status == 503 || status == 504) return unavailableMessage(status)
        }
        if (text == SourceChallenges.BTDIG_CHALLENGE_MESSAGE) return text

        if (hasType(error, "java.net.UnknownHostException") || DNS_FAIL_RE.containsMatchIn(text)) {
            return NETWORK_UNAVAILABLE_MESSAGE
        }
        if (hasType(error, "javax.net.ssl.SSLException") ||
            hasType(error, "java.security.cert.CertificateException")
        ) {
            return TLS_FAILED_MESSAGE
        }
        val proxyMentioned = PROXY_RE.containsMatchIn(text)
        if (proxyMentioned) {
            return PROXY_UNAVAILABLE_MESSAGE
        }
        if (TLS_RE.containsMatchIn(text)) return TLS_FAILED_MESSAGE
        if (proxyConfigured && looksLikeConnectionOrTimeout(error, text)) {
            return PROXY_UNAVAILABLE_MESSAGE
        }
        if (looksLikeConnectionOrTimeout(error, text)) {
            return CONNECT_FAILED_MESSAGE
        }
        if (isSafeDomainMessage(text)) return text
        return FAILED_MESSAGE
    }

    /** 异常类层次中是否出现指定全限定类名（避免 import java.net.*，保持本文件纯 Kotlin + coroutines 依赖）。 */
    private fun hasType(error: Throwable?, className: String): Boolean {
        var type: Class<*>? = error?.javaClass
        while (type != null) {
            if (type.name == className) return true
            type = type.superclass
        }
        return false
    }

    private fun looksLikeConnectionOrTimeout(error: Throwable?, text: String): Boolean {
        val typeMatched = hasType(error, "java.net.SocketTimeoutException") ||
            hasType(error, "java.io.InterruptedIOException") ||
            hasType(error, "java.net.ConnectException") ||
            hasType(error, "java.net.NoRouteToHostException") ||
            hasType(error, "java.net.PortUnreachableException") ||
            hasType(error, "java.net.SocketException") ||
            hasType(error, "java.io.UncheckedIOException")
        return typeMatched || TIMEOUT_RE.containsMatchIn(text) || CONNECT_FAIL_RE.containsMatchIn(text)
    }

    /** 仅保留短小、含中文且不含 IP / 端口 / URL 的既有领域文案（如 BTDig/BitSearch 的解析错误说明）。 */
    private fun isSafeDomainMessage(text: String): Boolean {
        if (text.isEmpty() || text.length > 80) return false
        if (!CJK_RE.containsMatchIn(text)) return false
        if (IPV4_RE.containsMatchIn(text)) return false
        if (URL_RE.containsMatchIn(text)) return false
        if (ADDRESS_PORT_RE.containsMatchIn(text)) return false
        return true
    }

    /**
     * 执行 [block]；仅当首次失败可重试（默认按异常消息识别 429/503/504）时退避 [delayMs] 后重试一次。
     *
     * - 成功或不可重试异常：不延迟，直接返回 / 抛出（异常原样抛出）；
     * - 第二次失败：无论是否可重试都直接抛出，不进行第三次尝试；
     * - CancellationException：始终原样抛出，绝不重试；退避用可取消的 [delay]，
     *   协程在退避期间被取消会立即结束，而不是等满退避时间。
     */
    suspend fun <T> withOneRetry(
        delayMs: Long = RETRY_BACKOFF_MS,
        isRetryable: (Throwable) -> Boolean = { isRetryableMessage(it.message) },
        block: suspend () -> T,
    ): T {
        try {
            return block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (!isRetryable(e)) throw e
        }
        delay(delayMs.coerceAtLeast(0L))
        return block()
    }
}
