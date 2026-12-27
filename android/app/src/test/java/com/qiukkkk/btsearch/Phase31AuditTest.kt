package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.Bt4gParser
import com.qiukkkk.btsearch.data.HashAndFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 31 Android 收尾修复回归（纯 Kotlin / JVM 可测）：
 * 1. `HashAndFormat.parseSize` 小数逗号：`15,74 GB`=15.74×1024^3（旧实现删逗号会变 1574 GB）；`1,234.5 GB` / `1,234 GB`
 *    带小数点或逗号后非 1–2 位按千分位；纯数字无单位按 B 的既有 Android 语义保留（`15,74`→16 B、`1,234`→1234 B）。
 * 2. BT4G description 解析对齐插件 `parseBt4gRss` / 桌面 `src_bt4g`：带单位 size part（不用无单位 parseSize 识别）、
 *    第一个非 title/size/hash 的 part 作为 format（保留 Anime / Archive file / Other 等原词），type 用标题 guessType。
 * 3. 分类三端剩余差异：`erai[-_ ]?raws`（允许下划线）、序数季 `2nd Season`/`3rd Season`、中文字符集超集
 *    （0-9 + 全角 + 一…十百千万萬千零〇两兩）。
 *
 * 真实 RS fixtures 取自 `bt-local-build-phase29/live-audit/raw/bt4g__Dune_2024.xml` 与 `bt4g__Frieren.xml`
 * （完整 `<item>` 原样内嵌，含真实 magnet / guid / pubDate / description）。
 */
class Phase31AuditTest {

    // ------------------------------------------------------------------
    // 阶段 29 真实 BT4G RSS items（原样内嵌）
    // ------------------------------------------------------------------
    // bt4g__Dune_2024.xml 第 10 个 item：format=Movie、15.65GB、description hash 532f59ef…（与 Dune.Prophecy 同一 hash）。
    private val duneProphecyItem = """<item><title>Dune - Prophecy (2024) Season 1 S01 (2160p DV HDR BluRay x265 HEVC 10bit DDP 5.1 Vyndros)</title><link>magnet:?xt=urn:btih:532f59ef2a2af6b43255f519c3e4d92988f7847a&amp;dn=Dune+-+Prophecy+%282024%29+Season+1+S01+%282160p+DV+HDR+BluRay+x265+HEVC+10bit+DDP+5.1+Vyndros%29&amp;tr=http%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Fopen.stealth.si%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451%2Fannounce&amp;tr=udp%3A%2F%2Fopen.demonii.com%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Fopen.tracker.cl%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.qu.ax%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.theoks.net%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker-udp.gbitt.info%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.startwork.cv%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.bittor.pw%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.corpscorp.online%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker2.dler.org%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.dler.org%3A6969%2Fannounce&amp;tr=http%3A%2F%2Ftracker.dler.com%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Fexplodie.org%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.t-rb.org%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.ixuexi.click%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.edkj.club%3A6969%2Fannounce&amp;tr=https%3A%2F%2Ftracker.aburaya.live%3A443%2Fannounce&amp;tr=https%3A%2F%2Ftrack3r.site%3A443%2Fannounce&amp;tr=https%3A%2F%2Ftracker.bt4g.com%3A443%2Fannounce</link><guid isPermaLink="true">https://bt4gprx.com/magnet/9L6m2xQNxC1GrnHz5ex0wwbKbViGOz2DA</guid><pubDate>Mon,14 Dec 2026 13:39:10 -0000</pubDate><description><![CDATA[Dune - Prophecy (2024) Season 1 S01 (2160p DV HDR BluRay x265 HEVC 10bit DDP 5.1 Vyndros)<br>15.65GB<br>Movie<br>532f59ef2a2af6b43255f519c3e4d92988f7847a]]></description></item>"""

    // bt4g__Frieren.xml 第 1 个 item：format=Other（旧 Android 关键词白名单取不到 → format=null）。
    private val frierenRiboshikaItem = """<item><title>[Riboshika] Fern (Frieren: Beyond Journey&#39;s End) [Chinese]</title><link>magnet:?xt=urn:btih:21926ce5c0f457211e6d4d820a69264356733e74&amp;dn=%5BRiboshika%5D+Fern+%28Frieren%3A+Beyond+Journey%27s+End%29+%5BChinese%5D&amp;tr=http%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Fopen.stealth.si%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451%2Fannounce&amp;tr=udp%3A%2F%2Fopen.demonii.com%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Fopen.tracker.cl%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.qu.ax%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.theoks.net%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker-udp.gbitt.info%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.startwork.cv%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.bittor.pw%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.corpscorp.online%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker2.dler.org%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.dler.org%3A6969%2Fannounce&amp;tr=http%3A%2F%2Ftracker.dler.com%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Fexplodie.org%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.t-rb.org%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.ixuexi.click%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.edkj.club%3A6969%2Fannounce&amp;tr=https%3A%2F%2Ftracker.aburaya.live%3A443%2Fannounce&amp;tr=https%3A%2F%2Ftrack3r.site%3A443%2Fannounce&amp;tr=https%3A%2F%2Ftracker.bt4g.com%3A443%2Fannounce</link><guid isPermaLink="true">https://bt4gprx.com/magnet/PN0C2Ns9i2jkaHlNGpWtVdPAbHUDpZ5m</guid><pubDate>Sun,27 Dec 2026 05:47:39 -0000</pubDate><description><![CDATA[[Riboshika] Fern (Frieren: Beyond Journey's End) [Chinese]<br>10.50MB<br>Other<br>21926ce5c0f457211e6d4d820a69264356733e74]]></description></item>"""

