package com.daygle.aicamera.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoDelete
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.ui.graphics.vector.ImageVector
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.ServerSettingsGroup.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

internal enum class FieldKind { INTEGER, DECIMAL, BOOLEAN, CHOICE, TEXT, LIST, SECRET, TIME }

internal data class SettingField(
    val key: String,
    val label: String,
    val kind: FieldKind,
    val min: Double = 0.0,
    val max: Double = 0.0,
    val choices: List<String> = emptyList(),
    /** How choices read on screen, where [choiceLabel] doesn't know them. */
    val choiceLabels: Map<String, String> = emptyMap(),
    /** Whether the server stores the choice as a number. */
    val numeric: Boolean = false,
    val allowBlank: Boolean = false,
    val help: String? = null,
    val unit: String? = null,
    /** What a value of 0 means, when it is not simply none. */
    val zero: String? = null,
) {
    fun display(value: JsonElement?): String = when (value) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
        is JsonPrimitive -> value.contentOrNull.orEmpty()
        else -> ""
    }

    /** The entries of a [FieldKind.LIST] value. */
    fun entries(value: JsonElement?): List<String> = display(value).split(',').map(String::trim).filter(String::isNotEmpty)

    fun labelOf(choice: String): String = choiceLabels[choice] ?: choiceLabel(choice)

    /** The value as its row shows it: "10 seconds", "Off", "Automatic". */
    fun summary(value: JsonElement?): String {
        val raw = display(value)
        if (value == null) return "Server Default"
        if (raw.isBlank()) return "Not Set"
        return when (kind) {
            FieldKind.CHOICE -> labelOf(raw)
            FieldKind.INTEGER, FieldKind.DECIMAL -> {
                val number = raw.toDoubleOrNull() ?: return raw
                if (number == 0.0 && zero != null) return zero
                val text = plainNumber(raw)
                when {
                    unit == null -> text
                    unit == "°C" -> text + unit
                    number == 1.0 -> "$text ${unit.removeSuffix("s")}"
                    else -> "$text $unit"
                }
            }
            else -> raw
        }
    }

    // Null means invalid, not a value to send to the server.
    fun parse(value: JsonElement): JsonElement? {
        val raw = display(value).trim()
        return when (kind) {
            FieldKind.INTEGER -> raw.toLongOrNull()?.takeIf { it.toDouble() in min..max }?.let { JsonPrimitive(it) }
            FieldKind.DECIMAL -> raw.toDoubleOrNull()?.takeIf { it.isFinite() && it in min..max }?.let { JsonPrimitive(it) }
            FieldKind.BOOLEAN -> (value as? JsonPrimitive)?.booleanOrNull?.let { JsonPrimitive(it) }
            FieldKind.CHOICE -> raw.takeIf { it in choices }?.let { if (numeric) JsonPrimitive(it.toLong()) else JsonPrimitive(it) }
            FieldKind.TEXT -> raw.takeIf { allowBlank || it.isNotBlank() }?.let { JsonPrimitive(it) }
            // Credentials are opaque: do not trim significant surrounding whitespace.
            // A blank input still means keep the existing credential.
            FieldKind.SECRET -> display(value).takeIf { it.isNotBlank() }?.let { JsonPrimitive(it) }
            FieldKind.TIME -> parseClock(raw)?.let { JsonPrimitive(it.toString()) }
            FieldKind.LIST -> JsonArray(entries(value).map { JsonPrimitive(it) })
        }
    }

    /** The allowed values and what they mean, shown where the value is edited. */
    val hint: String? get() {
        val allowed = when (kind) {
            FieldKind.INTEGER -> if (max >= Int.MAX_VALUE) null else "Allowed: ${min.toLong()} to ${max.toLong()}."
            FieldKind.DECIMAL -> "Allowed: ${plainNumber(min.toString())} to ${plainNumber(max.toString())}."
            FieldKind.LIST -> "Separate values with commas."
            FieldKind.SECRET -> "Leave blank to keep the stored one. Clear it in the web dashboard."
            else -> null
        }
        val meaning = when (zero) {
            null -> null
            "Off" -> "0 turns it off."
            else -> "0 is ${zero.lowercase(Locale.ROOT)}."
        }
        return listOfNotNull(help ?: allowed, meaning).joinToString(" ").ifEmpty { null }
    }
}

