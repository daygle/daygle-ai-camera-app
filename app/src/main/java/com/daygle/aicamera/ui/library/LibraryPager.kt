package com.daygle.aicamera.ui.library

import com.daygle.aicamera.data.model.Page
import com.daygle.aicamera.ui.friendlyMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Snapshot of a [LibraryPager]: the rows loaded so far and the paging status. */
data class PagerSnapshot<T>(
    val items: List<T> = emptyList(),
    /** True until the first page of the current query arrives. */
    val initialLoading: Boolean = true,
    /** Pull-to-refresh (or a filter change) is reloading the first page. */
    val refreshing: Boolean = false,
    /** First-page failure; shown in place of the list. */
    val error: String? = null,
    val nextCursor: String? = null,
    val loadingMore: Boolean = false,
    /** A later page failed; the loaded rows stay and the user can retry. */
    val loadMoreError: String? = null,
) {
    val hasMore: Boolean get() = nextCursor != null
}

/**
 * Cursor pagination over one server-filtered list (`/api/events`,
 * `/api/snapshots`, `/api/recordings`). [reload] starts over for a new query,
 * [loadMore] appends the next page as the user scrolls, and [pollHead]
 * prepends rows that arrived since the first page loaded.
 *
 * Every change is reported through [onChange]; a newer [reload] cancels any
 * request still in flight, so a slow response for an old query can never
 * overwrite the current one.
 */