    // bt4g__Frieren.xml 第 2 个 item：format=Archive file、294.21MB。
    private val frierenXerganeaItem = """<item><title>[Xerganea] Fern ︱ Frieren∶ Beyond Journey’s End (Patreon) [AI Generated].zip</title><link>magnet:?xt=urn:btih:fea596c91f852faeb4b332b47797645db793d47c&amp;dn=%5BXerganea%5D+Fern+%EF%B8%B1+Frieren%E2%88%B6+Beyond+Journey%E2%80%99s+End+%28Patreon%29+%5BAI+Generated%5D.zip&amp;tr=http%3A%2F%2Ftracker.opentrackr.org%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Fopen.stealth.si%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.torrent.eu.org%3A451%2Fannounce&amp;tr=udp%3A%2F%2Fopen.demonii.com%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Fopen.tracker.cl%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.qu.ax%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.theoks.net%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker-udp.gbitt.info%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.startwork.cv%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.bittor.pw%3A1337%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.corpscorp.online%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker2.dler.org%3A80%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.dler.org%3A6969%2Fannounce&amp;tr=http%3A%2F%2Ftracker.dler.com%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Fexplodie.org%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.t-rb.org%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.ixuexi.click%3A6969%2Fannounce&amp;tr=udp%3A%2F%2Ftracker.edkj.club%3A6969%2Fannounce&amp;tr=https%3A%2F%2Ftracker.aburaya.live%3A443%2Fannounce&amp;tr=https%3A%2F%2Ftrack3r.site%3A443%2Fannounce&amp;tr=https%3A%2F%2Ftracker.bt4g.com%3A443%2Fannounce</link><guid isPermaLink="true">https://bt4gprx.com/magnet/7YRdszmqD6UAQKf5W8uDzQUVPQ8GSbQtB</guid><pubDate>Sat,26 Dec 2026 17:05:08 -0000</pubDate><description><![CDATA[[Xerganea] Fern ︱ Frieren∶ Beyond Journey’s End (Patreon) [AI Generated].zip<br>294.21MB<br>Archive file<br>fea596c91f852faeb4b332b47797645db793d47c]]></description></item>"""

    private val hashA = "a".repeat(40)
    private val hashB = "b".repeat(40)
    private val hashC = "c".repeat(40)
    private val hashD = "d".repeat(40)
    private val hashE = "e".repeat(40)
    private val hashF = "f".repeat(40)

