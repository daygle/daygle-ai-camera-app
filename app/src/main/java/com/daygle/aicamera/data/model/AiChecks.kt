package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** `GET /api/settings/ai-verification/stats`: how the vision model has been doing. */
@Serializable
data class AiCheckStats(
    val days: Int = 7,
    val confirmed: Int = 0,
    val filtered: Int = 0,
    /** Alerts sent without a verdict. */
    val unverified: Int = 0,
    @SerialName("avg_latency_ms") val averageMs: Double? = null,
    val health: AiModelHealth = AiModelHealth(),
)

@Serializable
data class AiModelHealth(
    /** `ok`, `error`, or `unknown` when it wasn't asked anything since the server started. */
    val state: String = "unknown",
    @SerialName("last_success_at") val lastSuccess: String? = null,
    @SerialName("last_error_at") val lastErrorAt: String? = null,
    @SerialName("last_error") val lastError: String? = null,
)

/** Settings to try without storing them. */
@Serializable
data class AiTestRequest(val settings: JsonObject)

/** What the model said about the latest event. */
@Serializable
data class AiTestResult(
    @SerialName("event_id") val eventId: Int? = null,
    @SerialName("latency_ms") val latencyMs: Double? = null,
    /** False when the server doesn't list the model; null when it can't tell. */
    @SerialName("model_listed") val modelListed: Boolean? = null,
    val message: String? = null,
    val verification: AiTestVerdicts? = null,
    /** What the model was shown, as a `data:` address. */
    val image: String? = null,
)

@Serializable
data class AiTestVerdicts(
    val status: String? = null,
    val reason: String? = null,
    val labels: Map<String, AiTestVerdict> = emptyMap(),
)

@Serializable
data class AiTestVerdict(
    val present: Boolean? = null,
    val unsure: Boolean = false,
    val reason: String? = null,
    val error: String? = null,
)

@Serializable
data class DescribePastRequest(val hours: Int)

/** How describing past events is going. */
@Serializable
data class DescribePastStatus(
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    @SerialName("finished_at") val finishedAt: String? = null,
)

/** `GET /api/settings/false-positives/stats`. */
@Serializable
data class FalsePositiveStats(
    val days: Int = 7,
    val ai: Int = 0,
    val user: Int = 0,
    @SerialName("purgeable_recordings") val purgeableRecordings: Int? = null,
    @SerialName("purgeable_events") val purgeableEvents: Int? = null,
)

@Serializable
data class FalsePositivePurge(
    @SerialName("recordings_purged") val recordings: Int = 0,
    @SerialName("events_purged") val events: Int = 0,
)

/** The model server built into the camera server, from `GET /api/settings/ollama`. */
@Serializable
data class OllamaStatus(
    @SerialName("openai_url") val url: String = "",
    val installed: Boolean = false,
    /** Whether it is running and answers. */
    val reachable: Boolean = false,
    val models: List<OllamaModel> = emptyList(),
    @SerialName("suggested_models") val suggested: List<SuggestedModel> = emptyList(),
    val pull: OllamaPull = OllamaPull(),
)

@Serializable
data class SuggestedModel(
    val name: String,
    @SerialName("size_gb") val sizeGb: Double = 0.0,
    /** The graphics memory it needs. */
    @SerialName("memory_gb") val memoryGb: Double = 0.0,
    val note: String = "",
)

/** The model download that is running, or the last one since the server started. */
@Serializable
data class OllamaPull(
    val running: Boolean = false,
    /** `download` or `update`. */
    val kind: String = "download",
    val model: String? = null,
    /** Bytes so far. */
    val completed: Long = 0,
    /** Bytes in all; 0 until known. */
    val total: Long = 0,
    /** Null until it has ended. */
    val ok: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class OllamaModelRequest(val model: String)

@Serializable
data class OllamaUpdateRequest(val models: List<String>)

/** Without [force], the server only looks again when its last look is hours old. */
@Serializable
data class OllamaCheckRequest(val force: Boolean)

@Serializable
data class OllamaModel(
    val name: String,
    val size: Long = 0,
    /** Whether it can look at pictures; null when that isn't known. */
    val vision: Boolean? = null,
    /** Null when that isn't known. */
    @SerialName("update_available") val updateAvailable: Boolean? = null,
    /** Why it could not be checked for updates. */
    @SerialName("update_error") val updateError: String? = null,
)
