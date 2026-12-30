package com.qiukkkk.btsearch.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * 阶段 37：SolidTorrents 与 BitSearch 的 API 优先 + 同站 HTML 回退搜索（纯 Kotlin，JVM 可单测）。
 *
 * 真实根因（2026-12-27 实测）：`solidtorrents.eu` / `solidtorrents.to` 的 JSON API 与 `bitsearch.eu` 的 JSON API
 * 共用同一免费额度（200 次/天）；当前 IP 已用 444–449 次，API 返回 HTTP 429：
 * `{"success":false,"error":"Free tier limit exceeded",...,"limit":{"type":"free_tier_daily","limit":200,
 * "current":447,"remaining":0,"resetAt":"2026-12-28T00:00:00.000Z"},...}`。同站 HTML 搜索页仍 HTTP 200。
 *
 * 规则：
 *  1. 额度窗口未耗尽：先请求 API（Solid eu/to 并行竞速，保持原 fetchFirst 语义；BitSearch 单 API）。
 *     200 且正文非空 → 交给对应 JSON 解析器，直接返回（含合法空结果）。
 *  2. API 返回 HTTP 429 且 JSON 含可解析 `limit.resetAt`（ISO-8601）：调用 [SolidBitsearchQuota.recordResetAt]
 *     记录共享额度耗尽时间（Solid 与 BitSearch 共用同一记录）；随后本次请求回退 HTML。
 *     429 但无 resetAt：属于普通限流，不记录额度、**不回退 HTML**，抛 `HTTP 429`
 *     交给外层（MainViewModel / NetworkPolicy.withOneRetry）做一次退避重试；重试仍失败则抛原错误。
 *  3. 额度未重置前（`now < resetAt`）：跳过 API，直接请求 HTML，绝不重复撞 API。
 *     `now >= resetAt`：额度窗口失效，下一次搜索重新 API 优先。
 *  4. 非 429（含无 resetAt 的普通 429）的 API 错误（其它 4xx/5xx、传输异常、非 JSON/业务错误）：不记录额度、不回退 HTML，
 *     按原行为抛出真实错误；Solid 多镜像全部失败时抛出最后一次错误。
 *  5. HTML 回退：同源镜像按顺序尝试（Solid eu→to；BitSearch eu），只接受 HTTP 2xx 且解析成功的页面；
 *     0 结果页视为成功（空列表）；验证页/结构异常由解析器抛错，继续尝试下一镜像；
 *     全部 HTML 失败时抛出最后一次 HTML 的真实错误（如 `HTTP 503` / `SolidTorrents 返回异常页面`），
 *     并把之前的 API 错误挂到 suppressed 上，便于定位但不覆盖真实 HTML 错误。
 *  6. HTML URL 固定 `?q=<query>&sortBy=seeders&order=desc&page=1`；绝对 URL 使用实际成功响应页面的域名。
 *
 * 说明：阶段38 与插件/桌面统一——API 的额度回退只看「HTTP 429 且 JSON 含可解析的 `limit.resetAt`」；
 * 不依赖 error 文案/额度类型，避免上游文案调整造成误判。非 429 即使正文里有 `limit.resetAt` 也不算额度耗尽；
 * 429 无 resetAt 不再被吞成 HTML 结果，而是保留 429 语义供阶段15的一次退避重试。
 */
object SolidBitsearchQuota {

    /** 共享免费额度耗尽时间（epoch millis）；0 或已过期表示当前未耗尽。进程内共享，Solid/BitSearch 同一记录。 */
    @Volatile
    private var resetAtMs: Long = 0L

    /**
     * 记录额度重置时间。只有未来时间才生效；已过去的时间（时钟偏差/旧的 resetAt）不会建立限流窗口。
     * 多个并发 429 取较晚的 resetAt，避免被更早的响应缩短窗口。
     */
    @Synchronized
    fun recordResetAt(resetAtMs: Long, nowMs: Long) {
        if (resetAtMs > nowMs && resetAtMs > this.resetAtMs) {
            this.resetAtMs = resetAtMs
        }
    }

