package com.daygle.aicamera.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundColorsTest {

    private fun settings(json: String) = Json.parseToJsonElement(json).jsonObject
    private val stored = settings(
        """{"default_mode":"moving","labels":{"cat":"still"},"box_colors":{"person":"#ff5a5f","dog_bark":"#00FF00","odd":"red"},
            "group_box_colors":{"animal":"#fbbf24"},"later":1,"available_labels":["person"]}""",
    )

    @Test
    fun `the colours are read, without any that are none`() {
        assertEquals(mapOf("person" to "#ff5a5f", "dog_bark" to "#00ff00"), labelColors(stored))
        assertEquals(emptyMap<String, String>(), labelColors(settings("{}")))
    }

    @Test
    fun `a change leaves every other setting as it is`() {
        val others = stored - "available_labels" - "box_colors"
        val changed = withLabelColor(stored, "doorbell", "#123456")
        assertEquals(others, changed - "box_colors")
        assertEquals(labelColors(stored) + ("doorbell" to "#123456"), labelColors(changed))
        val reset = withLabelColor(stored, "dog_bark", null)
        assertEquals(others, reset - "box_colors")
        assertEquals(mapOf("person" to "#ff5a5f"), labelColors(reset))
    }

    @Test
    fun `a colour is entered with or without the hash`() {
        assertEquals("#ff5a5f", hexColor(" FF5A5F "))
        assertEquals("#ff5a5f", hexColor("#ff5a5f"))
        listOf("", "#", "red", "#ff5a5", "#ff5a5f0", "##ff5a5f").forEach { assertNull(hexColor(it)) }
    }
}
