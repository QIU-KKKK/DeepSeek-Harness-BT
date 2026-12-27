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
        if (status == 429) {
            return if (text.contains("btdig", ignoreCase = true) || text.contains("触发限流")) {
                BTDIG_RATE_LIMIT_MESSAGE
            } else {
                RATE_LIMIT_MESSAGE
            }
        }
        if (status == 503 || status == 504) return unavailableMessage(status)
        return text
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
