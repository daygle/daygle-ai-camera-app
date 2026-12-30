package com.daygle.aicamera.ui.profiles

import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.CameraProfile
import com.daygle.aicamera.data.model.CameraProfileRequest
import com.daygle.aicamera.data.model.CameraProfilesResponse
import com.daygle.aicamera.data.model.ProfiledCamerasResponse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraProfilesTest {

    private val json = SessionManager.json

    private val presets = json.decodeFromString<CameraProfilesResponse>(
        """
        {"presets": [
            {"id": "balanced-day", "name": "Balanced (Day)", "builtin": true, "mode": "day",
             "settings": {"detection_interval_seconds": 0.5, "motion_denoise": true}, "used_by": ["Front Door"]},
            {"id": "yard-day", "name": "yard", "builtin": false, "mode": "day",
             "settings": {"detection_interval_seconds": 1, "object_detection_tiling": "2x2", "future_setting": 7},
             "used_by": ["Yard", "Shed"]},
            {"id": "alley-day", "name": "Alley", "builtin": false, "mode": "day", "settings": {}, "used_by": []},
            {"id": "balanced-night", "name": "Balanced (Night)", "builtin": true, "mode": "night", "settings": {}, "used_by": []}
        ]}
        """,
    ).presets
    private val builtIn = presets[0]
    private val yard = presets[1]

    private fun field(key: String) = profileSections.flatMap { it.fields }.first { it.key == key }

    @Test
    fun listsOwnProfilesBeforeBuiltInOnesPerMode() {
        val state = CameraProfilesUiState(profiles = presets)
        assertEquals(listOf("Alley", "yard", "Balanced (Day)"), state.profiles("day").map { it.name })
        assertEquals(listOf("Balanced (Night)"), state.profiles("night").map { it.name })
    }

    @Test
    fun builtInProfilesAreReadOnly() {
        val editor = ProfileEditor(builtIn).copy(name = "Other")
        assertTrue(editor.readOnly)
        assertFalse(editor.changed)
        assertFalse(editor.canSave)
    }

    @Test
    fun requestKeepsUnknownSettingsAndDropsOnesSetToGlobalDefault() {
        val editor = ProfileEditor(yard)
            .withField(field("object_detection_tiling"), null)
            .withField(field("motion_denoise"), JsonPrimitive(false))
            .withField(field("detection_confirm_frames"), JsonPrimitive("3"))
            .copy(name = " Yard ")
        assertTrue(editor.canSave)
        assertEquals(
            """{"name":"Yard","mode":"day","settings":{"detection_interval_seconds":1,"future_setting":7,"motion_denoise":false,"detection_confirm_frames":3}}""",
            json.encodeToString<CameraProfileRequest>(editor.request()),
        )
    }

    @Test
    fun puttingAValueBackIsNoChange() {
        val interval = field("detection_interval_seconds")
        val edited = ProfileEditor(yard).withField(interval, JsonPrimitive("2.5"))
        assertTrue(edited.changed)
        assertFalse(edited.withField(interval, JsonPrimitive("1.0")).changed)
        // Out of range: ignored.
        assertEquals(edited, edited.withField(interval, JsonPrimitive("99")))
    }

    @Test
    fun newProfileNeedsANameOnly() {
        val editor = ProfileEditor.new("night")
        assertFalse(editor.canSave)
        assertFalse(editor.changed)
        assertFalse(editor.copy(name = "  ").canSave)
        assertTrue(editor.copy(name = "Porch").canSave)
        assertEquals("night", editor.request().mode)
    }

    @Test
    fun duplicateStartsANewProfileFromTheSettingsOnScreen() {
        val copy = ProfileEditor(builtIn).duplicate()
        assertTrue(copy.isNew)
        assertFalse(copy.readOnly)
        assertEquals("Balanced Copy", copy.name)
        assertEquals(builtIn.settings, copy.settings)
        assertTrue(copy.canSave)
        assertFalse(copy.changed)

        val edited = ProfileEditor(yard).withField(field("motion_denoise"), JsonPrimitive(true)).duplicate()
        assertEquals(JsonPrimitive(true), edited.settings["motion_denoise"])
        assertTrue(edited.changed)

        val long = ProfileEditor(yard.copy(name = "x".repeat(MAX_PROFILE_NAME))).duplicate()
        assertEquals(MAX_PROFILE_NAME, long.name.length)
    }

    @Test
    fun savedProfileReplacesTheListedOne() {
        val editing = CameraProfilesUiState(profiles = presets, editor = ProfileEditor(yard), saving = true)
        val saved = editing.saved(yard.copy(name = "Back Yard"), isNew = false)
        assertNull(saved.editor)
        assertFalse(saved.saving)
        assertEquals(presets.size, saved.profiles.size)
        assertEquals("Back Yard saved and applied to Yard, Shed.", saved.message)

        val created = editing.saved(CameraProfile("porch-day", "Porch", "day"), isNew = true)
        assertEquals(presets.size + 1, created.profiles.size)
    }

    @Test
    fun namesTheValueASettingFallsBackTo() {
        val defaults = JsonObject(mapOf(
            "detection_interval_seconds" to JsonPrimitive(0.5),
            "motion_denoise" to JsonPrimitive(true),
        ))
        assertEquals("Global Default (0.5 seconds)", field("detection_interval_seconds").globalDefault(defaults))
        assertEquals("Global Default (Enabled)", field("motion_denoise").globalDefault(defaults))
        assertEquals("Global Default", field("object_detection_tiling").globalDefault(defaults))
    }

    @Test
    fun explainsSettingsThatAnotherOneMakesUnused() {
        val scan = field("periodic_scan_interval_seconds")
        val window = field("detection_confirm_window")
        val none = JsonObject(emptyMap())
        val defaults = JsonObject(mapOf(
            "always_run_object_detection" to JsonPrimitive(true),
            "detection_confirm_frames" to JsonPrimitive(1),
        ))
        assertEquals("Not used while Always Run Object Detection is enabled.", inactiveReason(scan, none, defaults))
        assertEquals("Only used when Required Detections is above 1.", inactiveReason(window, none, defaults))
        // The profile's own values win over the server's.
        val own = JsonObject(mapOf(
            "always_run_object_detection" to JsonPrimitive(false),
            "detection_confirm_frames" to JsonPrimitive(2),
        ))
        assertNull(inactiveReason(scan, own, defaults))
        assertNull(inactiveReason(window, own, defaults))
        assertNull(inactiveReason(window, none, none))
    }

    private val cameras = json.decodeFromString<ProfiledCamerasResponse>(
        """
        {"cameras": [
            {"id": "yard", "name": "Yard", "stream_url": "rtsp://cam/1",
             "timezone": "Australia/Sydney", "latitude": -33.8688, "longitude": 151.2093,
             "detection_profiles": {"active": "night", "source": "solar", "day": {"ingest_frame_fps": 4}, "night": {},
                "day_preset_id": "yard-day", "night_preset_id": "global-default-night"}},
            {"id": "old", "name": " ", "detection_profiles": {"active": "day", "source": "manual", "day": {}, "night": {}}}
        ]}
        """,
    ).cameras

    @Test
    fun namesTheProfilesACameraUses() {
        val state = CameraProfilesUiState(profiles = presets, cameras = cameras)
        assertEquals("yard", state.profileName("day", cameras[0].choice.dayProfileId))
        assertEquals("Global Default", state.profileName("night", cameras[0].choice.nightProfileId))
        assertEquals("Custom (This Camera Only)", state.profileName("day", null))
        assertEquals("Custom (This Camera Only)", state.profileName("day", "deleted-day"))
        assertEquals("old", cameras[1].displayName)
    }

    @Test
    fun offersOneModesProfilesAndTheCamerasOwnSettingsOnlyWhereItHasThem() {
        val state = CameraProfilesUiState(profiles = presets)
        assertEquals(listOf("Global Default", "Balanced"), state.choices("night", globalDefaultId("night")).map { it.second })
        assertEquals(listOf(null, "global-default-night", "balanced-night"), state.choices("night", null).map { it.first })
    }

    @Test
    fun sendsOnlyTheChoicesThatChanged() {
        val editor = CameraChoiceEditor(cameras[0])
        assertFalse(editor.changed)
        assertFalse(editor.manual)
        val night = editor.withProfile("night", "balanced-night")
        assertEquals("""{"detection_profiles":{"night_preset_id":"balanced-night"}}""", night.changes().toString())
        assertFalse(night.withProfile("night", "global-default-night").changed)

        val manual = CameraChoiceEditor(cameras[1])
        assertTrue(manual.manual)
        assertEquals(
            """{"detection_profiles":{"day_preset_id":"alley-day","active":"night"}}""",
            manual.withProfile("day", "alley-day").copy(active = "night").changes().toString(),
        )
    }

    @Test
    fun savedCameraReplacesTheListedOne() {
        val state = CameraProfilesUiState(cameras = cameras, cameraEditor = CameraChoiceEditor(cameras[0]), saving = true)
        val stored = cameras[0].copy(choice = cameras[0].choice.copy(dayProfileId = "alley-day"))
        val saved = state.saved(stored)
        assertNull(saved.cameraEditor)
        assertFalse(saved.saving)
        assertEquals(listOf(stored, cameras[1]), saved.cameras)
        assertEquals("Yard saved. It can take up to a minute to switch.", saved.message)
    }

    @Test
    fun onlyStoredProfilesOfYourOwnCanBeDeleted() {
        assertTrue(ProfileEditor(yard).canDelete)
        assertFalse(ProfileEditor(builtIn).canDelete)
        assertFalse(ProfileEditor.new("day").canDelete)
        assertFalse(ProfileEditor(yard).duplicate().canDelete)
    }

    @Test
    fun deletedProfileLeavesTheList() {
        val deleting = CameraProfilesUiState(profiles = presets, editor = ProfileEditor(yard), saving = true, deleting = true)
        val state = deleting.deleted(yard)
        assertEquals(presets - yard, state.profiles)
        assertNull(state.editor)
        assertFalse(state.saving)
        assertFalse(state.deleting)
        assertEquals("yard deleted.", state.message)
    }

    @Test
    fun readsCoordinatesAsCopiedFromAMap() {
        assertEquals(Coordinates(-33.8688, 151.2093), Coordinates.parse(" -33.8688, 151.2093 "))
        assertEquals(Coordinates(-33.8688, 151.209312), Coordinates.parse("\u221233.8688 151.2093123"))
        assertEquals("0.00001, -20", Coordinates.parse("0.00001,-20").toString())
        for (text in listOf("", "-33.8688", "91, 0", "0, 181", "33,86, 151,2", "north, east", "NaN, 0")) {
            assertNull(text, Coordinates.parse(text))
        }
    }

    @Test
    fun readsTheSwitchingAsTheServerAppliesIt() {
        val sun = cameras[0]
        assertEquals("solar", sun.source)
        assertEquals("solar", sun.copy(choice = sun.choice.copy(source = "schedule")).source)
        assertEquals("manual", sun.copy(longitude = null).source)
        assertEquals("onvif", cameras[1].copy(choice = cameras[1].choice.copy(source = "onvif")).source)
    }

    @Test
    fun leavingTheSunRemovesTheLocation() {
        val sun = CameraChoiceEditor(cameras[0])
        val times = sun.copy(source = "schedule").withStart("day", "06:30")
        assertTrue(times.removesLocation)
        assertEquals(
            """{"detection_profiles":{"source":"schedule","day_start":"06:30"},"latitude":null,"longitude":null}""",
            times.changes().toString(),
        )
        assertFalse(times.copy(source = "solar").changed)
        // The one shown is sent, as the server may have switched meanwhile.
        assertEquals(
            """{"detection_profiles":{"source":"manual","active":"night"},"latitude":null,"longitude":null}""",
            sun.copy(source = "manual").changes().toString(),
        )
    }

    @Test
    fun theSunNeedsALocation() {
        val solar = CameraChoiceEditor(cameras[1]).copy(source = "solar", timezone = "Australia/Perth")
        assertTrue(solar.changed)
        assertFalse(solar.canSave)
        val placed = solar.copy(location = Coordinates(-31.95, 115.86))
        assertTrue(placed.canSave)
        assertEquals(
            """{"detection_profiles":{"source":"solar"},"timezone":"Australia/Perth","latitude":-31.95,"longitude":115.86}""",
            placed.changes().toString(),
        )
        // Nothing of it is sent once switched back by hand.
        assertFalse(placed.copy(source = "manual").changed)
    }

    @Test
    fun offersThePhonesTimezoneFirstAndFindsCitiesByName() {
        val zones = timezones(current = "UTC", phone = "Australia/Sydney")
        assertEquals(listOf("Australia/Sydney", "UTC"), zones.take(2))
        assertEquals(zones.distinct(), zones)
        assertEquals(listOf("America/New_York"), zones.matching("new york"))
        assertEquals("UTC", timezones(current = "UTC", phone = "GMT").first())
    }
}
