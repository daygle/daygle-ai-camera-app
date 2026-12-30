package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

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
    /** The model, whatever size it was made for, e.g. `yolo11n`. */
    val id: String = "",
    /** The size it was made for, `640` or `640x384`; null when it is not installed. */
    @SerialName("export_size") val size: JsonPrimitive? = null,
    val description: String = "",
    @SerialName("approx_mb") val approxMb: Double? = null,
    val recommended: Boolean = false,
    /** Whether the server is set to use it. */
    val active: Boolean = false,
    @SerialName("can_delete") val canDelete: Boolean = true,
    /** Made by an earlier server, and better when made again. */
    @SerialName("update_for_close_ups") val updateForCloseUps: Boolean = false,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
    /** The version of the tool it was made with. */
    @SerialName("installed_version") val installedVersion: String? = null,
    /** The width the model was made for; null when it is not installed. */
    @SerialName("exported_imgsz") val width: Int? = null,
    /** Null when the server could not read the file. */
    @SerialName("export_info") val exportInfo: AiModelExport? = null,
)

/** The [size] is `640`, or `640x384` for a widescreen one. */
@Serializable
data class ModelDownloadRequest(val model: String, @SerialName("imgsz") val size: String)

/** `GET /api/settings/ai/check-model-updates`. */
@Serializable
data class ModelUpdateCheck(
    val error: String? = null,
    val models: List<LatestModel> = emptyList(),
)

@Serializable
data class LatestModel(val id: String, @SerialName("latest_version") val version: String? = null)

/** How a model file was made. */
@Serializable
data class AiModelExport(
    /** Whether it takes pictures of any size. Most only take the size they were made for. */
    @SerialName("flexible_input") val flexibleInput: Boolean = true,
)
