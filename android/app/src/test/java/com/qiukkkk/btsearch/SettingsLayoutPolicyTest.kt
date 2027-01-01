package com.qiukkkk.btsearch

import androidx.compose.ui.unit.dp
import com.qiukkkk.btsearch.data.PrefsDecode
import com.qiukkkk.btsearch.data.decodePrefsJson
import com.qiukkkk.btsearch.data.prefsJson
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.CardDensity
import com.qiukkkk.btsearch.model.LayoutPage
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.ui.screens.BrowseBars
import com.qiukkkk.btsearch.ui.screens.SettingsHorizontalPadding
import com.qiukkkk.btsearch.ui.screens.SettingsListKeys
import com.qiukkkk.btsearch.ui.screens.SettingsVerticalPadding
import com.qiukkkk.btsearch.ui.screens.settingsListBottomPadding
import com.qiukkkk.btsearch.ui.screens.withAppearanceDefaults
import com.qiukkkk.btsearch.vm.UiState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 设置页虚拟化、两页布局偏好、宽度策略及列表/网格 UI 连接契约。
 *
 * - 大分组（标题 / 外观 / 来源卡片头 / 来源卡片尾段 / 数据与关于）顺序固定、key 唯一；
 * - 每个来源行由来源 id 派生自己的稳定 key，不与分组 key 冲突，顺序与 ALL_SOURCES 一致；
 * - 底部 contentPadding 始终等于「垂直基础留白 + 动态胶囊留白（LocalBottomBarClearance）」，
 *   胶囊在大字体下变高时最后一项仍可滚到导航栏上方。
 */
class SettingsLayoutPolicyTest {

    private fun screen(name: String): String {
        val path = "app/src/main/java/com/qiukkkk/btsearch/ui/screens/$name.kt"
        return listOf(File(path), File("../$path"), File("bt-search-android/$path"))
            .first { it.isFile }.readText()
    }

    @Test
    fun browsingDefaultsAreOptInAndPersisted() {
        val json = prefsJson.encodeToJsonElement(AppPrefs()).jsonObject
        assertEquals("缺少自动收起开关", JsonPrimitive(false), json["autoHideBars"])
        assertEquals("缺少默认折叠筛选栏开关", JsonPrimitive(false), json["collapseFiltersByDefault"])
        assertEquals(JsonPrimitive("DATE"), json["defaultSort"])
        assertEquals(JsonPrimitive("DESC"), json["defaultOrder"])
    }

    @Test
    fun browsingControlsHaveAnExplicitRestoreAction() {
        val settings = screen("SettingsScreen")
        for (label in listOf("浏览习惯", "下滑自动收起顶/底栏", "默认折叠筛选栏", "默认搜索排序")) {
            assertTrue("缺少 $label", settings.contains(label))
        }
        assertTrue("缺少可见恢复键", screen("BtSearchApp").contains("恢复工具栏"))
        assertTrue("缺少筛选栏展开入口", screen("SearchScreen").contains("展开筛选栏"))
    }

    @Test
    fun changingDefaultSortMustNotReorderCurrentResults() {
        val vm = screen("../../vm/MainViewModel")
        val update = vm.substringAfter("fun updatePrefs(").substringBefore("private fun schedulePrefsRestartIfNeeded")
        assertTrue("默认排序只对新搜索生效", !update.contains("sortField = newPrefs.defaultSort"))
        assertTrue("默认方向不重排当前搜索", !update.contains("sortOrder = newPrefs.defaultOrder"))
        assertTrue(!update.contains("newPrefs.defaultSort") && !update.contains("newPrefs.defaultOrder"))
        assertTrue(update.contains("if (enabledChanged)") && update.contains("s.copy(prefs = newPrefs)"))
        val toggle = vm.substringAfter("fun toggleFilterBar()").substringBefore("fun setSort(")
        assertTrue(toggle.contains("it.copy(filtersCollapsed = !it.filtersCollapsed)"))
        assertTrue(!toggle.contains("rebuild(") && !toggle.contains("Search("))
        assertEquals(2, vm.split("cur.forSearchSubmission(setQueryField)").size - 1)
        val submit = vm.substringAfter("fun startSearch(").substringBefore("private fun restartForCurrentQuery(")
        val restart = vm.substringAfter("private fun restartForCurrentQuery(").substringBefore("private fun launchSearch(")
        val refresh = vm.substringAfter("fun refreshCurrentSearch(").substringBefore("fun clearSecondaryFilters(")
        assertTrue(submit.contains("setQueryField = true"))
        assertTrue(restart.contains("setQueryField = false"))
        assertTrue(refresh.contains("restartForCurrentQuery()"))
    }

