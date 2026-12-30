package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.ClmSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 阶段 86：Android 端磁力猫会话 cookie 复用（纯函数 + 源码接线契约）。
 */
class Phase86ClmSessionTest {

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

    @Test
    fun absorbParsesSetCookieAndIgnoresAttributesAndMalformed() {
        val session = ClmSession()
        session.absorb(
            listOf(
                "server_name_session=abc123; Path=/; HttpOnly",
                "  other=v1 ; Max-Age=3600",
                "novalue",
                "=leadingEquals",
                "",
            ),
        )
        val snap = session.snapshot()
        assertEquals(2, snap.size)
        assertEquals("abc123", snap["server_name_session"])
        assertEquals("v1", snap["other"])
        assertEquals(2, session.size())
    }

    @Test
    fun laterValueOverridesEarlierAndHeaderIsJoined() {
        val session = ClmSession()
        session.absorb(listOf("server_name_session=old"))
        session.absorb(listOf("server_name_session=new", "extra=1"))
        assertEquals("new", session.snapshot()["server_name_session"])
        val header = session.cookieHeader()
        assertTrue("Cookie 头必须包含两个 cookie", header != null && header.contains("server_name_session=new") && header.contains("extra=1"))
        assertEquals(2, session.size())
    }

    @Test
    fun emptySessionHasNoHeader() {
        val session = ClmSession()
        assertNull(session.cookieHeader())
        assertTrue(session.snapshot().isEmpty())
        assertEquals(0, session.size())
    }

    @Test
    fun snapshotIsACopy() {
        val session = ClmSession()
        session.absorb(listOf("a=1"))
        val snap = session.snapshot()
        (snap as MutableMap<String, String>)["a"] = "tampered"
        snap["b"] = "injected"
        assertEquals("1", session.snapshot()["a"])
        assertEquals(1, session.size())
        assertNull(session.snapshot()["b"])
    }

    @Test
    fun concurrentAbsorbKeepsEveryCookie() {
        val session = ClmSession()
        val threads = 8
        val perThread = 40
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        try {
            repeat(threads) { t ->
                pool.submit {
                    try {
                        repeat(perThread) { i ->
                            session.absorb(listOf("k_${t}_$i=v$i"))
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue("并发 absorb 应在限时内完成", latch.await(20, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        assertEquals(threads * perThread, session.size())
    }

    @Test
    fun repositoryWiresSessionIntoFirstPageAndExtraPages() {
        val repo = sourceFile("src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)

        assertTrue("searchClm 必须为每个镜像创建一次会话", repo.contains("val session = ClmSession()"))
        assertTrue("第 1 页必须带会话", repo.contains("fetchClmPageWithGate(client, searchUrl, session)"))
        assertTrue(
            "额外页必须复用同一会话",
            repo.contains("val pageClient = client.guardRequests(this)") &&
                repo.contains("parseClmHtml(fetchClmPageWithGate(pageClient, url, session), mirror)"),
        )
        assertTrue(
            "fetchClmPageWithGate 必须接受可选会话",
            repo.contains("private fun fetchClmPageWithGate(client: OkHttpClient, url: String, session: ClmSession? = null)"),
        )
        assertTrue("已有 cookie 时首个请求必须带 Cookie 头", repo.contains("getRequest(url).newBuilder().header(\"Cookie\", seededCookie).build()"))
        assertTrue("首个响应 cookie 必须吸收进会话", repo.contains("session?.absorb(resp.headers(\"Set-Cookie\"))"))
        assertTrue("验证门响应 cookie 必须吸收进会话", repo.contains("session?.absorb(gateResp.headers(\"Set-Cookie\"))"))
        assertTrue("已有会话 cookie 必须并入本地 cookieMap", repo.contains("session?.snapshot()?.forEach { (k, v) -> cookieMap[k] = v }"))
        // 既有契约：分发分支字面量保持不变（EztvMatcherTest 断言）
        assertTrue(repo.contains("\"clm\" -> searchClm(client, q, mode, mirrors)"))
    }
}
