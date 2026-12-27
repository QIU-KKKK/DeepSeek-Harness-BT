package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.BtdigParser
import com.qiukkkk.btsearch.data.BtdigRoute
import com.qiukkkk.btsearch.data.BtdigSearch
import com.qiukkkk.btsearch.data.BtRepository
import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.SourceChallenges
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * 阶段 37：BTDig 官方 onion / Tor SOCKS 路由（Android）。
 *
 * 离线证据：
 *  - 真实 onion 结果页 fixture：`bt-local-build-phase37/tor/btdig-onion-dune.html`（10 个 one_result）；
 *  - 真实 onion 0 结果页 fixture：`bt-local-build-phase37/tor/btdig-onion-zero.html`（`0 개의 결과가 있습니다`）；
 *  - 不访问网络：URL/Proxy 策略用真实 OkHttpClient 对象；取消/超时/解析用 FakeFetcher 或本地假 SOCKS5。
 *
 * 注意：本机没有 Android Orbot / 真机；这些测试只证明 JVM 上的路由策略、解析与 SOCKS 远程解析调用，
 * 不宣称 Android 真机 onion 端到端已验证。
 */
class Phase37BtdigOnionTest {

    companion object {
        private const val ONION_HOST = BtdigRoute.ONION_HOST
        private const val ONION_BASE = BtdigRoute.ONION_BASE
        private const val CLEARNET_BASE = BtdigRoute.CLEARNET_BASE
        private val HASH_RE = Regex("^[0-9a-f]{40}$")
        private const val ONION_QUERY = "http://$ONION_HOST/search?q=Dune&p=0"
        private const val CLEARNET_QUERY = "https://btdig.com/search?q=Dune&p=0"

        private val ONION_HTML: String by lazy {
            workspaceFile("bt-local-build-phase37/tor/btdig-onion-dune.html").readText(Charsets.UTF_8)
        }
        private val ONION_ZERO_HTML: String by lazy {
            workspaceFile("bt-local-build-phase37/tor/btdig-onion-zero.html").readText(Charsets.UTF_8)
        }

        private fun workspaceFile(relative: String): File {
            val tried = ArrayList<String>()
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            var depth = 0
            while (dir != null && depth < 10) {
                val candidate = File(dir, relative)
                tried.add(candidate.path)
                if (candidate.isFile) return candidate
                dir = dir.parentFile
                depth += 1
            }
            for (rel in listOf(relative, "../$relative", "../../$relative", "bt-search-android/$relative")) {
                val f = File(rel)
                tried.add(f.absolutePath)
                if (f.isFile) return f
            }
            error("找不到 $relative（cwd=${File(".").absolutePath}，尝试过 $tried）")
        }

        private fun readSource(relative: String): String {
            val candidates = listOf(
                File(relative),
                File("bt-search-android/$relative"),
                File("../$relative"),
                File("../bt-search-android/$relative"),
                File(System.getProperty("user.dir") ?: ".", relative),
            )
            val file = candidates.firstOrNull { it.isFile }
                ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
            return file.readText(Charsets.UTF_8)
        }

        private fun extractFunction(source: String, signatureStart: String): String {
            val start = source.indexOf(signatureStart)
            require(start >= 0) { "找不到签名：$signatureStart" }
            val open = source.indexOf('{', start)
            require(open >= 0) { "找不到 '{'：$signatureStart" }
            var depth = 0
            var i = open
            while (i < source.length) {
                when (source[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return source.substring(start, i + 1)
                    }
                }
                i++
            }
            error("花括号未闭合：$signatureStart")
        }

        private fun countOccurrences(text: String, needle: String): Int {
            var count = 0
            var from = 0
            while (true) {
                val at = text.indexOf(needle, from)
                if (at < 0) return count
                count++
                from = at + needle.length
            }
        }

        private fun socksProxy(port: Int = 9050): Proxy =
            BtRepository.parseProxy("socks5://127.0.0.1:$port")
                ?: error("socks5://127.0.0.1:$port 解析失败")

        private fun clientWith(proxy: Proxy?): OkHttpClient =
            OkHttpClient.Builder().apply { if (proxy != null) proxy(proxy) }.build()

        /** 与真实 onion / clearnet 页面同构的最小结果块；magnet 用 `&amp;` 模拟 HTML 属性。 */
        private fun resultBlock(
            title: String,
            hash: String,
            href: String = "/$hash/dune",
            size: String = "1.50 GB",
            files: String = "3",
            magnet: String = "magnet:?xt=urn:btih:$hash&amp;dn=Test&amp;tr=udp%3A%2F%2Ftracker.example%3A80%2Fannounce",
        ): String = """
            <div class="one_result" style="display:table-row">
              <div class="torrent_name"><a href="$href">$title</a></div>
              <span class="torrent_files">$files</span>
              <span class="torrent_size">$size</span>
              <div class="torrent_magnet"><a href="$magnet">magnet</a></div>
            </div>
        """.trimIndent() + "\n"

        private fun page(vararg blocks: String): String =
            "<html><body>" + blocks.joinToString("") + "</body></html>"
    }

