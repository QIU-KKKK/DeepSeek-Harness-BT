package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 阶段 34：BangumiMoe（萌番组）JSON 响应的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 与插件 `parseBangumiMoeJson` / 桌面 `src_bangumi_moe` 对齐：
 *  - 标题先做非空检查（`str("title")` 缺失/空白 → 跳过），再 `.trim()`；trim 后标题用于
 *    title / type / torrent URL 编码 / magnet dn 兜底（源返回的 magnet 原样保留，与插件一致）；
 *  - `_id` 原样保留（不 trim、不编码），缺失/空白 → `torrent=null`、href=null、id 回退 hash/序号；
 *  - 其余字段（size/publisher/seeders/leechers/infoHash/createdAt）保持 Android 既有语义。
 */
object BangumiMoeParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(raw: String): List<BtItem> {
        val root = json.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
        val list = root["torrents"] as? JsonArray ?: return emptyList()
        val items = ArrayList<BtItem>(list.size)
        for ((idx, el) in list.withIndex()) {
            val o = el as? JsonObject ?: continue
            // 阶段 34：非空检查后 trim（o.str 已过滤空白），title/type/torrent/magnet dn 全部用 trim 后标题。
            val title = o.str("title")?.trim() ?: continue
            val hash = HashAndFormat.normalizeInfoHash(o.str("infoHash"))
                ?: HashAndFormat.infoHashOf(o.str("magnet"))
            val magnet = o.str("magnet") ?: HashAndFormat.magnetOf(hash, title) ?: continue
            val rawId = o.str("_id")
            val idStr = rawId ?: hash ?: idx.toString()
            val teamName = (o["team"] as? JsonObject)?.str("name")
                ?: (o["uploader"] as? JsonObject)?.str("username")
                ?: ""
            items.add(
                BtItem(
                    id = "bangumi_moe:$idStr",
                    title = title,
                    source = "bangumi_moe",
                    sources = listOf("bangumi_moe"),
                    type = HashAndFormat.animeSourceType(title),
                    size = HashAndFormat.parseSize(o.str("size")),
                    createdAt = o.str("publish_time"),
                    magnet = magnet,
                    // 阶段 33：与插件同规则补 .torrent 下载地址；_id 缺失/空白 → null；magnet/href/size/id 保持原语义。
                    torrent = HashAndFormat.bangumiMoeTorrentUrl(rawId, title),
                    href = if (rawId != null) "https://bangumi.moe/torrent/$idStr" else null,
                    publisher = teamName,
                    seeders = o.peerVal("seeders"),
                    leechers = o.peerVal("leechers"),
                    infoHash = hash,
                )
            )
        }
        return items
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