    /** 当前时间是否仍处于共享额度耗尽窗口内；窗口过期时顺手清理记录。 */
    fun isExhausted(nowMs: Long): Boolean {
        val until = resetAtMs
        if (until <= 0L) return false
        if (nowMs < until) return true
        clearIfExpired(nowMs)
        return false
    }

    @Synchronized
    private fun clearIfExpired(nowMs: Long) {
        if (resetAtMs > 0L && resetAtMs <= nowMs) resetAtMs = 0L
    }

    /** 当前记录的 resetAt（epoch millis；0 表示没有有效限流窗口）。供测试/诊断读取。 */
    fun resetAtMs(): Long = resetAtMs

    /** 清空进程内额度记录（测试隔离用；生产不调用）。 */
    @Synchronized
    fun clear() {
        resetAtMs = 0L
    }
}

object SolidBitsearchSearch {

    const val SOURCE_SOLID = "solidtorrents"
    const val SOURCE_BITSEARCH = "bitsearch"

    /** 一次 HTTP 响应：`url` 为最终生效地址（跟随重定向后的地址），绝对 URL 以它为准。 */
    data class Response(val url: String, val code: Int, val body: String)

    fun interface Fetcher {
        suspend fun fetch(url: String): Response
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun labelOf(source: String): String = when (source) {
        SOURCE_SOLID -> "SolidTorrents"
        SOURCE_BITSEARCH -> "BitSearch"
        else -> source
    }

    /** 现有 JSON API 地址（保持阶段 22 起的既有语义与参数）。 */
    fun apiUrls(source: String, query: String): List<String> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return when (source) {
            SOURCE_SOLID -> listOf(
                "https://solidtorrents.eu/api/v1/search?q=$encoded&category=all&sort=seeders",
                "https://solidtorrents.to/api/v1/search?q=$encoded&category=all&sort=seeders",
            )
            SOURCE_BITSEARCH -> listOf(
                "https://bitsearch.eu/api/v1/search?q=$encoded&page=1&limit=100&sort=seeders&order=desc",
            )
            else -> throw IllegalArgumentException("Unknown source: $source")
        }
    }