    // ------------------------------------------------------------------
    // 1. parseSize 小数逗号 / 千分位矩阵
    // ------------------------------------------------------------------
    @Test
    fun parseSize_decimalCommaMatrix_matchesPluginRule() {
        // 真实边界：15,74 GB 必须是 15.74×1024^3，不能当 1574 GB。
        assertEquals(16900696310L, HashAndFormat.parseSize("15,74 GB"))
        assertEquals(HashAndFormat.parseSize("15.74 GB"), HashAndFormat.parseSize("15,74 GB"))
        assertNotEquals(HashAndFormat.parseSize("1574 GB"), HashAndFormat.parseSize("15,74 GB"))
        assertTrue(HashAndFormat.parseSize("15,74 GB")!! < HashAndFormat.parseSize("16 GB")!!)
        // 空格变体：NBSP / 窄空格 / 无空格 / GiB。
        assertEquals(16900696310L, HashAndFormat.parseSize("15,74\u00A0GB"))
        assertEquals(16900696310L, HashAndFormat.parseSize("15,74\u202FGB"))
        assertEquals(16900696310L, HashAndFormat.parseSize("15,74GB"))
        assertEquals(16900696310L, HashAndFormat.parseSize("15,74 GiB"))
        assertEquals(16900696310L, HashAndFormat.parseSize("  15,74\u00A0 GB  "))
        // 带小数点 → 逗号按千分位：
        assertEquals(1325534281728L, HashAndFormat.parseSize("1,234.5 GB"))
        assertEquals(HashAndFormat.parseSize("1234.5 GB"), HashAndFormat.parseSize("1,234.5 GB"))
        // 无小数点且逗号后 3 位 → 逗号按千分位：
        assertEquals(1324997410816L, HashAndFormat.parseSize("1,234 GB"))
        assertEquals(HashAndFormat.parseSize("1234 GB"), HashAndFormat.parseSize("1,234 GB"))
        // 0,50 → 0.50（前导零）：
        assertEquals(536870912L, HashAndFormat.parseSize("0,50 GB"))
        assertEquals(HashAndFormat.parseSize("0.50 GB"), HashAndFormat.parseSize("0,50 GB"))
        // 逗号后 1 位 → 小数逗号：
        assertEquals(HashAndFormat.parseSize("15.70 GB"), HashAndFormat.parseSize("15,7 GB"))
        assertEquals(HashAndFormat.parseSize("1.5 GB"), HashAndFormat.parseSize("1,5 GB"))
        // 无单位：Android 既有语义按 B；仍走同一逗号规则并四舍五入为 Long。
        assertEquals(16L, HashAndFormat.parseSize("15,74"))
        assertEquals(HashAndFormat.parseSize("15.74"), HashAndFormat.parseSize("15,74"))
        assertEquals(1234L, HashAndFormat.parseSize("1,234"))
        assertEquals(1234L, HashAndFormat.parseSize("1234"))
        assertEquals(HashAndFormat.parseSize("1234"), HashAndFormat.parseSize("1,234"))
        assertEquals(1L, HashAndFormat.parseSize("0,50"))
        assertEquals(1L, HashAndFormat.parseSize("0.50"))
        // 与插件/桌面一致的 P/PiB 单位（1024^5）：
        assertEquals(1125899906842624L, HashAndFormat.parseSize("1 PB"))
        assertEquals(1125899906842624L, HashAndFormat.parseSize("1 PiB"))
        assertEquals(1688849860263936L, HashAndFormat.parseSize("1,5 PB"))
    }

    @Test
    fun parseSize_keepsLegacyForms_rejectsInvalidAndOverflow() {
        // 既有样例回归（阶段 20 / 21 / 30）。
        assertEquals(1610612736L, HashAndFormat.parseSize("1.5 GB"))
        assertEquals(HashAndFormat.parseSize("1024.5 MB"), HashAndFormat.parseSize("1,024.5 MB"))
        assertEquals(HashAndFormat.parseSize("1.5 TB"), HashAndFormat.parseSize("1.5\u00A0TB"))
        assertEquals(1024L * 1024L * 1024L, HashAndFormat.parseSize("1 GiB"))
        assertEquals(1024L, HashAndFormat.parseSize("1\u00A0KiB"))
        assertEquals(5057323991L, HashAndFormat.parseSize("4.71\u202FGB"))
        assertEquals(75376676045L, HashAndFormat.parseSize("70.2 GiB"))
        // 非负 / 有限 / 格式非法 / 溢出 → null。
        assertNull(HashAndFormat.parseSize(null))
        assertNull(HashAndFormat.parseSize(""))
        assertNull(HashAndFormat.parseSize("   "))
        assertNull(HashAndFormat.parseSize("abc"))
        assertNull(HashAndFormat.parseSize("15.74 XB"))
        assertNull(HashAndFormat.parseSize("-1 GB"))
        assertNull(HashAndFormat.parseSize("1.2.3 GB"))
        assertNull(HashAndFormat.parseSize("1,2.3.4 GB"))
        assertNull(HashAndFormat.parseSize("1,"))
        assertNull(HashAndFormat.parseSize("GB"))
        assertNull(HashAndFormat.parseSize("1e3 GB"))
        assertNull(HashAndFormat.parseSize("999999999999999999 TB"))
    }

