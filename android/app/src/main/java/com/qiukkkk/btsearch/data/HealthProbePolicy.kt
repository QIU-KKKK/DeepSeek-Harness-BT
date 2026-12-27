package com.qiukkkk.btsearch.data

/**
 * 阶段 21（审计次级）：健康探测纯策略，便于 JVM 单测直接锁定镜像回退语义。
 *
 * 旧实现把 CLM 镜像的 200..499 都当作「可用」并立即返回，导致 403/404/429 也显示成功并停止尝试后续镜像，
 * 但同一镜像的搜索接口并不可用。这里只把 2xx 视为健康；非 2xx 记录错误并继续下一个镜像；
 * 全部失败抛出最后一次错误（毫秒级、无网络依赖，由 [BtRepository.probeSource] 注入真实请求）。
 */
object HealthProbePolicy {

    /** 只有 2xx 响应才算健康；3xx 重定向不算（请求默认跟随重定向，最终仍是 3xx 说明不可用）、4xx/5xx 不算。 */
    fun isHealthyStatus(code: Int): Boolean = code in 200..299

    /**
     * 依次探测 CLM 镜像：对每个镜像调用 [statusOf] 取得 HTTP 状态码。
     * - 首个 2xx 立即返回 `"HTTP <code> (<mirror>)"`；
     * - 非 2xx 记录 `IllegalStateException("HTTP <code>")` 并继续下一个镜像（不因 4xx 提前结束）；
     * - [statusOf] 抛出异常（证书错误、连接失败等）同样记录并继续；
     * - 全部失败抛出最后一次错误；没有镜像时抛 `IllegalStateException("所有镜像不可达")`。
     */
    fun probeClmMirrors(mirrors: List<String>, statusOf: (String) -> Int): String {
        var lastErr: Exception? = null
        for (mirror in mirrors) {
            try {
                val code = statusOf(mirror)
                if (isHealthyStatus(code)) return "HTTP $code ($mirror)"
                lastErr = IllegalStateException("HTTP $code")
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: IllegalStateException("所有镜像不可达")
    }
}
