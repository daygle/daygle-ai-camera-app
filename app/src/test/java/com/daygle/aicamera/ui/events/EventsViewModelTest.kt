package com.daygle.aicamera.ui.events

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.AiVerdict
import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EventsViewModelTest {

    private val json = SessionManager.json

    @Test
    fun filtersByAiCheck() {
        val events = listOf(
            """{"id": 1, "metadata": {"ai_verification": {"status": "confirmed"}}}""",
            """{"id": 2, "metadata": {"ai_verification": {"status": "filtered"}}}""",
            """{"id": 3, "metadata": {"ai_verification": {"status": "unsure"}}}""",
            """{"id": 4, "metadata": {"ai_verification": {"status": "error"}}}""",
            """{"id": 5, "metadata": {"ai_verification": {"status": "skipped"}}}""",
            """{"id": 6, "metadata": {}}""",
        ).map { json.decodeFromString<Event>(it) }

        assertEquals(6, EventsViewModel.applyLocalFilters(events, EventsFilter()).size)
        fun ids(verdict: AiVerdict) =
            EventsViewModel.applyLocalFilters(events, EventsFilter(aiCheck = verdict)).map { it.id }
        assertEquals(listOf(1), ids(AiVerdict.CONFIRMED))
        assertEquals(listOf(2), ids(AiVerdict.FILTERED))
        assertEquals(listOf(3, 4, 5), ids(AiVerdict.UNVERIFIED))
    }

    @Test
    fun aiCheckIsSentToTheServerAndCountsAsAFilter() {
        val filter = EventsFilter(aiCheck = AiVerdict.FILTERED)
        assertEquals(AiVerdict.FILTERED, filter.toQuery().aiCheck)
        assertEquals("filtered", filter.toQuery().aiCheck?.queryValue)
        assertEquals(1, filter.activeCount())
        assertEquals(null, EventsFilter().toQuery().aiCheck)
    }

    @Test
    fun anEventWithAnObjectAndMotionIsListedUnderObject() {
        val events = listOf(
            """{"id": 1, "source": "front", "detections": [{"label": "motion", "confidence": 1.0}, {"label": "cat", "confidence": 0.6}]}""",
            """{"id": 2, "source": "front", "detections": [{"label": "motion", "confidence": 1.0}]}""",
        ).map { json.decodeFromString<Event>(it) }
        fun ids(mode: String) =
            EventsViewModel.applyLocalFilters(events, EventsFilter(selectedModes = setOf(mode))).map { it.id }
        assertEquals(listOf(1), ids("Object"))
        assertEquals(listOf(2), ids("Motion"))
    }

    @Test
    fun aSoundEventWithoutDetectionsIsSummedUpFromItsMetadata() {
        fun event(body: String) = json.decodeFromString<Event>("""{"id": 1, $body}""")
        val sound = event(""""source": "sound", "metadata": {"label": "dog_bark", "confidence": 0.8}""")
        assertEquals(listOf(Detection("dog_bark", 0.8)), sound.summaryDetections())
        assertTrue(event(""""source": "sound", "metadata": {"label": "dog_bark"}""").summaryDetections().isEmpty())
        assertTrue(event(""""source": "front", "metadata": {"label": "cat", "confidence": 0.8}""").summaryDetections().isEmpty())
    }
}
