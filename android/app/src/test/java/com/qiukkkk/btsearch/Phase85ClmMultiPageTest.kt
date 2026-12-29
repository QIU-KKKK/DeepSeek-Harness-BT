package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.ClmMultiPagePolicy
import com.qiukkkk.btsearch.model.BtItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 阶段 85：Android 端磁力猫多页搜索策略（纯函数 + 源码接线契约）。
 */
class Phase85ClmMultiPageTest {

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

    private fun item(id: String) = BtItem(id = id, title = "T-$id", source = "clm")

    @Test
    fun maxPageOf_readsTailPageLinkAndClampsToSiteLimit() {
        val html = """<a href="/search?word=x&sort=time&p=80">尾页</a><a href="/search?word=x&p=3">3</a>"""
        assertEquals(80, ClmMultiPagePolicy.maxPageOf(html))
        assertEquals(3, ClmMultiPagePolicy.maxPageOf("""<a href="/search?word=x&amp;p=3">3</a>"""))
        assertEquals(null, ClmMultiPagePolicy.maxPageOf("<html>no pager</html>"))
        assertEquals(null, ClmMultiPagePolicy.maxPageOf("""<a href="/search?p=1">1</a>"""))
    }

    @Test
    fun extraPages_areBoundedByPolicyAndSiteMaxPage() {
        assertEquals(listOf(2, 3, 4, 5), ClmMultiPagePolicy.extraPages(null))
        assertEquals(listOf(2, 3), ClmMultiPagePolicy.extraPages(3))
        assertEquals(listOf(2, 3, 4, 5), ClmMultiPagePolicy.extraPages(80))
        assertEquals(emptyList<Int>(), ClmMultiPagePolicy.extraPages(1))
    }

    @Test
    fun extraBudget_neverExceedsOuterSourceTimeout() {
        // 外层 SOURCE_TIMEOUT_MS = 14_000L，整次预算必须更小且留有余量
        assertTrue(ClmMultiPagePolicy.TOTAL_BUDGET_MS < 14_000L)
        assertEquals(0L, ClmMultiPagePolicy.extraBudgetMs(11_000L))
        assertEquals(0L, ClmMultiPagePolicy.extraBudgetMs(12_000L))
        assertEquals(ClmMultiPagePolicy.EXTRA_BUDGET_MS, ClmMultiPagePolicy.extraBudgetMs(0L))
        assertEquals(3_000L, ClmMultiPagePolicy.extraBudgetMs(9_000L))
    }

    @Test
    fun mergePages_preservesPageOrderAndDeduplicatesById() {
        val merged = ClmMultiPagePolicy.mergePages(
            listOf(
                listOf(item("a"), item("b")),
                listOf(item("b"), item("c")),
                emptyList(),
                listOf(item("a"), item("d")),
            )
        )
        assertEquals(listOf("a", "b", "c", "d"), merged.map { it.id })
    }

    @Test
    fun repository_wiresMultiPageClmSearch() {
        val repo = sourceFile("src/main/java/com/qiukkkk/btsearch/data/BtRepository.kt").readText(Charsets.UTF_8)
        assertTrue(
            "searchClm 必须是 suspend 以便并发抓取额外页",
            repo.contains("private suspend fun searchClm("),
        )
        assertTrue(
            "第 1 页完成后必须调用 ClmMultiPagePolicy.extraPages",
            repo.contains("ClmMultiPagePolicy.extraPages(ClmMultiPagePolicy.maxPageOf(html))"),
        )
        assertTrue(
            "多页结果必须经 ClmMultiPagePolicy.mergePages 合并去重",
            repo.contains("ClmMultiPagePolicy.mergePages(listOf(firstItems, extraItems))"),
        )
        assertTrue(
            "额外页必须使用独立预算 fetchClmExtraPages",
            repo.contains("private suspend fun fetchClmExtraPages("),
        )
        assertTrue(
            "额外页预算必须由 ClmMultiPagePolicy.extraBudgetMs 决定",
            repo.contains("ClmMultiPagePolicy.extraBudgetMs("),
        )
        assertTrue(
            "取消异常必须原样抛出，不得被多页兜底吞掉",
            repo.contains("catch (e: CancellationException)") && repo.contains("throw e"),
        )
        // 既有契约：分发分支字面量保持不变（EztvMatcherTest 断言）
        assertTrue(repo.contains("\"clm\" -> searchClm(client, q, mode, mirrors)"))
    }
}