    @Test
    fun legacyBrowsingPrefsAndAppearanceResetLeaveEachOtherAlone() {
        val legacy = decode("""{"glassFrostPercent":37,"defaultSort":"NAME","defaultOrder":"ASC","favoritesGrid":true}""")
        assertTrue(!legacy.autoHideBars && !legacy.collapseFiltersByDefault)
        for (hide in listOf(true, false)) for (fold in listOf(true, false)) {
            val prefs = legacy.copy(autoHideBars = hide, collapseFiltersByDefault = fold)
            assertEquals(prefs, decode(prefsJson.encodeToString(prefs)))
            assertEquals(prefs.copy(glassFrostPercent = 50), prefs.withAppearanceDefaults())
        }
        val badEnum = decode("""{"defaultSort":"unknown","defaultOrder":"unknown","autoHideBars":true}""")
        assertEquals(SortField.DATE, badEnum.defaultSort)
        assertEquals(SortOrder.DESC, badEnum.defaultOrder)
        assertTrue(badEnum.autoHideBars)
    }

    @Test
    fun explicitSearchAppliesOrderAndFiltersEvenForSameWordWhileRefreshPreservesOverrides() {
        val item = BtItem("1", "测试条目", "local")
        val active = UiState(
            query = "待提交", activeQuery = "旧词", hasSearched = true,
            selectedSources = setOf("clm"), sortField = SortField.SIZE, sortOrder = SortOrder.ASC,
            filterText = "保留", selectedKeys = setOf(item.canonicalKey()), visibleItems = listOf(item),
            pendingNewCount = 2, filtersCollapsed = true,
        )
        for (field in SortField.entries) for (order in SortOrder.entries) for (fold in listOf(false, true)) {
            val prefs = active.prefs.copy(defaultSort = field, defaultOrder = order, collapseFiltersByDefault = fold)
            val current = active.copy(prefs = prefs)
            val sameWord = current.copy(query = current.activeQuery)
            for (before in listOf(current, sameWord, current.clearedForHome())) {
                assertTrue(before === before.forSearchSubmission(setQueryField = false))
                assertEquals(
                    before.copy(sortField = field, sortOrder = order, filtersCollapsed = fold),
                    before.forSearchSubmission(setQueryField = true),
                )
            }
        }
    }

    @Test
    fun automaticBarsAreDisabledDuringSelectionTypingAndAccessibleNavigation() {
        for (bits in 0 until 32) {
            val allow = BrowseBars.allowed(
                optIn = bits and 1 != 0,
                hasContent = bits and 2 != 0,
                ime = bits and 4 != 0,
                selecting = bits and 8 != 0,
                assistive = bits and 16 != 0,
            )
            assertEquals(bits == 3, allow)
            val bars = BrowseBars(allow)
            bars.scroll(-400f)
            assertEquals(allow, bars.hidden)
            bars.restore()
            assertTrue(!bars.hidden)
        }
    }