    // ------------------------------------------------------------------
    // 2. BT4G 真实样本 + 合成边界
    // ------------------------------------------------------------------
    @Test
    fun bt4gRealAuditSamples_formatSizeTypeFromPhase29Rss() {
        val items = Bt4gParser.parse(rss(duneProphecyItem, frierenRiboshikaItem, frierenXerganeaItem))
        assertEquals(3, items.size)

        // Dune - Prophecy：真实 format=Movie、15.65GB；标题 Season 1/S01 → 剧集（旧逻辑按 format 会判电影）。
        val dune = items[0]
        val duneTitle =
            "Dune - Prophecy (2024) Season 1 S01 (2160p DV HDR BluRay x265 HEVC 10bit DDP 5.1 Vyndros)"
        assertEquals(duneTitle, dune.title)
        assertEquals("Movie", dune.format)
        assertEquals(16804059546L, dune.size)
        assertEquals(HashAndFormat.parseSize("15.65 GB"), dune.size)
        assertEquals("剧集", dune.type)
        assertEquals("电影", HashAndFormat.normalizeCategory("Movie", duneTitle))
        assertEquals("532f59ef2a2af6b43255f519c3e4d92988f7847a", dune.infoHash)
        assertEquals("bt4g:532f59ef2a2af6b43255f519c3e4d92988f7847a", dune.id)
        assertEquals("https://bt4gprx.com/magnet/9L6m2xQNxC1GrnHz5ex0wwbKbViGOz2DA", dune.href)
        assertEquals("Mon,14 Dec 2026 13:39:10 -0000", dune.createdAt)
        assertTrue(
            dune.magnet!!.startsWith("magnet:?xt=urn:btih:532f59ef2a2af6b43255f519c3e4d92988f7847a&dn="),
        )
        assertEquals("bt4g", dune.source)
        assertEquals(listOf("bt4g"), dune.sources)

        // Frieren 第 1 条：真实 format=Other（旧白名单取不到 → null）；type 按标题为其他。
        val ribo = items[1]
        assertEquals("[Riboshika] Fern (Frieren: Beyond Journey's End) [Chinese]", ribo.title)
        assertEquals("Other", ribo.format)
        assertEquals(11010048L, ribo.size)
        assertEquals(HashAndFormat.parseSize("10.50MB"), ribo.size)
        assertEquals("其他", ribo.type)
        assertEquals("21926ce5c0f457211e6d4d820a69264356733e74", ribo.infoHash)
        assertEquals("bt4g:21926ce5c0f457211e6d4d820a69264356733e74", ribo.id)
        assertEquals("https://bt4gprx.com/magnet/PN0C2Ns9i2jkaHlNGpWtVdPAbHUDpZ5m", ribo.href)
        assertEquals("Sun,27 Dec 2026 05:47:39 -0000", ribo.createdAt)

        // Frieren 第 2 条：真实 format=Archive file、294.21MB，type 按标题为其他（不被 Archive 硬映射）。
        val xerg = items[2]
        assertEquals(
            "[Xerganea] Fern ︱ Frieren∶ Beyond Journey’s End (Patreon) [AI Generated].zip",
            xerg.title,
        )
        assertEquals("Archive file", xerg.format)
        assertEquals(308501545L, xerg.size)
        assertEquals(HashAndFormat.parseSize("294.21 MB"), xerg.size)
        assertEquals("其他", xerg.type)
        assertEquals("fea596c91f852faeb4b332b47797645db793d47c", xerg.infoHash)
        assertEquals("bt4g:fea596c91f852faeb4b332b47797645db793d47c", xerg.id)
        assertEquals("https://bt4gprx.com/magnet/7YRdszmqD6UAQKf5W8uDzQUVPQ8GSbQtB", xerg.href)
        assertEquals("Sat,26 Dec 2026 17:05:08 -0000", xerg.createdAt)
        assertTrue(xerg.magnet!!.startsWith("magnet:?xt=urn:btih:fea596c91f852faeb4b332b47797645db793d47c&dn="))
        assertEquals(listOf("bt4g"), xerg.sources)
    }

    @Test
    fun bt4gSynthetic_decimalCommaFormatOrderAndNoSizeForBareNumbers() {
        // A：title 不在 description → 第一个剩余 part "Anime" 即 format；15,74 GB 按小数逗号；type 用标题序数季 → 剧集。
        val titleA = "Some Show 2nd Season 1080p"
        val itemA = itemXml(titleA, "Anime<br>15,74 GB<br>$hashA", link = "magnet:?xt=urn:btih:$hashA")
        // B：标题与 description 的 part 都是纯数字 2024 → 不当作 size；type 只按标题（无规格）→ 其他，不因 format=Movie 变电影。
        val itemB = itemXml("2024", "2024<br>Movie<br>$hashB", link = "magnet:?xt=urn:btih:$hashB")
        // C：format=Other 原样保留；Erai_raws 下划线命中动画；10,50 MB 小数逗号。
        val titleC = "[Erai_raws] Show 1080p"
        val itemC = itemXml(
            titleC,
            "$titleC<br>10,50 MB<br>Other<br>$hashC",
            link = "magnet:?xt=urn:btih:$hashC",
        )
        // D：真实形态的纯数字年份 part 不当作 size；按与插件/桌面一致的「第一个剩余 part」规则，2024 成为 format。
        val titleD = "Dune - Prophecy (2024) Season 1 S01 1080p"
        val itemD = itemXml(
            titleD,
            "$titleD<br>2024<br>Movie<br>$hashD",
            link = "magnet:?xt=urn:btih:$hashD",
        )
        // C 重复一次 → 按 hash 去重。
        val items = Bt4gParser.parse(rss(itemA, itemB, itemC, itemC, itemD))
        assertEquals(4, items.size)
        assertEquals(
            listOf("bt4g:$hashA", "bt4g:$hashB", "bt4g:$hashC", "bt4g:$hashD"),
            items.map { it.id },
        )

        val a = items[0]
        assertEquals("Anime", a.format)
        assertEquals(16900696310L, a.size)
        assertEquals("剧集", a.type)
        assertNull(a.href)
        assertEquals("magnet:?xt=urn:btih:$hashA", a.magnet)

        val b = items[1]
        assertEquals("Movie", b.format)
        assertNull(b.size)
        assertEquals("其他", b.type)

        val c = items[2]
        assertEquals("Other", c.format)
        assertEquals(11010048L, c.size)
        assertEquals("动画", c.type)

        val d = items[3]
        assertEquals("2024", d.format)
        assertNull(d.size)
        assertEquals("剧集", d.type)
    }

