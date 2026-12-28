package com.daygle.aicamera.ui.settings

import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.ServerSettingsGroup.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal enum class FieldKind { INTEGER, DECIMAL, BOOLEAN, CHOICE, TEXT, LIST, SECRET }

internal data class SettingField(
    val key: String,
    val label: String,
    val kind: FieldKind,
    val min: Double = 0.0,
    val max: Double = 0.0,
    val choices: List<String> = emptyList(),
    val allowBlank: Boolean = false,
    val help: String? = null,
) {
    fun display(value: JsonElement?): String = when (value) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
        is JsonPrimitive -> value.contentOrNull.orEmpty()
        else -> ""
    }

    // Null means invalid, not a value to send to the server.
    fun parse(value: JsonElement): JsonElement? {
        val raw = display(value).trim()
        return when (kind) {
            FieldKind.INTEGER -> raw.toLongOrNull()?.takeIf { it.toDouble() in min..max }?.let { JsonPrimitive(it) }
            FieldKind.DECIMAL -> raw.toDoubleOrNull()?.takeIf { it.isFinite() && it in min..max }?.let { JsonPrimitive(it) }
            FieldKind.BOOLEAN -> (value as? JsonPrimitive)?.booleanOrNull?.let { JsonPrimitive(it) }
            FieldKind.CHOICE -> raw.takeIf { it in choices }?.let { JsonPrimitive(it) }
            FieldKind.TEXT -> raw.takeIf { allowBlank || it.isNotBlank() }?.let { JsonPrimitive(it) }
            // Credentials are opaque: do not trim significant surrounding whitespace.
            // A blank input still means keep the existing credential.
            FieldKind.SECRET -> display(value).takeIf { it.isNotBlank() }?.let { JsonPrimitive(it) }
            FieldKind.LIST -> JsonArray(raw.split(',').map(String::trim).filter(String::isNotEmpty).map { JsonPrimitive(it) })
        }
    }

    val hint: String? get() = help ?: when (kind) {
        FieldKind.INTEGER -> "Allowed: ${min.toLong()}–${max.toLong()}"
        FieldKind.DECIMAL -> "Allowed: $min–$max"
        FieldKind.LIST -> "Comma-separated values"
        FieldKind.SECRET -> "Leave blank to keep the stored credential. Use the web dashboard to clear it."
        else -> null
    }
}

private fun integer(key: String, label: String, min: Long, max: Long, help: String? = null) =
    SettingField(key, label, FieldKind.INTEGER, min.toDouble(), max.toDouble(), help = help)
private fun decimal(key: String, label: String, min: Double, max: Double) =
    SettingField(key, label, FieldKind.DECIMAL, min, max)
private fun bool(key: String, label: String, help: String? = null) =
    SettingField(key, label, FieldKind.BOOLEAN, help = help)
private fun choice(key: String, label: String, vararg choices: String) =
    SettingField(key, label, FieldKind.CHOICE, choices = choices.toList())
private fun text(key: String, label: String, blank: Boolean = false) =
    SettingField(key, label, FieldKind.TEXT, allowBlank = blank)
private fun secret(key: String, label: String) = SettingField(key, label, FieldKind.SECRET)
internal data class FieldSection(val title: String, val fields: List<SettingField>)

internal val ServerSettingsGroup.label: String get() = when (this) {
    RECORDING -> "Recording & retention"
    LIVE -> "Live performance"
    GPU -> "GPU health"
    STORAGE -> "Storage directories"
    AUTH -> "Login security & proxies"
    TUNNEL -> "Cloudflare & LAN access"
    AI -> "AI models & inference"
    FACE_RECOGNITION -> "Face recognition"
    PUSH -> "Push delivery"
    EMAIL -> "Email delivery"
}

internal val ServerSettingsGroup.warning: String? get() = when (this) {
    RECORDING -> "Changes may restart capture. Lower retention or storage limits may remove older recordings."
    STORAGE -> "Changing server paths may restart capture and does not move existing media."
    AUTH -> "Restrict trusted proxies to infrastructure you control. Login changes can affect access."
    TUNNEL -> "Changing tunnel or loopback settings may interrupt access. Keep another way to reach the server."
    AI -> "Saving reloads the detector. Select an installed model path; use the web dashboard to download models."
    FACE_RECOGNITION -> "Changing the embedding model may require re-enrolling people."
    else -> null
}

