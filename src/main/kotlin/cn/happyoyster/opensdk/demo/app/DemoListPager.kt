package cn.happyoyster.opensdk.demo.app

import cn.happyoyster.opensdk.demo.gateway.DemoPage
import cn.happyoyster.opensdk.demo.gateway.DemoTravel
import cn.happyoyster.opensdk.demo.gateway.WorldKind
import cn.happyoyster.opensdk.demo.gateway.toWorldKindOrNull
import cn.happyoyster.opensdk.demo.ui.DemoModeFilter
import cn.happyoyster.opensdk.demo.ui.DemoTimeOrder
import cn.happyoyster.opensdk.demo.ui.filterAndSortDemoRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal data class DemoListQuery(val filter: DemoModeFilter, val order: DemoTimeOrder)

internal enum class DemoPageStatus { Complete, More, Loading, Retry }

/** Retain known rows across queries. A complete response replaces just the modes it covers. */
internal class DemoTravelListCache {
    private val records = mutableMapOf<String, DemoTravel>()

    fun remember(page: DemoPage<DemoTravel>, query: DemoListQuery) {
        if (!page.hasMore) {
            val mode = query.filter.kind
            if (mode == null) records.clear()
            else records.values.removeAll { it.mode.toWorldKindOrNull() == mode }
        }
        page.items.associateByTo(records) { it.encryptedTravelId }
    }

    fun matching(query: DemoListQuery): List<DemoTravel> = records.values.toList()
        .filterAndSortDemoRecords(query.filter, query.order, DemoTravel::mode) { it.createdAt ?: it.endedAt }
}

/** Core orders each mode by creation time descending and supplies no ascending order. */
internal class DemoListPager<T>(
    val query: DemoListQuery,
    private val id: (T) -> String,
    private val mode: (T) -> String?,
    private val time: (T) -> String?,
    private val fetch: suspend (WorldKind, Int, Int) -> DemoPage<T>,
    private val pageSize: Int = 20,
    private val initialWindowSize: Int = 0,
) {
    private val modes = query.filter.kind?.let(::listOf) ?: WorldKind.entries
    private var records = emptyMap<WorldKind, LinkedHashMap<String, T>>()
    private var nextPages = modes.associateWith { 1 }
    private var visibleCount = 0
    val windowSize get() = maxOf(initialWindowSize, visibleCount)

    suspend fun loadNext(): DemoPage<T> = coroutineScope {
        // Work on a copy so a failed or cancelled batch can retry the same pages.
        val rows = records.mapValuesTo(mutableMapOf()) { LinkedHashMap(it.value) }
        val next = nextPages.toMutableMap()
        val stalledPages = mutableMapOf<WorldKind, MutableSet<List<String>>>()
        val limit = maxOf(initialWindowSize, visibleCount + pageSize)
        val oldest = query.order == DemoTimeOrder.OldestFirst
        val requestSize = if (oldest) 100 else pageSize
        while (true) {
            // The global first N can only contain records from the first N of each mode.
            val needed = next.filterKeys { oldest || rows[it].orEmpty().size < limit }
            if (needed.isEmpty()) break
            needed.map { (kind, page) ->
                async { kind to fetch(kind, page, requestSize) }
            }.awaitAll().forEach { (kind, page) ->
                val stream = rows.getOrPut(kind) { linkedMapOf() }
                val previousSize = stream.size
                page.items.forEach { stream.putIfAbsent(id(it), it) }
                if (page.hasMore && stream.size == previousSize) {
                    // Inserts can shift an entire previous page into this offset. Keep going once.
                    val seen = stalledPages.getOrPut(kind) { mutableSetOf() }
                    check(seen.add(page.items.map(id))) { "List pagination made no progress" }
                } else {
                    stalledPages.remove(kind)
                }
                if (page.hasMore) next[kind] = next.getValue(kind) + 1 else next.remove(kind)
            }
        }
        val sorted = withContext(Dispatchers.Default) {
            modes.flatMap { rows[it]?.values.orEmpty() }.distinctBy(id)
                .filterAndSortDemoRecords(query.filter, query.order, mode, time)
        }
        val visible = if (oldest) sorted else sorted.take(limit)
        records = rows
        nextPages = next
        visibleCount = limit
        DemoPage(visible, next.isNotEmpty() || visible.size < sorted.size)
    }
}