    /** 阶段 37 HTML 回退地址：`q=<query>&sortBy=seeders&order=desc&page=1`（Solid eu→to，BitSearch eu）。 */
    fun htmlUrls(source: String, query: String): List<String> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val tail = "?q=$encoded&sortBy=seeders&order=desc&page=1"
        return when (source) {
            SOURCE_SOLID -> listOf(
                "https://solidtorrents.eu/search$tail",
                "https://solidtorrents.to/search$tail",
            )
            SOURCE_BITSEARCH -> listOf(
                "https://bitsearch.eu/search$tail",
            )
            else -> throw IllegalArgumentException("Unknown source: $source")
        }
    }

    /**
     * 仅当 HTTP 429 且正文为 JSON 对象、`limit.resetAt` 可解析为 ISO-8601 时间时返回其 epoch millis；否则 null。
     * 非 429 一律 null（即使正文恰好含 `limit.resetAt`），避免把其它错误误判成额度耗尽。
     */
    fun parseQuotaResetAt(code: Int, body: String): Long? {
        if (code != 429) return null
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val limit = root["limit"] as? JsonObject ?: return null
        val resetAt = (limit["resetAt"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { Instant.parse(resetAt).toEpochMilli() }.getOrNull()
    }

    /**
     * API 优先 + HTML 回退的统一入口。
     *
     * @param parseApiJson 对应来源既有 JSON 解析器（Solid: [SolidTorrentsParser.parse]；BitSearch: [BitsearchJsonParser.parse]）
     * @param parseHtml HTML 解析器（[TorrentListHtmlParser.parse]），第二参数为实际成功响应页面的 URL
     * @param nowMs 可注入时钟（测试用），默认系统时间
     */
    suspend fun <T> search(
        source: String,
        query: String,
        fetcher: Fetcher,
        parseApiJson: (String) -> List<T>,
        parseHtml: (String, String) -> List<T>,
        nowMs: () -> Long = { System.currentTimeMillis() },
    ): List<T> {
        val label = labelOf(source)
        val apiUrls = apiUrls(source, query)
        val htmlUrls = htmlUrls(source, query)

        var quotaSignal = false
        var apiError: Throwable? = null
        if (!SolidBitsearchQuota.isExhausted(nowMs())) {
            val api = raceApi(apiUrls, fetcher, parseApiJson, nowMs)
            if (api.items != null) return api.items
            apiError = api.error
            quotaSignal = api.quotaSeen
            if (!quotaSignal) {
                throw apiError ?: IllegalStateException("$label API 无可用响应")
            }
        }

        // HTML 回退：顺序尝试同源镜像，保留最后一次真实失败。
        var htmlError: Throwable? = null
        for (url in htmlUrls) {
            currentCoroutineContext().ensureActive()
            val resp = try {
                fetcher.fetch(url)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                htmlError = e
                continue
            }
            currentCoroutineContext().ensureActive()
            if (resp.code !in 200..299) {
                htmlError = IllegalStateException("HTTP ${resp.code}")
                continue
            }
            val baseUrl = resp.url.ifBlank { url }
            try {
                return parseHtml(resp.body, baseUrl)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                htmlError = e
            }
        }
        val last = htmlError ?: IllegalStateException("$label HTML 无可用响应")
        apiError?.let { cause -> if (cause !== last) runCatching { last.addSuppressed(cause) } }
        throw last
    }

    private data class ApiRace<T>(
        val items: List<T>?,
        val error: Throwable?,
        val quotaSeen: Boolean,
    )

    /**
     * API 多镜像并行竞速（等价旧 fetchFirst 语义）：首个「2xx + 非空正文 + 解析成功」立即胜出并取消其余请求；
     * 全部失败时汇总 lastError 与是否见过「429 + 可解析 resetAt」的额度信号（quotaSeen）。
     * 普通 429（无 resetAt）不计入 quotaSeen，最终原样抛 HTTP 429。429 只在 2xx 未出现时影响结果——
     * 若一个镜像 429、另一个镜像 200 成功，仍以 200 成功为准。
     */
    private suspend fun <T> raceApi(
        urls: List<String>,
        fetcher: Fetcher,
        parseApiJson: (String) -> List<T>,
        nowMs: () -> Long,
    ): ApiRace<T> = coroutineScope {
        if (urls.isEmpty()) return@coroutineScope ApiRace(null, IllegalStateException("无可用 API 镜像"), false)
        val winner = CompletableDeferred<ApiRace<T>>()
        val lastError = AtomicReference<Throwable?>(null)
        val quotaSeen = AtomicBoolean(false)
        val remaining = AtomicInteger(urls.size)
        val jobs = urls.map { url ->
            launch(Dispatchers.IO) {
                try {
                    val resp = fetcher.fetch(url)
                    // 已取消的迟到响应不得修改进程共享额度，影响后续搜索或另一来源。
                    ensureActive()
                    when {
                        resp.code == 429 -> {
                            // 阶段38：只有 429 + 可解析 resetAt 才记录共享额度并回退 HTML；
                            // 429 无 resetAt 是普通限流：不记录、不回退，抛 HTTP 429 交给 withOneRetry。
                            val resetAt = parseQuotaResetAt(resp.code, resp.body)
                            if (resetAt != null) {
                                ensureActive()
                                SolidBitsearchQuota.recordResetAt(resetAt, nowMs())
                                quotaSeen.set(true)
                            }
                            lastError.set(IllegalStateException("HTTP 429"))
                        }
                        resp.code in 200..299 -> {
                            if (resp.body.isBlank()) {
                                lastError.set(IllegalStateException("HTTP 返回内容无效"))
                            } else {
                                var parsed: List<T>? = null
                                try {
                                    parsed = parseApiJson(resp.body)
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    lastError.set(e)
                                }
                                if (parsed != null) {
                                    winner.complete(ApiRace(parsed, null, false))
                                    return@launch
                                }
                            }
                        }
                        else -> lastError.set(IllegalStateException("HTTP ${resp.code}"))
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    lastError.set(e)
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        winner.complete(ApiRace(null, lastError.get(), quotaSeen.get()))
                    }
                }
            }
        }
        try {
            winner.await()
        } finally {
            jobs.forEach { it.cancel() }
        }
    }
}
