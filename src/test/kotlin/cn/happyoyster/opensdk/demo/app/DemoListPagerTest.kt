package cn.happyoyster.opensdk.demo.app

import cn.happyoyster.opensdk.demo.gateway.DemoPage
import cn.happyoyster.opensdk.demo.gateway.DemoTravel
import cn.happyoyster.opensdk.demo.gateway.DemoWorld
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import cn.happyoyster.opensdk.demo.ui.DemoModeFilter
import cn.happyoyster.opensdk.demo.ui.DemoTimeOrder
import cn.happyoyster.opensdk.demo.ui.filterAndSortDemoRecords
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class DemoListPagerTest {
    private val newest = DemoListQuery(DemoModeFilter.All, DemoTimeOrder.NewestFirst)

    private fun pager(
        query: DemoListQuery = newest,
        initialWindowSize: Int = 0,
        fetch: suspend (WorldKind, Int, Int) -> DemoPage<DemoWorld>,
    ) = DemoListPager(query, DemoWorld::encryptedWorldId, DemoWorld::mode, DemoWorld::createdAt,
        fetch, pageSize = 2, initialWindowSize = initialWindowSize)

    private fun world(id: String, time: Int, kind: WorldKind = WorldKind.Wander) =
        DemoWorld(id, mode = kind.worldMode, createdAt = time.toString())

    @Test fun deletionRefetchesTheLoadedWindowAndContinuesAtTheShiftedOffset() = runBlocking {
        val query = newest.copy(filter = DemoModeFilter.Wander)
        val source = (9 downTo 1).map { world(it.toString(), it) }.toMutableList()
        val calls = mutableListOf<Int>()
        val fetch: suspend (WorldKind, Int, Int) -> DemoPage<DemoWorld> = { _, page, size ->
            calls += page
            DemoPage(source.drop((page - 1) * size).take(size), page * size < source.size)
        }
        val previous = pager(query, fetch = fetch)
        repeat(3) { previous.loadNext() }
        source.removeAll { it.encryptedWorldId == "5" }
        val secondPageStarted = CompletableDeferred<Unit>()
        val waiting = CompletableDeferred<Unit>()
        val firstRefresh = pager(query, previous.windowSize) { kind, page, size ->
            if (page == 2) {
                secondPageStarted.complete(Unit)
                waiting.await()
            }
            fetch(kind, page, size)
        }
        val pending = launch { firstRefresh.loadNext() }
        withTimeout(2_000) { secondPageStarted.await() }
        source.removeAll { it.encryptedWorldId == "4" }
        pending.cancelAndJoin()
        calls.clear()
        val refreshed = pager(query, firstRefresh.windowSize, fetch)
        assertEquals(listOf("9", "8", "7", "6", "3", "2"), refreshed.loadNext().items.map { it.encryptedWorldId })
        assertEquals(listOf(1, 2, 3), calls)
        assertEquals(source, refreshed.loadNext().items)
    }

    @Test fun historyCacheRetainsOtherModesAndReordersOfflineRows() {
        val cache = DemoTravelListCache()
        val adventure = newest.copy(filter = DemoModeFilter.Wander)
        val story = newest.copy(filter = DemoModeFilter.Story)
        val a = DemoTravel("a", mode = "adventure", createdAt = "1")
        val b = DemoTravel("b", mode = "adventure", createdAt = "2")
        val s = DemoTravel("s", mode = "directing", createdAt = "3")
        cache.remember(DemoPage(listOf(s, b, a), false), newest)
        cache.remember(DemoPage(listOf(s), false), story)
        assertEquals(listOf(b, a), cache.matching(adventure))
        assertEquals(listOf(a, b), cache.matching(adventure.copy(order = DemoTimeOrder.OldestFirst)))
        cache.remember(DemoPage(listOf(b), true), adventure)
        assertEquals(listOf(s, b, a), cache.matching(newest))
        cache.remember(DemoPage(listOf(b), false), adventure)
        assertEquals(listOf(s, b), cache.matching(newest))
        cache.remember(DemoPage(emptyList(), false), newest)
        assertEquals(emptyList<DemoTravel>(), cache.matching(story))
    }

    @Test fun backgroundPageFailuresAppearOnlyOnTheirOwnTab() {
        val failed = SdkDemoError.Action(1, "history offline")
        val foreground = SdkDemoError.Sdk(2, "session error")
        val errors = mapOf(DemoTab.History to failed)
        assertEquals(failed, visibleDemoError(null, DemoTab.History, errors))
        assertEquals(null, visibleDemoError(null, DemoTab.Play, errors))
        assertEquals(null, visibleDemoError(null, null, errors))
        assertEquals(foreground, visibleDemoError(foreground, DemoTab.History, errors))
    }

    @Test fun switchingWorldQueriesUsesCachedRowsUntilAnAuthoritativeWindowArrives() {
        val older = world("old", 1)
        val newer = world("new", 2)
        val story = world("story", 3, WorldKind.Story)
        val deleted = world("deleted", 4)
        val cache = listOf(story, newer, deleted, older)
        val tombstones = setOf("deleted")
        assertEquals(listOf(story), visibleWorldRows(cache, setOf("story"), emptySet(), tombstones))
        val fallback = visibleWorldRows(cache, null, emptySet(), tombstones)
        assertEquals(listOf(older, newer), fallback.filterAndSortDemoRecords(
            DemoModeFilter.Wander, DemoTimeOrder.OldestFirst, DemoWorld::mode, DemoWorld::createdAt,
        ))
        assertEquals(listOf(newer), visibleWorldRows(cache, setOf("new", "deleted"), emptySet(), tombstones))
    }

    @Test fun newestUsesOnlyFirstPagesAndMergesSkewedModesWithoutSkippingTies() = runBlocking {
        val streams = mapOf(
            WorldKind.Wander to listOf(world("a", 100), world("b", 99), world("c", 98), world("d", 98)),
            WorldKind.Story to listOf(world("e", 98, WorldKind.Story), world("f", 10, WorldKind.Story)),
            WorldKind.Acting to listOf(world("g", 1, WorldKind.Acting)),
        )
        val calls = mutableListOf<Pair<WorldKind, Int>>()
        val firstRequestsStarted = CompletableDeferred<Unit>()
        val pager = pager { kind, page, size ->
            calls += kind to page
            if (calls.size == 3) firstRequestsStarted.complete(Unit)
            withTimeout(2_000) { firstRequestsStarted.await() }
            val stream = streams.getValue(kind)
            DemoPage(stream.drop((page - 1) * size).take(size), page * size < stream.size)
        }
        val first = pager.loadNext()
        assertEquals(listOf("a", "b"), first.items.map { it.encryptedWorldId })
        assertEquals(WorldKind.entries.map { it to 1 }.toSet(), calls.toSet())
        assertEquals(listOf("a", "b", "c", "d"), pager.loadNext().items.map { it.encryptedWorldId })
        assertEquals(4, calls.size)
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), pager.loadNext().items.map { it.encryptedWorldId })
        val last = pager.loadNext()
        assertEquals(listOf("a", "b", "c", "d", "e", "f", "g"), last.items.map { it.encryptedWorldId })
        assertEquals(false, last.hasMore)
        assertEquals(4, calls.size)
    }

    @Test fun oldestReadsAllSelectedPagesAtTheGatewayMaximumBeforePresenting() = runBlocking {
        val calls = mutableListOf<Int>()
        val pager = pager(DemoListQuery(DemoModeFilter.Acting, DemoTimeOrder.OldestFirst)) { kind, page, size ->
            assertEquals(WorldKind.Acting, kind)
            assertEquals(100, size)
            calls += page
            val stamps = if (page == 1) listOf(100, 90) else listOf(80, 1)
            DemoPage(stamps.map { world("record-$it", it, kind) }, page == 1)
        }
        val result = pager.loadNext()
        assertEquals(listOf(1, 2), calls)
        assertEquals(listOf("1", "80", "90", "100"), result.items.map { it.createdAt })
        assertEquals(false, result.hasMore)
    }

    @Test fun retryRepeatsFailedPageAndDeduplicatesOverlappingRecords() = runBlocking {
        val calls = mutableListOf<Int>()
        val pager = pager(DemoListQuery(DemoModeFilter.Wander, DemoTimeOrder.NewestFirst)) { _, page, _ ->
            calls += page
            when (page) {
                1 -> DemoPage(listOf(world("a", 4), world("b", 3)), true)
                2 -> if (calls.count { it == 2 } == 1) error("offline")
                    else DemoPage(listOf(world("b", 3), world("c", 2)), true)
                else -> DemoPage(listOf(world("d", 1)), false)
            }
        }
        assertEquals(2, pager.loadNext().items.size)
        try {
            pager.loadNext()
            fail("Expected failure")
        } catch (expected: IllegalStateException) {
            assertEquals("offline", expected.message)
        }
        val retry = pager.loadNext()
        assertEquals(listOf(1, 2, 2, 3), calls)
        assertEquals(listOf("a", "b", "c", "d"), retry.items.map { it.encryptedWorldId })
        assertEquals(false, retry.hasMore)
    }

    @Test fun aRepeatedNonterminalPageStopsAndCanBeRetried() = runBlocking {
        var fixed = false
        val calls = mutableListOf<Int>()
        val pager = pager(DemoListQuery(DemoModeFilter.Wander, DemoTimeOrder.NewestFirst)) { _, page, _ ->
            calls += page
            if (page == 1 || !fixed) DemoPage(listOf(world("a", 2), world("b", 1)), true)
            else DemoPage(emptyList(), false)
        }
        pager.loadNext()
        try {
            pager.loadNext()
            fail("Expected invalid pagination")
        } catch (expected: IllegalStateException) {
            assertEquals("List pagination made no progress", expected.message)
        }
        fixed = true
        assertEquals(false, pager.loadNext().hasMore)
        assertEquals(listOf(1, 2, 3, 2), calls)
    }

    @Test fun overlappingWholePageStillReachesOlderRecords() = runBlocking {
        val calls = mutableListOf<Int>()
        val pager = pager(DemoListQuery(DemoModeFilter.Wander, DemoTimeOrder.NewestFirst)) { _, page, _ ->
            calls += page
            if (page <= 2) DemoPage(listOf(world("a", 4), world("b", 3)), true)
            else DemoPage(listOf(world("c", 2), world("d", 1)), false)
        }
        pager.loadNext()
        val last = pager.loadNext()
        assertEquals(listOf(1, 2, 3), calls)
        assertEquals(listOf("a", "b", "c", "d"), last.items.map { it.encryptedWorldId })
        assertEquals(false, last.hasMore)
    }
}