internal val ServerSettingsGroup.sections: List<FieldSection> get() = when (this) {
    RECORDING -> listOf(
        FieldSection("Recording clips", listOf(
            integer("pre_event_seconds", "Pre-event buffer (seconds)", 0, 300),
            integer("post_event_seconds", "Post-event buffer (seconds)", 0, 300),
            integer("extension_step_seconds", "Clip extension (seconds)", 0, 300),
            integer("max_clip_seconds", "Maximum clip length (seconds)", 1, 3600),
            integer("chunk_duration_seconds", "Recording chunk (seconds)", 60, 86400),
        )),
        FieldSection("Retention", listOf(
            integer("retention_days", "Retention (days)", 1, 3650),
            integer("max_storage_gb", "Maximum storage (GB)", 1, 100000),
            bool("auto_purge_enabled", "Automatic cleanup"),
        )),
    )
    LIVE -> listOf(
        FieldSection("Detection timing", listOf(
            bool("background_detection_enabled", "Background detection"),
            bool("adaptive_detection_enabled", "Adaptive detection cadence"),
            decimal("detection_interval_seconds", "Object detection interval (seconds)", 0.1, 10.0),
            decimal("face_detection_interval_seconds", "Face detection interval (seconds)", 0.1, 10.0),
            integer("periodic_scan_interval_seconds", "Periodic scan (seconds; 0 disables)", 0, 3600),
            decimal("motion_object_grace_seconds", "Motion grace period (seconds)", 0.0, 10.0),
        )),
        FieldSection("Detection confirmation", listOf(
            integer("detection_confirm_frames", "Required detections", 1, 10),
            integer("detection_confirm_window", "Confirmation window (frames)", 1, 30),
            decimal("detection_confirm_iou", "Minimum overlap (IoU)", 0.0, 0.9),
            decimal("detection_confirm_skip_confidence", "Skip confirmation confidence (0 disables)", 0.0, 1.0),
        )),
        FieldSection("Object detection", listOf(
            bool("always_run_object_detection", "Always run object detection"),
            bool("object_detection_region_boost", "Region boost"),
            choice("object_detection_tiling", "Detection tiling", "off", "2x2", "3x3", "4x4"),
            choice("object_detection_low_light", "Low light enhancement", "off", "auto", "on"),
            bool("object_detection_second_look", "Second look"),
            bool("object_detection_ai_near_miss", "AI near miss"),
        )),
        FieldSection("Motion detection", listOf(
            choice("motion_algorithm", "Motion algorithm", "mog2", "diff"),
            bool("motion_denoise", "Denoise"),
            choice("motion_shadow_suppression", "Shadow suppression", "off", "auto", "on"),
            integer("motion_pixel_threshold", "Pixel threshold", 1, 255),
            decimal("motion_gate_fraction", "Motion gate fraction", 0.0001, 0.5),
            decimal("motion_scale_fraction", "Motion scale fraction", 0.001, 1.0),
            decimal("motion_background_alpha", "Background learning rate", 0.001, 0.5),
            integer("motion_frame_width", "Motion frame width", 40, 640),
            integer("motion_frame_height", "Motion frame height", 30, 480),
        )),
        FieldSection("Events & display", listOf(
            decimal("event_debounce_seconds", "Event debounce (seconds)", 0.0, 300.0),
            integer("detection_history_minutes", "Detection history (minutes)", 1, 120),
            integer("snapshot_refresh_ms", "Snapshot refresh (ms)", 150, 5000),
            integer("detection_status_refresh_ms", "Detection status refresh (ms)", 100, 15000),
            integer("ingest_frame_fps", "Ingest frame rate (FPS)", 1, 30),
            integer("snapshot_quality", "Snapshot quality (2 best, 31 lowest)", 2, 31),
            choice("video_decode", "Video decoding", "auto", "gpu", "cpu"),
        )),
    )
    GPU -> listOf(FieldSection("Temperature thresholds", listOf(
        integer("gpu_temp_warn_c", "Warning (°C)", 30, 120),
        integer("gpu_temp_critical_c", "Critical (°C)", 40, 150),
    )))
    STORAGE -> listOf(FieldSection("Server paths", listOf(
        text("data_dir", "Data directory"),
        text("snapshots_dir", "Snapshots directory"),
        text("events_dir", "Events directory"),
        text("recordings_dir", "Recordings directory"),
    )))
    AUTH -> listOf(
        FieldSection("Login security", listOf(
            decimal("session_timeout_hours", "Session timeout (hours)", 0.25, 720.0),
            integer("max_login_attempts", "Maximum login attempts", 1, 100),
            integer("lockout_minutes", "Account lockout (minutes)", 1, 1440),
            integer("rate_limit_max_attempts", "Rate limit attempts", 1, 100),
            integer("rate_limit_window_seconds", "Rate limit window (seconds)", 10, 3600),
            decimal("rate_limit_base_delay", "Base delay (seconds)", 0.5, 60.0),
            decimal("rate_limit_max_delay", "Maximum delay (seconds)", 5.0, 3600.0),
        )),
        FieldSection("Network", listOf(SettingField("trusted_proxies", "Trusted proxy IPs / CIDRs", FieldKind.LIST))),
    )
    TUNNEL -> listOf(FieldSection("Cloudflare Tunnel", listOf(
        bool("autostart", "Start tunnel automatically"),
        bool("tunnel_loopback_only", "Loopback-only access when tunnel is configured"),
        secret("token", "Replace tunnel token"),
    )))
    AI -> listOf(
        FieldSection("Primary detector", listOf(
            bool("enabled", "Enable AI detection"),
            text("model_path", "Installed ONNX model path"),
            text("labels_path", "Labels file"),
            integer("input_size", "Input size (pixels)", 32, 2048),
            decimal("confidence", "Minimum confidence", 0.0, 1.0),
            decimal("iou_threshold", "IoU threshold", 0.0, 1.0),
            choice("confidence_only_nms", "Confidence-only NMS", "auto", "on", "off"),
            integer("keypoint_count", "Keypoint count", 0, 32),
        )),
        FieldSection("Inference", listOf(
            choice("device", "Device", "auto", "cpu", "cuda"),
            choice("precision", "Precision", "fp32", "fp16", "int8"),
            choice("execution_mode", "Execution mode", "parallel", "sequential"),
            integer("gpu_mem_limit", "GPU memory limit (bytes; 0 unlimited)", 0, Long.MAX_VALUE),
            integer("inference_threads", "Inference threads", 1, 32),
            integer("max_concurrent_inferences", "Concurrent inferences", 1, 16),
            bool("use_io_binding", "CUDA I/O binding"),
        )),
        FieldSection("Face detector", listOf(
            bool("face_enabled", "Enable secondary face detector"),
            text("face_model_path", "Installed face model path", true),
            text("face_labels_path", "Face labels file"),
            integer("face_keypoint_count", "Face keypoints", 0, 32),
            decimal("face_confidence", "Face confidence", 0.0, 1.0),
            bool("face_require_person", "Require person detection"),
        )),
    )
    FACE_RECOGNITION -> listOf(FieldSection("Recognition", listOf(
        bool("enabled", "Enable face recognition"),
        text("model_path", "Installed embedding model path", true),
        text("model_id", "Embedding model ID"),
        decimal("match_threshold", "Match threshold", 0.0, 1.0),
        integer("retention_days", "Identity retention (days; 0 unlimited)", 0, Int.MAX_VALUE.toLong()),
        integer("min_face_pixels", "Minimum face pixels (0 disables)", 0, Int.MAX_VALUE.toLong()),
        bool("auto_enrich_enabled", "Automatically enrich embeddings"),
    )))
    PUSH -> listOf(FieldSection("ntfy", listOf(
        bool("enabled", "Enable push notifications"),
        text("server_url", "ntfy server URL"),
        text("topic", "Shared topic", true),
        choice("priority", "Priority", "min", "low", "default", "high", "urgent"),
        text("username", "Username", true),
        secret("password", "Replace password"),
    )))
    EMAIL -> listOf(FieldSection("SMTP", listOf(
        bool("enabled", "Enable email delivery"),
        text("host", "SMTP host", true),
        integer("port", "SMTP port", 1, 65535),
        text("username", "Username", true),
        secret("password", "Replace password"),
        text("from_address", "From address", true),
        bool("use_tls", "STARTTLS"),
        bool("use_ssl", "Implicit TLS"),
        bool("verify_tls", "Verify TLS certificates"),
    )))
}
internal val ServerSettingsGroup.fields: List<SettingField> get() = sections.flatMap { it.fields }

