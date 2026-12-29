package com.qiukkkk.btsearch.data

/**
 * 阶段 88：磁力猫镜像响应内容有效性判定（纯函数，JVM 可单测）。
 *
 * 实测 2026-12-29：`clm.cc` / `cilimao.biz` 等死镜像返回 **HTTP 200 + 客户端 JS 跳转页**
 * （base64 脚本跳到 `clm20.vip` 的「验证页面」），既没有 `challenge-c`，也没有任何磁力猫页面标记。
 * 旧实现只看状态码与门标记：
 *  - 搜索：把它当成成功镜像，解析出 0 条后静默返回空列表（插件/桌面还会把它缓存为首选 host）；
 *  - 健康探测：只看 2xx，报「可用」。
 *
 * 真实首页、结果页、空结果页（`No_result_container`）都含 `cilimao.app` 版权脚注，
 * 因此只要命中任一标记即视为有效页面；死镜像的 JS 跳转页与验证页全部落空。
 */
object ClmPagePolicy {

    /** 真实磁力猫页面必含其一（结果页 / 空结果页 / 首页）。 */
    val MARKERS: List<String> = listOf("cilimao.app", "/information/", "No_result_container")

    /** 响应是否确实是磁力猫 v3.0 页面；null / 空串一律判为无效。 */
    fun looksValid(html: String?): Boolean {
        val text = html.orEmpty()
        return MARKERS.any { text.contains(it) }
    }
}
