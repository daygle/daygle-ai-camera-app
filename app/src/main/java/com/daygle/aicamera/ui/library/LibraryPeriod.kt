package com.daygle.aicamera.ui.library

import java.time.LocalDate

/*
 * The time period of the Events, Recordings and Snapshots lists. They open on
 * today, as the web pages do; the date filter reaches further back.
 */

/** True when the period is today alone, the one the lists open on. */
internal fun isToday(start: LocalDate?, end: LocalDate?, today: LocalDate = LocalDate.now()): Boolean =
    start == today && end == today

/**
 * Keeps a list that shows "today" on today while the app stays open past
 * midnight. A period the user picked is never moved.
 */
internal class TodayWindow(private val now: () -> LocalDate = LocalDate::now) {
    private var today = now()

    /** The new day when [start]..[end] was today and the day has changed since; else null. */
    fun rolledOver(start: LocalDate?, end: LocalDate?): LocalDate? {
        val previous = today
        today = now()
        return today.takeIf { it != previous && isToday(start, end, previous) }
    }
}

private val ID_QUERY = Regex("""#?\d{1,18}""")

/**
 * True for a search that is one ID (`117582` or `#117582`). It names a single
 * row, which is looked up in the whole history and not only in the period.
 */
internal fun isIdQuery(query: String): Boolean = ID_QUERY.matches(query.trim())

/** What an empty list of [noun] says, so an empty day does not read as an empty server. */
internal fun emptyListMessage(
    noun: String,
    filtersActive: Boolean,
    start: LocalDate?,
    end: LocalDate?,
    today: LocalDate = LocalDate.now(),
): String = when {
    start == null && end == null -> if (filtersActive) "No $noun match your filters." else "No $noun on the server yet."
    isToday(start, end, today) ->
        (if (filtersActive) "No $noun today match your filters." else "No $noun today.") +
            " Change the time period to look further back."
    else -> if (filtersActive) "No $noun in this time period match your filters." else "No $noun in this time period."
}