class LibraryPager<T>(
    private val scope: CoroutineScope,
    private val idOf: (T) -> Int,
    private val onChange: (PagerSnapshot<T>) -> Unit,
) {
    var snapshot: PagerSnapshot<T> = PagerSnapshot()
        private set

    private var fetch: (suspend (String?) -> Result<Page<T>>)? = null
    private var reloadJob: Job? = null
    private var moreJob: Job? = null
    private var headJob: Job? = null
    private var staleJob: Job? = null
    /** The last refresh failed while rows stayed visible; Retry reloads instead of paging. */
    private var reloadFailed = false

    /** Rounds each row has been re-checked by [refreshStale] for the current query. */
    private val staleChecks = HashMap<Int, Int>()

    /** Pages fetched automatically to fill a list thinned by client-side filters. */
    private var autoPages = 0

    private fun publish(next: PagerSnapshot<T>) {
        snapshot = next
        onChange(next)
    }

    /**
     * Load the first page of a new query. Rows already loaded stay visible
     * behind a refresh indicator instead of a full-screen spinner.
     */
    fun reload(fetch: suspend (cursor: String?) -> Result<Page<T>>) {
        this.fetch = fetch
        reloadJob?.cancel()
        moreJob?.cancel()
        headJob?.cancel()
        staleJob?.cancel()
        staleJob = null
        reloadFailed = false
        autoPages = 0
        staleChecks.clear()
        val showRows = !snapshot.initialLoading && snapshot.error == null
        publish(
            if (showRows) snapshot.copy(refreshing = true, loadingMore = false, loadMoreError = null)
            else PagerSnapshot(initialLoading = true)
        )
        reloadJob = scope.launch {
            fetch(null).fold(
                onSuccess = ::startOver,
                onFailure = { error ->
                    if (showRows) {
                        reloadFailed = true
                        publish(snapshot.copy(refreshing = false, loadMoreError = error.friendlyMessage()))
                    } else {
                        publish(PagerSnapshot(initialLoading = false, error = error.friendlyMessage()))
                    }
                },
            )
        }
    }

    /** Append the next page, or retry a failed refresh over existing rows. */
    fun loadMore() {
        if (reloadFailed) {
            fetch?.let { reload(it) }
            return
        }
        startLoadMore()
    }

    /** Start the next page; false when there was nothing to start (no cursor, or busy). */
    private fun startLoadMore(): Boolean {
        if (reloadFailed) return false
        val cursor = snapshot.nextCursor ?: return false
        val fetch = fetch ?: return false
        if (snapshot.loadingMore || reloadJob?.isActive == true) return false
        publish(snapshot.copy(loadingMore = true, loadMoreError = null))
        moreJob = scope.launch {
            fetch(cursor).fold(
                onSuccess = { page ->
                    val known = snapshot.items.mapTo(HashSet(), idOf)
                    publish(
                        snapshot.copy(
                            items = snapshot.items + page.items.filter { idOf(it) !in known },
                            nextCursor = page.nextCursor,
                            loadingMore = false,
                        )
                    )
                },
                onFailure = { error ->
                    publish(snapshot.copy(loadingMore = false, loadMoreError = error.friendlyMessage()))
                },
            )
        }
        return true
    }

    /**
     * Keep a list that client-side filters thin out from looking empty: while
     * fewer than [minVisible] rows pass those filters, fetch further pages, up
     * to [MAX_AUTO_PAGES] per query so a filter matching nothing cannot walk
     * the whole history. Only a page that actually started counts against the
     * limit, so a reload in flight cannot use one up.
     */
    fun fillTo(visibleCount: Int, minVisible: Int = MIN_VISIBLE) {
        if (visibleCount >= minVisible || !snapshot.hasMore || snapshot.loadingMore) return
        if (snapshot.loadMoreError != null || autoPages >= MAX_AUTO_PAGES) return
        if (startLoadMore()) autoPages++
    }

    /**
     * Fetch the first page again and prepend rows not loaded yet. Only
     * meaningful for newest-first lists; failures are ignored (the next poll
     * retries). Runs alongside [loadMore], which it must not hold up.
     *
     * When the page shares no row with the list and more follow it, over a
     * page of rows arrived since the last poll (e.g. overnight). Prepending
     * would leave a gap that no cursor covers, so the list starts over from
     * that page instead. It also starts over when the first page never loaded,
     * or when a refresh failed: the rows shown then belong to the last query,
     * and must not be mixed with this one's.
     */
    fun pollHead() {
        val fetch = fetch ?: return
        if (snapshot.initialLoading || reloadJob?.isActive == true || headJob?.isActive == true) return
        headJob = scope.launch {
            val page = fetch(null).getOrNull() ?: return@launch
            if (reloadFailed || snapshot.error != null) {
                startOver(page)
                return@launch
            }
            val known = snapshot.items.mapTo(HashSet(), idOf)
            val added = page.items.filter { idOf(it) !in known }
            if (added.isEmpty()) return@launch
            if (added.size == page.items.size && page.nextCursor != null) {
                startOver(page)
            } else {
                publish(snapshot.copy(items = added + snapshot.items))
            }
        }
    }

    /** Make [page] the whole list, dropping any later page still loading for the old one. */
    private fun startOver(page: Page<T>) {
        moreJob?.cancel()
        reloadFailed = false
        autoPages = 0
        publish(
            PagerSnapshot(
                items = page.items.distinctBy(idOf),
                initialLoading = false,
                nextCursor = page.nextCursor,
            )
        )
    }

    /**
     * After [delayMs], re-fetch up to [limit] loaded rows matching [isStale]
     * (e.g. a clip the server is still writing) and swap in the fresh copies.
     * A no-op while a refresh is pending or no row matches, so callers can
     * call it on every change to keep checking until none match. A failed
     * fetch keeps the old row (and still reports a change, so that a round in
     * which every fetch failed is followed by another), and a row is given up
     * on after [MAX_STALE_CHECKS] rounds (e.g. a clip whose file never arrives).
     */
    fun refreshStale(
        isStale: (T) -> Boolean,
        fetchOne: suspend (Int) -> Result<T>,
        delayMs: Long = STALE_REFRESH_MS,
        limit: Int = MAX_STALE_REFRESH,
    ) {
        if (staleJob?.isActive == true) return
        val ids = snapshot.items.asSequence()
            .filter { (staleChecks[idOf(it)] ?: 0) < MAX_STALE_CHECKS && isStale(it) }
            .take(limit)
            .map(idOf)
            .toList()
        if (ids.isEmpty()) return
        ids.forEach { id -> staleChecks[id] = (staleChecks[id] ?: 0) + 1 }
        staleJob = scope.launch {
            delay(delayMs)
            val fresh = ids.mapNotNull { id -> fetchOne(id).getOrNull() }
            staleJob = null
            if (fresh.isEmpty()) publish(snapshot) else replace(fresh)
        }
    }

    /** Stop a pending [refreshStale] (e.g. when the screen is paused). */
    fun cancelStaleRefresh() {
        staleJob?.cancel()
        staleJob = null
    }

    /** Swap in fresher copies of loaded rows, matched by id; rows not loaded are ignored. */
    fun replace(updated: List<T>) {
        if (updated.isEmpty()) return
        val byId = updated.associateBy(idOf)
        publish(snapshot.copy(items = snapshot.items.map { byId[idOf(it)] ?: it }))
    }

    companion object {
        const val MIN_VISIBLE = 20
        const val MAX_AUTO_PAGES = 5

        /** How often rows still being prepared on the server are re-checked. */
        const val STALE_REFRESH_MS = 3_000L

        /** Most rows re-checked per round. */
        const val MAX_STALE_REFRESH = 10

        /** Rounds before a row is given up on: 10 minutes at the default interval. */
        const val MAX_STALE_CHECKS = 200
    }
}

/** Canonical UTC `+00:00` form the server's `_normalize_iso_to_utc` stores. */
private val UTC_ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx")

/** Start of [date] in the device's zone, as the UTC ISO timestamp the server expects. */
fun startOfDayIso(date: LocalDate?, zone: ZoneId = ZoneId.systemDefault()): String? =
    date?.atStartOfDay(zone)?.withZoneSameInstant(ZoneOffset.UTC)?.format(UTC_ISO)

/** Last instant of [date] in the device's zone (the server's `until` is inclusive). */
fun endOfDayIso(date: LocalDate?, zone: ZoneId = ZoneId.systemDefault()): String? =
    date?.plusDays(1)?.atStartOfDay(zone)?.minusNanos(1_000)?.withZoneSameInstant(ZoneOffset.UTC)?.format(UTC_ISO)
