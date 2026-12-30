package com.daygle.aicamera.ui.components

import androidx.compose.ui.graphics.Color
import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.soundId
import com.daygle.aicamera.ui.events.soundId
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundListColorsTest {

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
        assertEquals("smoke_alarm", Event(source = "sound", metadata = mapOf("label" to JsonPrimitive("smoke_alarm"))).soundId())
        val heard = listOf(Detection("dog_bark", 0.4), Detection("doorbell", 0.9))
        assertEquals("doorbell", Event(source = "sound", detections = heard).soundId())
        assertEquals("dog_bark", Event(source = "sound", triggerLabel = "dog_bark", detections = heard).soundId())
        assertEquals("doorbell", Event(source = "sound", triggerType = "sound", detections = heard).soundId())
    }
}
