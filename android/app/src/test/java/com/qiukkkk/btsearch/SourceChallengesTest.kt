package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.SourceChallenges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 16：BTDig 人机验证页识别（纯 Kotlin）+ 错误文案保留。
 *
 * 规则对齐插件 bt-search-plugin/sources.js 的 isBtDigChallengePage：
 * 仅当页面没有 one_result 且没有 magnet: 时，才允许按挑战特征判定；
 * 正常结果页（哪怕标题含 captcha / security check）与普通空页绝不误判。
 */
class SourceChallengesTest {

    // 当前 btdig.com/search 真实返回的 HTTP 200 reCAPTCHA 安全校验页（精简片段，保留关键特征），
    // 与插件测试 r15BtDigCaptchaHtml 同源。
    private val realCaptchaHtml = """
        <!DOCTYPE html><html><head><title>btdig.com</title></head><body>
        <h1>One more step</h1>
        <p>Please complete the security check to access</p>
        <div class="g-recaptcha" data-sitekey="test"></div>
        <script src="https://www.google.com/recaptcha/api.js?hl=en&onload=onloadCallback&render=explicit"></script>
        <!-- btdig.com --></body></html>
    """.trimIndent()

    // 正常搜索结果页：存在 one_result 与 magnet:，标题/描述刻意包含 captcha、security check 字样。
    private val normalResultsHtml = """
        <html><body>
        <div class="one_result">
          <div class="torrent_name">Captcha Security Check Bypass Tool 2026</div>
          <a href="magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567">magnet</a>
          <span class="torrent_size">1.45 GiB</span>
        </div>
        </body></html>
    """.trimIndent()

    @Test
    fun btdigChallengeMessage_matchesPluginAndDesktopWording() {
        assertEquals("BTDig 需要完成人机验证，当前不可用", SourceChallenges.BTDIG_CHALLENGE_MESSAGE)
    }

    @Test
    fun realHttp200RecaptchaPage_isChallenge() {
        assertTrue(SourceChallenges.isBtDigChallengePage(realCaptchaHtml))
    }

    @Test
    fun realHttp200RecaptchaPage_throwsUserVisibleChallengeError() {
        val ex = assertThrows(IllegalStateException::class.java) {
            SourceChallenges.throwIfBtDigChallengePage(realCaptchaHtml)
        }
        assertEquals("BTDig 需要完成人机验证，当前不可用", ex.message)
    }

    @Test
    fun simplifiedCaptchaPages_areChallenge() {
        val samples = mapOf(
            "recaptcha widget" to "<html><body><div class=\"g-recaptcha\"></div></body></html>",
            "cloudflare just a moment" to
                "<html><head><title>Just a moment...</title></head><body><div id=\"cf-chl-widget\"></div></body></html>",
            "checking browser" to "<html><body>Checking your browser before accessing btdig.com</body></html>",
            "challenge platform" to
                "<html><head><script src=\"https://challenges.cloudflare.com/turnstile/v0/api.js\"></script></head>" +
                "<body><div id=\"challenge-platform\"></div></body></html>",
            "verify human" to "<html><body><h1>Verify you are human</h1></body></html>",
            "attention required" to "<html><head><title>Attention Required! | Cloudflare</title></head><body></body></html>",
            "human verification" to "<html><body><p>Human verification required to continue.</p></body></html>",
        )
        for ((name, html) in samples) {
            assertTrue("应判为验证页：$name", SourceChallenges.isBtDigChallengePage(html))
        }
    }

