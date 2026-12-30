package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One entry of `GET /api/settings/ai/models`: an installed model file, or one that could be downloaded. */
@Serializable
data class AiModel(
    /** Name and size, e.g. "YOLO11n · Nano · 640×384". */
    val label: String,
    /** As the settings store it, e.g. `models/yolo11n-640x384.onnx`. */
    val path: String,
    val installed: Boolean = false,
    /** `object` or `face`. */
    val family: String = "object",
    /** The width the model was made for; null when it is not installed. */
    @SerialName("exported_imgsz") val width: Int? = null,
)
