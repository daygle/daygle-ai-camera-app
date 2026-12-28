package com.daygle.aicamera.ui.library

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.LibraryFacets
import com.daygle.aicamera.ui.events.EventsFilter
import com.daygle.aicamera.ui.events.EventsReady
import com.daygle.aicamera.ui.recordings.RecordingsFilter
import com.daygle.aicamera.ui.snapshots.SnapshotsFilter
import com.daygle.aicamera.ui.snapshots.SnapshotsReady
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupFilterTest {

    private fun facets(body: String) = SessionManager.json.decodeFromString<LibraryFacets>(body)

    @Test
    fun aGroupIsSentApartFromATagOfTheSameName() {
        val facets = facets(
            """{"labels": [{"value": "animal", "count": 1, "ai": true}], "groups": [{"value": "animal", "count": 3}]}"""
        )
        val group = facets.groups.single()
        assertEquals(3, group.count)

        val selected = setOf(group.filterValue)
        for (query in listOf(
            EventsFilter(selectedLabels = selected).toQuery(),
            RecordingsFilter(selectedLabels = selected).toQuery(),
            SnapshotsFilter(selectedLabels = selected).toQuery(),
        )) assertEquals("group:animal", query.label)
        assertTrue(facets.labels.none { it.value in selected })
        assertEquals(1, EventsFilter(selectedLabels = selected).activeCount())
    }

    @Test
    fun anOlderServerOffersNoGroups() {
        fun ready(facets: LibraryFacets?) =
            EventsReady(events = emptyList(), filtered = emptyList(), cameras = emptyList(), filter = EventsFilter(), facets = facets)
        assertTrue(ready(facets("""{"labels": [{"value": "cat", "count": 1}]}""")).availableGroups.isEmpty())
        assertTrue(ready(null).availableGroups.isEmpty())
    }

    @Test
    fun anAiTagIsItsOwnFilterBesideADetectedObject() {
        val facets = facets(
            """{"labels": [{"value": "cat", "count": 2}, {"value": "bowl", "count": 1, "ai": true}],
                "ai_tags": [{"value": "bowl", "count": 1}, {"value": "cat", "count": 3}]}"""
        )
        val queries = listOf(
            EventsFilter(selectedLabels = setOf("dog"), aiTag = "cat").toQuery(),
            RecordingsFilter(selectedLabels = setOf("dog"), aiTag = "cat").toQuery(),
            SnapshotsFilter(selectedLabels = setOf("dog"), aiTag = "cat").toQuery(),
        )
        for (query in queries) {
            assertEquals("dog", query.label)
            assertEquals("cat", query.aiTag)
        }
        val filter = SnapshotsFilter(selectedLabels = setOf("cat"))
        val ready = SnapshotsReady(snapshots = emptyList(), filtered = emptyList(), filter = filter, facets = facets)
        assertEquals(listOf("cat"), ready.availableLabels)
        assertEquals(listOf("bowl", "cat"), ready.availableAiTags)
        assertNull("choosing the detected cat does not choose the tag", ready.selectedAiTag)
        assertEquals("cat", ready.copy(filter = filter.copy(aiTag = "cat")).selectedAiTag)
        assertEquals(2, filter.copy(aiTag = "cat").activeCount())
    }

    @Test
    fun anOlderServerStillTakesATagAsTheLabel() {
        val facets = facets("""{"labels": [{"value": "cat", "count": 2}, {"value": "bowl", "count": 1, "ai": true}]}""")
        val ready = SnapshotsReady(
            snapshots = emptyList(), filtered = emptyList(),
            filter = SnapshotsFilter(selectedLabels = setOf("bowl")), facets = facets,
        )
        assertEquals(listOf("bowl"), ready.availableAiTags)
        assertEquals("bowl", ready.selectedAiTag)
    }
}
