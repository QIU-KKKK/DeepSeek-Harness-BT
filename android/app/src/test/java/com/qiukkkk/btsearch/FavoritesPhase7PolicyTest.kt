package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.PrefsDecode
import com.qiukkkk.btsearch.data.PrefsStore
import com.qiukkkk.btsearch.data.decodePrefsJson
import com.qiukkkk.btsearch.data.prefsJson
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.DEFAULT_ALL_SOURCE_IDS
import com.qiukkkk.btsearch.model.ThemeMode
import com.qiukkkk.btsearch.ui.screens.FavoriteSort
import com.qiukkkk.btsearch.ui.screens.FavoritesScrollAction
import com.qiukkkk.btsearch.ui.screens.batchCopyEmptyMessage
import com.qiukkkk.btsearch.ui.screens.favoritesEmptyMinHeightDp
import com.qiukkkk.btsearch.ui.screens.favoritesScrollAction
import com.qiukkkk.btsearch.ui.screens.favoritesScrollSignature
import com.qiukkkk.btsearch.ui.screens.filterAndSortFavorites
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 7 回归修复的纯逻辑校验：
 * - 收藏排序/筛选签名：首次/恢复不滚动，真实变化才回顶；
 * - 空态最小高度：2.0x 横屏/小窗头部高于视口时不出现负高度（空态按自然高度随整页滚动）；
 * - 过滤 + 排序纯函数：标题/发布者/infoHash 忽略大小写匹配；
 * - 批量复制空提示：筛选无结果与收藏无链接区分；
 * - favSort 规范化与 FavoriteSort.fromPref 一致；app_prefs_json 损坏可被识别并保留原始串。
 */
class FavoritesPhase7PolicyTest {

    private fun fav(
        id: String,
        title: String = id,
        publisher: String = "",
        infoHash: String? = null,
        size: Long? = null,
        seeders: Int? = null,
    ): BtItem = BtItem(
        id = id,
        title = title,
        source = "nyaa",
        publisher = publisher,
        infoHash = infoHash,
        size = size,
        seeders = seeders,
    )

    /* ============================== #1 滚动签名 ============================== */

    @Test
    fun scrollSignatureRecordsOnFirstCompositionAndOnRestoreButScrollsOnRealChange() {
        val recentEmpty = favoritesScrollSignature(FavoriteSort.RECENT, "")
        val titleEmpty = favoritesScrollSignature(FavoriteSort.TITLE_ASC, "")
        val titleAnime = favoritesScrollSignature(FavoriteSort.TITLE_ASC, "  Anime  ")

        // 首次组合（尚未记录）只记录、不滚动。
        assertEquals(FavoritesScrollAction.RECORD_ONLY, favoritesScrollAction("", recentEmpty))
        // Tab 切回 / 进程恢复：签名与上次相同 → 不滚动，保留 LazyListState 恢复的位置。
        assertEquals(FavoritesScrollAction.RECORD_ONLY, favoritesScrollAction(recentEmpty, recentEmpty))
        assertEquals(FavoritesScrollAction.RECORD_ONLY, favoritesScrollAction(titleAnime, titleAnime))
        // 排序真正变化 → 回顶（头部是第 0 项）。
        assertEquals(FavoritesScrollAction.SCROLL_TO_TOP, favoritesScrollAction(recentEmpty, titleEmpty))
        assertEquals(FavoritesScrollAction.SCROLL_TO_TOP, favoritesScrollAction(titleEmpty, recentEmpty))
        // 筛选词真正变化 → 回顶。
        assertEquals(FavoritesScrollAction.SCROLL_TO_TOP, favoritesScrollAction(titleEmpty, titleAnime))
        // 仅大小写 / 首尾空白不同：按实际过滤口径（trim + lowercase）是同一签名，不产生无意义滚动。
        assertEquals(titleAnime, favoritesScrollSignature(FavoriteSort.TITLE_ASC, "anime"))
        assertEquals(
            FavoritesScrollAction.RECORD_ONLY,
            favoritesScrollAction(titleAnime, favoritesScrollSignature(FavoriteSort.TITLE_ASC, "ANIME")),
        )
        assertEquals("title|anime", titleAnime)
    }

