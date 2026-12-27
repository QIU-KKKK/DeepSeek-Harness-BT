package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
import com.qiukkkk.btsearch.data.HealthProbePolicy
import com.qiukkkk.btsearch.data.RutorParser
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import com.qiukkkk.btsearch.model.TimeRange
import com.qiukkkk.btsearch.vm.StreamRebuildCoordinator
import com.qiukkkk.btsearch.vm.StreamRebuildInput
import com.qiukkkk.btsearch.vm.UiState
import com.qiukkkk.btsearch.vm.afterEmptyTargetsLaunch
import com.qiukkkk.btsearch.vm.commitDerivedResults
import com.qiukkkk.btsearch.vm.computeStreamRebuild
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 21 审计修复回归（Android）：
 * 1. StudioBand 加入动画强特征（真实 Rutor 第二行标题含 StudioBand 但无 AniBaza/AniLibria → 动画；
 *    无任何组标记的 S02 仍剧集；AniLibria/AniBaza/AniDub 不回归；ASCII 边界不命中 StudioBandit/Studio Bandits）。
 * 2. Rutor 大小按右对齐列取值（标题含 "5 GB" 但评论=3、大小=4.71 GB 的反例仍取 4.71 GB；无单位 → null）。
 * 3. CLM 健康探测只接受 2xx：4xx 不算成功并继续下一镜像；全部失败抛出最后错误；checkAllHealth 友好化与超时保持。
 * 4. 无启用来源时 launchSearch 先取消旧任务/推进令牌/清 perSource，再收敛状态（清旧 loading/结果）并提示；
 *    旧 token 的迟到重建不能回写。
 */
class Phase21AuditTest {

    // ------------------------------------------------------------------
    // 源码定位（与阶段 17 / RutorPhase20Test 相同的多候选路径，兼容任意 cwd）
    // ------------------------------------------------------------------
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

    private fun readSource(relative: String): String =
        sourceFile(relative).readText(Charsets.UTF_8)

    private fun viewModelSource(): String =
        readSource("app/src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt")

    private fun repositorySource(): String =
        readSource("app/src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt")

