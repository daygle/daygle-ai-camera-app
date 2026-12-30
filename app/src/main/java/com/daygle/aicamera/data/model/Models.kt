package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale

/**
 * Data models mirroring the JSON returned by the `daygle-ai-camera` FastAPI
 * server. Every model is lenient (the shared [kotlinx.serialization.json.Json]
 * instance is configured with `ignoreUnknownKeys = true`), so the server can
 * add fields without breaking the app.
 */

@Serializable
data class CamerasResponse(
    val cameras: List<Camera> = emptyList(),
)

@Serializable
data class Camera(
    val id: String = "",
    val name: String? = null,
    val enabled: Boolean = true,
) {
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: id
}

@Serializable
data class CameraHealthResponse(
    val cameras: Map<String, CameraHealthState> = emptyMap(),
)

@Serializable
data class CameraHealthState(
    val online: Boolean = true,
)

@Serializable
data class Detection(
    val label: String = "",
    val confidence: Double = 0.0,
    @SerialName("zone_name") val zoneName: String? = null,
    // Share (0-1) of the zone's pixels that changed, on motion detections.
    @SerialName("motion_fraction") val motionFraction: Double? = null,
    // Bounding box at the trigger frame (normalized 0-1); null on payloads without it.
    val x: Double? = null,
    val y: Double? = null,
    val width: Double? = null,
    val height: Double? = null,
    // The AI's verdict on this detection (servers with per-detection
    // verdicts): confirmed, rejected, reclassified or unsure, and for a
    // reclassified one what the detector originally said.
    @SerialName("ai_status") val aiStatus: String? = null,
    @SerialName("original_label") val originalLabel: String? = null,
)

/**
 * An alert is the notification fired for an event (alert : event = 1:1). The
 * server embeds the strongest alert for an event as [Event.alert].
 */
