package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.SoundClass
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSoundsTest {

    private fun camera(json: String) = listeningCamera(Json.parseToJsonElement(json).jsonObject)
    private val door = camera(
        """{"id":"door","name":"Front Door","host":"10.0.0.5","detection":{"zones":[],"sound":{"enabled":true,"detection_interval_seconds":0.25,"rules":[
            {"class":"dog_bark","name":"Dog Bark","enabled":true,"record_on_detect":false,"confidence_threshold":0.35,"push_enabled":true,"active_start":"08:00","later":1},
            {"class":"doorbell","enabled":false,"confidence_threshold":0.3}]}}}""",
    )!!
    private val base = door.sounds
    private val dog = base.rule("dog_bark")!!
    private val bell = base.rule("doorbell")!!
    private val glass = SoundRule.new(SoundClass("glass_breaking", "Glass Breaking", threshold = 0.25, cooldown = 10.0))

    private fun SoundRule.with(key: String, value: String) = SoundRule(JsonObject(json + (key to JsonPrimitive(value))))

    @Test
    fun `a camera is read with its sounds`() {
        assertTrue(base.enabled)
        assertTrue(door.streams)
        assertEquals(listOf("dog_bark", "doorbell"), base.rules.map { it.sound })
        assertFalse(dog.records)
        assertTrue(bell.records)
        assertEquals(0.35, dog.confidence)
        val bare = camera("""{"id":"yard"}""")!!
        assertEquals("yard", bare.name)
        assertFalse(bare.sounds.enabled || bare.streams)
        assertNull(camera("""{"name":"No id"}"""))
    }

    @Test
    fun `an edit keeps everything it does not change`() {
        val edited = base.withRule(dog.withConfidence(0.5).withRecords(true)).withRule(glass)
        assertEquals(listOf("dog_bark", "doorbell", "glass_breaking"), edited.rules.map { it.sound })
        assertEquals(dog.json.keys, edited.rule("dog_bark")!!.json.keys)
        assertEquals(JsonPrimitive(0.25), edited.json["detection_interval_seconds"])
        assertEquals(base, edited.withRule(dog).withoutRule("glass_breaking"))
        assertEquals(dog, dog.withConfidence(0.35))
        assertEquals(edited.json, soundsBody(edited)["detection"]!!.jsonObject["sound"])
    }

    @Test
    fun `the check interval is kept as precise as the server stores it`() {
        assertEquals(0.25, base.interval)
        assertEquals(0.123, base.withInterval(0.12345).interval)
        assertEquals(base, base.withInterval(0.25))
        val theirs = base.withRule(dog.withConfidence(0.6))
        assertEquals(theirs.withInterval(0.5), mergeSounds(base, base.withInterval(0.5), theirs))
        assertNull(mergeSounds(base, base.withInterval(0.5), base.withInterval(0.1)))
        assertFalse(soundsSaved(base.withInterval(0.5), base))
        assertNull(CameraSounds(JsonObject(emptyMap())).interval)
    }

    @Test
    fun `what was changed elsewhere is kept`() {
        // An alert someone set up for the same sound, and another sound.
        val theirs = base.withRule(dog.with("active_start", "09:00")).withRule(bell.withEnabled(true))
        val mine = base.withRule(dog.withConfidence(0.5)).withRule(glass).withEnabled(false)
        val merged = mergeSounds(base, mine, theirs)!!
        assertFalse(merged.enabled)
        assertEquals(dog.with("active_start", "09:00").withConfidence(0.5), merged.rule("dog_bark"))
        assertTrue(merged.rule("doorbell")!!.enabled)
        assertEquals(glass, merged.rule("glass_breaking"))
        assertEquals(mine, mergeSounds(base, mine, base))
        assertEquals(theirs, mergeSounds(base, theirs, theirs))
    }

    @Test
    fun `the same setting changed in both places is not saved`() {
        val mine = base.withRule(dog.withConfidence(0.5))
        assertNull(mergeSounds(base, mine, base.withRule(dog.withConfidence(0.6))))
        assertNull(mergeSounds(base, mine, base.withoutRule("dog_bark")))
        assertNull(mergeSounds(base, base.withRule(glass), base.withRule(glass.withRecords(false))))
    }

    @Test
    fun `a save whose answer got lost is only taken as saved when it is there`() {
        val mine = base.withRule(glass)
        assertTrue(soundsSaved(mine, base.withRule(glass.with("push_enabled", "false"))))
        assertFalse(soundsSaved(mine, base))
        assertFalse(soundsSaved(mine, mine.withEnabled(false)))
    }
}
