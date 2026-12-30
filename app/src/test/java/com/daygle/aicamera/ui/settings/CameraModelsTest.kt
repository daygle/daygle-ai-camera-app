package com.daygle.aicamera.ui.settings

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.CameraModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraModelsTest {
    /** As the server answers, with a camera on the default, one on its own model and one whose file is gone. */
    private val all = SessionManager.json.decodeFromString<CameraModels>(
        """{"default_model":{"model_path":"models/yolo26s-768.onnx","labels_path":"models/coco.names"},
        "cameras":[
        {"id":"front","name":"Front Door","model_path":null,"labels_path":null,"source":"default","model_name":"YOLO26s","model_exists":true},
        {"id":"yard","name":"","model_path":"models/yolo11n.onnx","source":"assigned","model_name":"YOLO11n","model_exists":true},
        {"id":"shed","name":"Shed","model_path":"models/old.onnx","source":"assigned","model_name":"old","model_exists":false}],
        "models":[{"path":"models/yolo11n.onnx","label":"YOLO11n","family":"object","assignable":true},
        {"path":"models/yolo26s-768.onnx","label":"YOLO26s","family":"object","assignable":true},
        {"path":"models/face.onnx","label":"Face","family":"face","assignable":false}]}""",
    )

    @Test
    fun offersTheDefaultAndTheObjectModels() {
        assertEquals(
            listOf(null to "Default (YOLO26s)", "models/yolo11n.onnx" to "YOLO11n", "models/yolo26s-768.onnx" to "YOLO26s"),
            all.options(all.cameras[0]),
        )
        assertEquals("yard", all.cameras[1].displayName)
    }

    @Test
    fun keepsAModelWhoseFileIsGoneInTheChoices() {
        assertTrue(all.options(all.cameras[2]).contains("models/old.onnx" to "old (File Missing)"))
    }

    @Test
    fun namesADefaultThatIsNotListed() {
        assertEquals("Default (YOLO26s)", all.copy(models = emptyList()).defaultLabel())
        assertEquals("Default (yolo26s-768.onnx)", all.copy(models = emptyList(), cameras = emptyList()).defaultLabel())
        assertEquals("Default", CameraModels().defaultLabel())
    }

    @Test
    fun keepsAModelThatACameraRuns() {
        val state = ServerSettingsUiState(loading = false, cameraModels = all)
        val model = AiModel(label = "YOLO11n", path = "models/yolo11n.onnx", installed = true, id = "yolo11n")
        assertEquals("It is in use by yard. To delete it, choose another under Camera Models.", state.keepReason(model))
        val moved = state.copy(cameraModels = all.with(all.cameras[1].copy(path = null)))
        assertNull(moved.keepReason(model))
        assertEquals(3, moved.cameraModels?.cameras?.size)
    }
}