    @Test
    fun automaticBarsUseDirectionThresholdsAndDoNotAccumulateSmallSeparateDrags() {
        val bars = BrowseBars(true)
        repeat(3) {
            bars.scroll(-39f)
            bars.endGesture()
            assertTrue(!bars.hidden)
        }
        bars.scroll(Float.NaN)
        bars.scroll(Float.NEGATIVE_INFINITY)
        bars.scroll(-24f)
        bars.scroll(3f)
        bars.scroll(-18f)
        assertTrue(!bars.hidden)
        bars.scroll(-1f)
        assertTrue(bars.hidden)
        bars.scroll(-400f)
        bars.scroll(15f)
        assertTrue(bars.hidden)
        bars.scroll(1f)
        assertTrue(!bars.hidden)
        bars.scroll(-16f)
        bars.restore()
        bars.scroll(-24f)
        assertTrue(!bars.hidden)
    }

    @Test
    fun bothPagesObserveOnlyUserScrollAndExposeAccessibleRestoreControls() {
        val root = screen("BtSearchApp")
        assertTrue(root.contains("source == NestedScrollSource.UserInput"))
        assertTrue(root.contains("bars.scroll(consumed.y / density)"))
        assertTrue(root.contains("if (atTop) bars.restore()"))
        assertTrue(root.contains("TouchExplorationStateChangeListener") && root.contains("InputMode.Keyboard"))
        assertTrue(root.contains("!multiSelect && !imeVisible && !bars.hidden"))
        assertTrue(root.contains("if (bars.hidden)") && root.contains("onClick = bars::restore"))
        assertTrue(root.contains("EnterTransition.None") && root.contains("ExitTransition.None"))
        for (name in listOf("SearchScreen", "FavoritesScreen")) {
            val page = screen(name)
            assertTrue(page.contains(".browseScroll("))
            assertTrue(page.contains("BrowseTopBar(") && page.contains("!bars.hidden"))
        }
        val search = screen("SearchScreen")
        assertTrue(search.contains("if (!state.filtersCollapsed)"))
        assertTrue(search.contains("onToggleFilterBar = viewModel::toggleFilterBar"))
        assertTrue(search.contains("onOpenFilters = { showFilterSheet = true }"))
        assertTrue(search.contains("折叠筛选栏") && search.contains("展开筛选栏"))
    }

    @Test
    fun perPageLayoutIsPersistedAsListWithTwoColumnPreferenceByDefault() {
        val json = prefsJson.encodeToJsonElement(AppPrefs()).jsonObject
        for (page in listOf("search", "favorites")) {
            assertEquals("$page 缺少独立布局开关", JsonPrimitive(false), json["${page}Grid"])
            assertEquals("$page 缺少独立列数", JsonPrimitive(2), json["${page}GridColumns"])
        }
    }

    @Test
    fun settingsAndBothPagesExposeIndependentLayouts() {
        val settings = screen("SettingsScreen")
        assertTrue("设置页缺少页面布局", settings.contains("页面布局"))
        assertTrue(settings.contains("page.setGrid(it, true)") && settings.contains("page.setGrid(it, false)"))
        assertTrue(settings.contains("page.setColumns(it, count)"))
        assertTrue(settings.contains("actual < preferred") && settings.contains("groupLabel = page.label"))
        for (name in listOf("SearchScreen", "FavoritesScreen")) {
            val source = screen(name)
            val page = if (name == "SearchScreen") "SEARCH" else "FAVORITES"
            assertTrue("$name 缺少按项复用的网格", source.contains("LazyVerticalGrid("))
            assertTrue(source.contains("val page = LayoutPage.$page"))
            assertTrue(source.contains("page.visibleColumns(state.prefs, maxWidth.value,"))
            assertTrue(source.contains("GridCells.Fixed(columns)"))
            assertTrue(source.contains("val listState = rememberLazyGridState()"))
            assertTrue(source.contains("ResourceGridCard("))
        }
    }

    private fun decode(raw: String) = (decodePrefsJson(raw) as PrefsDecode.Ok).prefs