    @Test
    fun bt4gParser_preservesLegacyMagnetIdHrefDedupeSemantics() {
        // A：description 有 hash、无 link magnet → 用 magnetOf(hash, title)；http guid 保留。
        val titleA = "Legacy A 1080p"
        val itemA = itemXml(
            titleA,
            "$titleA<br>5.50 GB<br>Movie<br>$hashD",
            guid = "https://bt4gprx.com/magnet/legacy-a",
        )
        // B：link magnet 提供 hash；非 http guid → href=null。
        val itemB = itemXml(
            "Legacy B",
            "Legacy B<br>Other",
            link = "magnet:?xt=urn:btih:$hashE",
            guid = "ftp://not-http.example/x",
        )
        // C：link 是 magnet 但无 btih → hash=null，magnet 原样保留，id 回退 "bt4g:<item 序号>"（此处 idx=2）。
        val itemC = itemXml("No Hash Item", "No Hash Item<br>Other", link = "magnet:?dn=noinfo")
        val items = Bt4gParser.parse(
            rss(
                itemA,
                itemB,
                itemC,
                itemA, // 重复 hash → 跳过
                itemXml("", "no title", link = "magnet:?xt=urn:btih:$hashF"), // 空标题 → 跳过
                itemXml("No Magnet", "No Magnet<br>Other"), // 无 magnet / hash → 跳过
            ),
        )
        assertEquals(3, items.size)

        val a = items[0]
        assertEquals(HashAndFormat.magnetOf(hashD, titleA), a.magnet)
        assertEquals(hashD, a.infoHash)
        assertEquals("bt4g:$hashD", a.id)
        assertEquals("https://bt4gprx.com/magnet/legacy-a", a.href)
        assertEquals("Movie", a.format)
        assertEquals(HashAndFormat.parseSize("5.50 GB"), a.size)
        assertEquals("电影", a.type)
        assertEquals("bt4g", a.source)
        assertEquals(listOf("bt4g"), a.sources)
        assertEquals("Mon,14 Dec 2026 13:39:10 -0000", a.createdAt)

        val b = items[1]
        assertEquals("magnet:?xt=urn:btih:$hashE", b.magnet)
        assertEquals(hashE, b.infoHash)
        assertEquals("bt4g:$hashE", b.id)
        assertNull(b.href)
        assertEquals("Other", b.format)
        assertNull(b.size)
        assertEquals("其他", b.type)

        val c = items[2]
        assertNull(c.infoHash)
        assertEquals("magnet:?dn=noinfo", c.magnet)
        assertEquals("bt4g:2", c.id)
        assertNull(c.href)
        assertEquals("Other", c.format)
        assertNull(c.size)
        assertEquals("其他", c.type)
    }