    @Test
    fun scrollSignatureDiffersAcrossSortModesAndNormalizesQuery() {
        val signatures = FavoriteSort.entries.map { favoritesScrollSignature(it, "") }
        // 每种排序都产生不同签名（切换任意两个排序都应回顶）。
        assertEquals(FavoriteSort.entries.size, signatures.toSet().size)
        assertEquals("recent|", favoritesScrollSignature(FavoriteSort.RECENT, "   "))
        assertEquals("size|abc", favoritesScrollSignature(FavoriteSort.SIZE_DESC, "  ABC "))
        assertNotEquals(
            favoritesScrollSignature(FavoriteSort.SIZE_DESC, "same"),
            favoritesScrollSignature(FavoriteSort.SEEDERS_DESC, "same"),
        )
    }

    /* ============================== #2 空态高度 ============================== */

    @Test
    fun emptyStateMinHeightNeverNegativeWhenHeaderTallerThanSmallViewport() {
        // 2.0x 字号 + 横屏 / 小窗：视口 ≤ 330dp、头部 ~320-340dp 时不再出现负高度，空态按自然高度排布。
        assertEquals(0f, favoritesEmptyMinHeightDp(viewportDp = 300f, headerDp = 340f, spacingDp = 8f), 1e-3f)
        assertEquals(0f, favoritesEmptyMinHeightDp(viewportDp = 330f, headerDp = 340f, spacingDp = 8f), 1e-3f)
        assertEquals(0f, favoritesEmptyMinHeightDp(viewportDp = 0f, headerDp = 0f, spacingDp = 8f), 1e-3f)
        // 正常尺寸：空态占满头部下方的剩余高度（居中），底部仍由 LazyColumn contentPadding 留白。
        assertEquals(472f, favoritesEmptyMinHeightDp(viewportDp = 700f, headerDp = 220f, spacingDp = 8f), 1e-3f)
        // 头部尚未测量（0）时给出视口高度 - 间距的兜底，不会变成 0 或负数。
        assertEquals(692f, favoritesEmptyMinHeightDp(viewportDp = 700f, headerDp = 0f, spacingDp = 8f), 1e-3f)
        assertEquals(2f, favoritesEmptyMinHeightDp(viewportDp = 330f, headerDp = 320f, spacingDp = 8f), 1e-3f)
    }

    /* ============================== #5 过滤排序与提示文案 ============================== */

    @Test
    fun filterMatchesTitlePublisherAndInfoHashCaseInsensitively() {
        val items = listOf(
            fav("1", title = "Frieren 葬送的芙莉莲", publisher = "SubGroup", infoHash = "ABCDEF0123"),
            fav("2", title = "Other Anime", publisher = "FrierenFan", infoHash = "9999"),
            fav("3", title = "Beta", publisher = "pub", infoHash = "00ff"),
        )
        // 标题命中 + 发布者命中（FrierenFan），忽略大小写与首尾空白。
        assertEquals(
            listOf("1", "2"),
            filterAndSortFavorites(items, "  FRIEREN ", FavoriteSort.RECENT).map { it.id },
        )
        // 仅发布者命中。
        assertEquals(
            listOf("1"),
            filterAndSortFavorites(items, "subgroup", FavoriteSort.RECENT).map { it.id },
        )
        // 仅 infoHash 命中，忽略大小写。
        assertEquals(
            listOf("3"),
            filterAndSortFavorites(items, "00FF", FavoriteSort.RECENT).map { it.id },
        )
        // 空关键词不过滤，保持传入顺序并返回副本。
        val all = filterAndSortFavorites(items, "   ", FavoriteSort.RECENT)
        assertEquals(listOf("1", "2", "3"), all.map { it.id })
        // 无匹配返回空（空态显示「没有匹配的收藏」）。
        assertTrue(filterAndSortFavorites(items, "zzz-no-match", FavoriteSort.RECENT).isEmpty())
        assertTrue(filterAndSortFavorites(emptyList(), "", FavoriteSort.SIZE_DESC).isEmpty())
        // 原列表不被修改。
        assertEquals(listOf("1", "2", "3"), items.map { it.id })
    }

