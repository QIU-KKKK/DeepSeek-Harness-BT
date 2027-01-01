package com.qiukkkk.btsearch

import com.qiukkkk.btsearch.data.HashAndFormat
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
import com.qiukkkk.btsearch.vm.commitDerivedResults
import com.qiukkkk.btsearch.vm.computeStreamRebuild
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRebuildConsistencyTest {

    private fun item(id: String, title: String, source: String = "nyaa", hashChar: Char? = null, seeders: Int = 10): BtItem =
        BtItem(
            id = id,
            title = title,
            source = source,
            seeders = seeders,
            infoHash = hashChar?.toString()?.repeat(40),
        )

    private fun inputOf(
        token: Long,
        gen: Long,
        sources: Map<String, List<BtItem>>,
        filterText: String = "",
        selectedSources: Set<String> = emptySet(),
        sortField: SortField = SortField.SEEDERS,
        sortOrder: SortOrder = SortOrder.DESC,
        statusOrder: List<String> = sources.keys.toList(),
    ): StreamRebuildInput = StreamRebuildInput(
        searchToken = token,
        generation = gen,
        sourceData = sources,
        sourceStatusOrder = statusOrder,
        selectedSources = selectedSources,
        activeQuery = "frieren",
        matchMode = MatchMode.BROAD,
        typeFilter = "全部",
        fileType = FileType.ALL,
        sortField = sortField,
        sortOrder = sortOrder,
        filterText = filterText,
        filterTokens = emptySet(),
        quickFilters = emptySet(),
        sizeRange = SizeRange.ALL,
        timeRange = TimeRange.ALL,
        grabbedKeys = emptySet(),
    )

    @Test
    fun lateHybridConflictSurvivesSourceFilteringAndRetryNeverContaminatesIndependentRows() {
        val a = "a".repeat(40)
        val x = "1220" + "c".repeat(64)
        val y = "1220" + "d".repeat(64)
        val clean = item("clean", "frieren", "nyaa", 'a')
        val ax = item("ax", "frieren", "tpb", 'a').copy(magnet = "magnet:?xt=urn:btih:$a&xt=urn:btmh:$x")
        val ay = item("ay", "unrelated", "eztv", 'a').copy(magnet = "magnet:?xt=urn:btih:$a&xt=urn:btmh:$y")
        val initial = inputOf(1, 1, mapOf("nyaa" to listOf(clean), "tpb" to listOf(ax)))
        val opened = computeStreamRebuild(initial).mergedPool.single()
        assertEquals(x, computeStreamRebuild(initial).mergedPool.single().identity.v2)
        val retry = initial.copy(generation = 2, sourceData = initial.sourceData + ("eztv" to listOf(ay)),
            sourceStatusOrder = listOf("eztv", "nyaa", "tpb"))
        val merged = computeStreamRebuild(retry)
        assertEquals(2, merged.mergedPool.count { it.identity.conflict })
        assertEquals("clean", merged.mergedPool.single { !it.identity.conflict }.id)
        assertTrue(HashAndFormat.detailProjection(opened, merged.visibleItems).identity.conflict)
        val selected = computeStreamRebuild(retry.copy(selectedSources = setOf("tpb")))
        assertTrue(selected.visibleItems.single().identity.conflict)
        val precise = computeStreamRebuild(retry.copy(matchMode = MatchMode.PRECISE))
        assertTrue(precise.visibleItems.single { it.id == "ax" }.identity.conflict)
        assertEquals(merged, computeStreamRebuild(retry))
    }

    @Test
    fun preciseFiltersSourceTitlesBeforeHashMergeAndBroadRestoresAllSources() {
        for (matchingSource in listOf("nyaa", "tpb")) {
            val other = if (matchingSource == "nyaa") "tpb" else "nyaa"
            val hit = item("hit", "A+B", matchingSource, 'a', 2).copy(provider = "matched")
            val miss = item("miss", "AB", other, 'a', 100).copy(provider = "excluded")
            val second = item("second", "A+B HD", matchingSource, 'b', 20)
            val sources = mapOf(matchingSource to listOf(hit, second), other to listOf(miss))
            for (order in listOf(listOf("nyaa", "tpb"), listOf("tpb", "nyaa"))) {
                val input = inputOf(1, 1, sources, statusOrder = order).copy(activeQuery = "A+B")
                val broad = computeStreamRebuild(input)
                val precise = computeStreamRebuild(input.copy(matchMode = MatchMode.PRECISE))
                assertEquals(3, precise.totalPoolCount)
                assertEquals(broad.mergedPool, precise.mergedPool)
                assertEquals(listOf("second", "hit"), precise.visibleItems.map { it.id })
                val row = precise.visibleItems.last()
                assertEquals(listOf(matchingSource), row.sources)
                assertEquals(listOf("matched"), row.providers)
                assertEquals(2, row.seeders)
                assertEquals("nyaa", broad.visibleItems.first().source)
                assertEquals(order, broad.visibleItems.first().sources)
                assertEquals(100, broad.visibleItems.first().seeders)
                assertEquals(broad, computeStreamRebuild(input))
            }
        }
    }

    @Test
    fun preciseStillMergesMultipleMatchingSourcesAndRespectsSelection() {
        val high = item("high", "A+B", "nyaa", 'c', 2)
        val low = item("low", "Ａ＋Ｂ", "tpb", 'c', 20)
        val input = inputOf(1, 1, mapOf("tpb" to listOf(low), "nyaa" to listOf(high)))
            .copy(activeQuery = "A+B", matchMode = MatchMode.PRECISE)
        val both = computeStreamRebuild(input).visibleItems.single()
        assertEquals("high", both.id)
        assertEquals(listOf("tpb", "nyaa"), both.sources)
        assertEquals(20, both.seeders)
        val selected = computeStreamRebuild(input.copy(selectedSources = setOf("tpb")))
        assertEquals(listOf("tpb"), selected.visibleItems.single().sources)
        assertEquals("low", selected.visibleItems.single().id)
        assertEquals(2, selected.totalPoolCount)
    }

    @Test
    fun staleBackgroundRebuild_isRejectedAfterSyncFilterChange() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val a = item("a", "Frieren 1080p", hashChar = 'a', seeders = 30)
        val b = item("b", "Frieren 720p", hashChar = 'b', seeders = 10)
        val sourceMap = mapOf("nyaa" to listOf(a, b))

        // 后台开始计算旧快照（无筛选）
        coordinator.markDirty()
        val runId = coordinator.tryStartRun()!!
        val bgVer = coordinator.takeSnapshotVersion()
        val staleOutput = computeStreamRebuild(inputOf(bgVer.searchToken, bgVer.generation, sourceMap, filterText = ""))

        // 后台计算期间，用户同步切换到 "1080p" 筛选
        val syncGen = coordinator.invalidateForSyncRebuild()
        val syncOutput = computeStreamRebuild(inputOf(token, syncGen, sourceMap, filterText = "1080p"))
        val afterSync = commitDerivedResults(
            current = UiState(activeQuery = "frieren", filterText = "1080p"),
            output = syncOutput,
            coordinator = coordinator,
        )!!
        assertEquals(listOf("a"), afterSync.visibleItems.map { it.id })

        // 后台旧结果此刻返回：必须被拒绝，不能覆盖新的筛选结果
        val staleCommit = commitDerivedResults(afterSync, staleOutput, coordinator)
        assertNull(staleCommit)
        assertFalse(coordinator.shouldRerunAfterAttempt(token, runId))
    }

    @Test
    fun derivedOnlyCommit_preservesFavoritesProgressFiltersAndConcurrentSelection() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val a = item("a", "Frieren 1080p", source = "nyaa", hashChar = 'a', seeders = 50)
        val b = item("b", "Frieren 720p", source = "tpb", hashChar = 'b', seeders = 20)
        val fav = item("fav1", "Saved Favorite", source = "animes", hashChar = 'f', seeders = 99)

        coordinator.markDirty()
        val ver = coordinator.takeSnapshotVersion()
        val output = computeStreamRebuild(
            inputOf(ver.searchToken, ver.generation, mapOf("nyaa" to listOf(a), "tpb" to listOf(b)), filterText = "1080p"),
        )

        val liveStatuses = listOf(
            SourceStatus(id = "nyaa", label = "Nyaa", state = SourceLoadState.OK, count = 1),
            SourceStatus(id = "tpb", label = "海盗湾", state = SourceLoadState.LOADING, count = 0),
        )
        // 并发期间用户新增了收藏、更新了来源进度、并勾选了 a 和一个不再可见的旧 key "h:dead"
        val currentState = UiState(
            activeQuery = "frieren",
            filterText = "1080p",
            favorites = listOf(fav),
            sourceStatuses = liveStatuses,
            history = listOf("frieren"),
            snackbarMessage = "已加入收藏",
            selectedKeys = setOf(a.canonicalKey(), "h:" + "d".repeat(40)),
        )

        val committed = commitDerivedResults(currentState, output, coordinator)
        assertNotNull(committed)
        committed!!

        // 仅派生字段更新
        assertEquals(listOf("a"), committed.visibleItems.map { it.id })
        assertEquals(listOf("a", "b"), committed.mergedPool.map { it.id })
        assertEquals(2, committed.totalPoolCount)

        // 其它用户/进度状态原封不动
        assertEquals(listOf(fav), committed.favorites)
        assertEquals(liveStatuses, committed.sourceStatuses)
        assertEquals(listOf("frieren"), committed.history)
        assertEquals("1080p", committed.filterText)
        assertEquals("已加入收藏", committed.snackbarMessage)

        // 并发勾选：保留仍然可见的 a，仅裁剪不可见的 h:dddd...
        assertEquals(setOf(a.canonicalKey()), committed.selectedKeys)
        assertEquals(token, output.searchToken)
    }

    @Test
    fun sourceArrivingDuringCompute_setsDirtyAndTriggersRerunWithoutLoss() {
        val coordinator = StreamRebuildCoordinator()
        val token = coordinator.onNewSearchOrReset()
        val mutablePerSource = linkedMapOf<String, List<BtItem>>(
            "nyaa" to listOf(item("a", "Frieren 1080p", source = "nyaa", hashChar = 'a', seeders = 10)),
        )

        // 第 1 个来源触发后台计算
        coordinator.markDirty()
        val runId = coordinator.tryStartRun()
        assertNotNull(runId)
        val snap1Version = coordinator.takeSnapshotVersion()
        val snap1Sources = mutablePerSource.toMap() // 不可变快照

        // 第 1 轮计算期间，第 2 个来源到达并写入 mutablePerSource + markDirty
        mutablePerSource["tpb"] = listOf(item("b", "Frieren 2160p", source = "tpb", hashChar = 'b', seeders = 80))
        coordinator.markDirty()
        // 此时后台仍在跑，新的 tryStartRun() 返回 null，不会开重复协程
        assertNull(coordinator.tryStartRun())

        // 第 1 轮计算完成：旧快照不包含第 2 个来源，且因 generation 已过期被拒绝提交
        val out1 = computeStreamRebuild(inputOf(snap1Version.searchToken, snap1Version.generation, snap1Sources))
        assertEquals(listOf("a"), out1.visibleItems.map { it.id })
        assertNull(commitDerivedResults(UiState(activeQuery = "frieren"), out1, coordinator))

        // 协调器发现 dirty == true，要求同一个 runId 继续补跑第 2 轮
        assertTrue(coordinator.shouldRerunAfterAttempt(token, runId!!))

        // 第 2 轮重新截取最新不可变快照，同时包含 nyaa 和 tpb
        val snap2Version = coordinator.takeSnapshotVersion()
        val out2 = computeStreamRebuild(inputOf(snap2Version.searchToken, snap2Version.generation, mutablePerSource.toMap()))
        val committed = commitDerivedResults(UiState(activeQuery = "frieren"), out2, coordinator)
        assertNotNull(committed)
        assertEquals(listOf("b", "a"), committed!!.visibleItems.map { it.id })
        assertEquals(2, committed.totalPoolCount)

        // 无新脏标记：结束本轮并释放 runId，后续新来源可以再次启动
        assertFalse(coordinator.shouldRerunAfterAttempt(token, runId))
        assertNotNull(coordinator.tryStartRun())
    }

    @Test
    fun oldRunFinish_doesNotClearNewSearchRun() {
        val coordinator = StreamRebuildCoordinator()
        coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val oldRun = coordinator.tryStartRun()!!

        // 新搜索重置了状态并启动新 run
        coordinator.onNewSearchOrReset()
        coordinator.markDirty()
        val newRun = coordinator.tryStartRun()!!

        // 旧协程 finally 调 finishRun(oldRun) 不得误清 newRun
        coordinator.finishRun(oldRun)
        assertNull(coordinator.tryStartRun())

        // 只有 newRun 自己释放后才能再次启动
        coordinator.finishRun(newRun)
        assertNotNull(coordinator.tryStartRun())
    }

    @Test
    fun stableItemKeys_doNotShiftOnInsertAndDeduplicateHashlessConflicts() {
        val a = item("a", "Alpha", hashChar = '1')
        val b = item("b", "Beta", hashChar = '2')
        val c = item("c", "Gamma", hashChar = '3')

        val before = HashAndFormat.stableItemKeys(listOf(a, b))
        // 在头部插入 c 后，a 和 b 的 key 必须保持完全不变（不再随下标 #0/#1 变化）
        val after = HashAndFormat.stableItemKeys(listOf(c, a, b))

        assertEquals(listOf(a.canonicalKey(), b.canonicalKey()), before)
        assertEquals(listOf(c.canonicalKey(), a.canonicalKey(), b.canonicalKey()), after)
        assertEquals(before[0], after[1])
        assertEquals(before[1], after[2])

        // 重复无 Hash 条目冲突时生成唯一且不依赖列表下标的 key
        val dup1 = BtItem(id = "same", title = "Dup 1", source = "bitsearch")
        val dup2 = BtItem(id = "same", title = "Dup 2", source = "bitsearch")
        val dupKeys = HashAndFormat.stableItemKeys(listOf(c, dup1, dup2))
        assertEquals(listOf(c.canonicalKey(), "i:9:bitsearch:4:same", "i:9:bitsearch:4:same#dup1"), dupKeys)
        assertEquals(dupKeys.size, dupKeys.toSet().size)
    }
}
