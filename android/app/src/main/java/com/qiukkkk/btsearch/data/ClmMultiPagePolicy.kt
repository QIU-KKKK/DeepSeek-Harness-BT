package com.qiukkkk.btsearch.data

import com.qiukkkk.btsearch.model.BtItem
import com.qiukkkk.btsearch.model.SourceSearchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * 阶段 85：Android 端磁力猫（CLM）多页搜索策略。
 *
 * 背景：桌面端 server.py 与插件端 sources.js 均按站点页码窗口抓取多页（每页 12 条），
 * 而 Android 端此前只抓第 1 页，导致「磁力猫」在 Android 上最多只有 12 条结果。
 *
 * 约束：MainViewModel 以 `withTimeoutOrNull(SOURCE_TIMEOUT_MS = 14_000L)` 包裹整次
 * `searchSource()` 调用，超时会让该来源整体失败并丢掉已到达的第 1 页结果。因此多页抓取必须
 * 满足：
 * - 只在第 1 页完成后、且距离整次调用开始仍有余量时才发起；
 * - 额外页有独立总预算（[EXTRA_BUDGET_MS]）并受整次调用预算（[TOTAL_BUDGET_MS]）约束；
 * - 预算耗尽时保留已完成的页（按页码顺序），不再等待慢页；
 * - 单页失败只丢该页，不影响其它页与第 1 页。
 */
object ClmMultiPagePolicy {
    /** 第 1 页之外最多追加抓取的站点页数（4 页 = 48 条）。 */
    const val EXTRA_PAGES = 4

    /** 额外页最大并发数（站点单页 12 条，4 路并发与桌面/插件端一致）。 */
    const val PAGE_PARALLEL = 4

    /** 额外页自身的总预算（毫秒）。 */
    const val EXTRA_BUDGET_MS = 6_000L

    /** 整次 CLM 搜索允许占用的预算（毫秒），必须小于外层 SOURCE_TIMEOUT_MS = 14_000L。 */
    const val TOTAL_BUDGET_MS = 12_000L

    /** 发起额外页所需的最小剩余预算（毫秒），不足则直接只返回第 1 页。 */
    const val MIN_REMAINING_MS = 1_500L

    /** 站点页码上限（实测 p=80 为最后一页）。 */
    const val MAX_SITE_PAGE = 80

    private val PAGE_LINK_RE = Regex("""[?&](?:amp;)?p=(\d+)""")

    /** 从列表页 HTML 解析站点最大页码（尾页链接）；无法解析时返回 null。 */
    fun maxPageOf(html: String): Int? {
        var max = 0
        for (m in PAGE_LINK_RE.findAll(html)) {
            val n = m.groupValues[1].toIntOrNull() ?: continue
            if (n > max) max = n
        }
        return if (max >= 2) minOf(max, MAX_SITE_PAGE) else null
    }

    /** 需要追加抓取的页码（2..N），N 受站点最大页码与 [EXTRA_PAGES] 限制。 */
    fun extraPages(maxPage: Int?): List<Int> {
        val last = if (maxPage == null) 1 + EXTRA_PAGES else minOf(1 + EXTRA_PAGES, maxPage)
        if (last < 2) return emptyList()
        return (2..last).toList()
    }

    /** 额外页可用预算：取自身预算与整次调用剩余预算中的较小值；不足最小阈值时返回 0。 */
    fun extraBudgetMs(elapsedMs: Long): Long {
        val remaining = TOTAL_BUDGET_MS - elapsedMs
        if (remaining < MIN_REMAINING_MS) return 0L
        return minOf(EXTRA_BUDGET_MS, remaining)
    }

    /** 每页完成即记录，不按页序阻塞等待。超时只结束额外页，外部取消则继续向上传播。 */
    internal suspend fun fetchExtras(
        pages: List<Int>,
        budgetMs: Long,
        advertised: Boolean,
        cancelCalls: () -> Unit,
        fetch: suspend CoroutineContext.(Int) -> List<BtItem>,
    ): SourceSearchResult {
        coroutineContext.ensureActive()
        // 试探页只补充成功结果，只有首屏声明存在的页才可能缺失。
        if (pages.isEmpty() || budgetMs <= 0L) {
            return SourceSearchResult(emptyList(), if (advertised) pages else emptyList())
        }
        val complete = ConcurrentHashMap<Int, List<BtItem>>()
        val gate = Semaphore(PAGE_PARALLEL)
        withTimeoutOrNull(budgetMs) {
            // watcher 先于分页任务收到取消时，阻塞页会在子任务逐个取消前醒来。
            // 直接检查共享预算父任务，防止此窗口内启动排队页或提交迟到结果。
            val budgetContext = this.coroutineContext
            // execute() 是阻塞调用，单靠取消协程无法及时释放慢页占用的网络连接。
            // 慢页会占满 IO 槽，取消监听不能排在这些阻塞请求后面。
            val watcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    cancelCalls()
                }
            }
            try {
                pages.map { page ->
                    async {
                        gate.withPermit {
                            try {
                                coroutineContext.ensureActive()
                                budgetContext.ensureActive()
                                val rows = budgetContext.fetch(page)
                                coroutineContext.ensureActive()
                                budgetContext.ensureActive()
                                if (rows.isNotEmpty()) complete[page] = rows
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // 缺页由未写入的页码统一判定，不把请求失败当成成功空页。
                            }
                        }
                    }
                }.awaitAll()
            } finally {
                watcher.cancel()
            }
        }
        coroutineContext.ensureActive()
        return SourceSearchResult(
            rows = pages.flatMap { complete[it].orEmpty() },
            missingPages = if (advertised) pages.filterNot { complete.containsKey(it) } else emptyList(),
        )
    }

    /** 按页顺序合并多页结果并按 id 去重（保留首次出现的条目）。 */
    fun mergePages(pages: List<List<BtItem>>): List<BtItem> {
        val seen = HashSet<String>()
        val out = ArrayList<BtItem>()
        for (page in pages) {
            for (item in page) {
                if (item.identity.conflict || seen.add(item.id)) out.add(item)
            }
        }
        return out
    }
}
