package com.daygle.aicamera.ui.settings

import com.daygle.aicamera.data.ServerSettingsGroup.GPU
import com.daygle.aicamera.data.ServerSettingsGroup.RECORDING
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSettingsStateTest {
    private val recording = JsonObject(mapOf(
        "pre_event_seconds" to JsonPrimitive(4),
        "post_event_seconds" to JsonPrimitive(10),
        "retention_days" to JsonPrimitive(30),
        "max_storage_gb" to JsonPrimitive(100),
        "auto_purge_enabled" to JsonPrimitive(true),
    ))
    private val gpu = JsonObject(mapOf(
        "gpu_temp_warn_c" to JsonPrimitive(70),
        "gpu_temp_critical_c" to JsonPrimitive(90),
    ))
    private val server = JsonObject(mapOf("recording" to recording, "system" to gpu))

    @Test
    fun savingRecordingPreservesGpuDraftAndRecordingEditsMadeInFlight() {
        val submitted = ServerSettingsUiState().reloaded(server).copy(drafts = mapOf(
            "pre_event_seconds" to JsonPrimitive("006"),
            "post_event_seconds" to JsonPrimitive("12"),
            "gpu_temp_warn_c" to JsonPrimitive("75"),
        ))
        val payload = submitted.payload(RECORDING)
        assertEquals(JsonPrimitive(6), payload["pre_event_seconds"])
        assertFalse("gpu_temp_warn_c" in payload)
        val inFlight = submitted.copy(saving = RECORDING, drafts = submitted.drafts +
            ("post_event_seconds" to JsonPrimitive("")))
        val refreshedRecording = JsonObject(recording + mapOf(
            "pre_event_seconds" to JsonPrimitive(7),
            "post_event_seconds" to JsonPrimitive(12),
        ))
        val saved = inFlight.saved(RECORDING, submitted, payload,
            JsonObject(server + ("recording" to refreshedRecording)))

        assertEquals(JsonPrimitive(7), saved.values(RECORDING)["pre_event_seconds"])
        assertEquals(JsonPrimitive(""), saved.values(RECORDING)["post_event_seconds"])
        assertEquals(JsonPrimitive("75"), saved.values(GPU)["gpu_temp_warn_c"])
        assertNotNull(validateServerSettings(RECORDING, saved.payload(RECORDING)))
        assertNull(validateServerSettings(GPU, saved.payload(GPU)))
        assertNull(saved.saving)
    }

    @Test
    fun reloadClearsInvalidDraftAndValidationError() {
        val invalid = ServerSettingsUiState().reloaded(server).copy(
            drafts = mapOf("gpu_temp_warn_c" to JsonPrimitive("")),
            error = "Missing or invalid GPU warning temperature.",
        )
        assertNotNull(validateServerSettings(GPU, invalid.payload(GPU)))

        val reloaded = invalid.reloaded(server)
        assertTrue(reloaded.drafts.isEmpty())
        assertEquals(JsonPrimitive(70), reloaded.values(GPU)["gpu_temp_warn_c"])
        assertNull(reloaded.error)
        assertNull(validateServerSettings(GPU, reloaded.payload(GPU)))
    }

    @Test
    fun successfulWriteKeepsSubmittedValueIfRefreshFails() {
        val submitted = ServerSettingsUiState().reloaded(server).copy(
            drafts = mapOf("gpu_temp_warn_c" to JsonPrimitive("75")),
        )
        val saved = submitted.saved(GPU, submitted, submitted.payload(GPU), null)
        assertEquals(JsonPrimitive(75), saved.values(GPU)["gpu_temp_warn_c"])
        assertTrue(saved.drafts.isEmpty())
    }
}
