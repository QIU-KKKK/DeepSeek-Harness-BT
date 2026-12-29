package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.TokyoToshoRssPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 89：Android 端 TokyoTosho 零结果（只返回 RSS 尾部）回归。
 *
 * 2026-12-29 实测：查询无结果时站点返回 HTTP 200，正文只有 `</channel> </rss>`（17 字节），
 * 缺少开头的 `<rss>`/`<item>`。旧校验把它当成「非 RSS」错误，用户搜不到结果时会看到源不可用。
 */
class Phase89TokyoToshoEmptyRssTest {

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("bt-search-android/app/$relative"),
            File("../app/$relative"),
            File("../bt-search-android/app/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    // 真实零结果响应（两个镜像实测均为 17 字节）。
    private val emptyTail = "</channel> </rss>"

    private val fullRss =
        "<?xml version=\"1.0\"?><rss><channel><item>" +
            "<title>[SubsPlease] Frieren - 01 (1080p)</title><category>Anime</category>" +
            "<link>https://tokyo-tosho.net/download/123.torrent</link>" +
            "<guid>https://tokyo-tosho.net/details.php?id=123</guid>" +
            "<pubDate>Tue, 01 Dec 2026 03:54:45 GMT</pubDate>" +
            "<description><![CDATA[<a href=\"magnet:?xt=urn:btih:" + "a".repeat(40) +
            "\">Magnet</a> | Size: 1.45 GiB | Submitter: SubsPlease]]></description>" +
            "</item></channel></rss>"

    @Test
    fun bareRssTailIsAcceptedAsEmptyRss() {
        assertTrue("真实零结果响应必须被接受", TokyoToshoRssPolicy.looksLikeRss(emptyTail))
        assertTrue(TokyoToshoRssPolicy.isEmptyRss(emptyTail))
        assertTrue(TokyoToshoRssPolicy.looksLikeRss("  </rss>  "))
        assertTrue(TokyoToshoRssPolicy.isEmptyRss("</rss>"))
    }

    @Test
    fun fullRssIsAcceptedAndNotEmpty() {
        assertTrue(TokyoToshoRssPolicy.looksLikeRss(fullRss))
        assertFalse("有 <rss>/<item> 的正常 RSS 不是空结果", TokyoToshoRssPolicy.isEmptyRss(fullRss))
    }

    @Test
    fun htmlAndJunkAreStillRejected() {
        assertFalse("HTML 拦截页必须判为无效", TokyoToshoRssPolicy.looksLikeRss("<html><body>Just a moment</body></html>"))
        assertFalse("HTML 里出现 </rss> 也不能当空结果", TokyoToshoRssPolicy.looksLikeRss("<html></rss></html>"))
        assertFalse(TokyoToshoRssPolicy.looksLikeRss("<not-rss/>"))
        assertFalse(TokyoToshoRssPolicy.looksLikeRss(""))
        assertFalse(TokyoToshoRssPolicy.looksLikeRss("   "))
        assertFalse(TokyoToshoRssPolicy.looksLikeRss(null))
        assertFalse(TokyoToshoRssPolicy.isEmptyRss("<html></rss></html>"))
        assertFalse(TokyoToshoRssPolicy.isEmptyRss(""))
        assertFalse(TokyoToshoRssPolicy.isEmptyRss(null))
    }

    @Test
    fun repositoryWiresPolicyIntoSearchAndProbe() {
        val repo = sourceFile("src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)
        assertTrue(
            "searchTokyoTosho 必须用 TokyoToshoRssPolicy 校验响应",
            repo.contains("if (TokyoToshoRssPolicy.isEmptyRss(content)) return emptyList()"),
        )
        val searchStart = repo.indexOf("private suspend fun searchTokyoTosho(")
        assertTrue("必须能定位 searchTokyoTosho", searchStart >= 0)
        val searchBody = repo.substring(searchStart, repo.indexOf("// --- 17.", searchStart))
        assertTrue(
            "searchTokyoTosho 的 isValid 必须走统一策略",
            searchBody.contains("isValid = { TokyoToshoRssPolicy.looksLikeRss(it) }"),
        )
        val probeStart = repo.indexOf("if (sourceId == \"tokyotosho\") {")
        assertTrue("必须能定位 tokyotosho 探测分支", probeStart >= 0)
        val probeBody = repo.substring(probeStart, repo.indexOf("val req = when (sourceId)", probeStart))
        assertTrue(
            "健康探测的 isValid 也必须走统一策略",
            probeBody.contains("isValid = { TokyoToshoRssPolicy.looksLikeRss(it) }"),
        )
    }
}
