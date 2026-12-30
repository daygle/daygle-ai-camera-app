package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.ActivityStats
import com.daygle.aicamera.data.model.AiCheckStats
import com.daygle.aicamera.data.model.AiInsightsResponse
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.AiTestRequest
import com.daygle.aicamera.data.model.AiTestResult
import com.daygle.aicamera.data.model.AppUser
import com.daygle.aicamera.data.model.ApplyConfidenceRequest
import com.daygle.aicamera.data.model.AuthMe
import com.daygle.aicamera.data.model.BackupRunResponse
import com.daygle.aicamera.data.model.BackupScheduleResponse
import com.daygle.aicamera.data.model.CameraHealthResponse
import com.daygle.aicamera.data.model.CameraModelRequest
import com.daygle.aicamera.data.model.CameraModelResponse
import com.daygle.aicamera.data.model.CameraModels
import com.daygle.aicamera.data.model.CameraProfile
import com.daygle.aicamera.data.model.CameraProfileRequest
import com.daygle.aicamera.data.model.CameraProfilesResponse
import com.daygle.aicamera.data.model.CamerasResponse
import com.daygle.aicamera.data.model.DescribePastRequest
import com.daygle.aicamera.data.model.DescribePastStatus
import com.daygle.aicamera.data.model.EnrolledPeople
import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.EventSearchResponse
import com.daygle.aicamera.data.model.FalsePositivePurge
import com.daygle.aicamera.data.model.FalsePositiveStats
import com.daygle.aicamera.data.model.IgnoreAreaRequest
import com.daygle.aicamera.data.model.LabelGroups
import com.daygle.aicamera.data.model.LibraryFacets
import com.daygle.aicamera.data.model.ModelDownloadRequest
import com.daygle.aicamera.data.model.ModelUpdateCheck
import com.daygle.aicamera.data.model.OllamaCheckRequest
import com.daygle.aicamera.data.model.OllamaModelRequest
import com.daygle.aicamera.data.model.OllamaStatus
import com.daygle.aicamera.data.model.OllamaUpdateRequest
import com.daygle.aicamera.data.model.OverlayBoxColors
import com.daygle.aicamera.data.model.Page
import com.daygle.aicamera.data.model.ProfiledCamera
import com.daygle.aicamera.data.model.ProfiledCamerasResponse
import com.daygle.aicamera.data.model.PushSettings
import com.daygle.aicamera.data.model.PushTestRequest
import com.daygle.aicamera.data.model.PushTestResponse
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.RecordingSavedRequest
import com.daygle.aicamera.data.model.RecordingSavedResponse
import com.daygle.aicamera.data.model.RemoveIgnoreAreaRequest
import com.daygle.aicamera.data.model.ServerResources
import com.daygle.aicamera.data.model.SoundClasses
import com.daygle.aicamera.data.model.SoundStatus
import com.daygle.aicamera.data.model.StorageStatus
import com.daygle.aicamera.data.model.SunTimes
import com.daygle.aicamera.data.model.SystemSettings
import com.daygle.aicamera.data.model.TimelineResponse
import kotlinx.serialization.json.JsonObject
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Endpoints on the Daygle AI Camera server consumed by the app. All are reads
 * except the `POST` and `PUT` calls, which need the session's CSRF token and a
 * same-origin `Origin` header (see `CameraRepository.withCsrf`).
 */
interface DaygleApi {

    @GET("api/cameras")
    suspend fun cameras(): CamerasResponse

    @GET("api/cameras/health")
    suspend fun cameraHealth(): CameraHealthResponse

    /**
     * A cursor page of events. The filters match the server's shared library
     * filter bar: `q` needs every word to appear in a label, zone, camera, AI
     * tag/description or face name; `face` is `any`, `unknown`, `id:<id>` or
     * `name:<name>`. Older servers ignore parameters they do not know.
     * [withRecording] keeps only events linked to a clip; off by default so
     * the feed matches the web UI's single Events feed, which also lists
     * sound and snapshot-only events.
     */
    @GET("api/events")
    suspend fun events(
        @Query("limit") limit: Int = 100,
        @Query("alerted_only") alertedOnly: Boolean = false,
        @Query("with_recording") withRecording: Boolean = false,
        @Query("since") since: String? = null,
        @Query("cursor") cursor: String? = null,
        @Query("until") until: String? = null,
        @Query("camera_id") cameraId: String? = null,
        @Query("label") label: String? = null,
        @Query("q") query: String? = null,
        @Query("face") face: String? = null,
        @Query("sort") sort: String? = null,
        /** AI verification verdict: `filtered`, `confirmed` or `unverified`. */
        @Query("ai_check") aiCheck: String? = null,
        /** `hide` or `only` false positives (older servers ignore it). */
        @Query("false_positive") falsePositive: String? = null,
        @Query("ai_tag") aiTag: String? = null,
    ): Page<Event>

