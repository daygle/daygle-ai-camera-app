package com.daygle.aicamera.ui.settings

import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.ServerSettingsGroup.*
import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.AiModelExport
import com.daygle.aicamera.data.model.BackupDrive
import com.daygle.aicamera.data.model.BackupScheduleResponse
import com.daygle.aicamera.data.model.Camera
import com.daygle.aicamera.data.model.DescribePastStatus
import com.daygle.aicamera.data.model.FalsePositiveStats
import com.daygle.aicamera.data.model.OllamaModel
import com.daygle.aicamera.data.model.OllamaStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSettingsStateTest {
    private val recording = JsonObject(mapOf(
        "pre_event_seconds" to JsonPrimitive(4),
        "post_event_seconds" to JsonPrimitive(10),
        "retention_days" to JsonPrimitive(30),
        "max_storage_gb" to JsonPrimitive(100),
        "auto_purge_enabled" to JsonPrimitive(true),
    ))
    private val gpu = JsonObject(mapOf(
        "gpu_temp_warn_c" to JsonPrimitive(70),
        "gpu_temp_critical_c" to JsonPrimitive(90),
    ))
    private val server = JsonObject(mapOf("recording" to recording, "system" to gpu))

    @Test
    fun savingRecordingPreservesOtherDraftsAndRecordingEditsMadeInFlight() {
        val submitted = ServerSettingsUiState().reloaded(server).copy(drafts = mapOf(
            draftKey(RECORDING, "pre_event_seconds") to JsonPrimitive("006"),
            draftKey(RECORDING, "post_event_seconds") to JsonPrimitive("12"),
            draftKey(GPU, "gpu_temp_warn_c") to JsonPrimitive("75"),
            draftKey(FACE_RECOGNITION, "retention_days") to JsonPrimitive("2"),
        ))
        val payload = submitted.payload(RECORDING)
        assertEquals(JsonPrimitive(6), payload["pre_event_seconds"])
        assertEquals(setOf("pre_event_seconds", "post_event_seconds"), payload.keys)
        val inFlight = submitted.copy(saving = RECORDING, drafts = submitted.drafts +
            (draftKey(RECORDING, "post_event_seconds") to JsonPrimitive("")))
        val refreshedRecording = JsonObject(recording + mapOf(
            "pre_event_seconds" to JsonPrimitive(7),
            "post_event_seconds" to JsonPrimitive(12),
        ))
        val saved = inFlight.saved(RECORDING, submitted, payload,
            JsonObject(server + ("recording" to refreshedRecording)))

        assertEquals(JsonPrimitive(7), saved.values(RECORDING)["pre_event_seconds"])
        assertEquals(JsonPrimitive(""), saved.values(RECORDING)["post_event_seconds"])
        assertEquals(JsonPrimitive("75"), saved.values(GPU)["gpu_temp_warn_c"])
        assertEquals(JsonPrimitive("2"), saved.values(FACE_RECOGNITION)["retention_days"])
        assertNotNull(validateServerSettings(RECORDING, saved.values(RECORDING)))
        assertNull(validateServerSettings(GPU, saved.values(GPU)))
        assertNull(saved.saving)
    }

    @Test
    fun reloadClearsInvalidDraftAndValidationError() {
        val invalid = ServerSettingsUiState().reloaded(server).copy(
            drafts = mapOf(draftKey(GPU, "gpu_temp_warn_c") to JsonPrimitive("")),
            error = "Missing or invalid GPU warning temperature.",
        )
        assertNotNull(validateServerSettings(GPU, invalid.values(GPU)))
        val reloaded = invalid.reloaded(server)
        assertTrue(reloaded.drafts.isEmpty())
        assertEquals(JsonPrimitive(70), reloaded.values(GPU)["gpu_temp_warn_c"])
        assertNull(reloaded.error)
        assertNull(validateServerSettings(GPU, reloaded.values(GPU)))
    }

    @Test
    fun successfulWriteKeepsSubmittedValueIfRefreshFails() {
        val submitted = ServerSettingsUiState().reloaded(server).copy(
            drafts = mapOf(draftKey(GPU, "gpu_temp_warn_c") to JsonPrimitive("75")),
        )
        val saved = submitted.saved(GPU, submitted, submitted.payload(GPU), null)
        assertEquals(JsonPrimitive(75), saved.values(GPU)["gpu_temp_warn_c"])
        assertTrue(saved.drafts.isEmpty())
    }

    @Test
    fun decimalAndProxyListUseTypedJson() {
        val state = ServerSettingsUiState().copy(drafts = mapOf(
            draftKey(AUTH, "session_timeout_hours") to JsonPrimitive("0.25"),
            draftKey(AUTH, "trusted_proxies") to JsonPrimitive("127.0.0.1, ::1"),
            draftKey(LIVE, "detection_interval_seconds") to JsonPrimitive("0.1"),
        ))
        assertEquals(JsonPrimitive(0.25), state.payload(AUTH)["session_timeout_hours"])
        assertEquals(JsonArray(listOf(JsonPrimitive("127.0.0.1"), JsonPrimitive("::1"))),
            state.payload(AUTH)["trusted_proxies"])
        assertEquals(JsonPrimitive(0.1), state.payload(LIVE)["detection_interval_seconds"])
        assertNotNull(validateServerSettings(LIVE, JsonObject(mapOf("detection_interval_seconds" to JsonPrimitive("NaN")))))
    }

    @Test
    fun secretsAreNeverLoadedOrRetainedAndBlankDoesNotClearExistingCredentials() {
        val sanitized = sanitizeSettings(EMAIL, JsonObject(mapOf(
            "password" to JsonPrimitive("example-secret"), "host" to JsonPrimitive("smtp.example.org"),
        )))
        assertFalse("password" in sanitized)
        val submitted = ServerSettingsUiState(server = JsonObject(mapOf(EMAIL.section to sanitized)),
            drafts = mapOf(draftKey(EMAIL, "password") to JsonPrimitive("")))
        assertTrue(submitted.payload(EMAIL).isEmpty())
        val changed = submitted.copy(drafts = mapOf(draftKey(EMAIL, "password") to JsonPrimitive("replacement")))
        assertEquals(JsonPrimitive("replacement"), changed.payload(EMAIL)["password"])
        assertFalse("password" in changed.saved(EMAIL, changed, changed.payload(EMAIL), null).values(EMAIL))
    }

    @Test
    fun replacementPasswordsPreserveSurroundingWhitespace() {
        for (group in listOf(EMAIL, PUSH)) {
            for (password in listOf(" leading", "trailing ", "  both ends  ", " tab\\t")) {
                val submitted = ServerSettingsUiState(
                    drafts = mapOf(draftKey(group, "password") to JsonPrimitive(password)),
                )
                assertEquals(JsonPrimitive(password), submitted.payload(group)["password"])
                assertNull(validateServerSettings(group, submitted.values(group)))
            }
            val blank = ServerSettingsUiState(
                drafts = mapOf(draftKey(group, "password") to JsonPrimitive("   ")),
            )
            assertTrue(blank.payload(group).isEmpty())
        }
    }

    @Test
    fun recognitionSendsCompleteConfigWhileOtherGroupsSendOnlyDrafts() {
        val baseline = JsonObject(mapOf(
            "enabled" to JsonPrimitive(true), "model_path" to JsonPrimitive("models/face.onnx"),
            "model_id" to JsonPrimitive("arcface"), "match_threshold" to JsonPrimitive(0.5),
            "retention_days" to JsonPrimitive(1), "min_face_pixels" to JsonPrimitive(32),
            "auto_enrich_enabled" to JsonPrimitive(false),
        ))
        val state = ServerSettingsUiState(server = JsonObject(mapOf(FACE_RECOGNITION.section to baseline)),
            drafts = mapOf(draftKey(FACE_RECOGNITION, "match_threshold") to JsonPrimitive("0.7"),
                draftKey(PUSH, "enabled") to JsonPrimitive(false)))
        assertEquals(baseline.keys, state.payload(FACE_RECOGNITION).keys)
        assertEquals(JsonPrimitive(0.7), state.payload(FACE_RECOGNITION)["match_threshold"])
        assertEquals(JsonPrimitive(false), state.payload(PUSH)["enabled"])
        assertEquals(JsonPrimitive(true), state.payload(FACE_RECOGNITION)["enabled"])
    }

    @Test
    fun checksCombinedConstraints() {
        assertNotNull(validateServerSettings(AUTH, JsonObject(mapOf(
            "rate_limit_base_delay" to JsonPrimitive(20),
            "rate_limit_max_delay" to JsonPrimitive(10),
        ))))
        assertNotNull(validateServerSettings(LIVE, JsonObject(mapOf(
            "detection_confirm_frames" to JsonPrimitive(5),
            "detection_confirm_window" to JsonPrimitive(3),
        ))))
    }

    @Test
    fun aStoredValueTheAppHasNoChoiceForDoesNotBlockOtherEdits() {
        val live = JsonObject(mapOf(
            "object_detection_tiling" to JsonPrimitive("3x2"),
            "motion_pixel_threshold" to JsonPrimitive(30),
            "detection_confirm_frames" to JsonPrimitive(5),
            "detection_confirm_window" to JsonPrimitive(3),
        ))
        val state = ServerSettingsUiState(server = JsonObject(mapOf(LIVE.section to live)),
            drafts = mapOf(draftKey(LIVE, "motion_pixel_threshold") to JsonPrimitive("45")))
        fun check(state: ServerSettingsUiState) =
            validateServerSettings(LIVE, state.values(LIVE), edited = state.payload(LIVE).keys)
        assertNull(check(state))
        assertNotNull(check(state.copy(drafts = mapOf(draftKey(LIVE, "motion_pixel_threshold") to JsonPrimitive("999")))))
        // Editing either half of a pair still checks the pair.
        assertNotNull(check(state.copy(drafts = mapOf(draftKey(LIVE, "detection_confirm_window") to JsonPrimitive("4")))))
    }

    @Test
    fun namesOnTheServerSettingsPagesAreTitleCase() {
        val small = setOf("to", "when", "is", "and", "of", "or", "ms", "ntfy")
        val names = ServerSettingsGroup.entries.flatMap { group ->
            listOf(group.label) + group.sections.map { it.title } + group.fields.map { it.label } +
                group.fields.mapNotNull { it.zero } + group.fields.flatMap { it.choices }.map(::choiceLabel)
        }
        val wrong = names.filter { name ->
            Regex("(?<![0-9A-Za-z])[A-Za-z]+").findAll(name).any { it.value.first().isLowerCase() && it.value !in small }
        }
        assertEquals(emptyList<String>(), wrong)
        assertEquals("GPU", choiceLabel("gpu"))
        assertEquals("Automatic", choiceLabel("auto"))
        assertEquals("2x2", choiceLabel("2x2"))
    }

    @Test
    fun rowsShowTheValueWithItsUnit() {
        fun shown(group: ServerSettingsGroup, key: String, value: JsonPrimitive?) =
            group.fields.single { it.key == key }.summary(value)
        assertEquals("10 seconds", shown(ServerSettingsGroup.RECORDING, "pre_event_seconds", JsonPrimitive(10)))
        assertEquals("1 day", shown(ServerSettingsGroup.RECORDING, "retention_days", JsonPrimitive(1)))
        assertEquals("2 seconds", shown(LIVE, "event_debounce_seconds", JsonPrimitive(2.0)))
        assertEquals("0.0005", shown(LIVE, "motion_gate_fraction", JsonPrimitive(0.0005)))
        assertEquals("Off", shown(LIVE, "periodic_scan_interval_seconds", JsonPrimitive(0)))
        assertEquals("Unlimited", shown(ServerSettingsGroup.AI, "gpu_mem_limit", JsonPrimitive(0)))
        assertEquals("Server Default", shown(ServerSettingsGroup.AI, "inference_threads", null))
        assertEquals("85°C", shown(ServerSettingsGroup.GPU, "gpu_temp_warn_c", JsonPrimitive(85)))
        assertEquals("Not Set", shown(ServerSettingsGroup.EMAIL, "host", JsonPrimitive("")))
        assertEquals("3x2", shown(LIVE, "object_detection_tiling", JsonPrimitive("3x2")))
        assertEquals("Allowed: 0.0001 to 0.5.", LIVE.fields.single { it.key == "motion_gate_fraction" }.hint)
    }

    @Test
    fun aValueSetBackToTheStoredOneIsNoChange() {
        val live = JsonObject(mapOf("event_debounce_seconds" to JsonPrimitive(2.0), "motion_denoise" to JsonPrimitive(true)))
        val state = ServerSettingsUiState(server = JsonObject(mapOf(LIVE.section to live)))
        fun changes(key: String, value: JsonPrimitive) = state.changes(LIVE, LIVE.fields.single { it.key == key }, value)
        assertFalse(changes("event_debounce_seconds", JsonPrimitive("2")))
        assertTrue(changes("event_debounce_seconds", JsonPrimitive("3")))
        assertFalse(changes("motion_denoise", JsonPrimitive(true)))
        // Not stored yet, so choosing any value is a change.
        assertTrue(changes("motion_algorithm", JsonPrimitive("mog2")))
        val token = ServerSettingsGroup.TUNNEL.fields.single { it.kind == FieldKind.SECRET }
        assertFalse(state.changes(ServerSettingsGroup.TUNNEL, token, JsonPrimitive("")))
        assertTrue(state.changes(ServerSettingsGroup.TUNNEL, token, JsonPrimitive("new")))
    }

    @Test
    fun readsAWidescreenSizeFromTheModelsFileName() {
        assertEquals("640×384", widescreenSize("models/yolo11n-640x384.onnx"))
        assertEquals("1280×736", widescreenSize("models/yolo26x_1280x736.onnx"))
        for (square in listOf("models/yolo11n.onnx", "models/yolo11n-640.onnx", "models/yolo11n-640x640.onnx", "models/640x384/own.onnx", "")) {
            assertNull(square, widescreenSize(square))
        }
    }

    private fun ai(vararg values: Pair<String, Any?>) = sanitizeSettings(AI, JsonObject(values.associate { (key, value) ->
        key to when (value) {
            is Boolean -> JsonPrimitive(value)
            is Int -> JsonPrimitive(value)
            else -> JsonPrimitive(value as String?)
        }
    }))

    @Test
    fun showsWhatTheLoadedModelRunsAt() {
        assertEquals(
            listOf(
                "Model" to "YOLO11n · Nano", "Resolution" to "640×384",
                "Precision" to "FP32 (FP16 requested)", "Device" to "CUDA (GPU)",
            ),
            statusRows(AI, ai(
                "model_loaded" to true, "model_name" to "YOLO11n · Nano", "model_input_size" to "640×384", "precision" to "fp16",
                "active_precision" to "fp32", "active_device" to "CUDA (GPU)", "update_for_close_ups" to false,
            )),
        )
        // A server from before these, and a model that did not load.
        assertEquals(listOf("Model" to "Loaded"), statusRows(AI, ai("model_loaded" to true, "model_name" to null)))
        assertEquals(listOf("Model" to "Not Loaded"), statusRows(AI, ai("model_loaded" to false, "model_name" to "YOLO11n · Nano")))
        assertTrue(statusRows(AI, ai("model_loaded" to true, "update_for_close_ups" to true)).any { it.first == "Close-Ups" })
    }

    @Test
    fun aSavedModelReplacesWhatWasReportedAboutTheLastOne() {
        val before = ai("model_path" to "models/yolo11n-640x384.onnx", "model_loaded" to true, "model_name" to "YOLO11n · Nano", "model_input_size" to "640×384")
        val state = ServerSettingsUiState(server = JsonObject(mapOf(AI.section to before)))
        val payload = JsonObject(mapOf("model_path" to JsonPrimitive("models/own.onnx")))
        val after = JsonObject(mapOf(AI.section to ai("model_path" to "models/own.onnx", "model_loaded" to true, "model_name" to null, "model_input_size" to "512×512")))
        val saved = state.saved(AI, state, payload, after)
        assertEquals(listOf("Model" to "Loaded", "Resolution" to "512×512"), statusRows(AI, saved.baseline(AI)))
    }

    private val wide = AiModel("YOLO11n · Nano · 832×480", "models/yolo11n-832x480.onnx", installed = true, width = 832, exportInfo = AiModelExport(flexibleInput = true))

    @Test
    fun readsTheInstalledModels() {
        val models = SessionManager.json.decodeFromString<List<AiModel>>(
            """
            [{"id": "yolo11n", "label": "YOLO11n · Nano", "path": "models/yolo11n.onnx", "installed": false, "family": "object",
              "exported_imgsz": null, "size_bytes": null},
             {"id": "yolo11n", "label": "YOLO11n · Nano · 832×480", "path": "models/yolo11n-832x480.onnx", "installed": true,
              "family": "object", "exported_imgsz": 832, "export_size": "832x480", "export_info": {"flexible_input": true}}]
            """,
        )
        assertEquals(listOf(wide.copy(id = "yolo11n", size = JsonPrimitive("832x480"))), models.filter { it.installed })
    }

    @Test
    fun choosingAModelSetsItsInputSizeAndChoosingTheStoredOneUndoesBoth() {
        val stored = ai("model_path" to "models/yolo11n-640.onnx", "input_size" to 512, "face_model_path" to "")
        val state = ServerSettingsUiState(server = JsonObject(mapOf(AI.section to stored)))
        val chosen = state.choosing("model_path", wide)
        assertEquals(
            JsonObject(mapOf("model_path" to JsonPrimitive(wide.path), "input_size" to JsonPrimitive(832L))),
            chosen.payload(AI),
        )
        val back = chosen.choosing("model_path", AiModel("YOLO11n · Nano · 640×640", "models/yolo11n-640.onnx", installed = true, width = 640))
        assertFalse(back.dirty(AI))
        // The input size is the object detector's; a face model leaves it alone.
        val face = AiModel("YOLO11n · Face · 640×640", "models/yolov11n-face-640.onnx", installed = true, family = "face", width = 640)
        assertEquals(setOf("face_model_path"), state.choosing("face_model_path", face).payload(AI).keys)
    }

    @Test
    fun inputSizeIsFixedByModelsThatOnlyTakeTheirOwn() {
        fun size(path: String, vararg stored: Pair<String, Any?>, models: List<AiModel> = emptyList()) = fixedInputSize(
            ServerSettingsUiState(server = JsonObject(mapOf(AI.section to ai("input_size" to 640, *stored))), installedModels = models)
                .drafted(AI, "model_path", JsonPrimitive(path)),
        )
        val path = "models/yolo26s-768.onnx"
        fun square(flexible: Boolean?) = listOf(AiModel("YOLO26s · Small · 768×768", path, installed = true, width = 768, exportInfo = flexible?.let(::AiModelExport)))
        assertEquals("768×768", size(path, models = square(false)))
        assertNull(size(path, models = square(true)))
        assertNull(size(path, models = square(null)))
        assertEquals("832×480", size(wide.path, models = listOf(wide)))
        // A file that is not listed: only its running size tells.
        val running = arrayOf("model_path" to "models/own.onnx", "model_input_size" to "512×512")
        assertEquals("512×512", size("models/own.onnx", *running))
        assertNull(size("models/other.onnx", *running))
        assertNull(size("models/own.onnx", "model_path" to "models/own.onnx", "model_input_size" to "640×640"))
        assertNull(size("models/own.onnx", "model_path" to "models/own.onnx"))
    }

    private val schedule = SessionManager.json.decodeFromString<BackupScheduleResponse>(
        """
        {"settings": {"enabled": true, "drive": "/mnt/usb", "contents": "database", "frequency": "weekly", "weekday": 6, "time": "03:00",
                      "keep": 7, "since": "2026-06-01T00:00:00+00:00"},
         "status": {"error": "", "last_failure": null, "last_success": "2026-06-10T17:00:05+00:00", "size_bytes": 2048,
                    "file": "/mnt/usb/daygle-backups/a.sqlite3", "contents": "database", "running": false},
         "drives": [{"path": "/mnt/usb", "free_bytes": 1024, "total_bytes": null, "problems": {"database": "", "full": "Same disk."}}]}
        """,
    )

    private fun backups(settings: JsonObject = schedule.settings) = ServerSettingsUiState(
        server = JsonObject(mapOf(BACKUP.section to sanitizeSettings(BACKUP, JsonObject(settings + ("status" to schedule.status))))),
    )

    @Test
    fun backupSettingsAreSentAsTheServerStoresThem() {
        val state = backups()
        assertEquals("Sunday", BACKUP.fields.first { it.key == BACKUP_WEEKDAY }.summary(state.values(BACKUP)[BACKUP_WEEKDAY]))
        val edited = state.drafted(BACKUP, BACKUP_WEEKDAY, JsonPrimitive("0"))
            .drafted(BACKUP, "time", JsonPrimitive("21:30"))
            .drafted(BACKUP, "keep", JsonPrimitive("3"))
        assertEquals(
            JsonObject(mapOf(BACKUP_WEEKDAY to JsonPrimitive(0L), "time" to JsonPrimitive("21:30"), "keep" to JsonPrimitive(3L))),
            edited.payload(BACKUP),
        )
        assertNull(validateServerSettings(BACKUP, edited.values(BACKUP)))
        assertFalse(edited.drafted(BACKUP, BACKUP_WEEKDAY, JsonPrimitive("6")).dirtyKey(BACKUP_WEEKDAY))
        assertEquals("Invalid Time.", validateServerSettings(BACKUP, state.drafted(BACKUP, "time", JsonPrimitive("25:00")).values(BACKUP)))
    }

    private fun ServerSettingsUiState.dirtyKey(key: String) = draftKey(BACKUP, key) in drafts

    @Test
    fun backupStatusIsKeptApartFromTheSettings() {
        val state = backups()
        assertEquals("/mnt/usb/daygle-backups/a.sqlite3", state.backupStatus.file)
        assertFalse(state.backupStatus.running)
        val edited = state.drafted(BACKUP, "keep", JsonPrimitive("3"))
        val running = edited.withBackupStatus(JsonObject(mapOf("running" to JsonPrimitive(true))))
        assertTrue(running.backupStatus.running)
        assertEquals(edited.payload(BACKUP), running.payload(BACKUP))
        // Without the section, as on older servers, there is nothing to update.
        assertFalse(ServerSettingsUiState().withBackupStatus(schedule.status).available(BACKUP))
    }

    @Test
    fun aBackupNeedsAStoredDriveAndNoUnsavedChanges() {
        val state = backups()
        assertNull(backupBlocked(state))
        assertEquals("Save your changes first.", backupBlocked(state.drafted(BACKUP, "keep", JsonPrimitive("3"))))
        val noDrive = backups(JsonObject(schedule.settings + (BACKUP_DRIVE to JsonPrimitive(""))))
        assertEquals("Choose a drive and save first.", backupBlocked(noDrive))
    }

    @Test
    fun theDriveRowSaysWhatIsWrongWithTheDrive() {
        val drives: List<BackupDrive> = schedule.drives
        assertNull(driveNote(drives, "/mnt/usb", "database", null))
        assertEquals("Same disk.", driveNote(drives, "/mnt/usb", "full", null))
        assertEquals("Not connected.", driveNote(drives, "/mnt/gone", "database", null))
        assertNull(driveNote(drives, "", "database", null))
        assertTrue(driveNote(emptyList(), "", "database", null).orEmpty().startsWith("No other drive was found."))
        assertEquals("Looking for drives…", driveNote(null, "/mnt/usb", "database", null))
        assertEquals("Couldn't look for drives. Offline.", driveNote(null, "/mnt/usb", "database", "Offline."))
    }

    @Test
    fun offlineAlertRecipientsAreNotKept() {
        val read = JsonObject(mapOf(
            "enabled" to JsonPrimitive(true), "offline_delay_minutes" to JsonPrimitive(5),
            "recipients" to JsonArray(listOf(JsonPrimitive("a@example.com"))),
        ))
        val state = ServerSettingsUiState(server = JsonObject(mapOf(CAMERA_OFFLINE.section to sanitizeSettings(CAMERA_OFFLINE, read))))
        assertEquals(setOf("enabled", "offline_delay_minutes"), state.values(CAMERA_OFFLINE).keys)
        val edited = state.drafted(CAMERA_OFFLINE, "offline_delay_minutes", JsonPrimitive("10"))
        assertEquals(JsonObject(mapOf("offline_delay_minutes" to JsonPrimitive(10L))), edited.payload(CAMERA_OFFLINE))
        assertEquals("Invalid Offline Delay.", validateServerSettings(CAMERA_OFFLINE, state.drafted(CAMERA_OFFLINE, "offline_delay_minutes", JsonPrimitive("61")).values(CAMERA_OFFLINE)))
    }

    @Test
    fun theModelServersKeyIsNeverKept() {
        val read = JsonObject(mapOf("server_url" to JsonPrimitive("http://127.0.0.1:11434/v1"), "api_key" to JsonPrimitive("hidden"), "focus_crop" to JsonPrimitive(true)))
        assertEquals(setOf("server_url"), sanitizeSettings(AI_CHECKS, read).keys)
    }

    @Test
    fun onlySavingWithPurgingOnIsConfirmedFirst() {
        fun warning(purge: Boolean) = saveWarning(FALSE_POSITIVES, JsonObject(mapOf("purge_enabled" to JsonPrimitive(purge))))
        assertNull(warning(false))
        assertTrue(warning(true).orEmpty().contains("can't be recovered"))
        assertEquals(CAMERA_OFFLINE.warning, saveWarning(CAMERA_OFFLINE, JsonObject(emptyMap())))
    }

    private fun aiChecks(url: String = "http://127.0.0.1:11434/v1", vararg cameras: String) = ServerSettingsUiState(
        server = JsonObject(mapOf(AI_CHECKS.section to JsonObject(mapOf(
            "server_url" to JsonPrimitive(url), "camera_ids" to JsonArray(cameras.map(::JsonPrimitive)),
        )))),
    )

    @Test
    fun choosingCamerasIsAChangeOnlyWhenTheyDiffer() {
        val state = aiChecks(cameras = arrayOf("front", "yard"))
        assertFalse(state.drafted(AI_CHECKS, "camera_ids", JsonPrimitive("yard,front")).dirty(AI_CHECKS))
        val none = state.drafted(AI_CHECKS, "camera_ids", JsonPrimitive(""))
        assertEquals(JsonArray(emptyList()), none.payload(AI_CHECKS)["camera_ids"])
        assertEquals(JsonArray(listOf(JsonPrimitive("yard"))), state.drafted(AI_CHECKS, "camera_ids", JsonPrimitive("yard")).payload(AI_CHECKS)["camera_ids"])
        val cameras = listOf(Camera("front", "Front Door"))
        assertEquals("All Cameras", cameraNames(emptyList(), cameras))
        assertEquals("Front Door, yard", cameraNames(listOf("front", "yard"), cameras))
    }

    @Test
    fun offersTheBuiltInServersModelsOnlyWhileItIsInUse() {
        val ollama = OllamaStatus("http://127.0.0.1:11434/v1", models = listOf(OllamaModel("gemma3:4b", 3_300_000_000, true), OllamaModel("llama3:8b", 1, false), OllamaModel("odd", 1)))
        fun names(state: ServerSettingsUiState) = visionModels(state, ollama).map { it.path }
        assertEquals(listOf("gemma3:4b", "odd"), names(aiChecks()))
        assertEquals(listOf("gemma3:4b", "odd"), names(aiChecks("http://localhost:11434/v1/")))
        assertEquals(emptyList<String>(), names(aiChecks("http://10.0.0.9:11434/v1")))
        assertEquals(emptyList<AiModel>(), visionModels(aiChecks(), null))
    }

    private inline fun <reified T> parse(json: String): T = SessionManager.json.decodeFromString(json)

    @Test
    fun saysWhatTheModelMadeOfTheLatestEvent() {
        assertEquals(
            "Event 7 in 2.4 s. Person: confirmed (a man at the door); Cat: not there; Dog: error (timed out); Bird: unsure, so the alert would be sent.",
            describeTest(parse("""{"event_id":7,"latency_ms":2412,"model_listed":true,"verification":{"status":"confirmed","labels":{
                "person":{"present":true,"reason":"a man at the door"},"cat":{"present":false,"reason":""},
                "dog":{"error":"timed out"},"bird":{"present":null,"unsure":true,"reason":""}}}}""")),
        )
        assertEquals(
            "The model answered in 0.5 s. No event yet. The server doesn't list this model: check its name.",
            describeTest(parse("""{"latency_ms":500,"model_listed":false,"message":"No event yet."}""")),
        )
    }

    @Test
    fun saysHowTheModelIsDoing() {
        fun note(json: String) = modelNote(parse(json)) { "today" }
        assertEquals("Last answered today · 1.5 s per check", note("""{"avg_latency_ms":1500.0,"health":{"state":"ok","last_success_at":"x"}}"""))
        assertEquals("connection refused · today", note("""{"avg_latency_ms":null,"health":{"state":"error","last_error":"connection refused","last_error_at":"x"}}"""))
        assertEquals("Nothing was asked since the server started.", note("""{"health":{"state":"unknown"}}"""))
    }

    @Test
    fun saysHowPastEventsAndPurgesAreGoing() {
        assertNull(pastNote(DescribePastStatus()))
        assertEquals("Describing… 3 of 9 done", pastNote(DescribePastStatus(running = true, total = 9, done = 2, failed = 1)))
        assertEquals("Finished: 8 described, 1 failed", pastNote(DescribePastStatus(total = 9, done = 8, failed = 1, finishedAt = "x")))
        assertEquals("Nothing to describe in that period.", pastNote(DescribePastStatus(finishedAt = "x")))
        assertEquals("1 recording with its events, and 2 other events", purgeable(FalsePositiveStats(purgeableRecordings = 1, purgeableEvents = 2)))
        assertNull(purgeable(FalsePositiveStats()))
    }
}
