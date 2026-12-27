package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/**
 * 阶段 26：Knaben API hit 的纯 Kotlin 解析（可 JVM 单测，不依赖网络/Android）。
 *
 * 真实 Knaben API hit：有 `cachedOrigin`（无 `origin`），同时给出旧值 `seeders`/`peers`
 * 与实时值 `liveSeeders`/`livePeers`；标题可能带 HTML 实体（如 `R&amp;H`）。
 * 语义与插件/桌面一致：
 *  - provider 来源 = 非空 `cachedOrigin`，否则回退非空 `origin`；
 *    按插件 normalizeKnabenProvider 归一化（The Pirate Bay (proxy) → tpb 等），空/清洗后为空 → knaben。
 *  - seeders = `liveSeeders ?? seeders`，leechers = `livePeers ?? peers`：
 *    live 字段存在且非 null 时只用它（0 保留；负数/溢出经 Android parsePeerJson → null，不回退旧值）；
 *    仅当 live 缺失或为 JSON null 时才回退旧字段。
 *  - title 用 [HashAndFormat.decodeHtmlEntities] 解码一次，解码后的标题用于 title、type 与 magnet 的 dn 兜底。
 */
object KnabenParser {

    private val NON_ALNUM_RE = Regex("[^a-z0-9]+")

    /** 非空 `cachedOrigin` 优先，其次非空 `origin`；都没有 → null。 */
    fun originOf(obj: JsonObject): String? = obj.str("cachedOrigin") ?: obj.str("origin")

    /**
     * 与插件 normalizeKnabenProvider 完全对齐的显示归一化：
     * pirate/tpb → tpb、1337x、nyaa、rutracker、yts、eztv；其余去除非字母数字并小写；
     * 空/缺失或清洗后为空 → knaben（provider 恒非空，与插件一致）。
     */
    fun normalizeProvider(origin: String?): String {
        val raw = origin?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (raw.isEmpty()) return "knaben"
        if (raw.contains("pirate") || raw == "tpb") return "tpb"
        if (raw.contains("1337x")) return "1337x"
        if (raw.contains("nyaa")) return "nyaa"
        if (raw.contains("rutracker")) return "rutracker"
        if (raw.contains("yts")) return "yts"
        if (raw.contains("eztv")) return "eztv"
        return NON_ALNUM_RE.replace(raw, "").ifEmpty { "knaben" }
    }

    /** 解析单个 hit；标题缺失/空白（解码后）→ null。 */
    fun parseHit(obj: JsonObject, index: Int): BtItem? {
        val rawTitle = obj.str("title") ?: return null
        val title = HashAndFormat.decodeHtmlEntities(rawTitle)
        if (title.isBlank()) return null
        val magnet = obj.str("magnetUrl") ?: obj.str("magnetLink")
        val hash = HashAndFormat.normalizeInfoHash(obj.str("hash")) ?: HashAndFormat.infoHashOf(magnet)
        val provider = normalizeProvider(originOf(obj))
        return BtItem(
            id = "knaben:${hash ?: index}",
            title = title,
            source = "knaben",
            provider = provider,
            sources = listOf("knaben"),
            providers = listOf(provider),
            type = HashAndFormat.normalizeCategory(obj.str("category").orEmpty(), title),
            size = obj.lng("bytes"),
            createdAt = obj.str("date"),
            magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
            href = obj.str("details") ?: obj.str("link"),
            seeders = liveOrFallback(obj, "liveSeeders", "seeders"),
            leechers = liveOrFallback(obj, "livePeers", "peers"),
            infoHash = hash,
        )
    }

    /**
     * `liveKey ?? fallbackKey` 的字段选择（nullish 语义），再交给 Android 的 parsePeerJson 清洗。
     * live 字段存在且不是 JSON null 时只用 live（即使其值为 0 或非法 → 0 / null），绝不回退旧值；
     * live 字段缺失或为 JSON null 时才使用 fallback 字段。
     */
    fun liveOrFallback(obj: JsonObject, liveKey: String, fallbackKey: String): Int? {
        val live = obj[liveKey]
        val selected = if (live != null && live !is JsonNull) live else obj[fallbackKey]
        return HashAndFormat.parsePeerJson(selected)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }
}
