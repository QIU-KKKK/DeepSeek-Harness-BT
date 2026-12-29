package com.qiukkkk.btsearch.data

/**
 * 阶段 86：一次磁力猫（CLM）搜索内的共享会话 cookie。
 *
 * 背景：磁力猫所有动态页都有「点击访问」验证门，程序化通过方式是对同一 URL POST
 * `act=challenge`，成功后服务端下发会话 cookie（`server_name_session`），**一次会话只需通过一次**。
 *
 * 阶段 85 引入多页抓取后，[BtRepository.fetchClmPageWithGate] 的 cookie 只保存在单次调用内部，
 * 额外页因此各自重走一遍「GET → POST challenge → GET」并发起并发挑战：额外 4 页 = 最多 12 次请求，
 * 慢镜像上会吃掉 6 秒额外预算，且并发挑战可能互相挤掉会话。
 *
 * 本类把会话 cookie 提到「一次搜索」粒度：第 1 页过门后吸收到的 cookie 由后续所有页复用，
 * 额外页通常只需 1 次 GET；会话失效时仍可按原逻辑重新过门并把新 cookie 合并回来。
 *
 * 线程安全：额外页是 4 路并发，所有读写均加锁；[snapshot] 返回副本，调用方修改不会影响会话。
 */
class ClmSession {

    private val cookies = LinkedHashMap<String, String>()

    /** 吸收响应头里的 `Set-Cookie`；同名以最后一次为准，忽略属性段与无 `=` 的畸形值。 */
    @Synchronized
    fun absorb(setCookies: List<String>) {
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                cookies[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
            }
        }
    }

    /** 当前会话 cookie 的副本（保持插入顺序）。 */
    @Synchronized
    fun snapshot(): Map<String, String> = LinkedHashMap(cookies)

    /** 可直接用作 `Cookie` 请求头的字符串；会话为空时返回 null。 */
    @Synchronized
    fun cookieHeader(): String? =
        if (cookies.isEmpty()) null else cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    /** 当前会话 cookie 条数（测试/诊断用）。 */
    @Synchronized
    fun size(): Int = cookies.size
}