    /** 从 [fromIndex] 起（含）第一个 '{' 开始，返回与之匹配的花括号块内容（含首尾花括号）。 */
    private fun braceBlock(source: String, fromIndex: Int): String {
        val open = source.indexOf('{', fromIndex)
        require(open >= 0) { "找不到 '{'：fromIndex=$fromIndex" }
        var depth = 0
        var i = open
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(open, i + 1)
                }
            }
            i++
        }
        error("花括号未闭合：fromIndex=$fromIndex")
    }

    private fun extractFunction(source: String, signatureStart: String): String {
        val start = source.indexOf(signatureStart)
        require(start >= 0) { "找不到签名：$signatureStart" }
        val block = braceBlock(source, start)
        val blockStart = source.indexOf(block, start)
        return source.substring(start, blockStart + block.length)
    }

    // ------------------------------------------------------------------
    // 1. StudioBand 动画强特征
    // ------------------------------------------------------------------
    @Test
    fun studioBand_isAnimeStrongFeature_variantsAndCategoryMapping() {
        val titles = listOf(
            "Sousou no Frieren [S02] (2026) WEBRip-HEVC 1080p от VLDeshka | D, L | StudioBand, DreamCast",
            "Frieren S02 1080p StudioBand",
            "[StudioBand] Sousou no Frieren S02 1080p",
            "studio-band Frieren S02 1080p",
            "Studio Band Frieren S02 1080p",
            "Studio.Band Frieren S02 1080p",
            "Studio_Band Frieren S02 1080p",
            "studio  band Frieren S02 1080p",
            "STUDIOBAND Frieren S02 1080p",
            "Frieren S02 1080p STUDIO BAND",
        )
        for (title in titles) {
            assertEquals("应判为动画: $title", "动画", HashAndFormat.guessTypeFromTitle(title))
            assertEquals("normalizeCategory(\"\") 应判为动画: $title", "动画", HashAndFormat.normalizeCategory("", title))
            assertEquals("normalizeCategory(\"TV\") 应判为动画: $title", "动画", HashAndFormat.normalizeCategory("TV", title))
            assertEquals("normalizeCategory(\"TV / HD\") 应判为动画: $title", "动画", HashAndFormat.normalizeCategory("TV / HD", title))
            assertEquals("normalizeCategory(\"Movies / HD\") 应判为动画: $title", "动画", HashAndFormat.normalizeCategory("Movies / HD", title))
        }
        // 明确的更高优先级题材仍保留（合集 / 音乐 先于动画）——与既有 AniLibria 规则一致。
        assertEquals("合集", HashAndFormat.guessTypeFromTitle("StudioBand Frieren S01 Complete 1080p"))
        assertEquals("音乐", HashAndFormat.guessTypeFromTitle("StudioBand OST FLAC"))
    }

    @Test
    fun realRutorSecondRowTitle_withStudioBandOnly_isAnime() {
        // 真实 Rutor Frieren 第二条标题：含 StudioBand 但无 AniBaza / AniLibria / AniDub。
        val title = "Провожающая в последний путь Фрирен / Sousou no Frieren [S02] (2026) WEBRip-HEVC 1080p " +
            "от VLDeshka | D, L | StudioBand, DreamCast"
        assertEquals("动画", HashAndFormat.guessTypeFromTitle(title))
        assertEquals("动画", HashAndFormat.normalizeCategory("", title))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", title))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV / HD", title))
        assertEquals("动画", HashAndFormat.animeSourceType(title))
    }

    @Test
    fun studioBand_requiresAsciiWordBoundary_nearMissesKeepExistingRules() {
        val nearMisses = listOf(
            "StudioBandit S02 1080p",
            "Studio Bandits S02 1080p",
            "StudioBandits S02 1080p",
            "StudioBands S02 1080p",
            "StudioBand2 S02 1080p",
            "MyStudioBand S02 1080p",
            "The StudioBandit Show S01E01 1080p",
        )
        for (title in nearMisses) {
            assertNotEquals("部分匹配不得判动画: $title", "动画", HashAndFormat.guessTypeFromTitle(title))
            assertEquals("应保持既有 S02/E01 → 剧集: $title", "剧集", HashAndFormat.guessTypeFromTitle(title))
        }
        // 无任何组标记的 S02 / S01E01 仍剧集。
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Frieren S02 1080p"))
        assertEquals("剧集", HashAndFormat.guessTypeFromTitle("Frieren S01E01 1080p"))
    }

    @Test
    fun existingFansubGroups_aniLibriaAniBazaAniDub_stillAnime() {
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("Frieren S02 1080p AniLibria"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("Frieren S02 1080p [AniBaza]"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("Frieren S02 1080p AniDUB"))
        assertEquals("动画", HashAndFormat.normalizeCategory("TV", "Frieren S02 1080p AniBaza"))
        assertEquals("动画", HashAndFormat.guessTypeFromTitle("Frieren S02 1080p от AniLibria.TV | AniBaza, AniDUB"))
    }

    @Test
    fun rutorStudioBandOnlyRow_isAnime_andNoGroupRowStaysSeries() {
        val animeRow = rutorRow(
            title = "Sousou no Frieren [S02] (2026) WEBRip 1080p от Vladel | StudioBand, DreamCast",
            comment = "3",
            sizeCell = "4.71&nbsp;GB",
            hash = "1".repeat(40),
        )
        val seriesRow = rutorRow(
            title = "Some Show [S02] (2026) WEBRip 1080p | DreamCast",
            comment = "5",
            sizeCell = "1.25&nbsp;GB",
            hash = "2".repeat(40),
        )
        val items = RutorParser.parseRutorHtml(animeRow + seriesRow)
        assertEquals(2, items.size)

        val anime = items[0]
        assertEquals("动画", anime.type)
        assertEquals("评论 3 不参与大小，取 4.71 GB", 5057323991L, anime.size)
        assertEquals(10, anime.seeders)
        assertEquals(1, anime.leechers)

        val series = items[1]
        assertEquals("无任何动漫组标记的 S02 行保持剧集", "剧集", series.type)
        assertEquals(HashAndFormat.parseSize("1.25 GB"), series.size)
    }

    // ------------------------------------------------------------------
    // 2. Rutor 大小按右对齐列取值
    // ------------------------------------------------------------------
    @Test
    fun rutorSize_titleContains5GB_butComments3_sizeIsSizeCell471GB() {
        val html = rutorRow(
            title = "Sousou no Frieren [S02] (2026) WEBRip-HEVC 1080p 5 GB от VLDeshka | D, L | StudioBand, DreamCast",
            comment = "3",
            sizeCell = "4.71&nbsp;GB",
        )
        val item = RutorParser.parseRutorHtml(html).single()
        assertTrue("反例标题必须真的包含 5 GB：${item.title}", item.title.contains("5 GB"))
        assertEquals("必须取右对齐大小列的 4.71 GB（5057323991），不能取标题里的 5 GB", 5057323991L, item.size)
        assertNotEquals("不得把标题里的 5 GB 当大小", HashAndFormat.parseSize("5 GB"), item.size)
        assertNotEquals("不得把评论数 3 当大小", 3L, item.size)
        // 其余字段保持原解析路径。
        assertEquals("f0fe605757ec6ae19df22c966790b3d9d72c6aeb", item.infoHash)
        assertEquals("动画", item.type)
        assertEquals(10, item.seeders)
        assertEquals(1, item.leechers)
        assertEquals("2026-04-03T00:00:00.000Z", item.createdAt)
        assertEquals("https://d.rutor.info/download/1070844", item.torrent)
        assertEquals("https://rutor.info/torrent/1070844/slug", item.href)
        assertEquals(
            "magnet:?xt=urn:btih:f0fe605757ec6ae19df22c966790b3d9d72c6aeb&dn=rutor.info&tr=udp://opentor.net:6969",
            item.magnet,
        )
    }

    @Test
    fun rutorSize_onlyUnitBearingRightCellsParticipate() {
        fun cell(inner: String) = "<td align=\"right\">$inner</td>"
        val comment = cell("""5<img src="c.gif" alt="C">""")

        // 评论列（纯数字）在前、大小列在后（真实结构）。
        assertEquals(HashAndFormat.parseSize("15.74 GB"), RutorParser.parseRutorSize(comment + cell("15.74&nbsp;GB")))
        // 顺序无关：大小列在前也能找到。
        assertEquals(HashAndFormat.parseSize("70.2 GiB"), RutorParser.parseRutorSize(cell("70.2 GiB") + cell("3")))
        // 单位覆盖 KB/MB/GiB 等。
        assertEquals(800L * 1024, RutorParser.parseRutorSize(comment + cell("800 KB")))
        assertEquals(HashAndFormat.parseSize("1.2 MB"), RutorParser.parseRutorSize(comment + cell("1.2 MB")))
        // 字面 NBSP / 数字实体仍可解析。
        assertEquals(5057323991L, RutorParser.parseRutorSize(comment + cell("4.71\u00A0GB")))
        assertEquals(5057323991L, RutorParser.parseRutorSize(comment + cell("4.71&#160;GB")))
        // 只有纯数字（评论数）→ null，不能当字节数。
        assertNull(RutorParser.parseRutorSize(comment + cell("3")))
        assertNull(RutorParser.parseRutorSize(cell("5")))
        assertNull(RutorParser.parseRutorSize(""))
        // 标题 / 普通 td 中的 "5 GB" 不是右对齐单元格，不得回退整行扫描。
        val titleCell = "<td><a href=\"/torrent/1/x\">Movie 5 GB 1080p</a></td>"
        assertNull(RutorParser.parseRutorSize(titleCell + comment + cell("3")))
        // 右对齐属性写法变体（单引号 / 无引号 / 带其他属性、大小写）仍识别。
        assertEquals(HashAndFormat.parseSize("1.2 MB"), RutorParser.parseRutorSize("<td align='right'>1.2 MB</td>"))
        assertEquals(HashAndFormat.parseSize("1.2 MB"), RutorParser.parseRutorSize("<td class=\"x\" align=right>1.2 MB</td>"))
        assertEquals(HashAndFormat.parseSize("1.2 MB"), RutorParser.parseRutorSize("<TD ALIGN=\"RIGHT\">1.2 MB</TD>"))
    }

    @Test
    fun rutorRow_withoutSizeUnit_hasNullSize_andKeepsDateSeedTitleMagnet() {
        val html = rutorRow(
            title = "No Size Title S01E01 1080p",
            comment = "5",
            sizeCell = null,
        )
        val item = RutorParser.parseRutorHtml(html).single()
        assertNull("右对齐列没有带单位的单元格 → size 必须为 null（不能取评论数 5）", item.size)
        assertEquals("No Size Title S01E01 1080p", item.title)
        assertEquals("剧集", item.type)
        assertEquals("f0fe605757ec6ae19df22c966790b3d9d72c6aeb", item.infoHash)
        assertEquals(10, item.seeders)
        assertEquals(1, item.leechers)
        assertEquals("2026-04-03T00:00:00.000Z", item.createdAt)
        assertEquals("https://d.rutor.info/download/1070844", item.torrent)
        assertEquals("magnet:?xt=urn:btih:f0fe605757ec6ae19df22c966790b3d9d72c6aeb&dn=rutor.info&tr=udp://opentor.net:6969", item.magnet)
    }

    // ------------------------------------------------------------------
    // 3. CLM 健康探测只接受 2xx
    // ------------------------------------------------------------------
    @Test
    fun clmHealth_2xxHealthy_3xx4xx5xxNotHealthy() {
        assertTrue(HealthProbePolicy.isHealthyStatus(200))
        assertTrue(HealthProbePolicy.isHealthyStatus(204))
        assertTrue(HealthProbePolicy.isHealthyStatus(299))
        assertFalse(HealthProbePolicy.isHealthyStatus(199))
        assertFalse(HealthProbePolicy.isHealthyStatus(301))
        assertFalse(HealthProbePolicy.isHealthyStatus(302))
        assertFalse(HealthProbePolicy.isHealthyStatus(400))
        assertFalse(HealthProbePolicy.isHealthyStatus(403))
        assertFalse(HealthProbePolicy.isHealthyStatus(404))
        assertFalse(HealthProbePolicy.isHealthyStatus(429))
        assertFalse(HealthProbePolicy.isHealthyStatus(500))
        assertFalse(HealthProbePolicy.isHealthyStatus(503))
    }

    @Test
    fun clmHealth_200_succeedsAndStopsAtFirstHealthyMirror() {
        val tried = mutableListOf<String>()
        val result = HealthProbePolicy.probeClmMirrors(listOf("clm19.vip", "clm17.vip", "clm9.in")) { m ->
            tried += m
            200
        }
        assertEquals("HTTP 200 (clm19.vip)", result)
        assertEquals("首个镜像 200 后不再尝试后续镜像", listOf("clm19.vip"), tried)
    }

    @Test
    fun clmHealth_404_403_429_areNotSuccess_andContinueToNextMirror() {
        // 404 → 下一个镜像 200
        val tried404 = mutableListOf<String>()
        val result404 = HealthProbePolicy.probeClmMirrors(listOf("clm19.vip", "clm17.vip", "clm9.in")) { m ->
            tried404 += m
            when (m) {
                "clm19.vip" -> 404
                "clm17.vip" -> 200
                else -> 500
            }
        }
        assertEquals("404 不得当成功，应继续到 clm17.vip 的 200", "HTTP 200 (clm17.vip)", result404)
        assertEquals(listOf("clm19.vip", "clm17.vip"), tried404)

        // 403, 429 → 第三个镜像 200
        val triedBranch = mutableListOf<String>()
        val resultBranch = HealthProbePolicy.probeClmMirrors(listOf("clm19.vip", "clm17.vip", "clm9.in")) { m ->
            triedBranch += m
            when (m) {
                "clm19.vip" -> 403
                "clm17.vip" -> 429
                else -> 200
            }
        }
        assertEquals("403/429 不得当成功，应继续到 clm9.in 的 200", "HTTP 200 (clm9.in)", resultBranch)
        assertEquals(listOf("clm19.vip", "clm17.vip", "clm9.in"), triedBranch)

        // 某镜像传输异常（如 clm17 证书错误）后仍继续下一个镜像。
        val triedIo = mutableListOf<String>()
        val resultIo = HealthProbePolicy.probeClmMirrors(listOf("clm19.vip", "clm17.vip", "clm9.in")) { m ->
            triedIo += m
            if (m == "clm17.vip") throw java.io.IOException("certificate error") else 200
        }
        assertEquals("传输异常应被记录并继续下一镜像", "HTTP 200 (clm19.vip)", resultIo)
        assertEquals(listOf("clm19.vip"), triedIo)
    }

    @Test
    fun clmHealth_allMirrorsFail_throwsLastError() {
        val tried = mutableListOf<String>()
        val ex = assertThrows(IllegalStateException::class.java) {
            HealthProbePolicy.probeClmMirrors(listOf("clm19.vip", "clm17.vip", "clm9.in")) { m ->
                tried += m
                when (m) {
                    "clm19.vip" -> 404
                    "clm17.vip" -> 403
                    else -> 429
                }
            }
        }
        assertEquals("全部失败应抛出最后镜像的错误", "HTTP 429", ex.message)
        assertEquals("必须尝试全部镜像", listOf("clm19.vip", "clm17.vip", "clm9.in"), tried)

        // 全部传输异常：保留最后一次异常。
        val triedIo = mutableListOf<String>()
        val exIo = assertThrows(java.io.IOException::class.java) {
            HealthProbePolicy.probeClmMirrors(listOf("a.invalid", "b.invalid")) { m ->
                triedIo += m
                throw java.io.IOException("connect failed $m")
            }
        }
        assertEquals("connect failed b.invalid", exIo.message)
        assertEquals(listOf("a.invalid", "b.invalid"), triedIo)

        // 镜像列表为空。
        val exEmpty = assertThrows(IllegalStateException::class.java) {
            HealthProbePolicy.probeClmMirrors(emptyList()) { 200 }
        }
        assertEquals("所有镜像不可达", exEmpty.message)
    }

    @Test
    fun probeSource_clmBranch_usesOnly2xxPolicy_andKeepsFriendlyCatchAndTimeouts() {
        val repo = repositorySource()
        val body = extractFunction(repo, "private suspend fun probeSource(")
        val clmIdx = body.indexOf("\"clm\" ->")
        assertTrue("probeSource 必须保留 clm 分支", clmIdx >= 0)
        val clmEnd = body.indexOf("\"knaben\" ->", clmIdx)
        assertTrue(clmEnd > clmIdx)
        val clmBranch = body.substring(clmIdx, clmEnd)
        assertTrue(
            "clm 分支必须走 HealthProbePolicy.probeClmMirrors 纯 helper",
            clmBranch.contains("HealthProbePolicy.probeClmMirrors(mirrors)"),
        )
        assertFalse("clm 探测不得再把 200..499 当成功（4xx 误判）", clmBranch.contains("200..499"))
        assertTrue(
            "clm 分支仍对每个镜像 root GET 并读取 HTTP code",
            clmBranch.contains("getRequest(\"https://\$m/\")") && clmBranch.contains("resp.code"),
        )
        // 通用非 clm 来源的 HTTP 状态校验保持。
        assertTrue(body.contains("if (!resp.isSuccessful) throw IllegalStateException("))
        // 会话/慢源超时常量与 checkAllHealth 友好化保持（阶段 16）。
        assertTrue(repo.contains("val detail = withTimeoutOrNull(probeTimeoutMs)"))
        assertTrue(
            "健康探测 catch 经异常归类（阶段 39）并截断 120 字符",
            repo.contains("NetworkPolicy.friendlyExceptionMessage(") && repo.contains(").take(120)"),
        )
        assertTrue(repo.contains("if (isSlowSource) HEALTH_TOKYOTOSHO_TIMEOUT_MS else HEALTH_PROBE_TIMEOUT_MS"))
        assertEquals(6L, BtRepositoryTimeouts.HEALTH_PROBE_TIMEOUT_SEC)
        assertEquals(6_500L, BtRepositoryTimeouts.HEALTH_PROBE_TIMEOUT_MS)
        assertTrue(BtRepositoryTimeouts.HEALTH_TOKYOTOSHO_TIMEOUT_SEC >= 14L)
        assertTrue(BtRepositoryTimeouts.HEALTH_TOKYOTOSHO_TIMEOUT_MS >= 15_000L)
    }

    /** 直接引用 BtRepository 常量，确保 helper 文件与常量接线未破坏既有阶段 16 约定。 */
    private object BtRepositoryTimeouts {
        val HEALTH_PROBE_TIMEOUT_SEC: Long get() = com.qiukkkk.btsearch.data.BtRepository.HEALTH_PROBE_TIMEOUT_SEC
        val HEALTH_PROBE_TIMEOUT_MS: Long get() = com.qiukkkk.btsearch.data.BtRepository.HEALTH_PROBE_TIMEOUT_MS
        val HEALTH_TOKYOTOSHO_TIMEOUT_SEC: Long get() = com.qiukkkk.btsearch.data.BtRepository.HEALTH_TOKYOTOSHO_TIMEOUT_SEC
        val HEALTH_TOKYOTOSHO_TIMEOUT_MS: Long get() = com.qiukkkk.btsearch.data.BtRepository.HEALTH_TOKYOTOSHO_TIMEOUT_MS
    }

    // ------------------------------------------------------------------
    // 4. 无启用来源时 launchSearch 先取消旧搜索
    // ------------------------------------------------------------------
    @Test
    fun emptyTargets_cancelsOldWorkBeforeReturn_andClearsLoadingAndOldResults() {
        val vm = viewModelSource()
        val launch = extractFunction(vm, "private fun launchSearch(")
        val emptyIdx = launch.indexOf("if (targets.isEmpty())")
        assertTrue("launchSearch 必须保留 targets.isEmpty() 分支", emptyIdx >= 0)

        // 取消旧搜索/挂起重启/重建/辅助任务、推进令牌、清 perSource 都必须在空 targets 提前返回之前。
        val markers = listOf(
            "searchJob?.cancel()",
            "searchJob = null",
            "prefsRestartJob?.cancel()",
            "streamRebuildJob?.cancel()",
            "streamRebuildJob = null",
            "cancelAuxiliaryJobs()",
            "rebuildCoordinator.onNewSearchOrReset()",
            "perSource.clear()",
        )
        for (marker in markers) {
            val idx = launch.indexOf(marker)
            assertTrue("“$marker” 必须在 if (targets.isEmpty()) 之前执行（实际 index=$idx, emptyIdx=$emptyIdx）", idx in 0 until emptyIdx)
        }
        // 令牌必须来自取消之后的 onNewSearchOrReset（旧 token 失效）。
        assertTrue(launch.contains("val token = rebuildCoordinator.onNewSearchOrReset()"))

        val statusIdx = launch.indexOf("val statuses = targets.map", emptyIdx)
        assertTrue("空 targets 分支后才是正常路径的 LOADING 状态构造", statusIdx > emptyIdx)
        val emptyBranch = launch.substring(emptyIdx, statusIdx)
        assertTrue("空 targets 分支必须用纯 helper 收敛状态（清旧 loading/结果）", emptyBranch.contains("afterEmptyTargetsLaunch("))
        assertTrue(
            "空 targets 分支必须先取消/重置，再提示启用至少一个搜索来源",
            emptyBranch.contains("showMessage(\"请先在设置中启用至少一个搜索来源\")"),
        )
        assertTrue("空 targets 分支必须 return，不得落到正常搜索路径", emptyBranch.contains("return"))
        assertFalse("空 targets 分支不得再启动 searchJob", emptyBranch.contains("searchJob = viewModelScope.launch"))
        assertFalse("不得再保留旧的“只提示后直接 return”写法", launch.contains("if (targets.isEmpty()) {\n            showMessage"))

        // 正常路径保持：清池 → LOADING 状态 → 逐源 fetchSource（阶段 19 R19-02 逻辑不回退）。
        val clearIdx = launch.indexOf("perSource.clear()")
        val loadingIdx = launch.indexOf("SourceStatus(id = id, label = labelOf(id), state = SourceLoadState.LOADING)")
        val fetchIdx = launch.indexOf("fetchSource(token, id, keyword, mode, mirrors, proxyUrl)")
        assertTrue(clearIdx in 0 until loadingIdx && loadingIdx < fetchIdx)
        assertTrue(launch.contains("else -> enabledIds"))
        assertTrue(launch.contains("SearchBudgetPolicy.prioritizedLaunchOrder(targets).forEach { id ->"))
    }

    @Test
    fun emptyTargetsState_clearsOldLoadingAndResults_keepsUnrelatedState() {
        val oldItems = listOf(
            BtItem(id = "rutor:old", title = "Old Frieren", source = "rutor", size = 123L),
        )
        val prefs = AppPrefs()
        val before = UiState(
            query = "Frieren",
            activeQuery = "Frieren",
            selectedSource = "all",
            selectedSources = emptySet(),
            hasSearched = true,
            sourceStatuses = listOf(
                SourceStatus(id = "rutor", label = "Rutor", state = SourceLoadState.LOADING, count = 0),
                SourceStatus(id = "clm", label = "磁力猫", state = SourceLoadState.OK, count = 12),
            ),
            mergedPool = oldItems,
            visibleItems = oldItems,
            pendingNewCount = 3,
            totalPoolCount = 12,
            selectedKeys = setOf("h:" + "a".repeat(40)),
            prefs = prefs,
            favorites = oldItems,
            history = listOf("Frieren"),
            healthLoading = true,
        )

        val after = before.afterEmptyTargetsLaunch(
            keyword = "Frieren",
            setQueryField = false,
            nextSelectedSources = emptySet(),
        )
        assertTrue("sourceStatuses 必须清空/更新，不得残留旧 LOADING", after.sourceStatuses.isEmpty())
        assertTrue(after.sourceStatuses.none { it.state == SourceLoadState.LOADING })
        assertFalse("旧 loading 不得卡住", after.isLoading)
        assertTrue("旧结果池清空", after.mergedPool.isEmpty())
        assertTrue("旧可见结果清空", after.visibleItems.isEmpty())
        assertEquals(0, after.pendingNewCount)
        assertEquals(0, after.totalPoolCount)
        assertTrue(after.selectedKeys.isEmpty())

        // 本次请求的词与来源筛选归一。
        assertEquals("Frieren", after.activeQuery)
        assertEquals("Frieren", after.query)
        assertEquals("all", after.selectedSource)
        assertTrue(after.selectedSources.isEmpty())
        // 其它状态原样保留。
        assertEquals("已搜索状态保持不变（已有搜索被停用时显示空结果页）", true, after.hasSearched)
        assertEquals(prefs, after.prefs)
        assertEquals(oldItems, after.favorites)
        assertEquals(listOf("Frieren"), after.history)
        assertTrue(after.healthLoading)
        assertNull("helper 自身不写提示消息（由 ViewModel showMessage 负责）", after.snackbarMessage)

        // setQueryField=true：全新关键词因无启用来源无法开始时同步输入框，hasSearched 保持 false（仍停在首页）。
        val typed = before.copy(query = "old", activeQuery = "old", hasSearched = false)
        val afterTyped = typed.afterEmptyTargetsLaunch(
            keyword = "new kw",
            setQueryField = true,
            nextSelectedSources = emptySet(),
        )
        assertEquals("new kw", afterTyped.query)
        assertEquals("new kw", afterTyped.activeQuery)
        assertFalse(afterTyped.hasSearched)

        // setQueryField=false：不覆盖用户正在输入的 query，但 activeQuery 跟随本次重启的 keyword。
        val afterRestart = typed.afterEmptyTargetsLaunch(
            keyword = "Frieren",
            setQueryField = false,
            nextSelectedSources = emptySet(),
        )
        assertEquals("old", afterRestart.query)
        assertEquals("Frieren", afterRestart.activeQuery)

        // 多选/单选集合按 nextSelectedSources 归一。
        val multi = before.afterEmptyTargetsLaunch("Frieren", false, setOf("rutor", "clm"))
        assertEquals("multi", multi.selectedSource)
        assertEquals(setOf("rutor", "clm"), multi.selectedSources)
        val single = before.afterEmptyTargetsLaunch("Frieren", false, setOf("rutor"))
        assertEquals("rutor", single.selectedSource)
        assertEquals(setOf("rutor"), single.selectedSources)
    }

    @Test
    fun oldTokenBackgroundRebuild_isRejectedAfterEmptyTargetsReset() {
        val coordinator = StreamRebuildCoordinator()
        val oldToken = coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val oldRun = coordinator.tryStartRun()!!
        val oldVer = coordinator.takeSnapshotVersion()
        val oldItem = BtItem(
            id = "rutor:old",
            title = "Old Frieren 1080p",
            source = "rutor",
            infoHash = "a".repeat(40),
            seeders = 30,
        )
        val oldOutput = computeStreamRebuild(
            StreamRebuildInput(
                searchToken = oldVer.searchToken,
                generation = oldVer.generation,
                sourceData = mapOf("rutor" to listOf(oldItem)),
                sourceStatusOrder = listOf("rutor"),
                selectedSources = emptySet(),
                activeQuery = "Frieren",
                matchMode = MatchMode.BROAD,
                typeFilter = "全部",
                fileType = FileType.ALL,
                sortField = SortField.SEEDERS,
                sortOrder = SortOrder.DESC,
                filterText = "",
                filterTokens = emptySet(),
                quickFilters = emptySet(),
                sizeRange = SizeRange.ALL,
                timeRange = TimeRange.ALL,
                grabbedKeys = emptySet(),
            )
        )
        // 空 targets 取消路径：ViewModel 调用 onNewSearchOrReset() 推进令牌并清空 perSource，再收敛状态。
        val newToken = coordinator.onNewSearchOrReset()
        assertNotEquals("空 targets 取消必须推进令牌", oldToken, newToken)
        val clearedState = UiState(
            activeQuery = "Frieren",
            hasSearched = true,
            sourceStatuses = emptyList(),
            mergedPool = emptyList(),
            visibleItems = emptyList(),
        )
        assertNull(
            "旧 token 的迟到重建必须被拒绝，不能把旧结果写回",
            commitDerivedResults(clearedState, oldOutput, coordinator),
        )
        assertFalse("旧 token 不得触发补跑", coordinator.shouldRerunAfterAttempt(oldToken, oldRun))
        // 新 token 下状态保持空。
        assertEquals(emptyList<BtItem>(), clearedState.visibleItems)
        assertFalse(clearedState.isLoading)
    }

    // ------------------------------------------------------------------
    // Fixture
    // ------------------------------------------------------------------
    /**
     * 构造与真实 Rutor 行同构的 `<tr class="tum">` 行：日期 / downgif / magnet / 标题 / 右对齐评论列 /
     * 可选右对齐大小列 / 做种下载。评论列固定为 `comment + 图标`（纯数字、无单位）。
     */
    private fun rutorRow(
        title: String,
        comment: String,
        sizeCell: String?,
        hash: String = "f0fe605757ec6ae19df22c966790b3d9d72c6aeb",
    ): String {
        val sizeTd = if (sizeCell != null) "<td align=\"right\">$sizeCell</td>\n" else ""
        return "<tr class=\"tum\"><td>03&nbsp;Апр&nbsp;26</td><td >" +
            "<a class=\"downgif\" href=\"//d.rutor.info/download/1070844\"><img src=\"//cdnbunny.org/i/d.gif\" alt=\"D\" /></a>" +
            "<a href=\"magnet:?xt=urn:btih:$hash&dn=rutor.info&tr=udp://opentor.net:6969\"><img src=\"//cdnbunny.org/i/m.png\" alt=\"M\" /></a>\n" +
            "<a href=\"/torrent/1070844/slug\">$title</a></td> " +
            "<td align=\"right\">$comment<img src=\"//cdnbunny.org/i/com.gif\" alt=\"C\" /></td>\n" +
            sizeTd +
            "<td align=\"center\"><span class=\"green\"><img src=\"//cdnbunny.org/t/arrowup.gif\" alt=\"S\" />&nbsp;10</span>" +
            "&nbsp;<img src=\"//cdnbunny.org/t/arrowdown.gif\" alt=\"L\" /><span class=\"red\">&nbsp;1</span></td></tr>"
    }
}
