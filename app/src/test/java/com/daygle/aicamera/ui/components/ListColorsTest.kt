package com.daygle.aicamera.ui.components

import androidx.compose.ui.graphics.Color
import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.objectId
import com.daygle.aicamera.data.model.soundId
import com.daygle.aicamera.ui.events.colorLabel
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListColorsTest {

    private val cards = listOf(Color(0xFF161B22), Color(0xFFF6F8FA), Color.White, Color.Black)
    private val chosen = listOf(
        Color.Black, Color.White, Color.Yellow, Color.Blue, Color(0xFF808080), Color(0xFFA855F7), Color(0xFFF97316),
    )

    @Test
    fun `any chosen colour can be read on its tint in both themes`() {
        for (card in cards) for (color in chosen) {
            val (container, content) = tinted(color, card)
            assertTrue("$color on $card", contrastOf(container, content) >= 4.5f)
        }
    }

    @Test
    fun `a colour that already shows is left as chosen`() {
        val orange = Color(0xFFF97316)
        assertEquals(orange, visibleOn(Color(0xFF0D1117), orange, 3f))
        assertTrue(contrastOf(visibleOn(Color(0xFF0D1117), Color.Black, 3f), Color(0xFF0D1117)) >= 3f)
    }

    @Test
    fun `the contrast ratio runs from 1 to 21`() {
        assertEquals(1f, contrastOf(Color.Red, Color.Red), 0.001f)
        assertEquals(21f, contrastOf(Color.White, Color.Black), 0.01f)
    }

    @Test
    fun `a sound is found by the id the server keeps its colour under`() {
        assertEquals("dog_bark", soundId(listOf("Dog Bark")))
        assertEquals("doorbell", soundId(listOf(null, "sound", "person", " doorbell ", "dog_bark")))
        assertNull(soundId(listOf("sound", "motion", "dog", null)))
    }

    @Test
    fun `an event has the colour of the sound it is called after`() {
        // As the server stores a sound event: no detections, the sound in the metadata.
        assertEquals("smoke_alarm", Event(source = "sound", metadata = mapOf("label" to JsonPrimitive("smoke_alarm"))).colorLabel())
        val heard = listOf(Detection("dog_bark", 0.4), Detection("doorbell", 0.9))
        assertEquals("doorbell", Event(source = "sound", detections = heard).colorLabel())
        assertEquals("dog_bark", Event(source = "sound", triggerLabel = "dog_bark", detections = heard).colorLabel())
        assertEquals("doorbell", Event(source = "sound", triggerType = "sound", detections = heard).colorLabel())
    }

    @Test
    fun `an object is found by the label the server keeps its colour under`() {
        assertEquals("cell phone", objectId(listOf("motion", "dog_bark", " Cell Phone ", "person")))
        assertNull(objectId(listOf("motion", "alert", "dog_bark", null, "")))
    }

    @Test
    fun `an event has the colour of the object it is called after, and motion its own`() {
        val seen = listOf(Detection("motion", 1.0), Detection("dog", 0.5), Detection("person", 0.9))
        assertEquals("person", Event(source = "rtsp", detections = seen).colorLabel())
        assertEquals("dog", Event(source = "rtsp", triggerLabel = "dog", detections = seen).colorLabel())
        // A tripwire: the object is in the metadata.
        assertEquals("person", Event(source = "behaviour", metadata = mapOf("label" to JsonPrimitive("person"))).colorLabel())
        assertEquals("motion", Event(source = "motion", detections = listOf(Detection("Motion", 1.0))).colorLabel())
        assertEquals("motion", Event(source = "rtsp", triggerLabel = "motion").colorLabel())
        // Nothing to go by.
        assertNull(Event(source = "rtsp").colorLabel())
        // A bark heard while a dog was in view is still a sound.
        assertEquals("dog_bark", Event(source = "sound", triggerLabel = "dog_bark", detections = seen).colorLabel())
    }
}
