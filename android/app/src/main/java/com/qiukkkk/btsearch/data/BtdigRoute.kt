package com.qiukkkk.btsearch.data

import okhttp3.OkHttpClient
import java.net.Proxy
import java.net.URLEncoder

/**
 * 阶段 37：BTDig 的官方入口路由（纯 JVM，可离线单测）。
 *
 * 规则：
 *  - 本次请求所用 OkHttpClient 的 proxy 是 [Proxy.Type.SOCKS]（用户配置了 Orbot / Tor 的
 *    SOCKS5 代理）→ 使用 BTDig 官方 onion 的 HTTP 地址；
 *  - HTTP 代理 / 无代理 / DIRECT → 继续使用 clearnet `https://btdig.com`；
 *  - 绝不自动切换到第三方公共代理，也不在 SOCKS 失败时回退 clearnet。
 *
 * `.onion` 的远程 DNS 解析由 SOCKS5 代理完成：OkHttp 4.12 对 SOCKS 路由会为目的地创建
 * unresolved InetSocketAddress，不会调用本地 Dns.lookup；本项目的 parseProxy 也用
 * InetSocketAddress.createUnresolved 构造代理地址。
 */
object BtdigRoute {

    const val CLEARNET_HOST = "btdig.com"
    const val ONION_HOST = "btdigggink2pdqzqrik3blmqemsbntpzwxottujilcdjfz56jumzfsyd.onion"
    const val CLEARNET_BASE = "https://$CLEARNET_HOST"
    const val ONION_BASE = "http://$ONION_HOST"

    /** 是否按 SOCKS 代理路线走官方 onion。 */
    fun isSocks(proxy: Proxy?): Boolean = proxy != null && proxy.type() == Proxy.Type.SOCKS

    /** 按 proxy 类型选择 BTDig 基础地址：SOCKS → onion，其余（含 null）→ clearnet。 */
    fun baseUrlForProxy(proxy: Proxy?): String = if (isSocks(proxy)) ONION_BASE else CLEARNET_BASE

    /** 按本次搜索实际使用的 OkHttpClient 的 proxy 选择基础地址。 */
    fun baseUrlFor(client: OkHttpClient): String = baseUrlForProxy(client.proxy)

    /** 构造搜索 URL：查询词编码与既有 urlEnc（URLEncoder UTF-8，空格→+）一致，页码固定从 0 开始。 */
    fun searchUrl(proxy: Proxy?, query: String, page: Int = 0): String =
        "${baseUrlForProxy(proxy)}/search?q=${URLEncoder.encode(query, "UTF-8")}&p=$page"

    fun searchUrl(client: OkHttpClient, query: String, page: Int = 0): String =
        searchUrl(client.proxy, query, page)

    /** 健康探测与既有探测词保持一致（ubuntu），同样按 proxy 类型选择 onion / clearnet。 */
    fun probeUrl(proxy: Proxy?): String = searchUrl(proxy, "ubuntu")

    fun probeUrl(client: OkHttpClient): String = probeUrl(client.proxy)
}
