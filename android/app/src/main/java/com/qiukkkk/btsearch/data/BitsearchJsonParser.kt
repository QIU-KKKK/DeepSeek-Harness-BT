package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * 阶段 37：从 `BtRepository.searchBitsearch` 抽出的 BitSearch JSON API 解析（纯 Kotlin，JVM 可单测）。
 * 语义与阶段 19 起的实现一致，仅搬家以便 API 健康探测与 API 优先路径复用：
 *  - 非 JSON / 非对象 → `IllegalStateException("BitSearch 返回非 JSON")`；
 *  - `success=false` → `IllegalStateException("BitSearch 返回错误")`；
 *  - `results` 缺失 → 空列表；单条缺 title 或合法 infohash → 跳过；
 *  - id = `bitsearch:<id 或 hash>`、source/sources=bitsearch、type 走高置信标题回退（normalizeCategory("", title)）、
 *    createdAt 优先 createdAt 再 updatedAt、magnet 由 [HashAndFormat.magnetOf] 生成、seeders/leechers 经
 *    [HashAndFormat.parsePeerJson] 清洗；format 保持 null（与旧实现一致，不从 API 推断）。
 * 这些错误都属于「非 429 API 错误」，不会触发 HTML 回退（见 [SolidBitsearchSearch.search]）。
 */
object BitsearchJsonParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(body: String): List<BtItem> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw IllegalStateException("BitSearch 返回非 JSON")
        val success = (root["success"] as? JsonPrimitive)?.content
        if (success == "false") throw IllegalStateException("BitSearch 返回错误")
        val arr = root["results"]?.jsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { _, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = obj.str("title")?.trim() ?: return@mapIndexedNotNull null
            val hash = HashAndFormat.normalizeInfoHash(obj.str("infohash")) ?: return@mapIndexedNotNull null
            BtItem(
                id = "bitsearch:${obj.str("id") ?: hash}",
                title = title,
                source = "bitsearch",
                sources = listOf("bitsearch"),
                type = HashAndFormat.normalizeCategory("", title),
                size = obj.lng("size"),
                createdAt = obj.str("createdAt") ?: obj.str("updatedAt"),
                magnet = HashAndFormat.magnetOf(hash, title),
                seeders = HashAndFormat.parsePeerJson(obj["seeders"]),
                leechers = HashAndFormat.parsePeerJson(obj["leechers"]),
                infoHash = hash,
            )
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }
}