    // ------------------------------------------------------------------
    // 1. 真实 onion fixture 解析（≥10 条，全字段语义）
    // ------------------------------------------------------------------

    @Test
    fun onionFixture_parsesTenCompleteItems_withOnionHrefAndFileCount() {
        val items = BtdigParser.parse(ONION_HTML, ONION_BASE)
        assertEquals("真实 onion 结果页应有 10 条 one_result", 10, items.size)
        assertEquals("10 个不同 hash", 10, items.map { it.infoHash }.toSet().size)

        items.forEachIndexed { index, item ->
            val tag = "[$index] ${item.title}"
            assertTrue("$tag title 非空", item.title.isNotBlank())
            assertEquals("$tag title 已 normalizeTitle", HashAndFormat.normalizeTitle(item.title), item.title)
            assertEquals("$tag source", "btdig", item.source)
            assertEquals("$tag sources", listOf("btdig"), item.sources)
            assertEquals("$tag provider 与源名一致（阶段38 对齐插件/桌面）", "btdig", item.provider)
            assertTrue("$tag id 前缀", item.id.startsWith("btdig:"))
            assertTrue("$tag hash 为 40 位小写 hex", HASH_RE.matches(item.infoHash ?: ""))
            assertEquals("$tag id 由 hash 构成", "btdig:${item.infoHash}", item.id)
            assertEquals("$tag type 用既有 normalizeCategory(\"\", title)", HashAndFormat.normalizeCategory("", item.title), item.type)
            assertNotNull("$tag size", item.size)
            assertNotNull("$tag fileCount", item.fileCount)
            assertTrue("$tag fileCount 为正", (item.fileCount ?: 0) > 0)
            assertNull("$tag createdAt 保持 null", item.createdAt)
            assertNull("$tag seeders 保持 null", item.seeders)
            assertNull("$tag leechers 保持 null", item.leechers)
            assertNull("$tag torrent 保持 null", item.torrent)
            val magnet = item.magnet ?: ""
            assertTrue("$tag magnet 保留 xt", magnet.startsWith("magnet:?xt=urn:btih:"))
            assertTrue("$tag magnet 已解码实体（不能带 &amp;）", !magnet.contains("&amp;"))
            assertTrue("$tag magnet 保留 dn", magnet.contains("&dn="))
            assertTrue("$tag magnet 保留 tracker", magnet.contains("&tr="))
            assertEquals("$tag magnet hash 与 infoHash 一致", item.infoHash, HashAndFormat.infoHashOf(magnet))
            val href = item.href ?: ""
            assertTrue("$tag href 基于官方 onion base", href.startsWith("$ONION_BASE/"))
            assertFalse("$tag href 不得是 clearnet", href.contains("btdig.com"))
            assertFalse("$tag href 不得是第三方代理", href.contains("tor2web", ignoreCase = true) || href.contains("onion.ly", ignoreCase = true))
        }

        val first = items[0]
        assertEquals("Frank Herbert", first.title)
        assertEquals("0048d9a7822527638fe6647915e90d26ab262a8f", first.infoHash)
        assertEquals(HashAndFormat.parseSize("4.25 GB"), first.size)
        assertEquals(698, first.fileCount)
        assertEquals("$ONION_BASE/0048d9a7822527638fe6647915e90d26ab262a8f/dune", first.href)
        assertEquals(
            "magnet:?xt=urn:btih:0048d9a7822527638fe6647915e90d26ab262a8f" +
                "&dn=Frank+Herbert" +
                "&tr=udp://tracker.openbittorrent.com:80" +
                "&tr=udp://tracker.opentrackr.org:1337/announce",
            first.magnet,
        )
        assertEquals("上游完整 magnet 的 2 个 tracker 全部保留", 2, countOccurrences(first.magnet ?: "", "&tr="))
    }

