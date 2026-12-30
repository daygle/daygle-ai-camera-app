package com.daygle.aicamera.ui.settings

import com.daygle.aicamera.data.CloudflareAccessRequiredException
import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.OllamaStatus
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class ModelDownloadsTest {
    private val models = SessionManager.json.decodeFromString<List<AiModel>>(
        """[{"id":"yolo11n","variant_id":"yolo11n-new","label":"YOLO11n · Nano","path":"models/yolo11n.onnx","installed":false,"family":"object","approx_mb":5},
            {"id":"yolo11n","label":"YOLO11n · Nano · 640×640","path":"models/yolo11n-640.onnx","installed":true,"family":"object","export_size":640},
            {"id":"yolo11n","label":"YOLO11n · Nano · 640×384","path":"models/yolo11n-640x384.onnx","installed":true,"family":"object","export_size":"640x384"},
            {"id":"yolo11n-face","label":"YOLO11n · Face","path":"models/yolo11n-face.onnx","installed":false,"family":"face","export_size":null}]""",
    )

    @Test
    fun offersEachModelOnceAndKnowsTheSizesInstalled() {
        val state = ServerSettingsUiState().withModels(models)
        assertEquals(listOf("yolo11n", "yolo11n-face"), state.downloadableModels.map { it.id })
        assertEquals(listOf("models/yolo11n-640.onnx", "models/yolo11n-640x384.onnx"), state.installedModels.map { it.path })
        assertEquals(listOf("640", "640x384"), MODEL_SIZES.map { it.first }.filter { state.installedModels.hasSize("yolo11n", it) })
        assertFalse(state.installedModels.hasSize("yolo11n-face", "640"))
        val recommended = models[0].copy(id = "yolo26s", recommended = true)
        assertEquals("yolo26s", ServerSettingsUiState().withModels(models + recommended).downloadableModels.first().id)
    }

    @Test
    fun aDroppedConnectionIsNotAFailedInstall() {
        fun http(code: Int) = HttpException(Response.error<Unit>(code, "".toResponseBody()))
        assertTrue(listOf(SocketTimeoutException(), IOException("unexpected end of stream"), http(502), http(524)).all(::mayStillBeInstalling))
        assertFalse(listOf(ConnectException(), CloudflareAccessRequiredException(), http(400), http(500), http(503)).any(::mayStillBeInstalling))
    }

    @Test
    fun saysHowInstallingADetectionModelIsGoing() {
        val download = ModelDownload(models[0], "640x384")
        assertEquals("Installing YOLO11n · Nano · 640×384 Widescreen…", downloadNote(download))
        assertEquals("Installed YOLO11n · Nano · 640×384 Widescreen. Choose it under Detection Model to use it.", downloadNote(download.copy(step = DownloadStep.DONE)))
        assertTrue(downloadNote(ModelDownload(models[3], "640", DownloadStep.DONE)).endsWith("It is now the Face Model."))
        assertEquals("Couldn't install YOLO11n · Nano · 640×384 Widescreen. No space.", downloadNote(download.copy(step = DownloadStep.FAILED, error = "No space.")))
    }

    private fun ollama(pull: String, seen: Boolean = true) = AiChecksUiState(
        ollama = SessionManager.json.decodeFromString<OllamaStatus>(
            """{"openai_url":"http://127.0.0.1:11434/v1","reachable":true,"pull":$pull,"models":[
                {"name":"moondream:latest","size":1,"vision":true},{"name":"llama3.2:3b","size":1,"vision":false}]}""",
        ),
        pulled = seen,
    )

    @Test
    fun saysHowAVisionModelDownloadIsGoing() {
        assertNull(pullNote(ollama("""{"running":false,"model":null,"ok":null}"""), emptyList()))
        assertEquals("Downloading moondream…", pullNote(ollama("""{"running":true,"model":"moondream","total":0}"""), emptyList()))
        assertEquals(
            "Downloading moondream: 50% (850 MB of 1.7 GB)",
            pullNote(ollama("""{"running":true,"model":"moondream","completed":850000000,"total":1700000000}"""), emptyList()),
        )
        val done = """{"running":false,"model":"moondream","ok":true}"""
        assertEquals("Downloaded moondream. Choose it under Model to use it.", pullNote(ollama(done), listOf("moondream:latest")))
        assertEquals("Downloaded moondream. To use it, set Server URL to http://127.0.0.1:11434/v1 and Model to moondream.", pullNote(ollama(done), emptyList()))
        // One that ended before the page was opened is no news.
        assertNull(pullNote(ollama(done, seen = false), emptyList()))
        assertTrue(pullNote(ollama("""{"running":false,"model":"llama3.2:3b","ok":true}"""), emptyList()).orEmpty().contains("can't read pictures"))
        assertEquals("Couldn't download nope. Not found.", pullNote(ollama("""{"running":false,"model":"nope","ok":false,"error":"Not found."}"""), emptyList()))
    }
}
