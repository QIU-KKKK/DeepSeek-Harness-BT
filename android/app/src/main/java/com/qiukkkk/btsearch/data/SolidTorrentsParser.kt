package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 阶段 22：SolidTorrents JSON API 响应 → BtItem 的纯 Kotlin 解析器（JVM 可单测）。
 *
 * 取值路径与阶段 1–21 的 `BtRepository.searchSolidTorrents` 保持一致：
 *  - 根对象 `results` 数组；标题/规范化后的 40 位 infoHash 缺失则跳过该条；
 *  - id 优先 `id`，否则 `solidtorrents:<hash>`；magnet 由 `HashAndFormat.magnetOf(hash, title)` 生成；
 *  - size 优先 JSON 数字再回退数字字符串；createdAt 缺失回退 updatedAt；
 *  - seeders/leechers 经 `HashAndFormat.parsePeerJson` 统一清洗（溢出/负数/非法 → null）。
 *
 * 阶段 22 修复类别映射：真实 API category 为 1–10 的数字（1=General、2=Movies、3=TV、
 * 4=Anime、5=Software、6=Games、7=Music、9=Books/Documents、10=Adult/XXX；8 未确认），
 * 旧实现误把 1→Video、2→Audio… 必须改为 [HashAndFormat.solidFormatFromCategory] /
 * [HashAndFormat.solidTypeFromCategory]。经典 Dune（category=2）不再被标成音乐。
 *
 * 阶段 23：5（Software/Apps，含 Ubuntu/Windows ISO、APK 等）内容类型固定「其他」，
 * 不再走标题启发式（PC Game 等标题不会被误分到游戏/电影）；format 仍为 Application。
 * 1（General）保持标题回退，Ubuntu ISO 归「其他」，带年份 + 画质/片源规格的 `.iso` 电影仍判电影。
 */
object SolidTorrentsParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(raw: String): List<BtItem> {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: error("SolidTorrents 返回非 JSON")
        HealthProbePolicy.checkEnvelope(root, false, "SolidTorrents 返回错误")
        val results = root["results"] as? JsonArray ?: error("SolidTorrents 返回错误")
        val items = ArrayList<BtItem>(results.size)
        for ((idx, el) in results.withIndex()) {
            val o = el as? JsonObject ?: continue
            val title = HealthProbePolicy.rowTitle(o, "title") ?: continue
            val hash = HashAndFormat.normalizeInfoHash(o.str("infohash")) ?: continue
            val category = categoryOf(o["category"], title)
            val created = o.str("createdAt") ?: o.str("updatedAt")
            items.add(
                BtItem(
                    id = "solidtorrents:${o.str("id") ?: hash.ifBlank { idx.toString() }}",
                    title = title,
                    source = "solidtorrents",
                    sources = listOf("solidtorrents"),
                    type = category.type,
                    size = o.lng("size"),
                    createdAt = created,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    infoHash = hash,
                    seeders = HashAndFormat.parsePeerJson(o["seeders"]),
                    leechers = HashAndFormat.parsePeerJson(o["leechers"]),
                    format = category.format,
                )
            )
        }
        check(results.isEmpty() || items.isNotEmpty()) { "SolidTorrents 返回错误" }
        return items
    }

    private data class CategoryDecision(val format: String?, val type: String)

    /**
     * 阶段 22 统一类别决策：
     *  - 数字（JSON 数字或数字字符串，int 范围内的整数）→ solidFormatFromCategory + solidTypeFromCategory；
     *  - 仅非数字字符串（如 "Movies"）→ format 保留原字符串，type 走 normalizeCategory(raw, title)；
     *  - 缺失 / JSON null / 其它非字符串 / 无法识别的数字 → format null，type 标题回退。
     */
    private fun categoryOf(el: JsonElement?, title: String): CategoryDecision {
        val p = el as? JsonPrimitive
        if (p == null || p is JsonNull) return CategoryDecision(null, HashAndFormat.guessTypeFromTitle(title))
        val n = p.intOrNull ?: if (p.isString) p.contentOrNull?.trim()?.toIntOrNull() else null
        if (n != null) {
            return CategoryDecision(
                HashAndFormat.solidFormatFromCategory(n),
                HashAndFormat.solidTypeFromCategory(n, title),
            )
        }
        val raw = if (p.isString) p.contentOrNull?.trim().orEmpty() else ""
        if (raw.isNotEmpty()) {
            return CategoryDecision(raw, HashAndFormat.normalizeCategory(raw, title))
        }
        return CategoryDecision(null, HashAndFormat.guessTypeFromTitle(title))
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }
}