/**
 * What is wrong with [fields], or null. Only the [edited] ones are checked: a
 * stored value the app has no choice for (the server accepts more tiling
 * layouts than it lists) must not stop another setting from being saved.
 */
internal fun validateServerSettings(
    group: ServerSettingsGroup,
    fields: JsonObject,
    edited: Set<String> = fields.keys,
): String? {
    for (field in group.fields) {
        if (field.key !in edited) continue
        val value = fields[field.key] ?: continue
        if (field.kind == FieldKind.SECRET && field.display(value).isBlank()) continue
        if (field.parse(value) == null) return "Invalid ${field.label}."
    }
    fun number(key: String) = (fields[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
    fun anyEdited(vararg keys: String) = keys.any { it in edited }
    if (group == GPU && anyEdited("gpu_temp_critical_c", "gpu_temp_warn_c") && number("gpu_temp_critical_c")?.let { critical ->
            number("gpu_temp_warn_c")?.let { critical <= it }
        } == true) return "GPU critical temperature must be above warning temperature."
    if (group == AUTH && anyEdited("rate_limit_max_delay", "rate_limit_base_delay") && number("rate_limit_max_delay")?.let { max ->
            number("rate_limit_base_delay")?.let { max < it }
        } == true) return "Maximum delay must be at least the base delay."
    if (group == LIVE && anyEdited("detection_confirm_window", "detection_confirm_frames") && number("detection_confirm_window")?.let { window ->
            number("detection_confirm_frames")?.let { window < it }
        } == true) return "Confirmation window must be at least the required detections."
    return null
}
