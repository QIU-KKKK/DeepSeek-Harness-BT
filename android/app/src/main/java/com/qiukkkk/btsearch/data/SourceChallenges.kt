package com.qiukkkk.btsearch.data

/**
 * 阶段 16：来源以 HTTP 200 返回人机验证 / 挑战页时的识别（纯 Kotlin，可 JVM 单测）。
 *
 * 规则与 DSH 插件 bt-search-plugin/sources.js 的 isBtDigChallengePage 对齐：
 * 仅当页面没有任何结果块（one_result）且没有磁力链接（magnet:），并命中挑战特征时才判为验证页。
 * 这样正常结果页即使标题里出现 captcha / security check 也不会误判；普通空页返回 false。
 */
object SourceChallenges {

    /** 用户可见的 BTDig 验证页错误文案（与插件 / 桌面端一致）。 */
    const val BTDIG_CHALLENGE_MESSAGE = "BTDig 需要完成人机验证，当前不可用"

    /**
     * 挑战特征（大小写不敏感，仅用 Android 也支持的内联 (?i)，不引入任何额外正则选项）。
     * 特征清单与插件 BTDIG_CHALLENGE_RE 对齐。
     */
    private val CHALLENGE_RE = Regex(
        "(?i)(recaptcha|captcha|security check|one more step|challenge-platform|just a moment|" +
            "cf-chl|checking your browser|verify you are human|attention required|human verification)"
    )

    /** 是否把 [html] 判定为 BTDig 的验证 / 挑战页；普通结果页与普通空页均为 false。 */
    fun isBtDigChallengePage(html: String?): Boolean {
        val raw = html.orEmpty()
        if (raw.isEmpty()) return false
        // 有任一结果块或磁力链接说明是正常结果页（哪怕标题/描述里含 captcha 等字样），不判为验证页。
        if (raw.contains("one_result", ignoreCase = true) || raw.contains("magnet:", ignoreCase = true)) {
            return false
        }
        return CHALLENGE_RE.containsMatchIn(raw)
    }

    /** 若是 BTDig 验证页则抛出用户可见的 [IllegalStateException]；搜索与健康探测共用。 */
    fun throwIfBtDigChallengePage(html: String?) {
        if (isBtDigChallengePage(html)) throw IllegalStateException(BTDIG_CHALLENGE_MESSAGE)
    }
}
