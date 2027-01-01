package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HEALTH_BADGE_CAPTCHA
import com.qiukkkk.btsearch.data.HEALTH_BADGE_FAILED
import com.qiukkkk.btsearch.data.HEALTH_BADGE_RATE_LIMITED
import com.qiukkkk.btsearch.data.HEALTH_BADGE_TIMEOUT
import com.qiukkkk.btsearch.data.HEALTH_BADGE_UNAVAILABLE
import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.healthBadgeText
import com.qiukkkk.btsearch.data.healthDetailText
import com.qiukkkk.btsearch.model.HealthResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 19 R19-04：健康检查失败不再一律显示「超时」，按 detail 归类并展示具体原因。
 *
 * 缺陷：SettingsScreen SourceToggleRow 用 `if (health.ok) "${health.latencyMs}ms" else "超时"`，
 * 从不消费 HealthResult.detail，导致限流(429)、人机验证等真实原因被掩盖。
 *
 * 修复：纯 Kotlin healthBadgeText/healthDetailText；UI 徽标使用 helper，失败且 detail 非空时
 * 在来源 desc 下方追加 detail（最多两行省略、danger 语义色、读屏可读完整原因）。
 */
class HealthBadgePolicyTest {

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("bt-search-android/$relative"),
            File("../$relative"),
            File("../bt-search-android/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val braceOpen = source.indexOf('{', start)
        require(braceOpen >= 0) { "找不到函数体：$signatureStart" }
        var depth = 0
        var i = braceOpen
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(braceOpen, i + 1)
                }
            }
            i++
        }
        error("函数花括号未闭合：$signatureStart")
    }

    private fun health(ok: Boolean, latencyMs: Long = 0L, detail: String = ""): HealthResult =
        HealthResult(id = "src", label = "来源", ok = ok, latencyMs = latencyMs, detail = detail)

    private fun settingsScreen(): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/ui/screens/SettingsScreen.kt").readText(Charsets.UTF_8)

    /* ============================== helper 矩阵 ============================== */

    @Test
    fun successAlwaysShowsLatencyMs_evenWhenDetailIsNotOk() {
        assertEquals("0ms", healthBadgeText(health(true, 0, "")))
        assertEquals("123ms", healthBadgeText(health(true, 123, "HTTP 200")))
        assertEquals("15000ms", healthBadgeText(health(true, 15000, "探测超时")))
        assertNull("成功不展示 detail", healthDetailText(health(true, 123, "HTTP 200")))
        assertNull(healthDetailText(health(true, 123, "探测超时")))
    }

    @Test
    fun failureBadgeClassifiesKnownDetails_intoShortLabels() {
        assertEquals(HEALTH_BADGE_TIMEOUT, healthBadgeText(health(false, 6500, "探测超时")))
        assertEquals("请求超时也必须归为超时", HEALTH_BADGE_TIMEOUT, healthBadgeText(health(false, 6500, "请求超时")))
        assertEquals(HEALTH_BADGE_TIMEOUT, healthBadgeText(health(false, 6500, "连接超时，请重试")))
        assertEquals(
            "人机验证失败不再显示为超时",
            HEALTH_BADGE_CAPTCHA,
            healthBadgeText(health(false, 300, "需要完成人机验证，当前不可用")),
        )
        assertEquals(
            "429 限流不再显示为超时",
            HEALTH_BADGE_RATE_LIMITED,
            healthBadgeText(health(false, 500, "服务限流（HTTP 429），请稍后重试")),
        )
        assertEquals(HEALTH_BADGE_UNAVAILABLE, healthBadgeText(health(false, 500, "该来源暂不可用")))
        assertEquals(HEALTH_BADGE_FAILED, healthBadgeText(health(false, 500, "HTTP 503")))
        assertEquals(HEALTH_BADGE_FAILED, healthBadgeText(health(false, 500, "未知错误")))
        assertEquals(HEALTH_BADGE_FAILED, healthBadgeText(health(false, 500, "")))
        assertEquals(HEALTH_BADGE_FAILED, healthBadgeText(health(false, 500, "   ")))
    }

    @Test
    fun failureBadgeKeywordPriority_isStable() {
        // 与需求给定顺序一致：超时 → 人机验证 → 限流 → 暂不可用 → 失败。
        assertEquals(HEALTH_BADGE_TIMEOUT, healthBadgeText(health(false, 1, "探测超时后出现人机验证")))
        assertEquals(HEALTH_BADGE_CAPTCHA, healthBadgeText(health(false, 1, "人机验证后限流")))
        assertEquals(HEALTH_BADGE_RATE_LIMITED, healthBadgeText(health(false, 1, "限流后暂不可用")))
        assertEquals(HEALTH_BADGE_UNAVAILABLE, healthBadgeText(health(false, 1, "暂不可用，HTTP 500")))
    }

    @Test
    fun detailText_exposedOnlyForFailuresWithNonBlankDetail() {
        assertEquals("探测超时", healthDetailText(health(false, 1, "探测超时")))
        assertEquals(
            "服务限流（HTTP 429），请稍后重试",
            healthDetailText(health(false, 1, "  服务限流（HTTP 429），请稍后重试  ")),
        )
        assertEquals(
            "需要完成人机验证，当前不可用",
            healthDetailText(health(false, 1, "需要完成人机验证，当前不可用")),
        )
        assertNull(healthDetailText(health(false, 1, "")))
        assertNull(healthDetailText(health(false, 1, "   ")))
        assertNull(healthDetailText(health(true, 1, "HTTP 200")))
    }

    @Test
    fun helper_isPureKotlinWithModelOnlyImport() {
        val src = sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/HealthBadge.kt").readText(Charsets.UTF_8)
        val imports = src.lines().map { it.trim() }.filter { it.startsWith("import ") }
        assertEquals(listOf("import com.qiukkkk.btsearch.model.HealthResult"), imports)
        listOf("android.", "androidx.", "viewModelScope", "OkHttp", "PrefsStore").forEach { forbidden ->
            assertFalse("HealthBadge.kt 应为纯 Kotlin，不能出现 $forbidden", src.contains(forbidden))
        }
    }

    @Test
    fun healthDetailsExplainSourceAndGatewayStatusWithoutChangingRetryPolicy() {
        for ((status, message) in listOf(521 to "源站连接失败（HTTP 521）", 502 to "网关响应异常（HTTP 502）")) {
            val detail = NetworkPolicy.friendlyExceptionMessage(IllegalStateException("HTTP $status"))
            assertEquals(message, healthDetailText(health(false, 5, detail)))
            assertFalse(NetworkPolicy.isRetryableMessage(detail))
        }
        val timeout = NetworkPolicy.friendlyExceptionMessage(java.net.SocketTimeoutException())
        assertEquals("超时", healthBadgeText(health(false, 3, timeout)))
        assertTrue(healthDetailText(health(false, 3, timeout)).orEmpty().contains("超时"))
    }

    /* ============================== SettingsScreen 契约 ============================== */

    @Test
    fun settingsCanFilterAndRetestOnlyFailedProbesWithoutSearchingOrEditingPreferences() {
        val screen = settingsScreen()
        val header = screen.substringAfter("item(key = SettingsListKeys.SOURCE_HEADER")
            .substringBefore("item(key = SettingsListKeys.NETWORK_FOOTER")
        assertTrue("仅异常入口", header.contains("仅异常"))
        assertTrue("复测异常入口", header.contains("复测异常"))
        assertTrue(header.contains("viewModel.recheckFailedSources("))
        assertTrue(header.contains("items = visibleSources"))
        assertTrue(extractFunction(screen, "private fun SourceToggleRow(").contains("checkedAtMs"))
        val vm = sourceFile("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText()
        val retry = extractFunction(vm, "fun recheckFailedSources(")
        assertTrue(retry.contains("network.checkHealth") && retry.contains("repository.checkAllHealth"))
        for (other in listOf("searchSource(", "startSearch(", "retryFailedSources(", "updatePrefs(", "submit(")) {
            assertFalse("复测不能触发 $other", retry.contains(other))
        }
    }

    @Test
    fun sourceToggleRow_usesBadgeHelper_andRemovesHardcodedTimeoutElseBranch() {
        val row = extractFunction(settingsScreen(), "private fun SourceToggleRow(")
        assertTrue("徽标必须由 healthBadgeText(health) 生成", row.contains("text = healthBadgeText(health)"))
        assertFalse("不得再保留 `else \"超时\"`", row.contains("else \"超时\""))
        assertFalse("行内不得再硬编码任何「超时」文案（交给 helper）", row.contains("\"超时\""))
        assertFalse("成功延迟不再由行内三目拼接", row.contains("health.latencyMs"))
        assertTrue("失败徽标仍用 danger 语义色", row.contains("statusColors.danger"))
        assertTrue("成功徽标仍用 success 语义色", row.contains("statusColors.success"))
    }

    @Test
    fun sourceToggleRow_showsConcreteDetail_onlyWhenFailedAndNonBlank() {
        val row = extractFunction(settingsScreen(), "private fun SourceToggleRow(")
        // UI 必须消费 detail（经纯 helper），不能像修复前那样完全忽略。
        assertTrue("必须消费 HealthResult.detail", row.contains("val healthDetail = health?.let { healthDetailText(it) }"))
        assertTrue("仅非空 detail 才追加一行", row.contains("if (healthDetail != null) {"))
        assertTrue(row.contains("text = healthDetail"))
        assertTrue("最多两行，2.0x 大字体不溢出", row.contains("maxLines = 2"))
        assertTrue(row.contains("overflow = TextOverflow.Ellipsis"))
        assertTrue("详情使用 error 语义色", row.contains("color = statusColors.danger"))
        assertTrue("读屏可读到完整具体原因", row.contains("contentDescription = \"健康检查失败：\$healthDetail\""))
        assertFalse("不得再用 health.detail 绕过 helper 直接展示", row.contains("health.detail"))

        // detail 行位于来源说明（source.desc）之后。
        val descIndex = row.indexOf("text = source.desc")
        val detailIndex = row.indexOf("text = healthDetail")
        assertTrue(descIndex >= 0 && detailIndex > descIndex)
    }

    @Test
    fun sourceToggleRow_keepsWholeRowSwitchSemantics_andLargeFontSafeLayout() {
        val row = extractFunction(settingsScreen(), "private fun SourceToggleRow(")
        // 既有整行 Role.Switch 语义不被破坏；Switch 本体不再单独触发。
        assertTrue(row.contains(".heightIn(min = 48.dp)"))
        assertTrue(row.contains(".toggleable("))
        assertTrue(row.contains("value = enabled"))
        assertTrue(row.contains("role = Role.Switch"))
        assertTrue(row.contains("onValueChange = onCheckedChange"))
        assertFalse("不得用固定高度压扁新增的 detail 行", row.contains(".height(48.dp)"))
        val switchIndex = row.lastIndexOf("Switch(")
        assertTrue(switchIndex >= 0)
        assertTrue("Switch 仅展示，不重复触发 toggle", row.substring(switchIndex).contains("onCheckedChange = null"))
        assertTrue("2.0x 下来源名必须给徽标让位（weight），避免徽标被挤出/裁切", row.contains("Modifier.weight(1f, fill = false)"))
        assertTrue("徽标保持单行短标签", row.contains("maxLines = 1"))
        // 新增 detail 行不使用 clearAndSetSemantics 覆盖整行，父级 toggleable 的合并语义保持完整。
        assertFalse(row.contains("clearAndSetSemantics"))
    }

    @Test
    fun settingsHealthCheckRetryButton_staysWired() {
        val screen = settingsScreen()
        val header = screen.substring(0, screen.indexOf("private fun SourceToggleRow("))
        assertTrue("测速已启用源（重试健康检查）入口保留", header.contains("onClick = viewModel::runHealthCheck"))
        assertTrue("测速中禁用重入", header.contains("enabled = !state.isCheckingHealth"))
        assertTrue(header.contains("Text(\"测速已启用源\""))
        assertTrue(header.contains("state.networkIssue == null && prefs.enabledSources.isNotEmpty()"))
    }
}
