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
    /** Null when the server could not read the file. */
    @SerialName("export_info") val exportInfo: AiModelExport? = null,
)

/** How a model file was made. */
@Serializable
data class AiModelExport(
    /** Whether it takes pictures of any size. Most only take the size they were made for. */
    @SerialName("flexible_input") val flexibleInput: Boolean = true,
)
