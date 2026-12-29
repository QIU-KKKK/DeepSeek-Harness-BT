package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.ClmPagePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 88：Android 端磁力猫镜像内容有效性校验与故障转移（纯策略 + 源码接线契约）。
 *
 * 实测 2026-12-29：clm.cc / cilimao.biz 返回 HTTP 200 + 客户端 JS 跳转页，
 * 旧实现只看状态码与门标记，会把它当成功镜像并静默返回 0 条，健康探测也报「可用」。
 */
class Phase88ClmPageValidityTest {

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

    // 真实死镜像页面样本（clm.cc / cilimao.biz，737 字节，HTTP 200）。
    private val deadJsPage = "<script>document.write(decodeURIComponent(window.atob(\"JTNDc2NyaXB0JTNF\")));</script>"

    private val liveResultPage =
        "<!doctype html><html><head><title>搜索结果 -   磁力猫</title></head><body><div id=\"wrapper\">" +
            "<div class=\"ssbox\"><a href=\"/information/abcdefghijklmnopabcdefghijklmnop\" " +
            "class=\"SearchListTitle_result_title\">CLM Item</a></div>" +
            "<div id=\"Bottom_bottom\"><div>©2018-2026   cilimao.app  磁力猫   v3.0</div></div>" +
            "</div></body></html>"

    private val liveEmptyPage =
        "<!doctype html><html><body><div id=\"No_result_container\">很抱歉，没有搜索到相关的内容</div>" +
            "<div>©2018-2026   cilimao.app  磁力猫   v3.0</div></body></html>"

    private val liveHomePage =
        "<!doctype html><html><head><title>磁力猫</title></head><body>" +
            "<div>©2018-2026   cilimao.app  磁力猫   v3.0</div></body></html>"

    private val verifyPage =
        "<!DOCTYPE HTML><html><head><title>验证页面/Verification Page</title></head><body></body></html>"

    @Test
    fun markersCoverResultEmptyAndHomePages() {
        assertEquals(listOf("cilimao.app", "/information/", "No_result_container"), ClmPagePolicy.MARKERS)
    }

    @Test
    fun realPagesAreValid() {
        assertTrue("结果页必须有效", ClmPagePolicy.looksValid(liveResultPage))
        assertTrue("空结果页必须有效", ClmPagePolicy.looksValid(liveEmptyPage))
        assertTrue("首页必须有效", ClmPagePolicy.looksValid(liveHomePage))
    }

    @Test
    fun deadAndVerificationPagesAreInvalid() {
        assertFalse("死镜像 JS 跳转页必须判为无效", ClmPagePolicy.looksValid(deadJsPage))
        assertFalse("验证页必须判为无效", ClmPagePolicy.looksValid(verifyPage))
        assertFalse("空响应必须判为无效", ClmPagePolicy.looksValid(""))
        assertFalse("null 必须判为无效", ClmPagePolicy.looksValid(null))
    }

    @Test
    fun repositoryValidatesPageContentOnBothReturnPathsAndProbe() {
        val repo = sourceFile("src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)

        assertTrue(
            "非门路径必须校验内容并抛错以便故障转移",
            repo.contains("if (!ClmPagePolicy.looksValid(html)) throw IllegalStateException(\"镜像返回非磁力猫页面\")"),
        )
        assertTrue(
            "过门后的二次 GET 也必须校验内容",
            repo.contains("val secondHtml = secondResp.body?.string().orEmpty()") &&
                repo.contains("if (!ClmPagePolicy.looksValid(secondHtml)) throw IllegalStateException(\"镜像返回非磁力猫页面\")"),
        )
        assertTrue(
            "健康探测必须同时校验内容",
            repo.contains("if (!ClmPagePolicy.looksValid(resp.body?.string().orEmpty())) {") &&
                repo.contains("throw IllegalStateException(\"非磁力猫页面\")"),
        )
        // 阶段 21 既有契约：clm 探测仍走纯 helper、逐镜像 root GET 并读取 HTTP code。
        assertTrue(repo.contains("HealthProbePolicy.probeClmMirrors(mirrors)"))
        assertTrue(repo.contains("getRequest(\"https://\$m/\")"))
        assertTrue(repo.contains("resp.code"))
        // 阶段 86 既有契约：分发字面量与会话接线保持不变。
        assertTrue(repo.contains("\"clm\" -> searchClm(client, q, mode, mirrors)"))
        assertTrue(repo.contains("val session = ClmSession()"))
    }
}