    /** One event with its detections, alert and metadata (AI description, faces). */
    @GET("api/events/{id}")
    suspend fun event(@Path("id") eventId: Int): Event

    /** Events that captured a frame, i.e. the server's Snapshots library. */
    @GET("api/snapshots")
    suspend fun snapshots(
        @Query("limit") limit: Int = 100,
        @Query("cursor") cursor: String? = null,
        @Query("since") since: String? = null,
        @Query("until") until: String? = null,
        @Query("camera_id") cameraId: String? = null,
        @Query("label") label: String? = null,
        @Query("q") query: String? = null,
        @Query("alerted_only") alertedOnly: Boolean = false,
        @Query("face") face: String? = null,
        @Query("sort") sort: String? = null,
        @Query("false_positive") falsePositive: String? = null,
        @Query("ai_tag") aiTag: String? = null,
    ): Page<Event>

    /**
     * Plain-English search over the AI event descriptions and tags. The server
     * turns the question into concepts, a camera and a time window (with a
     * keyword fallback when its vision model is unavailable).
     */
    @GET("api/event-search")
    suspend fun eventSearch(
        @Query("q") query: String,
        @Query("limit") limit: Int = 100,
    ): EventSearchResponse

    /** One recording with its trigger event, member events and AI tags. */
    @GET("api/recordings/{id}")
    suspend fun recording(@Path("id") recordingId: Int): Recording

    @GET("api/recordings")
    suspend fun recordings(
        @Query("camera_id") cameraId: String? = null,
        @Query("limit") limit: Int = 100,
        @Query("cursor") cursor: String? = null,
        @Query("started_after") startedAfter: String? = null,
        @Query("started_before") startedBefore: String? = null,
        @Query("label") label: String? = null,
        @Query("q") query: String? = null,
        @Query("alerted_only") alertedOnly: Boolean = false,
        @Query("face") face: String? = null,
        @Query("sort") sort: String? = null,
        @Query("false_positive") falsePositive: String? = null,
        @Query("saved_only") savedOnly: Boolean? = null,
        @Query("ai_tag") aiTag: String? = null,
        /** `detected`: match `label` against detections alone, not AI tags too. */
        @Query("label_source") labelSource: String? = null,
    ): Page<Recording>

    @PUT("api/recordings/{id}/saved")
    suspend fun setRecordingSaved(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") recordingId: Int,
        @Body request: RecordingSavedRequest,
    ): RecordingSavedResponse

    /** Label and face options, with counts, for one library list's time window. */
    @GET("api/library/facets")
    suspend fun libraryFacets(
        @Query("kind") kind: String,
        @Query("since") since: String? = null,
        @Query("until") until: String? = null,
    ): LibraryFacets

    /** Pre-grouped timeline segments for one camera-day in the given timezone. */
    @GET("api/recordings/timeline")
    suspend fun recordingsTimeline(
        @Query("camera_id") cameraId: String? = null,
        @Query("day") day: String? = null,
        @Query("tz_offset_minutes") tzOffsetMinutes: Int? = null,
    ): TimelineResponse

    /**
     * Any signed-in user. Per-label overlay box colours set on the server's
     * Objects page (404 on servers that predate them).
     */
    @GET("api/overlay/box_colors")
    suspend fun overlayBoxColors(): OverlayBoxColors

    @GET("api/settings/alert-push")
    suspend fun pushSettings(): PushSettings

    @GET("api/auth/me")
    suspend fun me(): AuthMe

    /** Admins only. */
    @GET("api/users")
    suspend fun users(): List<AppUser>

    /**
     * Admins only. The whole camera config as raw JSON, so the Alerts screen
     * can change recipient lists and send everything else back untouched.
     */
    @GET("api/cameras")
    suspend fun camerasConfig(): JsonObject