    @Test
    fun filterResultIsSortedBySelectedMode() {
        val items = listOf(
            fav("1", title = "Frieren", size = 100L, seeders = 5),
            fav("2", title = "Other Anime", size = 300L, seeders = 1),
            fav("3", title = "Beta", size = 200L, seeders = 9),
        )
        assertEquals(
            listOf("2", "3", "1"),
            filterAndSortFavorites(items, "", FavoriteSort.SIZE_DESC).map { it.id },
        )
        assertEquals(
            listOf("3", "1", "2"),
            filterAndSortFavorites(items, "", FavoriteSort.TITLE_ASC).map { it.id },
        )
        assertEquals(
            listOf("3", "1", "2"),
            filterAndSortFavorites(items, "", FavoriteSort.SEEDERS_DESC).map { it.id },
        )
        // 过滤后的子集仍按所选排序。
        assertEquals(
            listOf("2", "1"),
            filterAndSortFavorites(items, "r", FavoriteSort.SIZE_DESC).map { it.id },
        )
    }

    @Test
    fun batchCopyEmptyMessageDistinguishesEmptyFilterFromNoLinks() {
        assertEquals("当前筛选结果暂无磁力链接", batchCopyEmptyMessage(filteredIsEmpty = true))
        assertEquals("当前收藏暂无磁力链接", batchCopyEmptyMessage(filteredIsEmpty = false))
    }

    /* ============================== #9 favSort 规范化 ============================== */

    @Test
    fun favSortNormalizationMatchesFavoriteSortFromPrefForAllInputs() {
        val samples = listOf(
            null, "", "   ",
            "recent", "RECENT", " Recent ",
            "title", "TITLE", "title_asc", "TITLE_ASC",
            "size", "size_desc", "SIZE_DESC",
            "seeders", "seeders_desc", "SEEDERS_DESC",
            "newest", "favourite", "0", "最近收藏", "  Seeders ",
        )
        samples.forEach { raw ->
            assertEquals(
                "raw='$raw' 的规范化结果应与 FavoriteSort.fromPref 一致",
                FavoriteSort.fromPref(raw).prefValue,
                PrefsStore.normalizeFavSort(raw),
            )
        }
        assertEquals("recent", PrefsStore.normalizeFavSort("seeders_v2"))
    }

    @Test
    fun normalizePrefsKeepsLegacyMigrationAndNormalizesFavSort() {
        // 旧版本设置（sourcesDefaultsVersion=0、非法 favSort）：源集合升级逻辑保持，同时 favSort 规范化为 recent。
        val normalized = PrefsStore.normalizePrefs(
            AppPrefs(
                sourcesDefaultsVersion = 0,
                enabledSources = setOf("nyaa"),
                favSort = "newest",
                themeMode = ThemeMode.LIGHT,
            ),
        )
        assertEquals(DEFAULT_ALL_SOURCE_IDS, normalized.enabledSources)
        assertEquals(PrefsStore.CURRENT_SOURCES_VERSION, normalized.sourcesDefaultsVersion)
        assertEquals("recent", normalized.favSort)
        assertEquals(ThemeMode.LIGHT, normalized.themeMode)
        // 已是当前版本的合法 favSort 原样保留。
        val kept = PrefsStore.normalizePrefs(
            AppPrefs(sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION, favSort = "title"),
        )
        assertEquals("title", kept.favSort)
        // 旧 JSON 缺失 favSort 时反序列化默认 recent，规范化后仍是 recent。
        assertEquals("recent", AppPrefs().favSort)
    }

