package com.qiukkkk.btsearch.data

/**
 * 阶段 39：搜索预算 / 调度策略（纯 Kotlin，可 JVM 单测）。
 *
 * - 普通来源沿用 13s client / 17s callTimeout / 14s 外层兜底（TokyoTosho 实测约 10–12s，不能缩短）；
 * - BTDig 在无 SOCKS / Orbot（clearnet）时默认必然遇到人机验证页或读超时，必须尽快失败：
 *   client 的 connect / read / write 收紧到 5s，整次调用 callTimeout 收紧到 6s，远小于 14s 外层兜底；
 * - BTDig 配置了本机回环 SOCKS（Tor / Orbot）时仍走官方 onion，保持 13s / 17s 原行为不变；
 * - 启动顺序把 BTDig 提到最前（仍占用同一个并发信号量），避免它落在第二波才拿到许可、把
 *   「搜索中」再拖长一个波次；targets 本身与来源状态 / 失败列表 / picker 的原始顺序不变。
 */
object SearchBudgetPolicy {

    /** 与 BtRepository.SEARCH_CLIENT_TIMEOUT_SEC / buildClient 的 callTimeout=timeout+4 一致。 */
    const val DEFAULT_CLIENT_TIMEOUT_SEC = 13L
    const val DEFAULT_CALL_TIMEOUT_SEC = 17L

    /** BTDig clearnet（无 Tor / SOCKS）专用预算（秒）。 */
    const val BTDIG_CLEARNET_CONNECT_TIMEOUT_SEC = 5L
    const val BTDIG_CLEARNET_READ_TIMEOUT_SEC = 5L
    const val BTDIG_CLEARNET_WRITE_TIMEOUT_SEC = 5L
    const val BTDIG_CLEARNET_CALL_TIMEOUT_SEC = 6L

    /** BTDig 经官方 onion（本机回环 SOCKS）时的预算：与阶段 38 完全一致（13s / 17s）。 */
    const val BTDIG_ONION_CLIENT_TIMEOUT_SEC = 13L
    const val BTDIG_ONION_CALL_TIMEOUT_SEC = 17L

    /** 是否「无 SOCKS 的 BTDig（clearnet）」——只有这一路径使用收紧预算。 */
    fun isClearnetBtdig(sourceId: String, socksProxy: Boolean): Boolean =
        sourceId == "btdig" && !socksProxy

    /** 搜索 client 的 connect / read / write 超时（秒）。 */
    fun clientTimeoutSec(sourceId: String, socksProxy: Boolean): Long =
        if (isClearnetBtdig(sourceId, socksProxy)) {
            BTDIG_CLEARNET_CONNECT_TIMEOUT_SEC
        } else {
            DEFAULT_CLIENT_TIMEOUT_SEC
        }

    /** 搜索 client 的整次调用 callTimeout（秒，含 DNS / 连接 / 读写 / 重定向）。 */
    fun callTimeoutSec(sourceId: String, socksProxy: Boolean): Long =
        if (isClearnetBtdig(sourceId, socksProxy)) {
            BTDIG_CLEARNET_CALL_TIMEOUT_SEC
        } else {
            DEFAULT_CALL_TIMEOUT_SEC
        }

    /**
     * 搜索启动顺序：保留原有来源顺序，只把 BTDig 提到最前。
     * 不修改入参，也不改变 targets 派生出的 sourceStatuses / 失败列表顺序。
     */
    fun prioritizedLaunchOrder(targets: List<String>): List<String> {
        if ("btdig" !in targets) return targets
        return listOf("btdig") + targets.filter { it != "btdig" }
    }
}
