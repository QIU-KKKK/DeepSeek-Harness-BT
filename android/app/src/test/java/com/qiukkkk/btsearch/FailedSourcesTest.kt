package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.FAILED_SOURCE_FALLBACK_ERROR
import com.qiukkkk.btsearch.data.FailedSourceInfo
import com.qiukkkk.btsearch.data.failedSourceInfos
import com.qiukkkk.btsearch.model.SourceLoadState
import com.qiukkkk.btsearch.model.SourceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阶段 18 纯 Kotlin 映射测试：失败源展示列表（id / 中文 label / 具体 error）。
 * 搜索页弹层直接消费 [failedSourceInfos]，这里锁定顺序、回退与输入不变性。
 */
class FailedSourcesTest {

    private fun status(
        id: String,
        label: String = "",
        state: SourceLoadState = SourceLoadState.ERROR,
        error: String = "",
    ) = SourceStatus(id = id, label = label, state = state, error = error)

    @Test
    fun failedSourceInfos_keepsOnlyErrors_inOriginalOrder_withChineseLabels() {
        val statuses = listOf(
            status("bitsearch", label = "BitSearch", error = "BitSearch 返回异常页面"),
            status("nyaa", label = "Nyaa", state = SourceLoadState.OK, error = "不应出现"),
            status("clm", label = "磁力猫", error = "服务限流（HTTP 429），请稍后重试"),
            status("knaben", label = "Knaben", state = SourceLoadState.LOADING),
            status("tokyotosho", label = "TokyoTosho", error = "请求超时"),
            status("animes", label = "动漫花园", state = SourceLoadState.IDLE),
        )

        val infos = failedSourceInfos(statuses)

        // 只保留 ERROR，且顺序严格等于输入顺序（不是按 label / 优先级重排）。
        assertEquals(listOf("bitsearch", "clm", "tokyotosho"), infos.map { it.id })
        assertEquals(listOf("BitSearch", "磁力猫", "TokyoTosho"), infos.map { it.label })
        assertEquals(
            listOf(
                "BitSearch 返回异常页面",
                "服务限流（HTTP 429），请稍后重试",
                "请求超时",
            ),
            infos.map { it.error },
        )
    }

    @Test
    fun failedSourceInfos_prefersBuiltInChineseLabel_evenIfStatusLabelDiffers() {
        val infos = failedSourceInfos(
            listOf(
                status("bitsearch", label = "WRONG", error = "请求超时"),
                status("dmhy", label = "", error = "请求超时"),
                status("limetorrents", label = "Lime", error = "请求超时"),
            ),
        )

        assertEquals(listOf("BitSearch", "动漫花园直连", "LimeTorrents"), infos.map { it.label })
    }

    @Test
    fun failedSourceInfos_unknownId_fallsBackToLabel_thenId() {
        val infos = failedSourceInfos(
            listOf(
                status("custom_source", label = "自定义源", error = "解析失败"),
                status("unknown_source", label = "", error = "解析失败"),
                status("blank_label_source", label = "   ", error = "解析失败"),
            ),
        )

        assertEquals("custom_source", infos[0].id)
        assertEquals("自定义源", infos[0].label)
        assertEquals("unknown_source", infos[1].id)
        assertEquals("未知 id 且无 label 时必须回退 id", "unknown_source", infos[1].label)
        assertEquals("空白 label 也必须回退 id", "blank_label_source", infos[2].label)
        // 已知 id 绝不使用状态里的错误 label。
        val known = failedSourceInfos(listOf(status("nyaa", label = "错误名字", error = "x")))
        assertEquals("Nyaa", known.single().label)
    }

    @Test
    fun failedSourceInfos_blankError_fallsBackToDefault_andRealErrorsArePreserved() {
        assertEquals("加载失败", FAILED_SOURCE_FALLBACK_ERROR)
        val infos = failedSourceInfos(
            listOf(
                status("nyaa", error = ""),
                status("tpb", error = "   \n\t  "),
                status("eztv", error = "  请求超时  "),
                status("yts", error = "BitSearch 返回异常页面"),
                status("bitsearch", error = "服务限流（HTTP 429），请稍后重试"),
                status("clm", error = "解析失败：Unexpected token < in JSON at position 0 " +
                    "(https://example.invalid/very/long/path?query=1)"),
            ),
        )

        assertEquals(FAILED_SOURCE_FALLBACK_ERROR, infos[0].error)
        assertEquals(FAILED_SOURCE_FALLBACK_ERROR, infos[1].error)
        assertEquals("仅去首尾空白，主要文案必须保留", "请求超时", infos[2].error)
        assertEquals("BitSearch 返回异常页面", infos[3].error)
        assertEquals("服务限流（HTTP 429），请稍后重试", infos[4].error)
        assertTrue(infos[5].error.startsWith("解析失败：Unexpected token < in JSON"))
        assertTrue(infos[5].error.endsWith("query=1)"))
    }

    @Test
    fun failedSourceInfos_doesNotModifyInputListOrElements() {
        val first = status("bitsearch", label = "BitSearch", error = "  请求超时  ")
        val second = status("nyaa", label = "", state = SourceLoadState.OK, error = " 保留 ")
        val third = status("clm", label = "", error = "   ")
        val input = listOf(first, second, third)
        val snapshot = input.toList()

        val infos = failedSourceInfos(input)

        assertEquals("输入列表不能增删/重排", snapshot, input)
        assertEquals("ERROR 条目的原始 error 不能被改写", "  请求超时  ", first.error)
        assertEquals("OK 条目必须原样保留", second, input[1])
        assertEquals("空白 error 在输入里仍是空白", "   ", third.error)
        assertEquals(SourceLoadState.ERROR, third.state)
        assertEquals(listOf("bitsearch", "clm"), infos.map { it.id })
        assertTrue("返回的是新的展示数据", infos.none { (it as Any) === first || (it as Any) === third })
    }

    @Test
    fun failedSourceInfos_noFailures_producesEmptyList() {
        assertTrue(failedSourceInfos(emptyList()).isEmpty())
        assertTrue(
            failedSourceInfos(
                listOf(
                    status("nyaa", state = SourceLoadState.OK, error = "ok"),
                    status("clm", state = SourceLoadState.LOADING),
                    status("tpb", state = SourceLoadState.IDLE),
                ),
            ).isEmpty(),
        )
        // 失败源 id 列表为空 -> 搜索页不渲染失败入口（见 FailedSourcesUiPolicyTest）。
        val infos: List<FailedSourceInfo> = failedSourceInfos(emptyList())
        assertFalse(infos.isNotEmpty())
    }
}
