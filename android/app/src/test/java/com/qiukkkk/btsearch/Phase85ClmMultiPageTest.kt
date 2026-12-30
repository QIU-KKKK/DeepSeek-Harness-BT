package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.ClmMultiPagePolicy
import com.qiukkkk.btsearch.data.HealthProbePolicy
import com.qiukkkk.btsearch.model.BtItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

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
    fun timeoutKeepsLaterCompletedPagesInOrderAndSignalsMissingPages() = runTest {
        var cancelled = false
        val result = ClmMultiPagePolicy.fetchExtras(listOf(2, 3, 4, 5), 100L, true, { cancelled = true }) { page ->
            when (page) {
                2 -> delay(300L)
                3 -> delay(60L)
                4 -> throw IllegalStateException("HTTP 503")
                else -> delay(10L)
            }
            listOf(item("p$page"))
        }
        assertTrue(cancelled)
        assertEquals(listOf(2, 4), result.missingPages)
        assertEquals(listOf(item("p3"), item("p5")), result.rows)
        assertEquals(listOf(item("p1"), item("p3"), item("p5")),
            ClmMultiPagePolicy.mergePages(listOf(listOf(item("p1")), result.rows)))
    }

    @Test
    fun distinguishesKnownEmptyPageFromEndOfUnadvertisedPagination() = runTest {
        val pages = listOf(2, 3)
        val known = ClmMultiPagePolicy.fetchExtras(pages, 100L, true, {}) { emptyList() }
        assertEquals(pages, known.missingPages)
        val guessed = ClmMultiPagePolicy.fetchExtras(pages, 100L, false, {}) { emptyList() }
        assertTrue(guessed.missingPages.isEmpty())
        val noBudget = ClmMultiPagePolicy.fetchExtras(pages, 0L, true, {}) { error("无预算不得发起请求") }
        assertEquals(pages, noBudget.missingPages)
        assertTrue(noBudget.rows.isEmpty())
        val complete = ClmMultiPagePolicy.fetchExtras(pages, 100L, true, {}) { listOf(item("p$it")) }
        assertTrue(complete.missingPages.isEmpty())
        assertEquals(listOf(item("p2"), item("p3")), complete.rows)
    }

    @Test
    fun guessedPagesWithoutBudgetDoNotReportMissingPages() = runTest {
        val result = ClmMultiPagePolicy.fetchExtras(listOf(2, 3), 0L, false, { error("无请求可取消") }) {
            error("无预算不得发起请求")
        }
        assertTrue(result.rows.isEmpty())
        assertTrue(result.missingPages.isEmpty())
    }

    @Test
    fun guessedPagesKeepSuccessesAndIgnoreTimeoutsAndFailures() = runTest {
        suspend fun fetch(advertised: Boolean) =
            ClmMultiPagePolicy.fetchExtras(listOf(2, 3, 4), 100L, advertised, {}) { page ->
                when (page) {
                    2 -> throw IllegalStateException("HTTP 503")
                    3 -> delay(500L)
                }
                listOf(item("p$page"))
            }
        val guessed = fetch(false)
        assertEquals(listOf(item("p4")), guessed.rows)
        assertTrue(guessed.missingPages.isEmpty())
        val known = fetch(true)
        assertEquals(guessed.rows, known.rows)
        assertEquals(listOf(2, 3), known.missingPages)
    }

    @Test
    fun blockedPageMustNotQueueItsOwnCancellationBehindItself() = runBlocking {
        val signal = CountDownLatch(1)
        var interrupted = false
        val started = mutableListOf<Int>()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { single ->
            val result = withContext(single) {
                ClmMultiPagePolicy.fetchExtras(listOf(2, 3, 4), 400L, true, { signal.countDown() }) { page ->
                    started.add(page)
                    if (page == 3) interrupted = signal.await(3, TimeUnit.SECONDS)
                    listOf(item("p$page"))
                }
            }
            assertTrue("取消信号必须在阻塞页退出前抵达", interrupted)
            assertEquals(listOf(2, 3), started)
            assertEquals(listOf(item("p2")), result.rows)
            assertEquals(listOf(3, 4), result.missingPages)
        }
    }

    @Test
    fun cancelledProbeMustNotContinueToTheNextMirror() {
        val tried = mutableListOf<String>()
        val stop = CancellationException("stop")
        val result = runCatching {
            HealthProbePolicy.probeClmMirrors(listOf("first", "second")) { name ->
                tried.add(name)
                if (name == "first") throw stop
                200
            }
        }
        assertTrue(result.exceptionOrNull() === stop)
        assertEquals(listOf("first"), tried)
    }

    @Test
    fun externalCancellationDoesNotBecomePartialSuccess() = runTest {
        val result = runCatching {
            ClmMultiPagePolicy.fetchExtras(listOf(2, 3), 100L, true, {}) { page ->
                if (page == 3) throw CancellationException("cancelled")
                listOf(item("p2"))
            }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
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
            repo.contains("val maxPage = ClmMultiPagePolicy.maxPageOf(html)") &&
                repo.contains("ClmMultiPagePolicy.extraPages(maxPage)"),
        )
        assertTrue(
            "多页结果必须经 ClmMultiPagePolicy.mergePages 合并去重",
            repo.contains("extra.copy(rows = ClmMultiPagePolicy.mergePages(listOf(firstItems, extra.rows)))"),
        )
        assertTrue(repo.contains("SourceSearchResult(rows, missingPages)"))
        assertTrue(repo.contains("cancelCalls = { client.dispatcher.cancelAll() }"))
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