    @Test
    fun bt4gFormatComparison_usesWhitespaceCollapsedTitleLikePluginAndDesktop() {
        // 真实样本形态（bt4g__Dune_2024.xml index 6）：XML title 含连续多空格，description 的 title part 为单空格。
        // 旧 Android 直接拿 title 比较会判不等 → 把 title 当 format；插件/桌面输出 format="Movie"。
        // 阶段 32 起 title 字段本身也折叠为单空格（与插件/桌面一致），不再保留原始多空格。
        val spacedTitle = "www.UIndex.org    -    Dune Part Two 2024 720p MA WEB-DL DDP5 1 Atmos H 264-Kitsune"
        val collapsedTitle = "www.UIndex.org - Dune Part Two 2024 720p MA WEB-DL DDP5 1 Atmos H 264-Kitsune"
        val item = itemXml(
            spacedTitle,
            "$collapsedTitle<br>5.50 GB<br>Movie<br>$hashE",
            link = "magnet:?xt=urn:btih:$hashE",
        )
        val items = Bt4gParser.parse(rss(item))
        assertEquals(1, items.size)
        // 阶段 32：title 折叠为单空格；format 与插件/桌面一致取 Movie。
        assertEquals(collapsedTitle, items[0].title)
        assertEquals("Movie", items[0].format)
        assertEquals(HashAndFormat.parseSize("5.50 GB"), items[0].size)
        assertEquals("电影", items[0].type)

        // 另一真实形态（bt4g__Frieren.xml index 11）：title 与 description 都含多空格但折叠后相同。
        val zipTitle = "[Squeeshy] Fern x Stark (Sousou no Frieren) - 170 pics   Request   (Patreon) [AI Generated].zip"
        val zipTitleCollapsed = "[Squeeshy] Fern x Stark (Sousou no Frieren) - 170 pics Request (Patreon) [AI Generated].zip"
        val item2 = itemXml(
            zipTitle,
            "$zipTitle<br>378.04 MB<br>Archive file<br>$hashF",
            link = "magnet:?xt=urn:btih:$hashF",
        )
        val items2 = Bt4gParser.parse(rss(item2))
        assertEquals(1, items2.size)
        assertEquals(zipTitleCollapsed, items2[0].title)
        assertEquals("Archive file", items2[0].format)
        assertEquals(HashAndFormat.parseSize("378.04 MB"), items2[0].size)
        assertEquals("其他", items2[0].type)
    }

    // ------------------------------------------------------------------
    // 3. 三端分类剩余差异（序数季 / 字符集 / Erai_raws）
    // ------------------------------------------------------------------
    @Test
    fun seriesRegex_ordinalSeason_andChineseSuperset() {
        val seriesTitles = listOf(
            "Some Show 2nd Season 1080p",
            "Some Show 3rd Season 1080p",
            "Some Show 1st Season 720p",
            "Some Show 4th Season WEB-DL",
            "Some Show 21st Season 1080p",
            "Some Show 2ND SEASON 1080p",
            "某剧 第１２集 1080p",
            "某剧 第两千零一集 1080p",
            "某剧 第兩季 1080p",
            "某剧 第萬集 1080p",
            "某剧 第３季 1080p",
            "某剧 第〇集 1080p",
            "某剧 第百集 1080p",
        )
        for (title in seriesTitles) {
            assertEquals("应判为剧集: $title", "剧集", HashAndFormat.guessTypeFromTitle(title))
        }

        // 序数季要求 1–2 位数字 + 空白 + season + ASCII 边界；第N卷不在剧集分支（字符集里没有「卷」）。
        val notSeriesTitles = listOf(
            "Some Show 2nd Seasons 1080p",
            "Some Show 2ndSeason 1080p",
            "Some Show 2season 1080p",
            "Some Show season2nd 1080p",
            "某剧 第１２卷 1080p",
        )
        for (title in notSeriesTitles) {
            assertNotEquals("不应判为剧集: $title", "剧集", HashAndFormat.guessTypeFromTitle(title))
            assertEquals("应回退电影: $title", "电影", HashAndFormat.guessTypeFromTitle(title))
        }

        // 阶段 30 行为保持。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S01E20v2 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S01.E20 1080p"))
        assertNotEquals("剧集", HashAndFormat.guessTypeFromTitle("Some Show S01E20x 1080p"))
    }

