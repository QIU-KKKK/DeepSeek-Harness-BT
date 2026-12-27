package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * 阶段 35：YTS `list_movies` JSON 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 语义对齐插件/桌面：
 *  - 上传时间：优先 `torrents[].date_uploaded_unix`（> 0）→ ISO-8601 UTC；仅缺失/非法时回退 `date_uploaded`
 *    （无时区 +02:00 本地串；旧实现先取 date_uploaded 并被 parseIsoMs 当 UTC，导致固定快 2 小时）。
 *    真实 Dune Part One 2021（hash ed0da850…）：raw date_uploaded `2021-10-17 16:42:34`、
 *    unix 1634481754 → createdAt `2021-10-17T14:42:34Z`；
 *  - 品牌 publisher 固定 "YTS"（与插件/桌面目标对齐）；
 *  - genres 含 animation/anime → 动画，否则 电影（不再落其他）；
 *  - title = title_long ?: title，追加 ` [quality]` / ` [type]`，再经阶段 35 标题规范化；
 *    magnet 由 hash + 规范化标题本地生成；
 *  - 其余字段（movie id 0 跳过、id/magnet/torrent/href/size/seeders/leechers/infoHash/format）保持既有语义。
 */
object YtsParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(body: String): List<BtItem> {
        val root = json.parseToJsonElement(body).jsonObject
        val movies = root["data"]?.asObjOrNull()?.get("movies")?.jsonArray ?: return emptyList()
        val result = ArrayList<BtItem>()
        for (movieEl in movies) {
            val movie = movieEl.asObjOrNull() ?: continue
            if (movie.str("id") == "0") continue
            val movieTitle = movie.str("title_long") ?: movie.str("title") ?: continue
            val movieUrl = movie.str("url")
            val torrents = movie["torrents"]?.jsonArray ?: continue
            val ytsGenres = when (val g = movie["genres"]) {
                is JsonArray -> g.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> listOf(g.contentOrNull.orEmpty())
                else -> emptyList()
            }
            val ytsType = HashAndFormat.ytsTypeFromGenres(ytsGenres)
            for ((tIdx, tEl) in torrents.withIndex()) {
                val t = tEl.asObjOrNull() ?: continue
                val hash = HashAndFormat.normalizeInfoHash(t.str("hash"))
                val quality = t.str("quality").orEmpty()
                val typeStr = t.str("type").orEmpty()
                val rawTitle = buildString {
                    append(movieTitle)
                    if (quality.isNotBlank()) append(" [").append(quality).append(']')
                    if (typeStr.isNotBlank()) append(" [").append(typeStr).append(']')
                }
                val title = HashAndFormat.normalizeTitle(rawTitle)
                val size = t.lng("size_bytes") ?: HashAndFormat.parseSize(t.str("size"))
                // 阶段 35：unix 优先（+02:00 本地串不再被当 UTC）；仅 unix 缺失/非法时回退 date_uploaded。
                val createdAt = HashAndFormat.ytsPublishedAt(
                    t.lng("date_uploaded_unix"),
                    t.str("date_uploaded"),
                )
                result.add(
                    BtItem(
                        id = "yts:${hash ?: "${movie.str("id")}_$tIdx"}",
                        title = title,
                        source = "yts",
                        sources = listOf("yts"),
                        type = ytsType,
                        size = size,
                        createdAt = createdAt,
                        magnet = HashAndFormat.magnetOf(hash, title),
                        torrent = t.str("url"),
                        href = movieUrl,
                        seeders = t.peerVal("seeds"),
                        leechers = t.peerVal("peers"),
                        infoHash = hash,
                        publisher = "YTS",
                        format = quality.ifBlank { null },
                    )
                )
            }
        }
        return result
    }

    private fun JsonElement.asObjOrNull(): JsonObject? = this as? JsonObject

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.lng(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull()
    }
}
