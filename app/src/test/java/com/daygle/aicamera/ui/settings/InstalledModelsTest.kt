package com.daygle.aicamera.ui.settings

import com.daygle.aicamera.data.ServerSettingsGroup.AI
import com.daygle.aicamera.data.ServerSettingsGroup.AI_CHECKS
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.OllamaModel
import com.daygle.aicamera.data.model.OllamaStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstalledModelsTest {
    private fun model(id: String, size: String, version: String?, active: Boolean = false) = AiModel(
        label = "$id $size", path = "models/$id-$size.onnx", installed = true, id = id, size = JsonPrimitive(size),
        installedVersion = version, active = active, canDelete = !active, sizeBytes = 100,
    )

    @Test
    fun comparesVersionsAsTheServerDoes() {
        assertTrue(newerVersion("8.4.10", "8.4.9"))
        assertTrue(newerVersion("8.4.1", "8.4"))
        assertTrue(newerVersion("8.4.1", "unknown"))
        assertFalse(newerVersion("8.4.1", "8.4.1"))
        assertFalse(newerVersion("8.3.9", "8.4.0"))
        assertFalse(newerVersion("unknown", "unknown"))
    }

    @Test
    fun offersAnUpdateForEachSizeThatIsBehind() {
        val state = ServerSettingsUiState(latestModels = mapOf("yolo11n" to "8.4.1"))
        assertTrue(state.hasUpdate(model("yolo11n", "640", "8.3.0")))
        assertFalse(state.hasUpdate(model("yolo11n", "640x384", "8.4.1")))
        assertFalse(state.hasUpdate(model("yolo11s", "640", "8.3.0")))
        assertTrue(state.hasUpdate(model("yolo11s", "640x384", "8.4.1").copy(updateForCloseUps = true)))
    }

    @Test
    fun anUpdateHasLandedOnceTheModelIsNoLongerTheOldOne() {
        val old = model("yolo11n", "640", "8.3.0")
        val update = ModelDownload(old, "640", updating = true)
        assertFalse(update.landedIn(listOf(old)))
        assertTrue(update.landedIn(listOf(old.copy(installedVersion = "8.4.1"))))
        assertTrue(update.landedIn(listOf(old.copy(sizeBytes = 101))))
        assertFalse(update.landedIn(emptyList()))
        assertTrue(ModelDownload(old, "640").landedIn(listOf(old)))
        assertEquals("Updated.", downloadNote(update.copy(step = DownloadStep.DONE)))
        val face = update.copy(model = old.copy(family = "face"), step = DownloadStep.DONE)
        assertEquals("Updated. It is now the Face Model.", downloadNote(face))
    }

    @Test
    fun keepsTheDetectionModelInUseAndTheOneAboutToBe() {
        val used = model("yolo11n", "640", null, active = true)
        val other = model("yolo11s", "640", null)
        val state = ServerSettingsUiState(server = JsonObject(mapOf(AI.section to JsonObject(mapOf("model_path" to JsonPrimitive(used.path))))))
        assertNotNull(state.keepReason(used))
        assertNull(state.keepReason(other))
        assertTrue(state.drafted(AI, "model_path", JsonPrimitive(other.path)).keepReason(other).orEmpty().contains("not saved"))
    }

    @Test
    fun anUpdateThatLostItsConnectionCanBeStartedAgain() {
        val old = model("yolo11n", "640", "8.3.0")
        val state = ServerSettingsUiState(
            loading = false, latestModels = mapOf("yolo11n" to "8.4.1"),
            modelDownload = ModelDownload(old, "640", DownloadStep.LOST, updating = true),
        )
        assertFalse(state.modelsBusy)
        assertTrue(state.hasUpdate(old))
        assertTrue(state.keepReason(old).orEmpty().contains("still be updating"))
        assertNull(state.keepReason(model("yolo11s", "640", null)))
        assertNull(state.copy(modelDownload = state.modelDownload?.copy(step = DownloadStep.FAILED)).keepReason(old))
    }

    @Test
    fun keepsTheVisionModelInUseAndTheOneAboutToBe() {
        val ollama = OllamaStatus("http://127.0.0.1:11434/v1", models = emptyList())
        fun state(url: String) = ServerSettingsUiState(server = JsonObject(mapOf(
            AI_CHECKS.section to JsonObject(mapOf("server_url" to JsonPrimitive(url), "model" to JsonPrimitive("moondream"))),
        )))
        val own = state("http://localhost:11434/v1")
        val used = OllamaModel("moondream:latest")
        val other = OllamaModel("gemma3:4b")
        assertNotNull(own.keepReason(used, ollama))
        assertNull(own.keepReason(other, ollama))
        // Switched away from, but the server still uses it until that is saved.
        val drafted = own.drafted(AI_CHECKS, "model", JsonPrimitive("gemma3:4b"))
        assertNotNull(drafted.keepReason(used, ollama))
        assertNotNull(drafted.keepReason(other, ollama))
        assertNull(state("http://10.0.0.9:11434/v1").keepReason(used, ollama))
    }

    @Test
    fun sumsUpALookForUpdates() {
        fun models(vararg updates: Boolean?) = updates.map { OllamaModel("m", updateAvailable = it) }
        assertEquals("Everything is up to date.", checkNote(models(false, false)))
        assertEquals("1 update available.", checkNote(models(true, false)))
        assertEquals("No updates found. 1 model couldn't be checked.", checkNote(models(false, null)))
        assertEquals("2 updates available. 1 model couldn't be checked.", checkNote(models(true, true, null)))
    }
}