/** A number without a trailing ".0" or an exponent. */
internal fun plainNumber(value: String): String =
    value.toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: value

/** How a choice reads on screen; the server is still sent the value itself. */
internal fun choiceLabel(value: String): String = when (value) {
    "mog2", "gpu", "cpu", "fp32", "fp16", "int8" -> value.uppercase(Locale.ROOT)
    "cuda" -> "GPU (CUDA)"
    "diff" -> "Simple Difference"
    "auto" -> "Automatic"
    else -> value.replaceFirstChar { it.uppercase(Locale.ROOT) }
}

private fun integer(
    key: String, label: String, min: Long, max: Long,
    unit: String? = null, zero: String? = null, help: String? = null,
) = SettingField(key, label, FieldKind.INTEGER, min.toDouble(), max.toDouble(), help = help, unit = unit, zero = zero)
private fun decimal(key: String, label: String, min: Double, max: Double, unit: String? = null, zero: String? = null) =
    SettingField(key, label, FieldKind.DECIMAL, min, max, unit = unit, zero = zero)
private fun bool(key: String, label: String, help: String? = null) =
    SettingField(key, label, FieldKind.BOOLEAN, help = help)
private fun choice(key: String, label: String, vararg choices: String) =
    SettingField(key, label, FieldKind.CHOICE, choices = choices.toList())
private fun choice(key: String, label: String, choices: Map<String, String>, numeric: Boolean = false) =
    SettingField(key, label, FieldKind.CHOICE, choices = choices.keys.toList(), choiceLabels = choices, numeric = numeric)
private fun text(key: String, label: String, blank: Boolean = false) =
    SettingField(key, label, FieldKind.TEXT, allowBlank = blank)
private fun secret(key: String, label: String, help: String? = null) = SettingField(key, label, FieldKind.SECRET, help = help)

/** `640x384` at the end of the file name of a model made for widescreen cameras. */
private val WIDESCREEN_MODEL = Regex("""[-_](\d{2,4})x(\d{2,4})(?:\.onnx)?$""", RegexOption.IGNORE_CASE)

/**
 * The size of a widescreen model, from its file name as the server reads it.
 * Null for a square one. A widescreen model ignores the Input Size setting,
 * as that is a single number.
 */
internal fun widescreenSize(modelPath: String): String? {
    val (width, height) = WIDESCREEN_MODEL.find(modelPath)?.destructured ?: return null
    return if (width.toInt() == height.toInt()) null else "$width×$height"
}

/**
 * The size the chosen detection model works at whatever the Input Size setting
 * says. Null when the setting decides, or when that can't be told.
 */
internal fun fixedInputSize(state: ServerSettingsUiState): String? {
    val stored = state.baseline(AI)
    fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val path = state.values(AI).text("model_path")
    widescreenSize(path)?.let { return it }
    val width = state.installedModels.firstOrNull { it.path == path && it.exportInfo?.flexibleInput == false }?.width
    if (width != null) return "$width×$width"
    // Any other file, once it runs at another size than the setting asks for.
    val setting = stored.text("input_size")
    return stored.text("model_input_size").takeIf { path == stored.text("model_path") && it.isNotEmpty() && it != "$setting×$setting" }
}

/** Which installed models an AI setting chooses from. Null when it does not choose one. */
internal fun modelFamily(group: ServerSettingsGroup, field: SettingField): String? = when {
    group != AI -> null
    field.key == "model_path" -> "object"
    field.key == "face_model_path" -> "face"
    else -> null
}

internal const val VISION_MODEL = "model"

/** The lists of cameras; an empty one means every camera. */
internal val CAMERA_LISTS = setOf("camera_ids", "ai_check_camera_ids")

private val DESCRIPTIONS =
    mapOf("off" to "Off", "tags" to "Tags Only", "description" to "Description Only", "both" to "Description and Tags")