    @Test
    fun animeGroup_eraiUnderscore_andBoundaries() {
        // 新增下划线变体，连同既有连字符/空格变体都命中动画强特征。
        val animeTitles = listOf(
            "[Erai_raws] Some Show 1080p",
            "[Erai-raws] Some Show 1080p",
            "[Erai raws] Some Show 1080p",
            "[Erai_raws] Some Show S01E01 1080p",
            "[ERAI_RAWS] Some Show 1080p",
        )
        for (title in animeTitles) {
            assertEquals("应判为动画: $title", "动画", HashAndFormat.guessTypeFromTitle(title))
        }
        // RAW 仍优先于动画（独立的 raw 才算 RAW，发布组名本身不算）。
        assertEquals("RAW", HashAndFormat.guessTypeFromTitle("[Erai_raws] Show RAW 1080p"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("[Erai_raws] Show 1080p"))
        // 类别路径（merge/category 的强动画判定）同步命中下划线变体。
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", "[Erai_raws] Some Show S01E01 1080p"))
        assertEquals("动画", HashAndFormat.normalizeCategory("Movies / HD", "[Erai_raws] Some Movie 1080p"))
        // 边界负例：后随字母数字 / 前缀嵌入 / 多个分隔符 → 不命中动画（有 1080p → 电影）。
        val notAnimeTitles = listOf(
            "[Erai_rawsX] Some Show 1080p",
            "[XErai_raws] Some Show 1080p",
            "[Erai__raws] Some Show 1080p",
            "[Erai-_raws] Some Show 1080p",
        )
        for (title in notAnimeTitles) {
            assertEquals("不应判为动画: $title", "电影", HashAndFormat.guessTypeFromTitle(title))
        }
    }

    @Test
    fun jdramaRegex_doramaAndAsciiBoundaries() {
        // 阶段 31 三端并集：j-drama / jdrama / dorama + 既有中文 日剧/真人。
        val jdramaTitles = listOf(
            "Dorama 1080p",
            "Some Dorama 1080p",
            "[Dorama] Some Show 1080p",
            "Some _j-drama_ 1080p",
            "Some JDrama 1080p",
            "某日剧 Drama 1080p",
            "某日劇 真人版 1080p",
        )
        for (title in jdramaTitles) {
            assertEquals("应判为日剧: $title", "日剧", HashAndFormat.guessTypeFromTitle(title))
        }
        // 普通英文 Drama 仍不判日剧（无规格 → 其他，有 1080p → 电影）；dorama 嵌入词不命中。
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Drama"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Drama 1080p"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some DoramaX 1080p"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some XDorama 1080p"))
        // 泛化类别（Other/空）回退标题时同样命中 dorama；明确 "TV" 类别仍按来源映射为剧集（既有优先级不变）。
        assertEquals("日剧", HashAndFormat.normalizeCategory("Other", "Some Dorama 1080p"))
        assertEquals("剧集", HashAndFormat.normalizeCategory("TV", "Some Dorama S01E01 1080p"))
    }

    @Test
    fun videoSpec_hdrToken_andMusicFormatAsciiBoundaries() {
        // 阶段 31 最终对齐：真实样本 Dune- Part Two (2024) 4320p HDR ... ——仅 hdr 无 1080p/2160p，Android 与桌面同为电影；
        // 插件 VIDEO_SPEC_RE 更新加 hdr 后同样为电影。旧 Android 会落「其他」。
        val duneHdrTitle = "Dune- Part Two (2024) 4320p HDR Ai Upscale -Mesc"
        assertEquals("电影", HashAndFormat.guessTypeFromTitle(duneHdrTitle))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Release 2024 HDR"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Release _HDR_ 2024"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Release HDR 2024"))
        // 只认精确 hdr：HDR10 / HDR10+ / HDRX 不命中 hdr token（无其他规格 → 其他）；HDRip 由既有 hdrip 命中。
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Release 2024 HDR10"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Release 2024 HDR10+"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Release 2024 HDRX"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Release 2024 XHDR"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Release.2024.HDRip"))
        // 既有 HDR/2160p 相关行为保持：HDR10 等仍靠 2160p/1080p 等既有规格判电影。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Movie.2024.2160p.HDR10.x265"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Dune Part Two (2024) [2160p] [WEBRip]"))
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some.Show.2024.1080p.WEB-DL.DDP5.1.HDR10Plus"))
        // 音乐边界核对：Android RE_TYPE_MUSIC_FORMAT / RE_TYPE_MUSIC_EXPLICIT 已是 ASCII 边界（`_` 不阻断，嵌入字母不命中）。
        // 桌面同样为 ASCII；插件当前音乐正则仍用 \b（`_FLAC_`/`_OST_` 不命中），已同步给插件代理改为 ASCII。
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Release _FLAC_ 2024"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Release (FLAC) 2024"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Release _OST_ 2024"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Release FLACX 2024"))
        assertEquals("其他", HashAndFormat.guessTypeFromTitle("Some Release XFLAC 2024"))
        // hdr 成为视频规格后，音频格式证据不再单独判音乐（与桌面/更新后的插件一致）：HDR + FLAC → 电影。
        assertEquals("电影", HashAndFormat.guessTypeFromTitle("Some Release HDR FLAC 2024"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("Some Release FLAC 2024"))
    }

    // ------------------------------------------------------------------
    // 4. 源码契约（防止回退到旧 BT4G 白名单 / 旧 parseSize / 旧正则）
    // ------------------------------------------------------------------
    @Test
    fun sourceContract_bt4gDelegation_parseSizeComma_andClassificationSuperset() {
        val repo = mainSource("BtRepository.kt")
        val parser = stripKotlinComments(mainSource("Bt4gParser.kt"))
        val hash = mainSource("HashAndFormat.kt")

        // BtRepository.searchBt4g：保留 HTTP + HTML 非 RSS 异常，仅解析委托 Bt4gParser。
        val searchFn = Regex("(?s)private fun searchBt4g\\(.*?\\n    \\}").find(repo)?.value
            ?: error("未找到 BtRepository.searchBt4g")
        assertTrue(searchFn.contains("https://bt4gprx.com/search?q="))
        assertTrue(searchFn.contains("page=rss"))
        assertTrue(searchFn.contains("execGet(client, url)"))
        assertTrue(searchFn.contains("BT4G 返回非 RSS 页面"))
        assertTrue(searchFn.contains("Bt4gParser.parse(xml)"))
        assertFalse("searchBt4g 不应再内联解析", searchFn.contains("RSS_ITEM_RE"))
        assertFalse("searchBt4g 不应再用 format 走 normalizeCategory", searchFn.contains("normalizeCategory"))
        assertFalse("searchBt4g 不应再用 parseSize 找 size", searchFn.contains("parseSize"))
        assertFalse("searchBt4g 不应再保留 format 关键词白名单", searchFn.contains("archive"))

        // Bt4gParser：纯 Kotlin（无 android/okhttp/androidx 依赖），size part 必须带 B 单位，type 用标题。
        assertFalse(parser.contains("import android"))
        assertFalse(parser.contains("import okhttp3"))
        assertFalse(parser.contains("import androidx"))
        assertTrue(parser.contains("HashAndFormat.guessTypeFromTitle(title)"))
        assertTrue(parser.contains("SIZE_PART_REGEX.matches(part)"))
        assertTrue(parser.contains("Regex(\"^[\\\\d.,]+\\\\s*[KMGTP]?i?B\$\""))
        assertTrue(parser.contains("RegexOption.IGNORE_CASE"))
        assertFalse("Bt4gParser 不应再把 format 交给 normalizeCategory", parser.contains("normalizeCategory"))
        assertFalse("Bt4gParser 不应保留格式关键词白名单", parser.contains("\"archive\""))

        // parseSize：先仅归一空白（保留逗号）→ 统一逗号规则 → 1024 进制 → 四舍五入 Long + 溢出保护。
        assertTrue(hash.contains("val cleaned = text.replace(SIZE_SPACE_REGEX, \" \").trim()"))
        assertFalse(hash.contains(".replace(SIZE_SPACE_REGEX, \" \").replace(\",\", \"\")"))
        assertTrue(hash.contains("SIZE_DECIMAL_COMMA_REGEX"))
        assertTrue(hash.contains("token.replace(',', '.')"))
        assertTrue(hash.contains("token.replace(\",\", \"\")"))
        assertTrue(hash.contains("\"pib\", \"pb\""))
        assertTrue(hash.contains("bytes >= Long.MAX_VALUE.toDouble()"))
        // 阶段 31 最终对齐：独立 hdr token（仅精确 hdr，不加 hdr10）。
        assertTrue(hash.contains("|3840x2160|hdr)(?![a-z0-9])"))
        assertFalse(hash.contains("|hdr10"))

        // 分类：erai 下划线、序数季、中文字符集超集（两处：集/话/話/期 与 季）。
        assertTrue(hash.contains("erai[-_ ]?raws"))
        assertFalse(hash.contains("erai[- ]?raws"))
        assertTrue(
            hash.contains("|(?<![a-z0-9])\\\\d{1,2}(?:st|nd|rd|th)\\\\s+season(?![a-z0-9])"),
        )
        assertTrue(hash.contains("(?<![a-z0-9])(?:j-?drama|dorama)(?![a-z0-9])"))
        val charset = "[0-9０-９一二三四五六七八九十百千万萬千零〇两兩]"
        assertEquals("中文数字/全角字符集应在「第N集/话/話/期」与「第N季」两处使用", 2, hash.split(charset).size - 1)
        assertFalse(hash.contains("[0-9０-９一二三四五六七八九十百零〇两]"))
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------
    private fun rss(vararg blocks: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><rss version=\"2.0\"><channel><title>BT4G</title>" +
            blocks.joinToString("") + "</channel></rss>"

    private fun itemXml(
        title: String,
        description: String,
        link: String? = null,
        guid: String? = null,
        pubDate: String = "Mon,14 Dec 2026 13:39:10 -0000",
    ): String = buildString {
        append("<item><title>").append(title).append("</title>")
        if (link != null) append("<link>").append(link).append("</link>")
        if (guid != null) append("<guid isPermaLink=\"true\">").append(guid).append("</guid>")
        append("<pubDate>").append(pubDate).append("</pubDate>")
        append("<description><![CDATA[").append(description).append("]]></description></item>")
    }

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("bt-search-android/$relative"),
            File("../$relative"),
            File("../bt-search-android/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    private fun mainSource(name: String): String =
        sourceFile("app/src/main/java/com/qiukkkk/btsearch/data/$name").readText(Charsets.UTF_8)

    private fun stripKotlinComments(source: String): String {
        val noBlock = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL).replace(source, " ")
        return noBlock.lineSequence()
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
    }
}
