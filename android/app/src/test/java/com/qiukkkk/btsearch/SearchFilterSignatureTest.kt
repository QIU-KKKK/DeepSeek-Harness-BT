package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.model.FileType
import com.qiukkkk.btsearch.model.MatchMode
import com.qiukkkk.btsearch.model.SizeRange
import com.qiukkkk.btsearch.model.SortField
import com.qiukkkk.btsearch.model.SortOrder
import com.qiukkkk.btsearch.model.TimeRange
import com.qiukkkk.btsearch.ui.screens.searchFilterSignature
import com.qiukkkk.btsearch.ui.theme.EffectiveFontScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 阶段 3 回归修复的纯逻辑测试：
 * 1) 结果列表「回顶条件签名」必须覆盖 matchMode / filterTokens 等所有影响结果集的输入；
 * 2) 系统字号 × 应用倍率的最终生效倍率封顶 2.0x，应用倍率本身限制在 0.85x–1.25x。
 */
class SearchFilterSignatureTest {

    private fun signature(
        activeQuery: String = "测试关键词",
        selectedSources: Set<String> = emptySet(),
        sortField: SortField = SortField.DATE,
        sortOrder: SortOrder = SortOrder.DESC,
        typeFilter: String = "全部",
        fileType: FileType = FileType.ALL,
        sizeRange: SizeRange = SizeRange.ALL,
        timeRange: TimeRange = TimeRange.ALL,
        quickFilters: Set<String> = emptySet(),
        filterText: String = "",
        matchMode: MatchMode = MatchMode.BROAD,
        filterTokens: Set<String> = emptySet(),
    ): Int = searchFilterSignature(
        activeQuery = activeQuery,
        selectedSources = selectedSources,
        sortField = sortField,
        sortOrder = sortOrder,
        typeFilter = typeFilter,
        fileType = fileType,
        sizeRange = sizeRange,
        timeRange = timeRange,
        quickFilters = quickFilters,
        filterText = filterText,
        matchMode = matchMode,
        filterTokens = filterTokens,
    )

    @Test
    fun sameInputsProduceSameSignature() {
        assertEquals(signature(), signature())
    }

    @Test
    fun matchModeIsPartOfSignature() {
        // 广泛 / 精准切换会 rebuild 出另一批结果，必须让列表回顶。
        assertNotEquals(
            signature(matchMode = MatchMode.BROAD),
            signature(matchMode = MatchMode.PRECISE),
        )
    }

    @Test
    fun filterTokensArePartOfSignature() {
        // toggleFilterToken 维护的包含/排除 token 与 filterText 一起参与过滤。
        assertNotEquals(
            signature(filterTokens = emptySet()),
            signature(filterTokens = setOf("1080p")),
        )
        assertNotEquals(
            signature(filterTokens = setOf("1080p")),
            signature(filterTokens = setOf("1080p", "-x265")),
        )
    }

    @Test
    fun otherResultAffectingInputsArePartOfSignature() {
        val base = signature()
        assertNotEquals(base, signature(activeQuery = "另一个关键词"))
        assertNotEquals(base, signature(selectedSources = setOf("clm")))
        assertNotEquals(base, signature(sortField = SortField.SIZE))
        assertNotEquals(base, signature(sortOrder = SortOrder.ASC))
        assertNotEquals(base, signature(typeFilter = "动画"))
        assertNotEquals(base, signature(fileType = FileType.VIDEO))
        assertNotEquals(base, signature(sizeRange = SizeRange.GT_20G))
        assertNotEquals(base, signature(timeRange = TimeRange.D7))
        assertNotEquals(base, signature(quickFilters = setOf("1080p")))
        assertNotEquals(base, signature(filterText = "remux"))
    }

    @Test
    fun effectiveFontScaleMultipliesSystemAndApp() {
        assertEquals(1.0f, EffectiveFontScale.of(1.0f, 1.0f), 1e-4f)
        assertEquals(1.25f, EffectiveFontScale.of(1.0f, 1.25f), 1e-4f)
        assertEquals(1.5f, EffectiveFontScale.of(1.2f, 1.25f), 1e-4f)
        assertEquals(1.25f, EffectiveFontScale.of(1.25f, 1.0f), 1e-4f)
        assertEquals(0.85f, EffectiveFontScale.of(1.0f, 0.85f), 1e-4f)
    }

    @Test
    fun effectiveFontScaleIsCappedAtTwo() {
        // 系统 200% + 应用 1.25x = 2.5x → 封顶 2.0x；系统 200% 单独使用时完整保留。
        assertEquals(2.0f, EffectiveFontScale.of(2.0f, 1.25f), 1e-4f)
        assertEquals(2.0f, EffectiveFontScale.of(2.0f, 1.0f), 1e-4f)
        assertEquals(2.0f, EffectiveFontScale.of(1.7f, 1.25f), 1e-4f)
        assertEquals(1.8f, EffectiveFontScale.of(1.8f, 1.0f), 1e-4f)
    }

    @Test
    fun effectiveFontScaleClampsAppFactorAndHandlesInvalidValues() {
        // 应用倍率越界（持久化脏数据 / 旧版本）被夹回 0.85x–1.25x。
        assertEquals(0.85f, EffectiveFontScale.of(1.0f, 0.5f), 1e-4f)
        assertEquals(1.25f, EffectiveFontScale.of(1.0f, 2.0f), 1e-4f)
        // 非有限/非正的系统倍率回退为 1.0，非有限的应用倍率回退为 1.0，绝不让字体消失或爆炸。
        assertEquals(1.0f, EffectiveFontScale.of(Float.NaN, 1.0f), 1e-4f)
        assertEquals(1.0f, EffectiveFontScale.of(0f, 1.0f), 1e-4f)
        assertEquals(1.0f, EffectiveFontScale.of(1.0f, Float.POSITIVE_INFINITY), 1e-4f)
    }
}