    @Test
    fun onionHrefs_resolveToActualBase_andRejectNonOfficialHosts() {
        val hash = "ab".repeat(20)
        val relative = BtdigParser.parse(page(resultBlock("Dune A", hash, href = "/$hash/dune")), CLEARNET_BASE).single()
        assertEquals("$CLEARNET_BASE/$hash/dune", relative.href)

        val absoluteClearnet = BtdigParser.parse(
            page(resultBlock("Dune A", hash, href = "https://btdig.com/$hash/dune")),
            CLEARNET_BASE,
        ).single()
        assertEquals("$CLEARNET_BASE/$hash/dune", absoluteClearnet.href)

        val clearnetPageServedViaOnion = BtdigParser.parse(
            page(resultBlock("Dune A", hash, href = "https://btdig.com/$hash/dune")),
            ONION_BASE,
        ).single()
        assertEquals("onion 路由下详情链接必须改写为 onion base", "$ONION_BASE/$hash/dune", clearnetPageServedViaOnion.href)

        val onionAbsolute = BtdigParser.parse(
            page(resultBlock("Dune A", hash, href = "http://$ONION_HOST/$hash/dune")),
            ONION_BASE,
        ).single()
        assertEquals("$ONION_BASE/$hash/dune", onionAbsolute.href)

        val languageSubdomain = BtdigParser.parse(
            page(resultBlock("Dune A", hash, href = "http://ko.$ONION_HOST/$hash/dune")),
            ONION_BASE,
        ).single()
        assertEquals("语言子域也归一到官方 onion base", "$ONION_BASE/$hash/dune", languageSubdomain.href)

        val evil = BtdigParser.parse(
            page(resultBlock("Dune A", hash, href = "https://evil.example/$hash/dune")),
            ONION_BASE,
        ).single()
        assertNull("第三方 / 未知域名 href 不写入", evil.href)
        assertNull(BtdigParser.resolveHref("magnet:?xt=urn:btih:$hash", ONION_BASE))
        assertNull(BtdigParser.resolveHref("javascript:alert(1)", ONION_BASE))
        assertNull(BtdigParser.resolveHref("", ONION_BASE))
    }

    @Test
    fun clearnetBase_parsesSyntheticPageWithRelativeHref_andKeepsMagnetSemantics() {
        val hash = "cd".repeat(20)
        val items = BtdigParser.parse(
            page(resultBlock("Dune: Part Two", hash, href = "/$hash/dune-part-two", size = "1.50 GB", files = "12")),
            CLEARNET_BASE,
        )
        assertEquals(1, items.size)
        val item = items[0]
        assertEquals("Dune: Part Two", item.title)
        assertEquals("$CLEARNET_BASE/$hash/dune-part-two", item.href)
        assertEquals(HashAndFormat.parseSize("1.50 GB"), item.size)
        assertEquals(12, item.fileCount)
        assertEquals(
            "magnet:?xt=urn:btih:$hash&dn=Test&tr=udp%3A%2F%2Ftracker.example%3A80%2Fannounce",
            item.magnet,
        )
        assertEquals(hash, item.infoHash)
        assertEquals("btdig:$hash", item.id)
        assertEquals("btdig", item.source)
        assertEquals(listOf("btdig"), item.sources)
        assertEquals("btdig", item.provider)
    }

