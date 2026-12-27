package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * 阶段 30：The Pirate Bay（apibay /q.php）单个 hit 的纯 Kotlin 解析（可 JVM 单测，不依赖 Android/网络）。
 *
 * 语义与阶段 29 的 BtRepository.searchTpb 一致，阶段 33 补标题首尾 trim（对齐插件 `.trim()` / 桌面 `.strip()`）：
 *  - `name` 用 [HashAndFormat.decodeHtmlEntities] 解码一次后 `.trim()`（R&amp;H → R&H，已有 & 不变、&amp;amp; 只解一层）；
 *    只去首尾空白、不折叠内部连续空格；
 *  - 解码后的 name 同时用于 title、类型 [HashAndFormat.tpbTypeFromCategory] 与磁力 fallback 的 dn；
 *  - id=="0" / 原始 name 为空 / "No results returned" 的哨兵 hit → null（哨兵判断仍用 rawName）；
 *  - seeders/leechers 仍走 [HashAndFormat.parsePeerJson]（原值清洗，0 保留）。
 */
object TpbParser {

    fun parseHits(arr: JsonArray): List<BtItem> = arr.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        parseHit(obj)
    }

    /** 解析单个 hit；哨兵/空白标题 → null。 */
    fun parseHit(obj: JsonObject): BtItem? {
        val id = obj.str("id").orEmpty()
        val rawName = obj.str("name").orEmpty()
        if (id == "0" || rawName.isBlank() || rawName.equals("No results returned", ignoreCase = true)) {
            return null
        }
        // 阶段 30：实体只解一次，解码后的标题贯穿 title / type / magnet dn。
        // 阶段 33：真实 apibay name 可能带尾随/前导空格（如 `The Last of Us S02E03 ... TrueHD7 1 `），
        // 与插件/桌面一致仅做首尾 trim，内部连续空格保持原样；rawName 哨兵判断已在上方完成。
        val name = HashAndFormat.decodeHtmlEntities(rawName).trim()
        val hash = HashAndFormat.normalizeInfoHash(obj.str("info_hash"))
        val addedSec = obj.lng("added")
        val createdAt = addedSec?.takeIf { it > 0L }?.let { Instant.ofEpochSecond(it).toString() }
        val tpbCategory = obj.str("category").orEmpty()
        return BtItem(
            id = "tpb:$id",
            title = name,
            source = "tpb",
            sources = listOf("tpb"),
            type = HashAndFormat.tpbTypeFromCategory(tpbCategory, name),
            size = obj.lng("size"),
            createdAt = createdAt,
            magnet = HashAndFormat.magnetOf(hash, name),
            href = "https://thepiratebay.org/description.php?id=$id",
            publisher = obj.str("username").orEmpty(),
            seeders = HashAndFormat.parsePeerJson(obj["seeders"]),
            leechers = HashAndFormat.parsePeerJson(obj["leechers"]),
            infoHash = hash,
            fileCount = obj.intVal("num_files"),
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }

    private fun JsonObject.intVal(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.contentOrNull?.toIntOrNull()
    }
}