    @Test
    fun legacyFrostAndDensitySurviveIndependentGridEditsAndColdRead() {
        val original = decode("""{"glassFrostPercent":37,"cardDensity":"COMPACT","favSort":"size"}""")
        assertEquals(37, original.glassFrostPercent)
        assertEquals(CardDensity.COMPACT, original.cardDensity)
        for (page in LayoutPage.entries) {
            assertTrue(!page.usesGrid(original))
            assertEquals(2, page.preferredColumns(original))
            assertEquals(1, page.visibleColumns(original, 1200f, 1f))
            assertEquals(2, page.visibleColumns(page.setGrid(original, true), 1200f, 1f))
        }
        val search = LayoutPage.SEARCH
        val favorites = LayoutPage.FAVORITES
        val searchOnly = search.setColumns(search.setGrid(original, true), 5)
        assertEquals(original.copy(searchGrid = true, searchGridColumns = 5), searchOnly)
        val both = favorites.setColumns(favorites.setGrid(searchOnly, true), 3)
        val hidden = search.setGrid(both, false)
        assertEquals(searchOnly.copy(searchGrid = false, favoritesGrid = true, favoritesGridColumns = 3), hidden)
        val reopened = decode(prefsJson.encodeToString(hidden))
        assertEquals(hidden, reopened)
        assertEquals(both, search.setGrid(reopened, true))
        assertEquals(both.copy(glassFrostPercent = 50), both.withAppearanceDefaults())
        assertEquals(5, search.preferredColumns(both.copy(cardDensity = CardDensity.COMFORTABLE)))
    }

    @Test
    fun invalidColumnCountsRepairOnlyTheirOwnPreference() {
        for (value in listOf(Int.MIN_VALUE, -1, 0, 1, 6, Int.MAX_VALUE)) {
            val prefs = decode("""{"searchGrid":true,"searchGridColumns":$value,"favoritesGridColumns":4,"glassFrostPercent":37}""")
            assertTrue(prefs.searchGrid && !prefs.favoritesGrid)
            assertEquals(2, prefs.searchGridColumns)
            assertEquals(4, prefs.favoritesGridColumns)
            assertEquals(37, prefs.glassFrostPercent)
            val swapped = decode(prefsJson.encodeToString(prefs.copy(searchGridColumns = 3, favoritesGridColumns = value)))
            assertEquals(prefs.copy(searchGridColumns = 3, favoritesGridColumns = 2), swapped)
            assertEquals(swapped, LayoutPage.FAVORITES.setColumns(swapped, value))
        }
    }

