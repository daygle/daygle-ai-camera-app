package com.daygle.aicamera.ui.sounds

import com.daygle.aicamera.data.CameraSounds
import com.daygle.aicamera.data.ListeningCamera
import com.daygle.aicamera.data.SoundRule
import com.daygle.aicamera.data.model.SoundClass
import com.daygle.aicamera.data.model.SoundStatus
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundsEditorTest {

    private val dog = SoundClass("dog_bark", "Dog Bark", threshold = 0.35, cooldown = 20.0)
    private val bell = SoundClass("doorbell", "Doorbell", threshold = 0.3, cooldown = 15.0)
    private val sounds = CameraSounds(JsonObject(emptyMap())).withEnabled(true).withRule(SoundRule.new(dog))
    private val camera = ListeningCamera("door", "Front Door", sounds)
    private val editor = SoundsEditor(camera)

    @Test
    fun `a sound turned off keeps its settings`() {
        val off = editor.withRule("dog_bark") { it.withConfidence(0.6) }.withSound(dog, false)
        assertFalse(off.sounds.rule("dog_bark")!!.enabled)
        assertEquals(0.6, off.withSound(dog, true).sounds.rule("dog_bark")!!.confidence)
        assertFalse(editor.withSound(dog, false).withSound(dog, true).changed)
    }

    @Test
    fun `a sound turned on starts with the server's defaults`() {
        val on = editor.withSound(bell, true)
        assertEquals(0.3, on.sounds.rule("doorbell")!!.confidence)
        assertTrue(on.sounds.rule("doorbell")!!.records)
        // Turned off again before it was saved, there is nothing to save.
        assertFalse(on.withSound(bell, false).changed)
        assertEquals(editor, editor.withSound(bell, false))
    }

    @Test
    fun `the list names what a camera listens for`() {
        val classes = listOf(bell, dog)
        assertEquals("Dog Bark", soundsNote(sounds, classes))
        assertEquals("Off · Doorbell, Dog Bark", soundsNote(sounds.withRule(SoundRule.new(bell)).withEnabled(false), classes))
        assertEquals("No sounds chosen", soundsNote(editor.withSound(dog, false).sounds, classes))
    }

    @Test
    fun `it says why a camera is not listened to`() {
        fun note(detector: String, backend: String = "yamnet_tflite", reason: String? = null) =
            listeningNote(editor, SoundStatus(running = true, detector = detector, backend = backend, backendReason = reason))
        assertEquals("Listening", note("listening"))
        assertEquals("Listening", note("detected:dog_bark"))
        // The listener keeps running through all of these.
        assertEquals("Not listening: no audio track in stream", note("unavailable: no audio track in stream"))
        assertEquals("Not listening: broken", note("listening", "unavailable", "broken"))
        assertEquals("Not listening: lost", note("error: lost"))
        assertEquals("Loading the server's sound model…", note("listening", "loading"))
        assertEquals("Not listening yet", listeningNote(editor, SoundStatus(detector = "stopped")))
        assertEquals("Not listening: this camera has no stream.", listeningNote(SoundsEditor(camera.copy(streams = false)), SoundStatus()))
        assertNull(listeningNote(editor, null))
    }

    @Test
    fun `it asks for a sound while none is chosen, and claims nothing about unsaved changes`() {
        val listening = SoundStatus(running = true, detector = "listening", backend = "yamnet_tflite")
        assertEquals("Not listening: choose a sound below.", listeningNote(editor.withSound(dog, false), listening))
        assertNull(listeningNote(editor.withSound(bell, true), listening))
        assertNull(listeningNote(SoundsEditor(camera.copy(sounds = sounds.withEnabled(false))), SoundStatus()))
    }
}
