package com.daygle.aicamera.ui.timeline

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.TimelineResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineFilterTest {

    private val day = runBlocking {
        loadTimelineDay {
            Result.success(
                SessionManager.json.decodeFromString<TimelineResponse>(
                    """
                    {"camera": {"id": "front"}, "cameras": [{"id": "front"}],
                     "label_groups": {"animal": ["cat", "Dog"], "vehicle": ["car"], "boat": ["boat"]},
                     "recordings": [
                      {"id": 1, "event_id": 1, "trigger_type": "object", "trigger_label": "Cat", "labels": ["cat", "motion"],
                       "ai_labels": ["ladder"],
                       "event": {"id": 1, "metadata": {"ai_description": {"text": "A cat.", "tags": ["cat"]}}}},
                      {"id": 2, "event_id": 2, "trigger_type": "motion", "trigger_label": "motion", "labels": ["dog", "cat"]},
                      {"id": 3, "event_id": 3, "trigger_type": "sound", "trigger_label": "dog_bark", "labels": ["dog_bark"]},
                      {"id": 4, "event_id": 4, "trigger_type": "object", "trigger_label": "car", "labels": ["car"],
                       "events": [{"id": 5, "metadata": {"ai_description": {"tags": ["Cat"]}}}]},
                      {"id": 6, "event_id": null, "trigger_type": "continuous"}]}
                    """
                )
            )
        }.getOrThrow()
    }

    private fun matching(filter: TimelineFilter) =
        day.clips(null).map { it.id }.filter { filter.matches(day.contents.getValue(it), day.groups) }

    private fun options(filter: TimelineFilter = TimelineFilter()) = timelineOptions(day.contents.values, day.groups, filter)

    @Test
    fun noFilterKeepsEveryClip() {
        assertEquals(listOf(1, 2, 3, 4, 6), matching(TimelineFilter()))
        assertFalse(TimelineFilter().isActive)
    }

    @Test
    fun anObjectMatchesWhereverItWasSeenButNotAsAnAiTag() {
        assertEquals(listOf(1, 2), matching(TimelineFilter(label = "cat")))
        assertEquals(listOf(3), matching(TimelineFilter(label = "dog_bark")))
    }

    @Test
    fun aGroupMatchesAnyOfItsMembers() {
        assertEquals(listOf(1, 2), matching(TimelineFilter(label = "group:animal")))
        assertEquals(listOf(4), matching(TimelineFilter(label = "group:vehicle")))
        assertTrue(matching(TimelineFilter(label = "group:removed")).isEmpty())
    }

    @Test
    fun anAiTagMatchesApartFromObjectsAndCombinesWithThem() {
        assertEquals(listOf(1, 4), matching(TimelineFilter(aiTag = "cat")))
        assertEquals(listOf(4), matching(TimelineFilter(label = "car", aiTag = "cat")))
        assertTrue(matching(TimelineFilter(label = "dog", aiTag = "ladder")).isEmpty())
    }

    @Test
    fun onlyWhatTheDayHoldsIsOffered() {
        val options = options()
        assertEquals(listOf("animal" to 2, "vehicle" to 1), options.groups.map { it.value to it.count })
        assertEquals(listOf("car", "cat", "dog"), options.objects)
        assertEquals(listOf("dog_bark"), options.sounds)
        assertEquals(listOf("cat", "ladder"), options.aiTags)
        assertTrue(timelineOptions(emptyList(), day.groups, TimelineFilter()).isEmpty)
    }

    @Test
    fun aChoiceStaysListedOnADayWithoutItSoItCanBeCleared() {
        val none = timelineOptions(emptyList(), day.groups, TimelineFilter(label = "bird", aiTag = "kite"))
        assertEquals(listOf("bird"), none.objects)
        assertEquals(listOf("kite"), none.aiTags)
        assertEquals(listOf("boat"), timelineOptions(emptyList(), day.groups, TimelineFilter("group:boat")).groups.map { it.value })
        val removed = timelineOptions(emptyList(), emptyMap(), TimelineFilter("group:boat"))
        assertEquals(listOf("group:boat"), removed.groups.map { it.filterValue })
        assertTrue(removed.objects.isEmpty())
    }

    @Test
    fun anOlderServersClipsFilterByObjectWithoutGroups() {
        val clip = SessionManager.json.decodeFromString<Recording>("""{"id": 1, "trigger_label": "cat", "labels": ["person"]}""")
        assertTrue(TimelineFilter(label = "cat").matches(clip.contents(), emptyMap()))
        assertTrue(timelineOptions(listOf(clip.contents()), emptyMap(), TimelineFilter()).groups.isEmpty())
    }

    @Test
    fun theLanesMoveOnlyWhenNoMatchIsInView() {
        val clips = listOf(TimelineSegment(1, 200f, 5f), TimelineSegment(2, 900f, 5f))
        assertNull(scrollMinute(clips, 890f, 1000f))
        assertNull(scrollMinute(clips, 204f, 300f))
        assertEquals(170f, scrollMinute(clips, 300f, 400f))
        assertEquals(0f, scrollMinute(listOf(TimelineSegment(1, 10f, 1f)), 300f, 400f))
        assertNull(scrollMinute(emptyList(), 0f, 100f))
    }
}
