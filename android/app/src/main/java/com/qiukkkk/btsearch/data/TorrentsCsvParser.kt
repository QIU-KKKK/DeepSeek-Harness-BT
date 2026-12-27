package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/**
 * 阶段 35：TorrentsCSV 搜索 JSON 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 从 `BtRepository.searchTorrentsCsv` 抽出，字段语义保持不变：
 *  - 响应可为数组或 `{ "torrents": [...] }`；`id == "0"` 为哨兵跳过；
 *  - hash = infohash 归一；createdAt = created_unix > 0 → ISO-8601 UTC；size = size_bytes；peer 计数按统一清洗；
 *  - title 经阶段 35 规范化（去首尾 + 折叠连续 Unicode 空白；真实样本 `Dune (2021) [1080p] [WEBRip] ` 去尾随空格），
 *    type 与本地生成的 magnet dn 均使用规范化标题（hash ed0da850…）。
 */
object TorrentsCsvParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(body: String): List<BtItem> {
        val el = json.parseToJsonElement(body)
        val arr = when (el) {
            is JsonArray -> el
            is JsonObject -> el["torrents"]?.jsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return arr.mapIndexedNotNull { idx, item ->
            val obj = item.asObjOrNull() ?: return@mapIndexedNotNull null
            if (obj.str("id") == "0") return@mapIndexedNotNull null
            val rawTitle = obj.str("name") ?: return@mapIndexedNotNull null
            val title = HashAndFormat.normalizeTitle(rawTitle)
            val hash = HashAndFormat.normalizeInfoHash(obj.str("infohash"))
            val createdUnix = obj.lng("created_unix")
            val createdAt = createdUnix?.takeIf { it > 0L }?.let { Instant.ofEpochSecond(it).toString() }
            BtItem(
                id = "torrents_csv:${hash ?: idx}",
                title = title,
                source = "torrents_csv",
                sources = listOf("torrents_csv"),
                type = HashAndFormat.normalizeCategory("", title),
                size = obj.lng("size_bytes"),
                createdAt = createdAt,
                magnet = HashAndFormat.magnetOf(hash, title),
                seeders = obj.peerVal("seeders"),
                leechers = obj.peerVal("leechers"),
                infoHash = hash,
            )
        }
    }

    private fun JsonElement.asObjOrNull(): JsonObject? = this as? JsonObject

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }
}