    /** Admins only. Body: `{"cameras": [...]}` as read by [camerasConfig]. */
    @PUT("api/cameras")
    suspend fun saveCamerasConfig(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    /** Admins only. Everyone enrolled for face recognition, by name. */
    @GET("api/persons")
    suspend fun enrolledPeople(): EnrolledPeople

    /** Admins only. `{"rules": [...]}`: per-person and unknown-face alerts. */
    @GET("api/settings/face-detection-rules")
    suspend fun faceRules(): JsonObject

    @PUT("api/settings/face-detection-rules")
    suspend fun saveFaceRules(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    /** Camera offline alert settings: on/off, delay, email and push recipients. */
    @GET("api/settings/camera-offline")
    suspend fun cameraOfflineSettings(): JsonObject

    /** Admins only. The server rebuilds the settings from this whole body. */
    @PUT("api/settings/camera-offline")
    suspend fun saveCameraOfflineSettings(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    /** Admins only. Sends a test push to the chosen users' own ntfy topics. */
    @POST("api/settings/alert-push/test")
    suspend fun pushTest(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: PushTestRequest,
    ): PushTestResponse

    /**
     * Any signed-in user (admins only on older servers). Marks an event (and its snapshot) a false positive
     * (`{"false_positive": true}`), a real detection (`false`), or undecided (`null`).
     */
    @POST("api/events/{id}/false-positive")
    suspend fun markEventFalsePositive(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") eventId: Int,
        @Body body: JsonObject,
    ): JsonObject

    /** Any signed-in user (admins only on older servers). The same decision for every event in a recording. */
    @POST("api/recordings/{id}/false-positive")
    suspend fun markRecordingFalsePositive(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") recordingId: Int,
        @Body body: JsonObject,
    ): JsonObject

    /** Admin only. What the AI model's verdicts suggest changing (404 on older servers). */
    @GET("api/settings/ai-insights")
    suspend fun aiInsights(): AiInsightsResponse

    /** Admin only. Raise a label's minimum confidence on a camera to a suggested value. */
    @POST("api/settings/ai-insights/apply")
    suspend fun applyConfidenceSuggestion(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: ApplyConfidenceRequest,
    ): JsonObject

    /** Admin only. Ignore a label in a spot of the zones that contain it. */
    @POST("api/settings/ai-insights/ignore-area")
    suspend fun applyIgnoreArea(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: IgnoreAreaRequest,
    ): JsonObject

    /** Admin only. Stop ignoring a spot. */
    @POST("api/settings/ai-insights/ignore-area/remove")
    suspend fun removeIgnoreArea(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: RemoveIgnoreAreaRequest,
    ): JsonObject

    /** Admin only: other roles get 403. */
    @GET("api/settings/system")
    suspend fun systemSettings(): SystemSettings

    /** Admin only. Label groups (`animal`) that a rule can name instead of one object. */
    @GET("api/settings/label_groups")
    suspend fun labelGroups(): LabelGroups

    /** Admin only. How objects are treated, and the colour of each label (`box_colors`), sounds included. */
    @GET("api/settings/objects")
    suspend fun objectSettings(): JsonObject

    /** Admin only. Replaces all of [objectSettings]; what is left out goes back to its default. */
    @PUT("api/settings/objects")
    suspend fun saveObjectSettings(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    /** The sounds the server can listen for. */
    @GET("api/sound/classes")
    suspend fun soundClasses(): SoundClasses

    /** Whether one camera is being listened to, and if not why. */
    @GET("api/sound/status")
    suspend fun soundStatus(@Query("camera_id") cameraId: String): SoundStatus

    /** Current server configuration, including the recording/live/system groups. */
    @GET("api/settings/system")
    suspend fun editableServerSettings(): JsonObject

    /** Admin only. The AI models the server knows, installed or not. */
    @GET("api/settings/ai/models")
    suspend fun aiModels(): List<AiModel>

    /** Settings sections outside the combined system response. Paths are selected by ServerSettingsGroup. */
    @GET("api/settings/{section}")
    suspend fun extendedServerSettings(@Path("section") section: String): JsonObject

    /** Admin only. Looking at the [drives] can take a while. */
    @GET("api/settings/system/backup-schedule")
    suspend fun backupSchedule(@Query("drives") drives: Int): BackupScheduleResponse

    /** Admin only. Starts a backup; the server makes it in the background. */
    @POST("api/settings/system/backup-schedule/run")
    suspend fun runBackup(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
    ): BackupRunResponse

    /** Admin only. */
    @GET("api/settings/ai-verification/stats")
    suspend fun aiCheckStats(): AiCheckStats

    /** Admin only. Asks the model about the latest event, which can take minutes. */
    @POST("api/settings/ai-verification/test")
    suspend fun testAiChecks(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: AiTestRequest,
    ): AiTestResult

    /** Admin only. */
    @GET("api/settings/ai-verification/describe-backfill")
    suspend fun describePastStatus(): DescribePastStatus

    /** Admin only. Describes past events in the background. */
    @POST("api/settings/ai-verification/describe-backfill")
    suspend fun describePast(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: DescribePastRequest,
    ): DescribePastStatus

    /** Admin only. */
    @GET("api/settings/false-positives/stats")
    suspend fun falsePositiveStats(): FalsePositiveStats

    /** Admin only. Deletes the false positives that are old enough, for good. */
    @POST("api/settings/false-positives/purge")
    suspend fun purgeFalsePositives(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
    ): FalsePositivePurge

    /** Admin only. */
    @GET("api/settings/ollama")
    suspend fun ollamaStatus(): OllamaStatus

    /** Admin only. Has the built-in model server download a model in the background. */
    @POST("api/settings/ollama/models/pull")
    suspend fun pullOllamaModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: OllamaModelRequest,
    ): OllamaStatus

    /** Admin only. Downloads what changed of installed models, in the background. */
    @POST("api/settings/ollama/models/update")
    suspend fun updateOllamaModels(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: OllamaUpdateRequest,
    ): OllamaStatus

    /** Admin only. Doesn't refuse the model in use. */
    @POST("api/settings/ollama/models/delete")
    suspend fun deleteOllamaModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: OllamaModelRequest,
    ): OllamaStatus

    @POST("api/settings/ollama/check-updates")
    suspend fun checkOllamaUpdates(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: OllamaCheckRequest,
    ): OllamaStatus

    /** Admin only. Answers once the detection model is installed, which can take many minutes. */
    @POST("api/settings/ai/download-model")
    suspend fun downloadAiModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: ModelDownloadRequest,
    ): JsonObject

    /** Admin only. Makes an installed model again, which takes as long as [downloadAiModel]. */
    @POST("api/settings/ai/update-model")
    suspend fun updateAiModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: ModelDownloadRequest,
    ): JsonObject