internal const val BACKUP_DRIVE = "drive"
internal const val BACKUP_WEEKDAY = "weekday"

/** As the server counts them. */
private val WEEKDAYS =
    listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        .withIndex().associate { (index, day) -> index.toString() to day }

internal data class FieldSection(val title: String, val icon: ImageVector, val fields: List<SettingField>)

internal val ServerSettingsGroup.label: String get() = when (this) {
    RECORDING -> "Recording & Retention"
    LIVE -> "Live Performance"
    GPU -> "GPU Health"
    STORAGE -> "Storage Directories"
    AUTH -> "Login Security & Proxies"
    TUNNEL -> "Cloudflare & LAN Access"
    AI -> "AI Models & Inference"
    AI_CHECKS -> "AI Checking & Descriptions"
    FALSE_POSITIVES -> "False Positives"
    FACE_RECOGNITION -> "Face Recognition"
    PUSH -> "Push Delivery"
    EMAIL -> "Email Delivery"
    CAMERA_OFFLINE -> "Camera Offline Alerts"
    BACKUP -> "Automatic Backups"
}

internal val ServerSettingsGroup.subtitle: String get() = when (this) {
    RECORDING -> "Clip length, retention and storage limits"
    LIVE -> "Object and motion detection, live view"
    GPU -> "Temperature warning levels"
    STORAGE -> "Where the server keeps its files"
    AUTH -> "Session timeout, lockout and trusted proxies"
    TUNNEL -> "Remote access through Cloudflare"
    AI -> "Detection model, confidence and device"
    AI_CHECKS -> "The vision model that checks alerts and describes events"
    FALSE_POSITIVES -> "Checking every event with AI, and cleaning up"
    FACE_RECOGNITION -> "Matching and how long faces are kept"
    PUSH -> "ntfy server and topic"
    EMAIL -> "SMTP server and sender"
    CAMERA_OFFLINE -> "When to tell you a camera stopped responding"
    BACKUP -> "Save a copy to another drive on a schedule"
}

internal val ServerSettingsGroup.icon: ImageVector get() = when (this) {
    RECORDING -> Icons.Filled.VideoLibrary
    LIVE -> Icons.Filled.Sensors
    GPU -> Icons.Filled.Thermostat
    STORAGE -> Icons.Filled.Folder
    AUTH -> Icons.Filled.Security
    TUNNEL -> Icons.Filled.Cloud
    AI -> Icons.Filled.Psychology
    AI_CHECKS -> Icons.Filled.AutoAwesome
    FALSE_POSITIVES -> Icons.Filled.FilterAlt
    FACE_RECOGNITION -> Icons.Filled.Face
    PUSH -> Icons.Filled.NotificationsActive
    EMAIL -> Icons.Filled.Email
    CAMERA_OFFLINE -> Icons.Filled.VideocamOff
    BACKUP -> Icons.Filled.Backup
}

internal val ServerSettingsGroup.warning: String? get() = when (this) {
    RECORDING -> "Changes may restart capture. Lower retention or storage limits may remove older recordings."
    STORAGE -> "Changing server paths may restart capture and does not move existing media."
    AUTH -> "Restrict trusted proxies to infrastructure you control. Login changes can affect access."
    TUNNEL -> "Changing tunnel or loopback settings may interrupt access. Keep another way to reach the server."
    AI -> "Saving reloads the detector. Download new models in the web dashboard."
    FACE_RECOGNITION -> "Changing the embedding model may require re-enrolling people."
    else -> null
}

/** What to confirm before saving [values], if anything. */
internal fun saveWarning(group: ServerSettingsGroup, values: JsonObject): String? = when {
    group != FALSE_POSITIVES -> group.warning
    (values["purge_enabled"] as? JsonPrimitive)?.booleanOrNull != true -> null
    else -> "With purging on, false positive recordings and snapshots older than the time set here are deleted. They can't be recovered."
}

