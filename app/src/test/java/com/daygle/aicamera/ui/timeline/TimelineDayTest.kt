package com.daygle.aicamera.ui.timeline

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.TimelineCamera
import com.daygle.aicamera.data.model.TimelineResponse
import com.daygle.aicamera.data.model.TimelineSegmentDto
import com.daygle.aicamera.ui.isContinuous
import com.daygle.aicamera.ui.isMotion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TimelineDayTest {

    private val cameras = listOf("front", "back", "side").map { TimelineCamera(it, it) }
    private val starts = mapOf("front" to 300.0, "back" to 100.0, "side" to 200.0)

    /** As the server answers: one camera's clips, its first camera when none is named. */
    private fun response(cameraId: String?): TimelineResponse {
        val camera = cameras.first { it.id == (cameraId ?: "front") }
        val clip = TimelineSegmentDto(id = cameras.indexOf(camera) + 1, timelineStartSeconds = starts.getValue(camera.id))
        return TimelineResponse(camera = camera, cameras = cameras, recordings = listOf(clip))
    }

    @Test
    fun aDayHoldsEveryCamerasClipsOldestFirst() = runBlocking {
        val asked = mutableListOf<String?>()
        val day = loadTimelineDay { id -> asked += id; Result.success(response(id)) }.getOrThrow()
        assertEquals(listOf(null, "back", "side"), asked)
        assertEquals(cameras, day.cameras)
        assertEquals(listOf(2, 3, 1), day.clips(null).map { it.id })
        assertEquals(listOf(3), day.clips("side").map { it.id })
        assertTrue(day.clips("gone").isEmpty())
    }

    @Test
    fun aCameraThatCannotBeReadIsNotLeftOutSilently() = runBlocking {
        val day = loadTimelineDay { id ->
            if (id == "side") Result.failure(IOException("offline")) else Result.success(response(id))
        }
        assertEquals("offline", day.exceptionOrNull()?.message)
    }

    @Test
    fun aServerWithNoCamerasIsAnEmptyDay() = runBlocking {
        val day = loadTimelineDay { Result.success(TimelineResponse()) }.getOrThrow()
        assertTrue(day.clips(null).isEmpty())
    }

    @Test
    fun alwaysOnRecordingIsToldFromEventClips() {
        fun segment(json: String) = SessionManager.json.decodeFromString<TimelineSegmentDto>(json)
        assertTrue(segment("""{"id": 1, "event_id": null, "trigger_type": "continuous", "labels": ["person"]}""").isContinuous())
        val eventClip = segment("""{"id": 2, "event_id": 9, "trigger_type": "continuous", "trigger_label": "motion"}""")
        assertFalse(eventClip.isContinuous())
        assertTrue(eventClip.isMotion())
    }
}
