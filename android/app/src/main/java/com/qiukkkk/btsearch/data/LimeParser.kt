package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem

/**
 * 阶段 35：LimeTorrents 搜索 RSS 的纯 Kotlin 解析（JVM 可测，不依赖 Android/网络）。
 *
 * 从 `BtRepository.searchLimeTorrents` 抽出，字段语义保持不变：
 *  - hash 从 enclosure url 的 40 位十六进制提取并归一为小写；按 hash 去重（保留先出现者）；
 *  - size = `<size>` 文本经 parseSize；seeds/leechers 从 description 的 `Seeds: N , Leechers M` 解析；
 *  - `torrent = enclosure url`、`href = link`（仅 http 开头）、`createdAt = pubDate`、`format = category`；
 *  - title 经阶段 35 规范化（去首尾 + 折叠连续 Unicode 空白），type 与本地生成的 magnet dn 均使用规范化标题
 *    （真实样本：`Dune  Prophecy …` [hash 711301da…] → `Dune Prophecy …`，dn 中为单空格 `%20`）。
 */
object LimeParser {

    private val HEX40_REGEX = Regex("([0-9a-fA-F]{40})")
    private val SEEDS_REGEX = Regex("(?i)Seeds:\\s*(\\d+)")
    private val LEECH_REGEX = Regex("(?i)Leechers\\s*:?\\s*(\\d+)")

    fun parse(xml: String): List<BtItem> {
        val items = ArrayList<BtItem>()
        val seen = HashSet<String>()
        HealthProbePolicy.readResultRss("limetorrents", xml) { fields ->
            val rawTitle = fields["title"] ?: return@readResultRss
            val title = HashAndFormat.normalizeTitle(rawTitle)
            if (title.isEmpty()) return@readResultRss
            val cat = fields["category"].orEmpty()
            val link = fields["link"]
            val pubDate = fields["pubdate"]
            val sizeStr = fields["size"]
            val desc = fields["description"].orEmpty()
            val encUrl = fields["enclosure"] ?: return@readResultRss
            val hash = HashAndFormat.normalizeInfoHash(HEX40_REGEX.find(encUrl)?.value) ?: return@readResultRss
            if (!seen.add(hash)) return@readResultRss
            val seeds = HashAndFormat.parsePeerText(SEEDS_REGEX.find(desc)?.groupValues?.get(1))
            val leech = HashAndFormat.parsePeerText(LEECH_REGEX.find(desc)?.groupValues?.get(1))
            items.add(
                BtItem(
                    id = "limetorrents:$hash",
                    title = title,
                    source = "limetorrents",
                    sources = listOf("limetorrents"),
                    type = HashAndFormat.normalizeCategory(cat, title),
                    size = HashAndFormat.parseSize(sizeStr),
                    createdAt = pubDate,
                    magnet = HashAndFormat.magnetOf(hash, title),
                    torrent = encUrl,
                    href = link?.takeIf { it.startsWith("http") },
                    seeders = seeds,
                    leechers = leech,
                    infoHash = hash,
                    format = cat.takeIf { it.isNotBlank() },
                )
            )
        }
        return items
    }
}
