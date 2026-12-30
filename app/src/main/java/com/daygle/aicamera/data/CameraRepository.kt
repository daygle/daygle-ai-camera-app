package com.daygle.aicamera.data

import android.util.Log
import com.daygle.aicamera.data.model.ActivityStats
import com.daygle.aicamera.data.model.AiCheckStats
import com.daygle.aicamera.data.model.AiInsightsResponse
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.AiTestRequest
import com.daygle.aicamera.data.model.AiTestResult
import com.daygle.aicamera.data.model.ApplyConfidenceRequest
import com.daygle.aicamera.data.model.AuthUser
import com.daygle.aicamera.data.model.BackupDrive
import com.daygle.aicamera.data.model.Camera
import com.daygle.aicamera.data.model.CameraHealthResponse
import com.daygle.aicamera.data.model.CameraModel
import com.daygle.aicamera.data.model.CameraModelRequest
import com.daygle.aicamera.data.model.CameraModels
import com.daygle.aicamera.data.model.CameraProfile
import com.daygle.aicamera.data.model.CameraProfileRequest
import com.daygle.aicamera.data.model.ConfidenceSuggestion
import com.daygle.aicamera.data.model.DescribePastRequest
import com.daygle.aicamera.data.model.DescribePastStatus
import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.EventSearchResponse
import com.daygle.aicamera.data.model.FalsePositivePurge
import com.daygle.aicamera.data.model.FalsePositiveStats
import com.daygle.aicamera.data.model.IgnoreAreaRequest
import com.daygle.aicamera.data.model.IgnoreAreaSuggestion
import com.daygle.aicamera.data.model.IgnoredArea
import com.daygle.aicamera.data.model.LibraryFacets
import com.daygle.aicamera.data.model.LibraryQuery
import com.daygle.aicamera.data.model.ModelDownloadRequest
import com.daygle.aicamera.data.model.ModelUpdateCheck
import com.daygle.aicamera.data.model.OllamaCheckRequest
import com.daygle.aicamera.data.model.OllamaModelRequest
import com.daygle.aicamera.data.model.OllamaStatus
import com.daygle.aicamera.data.model.OllamaUpdateRequest
import com.daygle.aicamera.data.model.Page
import com.daygle.aicamera.data.model.ProfiledCamera
import com.daygle.aicamera.data.model.PushSettings
import com.daygle.aicamera.data.model.PushTestRequest
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.RecordingSavedRequest
import com.daygle.aicamera.data.model.RemoveIgnoreAreaRequest
import com.daygle.aicamera.data.model.ServerResources
import com.daygle.aicamera.data.model.SoundClass
import com.daygle.aicamera.data.model.SoundStatus
import com.daygle.aicamera.data.model.StorageStatus
import com.daygle.aicamera.data.model.SunTimes
import com.daygle.aicamera.data.model.SystemSettings
import com.daygle.aicamera.data.model.TimelineResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import java.io.IOException

/**
 * Thin domain layer over [SessionManager]/[DaygleApi]. Each call returns a
 * [Result] so screens can render a friendly error instead of crashing when the
 * server is unreachable or the session cannot be established.
 */