    @Test
    fun allElevenChallengeMarkers_areRecognized_caseInsensitively() {
        val markers = listOf(
            "recaptcha",
            "captcha",
            "security check",
            "one more step",
            "challenge-platform",
            "just a moment",
            "cf-chl",
            "checking your browser",
            "verify you are human",
            "attention required",
            "human verification",
        )
        assertEquals("插件规则共 11 个挑战特征", 11, markers.size)
        for (marker in markers) {
            val variants = listOf(
                marker,
                marker.uppercase(),
                marker.replaceFirstChar { it.uppercase() } + "!",
            )
            for (variant in variants) {
                assertTrue(
                    "应大小写不敏感识别特征：$variant",
                    SourceChallenges.isBtDigChallengePage("<html><body><p>$variant</p></body></html>"),
                )
            }
        }
    }

    @Test
    fun normalResultsPage_withOneResultAndMagnet_isNotChallenge_evenWhenTitleMentionsCaptcha() {
        assertTrue(normalResultsHtml.contains("one_result"))
        assertTrue(normalResultsHtml.contains("magnet:"))
        assertTrue(normalResultsHtml.contains("aptcha"))
        assertTrue(normalResultsHtml.contains("Security Check"))
        assertFalse(SourceChallenges.isBtDigChallengePage(normalResultsHtml))
    }

    @Test
    fun pageWithOneResultOnly_isNotChallenge() {
        assertFalse(
            SourceChallenges.isBtDigChallengePage(
                "<html><body><div class=\"one_result\">Just a moment - recaptcha security check</div></body></html>",
            ),
        )
    }

    @Test
    fun pageWithMagnetOnly_isNotChallenge() {
        assertFalse(
            SourceChallenges.isBtDigChallengePage(
                "<html><body><a href=\"magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567\">" +
                    "recaptcha security check</a></body></html>",
            ),
        )
    }

    @Test
    fun ordinaryEmptyPages_areNotChallenge() {
        val samples = listOf(
            null,
            "",
            "   ",
            "\n\t\r",
            "<html><head><title>btdig.com</title></head><body></body></html>",
            "<html><body><p>No results found. Please try another keyword.</p></body></html>",
        )
        for (sample in samples) {
            assertFalse(
                "普通空页应返回 false：${sample?.take(40)}",
                SourceChallenges.isBtDigChallengePage(sample),
            )
        }
    }

    @Test
    fun throwIfChallenge_doesNotThrowOnNormalOrEmptyPages() {
        SourceChallenges.throwIfBtDigChallengePage(normalResultsHtml)
        SourceChallenges.throwIfBtDigChallengePage("")
        SourceChallenges.throwIfBtDigChallengePage(null)
    }

    @Test
    fun networkPolicy_preservesBtDigChallengeMessage_andDoesNotRetryIt() {
        val msg = SourceChallenges.BTDIG_CHALLENGE_MESSAGE
        assertEquals(msg, NetworkPolicy.friendlyMessage(msg))
        assertEquals(msg, NetworkPolicy.friendlyMessage("  $msg  "))
        // 非 429/503/504 文本按设计 trim 后原样保留：带前缀时整段保留，验证提示不被改写。
        assertEquals(
            "HTTP 200 但返回验证页：$msg",
            NetworkPolicy.friendlyMessage("  HTTP 200 但返回验证页：$msg  "),
        )
        assertNull("人机验证不是 429/503/504，不应被退避重试", NetworkPolicy.retryableStatusOf(msg))
        assertFalse(NetworkPolicy.isRetryableMessage(msg))
    }

    @Test
    fun networkPolicy_friendlyMessagesForHealthHttpErrors() {
        assertEquals("服务限流（HTTP 429），请稍后重试", NetworkPolicy.friendlyMessage("HTTP 429"))
        assertEquals("服务暂不可用（HTTP 503），请稍后重试", NetworkPolicy.friendlyMessage("HTTP 503"))
        assertEquals("服务暂不可用（HTTP 504），请稍后重试", NetworkPolicy.friendlyMessage("HTTP 504"))
        assertEquals("HTTP 502", NetworkPolicy.friendlyMessage("HTTP 502"))
        assertEquals("加载失败，请稍后重试", NetworkPolicy.friendlyMessage(null))
    }
}
