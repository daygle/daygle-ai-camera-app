package com.daygle.aicamera.ui.library

import com.daygle.aicamera.ui.events.EventsFilter
import com.daygle.aicamera.ui.recordings.RecordingsFilter
import com.daygle.aicamera.ui.snapshots.SnapshotsFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LibraryPeriodTest {

    private val monday = LocalDate.of(2026, 3, 2)
    private val tuesday = monday.plusDays(1)

    @Test
    fun everyListOpensOnToday() {
        val queries = listOf(EventsFilter().toQuery(), RecordingsFilter().toQuery(), SnapshotsFilter().toQuery())
        for (query in queries) {
            assertEquals(startOfDayIso(LocalDate.now()), query.since)
            assertEquals(endOfDayIso(LocalDate.now()), query.until)
        }
        // The period the list opens on is not a filter the user set.
        assertEquals(0, EventsFilter().activeCount())
        assertFalse(EventsFilter().hasCustomPeriod)
        assertFalse(SnapshotsFilter().hasCustomPeriod)
    }

    @Test
    fun theDateFilterReachesFurtherBack() {
        val earlier = EventsFilter(dateStart = monday, dateEnd = tuesday)
        assertEquals(startOfDayIso(monday), earlier.toQuery().since)
        assertEquals(endOfDayIso(tuesday), earlier.toQuery().until)
        assertTrue(earlier.hasCustomPeriod)

        val anytime = EventsFilter(dateStart = null, dateEnd = null)
        assertNull(anytime.toQuery().since)
        assertNull(anytime.toQuery().until)
        assertTrue(anytime.hasCustomPeriod)
    }

    @Test
    fun anIdIsLookedUpInTheWholeHistory() {
        for (id in listOf("117582", "#117582", " #12 ")) {
            for (query in listOf(
                EventsFilter(query = id).toQuery(),
                RecordingsFilter(query = id).toQuery(),
                SnapshotsFilter(query = id).toQuery(),
            )) {
                assertNull(id, query.since)
                assertNull(id, query.until)
            }
        }
        for (text in listOf("cat", "camera 2", "#", "")) assertNotNull(text, EventsFilter(query = text).toQuery().since)
    }

    @Test
    fun todayFollowsTheDateButAPickedPeriodStays() {
        var now = monday
        val window = TodayWindow { now }
        assertNull(window.rolledOver(monday, monday))
        now = tuesday
        assertEquals(tuesday, window.rolledOver(monday, monday))
        // Already moved on, so nothing more to do.
        assertNull(window.rolledOver(tuesday, tuesday))

        now = tuesday.plusDays(1)
        assertNull(window.rolledOver(monday, tuesday))
        now = tuesday.plusDays(2)
        assertNull(window.rolledOver(null, null))
    }

    @Test
    fun anEmptyDayDoesNotReadAsAnEmptyServer() {
        assertEquals(
            "No events today. Change the time period to look further back.",
            emptyListMessage("events", false, monday, monday, today = monday),
        )
        assertEquals(
            "No events today match your filters. Change the time period to look further back.",
            emptyListMessage("events", true, monday, monday, today = monday),
        )
        assertEquals("No events in this time period.", emptyListMessage("events", false, monday, monday, today = tuesday))
        assertEquals("No events on the server yet.", emptyListMessage("events", false, null, null))
        assertEquals("No events match your filters.", emptyListMessage("events", true, null, null))
    }
}