    @Test
    fun duplicateHash_keepsFirst_andUnparseableBlocksAreSkippedWhenOthersValid() {
        val hash = "ef".repeat(20)
        val html = page(
            resultBlock("Dune First", hash),
            resultBlock("Dune Duplicate", hash),
            "<div class=\"one_result\"><div class=\"torrent_name\">broken no magnet</div></div>",
            resultBlock("Dune Other", "12".repeat(20)),
        )
        val items = BtdigParser.parse(html, CLEARNET_BASE)
        assertEquals("同 hash 去重保留首次、无 magnet 块跳过", 2, items.size)
        assertEquals(listOf("Dune First", "Dune Other"), items.map { it.title })
        assertEquals(hash, items[0].infoHash)
    }

    // ------------------------------------------------------------------
    // 2. URL / Proxy 策略（真实 OkHttpClient 对象）
    // ------------------------------------------------------------------

    @Test
    fun urlSelection_socksUsesOfficialOnion_httpAndNoProxyUseClearnet() {
        for (raw in listOf("socks5://127.0.0.1:9050", "socks://127.0.0.1:9050")) {
            val proxy = BtRepository.parseProxy(raw) ?: error("解析失败：$raw")
            assertEquals("$raw → Proxy.Type.SOCKS", Proxy.Type.SOCKS, proxy.type())
            val address = proxy.address() as InetSocketAddress
            assertTrue("$raw 代理地址必须 unresolved（不触发本地 DNS）", address.isUnresolved)
            val client = clientWith(proxy)
            assertEquals("SOCKS client → 官方 onion", ONION_BASE, BtdigRoute.baseUrlFor(client))
            assertEquals(
                "$ONION_BASE/search?q=Dune+Part+Two&p=0",
                BtdigRoute.searchUrl(client, "Dune Part Two"),
            )
            assertEquals("$ONION_BASE/search?q=ubuntu&p=0", BtdigRoute.probeUrl(client))
        }

        val httpProxy = BtRepository.parseProxy("http://127.0.0.1:7890") ?: error("http 代理解析失败")
        assertEquals(Proxy.Type.HTTP, httpProxy.type())
        val httpClient = clientWith(httpProxy)
        assertEquals("HTTP 代理不切 onion", CLEARNET_BASE, BtdigRoute.baseUrlFor(httpClient))
        assertEquals("https://btdig.com/search?q=Dune&p=0", BtdigRoute.searchUrl(httpClient, "Dune"))
        assertEquals("https://btdig.com/search?q=ubuntu&p=0", BtdigRoute.probeUrl(httpClient))

        val noProxyClient = clientWith(null)
        assertNull(noProxyClient.proxy)
        assertEquals(CLEARNET_BASE, BtdigRoute.baseUrlFor(noProxyClient))
        assertEquals("https://btdig.com/search?q=Dune&p=0", BtdigRoute.searchUrl(noProxyClient, "Dune"))
        assertEquals("https://btdig.com/search?q=ubuntu&p=0", BtdigRoute.probeUrl(noProxyClient))
        assertEquals(CLEARNET_BASE, BtdigRoute.baseUrlForProxy(null))
        assertEquals("https://btdig.com/search?q=Dune&p=0", BtdigRoute.searchUrl(null, "Dune"))

        // 只有 SOCKS 才走 onion；DIRECT 不是 SOCKS。
        val direct = Proxy.NO_PROXY
        assertEquals(CLEARNET_BASE, BtdigRoute.baseUrlForProxy(direct))
        // 查询词编码与既有 urlEnc 一致（空格→+，中文 UTF-8 百分号编码）。
        assertEquals(
            "https://btdig.com/search?q=%E6%B2%99%E4%B8%98+%E4%B9%8B%E6%88%98&p=0",
            BtdigRoute.searchUrl(null, "沙丘 之战"),
        )
    }

