package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * 阶段 35：Anime Garden `/resources` JSON 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 语义对齐插件/桌面：
 *  - 发布者：`fansub.name.trim()` 非空优先，否则 `publisher.name.trim()`，否则空串
 *    （真实 Frieren 样本 id 2468338：fansub.name="喵萌奶茶屋"、publisher.name="nekomoekisaten" → 喵萌奶茶屋）；
 *  - 标题：阶段 35 统一规范化（去首尾 + 折叠连续 Unicode 空白）；
 *  - type：上游非空类型原样采用（含「其他」），仅空白/缺失才回退标题（阶段 33 语义不变，不再走 normalizeCategory）；
 *  - magnet：上游原始完整 magnet 原样保留（含 Base32 hash / dn / tracker）；缺失时才用 hex hash + 规范化标题本地生成；
 *  - 其余字段（id/provider/size/createdAt/href/infoHash/sources/providers）保持阶段 34 之前语义。
 */
object AnimeGardenParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parse(body: String): List<BtItem> {
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["resources"]?.jsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val obj = el.asObjOrNull() ?: return@mapIndexedNotNull null
            val rawTitle = obj.str("title") ?: return@mapIndexedNotNull null
            val title = HashAndFormat.normalizeTitle(rawTitle)
            val magnet = obj.str("magnet")
            val hash = HashAndFormat.infoHashOf(magnet)
            val provider = obj.str("provider").orEmpty()
            // 阶段 35：fansub.name 优先，其次 publisher.name（均 trim 后判非空）。
            val publisher = HashAndFormat.animeGardenPublisher(
                obj["fansub"]?.asObjOrNull()?.str("name"),
                obj["publisher"]?.asObjOrNull()?.str("name"),
            )
            // 阶段 33：上游 type 原样采用（含「其他」），仅空白才回退标题。
            val rawType = obj.str("type").orEmpty().trim()
            BtItem(
                id = "animes:${obj.str("id") ?: hash ?: idx}",
                title = title,
                source = "animes",
                provider = provider,
                sources = listOf("animes"),
                providers = listOfNotNull(provider.takeIf { it.isNotBlank() }),
                type = HashAndFormat.animeGardenType(rawType, title),
                size = obj.lng("size"),
                createdAt = obj.str("createdAt"),
                magnet = magnet ?: HashAndFormat.magnetOf(hash, title),
                href = obj.str("href"),
                publisher = publisher,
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