internal val ServerSettingsGroup.sections: List<FieldSection> get() = when (this) {
    RECORDING -> listOf(
        FieldSection("Recording Clips", Icons.Filled.Videocam, listOf(
            integer("pre_event_seconds", "Pre-Event Buffer", 0, 300, unit = "seconds"),
            integer("post_event_seconds", "Post-Event Buffer", 0, 300, unit = "seconds"),
            integer("extension_step_seconds", "Clip Extension", 0, 300, unit = "seconds"),
            integer("max_clip_seconds", "Maximum Clip Length", 1, 3600, unit = "seconds"),
            integer("chunk_duration_seconds", "Recording Chunk", 60, 86400, unit = "seconds"),
        )),
        FieldSection("Retention", Icons.Filled.AutoDelete, listOf(
            integer("retention_days", "Retention", 1, 3650, unit = "days"),
            integer("max_storage_gb", "Maximum Storage", 1, 100000, unit = "GB"),
            bool("auto_purge_enabled", "Automatic Cleanup"),
        )),
    )
    LIVE -> listOf(
        FieldSection("Detection Timing", Icons.Filled.Timer, listOf(
            bool("background_detection_enabled", "Background Detection"),
            bool("adaptive_detection_enabled", "Adaptive Detection Cadence"),
            decimal("detection_interval_seconds", "Object Detection Interval", 0.1, 10.0, unit = "seconds"),
            decimal("face_detection_interval_seconds", "Face Detection Interval", 0.1, 10.0, unit = "seconds"),
            integer("periodic_scan_interval_seconds", "Periodic Scan", 0, 3600, unit = "seconds", zero = "Off"),
            decimal("motion_object_grace_seconds", "Motion Grace Period", 0.0, 10.0, unit = "seconds"),
        )),
        FieldSection("Detection Confirmation", Icons.Filled.DoneAll, listOf(
            integer("detection_confirm_frames", "Required Detections", 1, 10),
            integer("detection_confirm_window", "Confirmation Window", 1, 30, unit = "frames"),
            decimal("detection_confirm_iou", "Minimum Overlap (IoU)", 0.0, 0.9),
            decimal("detection_confirm_skip_confidence", "Skip Confirmation Confidence", 0.0, 1.0, zero = "Off"),
        )),
        FieldSection("Object Detection", Icons.Filled.CenterFocusStrong, listOf(
            bool("always_run_object_detection", "Always Run Object Detection"),
            bool("object_detection_region_boost", "Region Boost"),
            choice("object_detection_tiling", "Detection Tiling", "off", "2x2", "3x3", "4x4"),
            choice("object_detection_low_light", "Low Light Enhancement", "off", "auto", "on"),
            bool("object_detection_second_look", "Second Look"),
            bool("object_detection_ai_near_miss", "AI Near Miss"),
        )),
        FieldSection("Motion Detection", Icons.AutoMirrored.Filled.DirectionsRun, listOf(
            choice("motion_algorithm", "Motion Algorithm", "mog2", "diff"),
            bool("motion_denoise", "Denoise"),
            choice("motion_shadow_suppression", "Shadow Suppression", "off", "auto", "on"),
            integer("motion_pixel_threshold", "Pixel Threshold", 1, 255),
            decimal("motion_gate_fraction", "Motion Gate Fraction", 0.0001, 0.5),
            decimal("motion_scale_fraction", "Motion Scale Fraction", 0.001, 1.0),
            decimal("motion_background_alpha", "Background Learning Rate", 0.001, 0.5),
            integer("motion_frame_width", "Motion Frame Width", 40, 640),
            integer("motion_frame_height", "Motion Frame Height", 30, 480),
        )),
        FieldSection("Events & Display", Icons.Filled.Tv, listOf(
            decimal("event_debounce_seconds", "Event Debounce", 0.0, 300.0, unit = "seconds"),
            integer("detection_history_minutes", "Detection History", 1, 120, unit = "minutes"),
            integer("snapshot_refresh_ms", "Snapshot Refresh", 150, 5000, unit = "ms"),
            integer("detection_status_refresh_ms", "Detection Status Refresh", 100, 15000, unit = "ms"),
            integer("ingest_frame_fps", "Ingest Frame Rate", 1, 30, unit = "FPS"),
            integer("snapshot_quality", "Snapshot Quality", 2, 31, help = "From 2 (best) to 31 (lowest)."),
            choice("video_decode", "Video Decoding", "auto", "gpu", "cpu"),
        )),
    )
    GPU -> listOf(FieldSection("Temperature Thresholds", Icons.Filled.Thermostat, listOf(
        integer("gpu_temp_warn_c", "Warning", 30, 120, unit = "°C"),
        integer("gpu_temp_critical_c", "Critical", 40, 150, unit = "°C"),
    )))
    STORAGE -> listOf(FieldSection("Server Paths", Icons.Filled.Folder, listOf(
        text("data_dir", "Data Directory"),
        text("snapshots_dir", "Snapshots Directory"),
        text("events_dir", "Events Directory"),
        text("recordings_dir", "Recordings Directory"),
    )))
    AUTH -> listOf(
        FieldSection("Login Security", Icons.Filled.Lock, listOf(
            decimal("session_timeout_hours", "Session Timeout", 0.25, 720.0, unit = "hours"),
            integer("max_login_attempts", "Maximum Login Attempts", 1, 100),
            integer("lockout_minutes", "Account Lockout", 1, 1440, unit = "minutes"),
            integer("rate_limit_max_attempts", "Rate Limit Attempts", 1, 100),
            integer("rate_limit_window_seconds", "Rate Limit Window", 10, 3600, unit = "seconds"),
            decimal("rate_limit_base_delay", "Base Delay", 0.5, 60.0, unit = "seconds"),
            decimal("rate_limit_max_delay", "Maximum Delay", 5.0, 3600.0, unit = "seconds"),
        )),
        FieldSection("Network", Icons.Filled.Lan, listOf(SettingField("trusted_proxies", "Trusted Proxy IPs / CIDRs", FieldKind.LIST))),
    )
    TUNNEL -> listOf(FieldSection("Cloudflare Tunnel", Icons.Filled.Cloud, listOf(
        bool("autostart", "Start Tunnel Automatically"),
        bool("tunnel_loopback_only", "Loopback-Only Access", help = "Used once the tunnel is set up."),
        secret("token", "Tunnel Token"),
    )))
    AI -> listOf(
        FieldSection("Primary Detector", Icons.Filled.Psychology, listOf(
            bool("enabled", "Enable AI Detection"),
            text("model_path", "Detection Model"),
            text("labels_path", "Labels File"),
            integer("input_size", "Input Size", 32, 2048, unit = "pixels"),
            decimal("confidence", "Minimum Confidence", 0.0, 1.0),
            decimal("iou_threshold", "IoU Threshold", 0.0, 1.0),
            choice("confidence_only_nms", "Confidence-Only NMS", "auto", "on", "off"),
            integer("keypoint_count", "Keypoint Count", 0, 32),
        )),
        FieldSection("Inference", Icons.Filled.Memory, listOf(
            choice("device", "Device", "auto", "cpu", "cuda"),
            choice("precision", "Precision", "fp32", "fp16", "int8"),
            choice("execution_mode", "Execution Mode", "parallel", "sequential"),
            integer("gpu_mem_limit", "GPU Memory Limit", 0, Long.MAX_VALUE, unit = "bytes", zero = "Unlimited"),
            integer("inference_threads", "Inference Threads", 1, 32),
            integer("max_concurrent_inferences", "Concurrent Inferences", 1, 16),
            bool("use_io_binding", "CUDA I/O Binding"),
        )),
        FieldSection("Face Detector", Icons.Filled.Face, listOf(
            bool("face_enabled", "Enable Secondary Face Detector"),
            text("face_model_path", "Face Model", true),
            text("face_labels_path", "Face Labels File"),
            integer("face_keypoint_count", "Face Keypoints", 0, 32),
            decimal("face_confidence", "Face Confidence", 0.0, 1.0),
            bool("face_require_person", "Require Person Detection"),
        )),
    )
    AI_CHECKS -> listOf(
        FieldSection("Model Server", Icons.Filled.Dns, listOf(
            text("server_url", "Server URL"),
            text(VISION_MODEL, "Model"),
            secret("api_key", "API Key", help = "Only if the server needs one. A stored key stays hidden."),
            integer("timeout_seconds", "Timeout", 3, 120, unit = "seconds"),
        )),
        FieldSection("Descriptions & Search", Icons.Filled.Description, listOf(
            choice("describe_alerts", "Alert Events", DESCRIPTIONS),
            choice("describe_other_events", "Other Events", DESCRIPTIONS),
            SettingField("camera_ids", "Cameras", FieldKind.LIST),
        )),
    )
    FALSE_POSITIVES -> listOf(
        FieldSection("AI Check", Icons.Filled.AutoAwesome, listOf(
            bool("ai_check", "Check All Object Events", help = "The vision model marks events where nothing is really there. It never delays an alert or overrides a person."),
            SettingField("ai_check_camera_ids", "Cameras", FieldKind.LIST),
        )),
        FieldSection("Cleanup", Icons.Filled.AutoDelete, listOf(
            bool("purge_enabled", "Purge False Positives", help = "Deletes their recordings and snapshots. They can't be recovered."),
            integer("purge_after_hours", "Purge After", 1, 720, unit = "hours"),
            bool("purge_include_ai", "Purge AI-Marked", help = "When off, only those a person marked."),
            bool("purge_include_viewers", "Purge Viewer-Marked", help = "When off, only those an administrator or the AI marked."),
        )),
    )
    FACE_RECOGNITION -> listOf(FieldSection("Recognition", Icons.Filled.Face, listOf(
        bool("enabled", "Enable Face Recognition"),
        text("model_path", "Installed Embedding Model Path", true),
        text("model_id", "Embedding Model ID"),
        decimal("match_threshold", "Match Threshold", 0.0, 1.0),
        integer("retention_days", "Identity Retention", 0, Int.MAX_VALUE.toLong(), unit = "days", zero = "Unlimited"),
        integer("min_face_pixels", "Minimum Face Pixels", 0, Int.MAX_VALUE.toLong(), zero = "Off"),
        bool("auto_enrich_enabled", "Automatically Enrich Embeddings"),
    )))
    PUSH -> listOf(FieldSection("ntfy", Icons.Filled.NotificationsActive, listOf(
        bool("enabled", "Enable Push Notifications"),
        text("server_url", "ntfy Server URL"),
        text("topic", "Shared Topic", true),
        choice("priority", "Priority", "min", "low", "default", "high", "urgent"),
        text("username", "Username", true),
        secret("password", "Password"),
    )))
    EMAIL -> listOf(FieldSection("SMTP", Icons.Filled.Email, listOf(
        bool("enabled", "Enable Email Delivery"),
        text("host", "SMTP Host", true),
        integer("port", "SMTP Port", 1, 65535),
        text("username", "Username", true),
        secret("password", "Password"),
        text("from_address", "From Address", true),
        bool("use_tls", "STARTTLS"),
        bool("use_ssl", "Implicit TLS"),
        bool("verify_tls", "Verify TLS Certificates"),
    )))
    CAMERA_OFFLINE -> listOf(FieldSection("Offline Alerts", Icons.Filled.VideocamOff, listOf(
        bool("enabled", "Camera Offline Alerts", help = "Choose who gets them in Settings > Alerts."),
        integer("offline_delay_minutes", "Offline Delay", 1, 60, unit = "minutes"),
    )))
    BACKUP -> listOf(FieldSection("Schedule", Icons.Filled.Schedule, listOf(
        bool("enabled", "Automatic Backups", help = "If one fails, the people who get camera offline alerts are told."),
        text(BACKUP_DRIVE, "Backup Drive", true),
        choice("contents", "What to Back Up", mapOf("database" to "Settings and History", "full" to "Everything, Including Recordings")),
        choice("frequency", "How Often", mapOf("daily" to "Every Day", "weekly" to "Every Week")),
        choice(BACKUP_WEEKDAY, "Day", WEEKDAYS, numeric = true),
        SettingField("time", "Time", FieldKind.TIME, help = "In the time zone of the administrator's web profile."),
        integer("keep", "Backups to Keep", 1, 365, help = "From 1 to 365. Older automatic backups are deleted."),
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