    @Test
    fun socksProxy_remoteResolvesOnion_noLocalDnsLookup() {
        val lookups: MutableList<String> = Collections.synchronizedList(ArrayList())
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                lookups.add(hostname)
                if (hostname.endsWith(".onion", ignoreCase = true)) {
                    throw UnknownHostException("local DNS must not resolve .onion: $hostname")
                }
                return InetAddress.getAllByName(hostname).toList()
            }
        }

        val server = ServerSocket()
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        server.soTimeout = 5000
        val seen = AtomicReference<String>("")
        val serverError = AtomicReference<Throwable?>(null)
        val thread = Thread {
            try {
                server.accept().use { socket ->
                    socket.soTimeout = 3000
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())
                    // SOCKS5 greeting: VER, NMETHODS, METHODS
                    val ver = input.readUnsignedByte()
                    val methodCount = input.readUnsignedByte()
                    val methods = ByteArray(methodCount)
                    input.readFully(methods)
                    if (ver != 5) throw IOException("unexpected SOCKS version $ver")
                    output.write(byteArrayOf(5, 0))
                    output.flush()
                    // SOCKS5 CONNECT request: VER, CMD, RSV, ATYP, DST.ADDR, DST.PORT
                    val reqVer = input.readUnsignedByte()
                    val cmd = input.readUnsignedByte()
                    input.readUnsignedByte()
                    val atyp = input.readUnsignedByte()
                    val host = when (atyp) {
                        1 -> {
                            val ip = ByteArray(4)
                            input.readFully(ip)
                            InetAddress.getByAddress(ip).hostAddress.orEmpty()
                        }
                        3 -> {
                            val len = input.readUnsignedByte()
                            val bytes = ByteArray(len)
                            input.readFully(bytes)
                            String(bytes, Charsets.UTF_8)
                        }
                        4 -> {
                            val ip = ByteArray(16)
                            input.readFully(ip)
                            InetAddress.getByAddress(ip).hostAddress.orEmpty()
                        }
                        else -> throw IOException("unexpected ATYP $atyp")
                    }
                    val port = input.readUnsignedShort()
                    seen.set("ver=$reqVer;cmd=$cmd;atyp=$atyp;host=$host;port=$port")
                    // 返回 SOCKS5 一般失败，让 OkHttp 立即以 IOException 结束；关键在于域名已交给代理。
                    output.write(byteArrayOf(5, 1, 0, 1, 0, 0, 0, 0, 0, 0))
                    output.flush()
                }
            } catch (e: Throwable) {
                serverError.set(e)
            } finally {
                runCatching { server.close() }
            }
        }
        thread.isDaemon = true
        thread.start()

        val proxy = socksProxy(server.localPort)
        val unresolvedProxyAddress = proxy.address() as InetSocketAddress
        assertTrue("parseProxy 必须保持代理地址 unresolved", unresolvedProxyAddress.isUnresolved)
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .dns(dns)
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url(ONION_QUERY).build()
        assertThrows(IOException::class.java) {
            client.newCall(request).execute().use { response -> response.code }
        }
        thread.join(6000)

        assertFalse("本地 DNS 不得查询 .onion（实际 lookups=$lookups）", lookups.any { it.contains(ONION_HOST, ignoreCase = true) })
        assertNull("假 SOCKS 服务端不应异常：${serverError.get()}", serverError.get())
        assertEquals(
            "onion 域名必须以 ATYP=DOMAIN 原样交给 SOCKS5 代理远程解析",
            "ver=5;cmd=1;atyp=3;host=$ONION_HOST;port=80",
            seen.get(),
        )
    }

    // ------------------------------------------------------------------
    // 3. 0 结果 / 异常页 / 验证页 / 限流页
    // ------------------------------------------------------------------

    @Test
    fun realOnionZeroResultPage_returnsEmptyList() {
        val items = BtdigParser.parse(ONION_ZERO_HTML, ONION_BASE)
        assertTrue("真实 onion 0 结果页（0 개의 결과가 있습니다）应返回空列表", items.isEmpty())
        assertTrue("fixture 确实没有结果标记", !ONION_ZERO_HTML.contains("one_result") && !ONION_ZERO_HTML.contains("magnet:"))
    }

    @Test
    fun zeroResultMarkers_returnEmpty_forKnownLanguages() {
        val samples = listOf(
            "<html><body>No results found</body></html>",
            "<html><body>No results</body></html>",
            "<html><body>Nothing found</body></html>",
            "<html><body>0 results</body></html>",
            "<html><body>0 개의 결과가 있습니다</body></html>",
            "<html><body>找到 0 条结果</body></html>",
            "<html><body>没有找到相关结果</body></html>",
            "<html><body>結果が見つかりません</body></html>",
        )
        for (html in samples) {
            assertTrue("合法 0 结果页应返回空：${html.take(60)}", BtdigParser.parse(html, ONION_BASE).isEmpty())
        }
    }

    @Test
    fun anomalyPages_throwAnomalyError_notSilentEmpty() {
        val samples = listOf(
            "",
            "   \n\t",
            "<html><body>oops</body></html>",
            "<html><body><h1>Service Unavailable</h1></body></html>",
            "<div class=\"one_result\"><div>broken layout without title or magnet</div></div>",
            page("<div class=\"one_result\"><div class=\"torrent_name\"><a href=\"/abc/dune\">Dune</a></div></div>"),
            page("<div class=\"one_result\"><a href=\"magnet:?xt=urn:btih:${"ab".repeat(20)}\">x</a></div>"),
        )
        for (html in samples) {
            val ex = assertThrows(IllegalStateException::class.java) {
                BtdigParser.parse(html, ONION_BASE)
            }
            assertEquals("异常页错误文案（样本：${html.take(60)}）", BtdigParser.ANOMALY_MESSAGE, ex.message)
        }
    }

    @Test
    fun verificationPage_throwsChallengeError_notEmptyOrAnomaly() {
        val captcha = """
            <!DOCTYPE html><html><head><title>btdig.com</title></head><body>
            <h1>One more step</h1>
            <p>Please complete the security check to access</p>
            <div class="g-recaptcha" data-sitekey="test"></div>
            </body></html>
        """.trimIndent()
        val ex = assertThrows(IllegalStateException::class.java) {
            BtdigParser.parse(captcha, CLEARNET_BASE)
        }
        assertEquals(SourceChallenges.BTDIG_CHALLENGE_MESSAGE, ex.message)
        // 验证页无论走哪个 base 都不应被当成 0 结果或异常页。
        val onionEx = assertThrows(IllegalStateException::class.java) {
            BtdigParser.parse(captcha, ONION_BASE)
        }
        assertEquals(SourceChallenges.BTDIG_CHALLENGE_MESSAGE, onionEx.message)
    }

    @Test
    fun http200RateLimitPage_throwsExistingRateLimitMessage() {
        for (html in listOf(
            "<html><body>Too Many Requests</body></html>",
            "<html><body>Rate limit exceeded, please retry later.</body></html>",
            "<html><body>触发限流</body></html>",
        )) {
            val ex = assertThrows(IllegalStateException::class.java) {
                BtdigParser.parse(html, CLEARNET_BASE)
            }
            assertEquals(NetworkPolicy.BTDIG_RATE_LIMIT_MESSAGE, ex.message)
        }
    }

    // ------------------------------------------------------------------
    // 4. BtdigSearch 协调器：路由 / 验证页 / 取消 / 超时
    // ------------------------------------------------------------------

    @Test
    fun searchThroughSocks_requestsOnion_andParsesFixture() = runBlocking {
        val requested = AtomicReference("")
        val fetcher = BtdigSearch.Fetcher { url ->
            requested.set(url)
            ONION_HTML
        }
        val proxy = socksProxy()
        val items = BtdigSearch.search(proxy, "Dune", fetcher)
        assertEquals(ONION_QUERY, requested.get())
        assertEquals(10, items.size)
        assertTrue(items.all { it.href!!.startsWith("$ONION_BASE/") })
    }

    @Test
    fun searchClearnetForHttpAndNoProxy_keepsChallengeError() = runBlocking {
        for (proxy in listOf(BtRepository.parseProxy("http://127.0.0.1:7890"), null)) {
            val requested = AtomicReference("")
            val challenge = "<html><body><h1>One more step</h1><div class=\"g-recaptcha\"></div></body></html>"
            val fetcher = BtdigSearch.Fetcher { url ->
                requested.set(url)
                challenge
            }
            val ex = assertThrows(IllegalStateException::class.java) {
                runBlocking { BtdigSearch.search(proxy, "Dune", fetcher) }
            }
            assertEquals("非 SOCKS 仍请求 clearnet", CLEARNET_QUERY, requested.get())
            assertEquals("clearnet 验证页错误保留", SourceChallenges.BTDIG_CHALLENGE_MESSAGE, ex.message)
        }

        // clearnet 正常结果页走同一解析器，href 保持 clearnet。
        val hash = "34".repeat(20)
        val html = page(resultBlock("Dune Clearnet", hash, href = "/$hash/dune"))
        val items = BtdigSearch.search(null, "Dune") { html }
        assertEquals(ONION_BASE.contains("onion"), true)
        assertEquals(1, items.size)
        assertEquals("$CLEARNET_BASE/$hash/dune", items[0].href)
    }

    @Test
    fun searchCancellation_propagates_andDoesNotReturnEmpty() = runBlocking {
        val started = CompletableDeferred<String>()
        val cancelled = AtomicBoolean(false)
        val fetcher = BtdigSearch.Fetcher { url ->
            started.complete(url)
            try {
                awaitCancellation()
            } finally {
                cancelled.set(true)
            }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            BtdigSearch.search(socksProxy(), "Dune", fetcher)
        }
        val url = started.await()
        assertEquals("取消前已发起正确的 onion 请求", ONION_QUERY, url)
        assertTrue("请求进行中", job.isActive)
        job.cancelAndJoin()
        assertTrue("取消必须传播到 Job", job.isCancelled)
        assertTrue("取消必须传播到 fetcher（不吞异常、不继续等待）", cancelled.get())
    }

    @Test
    fun searchTimeout_returnsNullThroughOuterTimeout_andPropagatesTransportTimeout() = runBlocking {
        val cancelled = AtomicBoolean(false)
        val result = withTimeoutOrNull(80L) {
            BtdigSearch.search(socksProxy(), "Dune") {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.set(true)
                }
            }
        }
        assertNull("外层超时应返回 null（而不是空列表/部分结果）", result)
        assertTrue("超时必须取消底层 fetcher", cancelled.get())

        val timeout = SocketTimeoutException("BTDig read timed out (test)")
        val ex = assertThrows(SocketTimeoutException::class.java) {
            runBlocking { BtdigSearch.search(socksProxy(), "Dune") { throw timeout } }
        }
        assertEquals("传输超时原样传播给 NetworkPolicy / ViewModel", timeout.message, ex.message)
        assertTrue("超时不是 CancellationException，不能被吞成空列表", ex is IOException)
    }

    @Test
    fun searchTimeout_withTimeoutThrowsTimeoutCancellationException() = runBlocking {
        val ex = assertThrows(kotlinx.coroutines.TimeoutCancellationException::class.java) {
            runBlocking {
                withTimeout(60L) {
                    BtdigSearch.search(socksProxy(), "Dune") { awaitCancellation() }
                }
            }
        }
        assertTrue("withTimeout 以 TimeoutCancellationException 结束", ex.message?.contains("Timed out") == true)
    }

    // ------------------------------------------------------------------
    // 5. 接线契约与 Android 正则兼容
    // ------------------------------------------------------------------

    @Test
    fun repositoryWiring_searchAndHealthProbeUseProxyAwareRoute_andSharedParser() {
        val repo = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt")
        val searchFn = extractFunction(repo, "private suspend fun searchBtdig(")
        assertTrue("搜索通过 client.proxy 路由", searchFn.contains("BtdigSearch.search(client.proxy, query)"))
        assertTrue("BTDig 搜索使用关闭重定向的专用 client", searchFn.contains("BtdigRoute.noRedirectClient(client)"))
        assertTrue("搜索沿用可取消的 BTDig 专用 GET", searchFn.contains("execBtDigGetSuspend(dedicated, url)"))
        assertFalse("搜索不得再使用跟随重定向的通用 execGetSuspend", searchFn.contains("execGetSuspend(client, url)"))
        assertFalse("searchBtdig 不得再硬编码 btdig.com", searchFn.contains("https://btdig.com"))
        assertFalse("searchBtdig 不得再内联解析", searchFn.contains("BTDIG_BLOCK_RE"))

        val probeFn = extractFunction(repo, "private suspend fun probeSource(")
        assertTrue("健康探测有 btdig 专用分支", probeFn.contains("if (sourceId == \"btdig\") {"))
        assertTrue(probeFn.contains("return probeBtdig(client)"))
        assertFalse("probeSource 不得再硬编码 btdig.com", probeFn.contains("btdig.com"))
        val probeBtdig = extractFunction(repo, "private fun probeBtdig(")
        assertTrue("探测 URL 按 client proxy 选择", probeBtdig.contains("getRequest(BtdigRoute.probeUrl(client))"))
        assertTrue("探测同样使用关闭重定向的专用 client", probeBtdig.contains("BtdigRoute.noRedirectClient(client)"))
        assertTrue("探测 3xx 视为错误并保留 Location 供诊断", probeBtdig.contains("BtdigRoute.redirectError(resp.code, resp.header(\"Location\"))"))
        assertTrue("非 2xx 保留 HTTP 状态错误", probeBtdig.contains("if (!resp.isSuccessful) throw IllegalStateException(\"HTTP ${'$'}{resp.code}\")"))
        val htmlIndex = probeBtdig.indexOf("val html = resp.body?.string().orEmpty()")
        val parseIndex = probeBtdig.indexOf("BtdigParser.parse(html, BtdigRoute.baseUrlFor(client))")
        val returnIndex = probeBtdig.indexOf("return \"HTTP ${'$'}{resp.code}\"")
        assertTrue("探测必须读取正文", htmlIndex >= 0)
        assertTrue("探测必须用解析器校验验证页/异常页/0结果", parseIndex > htmlIndex)
        assertTrue("正文校验在返回成功之前", returnIndex > parseIndex)
    }

    @Test
    fun newHelpers_arePureJvm_androidCompatibleRegex_andNoThirdPartyProxyFallback() {
        val route = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtdigRoute.kt")
        val parser = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtdigParser.kt")
        val search = readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtdigSearch.kt")

        assertEquals("官方 onion 主机写死为已知值", "btdigggink2pdqzqrik3blmqemsbntpzwxottujilcdjfz56jumzfsyd.onion", BtdigRoute.ONION_HOST)
        assertEquals("onion 使用 HTTP（不走 clearnet TLS）", "http://" + BtdigRoute.ONION_HOST, BtdigRoute.ONION_BASE)
        assertEquals("clearnet 保持 HTTPS", "https://btdig.com", BtdigRoute.CLEARNET_BASE)
        assertTrue("只有 Proxy.Type.SOCKS 才切 onion", route.contains("Proxy.Type.SOCKS"))
        assertTrue("非 SOCKS 的基础地址是 clearnet", route.contains("else CLEARNET_BASE"))

        for ((name, source) in listOf("BtdigRoute.kt" to route, "BtdigParser.kt" to parser, "BtdigSearch.kt" to search)) {
            assertFalse("$name 不得依赖 Android", source.contains("import android.") || source.contains("import androidx."))
            for (flag in listOf("RegexOption", "UNICODE_CHARACTER_CLASS", "CANON_EQ", "COMMENTS", "(?U)", "(?c)", "(?x)")) {
                assertFalse("$name 不得使用 Android 不兼容正则写法：$flag", source.contains(flag))
            }
            assertFalse("$name 不得引入 Tor2web/公共代理域名", Regex("(?i)(tor2web|onion\\.ly|onion\\.to|torproxy)").containsMatchIn(source))
        }
        // 安全约束：.onion 目的地不能由项目代码用解析型 InetSocketAddress 构造。
        assertFalse("BtdigRoute 不得本地解析 .onion", route.contains("InetSocketAddress("))
        assertFalse("BtRepository.parseProxy 保持 createUnresolved", readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").contains("InetSocketAddress(host, port)"))
    }
}
