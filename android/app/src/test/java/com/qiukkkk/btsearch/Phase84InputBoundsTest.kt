package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.SearchInputPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 84：Android 端搜索输入边界规范化（与桌面端 server.py / 插件端 index.js 阶段 82/83 对齐）。
 */
class Phase84InputBoundsTest {

    private fun sourceFile(relative: String): File {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("bt-search-android/app/$relative"),
            File("../app/$relative"),
            File("../bt-search-android/app/$relative"),
            File(System.getProperty("user.dir") ?: ".", relative),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到源文件 $relative（cwd=${File(".").absolutePath}）")
    }

    @Test
    fun normalizeQuery_capsAt200CharsAndStripsControlChars() {
        assertEquals(200, SearchInputPolicy.MAX_QUERY_LENGTH)

        val longQuery = "   " + "a".repeat(260) + "   "
        val normalized = SearchInputPolicy.normalizeQuery(longQuery)
        assertEquals(200, normalized.length)
        assertEquals("a".repeat(200), normalized)

        val withControls = "\u0000  hello\r\nworld\t\u0007\u007F  "
        assertEquals("hello  world", SearchInputPolicy.normalizeQuery(withControls))

        assertEquals("", SearchInputPolicy.normalizeQuery(null))
        assertEquals("", SearchInputPolicy.normalizeQuery("   \r\n\t\u0000  "))

        val trailingSpaceAtBoundary = "b".repeat(199) + "   extra"
        assertEquals("b".repeat(199), SearchInputPolicy.normalizeQuery(trailingSpaceAtBoundary))
    }

    @Test
    fun normalizeQueryInput_preservesTypingTrailingSpaceButCapsAndStripsControlChars() {
        assertEquals("hello ", SearchInputPolicy.normalizeQueryInput("hello "))
        assertEquals("hello world", SearchInputPolicy.normalizeQueryInput("hello\nworld\u0000"))
        assertEquals(200, SearchInputPolicy.normalizeQueryInput("x".repeat(250)).length)
    }

    @Test
    fun normalizeSource_trimsLowercasesAndFallsBackToAll() {
        val valid = setOf("nyaa", "clm", "dmhy")
        assertEquals("nyaa", SearchInputPolicy.normalizeSourceId("  NYAA  "))
        assertEquals("", SearchInputPolicy.normalizeSourceId("   "))
        assertEquals("", SearchInputPolicy.normalizeSourceId(null))

        assertEquals("nyaa", SearchInputPolicy.normalizeTargetSource(" NYAA ", valid))
        assertEquals("all", SearchInputPolicy.normalizeTargetSource("   ", valid))
        assertEquals("all", SearchInputPolicy.normalizeTargetSource(null, valid))
        assertEquals("all", SearchInputPolicy.normalizeTargetSource("unknown_src", valid))
        assertEquals("all", SearchInputPolicy.normalizeTargetSource(" ALL ", valid))
        assertEquals("multi", SearchInputPolicy.normalizeTargetSource(" MULTI ", valid))
    }

    @Test
    fun viewModelAndRepository_wireSearchInputPolicy() {
        val vm = sourceFile("src/main/java/com/qiukkkk/btsearch/vm/MainViewModel.kt").readText(Charsets.UTF_8)
        assertTrue(
            "onQueryChange 必须调用 SearchInputPolicy.normalizeQueryInput",
            vm.contains("SearchInputPolicy.normalizeQueryInput(v)"),
        )
        assertTrue(
            "startSearch 必须调用 SearchInputPolicy.normalizeQuery",
            vm.contains("SearchInputPolicy.normalizeQuery(kwOverride ?: s.query)"),
        )
        assertTrue(
            "startSearch 必须调用 SearchInputPolicy.normalizeTargetSource",
            vm.contains("SearchInputPolicy.normalizeTargetSource(sourceOverride ?: s.selectedSource, validSourceIds)"),
        )
        assertTrue(
            "restartForCurrentQuery 必须调用 SearchInputPolicy.normalizeQuery",
            vm.contains("SearchInputPolicy.normalizeQuery(s.activeQuery)"),
        )
        assertTrue(
            "addHistoryInternal 必须调用 SearchInputPolicy.normalizeQuery",
            vm.contains("SearchInputPolicy.normalizeQuery(keyword)"),
        )

        val repo = sourceFile("src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)
        assertTrue(
            "BtRepository.searchSource 必须调用 SearchInputPolicy.normalizeQuery",
            repo.contains("SearchInputPolicy.normalizeQuery(query)"),
        )
        assertTrue(
            "BtRepository.searchSource 必须调用 SearchInputPolicy.normalizeSourceId",
            repo.contains("SearchInputPolicy.normalizeSourceId(sourceId)"),
        )
        assertTrue(
            "BtRepository.searchSource 必须按 normalizedSourceId 分发",
            repo.contains("when (normalizedSourceId)"),
        )
    }
}
