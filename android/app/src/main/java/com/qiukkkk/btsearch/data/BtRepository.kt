package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.HealthResult
import com.qiukkkk.btsearch.model.MatchMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLEncoder
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

class BtRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * 共享底层连接池与调度器：所有派生 client（按 proxy/timeout 缓存）都通过它 newBuilder() 派生，
     * 共享同一批连接与线程，消除 22 源并发时的重复 TLS 握手与线程泄漏。
     */
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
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

        /** 解析代理地址，支持 http/https/socks/socks5 与 IPv4/域名/[ipv6]:port 格式。 */
        fun parseProxy(raw: String): Proxy? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            return runCatching {
                val lower = trimmed.lowercase(Locale.ROOT)
                val (type, hostPort) = when {
                    lower.startsWith("socks5://") -> Proxy.Type.SOCKS to trimmed.substring(9)
                    lower.startsWith("socks://") -> Proxy.Type.SOCKS to trimmed.substring(8)
                    lower.startsWith("http://") -> Proxy.Type.HTTP to trimmed.substring(7)
                    lower.startsWith("https://") -> Proxy.Type.HTTP to trimmed.substring(8)
                    else -> Proxy.Type.HTTP to trimmed
                }
                val cleanHostPort = hostPort.substringBefore('/').substringAfterLast('@').trim()
                val host: String
                val portStr: String
                if (cleanHostPort.startsWith("[")) {
                    val closeIdx = cleanHostPort.indexOf(']')
                    if (closeIdx <= 1) return null
                    host = cleanHostPort.substring(1, closeIdx).trim()
                    val rest = cleanHostPort.substring(closeIdx + 1)
                    if (!rest.startsWith(":")) return null
                    portStr = rest.substring(1).trim()
                } else {
                    val colonIdx = cleanHostPort.lastIndexOf(':')
                    if (colonIdx <= 0) return null
                    host = cleanHostPort.substring(0, colonIdx).trim()
                    portStr = cleanHostPort.substring(colonIdx + 1).trim()
                }
                val port = portStr.toIntOrNull() ?: return null
                if (host.isEmpty() || port !in 1..65535) return null
                Proxy(type, InetSocketAddress.createUnresolved(host, port))
            }.getOrNull()
        }

        /** 校验代理地址：空白视为有效（未配置）；非空必须能被 [parseProxy] 解析。 */
        fun isValidProxy(raw: String): Boolean = raw.isBlank() || parseProxy(raw) != null
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        val SPEC_NOISE_RE = Regex(
            "(?i)^(2160p|1080p|720p|480p|4k|uhd|fhd|hevc|x265|h265|x264|h264|av1|10bit|8bit|web-dl|webrip|bdrip|remux|hdr|hdr10|aac|flac|chs|cht|mp4|mkv)$"
        )
        val HTML_TAG_RE = Regex("<[^>]+>")
        val WHITESPACE_RE = Regex("\\s+")
        val RSS_ITEM_RE = Regex("(?is)<item\\b[^>]*>(.*?)</item>")
        val PIPE_SIZE_RE = Regex("(?i)\\|\\s*(\\d+(?:\\.\\d+)?\\s*(?:TiB|TB|GiB|GB|MiB|MB|KiB|KB|B))\\s*\\|")
        val MAGNET_RE = Regex("(?i)magnet:\\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\"'\\s<>]*")
        val CLM_LINK_RE = Regex("(?is)<a[^>]+href=[\"']([^\"']*/information/([a-z2-7]{32})[^\"']*)[\"'][^>]*>(.*?)</a>")
        val CLM_SIZE_RE = Regex("(?i)(?:大小|体积|Size)\\s*[:：]?\\s*(\\d+(?:\\.\\d+)?\\s*(?:TiB|TB|GiB|GB|MiB|MB|KiB|KB|B))")
        val CLM_DATE_RE = Regex("(\\d{4}-\\d{2}-\\d{2})")
        val BTDIG_BLOCK_RE = Regex("(?is)<div[^>]*class=[\"'][^\"']*one_result[^\"']*[\"'][^>]*>(.*?)(?=<div[^>]*class=[\"'][^\"']*one_result|$)")
        val BTDIG_NAME_RE = Regex("(?is)class=[\"'][^\"']*torrent_name[^\"']*[\"'][^>]*>(.*?)</div>")
        val BTDIG_SIZE_RE = Regex("(?is)class=[\"'][^\"']*torrent_size[^\"']*[\"'][^>]*>(.*?)</span>")
        val NUMERIC_HEX_ENTITY_RE = Regex("&#x([0-9a-fA-F]+);")
        val NUMERIC_DEC_ENTITY_RE = Regex("&#(\\d+);")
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
        val RUTOR_ROW_RE = Regex("(?is)<tr[^>]*class=[\"'](?:gai|tum)[\"'][^>]*>(.*?)</tr>")
        val RUTOR_TITLE_RE = Regex("(?i)<a[^>]*href=[\"'](/torrent/\\d+/[^\"']*)[\"'][^>]*>(.*?)</a>")
        val RUTOR_MAGNET_RE = Regex("(?i)href=[\"'](magnet:\\?[^\"']+)[\"']")
        val RUTOR_SIZE_RE = Regex("(?i)(\\d+(?:[.,]\\d+)?)\\s*(TB|GB|MB|KB|GiB|MiB|KiB|TiB)")
        val RUTOR_SEED_RE = Regex("(?is)<span[^>]*class=[\"']green[\"'][^>]*>(.*?)</span>")
        val RUTOR_LEECH_RE = Regex("(?is)<span[^>]*class=[\"']red[\"'][^>]*>(.*?)</span>")
        val RUTOR_DATE_RE = Regex("(?is)<td[^>]*>(.*?)</td>")
        val RUTOR_DOWNGIF_RE = Regex("(?i)<a[^>]*class=[\"']downgif[\"'][^>]*href=[\"']([^\"']+)[\"']")
        val RUTOR_MONTHS = mapOf(
            "янв" to 1, "фев" to 2, "мар" to 3, "апр" to 4, "май" to 5, "июн" to 6,
            "июл" to 7, "авг" to 8, "сен" to 9, "окт" to 10, "ноя" to 11, "дек" to 12,
        )
    }

    fun buildClient(proxyUrl: String, timeoutSec: Long = 10L): OkHttpClient {
        val key = "${proxyUrl.trim()}|$timeoutSec"
        return synchronized(derivedClients) {
            derivedClients[key] ?: run {
                val builder = baseClient.newBuilder()
                    .connectTimeout(timeoutSec, TimeUnit.SECONDS)
                    .readTimeout(timeoutSec, TimeUnit.SECONDS)
                    .writeTimeout(timeoutSec, TimeUnit.SECONDS)
                    .callTimeout(timeoutSec + 4L, TimeUnit.SECONDS)
                parseProxy(proxyUrl)?.let { builder.proxy(it) }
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
    ): List<BtItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        // 每次源调用使用独立 Dispatcher（仍共享 baseClient/派生 client 的 ConnectionPool 与代理配置），
        // 取消时 cancelAll() 只中断本次源的阻塞 OkHttp 调用，不影响其它并发来源。
        val client = buildClient(proxyUrl, timeoutSec = SEARCH_CLIENT_TIMEOUT_SEC).newBuilder()
            .dispatcher(Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 6
            })
            .build()
        val cancelWatcher = CoroutineScope(coroutineContext).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                runCatching { client.dispatcher.cancelAll() }
            }
        }
        try {

            val rawItems = when (sourceId) {
                "animes" -> searchAnimes(client, q)
                "nyaa" -> searchNyaa(client, q)
                "tpb" -> searchTpb(client, q)
                "clm" -> searchClm(client, q, mode, mirrors)
                "knaben" -> searchKnaben(client, q)
                "acgnx" -> searchAcgnx(client, q)
                "torrents_csv" -> searchTorrentsCsv(client, q)
                "yts" -> searchYts(client, q)
                "dmhy" -> searchDmhy(client, q)
                "eztv" -> searchEztv(client, q)
                "btdig" -> searchBtdig(client, q)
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
            val safeItems = rawItems.map { item ->
                item.copy(
                    seeders = HashAndFormat.sanitizePeers(item.seeders),
                    leechers = HashAndFormat.sanitizePeers(item.leechers),
                )
            }
            if (mode == MatchMode.PRECISE) {
                safeItems.filter { item -> HashAndFormat.isPreciseMatch(item.title, q) }
            } else {
                safeItems
            }
        } finally {
            cancelWatcher.cancel()
            runCatching { client.dispatcher.executorService.shutdown() }
        }
    }

    suspend fun checkAllHealth(mirrors: String, proxyUrl: String): List<HealthResult> = coroutineScope {
        val fastProbeClient = buildClient(proxyUrl, timeoutSec = HEALTH_PROBE_TIMEOUT_SEC)
        val slowProbeClient = buildClient(proxyUrl, timeoutSec = HEALTH_TOKYOTOSHO_TIMEOUT_SEC)
        val mirrorList = HashAndFormat.parseMirrors(mirrors)
        val semaphore = Semaphore(10)
        ALL_SOURCES.map { meta ->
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
                    val cancelWatcher = CoroutineScope(coroutineContext).launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            runCatching { probeClient.dispatcher.cancelAll() }
                        }
                    }
                    try {
                        val detail = withTimeoutOrNull(probeTimeoutMs) {
                            probeSource(probeClient, meta.id, mirrorList)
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
                        HealthResult(
                            id = meta.id,
                            label = meta.label,
                            ok = false,
                            latencyMs = elapsed,
                            // 阶段 16：健康错误与来源搜索错误统一友好化（429/503/504 映射；BTDig 人机验证等明确文案原样保留）。
                            detail = NetworkPolicy.friendlyMessage(e.message ?: e.javaClass.simpleName).take(120),
                        )
                    } finally {
                        cancelWatcher.cancel()
                        runCatching { probeClient.dispatcher.cancelAll() }
                        runCatching { probeClient.dispatcher.executorService.shutdown() }
                    }
                }
            }
        }.awaitAll()
    }

    /**
     * 阶段 16：改为 suspend，TokyoTosho 健康探测复用双镜像并行竞速 [fetchFirst]；
     * BTDig 探测读取正文识别 HTTP 200 的人机验证页，不再只看状态码。
     */
    private suspend fun probeSource(client: OkHttpClient, sourceId: String, mirrors: List<String>): String {
        if (sourceId == "tokyotosho") {
            // 与搜索使用同一组镜像（.se + tokyo-tosho.net）并行请求，首个通过 RSS 校验的响应即成功。
            fetchFirst(
                client,
                TOKYO_TOSHO_BASE_URLS.map { it + urlEnc("frieren") },
                isValid = { it.contains("<rss", ignoreCase = true) || it.contains("<item", ignoreCase = true) },
            )
            return "HTTP 200"
        }
        val req = when (sourceId) {
            "animes" -> getRequest("https://api.animes.garden/resources?search=test&limit=1")
            "nyaa" -> getRequest("https://nyaa.si/?page=rss&c=0_0&f=0&q=test")
            "tpb" -> getRequest("https://apibay.org/q.php?cat=0&q=ubuntu")
            "clm" -> {
                var lastErr: Exception? = null
                for (m in mirrors) {
                    try {
                        val r = getRequest("https://$m/")
                        client.newCall(r).execute().use { resp ->
                            if (resp.code in 200..499) return "HTTP ${resp.code} ($m)"
                        }
                    } catch (e: Exception) {
                        lastErr = e
                    }
                }
                throw lastErr ?: IllegalStateException("所有镜像不可达")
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
            "btdig" -> getRequest("https://btdig.com/search?q=ubuntu&p=0")
            "bt4g" -> getRequest("https://bt4gprx.com/search?q=ubuntu&page=rss")
            "solidtorrents" -> getRequest("https://solidtorrents.eu/api/v1/search?q=ubuntu&category=all&sort=seeders")
            "bangumi_moe" -> Request.Builder()
                .url("https://bangumi.moe/api/v2/torrent/search")
                .header("User-Agent", USER_AGENT)
                .post("""{"query":"frieren","p":1}""".toRequestBody(JSON_MEDIA))
                .build()
            "mikan" -> getRequest("https://mikanani.me/RSS/Search?searchstr=frieren")
            "limetorrents" -> getRequest("https://www.limetorrents.lol/searchrss/ubuntu/")
            "torrentdownloads" -> getRequest("https://www.torrentdownloads.pro/rss.xml?type=search&search=ubuntu")
            "bitsearch" -> getRequest("https://bitsearch.eu/api/v1/search?q=ubuntu&page=1&limit=1&sort=seeders&order=desc")
            "btgoogle" -> getRequest("https://btgoogle.com/partials/search/results?q=ubuntu&sort=relevance&page=1")
            "animetosho" -> getRequest("https://animetosho.org/search?q=frieren&page=0")
            "rutor" -> getRequest("https://rutor.info/search/0/0/100/0/ubuntu")
            else -> throw IllegalArgumentException("Unknown source: $sourceId")
        }
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            if (sourceId == "btdig") {
                // BTDig 可能以 HTTP 200 返回 reCAPTCHA / 安全校验页（无 one_result / magnet:），必须读正文识别。
                val html = resp.body?.string().orEmpty()
                SourceChallenges.throwIfBtDigChallengePage(html)
            }
            return "HTTP ${resp.code}"
        }
    }

    // --- 1. Anime Garden ---
    private fun searchAnimes(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://api.animes.garden/resources?search=${urlEnc(query)}&limit=50"
        val body = execGet(client, url)
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["resources"]?.jsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val obj = el.asObjOrNull() ?: return@mapIndexedNotNull null
            val title = obj.str("title") ?: return@mapIndexedNotNull null
            val magnet = obj.str("magnet")
            val hash = HashAndFormat.infoHashOf(magnet)
            val provider = obj.str("provider").orEmpty()
            val publisher = obj["publisher"]?.asObjOrNull()?.str("name").orEmpty()
            val rawType = obj.str("type").orEmpty()
            BtItem(
                id = "animes:${obj.str("id") ?: hash ?: idx}",
                title = title,
                source = "animes",
                provider = provider,
                sources = listOf("animes"),
                providers = listOfNotNull(provider.takeIf { it.isNotBlank() }),
                type = normalizeCategory(rawType, title),
                size = obj.lng("size"),
                createdAt = obj.str("createdAt"),
                magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
                href = obj.str("href"),
                publisher = publisher,
                infoHash = hash,
            )
        }
    }

    // --- 2. Nyaa RSS ---
    private fun searchNyaa(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://nyaa.si/?page=rss&c=0_0&f=0&q=${urlEnc(query)}"
        val xml = execGet(client, url)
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
            val type = when {
                catId == "1_4" -> "RAW"
                catId.startsWith("1_") -> "动画"
                catId.startsWith("2_") -> "音乐"
                catId.startsWith("3_") -> "漫画"
                catId.startsWith("4_") -> "日剧"
                catId == "6_2" -> "游戏"
                else -> normalizeCategory(catName, title)
            }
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
        val parsed = arr.mapNotNull { el ->
            val obj = el.asObjOrNull() ?: return@mapNotNull null
            val id = obj.str("id").orEmpty()
            val name = obj.str("name").orEmpty()
            if (id == "0" || name.isBlank() || name.equals("No results returned", ignoreCase = true)) {
                return@mapNotNull null
            }
            val hash = HashAndFormat.normalizeInfoHash(obj.str("info_hash"))
            val addedSec = obj.lng("added")
            val createdAt = addedSec?.takeIf { it > 0L }?.let { Instant.ofEpochSecond(it).toString() }
            val tpbCategory = obj.str("category").orEmpty()
            BtItem(
                id = "tpb:$id",
                title = name,
                source = "tpb",
                sources = listOf("tpb"),
                type = mapTpbCategory(tpbCategory, name),
                size = obj.lng("size"),
                createdAt = createdAt,
                magnet = HashAndFormat.magnetOf(hash, name),
                href = "https://thepiratebay.org/description.php?id=$id",
                publisher = obj.str("username").orEmpty(),
                seeders = obj.peerVal("seeders"),
                leechers = obj.peerVal("leechers"),
                infoHash = hash,
                fileCount = obj.intVal("num_files"),
            )
        }
        return parsed.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
    }

    /** TPB 数字类别 → 统一内容类型；映射规则与单测都在 [HashAndFormat.tpbTypeFromCategory]。 */
    private fun mapTpbCategory(rawCat: String, title: String): String =
        HashAndFormat.tpbTypeFromCategory(rawCat, title)

    // --- 4. 磁力猫 v3.0 ---
    private fun searchClm(
        client: OkHttpClient,
        query: String,
        mode: MatchMode,
        mirrors: String,
    ): List<BtItem> {
        val effectiveQuery = if (mode == MatchMode.BROAD) pickClmBroadKeyword(query) else query
        val b64 = Base64.getEncoder().encodeToString(effectiveQuery.toByteArray(Charsets.UTF_8))
        val mirrorList = HashAndFormat.parseMirrors(mirrors)
        var lastError: Exception? = null

        for (mirror in mirrorList) {
            try {
                val searchUrl = "https://$mirror/search?word=${urlEnc(b64)}&sort=time&p=1"
                val html = fetchClmPageWithGate(client, searchUrl)
                val items = parseClmHtml(html, mirror)
                if (items.isNotEmpty()) return items
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null) throw lastError
        return emptyList()
    }

    private fun pickClmBroadKeyword(query: String): String {
        val tokens = query.trim().split(WHITESPACE_RE).filter { it.isNotEmpty() }
        if (tokens.size <= 1) return query.trim()
        val meaningful = tokens.filterNot { SPEC_NOISE_RE.matches(it) }
        return (meaningful.ifEmpty { tokens }).maxByOrNull { it.length } ?: tokens.first()
    }

    private fun fetchClmPageWithGate(client: OkHttpClient, url: String): String {
        val firstReq = getRequest(url)
        client.newCall(firstReq).execute().use { resp ->
            val html = resp.body?.string().orEmpty()
            val needsGate = html.contains("act=challenge", ignoreCase = true) ||
                html.contains("点击访问") ||
                (resp.code == 200 && !html.contains("/information/") && html.contains("challenge", ignoreCase = true))
            if (!needsGate) {
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                return html
            }

            val cookieMap = LinkedHashMap<String, String>()
            collectCookies(resp.headers("Set-Cookie"), cookieMap)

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
                if (!secondResp.isSuccessful) throw IllegalStateException("HTTP ${secondResp.code}")
                return secondResp.body?.string().orEmpty()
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
        return hits.mapIndexedNotNull { idx, el ->
            val obj = el.asObjOrNull() ?: return@mapIndexedNotNull null
            val title = obj.str("title") ?: return@mapIndexedNotNull null
            val magnet = obj.str("magnetUrl") ?: obj.str("magnetLink")
            val hash = HashAndFormat.normalizeInfoHash(obj.str("hash")) ?: HashAndFormat.infoHashOf(magnet)
            val origin = obj.str("origin").orEmpty()
            BtItem(
                id = "knaben:${hash ?: idx}",
                title = title,
                source = "knaben",
                provider = origin,
                sources = listOf("knaben"),
                providers = listOfNotNull(origin.takeIf { it.isNotBlank() }),
                type = normalizeCategory(obj.str("category").orEmpty(), title),
                size = obj.lng("bytes"),
                createdAt = obj.str("date"),
                magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
                href = obj.str("details") ?: obj.str("link"),
                seeders = obj.peerVal("seeders"),
                leechers = obj.peerVal("peers"),
                infoHash = hash,
            )
        }
    }

    // --- 6. AcgnX 末日动漫 ---
    private fun searchAcgnx(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://share.acgnx.se/rss.xml?keyword=${urlEnc(query)}"
        val xml = execGet(client, url)
        return RSS_ITEM_RE.findAll(xml).mapIndexedNotNull { idx, match ->
            val block = match.groupValues[1]
            val title = extractXmlTag(block, "title") ?: return@mapIndexedNotNull null
            val href = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val category = extractXmlTag(block, "category").orEmpty()
            val author = extractXmlTag(block, "author").orEmpty()
            val desc = extractXmlTag(block, "description").orEmpty()

            val encUrl = extractXmlAttr(block, "enclosure", "url")
            val encLen = extractXmlAttr(block, "enclosure", "length")?.toLongOrNull()?.takeIf { it > 0L }
            val magnet = when {
                encUrl?.startsWith("magnet:", ignoreCase = true) == true -> encUrl
                else -> MAGNET_RE.find(desc)?.value ?: MAGNET_RE.find(block)?.value
            }
            val torrent = encUrl?.takeIf { !it.startsWith("magnet:", ignoreCase = true) }
            val hash = HashAndFormat.infoHashOf(magnet)
            val pipeSize = PIPE_SIZE_RE.find(desc)?.groupValues?.get(1)
                ?: PIPE_SIZE_RE.find(title)?.groupValues?.get(1)
            val size = encLen ?: HashAndFormat.parseSize(pipeSize)

            BtItem(
                id = "acgnx:${hash ?: idx}",
                title = title,
                source = "acgnx",
                sources = listOf("acgnx"),
                type = normalizeCategory(category, title),
                size = size,
                createdAt = pubDate,
                magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
                torrent = torrent,
                href = href,
                publisher = author,
                infoHash = hash,
            )
        }.toList()
    }

    // --- 7. TorrentsCSV ---
    private fun searchTorrentsCsv(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://torrents-csv.com/service/search?q=${urlEnc(query)}&size=50"
        val body = execGet(client, url)
        val el = json.parseToJsonElement(body)
        val arr = when (el) {
            is JsonArray -> el
            is JsonObject -> el["torrents"]?.jsonArray ?: return emptyList()
            else -> return emptyList()
        }
        val items = arr.mapIndexedNotNull { idx, item ->
            val obj = item.asObjOrNull() ?: return@mapIndexedNotNull null
            if (obj.str("id") == "0") return@mapIndexedNotNull null
            val title = obj.str("name") ?: return@mapIndexedNotNull null
            val hash = HashAndFormat.normalizeInfoHash(obj.str("infohash"))
            val createdUnix = obj.lng("created_unix")
            val createdAt = createdUnix?.takeIf { it > 0L }?.let { Instant.ofEpochSecond(it).toString() }
            BtItem(
                id = "torrents_csv:${hash ?: idx}",
                title = title,
                source = "torrents_csv",
                sources = listOf("torrents_csv"),
                type = normalizeCategory("", title),
                size = obj.lng("size_bytes"),
                createdAt = createdAt,
                magnet = HashAndFormat.magnetOf(hash, title),
                seeders = obj.peerVal("seeders"),
                leechers = obj.peerVal("leechers"),
                infoHash = hash,
            )
        }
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
        val root = json.parseToJsonElement(body).jsonObject
        val movies = root["data"]?.asObjOrNull()?.get("movies")?.jsonArray ?: return emptyList()
        val result = ArrayList<BtItem>()
        for (movieEl in movies) {
            val movie = movieEl.asObjOrNull() ?: continue
            if (movie.str("id") == "0") continue
            val movieTitle = movie.str("title_long") ?: movie.str("title") ?: continue
            val movieUrl = movie.str("url")
            val torrents = movie["torrents"]?.jsonArray ?: continue
            // YTS 的 genres 是字符串数组（如 ["Animation", "Action"]）；含 animation/anime → 动画，否则一律 电影（不再落「其他」）。
            val ytsGenres = when (val g = movie["genres"]) {
                is JsonArray -> g.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> listOf(g.contentOrNull.orEmpty())
                else -> emptyList()
            }
            val ytsType = HashAndFormat.ytsTypeFromGenres(ytsGenres)
            for ((tIdx, tEl) in torrents.withIndex()) {
                val t = tEl.asObjOrNull() ?: continue
                val hash = HashAndFormat.normalizeInfoHash(t.str("hash"))
                val quality = t.str("quality").orEmpty()
                val typeStr = t.str("type").orEmpty()
                val fullTitle = buildString {
                    append(movieTitle)
                    if (quality.isNotBlank()) append(" [").append(quality).append(']')
                    if (typeStr.isNotBlank()) append(" [").append(typeStr).append(']')
                }
                val size = t.lng("size_bytes") ?: HashAndFormat.parseSize(t.str("size"))
                val createdAt = t.str("date_uploaded")
                    ?: t.lng("date_uploaded_unix")?.takeIf { it > 0L }?.let { Instant.ofEpochSecond(it).toString() }
                result.add(
                    BtItem(
                        id = "yts:${hash ?: "${movie.str("id")}_$tIdx"}",
                        title = fullTitle,
                        source = "yts",
                        sources = listOf("yts"),
                        type = ytsType,
                        size = size,
                        createdAt = createdAt,
                        magnet = HashAndFormat.magnetOf(hash, fullTitle),
                        torrent = t.str("url"),
                        href = movieUrl,
                        seeders = t.peerVal("seeds"),
                        leechers = t.peerVal("peers"),
                        infoHash = hash,
                        format = quality.ifBlank { null },
                    )
                )
            }
        }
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
        return RSS_ITEM_RE.findAll(xml).mapIndexedNotNull { idx, match ->
            val block = match.groupValues[1]
            val title = extractXmlTag(block, "title") ?: return@mapIndexedNotNull null
            val href = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val author = extractXmlTag(block, "author").orEmpty()
            val category = extractXmlTag(block, "category").orEmpty()
            val encUrl = extractXmlAttr(block, "enclosure", "url")
            val encLen = extractXmlAttr(block, "enclosure", "length")?.toLongOrNull()?.takeIf { it > 0L }
            val hash = HashAndFormat.infoHashOf(encUrl)
            val normalizedMagnet = if (hash != null) {
                HashAndFormat.magnetOf(hash, title)
            } else {
                encUrl?.takeIf { it.startsWith("magnet:", ignoreCase = true) }
            }
            BtItem(
                id = "dmhy:${hash ?: idx}",
                title = title,
                source = "dmhy",
                sources = listOf("dmhy"),
                type = normalizeCategory(category, title),
                size = encLen,
                createdAt = pubDate,
                magnet = normalizedMagnet,
                href = href,
                publisher = author,
                infoHash = hash,
            )
        }.toList()
    }

    // --- 10. EZTV ---
    private fun searchEztv(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://eztvx.to/api/get-torrents?limit=100&page=1"
        val body = execGet(client, url)
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["torrents"]?.jsonArray ?: return emptyList()
        val hasQuery = query.isNotBlank()
        return arr.mapNotNull { el ->
            val obj = el.asObjOrNull() ?: return@mapNotNull null
            val rawId = obj.str("id")
            if (rawId == "0") return@mapNotNull null
            val title = obj.str("title") ?: obj.str("filename") ?: return@mapNotNull null
            if (hasQuery && HashAndFormat.broadMatchScore(title, query) == 0) return@mapNotNull null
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
            )
        }
    }

    // --- 11. BTDig ---
    private fun searchBtdig(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://btdig.com/search?q=${urlEnc(query)}&p=0"
        val html = execGet(client, url)
        // 阶段 16：HTTP 200 的 reCAPTCHA / 安全校验页没有任何结果块，必须报错，不能静默当作「0 条结果」。
        SourceChallenges.throwIfBtDigChallengePage(html)
        val blocks = BTDIG_BLOCK_RE.findAll(html).toList()
        val seen = HashSet<String>()
        val items = ArrayList<BtItem>()

        for ((idx, b) in blocks.withIndex()) {
            val snippet = b.groupValues[1]
            val magnet = MAGNET_RE.find(snippet)?.value ?: continue
            val hash = HashAndFormat.infoHashOf(magnet) ?: continue
            if (!seen.add(hash)) continue

            val title = BTDIG_NAME_RE.find(snippet)?.groupValues?.get(1)?.let { cleanHtmlText(it) }
                ?.takeIf { it.isNotBlank() }
                ?: continue
            val sizeText = BTDIG_SIZE_RE.find(snippet)?.groupValues?.get(1)?.let { cleanHtmlText(it) }
            val size = HashAndFormat.parseSize(sizeText)

            items.add(
                BtItem(
                    id = "btdig:${hash.ifBlank { idx.toString() }}",
                    title = title,
                    source = "btdig",
                    sources = listOf("btdig"),
                    type = normalizeCategory("", title),
                    size = size,
                    magnet = magnet,
                    infoHash = hash,
                )
            )
        }
        return items
    }

    // --- 12. BT4G (DHT RSS with direct magnet, size, format, date) ---
    private fun searchBt4g(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://bt4gprx.com/search?q=${urlEnc(query)}&page=rss"
        val xml = execGet(client, url)
        if (xml.contains("<html", ignoreCase = true) && !xml.contains("<rss", ignoreCase = true)) {
            throw IllegalStateException("BT4G 返回非 RSS 页面")
        }
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        for ((idx, m) in RSS_ITEM_RE.findAll(xml).withIndex()) {
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val link = extractXmlTag(block, "link")
            val guid = extractXmlTag(block, "guid")
            val pubDate = extractXmlTag(block, "pubDate")
            val desc = extractXmlTag(block, "description").orEmpty()
            val parts = desc.split(Regex("(?i)<br\\s*/?>")).map { cleanHtmlText(it) }.filter { it.isNotBlank() }
            val sizeStr = parts.firstOrNull { HashAndFormat.parseSize(it) != null }
            val formatStr = parts.firstOrNull { p ->
                val lp = p.lowercase(Locale.ROOT)
                lp.contains("video") || lp.contains("audio") || lp.contains("image") ||
                    lp.contains("archive") || lp.contains("document") || lp.contains("application") ||
                    lp.contains("ebook") || lp.contains("software")
            }
            val magnet = link?.takeIf { it.startsWith("magnet:", ignoreCase = true) }
                ?: MAGNET_RE.find(desc)?.value
            val hash = HashAndFormat.infoHashOf(magnet)
                ?: parts.mapNotNull { HashAndFormat.normalizeInfoHash(it) }.firstOrNull()
            val finalMagnet = magnet ?: HashAndFormat.magnetOf(hash, title) ?: continue
            val dedupeKey = hash ?: finalMagnet
            if (!seen.add(dedupeKey)) continue
            items.add(
                BtItem(
                    id = "bt4g:${hash ?: idx}",
                    title = title,
                    source = "bt4g",
                    sources = listOf("bt4g"),
                    type = normalizeCategory(formatStr.orEmpty(), title),
                    size = HashAndFormat.parseSize(sizeStr),
                    createdAt = pubDate,
                    magnet = finalMagnet,
                    href = guid?.takeIf { it.startsWith("http") },
                    infoHash = hash,
                    format = formatStr,
                )
            )
        }
        return items
    }

    // --- 13. SolidTorrents (JSON API with infohash, seeders, leechers) ---
    private suspend fun searchSolidTorrents(client: OkHttpClient, query: String): List<BtItem> {
        val encoded = urlEnc(query)
        val raw = fetchFirst(
            client,
            listOf(
                "https://solidtorrents.eu/api/v1/search?q=$encoded&category=all&sort=seeders",
                "https://solidtorrents.to/api/v1/search?q=$encoded&category=all&sort=seeders",
            ),
            isValid = { it.isNotBlank() },
        )
        val root = json.parseToJsonElement(raw).asObjOrNull() ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        val items = ArrayList<BtItem>(results.size)
        for ((idx, el) in results.withIndex()) {
            val o = el.asObjOrNull() ?: continue
            val title = o.str("title") ?: continue
            val hash = HashAndFormat.normalizeInfoHash(o.str("infohash")) ?: continue
            val catInt = o.intVal("category") ?: 0
            val fmt = when (catInt) {
                1 -> "Video"
                2 -> "Audio"
                3 -> "Document"
                4 -> "Image"
                5 -> "Application"
                6 -> "Archive"
                else -> null
            }
            val created = o.str("createdAt") ?: o.str("updatedAt")
            items.add(
                BtItem(
                    id = "solidtorrents:${o.str("id") ?: hash.ifBlank { idx.toString() }}",
                    title = title,
                    source = "solidtorrents",
                    sources = listOf("solidtorrents"),
                    type = normalizeCategory(fmt.orEmpty(), title),
                    size = o.lng("size"),
                    createdAt = created,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    infoHash = hash,
                    seeders = o.peerVal("seeders"),
                    leechers = o.peerVal("leechers"),
                    format = fmt,
                )
            )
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
        val root = json.parseToJsonElement(raw).asObjOrNull() ?: return emptyList()
        val list = root["torrents"] as? JsonArray ?: return emptyList()
        val items = ArrayList<BtItem>(list.size)
        for ((idx, el) in list.withIndex()) {
            val o = el.asObjOrNull() ?: continue
            val title = o.str("title") ?: continue
            val hash = HashAndFormat.normalizeInfoHash(o.str("infoHash"))
                ?: HashAndFormat.infoHashOf(o.str("magnet"))
            val magnet = o.str("magnet") ?: HashAndFormat.magnetOf(hash, title) ?: continue
            val idStr = o.str("_id") ?: hash ?: idx.toString()
            val teamName = (o["team"] as? JsonObject)?.str("name")
                ?: (o["uploader"] as? JsonObject)?.str("username")
                ?: ""
            items.add(
                BtItem(
                    id = "bangumi_moe:$idStr",
                    title = title,
                    source = "bangumi_moe",
                    sources = listOf("bangumi_moe"),
                    type = HashAndFormat.animeSourceType(title),
                    size = HashAndFormat.parseSize(o.str("size")),
                    createdAt = o.str("publish_time"),
                    magnet = magnet,
                    href = if (o.str("_id") != null) "https://bangumi.moe/torrent/$idStr" else null,
                    publisher = teamName,
                    seeders = o.peerVal("seeders"),
                    leechers = o.peerVal("leechers"),
                    infoHash = hash,
                )
            )
        }
        return items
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
            isValid = { it.contains("<rss", ignoreCase = true) || it.contains("<item", ignoreCase = true) },
        )
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        val hexRe = Regex("([0-9a-fA-F]{40})")
        for ((idx, m) in RSS_ITEM_RE.findAll(content).withIndex()) {
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val link = extractXmlTag(block, "link")
            val encUrl = extractXmlAttr(block, "enclosure", "url")
            val encLen = extractXmlAttr(block, "enclosure", "length")?.toLongOrNull()
            val contentLen = extractXmlTag(block, "contentLength")?.toLongOrNull()
            val pubDate = extractXmlTag(block, "pubDate")
            val hash = HashAndFormat.normalizeInfoHash(
                hexRe.find(encUrl.orEmpty())?.groupValues?.get(1)
                    ?: hexRe.find(link.orEmpty())?.groupValues?.get(1)
            ) ?: continue
            if (!seen.add(hash)) continue
            items.add(
                BtItem(
                    id = "mikan:$hash",
                    title = title,
                    source = "mikan",
                    sources = listOf("mikan"),
                    type = HashAndFormat.animeSourceType(title),
                    size = contentLen ?: encLen?.takeIf { it > 1L },
                    createdAt = pubDate,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    torrent = encUrl,
                    href = link,
                    infoHash = hash,
                )
            )
        }
        return items
    }

    // --- 16. TokyoTosho (RSS with Base32/Hex magnet, Size, Submitter) ---
    private suspend fun searchTokyoTosho(client: OkHttpClient, query: String): List<BtItem> {
        // 并行竞速：.se 与 tokyo-tosho.net 同时请求，首个通过 RSS 校验的结果立即返回并取消其余请求。
        val content = fetchFirst(
            client,
            TOKYO_TOSHO_BASE_URLS.map { it + urlEnc(query) },
            isValid = { it.contains("<rss", ignoreCase = true) || it.contains("<item", ignoreCase = true) },
        )
        if (content.contains("<html", ignoreCase = true) && !content.contains("<rss", ignoreCase = true)) {
            throw IllegalStateException("TokyoTosho 返回非 RSS 页面")
        }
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
            val hash = HashAndFormat.infoHashOf(magnet) ?: continue
            if (!seen.add(hash)) continue
            val sizeStr = sizeRe.find(desc)?.groupValues?.get(1)
            val submitter = subRe.find(desc)?.groupValues?.get(1)?.trim().orEmpty()
            val torrentUrl = link?.takeIf { it.startsWith("http") && it.contains(".torrent", ignoreCase = true) }
            items.add(
                BtItem(
                    id = "tokyotosho:$hash",
                    title = title,
                    source = "tokyotosho",
                    sources = listOf("tokyotosho"),
                    type = normalizeCategory(cat, title),
                    size = HashAndFormat.parseSize(sizeStr),
                    createdAt = pubDate,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    torrent = torrentUrl,
                    href = guid?.takeIf { it.startsWith("http") },
                    publisher = submitter,
                    infoHash = hash,
                )
            )
        }
        return items
    }

    // --- 17. LimeTorrents (RSS with infoHash in enclosure, size, seeders) ---
    private fun searchLimeTorrents(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://www.limetorrents.lol/searchrss/${urlEnc(query)}/"
        val xml = execGet(client, url)
        if (xml.contains("<html", ignoreCase = true) && !xml.contains("<rss", ignoreCase = true)) {
            throw IllegalStateException("LimeTorrents 返回非 RSS 页面")
        }
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        val hexRe = Regex("([0-9a-fA-F]{40})")
        val seedsRe = Regex("(?i)Seeds:\\s*(\\d+)")
        val leechRe = Regex("(?i)Leechers\\s*:?\\s*(\\d+)")
        for ((idx, m) in RSS_ITEM_RE.findAll(xml).withIndex()) {
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val cat = extractXmlTag(block, "category").orEmpty()
            val link = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val sizeStr = extractXmlTag(block, "size")
            val desc = extractXmlTag(block, "description").orEmpty()
            val encUrl = extractXmlAttr(block, "enclosure", "url")
            val hash = HashAndFormat.normalizeInfoHash(hexRe.find(encUrl.orEmpty())?.groupValues?.get(1)) ?: continue
            if (!seen.add(hash)) continue
            val seeds = HashAndFormat.parsePeerText(seedsRe.find(desc)?.groupValues?.get(1))
            val leech = HashAndFormat.parsePeerText(leechRe.find(desc)?.groupValues?.get(1))
            items.add(
                BtItem(
                    id = "limetorrents:$hash",
                    title = title,
                    source = "limetorrents",
                    sources = listOf("limetorrents"),
                    type = normalizeCategory(cat, title),
                    size = HashAndFormat.parseSize(sizeStr),
                    createdAt = pubDate,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    torrent = encUrl,
                    href = link?.takeIf { it.startsWith("http") },
                    seeders = seeds,
                    leechers = leech,
                    infoHash = hash,
                    format = cat.takeIf { it.isNotBlank() },
                )
            )
        }
        return if (query.isNotBlank()) {
            items.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
        } else {
            items
        }
    }

    // --- 18. TorrentDownloads (RSS with exact info_hash, size, seeders, leechers) ---
    private fun searchTorrentDownloads(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://www.torrentdownloads.pro/rss.xml?type=search&search=${urlEnc(query)}"
        val xml = execGet(client, url)
        if (xml.contains("<html", ignoreCase = true) && !xml.contains("<rss", ignoreCase = true)) {
            throw IllegalStateException("TorrentDownloads 返回非 RSS 页面")
        }
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        for ((idx, m) in RSS_ITEM_RE.findAll(xml).withIndex()) {
            val block = m.groupValues[1]
            val title = extractXmlTag(block, "title")?.takeIf { it.isNotBlank() } ?: continue
            val hash = HashAndFormat.normalizeInfoHash(extractXmlTag(block, "info_hash")) ?: continue
            if (!seen.add(hash)) continue
            val cat = extractXmlTag(block, "category").orEmpty()
            val link = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val sizeStr = extractXmlTag(block, "size")
            val seeds = HashAndFormat.parsePeerText(extractXmlTag(block, "seeders"))
            val leech = HashAndFormat.parsePeerText(extractXmlTag(block, "leechers"))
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
        return if (query.isNotBlank()) {
            items.filter { HashAndFormat.isRelevantItem(it.title, query, MatchMode.BROAD) }
        } else {
            items
        }
    }

    // --- 19. BitSearch (JSON API with infohash, seeders, leechers, size, updatedAt) ---
    private fun searchBitsearch(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://bitsearch.eu/api/v1/search?q=${urlEnc(query)}&page=1&limit=100&sort=seeders&order=desc"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw IllegalStateException("BitSearch 返回非 JSON")
        val success = (root["success"] as? JsonPrimitive)?.content
        if (success == "false") throw IllegalStateException("BitSearch 返回错误")
        val arr = root["results"]?.jsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { _, el ->
            val obj = el.asObjOrNull() ?: return@mapIndexedNotNull null
            val title = obj.str("title")?.trim() ?: return@mapIndexedNotNull null
            val hash = HashAndFormat.normalizeInfoHash(obj.str("infohash")) ?: return@mapIndexedNotNull null
            BtItem(
                id = "bitsearch:${obj.str("id") ?: hash}",
                title = title,
                source = "bitsearch",
                sources = listOf("bitsearch"),
                type = normalizeCategory("", title),
                size = obj.lng("size"),
                createdAt = obj.str("createdAt") ?: obj.str("updatedAt"),
                magnet = HashAndFormat.magnetOf(hash, title),
                seeders = obj.peerVal("seeders"),
                leechers = obj.peerVal("leechers"),
                infoHash = hash,
            )
        }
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
            val hash = HashAndFormat.infoHashOf(magnetRaw) ?: continue
            if (!seen.add(hash)) continue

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
                    id = "btgoogle:$hash",
                    title = title,
                    source = "btgoogle",
                    provider = provider,
                    sources = listOf("btgoogle"),
                    providers = listOfNotNull(provider.takeIf { it.isNotBlank() }),
                    type = normalizeCategory("", title),
                    size = HashAndFormat.parseSize(sizeText),
                    createdAt = createdAt,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    href = hrefPath?.let { if (it.startsWith("http")) it else "https://btgoogle.com${if (it.startsWith("/")) it else "/$it"}" },
                    seeders = seeders,
                    infoHash = hash,
                )
            )
        }
        return items
    }

    // --- 21. AnimeTosho (HTML with magnet, exact bytes, seeders, date, fileCount) ---
    private fun searchAnimetosho(client: OkHttpClient, query: String): List<BtItem> {
        val url = "https://animetosho.org/search?q=${urlEnc(query)}&page=0"
        val html = execGet(client, url)
        val marker = "class=\"home_list_entry"
        val starts = ArrayList<Int>()
        var idx = html.indexOf(marker)
        while (idx >= 0) {
            starts.add(idx)
            idx = html.indexOf(marker, idx + marker.length)
        }
        if (starts.isEmpty()) {
            if (html.contains("No results", ignoreCase = true) || html.contains("home_list", ignoreCase = true)) {
                return emptyList()
            }
            throw IllegalStateException("AnimeTosho 返回异常页面")
        }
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
            val hash = HashAndFormat.infoHashOf(magnet) ?: continue
            if (!seen.add(hash)) continue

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
                    id = "animetosho:$hash",
                    title = title,
                    source = "animetosho",
                    sources = listOf("animetosho"),
                    type = HashAndFormat.animeSourceType(title),
                    size = size,
                    createdAt = createdAt,
                    magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
                    torrent = torrent,
                    href = detailHref,
                    seeders = seeders,
                    leechers = leechers,
                    infoHash = hash,
                    fileCount = fileCount,
                )
            )
        }
        return items
    }

    // --- 22. Rutor (Russian HTML with magnet, seeders, size, date) ---
    private fun searchRutor(client: OkHttpClient, query: String): List<BtItem> {
        val q = query.replace("&", "AND")
        val url = "https://rutor.info/search/0/0/100/0/${urlEnc(q)}"
        val html = execGet(client, url)
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        for (m in RUTOR_ROW_RE.findAll(html)) {
            val block = decodeHtmlEntities(m.groupValues[1])
            val titleMatch = RUTOR_TITLE_RE.find(block) ?: continue
            val torrentPath = titleMatch.groupValues[1]
            val title = cleanHtmlText(titleMatch.groupValues[2]).takeIf { it.isNotBlank() } ?: continue

            val magnet = RUTOR_MAGNET_RE.find(block)?.groupValues?.get(1)
            val hash = HashAndFormat.infoHashOf(magnet) ?: continue
            if (!seen.add(hash)) continue

            val size = RUTOR_SIZE_RE.find(block)?.let {
                HashAndFormat.parseSize("${it.groupValues[1]} ${it.groupValues[2]}")
            }
            val seeders = RUTOR_SEED_RE.find(block)?.groupValues?.get(1)?.let { extractDigits(it) }
            val leechers = RUTOR_LEECH_RE.find(block)?.groupValues?.get(1)?.let { extractDigits(it) }
            val createdAt = RUTOR_DATE_RE.find(block)?.groupValues?.get(1)?.let { parseRutorDate(it) }
            val downgif = RUTOR_DOWNGIF_RE.find(block)?.groupValues?.get(1)?.let {
                if (it.startsWith("//")) "https:$it" else it
            }

            items.add(
                BtItem(
                    id = "rutor:$hash",
                    title = title,
                    source = "rutor",
                    sources = listOf("rutor"),
                    type = normalizeCategory("", title),
                    size = size,
                    createdAt = createdAt,
                    magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
                    torrent = downgif,
                    href = "https://rutor.info$torrentPath",
                    seeders = seeders,
                    leechers = leechers,
                    infoHash = hash,
                )
            )
        }
        return items
    }

    /**
     * 从做种/下载数 HTML 片段提取数字文本并走统一清洗；带负号的 "-5" 会被识别为负数并丢弃为 null，
     * 避免旧实现用 `\\d+` 把 "-5" 截成 5。
     */
    private fun extractDigits(text: String): Int? =
        Regex("-?\\d+").find(HTML_TAG_RE.replace(text, " "))?.value?.let { HashAndFormat.parsePeerText(it) }

    private fun parseRutorDate(text: String): String? {
        val m = Regex("(\\d{1,2})\\s+([А-Яа-яЁё]{3,})\\s+(\\d{2})").find(text.trim()) ?: return null
        val day = m.groupValues[1].toIntOrNull() ?: return null
        val month = RUTOR_MONTHS[m.groupValues[2].lowercase(Locale.ROOT).take(3)] ?: return null
        val yy = m.groupValues[3].toIntOrNull() ?: return null
        val year = 2000 + yy
        return String.format(Locale.US, "%04d-%02d-%02dT00:00:00.000Z", year, month, day)
    }

    // --- Helpers ---
    private fun getRequest(url: String): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "*/*")
        .get()
        .build()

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

    private fun decodeHtmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace(NUMERIC_HEX_ENTITY_RE) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 0..0xFFFF) cp.toChar().toString() else m.value
        }
        .replace(NUMERIC_DEC_ENTITY_RE) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 0..0xFFFF) cp.toChar().toString() else m.value
        }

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