    /** Admin only. Refused (400) while the server or a camera uses it. */
    @DELETE("api/settings/ai/models/{id}")
    suspend fun deleteAiModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") model: String,
        @Query("imgsz") size: String?,
    ): JsonObject

    /** Admin only. The detection model each camera runs. */
    @GET("api/camera-models")
    suspend fun cameraModels(): CameraModels

    /** Admin only. Refused (404) when the server doesn't have the model. */
    @PUT("api/camera-models/{id}")
    suspend fun setCameraModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") cameraId: String,
        @Body body: CameraModelRequest,
    ): CameraModelResponse

    /** Admin only. The camera then runs the server's own detection model. */
    @DELETE("api/camera-models/{id}")
    suspend fun clearCameraModel(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") cameraId: String,
    ): CameraModelResponse

    @GET("api/settings/ai/check-model-updates")
    suspend fun checkAiModelUpdates(): ModelUpdateCheck

    @PUT("api/settings/{section}")
    suspend fun saveExtendedServerSettings(
        @Path("section", encoded = true) section: String,
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    /** Admin-only settings writes; authenticated session CSRF and Origin are required. */
    @PUT("api/settings/system/recording")
    suspend fun saveRecordingSettings(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    @PUT("api/settings/system/live")
    suspend fun saveLiveSettings(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    @PUT("api/settings/system/gpu")
    suspend fun saveGpuSettings(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: JsonObject,
    ): JsonObject

    /** Admin only. Built-in and custom Day/Night camera profiles (404 on older servers). */
    @GET("api/camera-profile-presets")
    suspend fun cameraProfiles(): CameraProfilesResponse

    @POST("api/camera-profile-presets")
    suspend fun createCameraProfile(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Body body: CameraProfileRequest,
    ): CameraProfile

    /** Also applies the change to every camera that uses the profile. Built-in ones are refused. */
    @PUT("api/camera-profile-presets/{id}")
    suspend fun updateCameraProfile(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") profileId: String,
        @Body body: CameraProfileRequest,
    ): CameraProfile

    /** Refused (409) while a camera uses the profile, and for built-in ones. */
    @DELETE("api/camera-profile-presets/{id}")
    suspend fun deleteCameraProfile(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") profileId: String,
    ): JsonObject

    /** Admin only. The profiles each camera uses. */
    @GET("api/cameras")
    suspend fun profiledCameras(): ProfiledCamerasResponse

    /**
     * Admin only. The body holds just what to change; the server keeps
     * everything else about the camera.
     */
    @PUT("api/cameras/{id}")
    suspend fun saveProfiledCamera(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") cameraId: String,
        @Body body: JsonObject,
    ): ProfiledCamera

    /** Admin only. As [saveProfiledCamera], with the whole camera as raw JSON in return. */
    @PUT("api/cameras/{id}")
    suspend fun saveCameraConfig(
        @Header("X-CSRF-Token") csrfToken: String,
        @Header("Origin") origin: String,
        @Path("id") cameraId: String,
        @Body body: JsonObject,
    ): JsonObject

    /** Admin only. Refused (400) where the sun does not rise or set today. */
    @GET("api/cameras/{id}/profile-schedule-suggestion")
    suspend fun sunTimes(
        @Path("id") cameraId: String,
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double,
        @Query("timezone") timezone: String,
    ): SunTimes

    /** Admin only. Host CPU, load, RAM, GPU and video-decode snapshot (the web System page). */
    @GET("api/system/resources")
    suspend fun systemResources(): ServerResources

    /** Admin only. Disk space, media usage and retention limits (newer servers). */
    @GET("api/system/storage")
    suspend fun systemStorage(): StorageStatus

    /** Admin only. Event and alert counts, since [since] (ISO-8601) or all time. */
    @GET("api/stats")
    suspend fun stats(@Query("since") since: String? = null): ActivityStats
}

