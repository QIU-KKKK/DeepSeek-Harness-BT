package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import java.net.Proxy

/**
 * 阶段 37：BTDig 搜索的纯协调器（可注入 [Fetcher]，便于离线测试取消 / 超时 / URL 选择）。
 *
 * 不捕获异常：取消时 CancellationException 原样向上传播，传输超时（SocketTimeoutException /
 * IOException）也原样抛出，由现有 NetworkPolicy / ViewModel 外层超时与错误友好化处理；
 * 这里不静默回退 clearnet，也不吞成空列表。
 */
object BtdigSearch {

    fun interface Fetcher {
        suspend fun fetch(url: String): String
    }

    /** 按 proxy 选择官方入口，取回正文后交给 [BtdigParser]（其内含验证页 / 0 结果 / 异常页区分）。 */
    suspend fun search(proxy: Proxy?, query: String, fetcher: Fetcher): List<BtItem> {
        val url = BtdigRoute.searchUrl(proxy, query)
        val html = fetcher.fetch(url)
        return BtdigParser.parse(html, BtdigRoute.baseUrlForProxy(proxy))
    }
}