    /* ============================== #4 设置损坏检测 ============================== */

    @Test
    fun decodePrefsJsonClassifiesMissingAsHealthyDefault() {
        val missing = decodePrefsJson(null, prefsJson)
        assertTrue(missing is PrefsDecode.Missing)
        val prefs = (missing as PrefsDecode.Missing).prefs
        // 首次启动（无 key）默认值完整，且源版本已是当前版本，可正常迁移落盘。
        assertEquals(DEFAULT_ALL_SOURCE_IDS, prefs.enabledSources)
        assertEquals(PrefsStore.CURRENT_SOURCES_VERSION, prefs.sourcesDefaultsVersion)
        assertEquals("recent", prefs.favSort)
        assertTrue(decodePrefsJson("   ", prefsJson) is PrefsDecode.Missing)
    }

    @Test
    fun decodePrefsJsonDecodesValidLegacyAndUnknownFavSort() {
        val ok = decodePrefsJson("""{"themeMode":"LIGHT","favSort":"seeders","fontScale":1.5}""", prefsJson)
        assertTrue(ok is PrefsDecode.Ok)
        val decoded = (ok as PrefsDecode.Ok).prefs
        assertEquals("seeders", decoded.favSort)
        assertEquals(ThemeMode.LIGHT, decoded.themeMode)
        assertEquals(1.5f, decoded.fontScale, 0f)

        // 旧 JSON（没有 favSort）→ 默认 recent，其它字段不丢。
        val legacy = decodePrefsJson("""{"themeMode":"DARK","pureBlack":true}""", prefsJson)
        assertTrue(legacy is PrefsDecode.Ok)
        val legacyPrefs = (legacy as PrefsDecode.Ok).prefs
        assertEquals("recent", legacyPrefs.favSort)
        assertTrue(legacyPrefs.pureBlack)

        // 未知 favSort → 规范化为 recent，其余设置保持。
        val unknown = decodePrefsJson(
            """{"favSort":"newest","themeMode":"DARK","fontScale":1.25}""",
            prefsJson,
        )
        assertTrue(unknown is PrefsDecode.Ok)
        val normalized = (unknown as PrefsDecode.Ok).prefs
        assertEquals("recent", normalized.favSort)
        assertEquals(ThemeMode.DARK, normalized.themeMode)
        assertEquals(1.25f, normalized.fontScale, 0f)
    }

    @Test
    fun decodePrefsJsonReportsCorruptAndCarriesRawStringForBackup() {
        // 截断的 JSON：解码失败必须被识别为损坏（而不是静默当成默认值并允许覆盖写回）。
        val truncated = """{"themeMode":"DARK","favSort":"title","fontScale":"""
        val broken = decodePrefsJson(truncated, prefsJson)
        assertTrue(broken is PrefsDecode.Corrupt)
        // 原始串原样带出，供 PrefsStore 写入 app_prefs_json_corrupt_backup（含 favSort 等全部内容）。
        val corrupt = broken as PrefsDecode.Corrupt
        assertEquals(truncated, corrupt.raw)

        // 类型不匹配同样视为损坏。
        val wrongType = decodePrefsJson("""{"fontScale":"big","favSort":"title"}""", prefsJson)
        assertTrue(wrongType is PrefsDecode.Corrupt)
        assertEquals("""{"fontScale":"big","favSort":"title"}""", (wrongType as PrefsDecode.Corrupt).raw)

        // 根本没有 JSON 结构的脏串。
        assertTrue(decodePrefsJson("not-json-at-all", prefsJson) is PrefsDecode.Corrupt)
        // 损坏对象里的 error 可用于日志/诊断。
        assertTrue(corrupt.error.message?.isNotBlank() == true)
    }
}
