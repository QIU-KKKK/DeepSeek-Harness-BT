package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.NetworkPolicy
import com.qiukkkk.btsearch.data.PrefsStore
import com.qiukkkk.btsearch.model.ALL_SOURCES
import com.qiukkkk.btsearch.model.AppPrefs
import com.qiukkkk.btsearch.model.DEFAULT_ALL_SOURCE_IDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 74：BTDig 搜索源彻底移除后的 Android 回归。
 *
 * - 来源注册表/默认启用集合为 21 个来源且不含 btdig；
 * - 旧偏好中的 btdig 会被 normalizePrefs 清洗，若清洗后为空则回退默认全选；
 * - BtRepository / NetworkPolicy / MainViewModel 不再保留 BTDig 相关分支、预算与文案；
 * - 任意来源的 429 都使用统一限流文案。
 */
class BtDigRemovalTest {

    private fun sourceCandidates(relative: String): List<File> = listOf(
        File(relative),
        File("bt-search-android/$relative"),
        File("../$relative"),
        File("../bt-search-android/$relative"),
        File(System.getProperty("user.dir") ?: ".", relative),
    )

    private fun mainSource(name: String): String =
        sourceCandidates("app/src/main/java/com/qiukkkk/btsearch/$name")
            .firstOrNull { it.isFile }
            ?.readText(Charsets.UTF_8)
            ?: error("找不到主源码 $name")

    @Test
    fun allSources_excludeBtDig_andCountIs21() {
        assertEquals(21, ALL_SOURCES.size)
        assertEquals(21, DEFAULT_ALL_SOURCE_IDS.size)
        assertFalse(
            "来源注册表不得再出现 BTDig",
            ALL_SOURCES.any { it.id.equals("btdig", ignoreCase = true) || it.label.contains("BTDig", ignoreCase = true) },
        )
        assertFalse("默认启用集合不得再包含 btdig", DEFAULT_ALL_SOURCE_IDS.contains("btdig"))
        assertTrue(ALL_SOURCES.map { it.id }.containsAll(listOf("animes", "nyaa", "tpb", "clm", "knaben", "acgnx", "btdig").filter { it != "btdig" }))
        assertEquals(ALL_SOURCES.size, ALL_SOURCES.map { it.id }.toSet().size)
    }

    @Test
    fun normalizePrefs_dropsRemovedBtDig_andFallsBackToDefaultsWhenNothingValidRemains() {
        val mixed = PrefsStore.normalizePrefs(
            AppPrefs(
                enabledSources = setOf("btdig", "nyaa"),
                sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION,
            ),
        )
        assertEquals(setOf("nyaa"), mixed.enabledSources)
        assertFalse(mixed.enabledSources.contains("btdig"))

        val onlyRemoved = PrefsStore.normalizePrefs(
            AppPrefs(
                enabledSources = setOf("btdig"),
                sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION,
            ),
        )
        assertEquals(DEFAULT_ALL_SOURCE_IDS, onlyRemoved.enabledSources)
        assertEquals(21, onlyRemoved.enabledSources.size)

        val noneChosen = PrefsStore.normalizePrefs(
            AppPrefs(
                enabledSources = emptySet(),
                sourcesDefaultsVersion = PrefsStore.CURRENT_SOURCES_VERSION,
            ),
        )
        assertTrue("用户主动全不选应保持为空选择", noneChosen.enabledSources.isEmpty())
    }

    @Test
    fun legacyPrefsMigration_usesAll21Sources() {
        val migrated = PrefsStore.normalizePrefs(
            AppPrefs(enabledSources = setOf("animes", "nyaa"), sourcesDefaultsVersion = 0),
        )
        assertEquals(DEFAULT_ALL_SOURCE_IDS, migrated.enabledSources)
        assertEquals(21, migrated.enabledSources.size)
        assertEquals(PrefsStore.CURRENT_SOURCES_VERSION, migrated.sourcesDefaultsVersion)
    }

    @Test
    fun sourcesAndPolicies_noLongerContainBtDigBranches() {
        val forbiddenByFile = mapOf(
            "model/Models.kt" to listOf("btdig", "BTDig"),
            "data/BtRepository.kt" to listOf("btdig", "Btdig", "BTDig", "SearchBudgetPolicy", "SourceChallenges"),
            "data/NetworkPolicy.kt" to listOf("btdig", "BTDig", "BTDIG_RATE_LIMIT_MESSAGE", "SourceChallenges"),
            "vm/MainViewModel.kt" to listOf("SearchBudgetPolicy", "btdig", "BTDig"),
        )
        for ((name, forbidden) in forbiddenByFile) {
            val text = mainSource(name)
            for (needle in forbidden) {
                assertFalse("$name 不应再包含 $needle", text.contains(needle))
            }
        }
        for (deleted in listOf("BtdigParser.kt", "BtdigRoute.kt", "BtdigSearch.kt", "SourceChallenges.kt", "SearchBudgetPolicy.kt")) {
            assertTrue(
                "BTDig 专属文件应已删除：$deleted",
                sourceCandidates("app/src/main/java/com/qiukkkk/btsearch/data/$deleted").none { it.isFile },
            )
        }
    }

    @Test
    fun networkPolicy_usesGenericRateLimitWording_forAny429() {
        assertEquals(NetworkPolicy.RATE_LIMIT_MESSAGE, NetworkPolicy.friendlyMessage("btdig HTTP 429"))
        assertEquals(NetworkPolicy.RATE_LIMIT_MESSAGE, NetworkPolicy.friendlyMessage("BTDig 触发限流（429），请稍后重试"))
        assertEquals(NetworkPolicy.RATE_LIMIT_MESSAGE, NetworkPolicy.friendlyMessage("HTTP 429 Too Many Requests"))
        assertEquals(NetworkPolicy.RATE_LIMIT_MESSAGE, NetworkPolicy.friendlyExceptionMessage(IllegalStateException("btdig HTTP 429")))
        assertEquals(
            "BitSearch 返回异常页面",
            NetworkPolicy.friendlyExceptionMessage(IllegalStateException("BitSearch 返回异常页面")),
        )
    }
}