@Serializable
data class Alert(
    val id: Int = 0,
    @SerialName("event_id") val eventId: Int? = null,
    @SerialName("recording_id") val recordingId: Int? = null,
    val label: String? = null,
    val confidence: Double = 0.0,
    val message: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class Event(
    val id: Int = 0,
    @SerialName("created_at") val createdAt: String? = null,
    val source: String? = null,
    @SerialName("snapshot_path") val snapshotPath: String? = null,
    @SerialName("trigger_type") val triggerType: String? = null,
    @SerialName("trigger_label") val triggerLabel: String? = null,
    val detections: List<Detection> = emptyList(),
    val recordings: List<Recording> = emptyList(),
    // The clip this event belongs to (recording : events = 1:many) and the
    // strongest alert fired for it (alert : event = 1:1), if any.
    @SerialName("recording_id") val recordingId: Int? = null,
    val alert: Alert? = null,
    // Whether an annotated snapshot can be opened for this event
    // (GET /api/events/{id}/snapshot). Sound/frameless events have none.
    @SerialName("has_snapshot") val hasSnapshot: Boolean = false,
    val metadata: Map<String, JsonElement> = emptyMap(),
    // False-positive decision (servers with false-positive support): 1 = a
    // false positive, 0 = a real detection, null = not decided yet. [falsePositiveBy]
    // is `ai` (the server's background AI check) or `user`.
    @SerialName("false_positive") val falsePositiveFlag: Int? = null,
    @SerialName("false_positive_by") val falsePositiveBy: String? = null,
    @SerialName("false_positive_reason") val falsePositiveReason: String? = null,
    // Who marked it by hand (servers that store it).
    @SerialName("false_positive_user") val falsePositiveUser: String? = null,
) {
    val alerted: Boolean get() = alert != null

    /** Who marked this event a false positive and why; null when it is not one. */
    val falsePositive: FalsePositive?
        get() = if (falsePositiveFlag == 1) {
            val by = falsePositiveBy ?: "user"
            FalsePositive(by, falsePositiveReason, listOfNotNull(falsePositiveUser?.takeIf { by == "user" && it.isNotBlank() }))
        } else {
            null
        }

    /** The clip this event plays: its own [recordingId], else the first linked recording. */
    val playableRecordingId: Int? get() = recordingId ?: recordings.firstOrNull()?.id

    /**
     * True while the clip this event links to is still being written
     * (`media_ready: false` on the matching entry in [recordings]). Payloads
     * without that entry read as ready, so a playable clip is never held back.
     */
    val recordingPreparing: Boolean
        get() {
            val id = playableRecordingId ?: return false
            return recordings.firstOrNull { it.id == id }?.mediaReady == false
        }
    /** What the event is called: the object it found, before the motion around it. */
    val topLabel: String? get() = triggerLabel ?: triggerType
        ?: detections.filter { isObjectLabel(it.label) }.maxByOrNull { it.confidence }?.label
        ?: detections.maxByOrNull { it.confidence }?.label
        ?: metadataLabel()
}

/** The free-form label some servers embed under `metadata.label`. */
fun Event.metadataLabel(): String? =
    (metadata["label"] as? JsonPrimitive)?.contentOrNull

/** String value under `metadata[key]`, if present. */
fun Event.metadataString(key: String): String? =
    (metadata[key] as? JsonPrimitive)?.contentOrNull

/** Numeric value under `metadata[key]`, if present. */
fun Event.metadataDouble(key: String): Double? =
    (metadata[key] as? JsonPrimitive)?.doubleOrNull

/**
 * The server's ntfy push configuration (`GET /api/settings/alert-push`). For a
 * non-admin (viewer) session the server redacts `password`, so the app also
 * lets the user supply ntfy credentials manually.
 *
 * [topic] is the shared topic (alerts that name no one); [userTopic] is the
 * signed-in user's own topic from their Daygle profile (alerts that name
 * them). Older servers don't send [userTopic].
 */
@Serializable
data class PushSettings(
    val enabled: Boolean = false,
    @SerialName("server_url") val serverUrl: String? = null,
    val topic: String? = null,
    val username: String? = null,
    val password: String? = null,
    val priority: String? = null,
    @SerialName("user_topic") val userTopic: String? = null,
)

@Serializable
data class Recording(
    val id: Int = 0,
    // The event that started the clip; null on a segment of always-on recording.
    @SerialName("event_id") val eventId: Int? = null,
    @SerialName("camera_id") val cameraId: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("ended_at") val endedAt: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    val source: String? = null,
    @SerialName("trigger_type") val triggerType: String? = null,
    @SerialName("trigger_label") val triggerLabel: String? = null,
    // False while the server is still writing the clip's file. Null on
    // payloads that omit the flag, which read as ready (as the web UI does).
    @SerialName("media_ready") val mediaReadyFlag: Boolean? = null,
    // Null means this server does not expose saved recording state.
    @SerialName("is_saved") val isSaved: Boolean? = null,
    val labels: List<String> = emptyList(),
    val detections: List<Detection> = emptyList(),
    @SerialName("label_confidences") val labelConfidences: Map<String, Double> = emptyMap(),
    // Objects the server's vision model tagged on this clip, kept apart from
    // detector [labels] (recording_labels rows with source='ai').
    @SerialName("ai_labels") val aiLabels: List<String> = emptyList(),
    // The event that started the clip, carrying its AI description and faces.
    val event: Event? = null,
    // Every event that occurred during this clip (recording : events = 1:many).
    val events: List<Event> = emptyList(),
    // Detection track (GET /api/recordings/{id} only): per-frame samples whose
    // `t` is seconds into the clip. Null when the clip has no localized track.
    val track: List<TrackSample>? = null,
    // What kept the clip recording past its first post-event window, if anything.
    val extensions: RecordingExtensions? = null,
    // Set when the clip counts as a false positive: at least one of its
    // events is one and none of the others is real (computed by the server).
    @SerialName("false_positive") val falsePositive: FalsePositive? = null,
) {
    /** What the clip is called: its trigger, or the object found in a clip that motion started. */
    val topLabel: String?
        get() {
            val trigger = triggerLabel?.takeIf { it.isNotBlank() }
            if (trigger != null && trigger.trim().lowercase(Locale.ROOT) !in GENERIC_TRIGGER_LABELS) return trigger
            return detections.filter { isObjectLabel(it.label) }.maxByOrNull { it.confidence }?.label
                ?: labels.filter(::isObjectLabel).maxByOrNull { labelConfidences[it] ?: 0.0 }
                ?: trigger ?: triggerType ?: detections.maxByOrNull { it.confidence }?.label ?: labels.firstOrNull()
        }

    /** Whether the clip's file is written and can be played. */
    val mediaReady: Boolean get() = mediaReadyFlag != false
}

/**
 * A false-positive mark: [by] is `ai` (the server's AI check), `user`, or
 * `mixed` on a recording whose events were marked by both. [users] names who
 * marked it by hand, on servers that store it.
 */
@Serializable
data class FalsePositive(
    val by: String = "user",
    val reason: String? = null,
    val users: List<String> = emptyList(),
) {
    /** Who marked it, for the chip: "AI", a name ("sam"), "User" on older servers, or "AI + sam". */
    val source: String
        get() {
            val people = users.filter { it.isNotBlank() }.joinToString().ifBlank { "User" }
            return when (by) {
                "ai" -> "AI"
                "mixed" -> "AI + $people"
                else -> people
            }
        }
}

/** One detection-track sample; only whether it localized anything matters here. */
@Serializable
data class TrackSample(
    val t: Double? = null,
    val detections: List<JsonElement> = emptyList(),
)

/**
 * Runs of post-event extensions stored on the recording (see the server's
 * `app.recording_extension`): each run has one reason (`object`, `motion` or
 * `still`), and [originalEnd] is where the clip would have ended without them.
 */
@Serializable
data class RecordingExtensions(
    @SerialName("original_end") val originalEnd: String? = null,
    val runs: List<ExtensionRun> = emptyList(),
)

@Serializable
data class ExtensionRun(
    val start: String? = null,
    val end: String? = null,
    val reason: String? = null,
    val label: String? = null,
)

/**
 * One pre-computed timeline bar from `GET /api/recordings/timeline`. The server
 * clamps each recording to the selected day and precomputes its position as
 * seconds-from-midnight so clients don't repeat that date math.
 */
@Serializable
data class TimelineSegmentDto(
    val id: Int = 0,
    @SerialName("event_id") val eventId: Int? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("ended_at") val endedAt: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double = 0.0,
    val source: String? = null,
    @SerialName("trigger_type") val triggerType: String? = null,
    @SerialName("trigger_label") val triggerLabel: String? = null,
    val labels: List<String> = emptyList(),
    @SerialName("label_confidences") val labelConfidences: Map<String, Double> = emptyMap(),
    @SerialName("ai_labels") val aiLabels: List<String> = emptyList(),
    // The clip's events, for the AI tags they carry.
    val event: Event? = null,
    val events: List<Event> = emptyList(),
    // True when the clip fired an alert (servers that predate the flag omit it).
    val alerted: Boolean = false,
    @SerialName("timeline_start_seconds") val timelineStartSeconds: Double = 0.0,
    @SerialName("timeline_duration_seconds") val timelineDurationSeconds: Double = 0.0,
)

/** Response of `GET /api/recordings/timeline` for one camera-day. */
@Serializable
data class TimelineResponse(
    val camera: TimelineCamera? = null,
    val cameras: List<TimelineCamera> = emptyList(),
    val day: String? = null,
    /** Object group -> its members; empty on servers whose timeline can't be filtered by group. */
    @SerialName("label_groups") val labelGroups: Map<String, List<String>> = emptyMap(),
    val recordings: List<TimelineSegmentDto> = emptyList(),
)

/** Camera entry in [TimelineResponse]. */
@Serializable
data class TimelineCamera(
    val id: String = "",
    val name: String? = null,
)

/**
 * The slice of `GET /api/settings/system` (admin only) the player needs: each
 * camera zone's object rules, which decide what the overlay draws.
 */
@Serializable
data class SystemSettings(
    val cameras: List<SettingsCamera> = emptyList(),
)

@Serializable
data class SettingsCamera(
    val detection: DetectionSettings? = null,
)

@Serializable
data class DetectionSettings(
    val zones: List<ZoneSettings> = emptyList(),
)

@Serializable
data class ZoneSettings(
    @SerialName("object_rules") val objectRules: List<ObjectRule> = emptyList(),
)

@Serializable
data class ObjectRule(
    val label: String? = null,
    val enabled: Boolean = true,
    @SerialName("email_enabled") val emailEnabled: Boolean = false,
    @SerialName("push_enabled") val pushEnabled: Boolean = false,
    @SerialName("record_on_detect") val recordOnDetect: Boolean = true,
    // Where current servers keep email and push; older ones had them on the rule.
    @SerialName("alert_schedules") val alertSchedules: List<AlertSchedule> = emptyList(),
) {
    val alerts: Boolean
        get() = emailEnabled || pushEnabled || alertSchedules.any { it.emailEnabled || it.pushEnabled }
}

@Serializable
data class AlertSchedule(
    @SerialName("email_enabled") val emailEnabled: Boolean = false,
    @SerialName("push_enabled") val pushEnabled: Boolean = false,
)

/** `GET /api/settings/label_groups` (admin only): group name -> member labels. */
@Serializable
data class LabelGroups(
    val groups: Map<String, List<String>> = emptyMap(),
    /** Every object the detection model knows. */
    @SerialName("available_labels") val availableLabels: List<String> = emptyList(),
) {
    /** What a rule can name: the groups, then the objects. */
    val choices: List<String> get() = (groups.keys.sorted() + availableLabels).distinct()
}

/** `GET /api/auth/me`: the signed-in user and the session's CSRF token. */
@Serializable
data class AuthMe(
    val user: AuthUser? = null,
    @SerialName("csrf_token") val csrfToken: String? = null,
)

@Serializable
data class AuthUser(
    val id: Int = 0,
    val role: String? = null,
) {
    val isAdmin: Boolean get() = role == "admin"
}

/** Someone the server can recognize by their face (`GET /api/persons`, admins only). */
@Serializable
data class EnrolledPerson(
    val id: Int = 0,
    val name: String = "",
    /** Null when the server doesn't say. */
    @SerialName("face_count") val faceCount: Int? = null,
)

@Serializable
data class EnrolledPeople(val persons: List<EnrolledPerson> = emptyList())

/**
 * A Daygle user from `GET /api/users` (admins only), as far as picking email
 * and push recipients needs. `is_active` arrives as `1`/`0` from that endpoint and as
 * `true`/`false` elsewhere, so it is read leniently via [active].
 */
@Serializable
data class AppUser(
    val id: Int = 0,
    val username: String = "",
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    val email: String? = null,
    @SerialName("ntfy_topic") val ntfyTopic: String? = null,
    @SerialName("is_active") val isActive: JsonPrimitive? = null,
) {
    val active: Boolean
        get() = isActive?.let { it.booleanOrNull ?: it.intOrNull?.let { n -> n != 0 } } ?: true

    val displayName: String
        get() = listOfNotNull(firstName?.trim(), lastName?.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifEmpty { username }
}

/**
 * `GET /api/overlay/box_colors`: the operator's per-label overlay box colours
 * from the server's Objects page (`label -> #rrggbb`, group colours already
 * expanded to their member labels; the reserved `motion` key colours motion
 * boxes). Labels without an entry keep the default colours.
 */
@Serializable
data class OverlayBoxColors(
    @SerialName("box_colors") val boxColors: Map<String, String> = emptyMap(),
)

/** Body of `POST /api/settings/alert-push/test`: `user:<id>` references. */
@Serializable
data class PushTestRequest(val recipients: List<String>)

/** The ntfy topics the server sent the test notification to. */
@Serializable
data class PushTestResponse(
    val ok: Boolean = false,
    val topics: List<String> = emptyList(),
)