class CameraRepository(
    private val session: SessionManager,
    private val settings: SettingsStore,
) {

    private val _account = MutableStateFlow<AuthUser?>(null)

    private val _labelColors = MutableStateFlow<Map<String, String>>(emptyMap())

    /** `#rrggbb` by label, as last read by [refreshLabelColors]. Empty until then. */
    val labelColors: StateFlow<Map<String, String>> = _labelColors.asStateFlow()

    /** Work that outlives the screen that started it (a background sign-in). */
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The signed-in user (id and role), or null while unknown: before the
     * first successful sign-in, after signing out, or while the server is
     * unreachable. Screens hide admin-only items unless this says admin.
     */
    val account: StateFlow<AuthUser?> = _account.asStateFlow()

    /**
     * Re-read who is signed in (`GET /api/auth/me`), e.g. when an admin may
     * have changed this account's role. A failure keeps what was known.
     */
    suspend fun refreshAccount(): AuthUser? {
        suspendRunCatching { session.api.me().user }
            .onSuccess { user -> _account.value = user }
            .onFailure { Log.w(TAG, "Could not read the signed-in account", it) }
        return _account.value
    }

    /** Whether the signed-in user is an admin, asking the server if not yet known. */
    suspend fun isAdmin(): Boolean = (_account.value ?: refreshAccount())?.isAdmin == true

    /** Verify connection details and persist them only after a successful login. */
    suspend fun connect(connection: Connection): LoginResult {
        session.update(connection)
        val result = try {
            session.login()
        } catch (e: CancellationException) {
            // The user left the screen while signing in: nothing was saved, so
            // don't leave the session on the unsaved server either.
            withContext(NonCancellable) { restoreSavedSession(connection) }
            throw e
        }
        if (result is LoginResult.Success) {
            // A storage/Keystore failure must not crash a successful sign-in;
            // the session still works for this launch. Not cancellable, so the
            // saved connection is never left half written.
            withContext(NonCancellable) {
                suspendRunCatching { settings.save(connection) }
                    .onFailure { Log.w(TAG, "Could not save the connection", it) }
            }
            // A different server or account: forget the old role first.
            _account.value = null
            _labelColors.value = emptyMap()
            refreshAccount()
        } else {
            restoreSavedSession(connection)
        }
        return result
    }

    /**
     * A sign-in [attempt] that did not complete pointed the live session at
     * its server. Put the saved connection back so the rest of the app keeps
     * using the server it was working with instead of silently switching to an
     * address that was never saved.
     */
    private suspend fun restoreSavedSession(attempt: Connection) {
        val saved = suspendRunCatching { settings.current() }.getOrNull() ?: return
        if (saved != attempt) session.update(saved)
    }

    /**
     * Re-apply the persisted connection to the session (e.g. on app launch).
     *
     * The session cookie lives only in memory, so after a process restart it
     * is always gone. Signing in here - before any screen fires its first
     * API call - avoids a guaranteed 401 in the server log on every launch.
     *
     * The launch waits at most [RESTORE_SIGN_IN_WAIT_MS] for it: an
     * unreachable server would otherwise hold the app on its loading screen
     * through every connect and read timeout. A slower sign-in carries on in
     * the background, and API calls made meanwhile wait for it (they re-use
     * its session through [AuthInterceptor]). Failures (offline, tunnel down)
     * are ignored: screens recover via the usual lazy re-auth path.
     */
    suspend fun restore(): Boolean {
        // Best effort: until it succeeds, the settings still read the legacy values.
        suspendRunCatching { settings.migrateLegacyCredentials() }
            .onFailure { Log.w(TAG, "Could not migrate the saved credentials", it) }
        val connection = settings.current()
        session.update(connection)
        if (connection.isConfigured) {
            val signIn = backgroundScope.async {
                if (session.login() is LoginResult.Success) refreshAccount()
            }
            withTimeoutOrNull(RESTORE_SIGN_IN_WAIT_MS) { signIn.await() }
        }
        return connection.isConfigured
    }

    /** Forget the server and end the session. */
    suspend fun disconnect() {
        // Revoke the session server-side too; otherwise it stays valid until it
        // expires. Best effort - signing out must work offline.
        session.logout()
        _account.value = null
        _labelColors.value = emptyMap()
        try {
            settings.clear()
        } finally {
            session.update(Connection())
        }
    }

    /** The persisted connection, so the connect screen can pre-fill it. */
    suspend fun currentConnection(): Connection = settings.current()

    suspend fun cameras(): Result<List<Camera>> = suspendRunCatching { session.api.cameras().cameras }

    suspend fun cameraHealth(): Result<CameraHealthResponse> = suspendRunCatching { session.api.cameraHealth() }

    /** One server-filtered cursor page of events (`GET /api/events`). */
    suspend fun eventsPage(query: LibraryQuery, cursor: String? = null): Result<Page<Event>> =
        suspendRunCatching {
            session.api.events(
                limit = PAGE_SIZE,
                cursor = cursor,
                alertedOnly = query.alertedOnly,
                since = query.since,
                until = query.until,
                cameraId = query.cameraId,
                label = query.label,
                query = query.q,
                face = query.face,
                sort = query.sort,
                aiCheck = query.objectCheck?.queryValue ?: query.aiCheck?.queryValue,
                falsePositive = query.falsePositive?.queryValue,
                aiTag = query.aiTag,
            )
        }

    /**
     * One server-filtered cursor page of events with a stored snapshot
     * (`GET /api/snapshots`), including ones not linked to a recording.
     * Servers without that endpoint fall back to the events feed filtered to
     * entries that advertise a snapshot.
     */
    suspend fun snapshotsPage(query: LibraryQuery, cursor: String? = null): Result<Page<Event>> =
        suspendRunCatching {
            try {
                session.api.snapshots(
                    limit = PAGE_SIZE,
                    cursor = cursor,
                    since = query.since,
                    until = query.until,
                    cameraId = query.cameraId,
                    label = query.label,
                    query = query.q,
                    alertedOnly = query.alertedOnly,
                    face = query.face,
                    sort = query.sort,
                    falsePositive = query.falsePositive?.queryValue,
                    aiTag = query.aiTag,
                )
            } catch (e: HttpException) {
                if (e.code() != 404) throw e
                val page = session.api.events(
                    limit = PAGE_SIZE,
                    cursor = cursor,
                    withRecording = false,
                    alertedOnly = query.alertedOnly,
                    since = query.since,
                    until = query.until,
                    cameraId = query.cameraId,
                    label = query.label,
                    query = query.q,
                    face = query.face,
                    sort = query.sort,
                    falsePositive = query.falsePositive?.queryValue,
                    aiTag = query.aiTag,
                )
                page.copy(items = page.items.filter { it.hasSnapshot || !it.snapshotPath.isNullOrBlank() })
            }
        }

    /** One server-filtered cursor page of recordings (`GET /api/recordings`). */
    suspend fun recordingsPage(
        query: LibraryQuery,
        cursor: String? = null,
        savedOnly: Boolean = false,
    ): Result<Page<Recording>> =
        suspendRunCatching {
            val page = session.api.recordings(
                limit = PAGE_SIZE,
                cursor = cursor,
                cameraId = query.cameraId,
                startedAfter = query.since,
                startedBefore = query.until,
                label = query.label,
                query = query.q,
                alertedOnly = query.alertedOnly,
                face = query.face,
                sort = query.sort,
                falsePositive = query.falsePositive?.queryValue,
                aiTag = query.aiTag,
                savedOnly = true.takeIf { savedOnly },
                labelSource = "detected".takeIf { query.detectedOnly && query.label != null },
            )
            // Older servers ignore saved_only and omit is_saved. End the
            // Saved Videos list instead of showing or paging their ordinary clips.
            if (savedOnly && page.items.any { it.isSaved != true }) {
                Page(items = emptyList())
            } else {
                page
            }
        }

    /**
     * Label and face filter options for a library list ([kind] is `events`,
     * `snapshots` or `recordings`) over the given window.
     */
    suspend fun libraryFacets(kind: String, since: String?, until: String?): Result<LibraryFacets> =
        suspendRunCatching { session.api.libraryFacets(kind, since, until) }

    /**
     * Recordings started between [since] and [until] (ISO-8601), up to one
     * full server page. For servers without the timeline endpoint, which then
     * build the day's timeline from these.
     */
    suspend fun recordingsBetween(since: String?, until: String?): Result<List<Recording>> =
        suspendRunCatching {
            session.api.recordings(limit = MAX_PAGE_SIZE, startedAfter = since, startedBefore = until).items
        }

    suspend fun event(eventId: Int): Result<Event> = suspendRunCatching { session.api.event(eventId) }

    /** Plain-English AI search over described events (`GET /api/event-search`). */
    suspend fun searchEvents(query: String): Result<EventSearchResponse> =
        suspendRunCatching { session.api.eventSearch(query) }

    suspend fun recording(recordingId: Int): Result<Recording> =
        suspendRunCatching { session.api.recording(recordingId) }

    data class RecordingSavedChange(val id: Int, val isSaved: Boolean)

    private val _recordingSavedChanges = MutableSharedFlow<RecordingSavedChange>(extraBufferCapacity = 1)
    val recordingSavedChanges = _recordingSavedChanges.asSharedFlow()

    suspend fun setRecordingSaved(recordingId: Int, saved: Boolean): Result<Boolean> =
        withCsrf { csrf, origin ->
            val result = session.api.setRecordingSaved(csrf, origin, recordingId, RecordingSavedRequest(saved))
            _recordingSavedChanges.emit(RecordingSavedChange(recordingId, result.isSaved))
            result.isSaved
        }

    /** Pre-grouped timeline for a camera-day; server clamps to the day and localizes via [tzOffsetMinutes]. */
    suspend fun recordingsTimeline(
        cameraId: String? = null,
        day: String? = null,
        tzOffsetMinutes: Int? = null,
    ): Result<TimelineResponse> =
        suspendRunCatching { session.api.recordingsTimeline(cameraId, day, tzOffsetMinutes) }

    suspend fun pushSettings(): Result<PushSettings> = suspendRunCatching { session.api.pushSettings() }

    /**
     * Who a server-sent test push can go to: the signed-in user's id and the
     * users list, or null for a non-admin account (the server only lets
     * admins send a test or list users).
     */
    suspend fun pushTestTargets(): Result<PushTestTargets?> = suspendRunCatching {
        val me = session.api.me().user?.also { _account.value = it }
        if (me == null || !me.isAdmin) null else PushTestTargets(me.id, session.api.users())
    }

    /**
     * The alerts config for the Alerts screen, or null for a non-admin account
     * (the server only lets admins read or change it).
     */
    suspend fun alertConfig(): Result<AlertConfig?> = suspendRunCatching {
        val me = session.api.me().user?.also { _account.value = it }
        if (me == null || !me.isAdmin) {
            null
        } else {
            AlertConfig(
                users = session.api.users(),
                cameras = session.api.camerasConfig().arrayAt("cameras"),
                faceRules = session.api.faceRules().arrayAt("rules"),
                // Optional: without it the screen just leaves camera offline out.
                cameraOffline = suspendRunCatching { session.api.cameraOfflineSettings() }
                    .onFailure { Log.w(TAG, "Could not read camera offline alert settings", it) }
                    .getOrNull(),
                // Optional too: without it alerts for people can't be added.
                people = suspendRunCatching { session.api.enrolledPeople().persons }
                    .onFailure { Log.w(TAG, "Could not read the enrolled people", it) }
                    .getOrNull(),
            )
        }
    }

    /** Admin only: the channels the server can't send any alert on, being off or not set up. */
    suspend fun undeliverableChannels(): Result<Set<RecipientChannel>> = suspendRunCatching {
        mapOf(RecipientChannel.EMAIL to ServerSettingsGroup.EMAIL, RecipientChannel.PUSH to ServerSettingsGroup.PUSH)
            .filterNot { (channel, group) -> canDeliver(channel, session.api.extendedServerSettings(group.route)) }.keys
    }

    /** Admin only: whether the server is recognizing faces. */
    suspend fun recognizesPeople(): Result<Boolean> = suspendRunCatching {
        canRecognize(session.api.extendedServerSettings(ServerSettingsGroup.FACE_RECOGNITION.route))
    }

    /**
     * Save the edited alert config. Only the parts that changed are sent: a
     * camera save makes the server re-apply the camera settings.
     */
    suspend fun saveAlertConfig(
        cameras: JsonArray?,
        faceRules: JsonArray?,
        cameraOffline: JsonObject? = null,
    ): Result<Unit> = withCsrf { csrf, origin ->
        if (cameras != null) session.api.saveCamerasConfig(csrf, origin, JsonObject(mapOf("cameras" to cameras)))
        if (faceRules != null) session.api.saveFaceRules(csrf, origin, JsonObject(mapOf("rules" to faceRules)))
        if (cameraOffline != null) session.api.saveCameraOfflineSettings(csrf, origin, cameraOffline)
    }

    /**
     * Ask the server to push a test notification to [recipients] (`user:<id>`
     * references; empty means the shared topic). Returns the topics it went to.
     */
    suspend fun sendPushTest(recipients: List<String>): Result<List<String>> = withCsrf { csrf, origin ->
        session.api.pushTest(csrf, origin, PushTestRequest(recipients)).topics
    }

    /**
     * Mark an event (or the snapshot it saved) a false positive
     * ([falsePositive] true) or a real detection (false), then re-read it so
     * the caller shows what the server stored.
     */
    suspend fun markEventFalsePositive(eventId: Int, falsePositive: Boolean): Result<Event> = withCsrf { csrf, origin ->
        session.api.markEventFalsePositive(csrf, origin, eventId, falsePositiveBody(falsePositive))
        session.api.event(eventId)
    }

    /** Admin only: the server's AI Insights (tuning and ignore-area suggestions). */
    suspend fun aiInsights(): Result<AiInsightsResponse> = suspendRunCatching { session.api.aiInsights() }

    /** Admin only: raise a minimum confidence as suggested. */
    suspend fun applyConfidenceSuggestion(item: ConfidenceSuggestion): Result<Unit> = withCsrf { csrf, origin ->
        session.api.applyConfidenceSuggestion(csrf, origin, ApplyConfidenceRequest(item.cameraId, item.label, item.minConfidence))
    }.map { }

    /** Admin only: ignore the suggested spot. */
    suspend fun applyIgnoreArea(item: IgnoreAreaSuggestion): Result<Unit> = withCsrf { csrf, origin ->
        session.api.applyIgnoreArea(csrf, origin, IgnoreAreaRequest(item.cameraId, item.label, item.area))
    }.map { }

    /** Admin only: stop ignoring a spot. */
    suspend fun removeIgnoreArea(item: IgnoredArea): Result<Unit> = withCsrf { csrf, origin ->
        session.api.removeIgnoreArea(csrf, origin, RemoveIgnoreAreaRequest(item.cameraId, item.zoneId, item.index))
    }.map { }

    /** Runs a write with the CSRF token and `Origin` header value the server requires. */
    private suspend fun <T> withCsrf(block: suspend (csrfToken: String, origin: String) -> T): Result<T> =
        suspendRunCatching {
            val csrfToken = session.api.me().csrfToken.orEmpty()
            val origin = checkNotNull(session.currentOrigin) { "Not connected to a server." }
            block(csrfToken, origin)
        }

    /**
     * Apply one decision to every event in a recording, then
     * re-read the recording (its false-positive status is worked out by the
     * server from those events).
     */
    suspend fun markRecordingFalsePositive(recordingId: Int, falsePositive: Boolean): Result<Recording> =
        withCsrf { csrf, origin ->
            session.api.markRecordingFalsePositive(csrf, origin, recordingId, falsePositiveBody(falsePositive))
            session.api.recording(recordingId)
        }

    suspend fun systemSettings(): Result<SystemSettings> = suspendRunCatching { session.api.systemSettings() }

    /** Label group name -> its member labels (admin only). */
    suspend fun labelGroups(): Result<Map<String, List<String>>> = suspendRunCatching { session.api.labelGroups().groups }

    /** Admin-only runtime configuration currently in effect on the server. */
    suspend fun editableServerSettings(): Result<JsonObject> = suspendRunCatching { session.api.editableServerSettings() }

    /** Optional sections may not exist on older servers. */
    suspend fun extendedServerSettings(group: ServerSettingsGroup): Result<JsonObject> = suspendRunCatching {
        require(group.separateRead)
        if (group == ServerSettingsGroup.BACKUP) {
            session.api.backupSchedule(drives = 0).let { JsonObject(it.settings + ("status" to it.status)) }
        } else {
            session.api.extendedServerSettings(group.route)
        }
    }

    /** Admin only: how the vision model has been doing lately. */
    suspend fun aiCheckStats(): Result<AiCheckStats> = suspendRunCatching { session.api.aiCheckStats() }

    /** Admin only: ask the vision model about the latest event, with [changes] to the stored settings. */
    suspend fun testAiChecks(changes: JsonObject): Result<AiTestResult> =
        withCsrf { csrf, origin -> session.api.testAiChecks(csrf, origin, AiTestRequest(changes)) }

    suspend fun describePastStatus(): Result<DescribePastStatus> = suspendRunCatching { session.api.describePastStatus() }

    /** Admin only: have the vision model describe the events of the last [hours]. */
    suspend fun describePast(hours: Int): Result<DescribePastStatus> =
        withCsrf { csrf, origin -> session.api.describePast(csrf, origin, DescribePastRequest(hours)) }

    suspend fun falsePositiveStats(): Result<FalsePositiveStats> = suspendRunCatching { session.api.falsePositiveStats() }

    /** Admin only: delete the false positives that are old enough, for good. */
    suspend fun purgeFalsePositives(): Result<FalsePositivePurge> =
        withCsrf { csrf, origin -> session.api.purgeFalsePositives(csrf, origin) }

    /** Admin only: the model server built into the camera server. */
    suspend fun ollamaStatus(): Result<OllamaStatus> = suspendRunCatching { session.api.ollamaStatus() }

    /** Admin only: have the built-in model server download [model] in the background. */
    suspend fun pullOllamaModel(model: String): Result<OllamaStatus> =
        withCsrf { csrf, origin -> session.api.pullOllamaModel(csrf, origin, OllamaModelRequest(model)) }

    /** Admin only: have the built-in model server fetch the newer version of [model] in the background. */
    suspend fun updateOllamaModel(model: String): Result<OllamaStatus> =
        withCsrf { csrf, origin -> session.api.updateOllamaModels(csrf, origin, OllamaUpdateRequest(listOf(model))) }

    /** Admin only. The server doesn't refuse to delete the model in use. */
    suspend fun deleteOllamaModel(model: String): Result<OllamaStatus> =
        withCsrf { csrf, origin -> session.api.deleteOllamaModel(csrf, origin, OllamaModelRequest(model)) }

    /** Admin only: look for newer versions; without [force], only when the last look is hours old. */
    suspend fun checkOllamaUpdates(force: Boolean): Result<OllamaStatus> =
        withCsrf { csrf, origin -> session.api.checkOllamaUpdates(csrf, origin, OllamaCheckRequest(force)) }

    /** Admin only: the drives connected to the server that backups could go to. */
    suspend fun backupDrives(): Result<List<BackupDrive>> = suspendRunCatching { session.api.backupSchedule(drives = 1).drives }

    /** Admin only: make a backup now. Returns how the backups are going. */
    suspend fun runBackup(): Result<JsonObject> = withCsrf { csrf, origin -> session.api.runBackup(csrf, origin).status }

    /** Admin only: the detection models installed on the server, and those it could download. */
    suspend fun aiModels(): Result<List<AiModel>> = suspendRunCatching { session.api.aiModels() }

    /** Admin only: install a detection model. The server carries on if the connection is lost. */
    suspend fun downloadAiModel(model: String, size: String): Result<JsonObject> =
        withCsrf { csrf, origin -> session.api.downloadAiModel(csrf, origin, ModelDownloadRequest(model, size)) }

    /** Admin only: make an installed detection model again. As long a wait as [downloadAiModel]. */
    suspend fun updateAiModel(model: String, size: String): Result<JsonObject> =
        withCsrf { csrf, origin -> session.api.updateAiModel(csrf, origin, ModelDownloadRequest(model, size)) }

    /** Admin only. */
    suspend fun deleteAiModel(model: String, size: String?): Result<JsonObject> =
        withCsrf { csrf, origin -> session.api.deleteAiModel(csrf, origin, model, size) }

    /** Admin only: the newest version of each installed detection model. */
    suspend fun checkAiModelUpdates(): Result<ModelUpdateCheck> = suspendRunCatching { session.api.checkAiModelUpdates() }

    /** Admin only: the detection model each camera runs. */
    suspend fun cameraModels(): Result<CameraModels> = suspendRunCatching { session.api.cameraModels() }

    /** Admin only: have a camera run the model at [path], or with null the server's own. Returns it as stored. */
    suspend fun setCameraModel(cameraId: String, path: String?): Result<CameraModel> = withCsrf { csrf, origin ->
        if (path == null) {
            session.api.clearCameraModel(csrf, origin, cameraId)
        } else {
            session.api.setCameraModel(csrf, origin, cameraId, CameraModelRequest(path))
        }.camera
    }

    /** Return the response so detector reload failures are not mistaken for a successful activation. */
    suspend fun updateServerSettings(group: ServerSettingsGroup, values: JsonObject): Result<JsonObject> = withCsrf { csrf, origin ->
        when (group) {
            ServerSettingsGroup.RECORDING -> session.api.saveRecordingSettings(csrf, origin, values)
            ServerSettingsGroup.LIVE -> session.api.saveLiveSettings(csrf, origin, values)
            ServerSettingsGroup.GPU -> session.api.saveGpuSettings(csrf, origin, values)
            // The server replaces these as a whole: the recipients, set on the
            // Alerts screen, must go back with them.
            ServerSettingsGroup.CAMERA_OFFLINE -> session.api.saveExtendedServerSettings(
                group.route, csrf, origin, JsonObject(session.api.cameraOfflineSettings() + values),
            )
            else -> session.api.saveExtendedServerSettings(group.route, csrf, origin, values)
        }
    }

    /** Admin only: the Day and Night profiles cameras choose from. */
    suspend fun cameraProfiles(): Result<List<CameraProfile>> = suspendRunCatching { session.api.cameraProfiles().presets }

    suspend fun createCameraProfile(profile: CameraProfileRequest): Result<CameraProfile> = withCsrf { csrf, origin ->
        session.api.createCameraProfile(csrf, origin, profile)
    }

    suspend fun updateCameraProfile(id: String, profile: CameraProfileRequest): Result<CameraProfile> = withCsrf { csrf, origin ->
        session.api.updateCameraProfile(csrf, origin, id, profile)
    }

    suspend fun deleteCameraProfile(id: String): Result<Unit> = withCsrf { csrf, origin ->
        session.api.deleteCameraProfile(csrf, origin, id)
    }.map { }

    /** Admin only: which profiles each camera uses. */
    suspend fun profiledCameras(): Result<List<ProfiledCamera>> = suspendRunCatching { session.api.profiledCameras().cameras }

    /** Admin only: which profiles each camera uses, and how it switches. Change just the [changes] given. */
    suspend fun saveProfiledCamera(cameraId: String, changes: JsonObject): Result<ProfiledCamera> = withCsrf { csrf, origin ->
        session.api.saveProfiledCamera(csrf, origin, cameraId, changes)
    }

    /** Admin only: every camera with its zones. */
    suspend fun zonedCameras(): Result<List<ZonedCamera>> = suspendRunCatching { readZonedCameras() }

    private suspend fun readZonedCameras(): List<ZonedCamera> =
        session.api.camerasConfig().arrayAt("cameras").mapNotNull { (it as? JsonObject)?.let(::zonedCamera) }

    /**
     * Admin only: save [camera]'s zones as [edited]. A save replaces all of
     * them, so they are read again first to keep what was changed elsewhere.
     */
    suspend fun saveZones(camera: ZonedCamera, edited: List<Zone>): Result<ZoneSave> = withCsrf { csrf, origin ->
        val current = readZonedCameras().firstOrNull { it.id == camera.id } ?: return@withCsrf ZoneSave.CameraGone
        val zones = mergeZones(camera.zones, edited, current.zones) ?: return@withCsrf ZoneSave.ChangedElsewhere
        val saved = try {
            zonedCamera(session.api.saveCameraConfig(csrf, origin, camera.id, zonesBody(zones)))
        } catch (lost: IOException) {
            // The answer got lost, which says nothing about the save: see whether it went through.
            val after = suspendRunCatching { readZonedCameras() }.getOrNull()?.firstOrNull { it.id == camera.id }
            if (after == null || !zonesSaved(current.zones, zones, after.zones)) throw lost
            after
        }
        ZoneSave.Saved(saved ?: current.copy(zones = zones))
    }

    /** Admin only: the objects and groups a zone can detect. */
    suspend fun detectableLabels(): Result<List<String>> = suspendRunCatching { session.api.labelGroups().choices }

    /** Every sound the server can listen for. */
    suspend fun soundClasses(): Result<List<SoundClass>> = suspendRunCatching { session.api.soundClasses().classes }

    /** Admin only: `#rrggbb` by label, for the objects and sounds that have a colour of their own. */
    suspend fun labelColors(): Result<Map<String, String>> = suspendRunCatching { labelColors(session.api.objectSettings()) }

    /**
     * Admin only: give [label] a `#rrggbb` [color], or the default one for
     * null. A save replaces all of the Objects settings, so they are read
     * again first to keep the others. Returns the colours as stored.
     */
    suspend fun saveLabelColor(label: String, color: String?): Result<Map<String, String>> = withCsrf { csrf, origin ->
        labelColors(session.api.saveObjectSettings(csrf, origin, withLabelColor(session.api.objectSettings(), label, color)))
            .also { refreshLabelColors() }
    }

    /** Whether a camera is being listened to, and if not why. */
    suspend fun soundStatus(cameraId: String): Result<SoundStatus> = suspendRunCatching { session.api.soundStatus(cameraId) }

    /** Admin only: every camera with the sounds it listens for. */
    suspend fun listeningCameras(): Result<List<ListeningCamera>> = suspendRunCatching { readListeningCameras() }

    private suspend fun readListeningCameras(): List<ListeningCamera> =
        session.api.camerasConfig().arrayAt("cameras").mapNotNull { (it as? JsonObject)?.let(::listeningCamera) }

    /**
     * Admin only: save [camera]'s sounds as [edited]. A save replaces all of
     * them, so they are read again first to keep what was changed elsewhere.
     */
    suspend fun saveSounds(camera: ListeningCamera, edited: CameraSounds): Result<SoundsSave> = withCsrf { csrf, origin ->
        val current = readListeningCameras().firstOrNull { it.id == camera.id } ?: return@withCsrf SoundsSave.CameraGone
        val sounds = mergeSounds(camera.sounds, edited, current.sounds) ?: return@withCsrf SoundsSave.ChangedElsewhere
        val saved = try {
            listeningCamera(session.api.saveCameraConfig(csrf, origin, camera.id, soundsBody(sounds)))
        } catch (lost: IOException) {
            // The answer got lost, which says nothing about the save: see whether it went through.
            val after = suspendRunCatching { readListeningCameras() }.getOrNull()?.firstOrNull { it.id == camera.id }
            if (after == null || !soundsSaved(sounds, after.sounds)) throw lost
            after
        }
        SoundsSave.Saved(saved ?: current.copy(sounds = sounds))
    }

    /** Admin only: today's sunrise and sunset at a place, as the server works them out. */
    suspend fun sunTimes(cameraId: String, latitude: Double, longitude: Double, timezone: String): Result<SunTimes> =
        suspendRunCatching { session.api.sunTimes(cameraId, latitude, longitude, timezone) }

    fun serverDashboardUrl(): String? = session.currentBaseUrl

    /** Per-label overlay box colours (`label -> #rrggbb`) set on the server's Objects page. */
    suspend fun overlayBoxColors(): Result<Map<String, String>> =
        suspendRunCatching { session.api.overlayBoxColors().boxColors }

    /**
     * Re-read [labelColors] in the background. Lists call this when they load,
     * so a colour changed on the server shows after a refresh. A failure (an
     * older server, or none in reach) keeps the ones known.
     */
    fun refreshLabelColors() {
        val server = session.currentBaseUrl
        backgroundScope.launch {
            overlayBoxColors()
                .onSuccess { colors -> if (session.currentBaseUrl == server) _labelColors.value = colors }
                .onFailure { Log.w(TAG, "Could not read the label colours", it) }
        }
    }

    /** Host CPU, load, RAM, GPU and video decoding (admin only). */
    suspend fun serverResources(): Result<ServerResources> = suspendRunCatching { session.api.systemResources() }

    /** Disk space, media usage and retention limits (admin only; 404 on older servers). */
    suspend fun serverStorage(): Result<StorageStatus> = suspendRunCatching { session.api.systemStorage() }

    /** Event and alert counts since [since] (ISO-8601), or all time when null (admin only). */
    suspend fun activityStats(since: String? = null): Result<ActivityStats> =
        suspendRunCatching { session.api.stats(since) }

    fun snapshotUrl(cameraId: String?, cacheBuster: Long): String? =
        session.snapshotUrl(cameraId, cacheBuster)

    fun recordingStreamUrl(recordingId: Int): String? = session.recordingStreamUrl(recordingId)

    fun recordingDownloadUrl(recordingId: Int): String? = session.recordingDownloadUrl(recordingId)

    fun eventSnapshotUrl(eventId: Int, thumbnail: Boolean = false): String? =
        session.eventSnapshotUrl(eventId, thumbnail)

    fun httpClient() = session.httpClient

    fun currentSettingsStore(): SettingsStore = settings

    companion object {
        private const val TAG = "CameraRepository"

        /** Rows per list page; more load as the user scrolls. */
        const val PAGE_SIZE = 50

        /** Longest the launch waits for [restore]'s sign-in before showing the app. */
        const val RESTORE_SIGN_IN_WAIT_MS = 4_000L

        /** The server's largest `/api/recordings` page. */
        private const val MAX_PAGE_SIZE = 500
    }
}

/** Body of the false-positive mark endpoints. */
internal fun falsePositiveBody(falsePositive: Boolean): JsonObject =
    JsonObject(mapOf("false_positive" to JsonPrimitive(falsePositive)))

/** Settings groups supported by the mobile editor and their matching server routes. */
enum class ServerSettingsGroup(val section: String, val route: String, val separateRead: Boolean = false) {
    RECORDING("recording", "system/recording"),
    LIVE("live", "system/live"),
    GPU("system", "system/gpu"),
    STORAGE("storage", "system/storage"),
    AUTH("auth", "system/auth"),
    TUNNEL("cloudflare_tunnel", "system/cloudflare-tunnel"),
    AI("ai", "ai", true),
    AI_CHECKS("ai_verification", "ai-verification", true),
    FALSE_POSITIVES("false_positives", "false-positives", true),
    FACE_RECOGNITION("face_recognition", "face-recognition", true),
    PUSH("alert_push", "alert-push", true),
    EMAIL("alert_email", "alert-email", true),
    CAMERA_OFFLINE("camera_offline", "camera-offline", true),
    BACKUP("backup_schedule", "system/backup-schedule", true),
}

