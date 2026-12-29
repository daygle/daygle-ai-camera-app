package com.daygle.aicamera.ui

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.isMotionLabel
import com.daygle.aicamera.data.model.isSoundLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

class FormatTest {

    @Test
    fun labelsAreClassifiedAlikeInATurkishLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertTrue(isMotionLabel("MOTION"))
            assertTrue(isSoundLabel("BABY CRYING"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun parseTimestamp_acceptsOffsetAndNaiveForms() {
        assertEquals(
            OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.ofHours(2)),
            parseTimestamp("2026-01-02T03:04:05+02:00"),
        )
        // Naive timestamps are treated as UTC.
        assertEquals(
            OffsetDateTime.of(2026, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC),
            parseTimestamp("2026-01-02T03:04:05"),
        )
    }

    @Test
    fun parseTimestamp_returnsNullForGarbage() {
        assertNull(parseTimestamp(null))
        assertNull(parseTimestamp(""))
        assertNull(parseTimestamp("yesterday"))
    }

    @Test
    fun datePickerHelpersUseUtcMidnightInEveryDeviceZone() {
        val date = LocalDate.of(2026, 1, 15)
        val millis = datePickerMillis(date)
        // Material 3's pickers read and write the selected day as UTC midnight.
        assertEquals(Instant.parse("2026-01-15T00:00:00Z").toEpochMilli(), millis)
        assertEquals(date, datePickerDate(millis))
        // Neighbouring days stay neighbouring, so a round trip cannot shift.
        assertEquals(LocalDate.of(2026, 1, 16), datePickerDate(datePickerMillis(LocalDate.of(2026, 1, 16))))
        assertNull(datePickerMillis(null))
        assertNull(datePickerDate(null))
    }

    @Test
    fun detectionClassification() {
        assertTrue(isSoundDetection("Sound", null, null, emptyList()))
        assertTrue(isSoundDetection("front", null, null, listOf("Glass Breaking")))
        assertTrue(isMotionDetection(null, "MOTION", null, emptyList()))
        assertTrue(isMotionDetection("front", null, "movement", emptyList()))
        assertFalse(isSoundDetection("front", "object", "person", listOf("car")))
        assertFalse(isMotionDetection("front", "object", "person", listOf("car")))
    }

    @Test
    fun formatDuration_formatsMinutesAndSeconds() {
        assertEquals("1:05", formatDuration(65.9))
        assertEquals("0:00", formatDuration(-3.0))
    }

    @Test
    fun formatMotionFraction_matchesServerPills() {
        assertEquals("3.4%", formatMotionFraction(0.034))
        assertEquals("<0.1%", formatMotionFraction(0.0004))
        assertEquals("0.0%", formatMotionFraction(0.0))
        assertEquals("42%", formatMotionFraction(0.42))
        assertEquals("100%", formatMotionFraction(1.7))
    }

    @Test
    fun formatDetectionSummary_showsMotionShareWhenKnown() {
        val summary = formatDetectionSummary(
            listOf(
                Detection("person", 0.92),
                Detection("motion", 1.0, motionFraction = 0.034),
                Detection("motion", 0.5),
            )
        )
        assertEquals("Person (92%), Motion (3.4%), Motion (50%)", summary)
    }

    @Test
    fun anObjectFoundBesideMotionIsAnObjectDetection() {
        // The server stores the motion that woke the detector with the cat it found.
        assertFalse(isMotionDetection("front", null, null, listOf("motion", "cat")))
        assertFalse(isMotionDetection("rtsp", "alert", "motion", listOf("cat")))
        assertTrue(isMotionDetection("rtsp", "alert", "motion", listOf("motion")))
        // A bark heard during a clip a person started does not make it a sound clip.
        assertFalse(isSoundDetection("rtsp", "alert", "person", listOf("person", "dog_bark")))
        assertTrue(isSoundDetection("rtsp", "alert", "dog_bark", listOf("dog_bark")))
    }

    @Test
    fun rowsAreNamedAfterTheObjectBeforeTheMotion() {
        val json = SessionManager.json
        val event = json.decodeFromString<Event>(
            """{"id": 1, "detections": [{"label": "motion", "confidence": 1.0}, {"label": "cat", "confidence": 0.6}]}"""
        )
        assertEquals("cat", event.topLabel)
        val motion = json.decodeFromString<Event>("""{"id": 2, "detections": [{"label": "motion", "confidence": 1.0}]}""")
        assertEquals("motion", motion.topLabel)

        fun title(body: String) = json.decodeFromString<Recording>("""{"id": 3, "trigger_type": "alert", $body}""").topLabel
        assertEquals("cat", title(""""trigger_label": "motion", "labels": ["bird", "cat"], "label_confidences": {"bird": 0.3, "cat": 0.7}"""))
        assertEquals("person", title(""""trigger_label": "person", "labels": ["cat"]"""))
        assertEquals("motion", title(""""trigger_label": "motion", "labels": []"""))
        assertEquals("dog_bark", title(""""trigger_label": "dog_bark", "labels": ["dog_bark"]"""))
    }

    @Test
    fun formatDetectionSummary_roundsConfidence() {
        // 0.29 * 100 is 28.999999999999996 in floating point.
        assertEquals("Cat (29%)", formatDetectionSummary(listOf(Detection("cat", 0.29))))
    }

    @Test
    fun aReplyThatIsNotJsonIsNotQuotedToTheUser() {
        val error = runCatching { SessionManager.json.decodeFromString<Event>("<html>Sign in</html>") }.exceptionOrNull()!!
        assertEquals("The server sent an unexpected response. Check the server address.", error.friendlyMessage())
    }
}