    @Test
    fun exactWidthBoundariesAndFontScaleOnlyChangeRenderedColumns() {
        val prefs = AppPrefs(searchGrid = true, searchGridColumns = 5, favoritesGrid = true, favoritesGridColumns = 5)
        for (page in LayoutPage.entries) {
            fun columns(width: Float, scale: Float = 1f) = page.visibleColumns(prefs, width, scale)
            for (width in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f, 320f, 351.99f)) {
                assertEquals(1, columns(width))
            }
            for ((width, count) in listOf(352f to 2, 520f to 3, 688f to 4, 856f to 5)) {
                assertEquals(count - 1, columns(width - 1))
                assertEquals(count, columns(width))
            }
            assertEquals(2, columns(390f, 1.25f))
            assertEquals(1, columns(390f, 2f))
            assertEquals(1, columns(390f, Float.NaN))
            assertEquals(2, columns(496f, 2f))
            assertEquals(5, columns(1400f, 2f))
            assertEquals(5, page.preferredColumns(prefs))
        }
    }

    @Test
    fun widthNeverExceedsPreferenceOrSqueezesTheThreeTouchTargets() {
        for (page in LayoutPage.entries) for (preferred in 2..5) {
            val prefs = page.setColumns(page.setGrid(AppPrefs(), true), preferred)
            for (scale in listOf(0.85f, 1f, 1.25f, 1.5f, 1.75f, 2f)) {
                var previous = 1
                for (width in 240..1400) {
                    val count = page.visibleColumns(prefs, width.toFloat(), scale)
                    assertTrue(count in previous..preferred)
                    if (count > 1) {
                        val available = width - 2 * LayoutPage.SIDE_DP - (count - 1) * LayoutPage.GAP_DP
                        assertTrue(available >= count * (3 * 48 + 2 * 4))
                    }
                    previous = count
                }
                assertEquals(preferred, previous)
            }
        }
    }

    @Test
    fun gridKeepsStableItemKeysFullWidthStatesAndBottomClearance() {
        val search = screen("SearchScreen")
        assertTrue(search.contains("key = { idx, _ -> visibleKeys[idx] }"))
        assertTrue(search.contains("batchIslandClearance else bottomBarClearance"))
        assertTrue(search.contains("bottom = bottomPad"))
        assertTrue(!search.substringAfter("val filterSignature = remember(")
            .substringBefore("var appliedFilterSignature").contains("state.prefs"))
        val favorites = screen("FavoritesScreen")
        assertTrue(favorites.contains("key = { idx, _ -> favoriteKeys[idx] }"))
        assertTrue(favorites.contains("favoritesScrollSignature(sortMode, normalizedQuery)"))
        assertTrue(favorites.contains("state = if (isFiltering) filteringState else listState"))
        assertTrue(favorites.contains("bottom = bottomBarClearance + 4.dp"))
        for (key in listOf("fav-header", "fav-computing", "fav-empty")) {
            assertTrue(favorites.contains("item(key = \"$key\", span = { GridItemSpan(maxLineSpan) }"))
        }
    }

    @Test
    fun gridSupportsBatchSelectionReadProtectionAndOriginalFavoriteActions() {
        val search = screen("SearchScreen")
        val card = search.substringAfter("internal fun ResourceGridCard(").substringBefore("private fun ResultItemRow(")
        assertTrue(search.contains("onToggleSelection = { viewModel.toggleSelect(key) }"))
        assertTrue(card.contains("if (inMultiSelect && onToggleSelection != null) onToggleSelection else onDetails"))
        assertTrue(card.contains("onLongClick = onToggleSelection"))
        assertTrue(card.contains("resultSelectionSemantics(inMultiSelect, isSelected)"))
        assertTrue(card.contains("enabled = favoritesReady") && card.contains("enabled = canCopy"))
        assertTrue(card.contains("查看详情与更多操作") && card.contains("复制磁力"))
        val favorite = screen("FavoritesScreen").substringAfter("private fun FavoriteItemCard(")
            .substringBefore("val corner = LocalCornerStyle")
        for (action in listOf("onOpenMagnet", "onCopyMagnet", "onShare", "onCopyHash", "onCopyTitle")) {
            assertTrue(favorite.contains("$action = $action"))
        }
        assertTrue(favorite.contains("onToggleFavorite = onRemove"))
        assertTrue(favorite.contains("href = null") && favorite.contains("onOpenUrl = { onOpenTorrent() }"))
        assertTrue(favorite.contains("favoritePeerDisplay(item)"))
    }

    @Test
    fun sectionKeysAreUniqueAndStayInVisualOrder() {
        val keys = SettingsListKeys.sectionKeys
        // 顺序即页面从上到下的视觉分组顺序：标题 → 外观 → 来源卡片头 → 来源卡片尾段 → 数据与关于。
        assertEquals(
            listOf(
                "settings_title",
                "settings_appearance",
                "settings_sources_header",
                "settings_network_footer",
                "settings_about",
            ),
            keys,
        )
        // 稳定 key：不能有重复（重复会让 LazyColumn 直接抛异常 / 状态错位）。
        assertEquals("分组 key 必须唯一", keys.size, keys.distinct().size)
        // 来源卡片头在尾段之前，来源行 items 插在二者之间，保证卡片视觉连续。
        assertTrue(keys.indexOf(SettingsListKeys.SOURCE_HEADER) < keys.indexOf(SettingsListKeys.NETWORK_FOOTER))
        assertEquals(SettingsListKeys.TITLE, keys.first())
        assertEquals(SettingsListKeys.ABOUT, keys.last())
    }

    @Test
    fun everySourceRowGetsItsOwnStableKey() {
        val rowKeys = ALL_SOURCES.map { SettingsListKeys.sourceRow(it.id) }
        // 每个来源一行、各自独立 item：key 数量 = 来源数量且互不重复（来源 id 重复会在 LazyColumn 崩溃）。
        assertEquals("来源行 key 数量应与来源数量一致", ALL_SOURCES.size, rowKeys.size)
        assertEquals("来源行 key 必须唯一", rowKeys.size, rowKeys.distinct().size)
        // 稳定派生：同一个 id 每次得到同一个 key（scroll/saveable 状态恢复依赖它）。
        ALL_SOURCES.forEach { src ->
            assertEquals("settings_source_${src.id}", SettingsListKeys.sourceRow(src.id))
            assertEquals(SettingsListKeys.sourceRow(src.id), SettingsListKeys.sourceRow(src.id))
        }
        // 顺序与 ALL_SOURCES 声明顺序一致（来源行 items 直接使用 ALL_SOURCES）。
        assertEquals(ALL_SOURCES.map { SettingsListKeys.sourceRow(it.id) }, rowKeys)
    }

    @Test
    fun sourceRowKeysNeverCollideWithSectionKeys() {
        val sectionKeys = SettingsListKeys.sectionKeys.toSet()
        ALL_SOURCES.forEach { src ->
            val rowKey = SettingsListKeys.sourceRow(src.id)
            assertTrue("来源行 key $rowKey 与分组 key 冲突", rowKey !in sectionKeys)
        }
        // 来源行前缀必须与每个分组 key 不同，否则未来改名时可能出现碰撞。
        SettingsListKeys.sectionKeys.forEach { key ->
            assertNotEquals(SettingsListKeys.SOURCE_ROW_PREFIX, key)
            assertTrue(
                "分组 key $key 不应以来源行前缀开头",
                !key.startsWith(SettingsListKeys.SOURCE_ROW_PREFIX),
            )
        }
    }

    @Test
    fun bottomContentPaddingAlwaysIncludesDynamicBarClearance() {
        // 阶段 10 保留动态底部 clearance：contentPadding.bottom = 14dp + LocalBottomBarClearance。
        // 1.0x 基准 74dp 胶囊留白 → 88dp；大字体胶囊变高（例如 150dp / 200dp）时留白线性增长。
        val base = settingsListBottomPadding(74.dp)
        assertEquals(SettingsVerticalPadding.value + 74f, base.value, 1e-4f)
        assertEquals(88f, base.value, 1e-4f)
        assertEquals(164f, settingsListBottomPadding(150.dp).value, 1e-4f)
        assertEquals(214f, settingsListBottomPadding(200.dp).value, 1e-4f)
        // 单调递增：胶囊每增高 1dp，底部留白精确增加 1dp，不会被写死的常量取代。
        val offsets = listOf(0f, 1f, 12f, 26f, 40f, 100f)
        offsets.forEach { delta ->
            assertEquals(
                base.value + delta,
                settingsListBottomPadding((74f + delta).dp).value,
                1e-4f,
            )
        }
        assertTrue(settingsListBottomPadding(150.dp) > base)
        // 左右/顶部 contentPadding 保持 16dp / 14dp 的原有视觉边距。
        assertEquals(16f, SettingsHorizontalPadding.value, 1e-4f)
        assertEquals(14f, SettingsVerticalPadding.value, 1e-4f)
    }
}
