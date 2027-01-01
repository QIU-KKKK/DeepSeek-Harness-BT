package com.qiukkkk.btsearch.data

import android.util.Log
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.HealthResult
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SourceSearchResult
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.Proxy
import java.net.URLEncoder
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

/**
 * OkHttp 的同步 DNS 查询发生在建立 socket 之前，Call.cancel() 无法唤醒阻塞的系统解析器。
 * 保持原解析器和共享连接池；只隔离解析操作，让来源在请求被取消后及时归还并发槽。
 */
internal class CancellableDns(private val delegate: Dns = Dns.SYSTEM) : Dns, Interceptor {
    private val currentCall = ThreadLocal<okhttp3.Call>()

    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        currentCall.set(chain.call())
        return try {
            chain.proceed(chain.request())
        } finally {
            currentCall.remove()
        }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val call = currentCall.get() ?: return delegate.lookup(hostname)
        if (call.isCanceled()) throw java.io.IOException("Canceled")
        val lookup = try {
            workers.submit<List<InetAddress>> { delegate.lookup(hostname) }
        } catch (_: RejectedExecutionException) {
            throw SocketTimeoutException("DNS workers busy")
        }
        try {
            while (!call.isCanceled()) {
                try {
                    val result = lookup.get(50, TimeUnit.MILLISECONDS)
                    if (!call.isCanceled()) return result
                } catch (_: TimeoutException) {
                    // 仅检查取消信号，不重新发起查询；总时限沿用来源和 OkHttp 的预算。
                }
            }
            throw java.io.IOException("Canceled")
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("Interrupted")
        } finally {
            lookup.cancel(true)
        }
    }

    private companion object {
        // 个别系统解析器可能忽略 interrupt。限制残留线程，不堆积已过期的 DNS 作业。
        val workers = ThreadPoolExecutor(0, 32, 30L, TimeUnit.SECONDS, SynchronousQueue()) { task ->
            Thread(task, "BT-DNS").apply { isDaemon = true }
        }
    }
}

// cancelAll 只能取消已登记的调用。阻止在取消与 execute 登记之间、或多步请求的后续阶段再发请求。
private fun OkHttpClient.guardRequests(owner: CoroutineContext): OkHttpClient =
    newBuilder().addInterceptor { chain ->
        if (!owner.isActive) throw java.io.IOException("Canceled")
        chain.proceed(chain.request())
    }.build()

/** 仅接收单次来源独享 Dispatcher 的客户端，监听必须位于调用方的超时作用域内。 */
internal suspend fun <T> withSourceCancellation(
    isolated: OkHttpClient,
    block: suspend (OkHttpClient) -> T,
): T = coroutineScope {
    val guarded = isolated.guardRequests(coroutineContext)
    // 在发起取消的线程立即执行，避免 IO 槽全被同步 execute() 占用时排队等待。
    val watcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            isolated.dispatcher.cancelAll()
        }
    }
    try {
        ensureActive()
        val result = block(guarded)
        ensureActive()
        result
    } catch (e: Exception) {
        // Call.cancel() 通常使 execute 抛 IOException；恢复原来的超时或用户取消语义。
        ensureActive()
        throw e
    } finally {
        watcher.cancel()
        runCatching { isolated.dispatcher.executorService.shutdown() }
    }
}

class BtRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * 共享底层连接池与调度器：所有派生 client（按 proxy/timeout 缓存）都通过它 newBuilder() 派生，
     * 共享同一批连接与线程，消除 21 源并发时的重复 TLS 握手与线程泄漏。
     */
    private val resolver = CancellableDns()
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .dns(resolver)
        .addInterceptor(resolver)
        .connectionPool(okhttp3.ConnectionPool(12, 5, TimeUnit.MINUTES))
        .dispatcher(okhttp3.Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 6
        })
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** 按 `(proxyUrl.trim(), timeoutSec)` 缓存派生 client，最多保留 [MAX_DERIVED_CLIENTS] 项（插入序淘汰最旧）。 */
    private val derivedClients = LinkedHashMap<String, OkHttpClient>()

    companion object {
        private const val HEALTH_LOG_TAG = "BtSearch"

        private const val MAX_DERIVED_CLIENTS = 8

        /**
         * TokyoTosho RSS 镜像前缀（顺序即优先级）：.se 走 Cloudflare 较稳定；
         * 第二镜像 tokyo-tosho.net 实测约 10s 返回完整 RSS（旧的 .info 域名持续超时，已移除）。
         * 抽成常量便于 JVM 单测直接断言镜像列表。
         */
        val TOKYO_TOSHO_BASE_URLS: List<String> = listOf(
            "https://www.tokyotosho.se/rss.php?terms=",
            "https://tokyo-tosho.net/rss.php?terms=",
        )

        /**
         * 阶段 16：超时口径（按来源区分，避免慢源被统一短超时误判、又不拖慢其它来源）。
         * - 搜索 client 读超时 13s：TokyoTosho 真实响应约 10–12s，旧值 10s 会在外层 14s 总超时前提前掐断；
         *   外层 withTimeoutOrNull(SOURCE_TIMEOUT_MS = 14_000L) 仍约束整次调用（含重试），其它来源语义不变。
         * - 健康探测：普通来源保持 6s client / 6500ms 外层；TokyoTosho 慢源单独 14s / 15000ms。
         */
        const val SEARCH_CLIENT_TIMEOUT_SEC = 13L
        const val HEALTH_PROBE_TIMEOUT_SEC = 6L
        const val HEALTH_TOKYOTOSHO_TIMEOUT_SEC = 14L
        const val HEALTH_PROBE_TIMEOUT_MS = 6_500L
        const val HEALTH_TOKYOTOSHO_TIMEOUT_MS = 15_000L

        /** 只接受实际支持的代理。地址校验是纯解析，不为检查输入发起 DNS 或连接。 */
        fun parseProxy(raw: String): Proxy? {
            if (raw.isEmpty() || raw.any { it.isWhitespace() || it.isISOControl() }) return null
            val scheme = raw.substringBefore("://", "").lowercase(Locale.ROOT)
            val type = when (scheme) {
                "", "http" -> Proxy.Type.HTTP
                "socks5", "socks" -> Proxy.Type.SOCKS
                else -> return null // Java HTTP 代理无法提供客户端至代理的 TLS，不能将 HTTPS 降级。
            }
            val address = if (scheme.isEmpty()) raw else raw.substringAfter("://")
            if (address.any { it in "/\\@?#%" }) return null
            val host = address.substringBeforeLast(':', "")
            val portText = address.substringAfterLast(':', "")
            if (host.isEmpty() || portText.isEmpty() || portText.any { it !in '0'..'9' }) return null
            val port = portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val ipv6 = host.startsWith('[') && host.endsWith(']') && ':' in host
            if (!ipv6 && host.any { it in ":[]" }) return null
            val normalized = "http://$host:$port/".toHttpUrlOrNull()?.host ?: return null
            if (!ipv6) {
                val labels = normalized.removeSuffix(".").split('.')
                if (normalized.length > 254 || labels.any { label ->
                        label.length !in 1..63 || label.startsWith('-') || label.endsWith('-') ||
                            label.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' }
                    }) return null
                if (labels.all { s -> s.all { it in '0'..'9' } } &&
                    (labels.size != 4 || labels.any { (it.toIntOrNull() ?: 256) > 255 })) return null
            }
            if (type == Proxy.Type.SOCKS && host.lowercase(Locale.ROOT) !in setOf("127.0.0.1", "[::1]", "localhost")) {
                return null
            }
            return Proxy(type, InetSocketAddress.createUnresolved(normalized, port))
        }

        /** 只有显式清空才恢复无代理。空白、半输入、账号信息均不能解释为直连。 */
        fun isValidProxy(raw: String): Boolean = raw.isEmpty() || parseProxy(raw) != null

        fun proxyError(raw: String): String = if (raw.startsWith("https://", ignoreCase = true)) {
            "暂不支持 HTTPS 代理，请手动更正或清除"
        } else {
            "代理地址无效，请检查主机和端口。SOCKS 仅限本机，不支持账号密码"
        }
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        val SPEC_NOISE_RE = Regex(
            "(?i)^(2160p|1080p|720p|480p|4k|uhd|fhd|hevc|x265|h265|x264|h264|av1|10bit|8bit|web-dl|webrip|bdrip|remux|hdr|hdr10|aac|flac|chs|cht|mp4|mkv)$"
        )
        val HTML_TAG_RE = Regex("<[^>]+>")
        val WHITESPACE_RE = Regex("\\s+")
        val RSS_ITEM_RE = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
        val MAGNET_RE = Regex("(?i)magnet:\\?[^\"'\\s<>]+")
        val CLM_LINK_RE = Regex("(?is)<a[^>]+href=[\"']([^\"']*/information/([a-z2-7]{32})[^\"']*)[\"'][^>]*>(.*?)</a>")
        val CLM_SIZE_RE = Regex("(?i)(?:大小|体积|Size)\\s*[:：]?\\s*(\\d+(?:\\.\\d+)?\\s*(?:TiB|TB|GiB|GB|MiB|MB|KiB|KB|B))")
        val CLM_DATE_RE = Regex("(\\d{4}-\\d{2}-\\d{2})")
        val BTGOOGLE_ROW_RE = Regex("(?i)<div[^>]*class=[\"']row[\"'][^>]*>")
        val BTGOOGLE_NAME_RE = Regex("(?is)<a[^>]*class=[\"']rname[\"']([^>]*)>(.*?)</a>")
        val BTGOOGLE_HREF_RE = Regex("(?i)href=[\"']([^\"']+)[\"']")
        val BTGOOGLE_MAGNET_RE = Regex("(?is)data-magnet=[\"']([^\"']+)[\"']")
        val BTGOOGLE_SIZE_RE = Regex("(?is)<span[^>]*class=[\"']size[\"'][^>]*>(.*?)</span>")
        val BTGOOGLE_SEED_RE = Regex("(?is)<span[^>]*class=[\"']seed[^\"']*[\"'][^>]*>(.*?)</span>")
        val BTGOOGLE_SRC_RE = Regex("(?is)<span[^>]*class=[\"']src[\"'][^>]*>(.*?)</span>")
        val ANIMETOSHO_LINK_RE = Regex("(?is)<div[^>]*class=[\"']link[\"'][^>]*>(.*?)</div>")
        val ANIMETOSHO_ANCHOR_RE = Regex("(?is)<a[^>]*>(.*?)</a>")
        val ANIMETOSHO_HREF_RE = Regex("(?i)href=[\"']([^\"']+)[\"']")
        val ANIMETOSHO_MAGNET_RE = Regex("(?i)href=[\"'](magnet:\\?[^\"']+)[\"']")
        val ANIMETOSHO_SIZE_RE = Regex("(?i)Total file size:\\s*([\\d,]+)\\s*bytes")
        val ANIMETOSHO_SIZE_TEXT_RE = Regex("(?is)<div[^>]*class=[\"']size[\"'][^>]*>(.*?)</div>")
        val ANIMETOSHO_SL_RE = Regex("(?i)Seeders:\\s*(\\d+)\\s*/\\s*Leechers:\\s*(\\d+)")
        val ANIMETOSHO_DATE_RE = Regex("(?i)Date/time submitted:\\s*(\\d{2})/(\\d{2})/(\\d{4})\\s+(\\d{2}):(\\d{2})")
        val ANIMETOSHO_FILES_RE = Regex("(?i)\\((\\d+)\\s+files?\\)")
        val ANIMETOSHO_TORRENT_RE = Regex("(?i)href=[\"']([^\"']+\\.torrent)[\"']")
    }

    fun buildClient(proxyUrl: String, timeoutSec: Long = 10L): OkHttpClient {
        val proxy = if (proxyUrl.isEmpty()) null else requireNotNull(parseProxy(proxyUrl)) { proxyError(proxyUrl) }
        val key = "$proxyUrl|$timeoutSec"
        return synchronized(derivedClients) {
            derivedClients[key] ?: run {
                val builder = baseClient.newBuilder()
                    .connectTimeout(timeoutSec, TimeUnit.SECONDS)
                    .readTimeout(timeoutSec, TimeUnit.SECONDS)
                    .writeTimeout(timeoutSec, TimeUnit.SECONDS)
                    .callTimeout(timeoutSec + 4L, TimeUnit.SECONDS)
                if (proxy != null) builder.proxy(proxy)
                val client = builder.build()
                if (derivedClients.size >= MAX_DERIVED_CLIENTS) {
                    val eldest = derivedClients.entries.iterator().next()
                    derivedClients.remove(eldest.key)
                }
                derivedClients[key] = client
                client
            }
        }
    }

    suspend fun searchSource(
        sourceId: String,
        query: String,
        mode: MatchMode,
        mirrors: String,
        proxyUrl: String,
    ): SourceSearchResult = withContext(Dispatchers.IO) {
        val q = SearchInputPolicy.normalizeQuery(query)
        val normalizedSourceId = SearchInputPolicy.normalizeSourceId(sourceId)
        if (q.isEmpty() || normalizedSourceId.isEmpty()) return@withContext SourceSearchResult(emptyList())
        // 每次源调用使用独立 Dispatcher（仍共享 baseClient/派生 client 的 ConnectionPool 与代理配置），
        // 取消时 cancelAll() 只中断本次源的阻塞 OkHttp 调用，不影响其它并发来源。
        val baseCallClient = buildClient(proxyUrl, timeoutSec = SEARCH_CLIENT_TIMEOUT_SEC)
        val isolatedClient = baseCallClient.newBuilder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 6
            })
            .build()
        withSourceCancellation(isolatedClient) { client ->
            var missingPages = emptyList<Int>()
            val rawItems = when (normalizedSourceId) {
                "animes" -> searchAnimes(client, q)
                "nyaa" -> searchNyaa(client, q)
                "tpb" -> searchTpb(client, q)
                "clm" -> searchClm(client, q, mode, mirrors).also { missingPages = it.missingPages }.rows
                "knaben" -> searchKnaben(client, q)
                "acgnx" -> searchAcgnx(client, q)
                "torrents_csv" -> searchTorrentsCsv(client, q)
                "yts" -> searchYts(client, q)
                "dmhy" -> searchDmhy(client, q)
                "eztv" -> searchEztv(client, q, mode)
                "bt4g" -> searchBt4g(client, q)
                "solidtorrents" -> searchSolidTorrents(client, q)
                "bangumi_moe" -> searchBangumiMoe(client, q)
                "mikan" -> searchMikan(client, q)
                "tokyotosho" -> searchTokyoTosho(client, q)
                "limetorrents" -> searchLimeTorrents(client, q)
                "torrentdownloads" -> searchTorrentDownloads(client, q)
                "bitsearch" -> searchBitsearch(client, q)
                "btgoogle" -> searchBtgoogle(client, q)
                "animetosho" -> searchAnimetosho(client, q)
                "rutor" -> searchRutor(client, q)
                else -> emptyList()
            }

            // 统一出口清洗：即使某个解析分支遗漏，也保证返回的做种/下载数只有合法值或 null。
            // 阶段 35：所有来源 title 在此统一规范化（去首尾 + 折叠连续 Unicode 空白），
            // 发生在精准匹配过滤之前，保持过滤语义不变。
            val safeItems = rawItems.map { item ->
                item.copy(
                    title = HashAndFormat.normalizeTitle(item.title),
                    seeders = HashAndFormat.sanitizePeers(item.seeders),
                    leechers = HashAndFormat.sanitizePeers(item.leechers),
                ).checked()
            }
            val rows = if (mode == MatchMode.PRECISE) {
                safeItems.filter { item -> HashAndFormat.isPreciseMatch(item.title, q) }
            } else {
                safeItems
            }
            SourceSearchResult(rows, missingPages)
        }
    }

    suspend fun checkAllHealth(mirrors: String, proxyUrl: String, enabledSources: Set<String>): List<HealthResult> = coroutineScope {
        val fastProbeClient = buildClient(proxyUrl, timeoutSec = HEALTH_PROBE_TIMEOUT_SEC)
        val slowProbeClient = buildClient(proxyUrl, timeoutSec = HEALTH_TOKYOTOSHO_TIMEOUT_SEC)
        val mirrorList = HashAndFormat.parseMirrors(mirrors)
        val semaphore = Semaphore(10)
        ALL_SOURCES.filter { it.id in enabledSources }.map { meta ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val start = System.currentTimeMillis()
                    // 阶段 16：只有 TokyoTosho 这类慢源放宽到 14s client / 15000ms 外层，其它来源仍 6s / 6500ms。
                    val isSlowSource = meta.id == "tokyotosho"
                    val probeClient = (if (isSlowSource) slowProbeClient else fastProbeClient).newBuilder()
                        .dispatcher(Dispatcher().apply {
                            maxRequests = 4
                            maxRequestsPerHost = 2
                        })
                        .build()
                    val probeTimeoutMs =
                        if (isSlowSource) HEALTH_TOKYOTOSHO_TIMEOUT_MS else HEALTH_PROBE_TIMEOUT_MS
                    try {
                        val detail = withTimeoutOrNull(probeTimeoutMs) {
                            withSourceCancellation(probeClient) { client ->
                                probeSource(client, meta.id, mirrorList)
                            }
                        }
                        val elapsed = System.currentTimeMillis() - start
                        if (detail == null) {
                            HealthResult(
                                id = meta.id,
                                label = meta.label,
                                ok = false,
                                latencyMs = elapsed,
                                detail = "探测超时",
                            )
                        } else {
                            HealthResult(
                                id = meta.id,
                                label = meta.label,
                                ok = true,
                                latencyMs = elapsed,
                                detail = detail,
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        val elapsed = System.currentTimeMillis() - start
                        // 原始异常可能包含网络地址或凭据。日志仅记来源及异常类型。
                        Log.w(HEALTH_LOG_TAG, "health probe ${meta.id} failed: ${e.javaClass.name}")
                        HealthResult(
                            id = meta.id,
                            label = meta.label,
                            ok = false,
                            latencyMs = elapsed,
                            // 阶段 39：健康错误与来源搜索错误统一经异常归类（429/503/504 映射、明确短文案保留）。
                            detail = NetworkPolicy.friendlyExceptionMessage(
                                e,
                                proxyConfigured = parseProxy(proxyUrl) != null,
                            ).take(120),
                        )
                    }
                }
            }
        }.awaitAll()
    }

    /**
     * 阶段 16：改为 suspend，TokyoTosho 健康探测复用双镜像并行竞速 [fetchFirst]。
     */
    private suspend fun probeSource(client: OkHttpClient, sourceId: String, mirrors: List<String>): String {
        if (sourceId == "solidtorrents" || sourceId == "bitsearch") {
            // 阶段 37：API 429 时回退同站 HTML；共享额度未重置前直接探测 HTML，不再重复撞 API。
            return probeSolidBitsearch(client, sourceId)
        }
        if (sourceId == "tokyotosho") {
            // 与搜索使用同一组镜像（.se + tokyo-tosho.net）并行请求，首个通过 RSS 校验的响应即成功。
            fetchFirst(
                client,
                TOKYO_TOSHO_BASE_URLS.map { it + urlEnc("frieren") },
                // 阶段 89：零结果时站点只返回 RSS 尾部（`</channel> </rss>`），同样是可用镜像。
                isValid = { TokyoToshoRssPolicy.looksLikeRss(it) },
            )
            return "HTTP 200"
        }
        val probeContext = currentCoroutineContext()
        val req = when (sourceId) {
            "animes" -> getRequest("https://api.animes.garden/resources?search=test&limit=1")
            "nyaa" -> getRequest("https://nyaa.si/?page=rss&c=0_0&f=0&q=test")
            "tpb" -> getRequest("https://apibay.org/q.php?cat=0&q=ubuntu")
            // 阶段 21（审计次级）：只有 2xx 才算镜像健康；403/404/429 等 4xx 记录错误并继续尝试后续镜像，
            // 全部失败抛出最后一次错误（由 checkAllHealth 的 catch 统一走 NetworkPolicy.friendlyMessage）。
            "clm" -> return HealthProbePolicy.probeClmMirrors(mirrors) { m ->
                probeContext.ensureActive()
                val r = getRequest("https://$m/")
                client.newCall(r).execute().use { resp ->
                    // 阶段 88：只看状态码会把死镜像的 JS 跳转页判成可用，必须同时校验页面内容；
                    // 抛异常由 probeClmMirrors 记录并继续尝试下一个镜像。
                    if (!ClmPagePolicy.looksValid(resp.body?.string().orEmpty())) {
                        throw IllegalStateException("非磁力猫页面")
                    }
                    resp.code
                }
            }
            "knaben" -> Request.Builder()
                .url("https://api.knaben.org/v1")
                .header("User-Agent", USER_AGENT)
                .post("""{"query":"ubuntu","size":1,"order_by":"seeders","order_direction":"desc"}""".toRequestBody(JSON_MEDIA))
                .build()
            "acgnx" -> getRequest("https://share.acgnx.se/rss.xml?keyword=test")
            "torrents_csv" -> getRequest("https://torrents-csv.com/service/search?q=ubuntu&size=1")
            "yts" -> getRequest("https://movies-api.accel.li/api/v2/list_movies.json?query_term=matrix&limit=1")
            "dmhy" -> getRequest("https://www.dmhy.org/topics/rss/rss.xml?keyword=test")
            "eztv" -> getRequest("https://eztvx.to/api/get-torrents?limit=1&page=1")
            "bt4g" -> getRequest("https://bt4gprx.com/search?q=ubuntu&page=rss")
            "solidtorrents" -> getRequest("https://solidtorrents.eu/api/v1/search?q=ubuntu&category=all&sort=seeders")
            "bangumi_moe" -> Request.Builder()
                .url("https://bangumi.moe/api/v2/torrent/search")
                .header("User-Agent", USER_AGENT)
                .post("""{"query":"frieren","p":1}""".toRequestBody(JSON_MEDIA))
                .build()
            "mikan" -> getRequest("https://mikanani.me/RSS/Search?searchstr=frieren")
            "limetorrents" -> getRequest(HealthProbePolicy.limeSearchUrl("ubuntu"))
            "torrentdownloads" -> getRequest("https://www.torrentdownloads.pro/rss.xml?type=search&search=ubuntu")
            "bitsearch" -> getRequest("https://bitsearch.eu/api/v1/search?q=ubuntu&page=1&limit=1&sort=seeders&order=desc")
            "btgoogle" -> getRequest("https://btgoogle.com/partials/search/results?q=ubuntu&sort=relevance&page=1")
            "animetosho" -> getRequest("https://animetosho.org/search?q=frieren&page=0")
            "rutor" -> getRequest("https://rutor.info/search/0/0/100/0/ubuntu")
            else -> throw IllegalArgumentException("Unknown source: $sourceId")
        }
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            if (sourceId == "animes" || sourceId == "tpb" || sourceId == "torrents_csv") {
                HealthProbePolicy.validateJson(sourceId, resp.peekBody(2L * 1024 * 1024).string())
            } else if (sourceId == "nyaa" || sourceId == "dmhy" || sourceId == "mikan" ||
                sourceId == "limetorrents" || sourceId == "torrentdownloads") {
                val rss = if (sourceId == "limetorrents" || sourceId == "torrentdownloads") {
                    readSourceRss(resp)
                } else resp.peekBody(4L * 1024 * 1024).string()
                HealthProbePolicy.validateRss(sourceId, rss)
            } else if (sourceId == "animetosho") {
                parseAnimeTosho(resp.peekBody(4L * 1024 * 1024).string())
            }
            return "HTTP ${resp.code}"
        }
    }

    /**
     * 阶段 37：SolidTorrents / BitSearch 健康探测复用搜索的「共享额度 + HTML 回退」链路。
     * 查询词与旧 API 探测一致（`ubuntu`）；API 200 或 HTML 2xx 且可解析均视为健康（0 结果也算可用）。
     */
    private suspend fun probeSolidBitsearch(client: OkHttpClient, sourceId: String): String {
        val fetcher = SolidBitsearchSearch.Fetcher { url -> fetchSourceResponse(client, url) }
        SolidBitsearchSearch.search(
            source = sourceId,
            query = "ubuntu",
            fetcher = fetcher,
            parseApiJson = { body ->
                if (sourceId == SolidBitsearchSearch.SOURCE_SOLID) {
                    SolidTorrentsParser.parse(body)
                } else {
                    BitsearchJsonParser.parse(body)
                }
            },
            parseHtml = { html, baseUrl -> TorrentListHtmlParser.parse(html, sourceId, baseUrl) },
        )
        return "HTTP 200"
    }

    // --- 1. Anime Garden ---
    private fun searchAnimes(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://api.animes.garden/resources?search=${urlEnc(query)}&limit=50"
        val body = execGet(client, url)
        // 阶段 35：解析委托纯 Kotlin AnimeGardenParser（发布者 fansub.name 优先 → publisher.name；
        // 标题规范化；上游 type 原样保留，仅空白才回退标题）。
        return AnimeGardenParser.parse(body)
    }

    // --- 2. Nyaa RSS ---
    private fun searchNyaa(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://nyaa.si/?page=rss&c=0_0&f=0&q=${urlEnc(query)}"
        val xml = execGet(client, url)
        HealthProbePolicy.validateRss(xml)
        return RSS_ITEM_RE.findAll(xml).mapIndexedNotNull { idx, match ->
            val block = match.groupValues[1]
            val title = extractXmlTag(block, "title") ?: return@mapIndexedNotNull null
            val torrent = extractXmlTag(block, "link")
            val href = extractXmlTag(block, "guid")
            val pubDate = extractXmlTag(block, "pubDate")
            val seeders = HashAndFormat.parsePeerText(extractXmlTag(block, "nyaa:seeders"))
            val leechers = HashAndFormat.parsePeerText(extractXmlTag(block, "nyaa:leechers"))
            val hash = HashAndFormat.normalizeInfoHash(extractXmlTag(block, "nyaa:infoHash"))
            val size = HashAndFormat.parseSize(extractXmlTag(block, "nyaa:size"))
            val catId = extractXmlTag(block, "nyaa:categoryId").orEmpty()
            val catName = extractXmlTag(block, "nyaa:category").orEmpty()
            // 阶段 33：Nyaa 4_*（Live Action）标题命中特摄词表 → 特摄，否则 日剧；其它类别映射不变。
            val type = HashAndFormat.nyaaTypeFromCategory(catId, catName, title)
            BtItem(
                id = "nyaa:${hash ?: idx}",
                title = title,
                source = "nyaa",
                sources = listOf("nyaa"),
                type = type,
                size = size,
                createdAt = pubDate,
                magnet = HashAndFormat.magnetOf(hash, title),
                torrent = torrent,
                href = href,
                seeders = seeders,
                leechers = leechers,
                infoHash = hash,
            )
        }.toList()
    }

    // --- 3. The Pirate Bay (apibay.org) ---
    private fun searchTpb(client: OkHttpClient, query: String): List<BtItem> {
        if (!query.any { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) {
            return emptyList()
        }
        val url = "https://apibay.org/q.php?cat=0&q=${urlEnc(query)}"
        val body = execGet(client, url)
        val arr = json.parseToJsonElement(body).jsonArray
        // 阶段 30：委托 TpbParser（纯 Kotlin、可单测）：name 单遍 HTML 实体解码后贯穿 title/type/magnet dn。
        val parsed = TpbParser.parseHits(arr)
        return parsed.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
    }

    // --- 4. 磁力猫 v3.0 ---
    private suspend fun searchClm(
        client: OkHttpClient,
        query: String,
        mode: MatchMode,
        mirrors: String,
    ): SourceSearchResult {
        val startedAt = System.nanoTime()
        val effectiveQuery = if (mode == MatchMode.BROAD) pickClmBroadKeyword(query) else query
        val b64 = Base64.getEncoder().encodeToString(effectiveQuery.toByteArray(Charsets.UTF_8))
        val mirrorList = HashAndFormat.parseMirrors(mirrors)
        var lastError: Exception? = null

        for (mirror in mirrorList) {
            currentCoroutineContext().ensureActive()
            try {
                // 阶段 86：一次搜索内共享会话 cookie，额外页不再各自重过验证门。
                val session = ClmSession()
                val searchUrl = "https://$mirror/search?word=${urlEnc(b64)}&sort=time&p=1"
                val html = fetchClmPageWithGate(client, searchUrl, session)
                val firstItems = parseClmHtml(html, mirror)
                if (firstItems.isNotEmpty()) {
                    // 阶段 85：第 1 页成功后按站点页码追加抓取，预算不足时只返回第 1 页。
                    val maxPage = ClmMultiPagePolicy.maxPageOf(html)
                    val extra = fetchClmExtraPages(
                        client = client,
                        b64 = b64,
                        mirror = mirror,
                        pages = ClmMultiPagePolicy.extraPages(maxPage),
                        advertised = maxPage != null,
                        budgetMs = ClmMultiPagePolicy.extraBudgetMs((System.nanoTime() - startedAt) / 1_000_000L),
                        session = session,
                    )
                    return extra.copy(rows = ClmMultiPagePolicy.mergePages(listOf(firstItems, extra.rows)))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null) throw lastError
        return SourceSearchResult(emptyList())
    }

    /**
     * 阶段 85：并发抓取 CLM 额外页（最多 [ClmMultiPagePolicy.PAGE_PARALLEL] 路），
     * 按页码顺序保留已完成页；预算耗尽或单页失败只丢对应页，不影响已到达的结果。
     */
    private suspend fun fetchClmExtraPages(
        client: OkHttpClient,
        b64: String,
        mirror: String,
        pages: List<Int>,
        advertised: Boolean,
        budgetMs: Long,
        session: ClmSession,
    ): SourceSearchResult = ClmMultiPagePolicy.fetchExtras(
        pages, budgetMs, advertised,
        cancelCalls = { client.dispatcher.cancelAll() },
    ) { page ->
        val url = "https://$mirror/search?word=${urlEnc(b64)}&sort=time&p=$page"
        // 额外页预算短于整个来源预算；超时后不得再发验证门后续请求。
        val pageClient = client.guardRequests(this)
        parseClmHtml(fetchClmPageWithGate(pageClient, url, session), mirror)
    }

    private fun pickClmBroadKeyword(query: String): String {
        val tokens = query.trim().split(WHITESPACE_RE).filter { it.isNotEmpty() }
        if (tokens.size <= 1) return query.trim()
        val meaningful = tokens.filterNot { SPEC_NOISE_RE.matches(it) }
        return (meaningful.ifEmpty { tokens }).maxByOrNull { it.length } ?: tokens.first()
    }

    private fun fetchClmPageWithGate(client: OkHttpClient, url: String, session: ClmSession? = null): String {
        // 阶段 86：已有会话 cookie 时直接带上，站点通常一次 GET 就返回真实列表页。
        val seededCookie = session?.cookieHeader()
        val firstReq = if (seededCookie.isNullOrEmpty()) {
            getRequest(url)
        } else {
            getRequest(url).newBuilder().header("Cookie", seededCookie).build()
        }
        client.newCall(firstReq).execute().use { resp ->
            val html = resp.body?.string().orEmpty()
            val needsGate = html.contains("act=challenge", ignoreCase = true) ||
                html.contains("点击访问") ||
                (resp.code == 200 && !html.contains("/information/") && html.contains("challenge", ignoreCase = true))
            if (!needsGate) {
                session?.absorb(resp.headers("Set-Cookie"))
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                // 阶段 88：内容不是磁力猫页面（死镜像 JS 跳转页 / 验证页 / 停放页）视为该镜像失败，
                // 由 searchClm 故障转移到下一台镜像，避免静默返回 0 条。
                if (!ClmPagePolicy.looksValid(html)) throw IllegalStateException("镜像返回非磁力猫页面")
                return html
            }

            val cookieMap = LinkedHashMap<String, String>()
            session?.snapshot()?.forEach { (k, v) -> cookieMap[k] = v }
            collectCookies(resp.headers("Set-Cookie"), cookieMap)
            session?.absorb(resp.headers("Set-Cookie"))

            val challengeReq = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", url)
                .apply {
                    if (cookieMap.isNotEmpty()) header("Cookie", formatCookies(cookieMap))
                }
                .post(FormBody.Builder().add("act", "challenge").build())
                .build()

            client.newCall(challengeReq).execute().use { gateResp ->
                collectCookies(gateResp.headers("Set-Cookie"), cookieMap)
                session?.absorb(gateResp.headers("Set-Cookie"))
                gateResp.body?.string()
            }

            val secondReq = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", url)
                .apply {
                    if (cookieMap.isNotEmpty()) header("Cookie", formatCookies(cookieMap))
                }
                .get()
                .build()

            client.newCall(secondReq).execute().use { secondResp ->
                session?.absorb(secondResp.headers("Set-Cookie"))
                if (!secondResp.isSuccessful) throw IllegalStateException("HTTP ${secondResp.code}")
                val secondHtml = secondResp.body?.string().orEmpty()
                if (!ClmPagePolicy.looksValid(secondHtml)) throw IllegalStateException("镜像返回非磁力猫页面")
                return secondHtml
            }
        }
    }

    private fun collectCookies(setCookies: List<String>, target: MutableMap<String, String>) {
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                target[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
            }
        }
    }

    private fun formatCookies(cookies: Map<String, String>): String =
        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    private fun parseClmHtml(html: String, mirror: String): List<BtItem> {
        val matches = CLM_LINK_RE.findAll(html).toList()
        val seen = HashSet<String>()
        val items = ArrayList<BtItem>(matches.size)

        for (i in matches.indices) {
            val m = matches[i]
            val hrefPath = m.groupValues[1]
            val b32Id = m.groupValues[2]
            val hash = HashAndFormat.normalizeInfoHash(b32Id) ?: continue
            if (!seen.add(hash)) continue

            val title = cleanHtmlText(m.groupValues[3])
            if (title.isBlank()) continue

            val windowEnd = if (i + 1 < matches.size) matches[i + 1].range.first else minOf(html.length, m.range.last + 800)
            val snippet = html.substring(m.range.last, windowEnd)
            val size = CLM_SIZE_RE.find(snippet)?.groupValues?.get(1)?.let { HashAndFormat.parseSize(it) }
            val date = CLM_DATE_RE.find(snippet)?.groupValues?.get(1)
            val fullHref = if (hrefPath.startsWith("http")) hrefPath else "https://$mirror/${hrefPath.trimStart('/')}"

            items.add(
                BtItem(
                    id = "clm:$hash",
                    title = title,
                    source = "clm",
                    sources = listOf("clm"),
                    type = normalizeCategory("", title),
                    size = size,
                    createdAt = date,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    href = fullHref,
                    infoHash = hash,
                )
            )
        }
        return items
    }

    // --- 5. Knaben ---
    private fun searchKnaben(client: OkHttpClient, query: String): List<BtItem> {
        val payload = """{"query":${jsonQuote(query)},"size":50,"order_by":"seeders","order_direction":"desc"}"""
        val req = Request.Builder()
            .url("https://api.knaben.org/v1")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val root = json.parseToJsonElement(body).jsonObject
        val hits = root["hits"]?.jsonArray ?: return emptyList()
        // 阶段 26：字段解析统一委托纯 Kotlin KnabenParser：
        // cachedOrigin 优先（origin 回退）、provider 归一化、liveSeeders/livePeers 优先、
        // 标题 HTML 实体解码一次，并用于 type 与 magnet 的 dn 兜底。
        return hits.mapIndexedNotNull { idx, el ->
            val obj = el.asObjOrNull() ?: return@mapIndexedNotNull null
            KnabenParser.parseHit(obj, idx)
        }
    }

    // --- 6. AcgnX 末日动漫 ---
    private fun searchAcgnx(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://share.acgnx.se/rss.xml?keyword=${urlEnc(query)}"
        val xml = execGet(client, url)
        // 阶段 34：解析委托纯 Kotlin AcgnxParser（体积优先 description/title 的 pipe size；
        // enclosure length 仅在无 pipe size 且 > 1024 时生效，length="1" 占位不再显示 1 B）。
        return AcgnxParser.parse(xml)
    }

    // --- 7. TorrentsCSV ---
    private fun searchTorrentsCsv(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://torrents-csv.com/service/search?q=${urlEnc(query)}&size=50"
        val body = execGet(client, url)
        // 阶段 35：解析委托纯 Kotlin TorrentsCsvParser（title 规范化 + 本地 magnet dn 用规范化标题）。
        val items = TorrentsCsvParser.parse(body)
        return if (query.isNotBlank()) {
            items.filter { HashAndFormat.broadMatchScore(it.title, query) > 0 }
        } else {
            items
        }
    }

    // --- 8. YTS ---
    private suspend fun searchYts(client: OkHttpClient, query: String): List<BtItem> {
        val primaryUrl = "https://movies-api.accel.li/api/v2/list_movies.json?query_term=${urlEnc(query)}&limit=20"
        val fallbackUrl = "https://yts.lt/api/v2/list_movies.json?query_term=${urlEnc(query)}&limit=20"
        val body = fetchFirst(client, listOf(primaryUrl, fallbackUrl))
        // 阶段 35：解析委托纯 Kotlin YtsParser：
        //  - createdAt 优先 date_uploaded_unix（>0）→ ISO-8601 UTC，仅缺失/非法才回退 date_uploaded
        //    （旧逻辑先取无时区 +02:00 本地串并被当 UTC，固定快 2 小时）；
        //  - 品牌 publisher = "YTS"；title 规范化 + 本地 magnet dn 用规范化标题；genres 映射保持不变。
        val result = YtsParser.parse(body)
        return if (query.isNotBlank()) {
            result.filter { HashAndFormat.broadMatchScore(it.title, query) > 0 }
        } else {
            result
        }
    }

    // --- 9. DMHY 直连 RSS ---
    private fun searchDmhy(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://www.dmhy.org/topics/rss/rss.xml?keyword=${urlEnc(query)}"
        val xml = execGet(client, url)
        HealthProbePolicy.validateRss(xml)
        // 阶段 33 补：解析委托纯 Kotlin DmhyParser（磁力 enclosure 原样保留/torrent/size 占位语义见 DmhyParser）。
        return DmhyParser.parse(xml)
    }

    // --- 10. EZTV ---
    private fun searchEztv(client: OkHttpClient, query: String, mode: MatchMode): List<BtItem> {
        val url = "https://eztvx.to/api/get-torrents?limit=100&page=1"
        val body = execGet(client, url)
        return parseEztv(body) { title -> EztvMatcher.matches(title, query, mode) }
    }

    internal fun parseEztv(body: String, accepts: (String) -> Boolean): List<BtItem> {
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["torrents"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el.asObjOrNull() ?: return@mapNotNull null
            val rawId = obj.str("id")
            if (rawId == "0") return@mapNotNull null
            val title = obj.str("title") ?: obj.str("filename") ?: return@mapNotNull null
            // 阶段 25：EZTV 不支持关键词检索，本地过滤改用三端统一的 HARD/SOFT/停用词规则；
            // 不再用旧的「全 token 子串 OR」broadMatchScore 预过滤（否则 the/us 会命中大量无关最新剧集）。
            if (!accepts(title)) return@mapNotNull null
            val hash = HashAndFormat.normalizeInfoHash(obj.str("hash"))
                ?: HashAndFormat.infoHashOf(obj.str("magnet_url"))
            val createdUnix = obj.lng("date_released_unix")
            val createdAt = createdUnix?.takeIf { it > 0L }?.let { Instant.ofEpochSecond(it).toString() }
            BtItem(
                id = "eztv:${rawId ?: hash ?: title.hashCode()}",
                title = title,
                source = "eztv",
                sources = listOf("eztv"),
                // EZTV 只索引英文剧集（TV series），来源明确类型 → 剧集。
                type = "剧集",
                size = obj.lng("size_bytes"),
                createdAt = createdAt,
                magnet = obj.str("magnet_url") ?: HashAndFormat.magnetOf(hash, title),
                torrent = obj.str("torrent_url"),
                seeders = obj.peerVal("seeds"),
                leechers = obj.peerVal("peers"),
                infoHash = hash,
                publisher = "EZTV",
            ).checked()
        }
    }

    // --- 12. BT4G (DHT RSS with direct magnet, size, format, date) ---
    // 阶段 31：description 的 size/format/hash 解析与 type 统一委托纯 Kotlin Bt4gParser（对齐插件/桌面）。
    // HTTP、非 RSS 挑战页异常与查询参数保持原样。
    private fun searchBt4g(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://bt4gprx.com/search?q=${urlEnc(query)}&page=rss"
        val xml = execGet(client, url)
        if (xml.contains("<html", ignoreCase = true) && !xml.contains("<rss", ignoreCase = true)) {
            throw IllegalStateException("BT4G 返回非 RSS 页面")
        }
        return Bt4gParser.parse(xml)
    }

    // --- 13. SolidTorrents (JSON API with infohash, seeders, leechers) ---
    private suspend fun searchSolidTorrents(client: OkHttpClient, query: String): List<BtItem> {
        val fetcher = SolidBitsearchSearch.Fetcher { url -> fetchSourceResponse(client, url) }
        // 阶段 37：API 优先；免费额度 429（limit.resetAt）→ 记录 Solid/BitSearch 共享额度 → 同站 HTML 回退。
        // 阶段 22：类别映射与 JSON 解析统一委托纯 Kotlin 解析器（真实 API category 语义见 SolidTorrentsParser）。
        val items = SolidBitsearchSearch.search(
            source = SolidBitsearchSearch.SOURCE_SOLID,
            query = query,
            fetcher = fetcher,
            parseApiJson = { raw -> SolidTorrentsParser.parse(raw) },
            parseHtml = { html, baseUrl ->
                TorrentListHtmlParser.parse(html, SolidBitsearchSearch.SOURCE_SOLID, baseUrl)
            },
        ).map { item ->
            // 阶段38：API / HTML 两条路径的 provider 都对齐插件/桌面（SolidTorrentsParser 未改动，
            // 在统一出口补齐源名；已有非空 provider 不覆盖）。
            if (item.provider.isBlank()) item.copy(provider = item.source) else item
        }
        return if (query.isNotBlank()) {
            items.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
        } else {
            items
        }
    }

    // --- 14. Bangumi.moe (萌番组 JSON API with direct magnet) ---
    private fun searchBangumiMoe(client: OkHttpClient, query: String): List<BtItem> {
        val payload = """{"query":${jsonQuote(query)},"p":1}"""
        val req = Request.Builder()
            .url("https://bangumi.moe/api/v2/torrent/search")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()
        val raw = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        // 阶段 34：解析委托纯 Kotlin BangumiMoeParser（标题 trim 后再用于 title/type/torrent URL/magnet dn）。
        return BangumiMoeParser.parse(raw)
    }

    // --- 15. Mikan Project (蜜柑计划 RSS) ---
    private suspend fun searchMikan(client: OkHttpClient, query: String): List<BtItem> {
        val enc = urlEnc(query)
        val content = fetchFirst(
            client,
            listOf(
                "https://mikanani.me/RSS/Search?searchstr=$enc",
                "https://mikanime.tv/RSS/Search?searchstr=$enc",
            ),
            isValid = HealthProbePolicy::isValidRss,
        )
        // 阶段 34：解析委托纯 Kotlin MikanParser（contentLength 优先；enclosure length 仅 > 1024 才生效）。
        return MikanParser.parse(content)
    }

    // --- 16. TokyoTosho (RSS with Base32/Hex magnet, Size, Submitter) ---
    private suspend fun searchTokyoTosho(client: OkHttpClient, query: String): List<BtItem> {
        // 并行竞速：.se 与 tokyo-tosho.net 同时请求，首个通过 RSS 校验的结果立即返回并取消其余请求。
        val content = fetchFirst(
            client,
            TOKYO_TOSHO_BASE_URLS.map { it + urlEnc(query) },
            // 阶段 89：零结果时站点只返回 RSS 尾部（`</channel> </rss>`），旧校验把它当「非 RSS」错误；
            // 统一交给 TokyoToshoRssPolicy：正常 RSS、合法空尾部可通过，HTML 拦截页与垃圾仍被拒绝。
            isValid = { TokyoToshoRssPolicy.looksLikeRss(it) },
        )
        if (content.contains("<html", ignoreCase = true) && !content.contains("<rss", ignoreCase = true)) {
            throw IllegalStateException("TokyoTosho 返回非 RSS 页面")
        }
        // 阶段 89：只有 RSS 尾部的 200 响应是合法空结果，直接返回空列表。
        if (TokyoToshoRssPolicy.isEmptyRss(content)) return emptyList()
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        val sizeRe = Regex("(?i)Size:\\s*([\\d.,]+\\s*(?:TiB|TB|GiB|GB|MiB|MB|KiB|KB|B))")
        val subRe = Regex("(?i)Submitter:\\s*([^<\\n]+)")
        for ((idx, m) in RSS_ITEM_RE.findAll(content).withIndex()) {
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val cat = extractXmlTag(block, "category").orEmpty()
            val link = extractXmlTag(block, "link")
            val guid = extractXmlTag(block, "guid")
            val pubDate = extractXmlTag(block, "pubDate")
            val desc = extractXmlTag(block, "description").orEmpty()
            val magnet = MAGNET_RE.find(desc)?.value
            val identity = HashAndFormat.resolveIdentity(null, magnet)
            if (!identity.admit(seen)) continue
            val hash = identity.hash
            val sizeStr = sizeRe.find(desc)?.groupValues?.get(1)
            val submitter = subRe.find(desc)?.groupValues?.get(1)?.trim().orEmpty()
            val torrentUrl = link?.takeIf { it.startsWith("http") && it.contains(".torrent", ignoreCase = true) }
            items.add(
                BtItem(
                    id = "tokyotosho:${hash ?: identity.v2 ?: items.size}",
                    title = title,
                    source = "tokyotosho",
                    sources = listOf("tokyotosho"),
                    // TokyoTosho 按来源类别映射（Raws→RAW、Anime→动画、Batch→合集…），与插件/桌面一致；
                    // 纯动画标题兜底 animeSourceType 仅用于萌番组/蜜柑计划/AnimeTosho。
                    type = normalizeCategory(cat, title),
                    size = HashAndFormat.parseSize(sizeStr),
                    createdAt = pubDate,
                    magnet = if (identity.v2 == null) HashAndFormat.magnetOf(hash, title) else identity.magnet,
                    torrent = torrentUrl,
                    href = guid?.takeIf { it.startsWith("http") },
                    publisher = submitter,
                    infoHash = hash,
                    isolated = identity.conflict,
                ).checked()
            )
        }
        return items
    }

    // --- 17. LimeTorrents (RSS with infoHash in enclosure, size, seeders) ---
    private fun searchLimeTorrents(client: OkHttpClient, query: String): List<BtItem> {
        val url = HealthProbePolicy.limeSearchUrl(query)
        val xml = execSourceRss(client, url)
        // 阶段 35：解析委托纯 Kotlin LimeParser（title 规范化 + 本地 magnet dn 用规范化标题）。
        val items = LimeParser.parse(xml)
        return if (query.isNotBlank()) {
            items.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
        } else {
            items
        }
    }

    // --- 18. TorrentDownloads (RSS with exact info_hash, size, seeders, leechers) ---
    private fun searchTorrentDownloads(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://www.torrentdownloads.pro/rss.xml?type=search&search=${urlEnc(query)}"
        val items = parseTorrentDownloads(execSourceRss(client, url))
        return if (query.isNotBlank()) {
            items.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
        } else {
            items
        }
    }

    internal fun parseTorrentDownloads(xml: String): List<BtItem> {
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        HealthProbePolicy.readResultRss("torrentdownloads", xml) { fields ->
            val title = fields["title"] ?: return@readResultRss
            val hash = HashAndFormat.normalizeInfoHash(fields["info_hash"]) ?: return@readResultRss
            if (!seen.add(hash)) return@readResultRss
            val cat = fields["category"].orEmpty()
            val link = fields["link"]
            val pubDate = fields["pubdate"]
            val sizeStr = fields["size"]
            val seeds = HashAndFormat.parsePeerText(fields["seeders"])
            val leech = HashAndFormat.parsePeerText(fields["leechers"])
            val href = link?.let { if (it.startsWith("http")) it else "https://www.torrentdownloads.pro$it" }
            items.add(
                BtItem(
                    id = "torrentdownloads:$hash",
                    title = title,
                    source = "torrentdownloads",
                    sources = listOf("torrentdownloads"),
                    type = normalizeCategory(cat, title),
                    size = HashAndFormat.parseSize(sizeStr),
                    createdAt = pubDate,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    href = href,
                    seeders = seeds,
                    leechers = leech,
                    infoHash = hash,
                    format = cat.takeIf { it.isNotBlank() },
                )
            )
        }
        return items
    }

    // --- 19. BitSearch (JSON API with infohash, seeders, leechers, size, updatedAt; 阶段 37 HTML 回退) ---
    private suspend fun searchBitsearch(client: OkHttpClient, query: String): List<BtItem> {
        val fetcher = SolidBitsearchSearch.Fetcher { url -> fetchSourceResponse(client, url) }
        // 阶段 37：API 优先；免费额度 429 → 与 SolidTorrents 共享额度记录 → 同站 HTML 回退。
        // JSON 解析抽到 BitsearchJsonParser（语义不变），HTML 解析与 Solid 共用 TorrentListHtmlParser。
        return SolidBitsearchSearch.search(
            source = SolidBitsearchSearch.SOURCE_BITSEARCH,
            query = query,
            fetcher = fetcher,
            parseApiJson = { body -> BitsearchJsonParser.parse(body) },
            parseHtml = { html, baseUrl ->
                TorrentListHtmlParser.parse(html, SolidBitsearchSearch.SOURCE_BITSEARCH, baseUrl)
            },
        )
    }

    // --- 20. BTGoogle (partial HTML with magnet, seeders, size, date) ---
    private fun searchBtgoogle(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://btgoogle.com/partials/search/results?q=${urlEnc(query)}&sort=relevance&page=1"
        val html = execGet(client, url)
        val rows = BTGOOGLE_ROW_RE.split(html).drop(1)
            .filter { it.contains("data-magnet", ignoreCase = true) }
        if (rows.isEmpty()) {
            val noResults = html.contains("No results", ignoreCase = true) ||
                Regex("(?i)Found\\s*<strong>\\s*0").containsMatchIn(html)
            if (noResults) return emptyList()
            throw IllegalStateException("BTGoogle 返回异常页面")
        }
        val items = ArrayList<BtItem>(rows.size)
        val seen = HashSet<String>()
        for (row in rows) {
            val magnetEncoded = BTGOOGLE_MAGNET_RE.find(row)?.groupValues?.get(1) ?: continue
            // BTGoogle 部分行的 data-magnet 是双重转义（&amp;amp;），这里只从中取 hash，
            // 再统一用 magnetOf 构造干净的磁力链，避免把 &amp; 带进 tracker 参数。
            val magnetRaw = decodeHtmlEntities(magnetEncoded).trim()
            if (!magnetRaw.startsWith("magnet:?", ignoreCase = true)) continue
            val identity = HashAndFormat.resolveIdentity(null, magnetRaw)
            if (!identity.admit(seen)) continue
            val hash = identity.hash

            val nameMatch = BTGOOGLE_NAME_RE.find(row)
            val title = nameMatch?.let { cleanHtmlText(it.groupValues[2]) }?.takeIf { it.isNotBlank() } ?: continue
            val hrefPath = nameMatch?.groupValues?.get(1)
                ?.let { BTGOOGLE_HREF_RE.find(it)?.groupValues?.get(1) }

            val sizeText = BTGOOGLE_SIZE_RE.find(row)?.groupValues?.get(1)?.let { cleanHtmlText(it) }
            val seedText = BTGOOGLE_SEED_RE.find(row)?.groupValues?.get(1)?.let { cleanHtmlText(it) }
            val seeders = seedText
                ?.let { Regex("-?\\d+").find(it)?.value }
                ?.let { HashAndFormat.parsePeerText(it) }
            val srcList = BTGOOGLE_SRC_RE.findAll(row).map { cleanHtmlText(it.groupValues[1]) }.toList()
            val provider = srcList.getOrNull(0).orEmpty()
            val dateStr = srcList.getOrNull(1).orEmpty()
            val createdAt = if (Regex("\\d{4}-\\d{2}-\\d{2}").matches(dateStr)) {
                "${dateStr}T00:00:00.000Z"
            } else {
                null
            }

            items.add(
                BtItem(
                    id = "btgoogle:${hash ?: identity.v2 ?: items.size}",
                    title = title,
                    source = "btgoogle",
                    provider = provider,
                    sources = listOf("btgoogle"),
                    providers = listOfNotNull(provider.takeIf { it.isNotBlank() }),
                    type = normalizeCategory("", title),
                    size = HashAndFormat.parseSize(sizeText),
                    createdAt = createdAt,
                    magnet = if (identity.v2 == null) HashAndFormat.magnetOf(hash, title) else identity.magnet,
                    href = hrefPath?.let { if (it.startsWith("http")) it else "https://btgoogle.com${if (it.startsWith("/")) it else "/$it"}" },
                    seeders = seeders,
                    infoHash = hash,
                    isolated = identity.conflict,
                ).checked()
            )
        }
        return items
    }

    // --- 21. AnimeTosho (HTML with magnet, exact bytes, seeders, date, fileCount) ---
    private fun searchAnimetosho(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://animetosho.org/search?q=${urlEnc(query)}&page=0"
        return parseAnimeTosho(execGet(client, url))
    }

    private fun parseAnimeTosho(raw: String): List<BtItem> {
        val (html, starts) = HealthProbePolicy.animeListing(raw)
        if (starts.isEmpty()) return emptyList()
        val items = ArrayList<BtItem>(starts.size)
        val seen = HashSet<String>()
        for (i in starts.indices) {
            val start = starts[i]
            val end = if (i + 1 < starts.size) starts[i + 1] else html.length
            val block = html.substring(start, end)

            val linkBlock = ANIMETOSHO_LINK_RE.find(block)?.groupValues?.get(1) ?: continue
            val title = ANIMETOSHO_ANCHOR_RE.find(linkBlock)?.groupValues?.get(1)
                ?.let { cleanHtmlText(it) }?.takeIf { it.isNotBlank() } ?: continue
            val detailHref = ANIMETOSHO_HREF_RE.find(linkBlock)?.groupValues?.get(1)

            val magnet = ANIMETOSHO_MAGNET_RE.find(block)?.groupValues?.get(1)
                ?.let { decodeHtmlEntities(it).trim() }
                ?.takeIf { it.startsWith("magnet:?", ignoreCase = true) }
            val identity = HashAndFormat.resolveIdentity(null, magnet)
            if (!identity.admit(seen)) continue
            val hash = identity.hash

            val size = ANIMETOSHO_SIZE_RE.find(block)?.groupValues?.get(1)
                ?.replace(",", "")?.toLongOrNull()
                ?: ANIMETOSHO_SIZE_TEXT_RE.find(block)?.groupValues?.get(1)
                    ?.let { cleanHtmlText(it) }?.let { HashAndFormat.parseSize(it) }

            val slMatch = ANIMETOSHO_SL_RE.find(block)
            val seeders = HashAndFormat.parsePeerText(slMatch?.groupValues?.get(1))
            val leechers = HashAndFormat.parsePeerText(slMatch?.groupValues?.get(2))

            val createdAt = ANIMETOSHO_DATE_RE.find(block)?.let { m ->
                "${m.groupValues[3]}-${m.groupValues[2]}-${m.groupValues[1]}T${m.groupValues[4]}:${m.groupValues[5]}:00.000Z"
            }
            val fileCount = ANIMETOSHO_FILES_RE.find(block)?.groupValues?.get(1)?.toIntOrNull()
            val torrent = ANIMETOSHO_TORRENT_RE.find(block)?.groupValues?.get(1)

            items.add(
                BtItem(
                    id = "animetosho:${hash ?: identity.v2 ?: items.size}",
                    title = title,
                    source = "animetosho",
                    sources = listOf("animetosho"),
                    type = HashAndFormat.animeSourceType(title),
                    size = size,
                    createdAt = createdAt,
                    magnet = identity.magnet,
                    torrent = torrent,
                    href = detailHref,
                    seeders = seeders,
                    leechers = leechers,
                    infoHash = hash,
                    fileCount = fileCount,
                    isolated = identity.conflict,
                ).checked()
            )
        }
        check(items.isNotEmpty()) { "AnimeTosho 返回异常页面" }
        return items
    }

    // --- 22. Rutor (Russian HTML with magnet, seeders, size, date) ---
    private fun searchRutor(client: OkHttpClient, query: String): List<BtItem> {
        val q = query.replace("&", "AND")
        val url = "https://rutor.info/search/0/0/100/0/${urlEnc(q)}"
        val html = execGet(client, url)
        // 阶段 20：行解析抽到纯 Kotlin 对象 RutorParser，语义与旧实现一致（便于真实 HTML 回归测试）。
        return RutorParser.parseRutorHtml(html)
    }

    // --- Helpers ---
    private fun getRequest(url: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "*/*")
        .get()
        .build()

    private fun execSourceRss(client: OkHttpClient, url: String): String =
        client.newCall(getRequest(url)).execute().use { readSourceRss(it) }

    /** 两源探测和搜索读取同一完整文档，杜绝 4 MiB 截断点恰好落在 </rss> 之后误判成功。 */
    private fun readSourceRss(response: okhttp3.Response): String {
        if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
        val body = response.body ?: error("HTTP 返回内容无效")
        check(!body.source().request(4L * 1024 * 1024 + 1)) { "HTTP 返回内容无效" }
        return body.string()
    }

    private fun execGet(client: OkHttpClient, url: String): String {
        client.newCall(getRequest(url)).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    /**
     * 多镜像并行竞速：并发请求 [urls]，返回第一个「请求成功且通过 [isValid] 校验」的响应体，
     * 并立即取消其余请求；全部失败时抛出最后一个有意义的异常。用于替代原来的「串行尝试备胎」。
     */
    private suspend fun fetchFirst(
        client: OkHttpClient,
        urls: List<String>,
        isValid: (String) -> Boolean = { true },
    ): String = coroutineScope {
        if (urls.isEmpty()) throw IllegalStateException("无可用镜像")
        val winner = CompletableDeferred<String>()
        val lastFailure = AtomicReference<Exception>()
        val remaining = AtomicInteger(urls.size)
        val jobs = urls.map { url ->
            launch(Dispatchers.IO) {
                try {
                    val body = execGetSuspend(client, url)
                    if (isValid(body)) {
                        winner.complete(body)
                    } else {
                        lastFailure.set(IllegalStateException("HTTP 返回内容无效"))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastFailure.set(e)
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        winner.completeExceptionally(lastFailure.get() ?: IllegalStateException("所有镜像均不可达"))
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

    /**
     * 可取消的同步 GET：语义等价于 [execGet]，但把协程取消映射到 OkHttp 的 `Call.cancel()`，
     * 使阻塞的 socket 读写能立即被中断。这样 [fetchFirst] 在首个结果到达后能真正返回，
     * 而不是继续等待慢镜像的 callTimeout。
     */
    private suspend fun execGetSuspend(client: OkHttpClient, url: String): String =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(getRequest(url))
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        cont.resumeWith(Result.failure(IllegalStateException("HTTP ${resp.code}")))
                    } else {
                        cont.resumeWith(Result.success(resp.body?.string().orEmpty()))
                    }
                }
            } catch (e: Exception) {
                cont.resumeWith(Result.failure(e))
            }
        }

    /**
     * 阶段 37：读取一次 HTTP 响应（状态码 + 正文 + 最终 URL），不因 4xx/5xx 抛错，
     * 由 [SolidBitsearchSearch.search] 判定 429 额度回退；协程取消映射到 OkHttp `Call.cancel()`。
     */
    private suspend fun fetchSourceResponse(client: OkHttpClient, url: String): SolidBitsearchSearch.Response =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(getRequest(url))
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            try {
                call.execute().use { resp ->
                    cont.resumeWith(
                        Result.success(
                            SolidBitsearchSearch.Response(
                                url = resp.request.url.toString(),
                                code = resp.code,
                                body = resp.body?.string().orEmpty(),
                            )
                        )
                    )
                }
            } catch (e: Exception) {
                cont.resumeWith(Result.failure(e))
            }
        }

    private fun urlEnc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun jsonQuote(s: String): String = Json.encodeToString(s)

    private fun extractXmlTag(block: String, tag: String): String? {
        val re = Regex("(?is)<$tag\\b[^>]*>(.*?)</$tag>")
        val raw = re.find(block)?.groupValues?.get(1) ?: return null
        val unwrapped = raw.trim()
            .removePrefix("<![CDATA[")
            .removeSuffix("]]>")
            .trim()
        return decodeHtmlEntities(unwrapped).takeIf { it.isNotEmpty() }
    }

    private fun extractXmlAttr(block: String, tag: String, attr: String): String? {
        val tagRe = Regex("(?is)<$tag\\b([^>]*)/?>")
        val attrs = tagRe.find(block)?.groupValues?.get(1) ?: return null
        val attrRe = Regex("(?i)\\b$attr\\s*=\\s*[\"']([^\"']+)[\"']")
        val raw = attrRe.find(attrs)?.groupValues?.get(1) ?: return null
        return decodeHtmlEntities(raw.trim()).takeIf { it.isNotEmpty() }
    }

    private fun cleanHtmlText(raw: String): String =
        decodeHtmlEntities(HTML_TAG_RE.replace(raw, " "))
            .replace(WHITESPACE_RE, " ")
            .trim()

    // 阶段 26：单遍实体解码抽到 HashAndFormat（KnabenParser 复用同一实现，避免双重解码差异）。
    private fun decodeHtmlEntities(text: String): String = HashAndFormat.decodeHtmlEntities(text)

    /**
     * 阶段 11 起，分类统一委托给 [HashAndFormat.normalizeCategory]
     * （纯 Kotlin 实现，便于 JVM 单测；保留原有 raw 优先语义并新增 电影/剧集 与高置信标题回退）。
     */
    private fun normalizeCategory(raw: String, title: String): String =
        HashAndFormat.normalizeCategory(raw, title)

    private fun JsonElement.asObjOrNull(): JsonObject? = this as? JsonObject

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }

    private fun JsonObject.intVal(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.contentOrNull?.toIntOrNull()
    }
}

/**
 * 读取 JSON 对象的做种/下载数字段：委托 [HashAndFormat.parsePeerJson] 按 Long 原值校验后转 Int。
 * 4294967327 / 4294967324 这类 ~2^32 的溢出值、负数、浮点数、非数字字符串一律 → null（未知），0 保留。
 */
internal fun JsonObject.peerVal(key: String): Int? = HashAndFormat.parsePeerJson(this[key])
