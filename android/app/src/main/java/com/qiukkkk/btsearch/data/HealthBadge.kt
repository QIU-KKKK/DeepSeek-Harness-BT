package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.HealthResult

/**
 * 阶段 19：健康检查结果的短徽标与具体原因文案（纯 Kotlin，供设置页来源行与 JVM 测试共用）。
 *
 * 此前所有失败都显示「超时」且 detail 未展示：超时、限流(429)等真实原因被掩盖。
 * 徽标保持简短可读，具体 detail 由 [healthDetailText] 提供给 UI 在来源行内两行省略展示。
 */
const val HEALTH_BADGE_TIMEOUT = "超时"
const val HEALTH_BADGE_CAPTCHA = "人机验证"
const val HEALTH_BADGE_RATE_LIMITED = "限流"
const val HEALTH_BADGE_UNAVAILABLE = "暂不可用"
const val HEALTH_BADGE_FAILED = "失败"

/** 健康检查成功：显示延迟；失败：按 detail 关键词归类为 超时/人机验证/限流/暂不可用/失败。 */
fun healthBadgeText(health: HealthResult): String {
    if (health.ok) return "${health.latencyMs}ms"
    val detail = health.detail
    return when {
        detail.contains("超时") -> HEALTH_BADGE_TIMEOUT
        detail.contains("人机验证") -> HEALTH_BADGE_CAPTCHA
        detail.contains("限流") -> HEALTH_BADGE_RATE_LIMITED
        detail.contains("暂不可用") -> HEALTH_BADGE_UNAVAILABLE
        else -> HEALTH_BADGE_FAILED
    }
}

/**
 * 失败且 detail 非空时返回去首尾空白的具体原因（供来源行在 desc 下方追加展示）；否则返回 null。
 * 成功结果不展示 detail，空 detail 不生成空行。
 */
fun healthDetailText(health: HealthResult): String? {
    if (health.ok) return null
    return when (val detail = health.detail.trim()) {
        "" -> null
        "HTTP 521", "请求失败（HTTP 521）" -> "源站连接失败（HTTP 521）"
        "HTTP 502", "请求失败（HTTP 502）" -> "网关响应异常（HTTP 502）"
        else -> detail
    }
}
