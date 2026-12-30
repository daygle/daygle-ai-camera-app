package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.AppUser
import com.daygle.aicamera.data.model.EnrolledPerson
import com.daygle.aicamera.ui.alerts.AlertsUiState
import com.daygle.aicamera.ui.alerts.cooldownField
import com.daygle.aicamera.ui.alerts.skipAboveValue
import com.daygle.aicamera.ui.alerts.verifyNote
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertRecipientsTest {

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private val cameras: JsonArray = json.parseToJsonElement(
        """
        [{
          "id": "front", "name": "Front", "password": "********", "status": "online",
          "detection": {
            "zones": [{
              "id": "z1", "name": "Driveway",
              "object_rules": [{
                "label": "person", "min_confidence": 0.5,
                "alert_schedules": [
                  {"id": "day", "email_enabled": true, "email_recipients": ["glen@example.com", "old@typed.com"], "push_recipients": [], "notify_start": "06:00"},
                  {"id": "night", "push_enabled": true, "push_recipients": ["user:2"]}
                ]
              }],
              "tripwire": {"name": "Gate line", "email_enabled": false, "email_recipients": []}
            }],
            "sound": {"rules": [{"class": "glass_break", "name": "Glass Break", "push_enabled": true}]}
          }
        }]
        """,
    ).jsonArray

    private val faceRules: JsonArray = json.parseToJsonElement(
        """[{"id": "_unknown:front:z1", "name": "Unknown Person", "camera_id": "front", "zone_id": "z1", "email_enabled": true, "email_recipients": "a@example.com, user:1"}]""",
    ).jsonArray

    private val users: List<AppUser> = json.decodeFromString(
        """
        [
          {"id": 1, "username": "glen", "first_name": "Glen", "email": "glen@example.com", "ntfy_topic": "glen-phone", "is_active": 1},
          {"id": 2, "username": "sam", "email": "sam@example.com", "ntfy_topic": "", "is_active": 1},
          {"id": 3, "username": "gone", "email": "gone@example.com", "ntfy_topic": "gone-phone", "is_active": 0}
        ]
        """,
    )

    @Test
    fun findsEveryAlertWithItsRecipients() {
        val targets = alertTargets(cameras, faceRules)
        assertEquals(
            listOf("Person · Schedule 1", "Person · Schedule 2", "Gate line", "Sound · Glass Break", "Person · Unknown Person"),
            targets.map { it.title },
        )
        assertEquals("Front · Driveway", targets[0].scope)
        assertEquals(listOf("glen@example.com", "old@typed.com"), targets[0].email)
        assertEquals(listOf("user:2"), targets[1].push)
        assertTrue(targets[0].emailOn)
        assertEquals("Front · Driveway", targets[4].scope)
        assertEquals(listOf("a@example.com", "user:1"), targets[4].email)
    }

    @Test
    fun typedAddressesOfUsersShowAsThoseUsers() {
        assertEquals(listOf("user:1", "old@typed.com"), toRecipientRefs(listOf("GLEN@example.com", "old@typed.com"), users))
    }

    @Test
    fun pickerListsReachableUsersThenEntriesThatReachNobody() {
        val email = recipientOptions(listOf("user:1", "old@typed.com", "user:3", "user:9"), users, RecipientChannel.EMAIL)
        assertEquals(
            listOf(
                RecipientOption("user:1", "Glen", "glen@example.com", orphan = false),
                RecipientOption("user:2", "sam", "sam@example.com", orphan = false),
                RecipientOption("old@typed.com", "old@typed.com", "Not a user", orphan = true),
                RecipientOption("user:3", "gone", "Inactive, gets no email", orphan = true),
                RecipientOption("user:9", "Deleted user #9", "Gets no email", orphan = true),
            ),
            email,
        )
        val push = recipientOptions(listOf("user:2"), users, RecipientChannel.PUSH)
        assertEquals(listOf("user:1", "user:2"), push.map { it.value })
        assertEquals("No push topic", push[1].detail)
    }

    @Test
    fun savingChangesOnlyTheRecipientLists() {
        val target = alertTargets(cameras, faceRules)[1]
        val updated = withAlert(cameras, target.copy(email = listOf("user:1"), push = listOf("user:1", "user:2")))
        val schedule = updated[0].jsonObject["detection"]!!.jsonObject["zones"]!!.jsonArray[0].jsonObject["object_rules"]!!
            .jsonArray[0].jsonObject["alert_schedules"]!!.jsonArray[1].jsonObject
        assertEquals(JsonArray(listOf(JsonPrimitive("user:1"))), schedule["email_recipients"])
        assertEquals(JsonArray(listOf(JsonPrimitive("user:1"), JsonPrimitive("user:2"))), schedule["push_recipients"])
        // Everything else is exactly as read, including fields the app doesn't model.
        fun stripSchedule(root: JsonArray): JsonArray = withAlert(root, target.copy(email = emptyList(), push = emptyList()))
        assertEquals(stripSchedule(cameras), stripSchedule(updated))
        assertEquals(JsonPrimitive("********"), updated[0].jsonObject["password"])
    }

    @Test
    fun faceRuleEmailIsSavedAsAString() {
        val target = alertTargets(cameras, faceRules).last()
        val updated = withAlert(faceRules, target.copy(email = listOf("user:1", "a@example.com"), push = listOf("user:1")))
        val rule = updated[0] as JsonObject
        assertEquals(JsonPrimitive("user:1, a@example.com"), rule["email_recipients"])
        assertEquals(JsonPrimitive("Unknown Person"), rule["name"])
    }

    private val cameraOffline: JsonObject = json.parseToJsonElement(
        """{"enabled": true, "offline_delay_minutes": 5, "recipients": ["glen@example.com"], "push_recipients": ["user:1"]}""",
    ).jsonObject

    @Test
    fun cameraOfflineComesFirstWithItsOwnRecipientKeys() {
        val targets = alertTargets(cameras, faceRules, cameraOffline)
        val offline = targets.first()
        assertEquals(AlertSource.CAMERA_OFFLINE, offline.source)
        assertEquals("Camera Offline", offline.title)
        assertEquals("All cameras", offline.scope)
        assertTrue(offline.emailOn)
        assertEquals(listOf("glen@example.com"), offline.email)
        assertEquals(listOf("user:1"), offline.push)
        assertEquals(6, targets.size)
        // Without the settings (older server) the list is as before.
        assertEquals(5, alertTargets(cameras, faceRules).size)
    }

    @Test
    fun faceRuleUsesItsOwnCamerasZoneName() {
        val twoCameras = json.parseToJsonElement(
            """[{"id": "front", "name": "Front", "detection": {"zones": [{"id": "z1", "name": "Driveway"}]}},
                {"id": "back", "name": "Back", "detection": {"zones": [{"id": "z1", "name": "Garden"}]}}]""",
        ).jsonArray
        val rule = json.parseToJsonElement(
            """[{"name": "Guess", "camera_id": "front", "zone_id": "z1"}]""",
        ).jsonArray
        assertEquals("Front · Driveway", alertTargets(twoCameras, rule).single().scope)
    }

    @Test
    fun savingCameraOfflineKeepsTheSwitchAndDelay() {
        val updated = withOfflineAlert(cameraOffline, cameraOfflineTarget(cameraOffline).copy(email = listOf("user:1", "old@typed.com"), push = emptyList()))
        assertEquals(JsonArray(listOf(JsonPrimitive("user:1"), JsonPrimitive("old@typed.com"))), updated["recipients"])
        assertEquals(JsonArray(emptyList()), updated["push_recipients"])
        assertEquals(JsonPrimitive(true), updated["enabled"])
        assertEquals(JsonPrimitive(5), updated["offline_delay_minutes"])
    }

    @Test
    fun findsCoPresenceAlertsByTheirName() {
        val config = json.parseToJsonElement(
            """[{"id": "front", "name": "Front", "detection": {"zones": [{"id": "z1", "name": "Driveway",
                "co_presence": {"name": "Person with pet", "push_enabled": true, "push_recipients": ["user:1"]}}]}}]""",
        ).jsonArray
        val target = alertTargets(config, JsonArray(emptyList())).single()
        assertEquals("Person with pet", target.title)
        assertTrue(target.pushOn)
        val saved = withAlert(config, target.copy(email = listOf("user:2")))
        assertEquals(listOf("user:2"), alertTargets(saved, JsonArray(emptyList())).single().email)
    }

    private val verifiable = json.parseToJsonElement(
        """[{"id": "front", "name": "Front", "password": "********", "detection": {"zones": [{"name": "Driveway", "object_rules": [
            {"label": "person", "ai_verify": false, "ai_verify_skip_above": 0.8, "alert_schedules": [{"id": "day"}, {"id": "night"}]},
            {"label": "car", "ai_verify": true, "ai_verify_skip_above": 1.0, "alert_schedules": [{"id": "all"}]},
            {"label": "motion", "ai_verify": false, "alert_schedules": [{"id": "all"}]}
        ]}]}}]""",
    ).jsonArray

    @Test
    fun aiVerifyIsSharedByEverySchedule() {
        val targets = alertTargets(verifiable, JsonArray(emptyList()))
        assertEquals(listOf(false, false, true, null), targets.map { it.verify?.on })
        assertEquals(targets[0].verify, targets[1].verify)
        assertEquals(0.8, targets[0].verify!!.skipAbove, 0.0)
        // Older servers don't have it.
        assertTrue(alertTargets(cameras, faceRules).all { it.verify == null })
    }

    @Test
    fun savingAiVerifyChangesNothingElse() {
        val person = alertTargets(verifiable, JsonArray(emptyList()))[0].verify!!
        val updated = withAiVerify(verifiable, person.copy(on = true))
        assertEquals(listOf(true, true, true, null), alertTargets(updated, JsonArray(emptyList())).map { it.verify?.on })
        assertEquals(verifiable, withAiVerify(updated, person))
    }

    @Test
    fun switchingAiVerifyBackIsNoChange() {
        val loaded = AlertsUiState(stored = AlertConfig(users, verifiable, JsonArray(emptyList())))
        val person = loaded.targets[0].verify!!
        val on = loaded.withVerify(person.copy(on = true))
        assertEquals(listOf(true, true, true, null), on.targets.map { it.verify?.on })
        assertTrue(on.dirty)
        assertFalse(on.withVerify(person).dirty)
        val car = loaded.targets[2].verify!!
        assertNull(loaded.verifyWarning)
        assertTrue(loaded.copy(modelError = "timed out").verifyWarning!!.contains("timed out"))
        assertNull(loaded.copy(modelError = "timed out").withVerify(car.copy(on = false)).verifyWarning)
    }

    @Test
    fun skipAboveIsSavedAndSharedByEverySchedule() {
        val person = alertTargets(verifiable, JsonArray(emptyList()))[0].verify!!
        val updated = withAiVerify(verifiable, person.copy(on = true, skipAbove = 0.65))
        assertEquals(listOf(0.65, 0.65, 1.0, null), alertTargets(updated, JsonArray(emptyList())).map { it.verify?.skipAbove })
        assertEquals(listOf("0 · Checks No Alerts", "0.65", "1 · Checks Every Alert"), listOf(0.0, 0.65, 1.0).map(::skipAboveValue))
        assertTrue(verifyNote(person).endsWith("Applies to every schedule of this alert."))
        assertFalse(verifyNote(person.copy(schedules = 1)).contains("schedule"))
    }

    private fun loaded(cameras: JsonArray = this.cameras) = AlertConfig(users, cameras, faceRules, cameraOffline)
        .let { AlertsUiState(stored = it) }

    @Test
    fun turningAChannelOnChangesOnlyThatSchedule() {
        val before = alertTargets(cameras, faceRules)
        val night = before[1]
        val updated = withAlert(cameras, night.withChannel(RecipientChannel.EMAIL, true))
        val after = alertTargets(updated, faceRules)
        assertEquals(before.map { if (it.key == night.key) it.copy(emailOn = true) else it }, after)
        val face = before.last()
        val faces = withAlert(faceRules, face.withChannel(RecipientChannel.EMAIL, false).withChannel(RecipientChannel.PUSH, true))
        assertEquals(listOf(false to true), alertTargets(JsonArray(emptyList()), faces).map { it.emailOn to it.pushOn })
        assertEquals(JsonPrimitive("a@example.com, user:1"), faces[0].jsonObject["email_recipients"])
    }

    @Test
    fun cameraOfflineHasOneSwitchForBoth() {
        val off = cameraOfflineTarget(cameraOffline).withChannel(RecipientChannel.PUSH, false)
        assertFalse(off.emailOn || off.pushOn)
        assertEquals(JsonObject(cameraOffline + ("enabled" to JsonPrimitive(false))), withOfflineAlert(cameraOffline, off))
    }

    @Test
    fun switchingAChannelBackIsNoChange() {
        val state = loaded()
        val gate = state.targets.first { it.title == "Gate line" }
        val on = state.withTarget(gate.key) { it.withChannel(RecipientChannel.PUSH, true) }
        assertTrue(on.dirty)
        assertFalse(on.withTarget(gate.key) { it.withChannel(RecipientChannel.PUSH, false) }.dirty)
        // Ticked again, somebody comes last in the list.
        val day = state.targets.first { it.title == "Person · Schedule 1" }
        val unticked = state.withTarget(day.key) { it.copy(email = it.email - "user:1") }
        assertTrue(unticked.dirty)
        assertFalse(unticked.withTarget(day.key) { it.copy(email = it.email + "user:1") }.dirty)
    }

    @Test
    fun saysWhenAnAlertReachesNobody() {
        val gate = alertTargets(cameras, faceRules).first { it.title == "Gate line" }
        assertFalse(gate.reachesNobody(RecipientChannel.EMAIL, users))
        val on = gate.withChannel(RecipientChannel.EMAIL, true).withChannel(RecipientChannel.PUSH, true)
        assertTrue(on.reachesNobody(RecipientChannel.EMAIL, users))
        assertTrue(on.copy(email = listOf("user:3", "old@typed.com")).reachesNobody(RecipientChannel.EMAIL, users))
        assertFalse(on.copy(email = listOf("user:3", "user:2")).reachesNobody(RecipientChannel.EMAIL, users))
        // Pushes go to the shared topic, unless those ticked have no topic.
        assertFalse(on.reachesNobody(RecipientChannel.PUSH, users))
        assertTrue(on.copy(push = listOf("user:2")).reachesNobody(RecipientChannel.PUSH, users))
        assertFalse(cameraOfflineTarget(cameraOffline).copy(email = emptyList()).reachesNobody(RecipientChannel.EMAIL, users))
    }

    @Test
    fun saysWhenTheDetectionOrItsZoneIsOff() {
        fun inactive(zone: Boolean, rule: Boolean, sound: Boolean) = alertTargets(
            json.parseToJsonElement(
                """[{"id": "front", "detection": {"zones": [{"id": "z1", "enabled": $zone, "object_rules": [{"label": "car", "enabled": $rule, "alert_schedules": [{}]}],
                    "loiter": {"enabled": true}}], "sound": {"enabled": $sound, "rules": [{"class": "bark"}]}}}]""",
            ).jsonArray,
            JsonArray(emptyList()),
        ).map { it.inactive }
        assertEquals(listOf(false, false, false), inactive(zone = true, rule = true, sound = true))
        assertEquals(listOf(true, false, true), inactive(zone = true, rule = false, sound = false))
        assertEquals(listOf(true, true, false), inactive(zone = false, rule = true, sound = true))
        // Unsaid means on.
        assertFalse(alertTargets(cameras, faceRules).any { it.inactive })
    }

    @Test
    fun warnsWhenTheServerSendsNothingOnAChannel() {
        fun settings(text: String) = json.parseToJsonElement(text).jsonObject
        assertTrue(canDeliver(RecipientChannel.EMAIL, settings("""{"enabled": true, "host": "smtp", "from_address": "a@b.c"}""")))
        assertFalse(canDeliver(RecipientChannel.EMAIL, settings("""{"enabled": true, "host": "smtp", "from_address": ""}""")))
        assertFalse(canDeliver(RecipientChannel.PUSH, settings("""{"enabled": false, "server_url": "https://ntfy.sh", "topic": "t"}""")))
        val state = loaded()
        assertTrue(state.deliveryWarnings.isEmpty())
        assertTrue(state.copy(undeliverable = setOf(RecipientChannel.PUSH)).deliveryWarnings.single().startsWith("Push delivery is off"))
        val quiet = state.targets.fold(state.copy(undeliverable = RecipientChannel.entries.toSet())) { s, target ->
            s.withTarget(target.key) { it.copy(emailOn = false, pushOn = false) }
        }
        assertTrue(quiet.deliveryWarnings.isEmpty())
    }

    private val timed = json.parseToJsonElement(
        """[{"id": "front", "detection": {"zones": [{"id": "z1",
            "object_rules": [{"label": "person", "active_start": "20:00", "active_end": "07:00", "alert_schedules": [
                {"id": "a", "notify_start": "22:00", "notify_end": "06:00"}, {"id": "b", "notify_start": "06:00", "notify_end": "06:00"}]}],
            "tripwire": {"cooldown_seconds": 0, "notify_start": null, "notify_end": null},
            "ai_tags": {"cooldown_seconds": 300}}],
            "sound": {"rules": [{"class": "dog_bark", "cooldown_seconds": 7.5, "active_start": "08:00", "active_end": "09:00"}]}}}]""",
    ).jsonArray

    @Test
    fun findsTimesAndCooldowns() {
        val targets = alertTargets(timed, faceRules)
        assertEquals(listOf("22:00" to "06:00", null, null, null, null, null), targets.map { it.window })
        assertEquals(listOf("20:00" to "07:00", "20:00" to "07:00", null, null, "08:00" to "09:00", null), targets.map { it.detected })
        assertEquals(listOf(null, null, 0.0, 300.0, 7.5, null), targets.map { it.cooldown })
        assertEquals(listOf(true, true, true, true, true, false), targets.map { it.timed })
        assertFalse(cameraOfflineTarget(cameraOffline).timed)
    }

    @Test
    fun savingTimesAndCooldownChangesOnlyThem() {
        val none = JsonArray(emptyList())
        val before = alertTargets(timed, none)
        val sound = before.last()
        // Saved as they are, nothing changes for the server.
        assertEquals(before, before.fold(timed) { root, target -> withAlert(root, target) }.let { alertTargets(it, none) })
        val updated = withAlert(withAlert(timed, sound.copy(cooldown = 60.0)), before[0].withWindow(null))
        assertEquals(
            listOf(before[0].copy(window = null)) + before.subList(1, 4) + sound.copy(cooldown = 60.0),
            alertTargets(updated, none),
        )
        val rule = updated[0].jsonObject["detection"]!!.jsonObject["sound"]!!.jsonObject["rules"]!!.jsonArray[0].jsonObject
        assertEquals("60", rule["cooldown_seconds"].toString())
        // Face rules have neither.
        val face = withAlert(faceRules, alertTargets(none, faceRules).single())[0].jsonObject
        assertFalse(face.keys.any { it.startsWith("notify") || it.startsWith("cooldown") })
    }

    @Test
    fun equalTimesMeanAnyTime() {
        val target = alertTargets(timed, faceRules)[0]
        assertNull(target.withWindow("08:00" to "08:00").window)
        val state = AlertsUiState(stored = AlertConfig(users, timed, faceRules))
        val changed = state.withTarget(target.key) { it.withWindow("08:00" to "10:00") }
        assertTrue(changed.dirty)
        assertFalse(changed.withTarget(target.key) { it.withWindow("22:00" to "06:00") }.dirty)
    }

    @Test
    fun soundsHaveAShortestCooldown() {
        val (crossing, tags, sound) = alertTargets(timed, JsonArray(emptyList())).takeLast(3).map(::cooldownField)
        assertEquals("None", crossing.summary(JsonPrimitive("0")))
        assertEquals("300 seconds", tags.summary(JsonPrimitive("300")))
        assertNull(sound.parse(JsonPrimitive("4")))
        assertEquals("Allowed: 5 to 86400.", sound.hint)
        // Only sounds keep fractions of a second.
        assertEquals(JsonPrimitive(7.5), sound.parse(JsonPrimitive("7.5")))
        assertNull(tags.parse(JsonPrimitive("7.5")))
    }

    private fun schedules(state: AlertsUiState) = state.config!!.cameras[0].jsonObject["detection"]!!.jsonObject["zones"]!!.jsonArray[0]
        .jsonObject["object_rules"]!!.jsonArray[0].jsonObject["alert_schedules"]!!.jsonArray

    @Test
    fun addedScheduleStartsBlankAfterTheOthers() {
        val state = loaded()
        assertEquals(listOf(false, true), state.targets.filter { it.schedules == 2 }.map { it.lastSchedule })
        // Other alerts have no schedules.
        assertTrue(state.targets.filter { it.schedules == 0 }.none { it.lastSchedule })
        val night = state.targets.first { it.title == "Person · Schedule 2" }
        val added = state.withAddedSchedule(night.key, 7)
        val blank = added.targets.first { it.title == "Person · Schedule 3" }
        assertTrue(blank.blank && blank.lastSchedule)
        assertEquals(schedules(state), JsonArray(schedules(added).take(2)))
        assertEquals(JsonPrimitive("schedule-7"), schedules(added)[2].jsonObject["id"])
        assertEquals(setOf(AlertSource.CAMERAS), added.changed)
        // Taken away again, there is nothing to save.
        val back = added.withoutSchedule(blank.key)
        assertFalse(back.dirty)
        assertEquals(state.config, back.config)
    }

    @Test
    fun removingAScheduleKeepsWhatWasSetOnTheOthers() {
        val state = loaded()
        val (day, night) = state.targets.filter { it.schedules == 2 }
        val edited = state.withTarget(night.key) { it.withWindow("22:00" to "06:00") }.withoutSchedule(day.key)
        assertEquals(listOf(JsonPrimitive("night")), schedules(edited).map { it.jsonObject["id"] })
        val left = edited.targets.first { it.schedules == 1 }
        assertEquals("Person", left.title)
        assertEquals("22:00" to "06:00", left.window)
        assertEquals(listOf("user:2"), left.push)
        assertTrue(edited.dirty)
        // Everything but that object is as it was.
        assertEquals(state.targets.drop(3), edited.targets.drop(2))
        assertEquals(state.config!!.faceRules, edited.config!!.faceRules)
    }

    @Test
    fun onlyTheEditedPartsAreSaved() {
        val state = loaded()
        assertTrue(state.changed.isEmpty())
        val face = state.targets.last()
        assertEquals(setOf(AlertSource.FACE_RULES), state.withTarget(face.key) { it.withChannel(RecipientChannel.PUSH, true) }.changed)
        val offline = state.targets.first()
        assertEquals(setOf(AlertSource.CAMERA_OFFLINE), state.withTarget(offline.key) { it.withChannel(RecipientChannel.PUSH, false) }.changed)
    }

    private val alice = EnrolledPerson(7, "Alice", faceCount = 3)

    private fun camera(id: String, zones: String, labels: String = "[]"): String =
        """{"id": "$id", "name": "$id cam", "detection": {"object_labels": $labels, "zones": [$zones]}}"""

    private fun zone(id: String, rules: String, more: String = ""): String = """{"id": "$id", "name": "$id zone", "object_rules": [$rules]$more}"""

    private fun places(vararg cameras: String) = alertPlaces(json.parseToJsonElement(cameras.joinToString(",", "[", "]")).jsonArray)

    @Test
    fun zonesThatDontDetectFacesAreTold() {
        val face = """{"label": "face"}"""
        val person = """{"label": "person"}"""
        // One zone with faces keeps the server from looking for them in the others.
        assertEquals(listOf(true, false, false), places(camera("a", listOf(zone("1", face), zone("2", person), zone("3", "")).joinToString())).map { it.faces })
        // Without any, only a zone that isn't limited to other objects lets them through.
        val limited = zone("2", person, """, "object_labels": ["person"]""")
        assertEquals(listOf(true, false), places(camera("a", zone("1", "") + "," + limited)).map { it.faces })
        assertEquals(listOf(false), places(camera("a", zone("1", ""), labels = """["car"]""")).map { it.faces })
        assertEquals(listOf(false), places(camera("a", zone("1", "", """, "monitor_objects": false"""))).map { it.faces })
        // A rule or zone that is off counts for nothing.
        val off = zone("1", face, """, "enabled": false""")
        assertEquals(listOf(true to true, false to true), places(camera("a", off + "," + zone("2", ""))).map { it.off to it.faces })
        assertEquals(listOf(false), places(camera("a", zone("1", """{"label": "face", "enabled": false}""", """, "object_labels": ["car"]"""))).map { it.faces })
    }

    @Test
    fun addedPersonAlertStartsBlankAndIsSavedAlone() {
        val state = loaded().let { it.copy(stored = it.stored!!.copy(people = listOf(alice)), config = it.config!!.copy(people = listOf(alice))) }
        val place = state.places.single { it.zoneId == "z1" }
        val added = state.withPerson(place, alice)
        val target = added.targets.last()
        assertEquals("Person · Alice", target.title)
        assertEquals("Front · Driveway", target.scope)
        assertTrue(target.blank)
        assertEquals(setOf(AlertSource.FACE_RULES), added.changed)
        assertEquals(1, added.added)
        val rule = added.config!!.faceRules.last().jsonObject
        assertEquals(listOf("zone:z1:person:7", "7", "front", "z1", ""), listOf("id", "person_id", "camera_id", "zone_id", "email_recipients").map { (rule[it] as JsonPrimitive).content })
        // One alert for a person in a zone, and taken away again nothing is left to save.
        assertEquals(added, added.withPerson(place, alice))
        assertFalse(added.withoutPerson(target.key).dirty)
        // Unknown people have one here already.
        assertEquals(state, state.withPerson(place, null))
        assertTrue(state.withoutPerson(state.targets.last().key).withPerson(place, null).targets.last().blank)
    }

    @Test
    fun peopleOfTheSameNameAreToldApart() {
        val state = loaded().let { it.copy(config = it.config!!.copy(people = listOf(alice))) }
        val place = state.places.first()
        val stored = state.withPerson(place, alice).let { it.copy(stored = it.config) }
        assertFalse(stored.dirty)
        assertTrue(stored.withoutPerson(stored.targets.last().key).withPerson(place, alice.copy(id = 8)).dirty)
    }

    @Test
    fun personAlertsAreMatchedAsTheServerDoes() {
        val place = places(camera("a", zone("1", ""))).single()
        fun rules(vararg rules: String) = json.parseToJsonElement(rules.joinToString(",", "[", "]")).jsonArray
        // One for every camera covers this zone; one elsewhere doesn't.
        assertTrue(hasPersonAlert(rules("""{"id": "x", "person_id": 7}"""), place, alice))
        assertFalse(hasPersonAlert(rules("""{"id": "x", "person_id": "7", "camera_id": "b"}"""), place, alice))
        assertFalse(hasPersonAlert(rules("""{"id": "x", "person_id": "7", "camera_id": "a", "zone_id": "2"}"""), place, alice))
        // The id alone makes an alert one for unknown people.
        val mixed = rules("""{"id": "_unknown:a:1", "person_id": "7", "camera_id": "a", "zone_id": "1"}""")
        assertFalse(hasPersonAlert(mixed, place, alice))
        assertTrue(hasPersonAlert(mixed, place, null))
        assertTrue(hasPersonAlert(rules("""{"id": "_unknown"}"""), place, null))
        // The server drops an alert whose id is taken.
        val taken = rules("""{"id": "zone:1:person:7", "person_id": "9", "camera_id": "b", "zone_id": "1"}""")
        assertEquals(JsonPrimitive("zone:1:person:7-2"), withPersonAlert(taken, place, alice).last().jsonObject["id"])
    }

    @Test
    fun recognitionWarningOnlyWhenAPersonAlertIsSent() {
        val state = loaded().copy(recognitionOff = true)
        assertNotNull(state.recognitionWarning)
        assertNull(state.copy(recognitionOff = false).recognitionWarning)
        assertNull(state.withoutPerson(state.targets.last().key).recognitionWarning)
        fun settings(enabled: Boolean, loaded: Boolean) = JsonObject(mapOf("enabled" to JsonPrimitive(enabled), "model_loaded" to JsonPrimitive(loaded)))
        assertEquals(listOf(true, false, false), listOf(true to true, true to false, false to true).map { (on, model) -> canRecognize(settings(on, model)) })
    }

    @Test
    fun listeningTimesAreSavedForSoundsAlone() {
        val none = JsonArray(emptyList())
        val before = alertTargets(timed, none)
        assertEquals(listOf(false, false, false, false, true), before.map { it.isSound })
        fun sound(root: JsonArray) = root[0].jsonObject["detection"]!!.jsonObject["sound"]!!.jsonObject["rules"]!!.jsonArray[0].jsonObject
        val night = withAlert(timed, before.last().withListening("22:00" to "06:30"))
        assertEquals(listOf("22:00", "06:30"), listOf("active_start", "active_end").map { (sound(night)[it] as JsonPrimitive).content })
        assertEquals("22:00" to "06:30", alertTargets(night, none).last().detected)
        // Nothing else of the sound, nor any other alert, changes.
        assertEquals(before.dropLast(1), alertTargets(night, none).dropLast(1))
        assertEquals(before.last(), alertTargets(night, none).last().copy(detected = before.last().detected))
        // Equal times are any time.
        assertNull(before.last().withListening("08:00" to "08:00").detected)
        assertNull(alertTargets(withAlert(timed, before.last().withListening(null)), none).last().detected)
        // An object's times are set with its zone, so saving its alert leaves them as they were.
        val person = withAlert(timed, before.first().withChannel(RecipientChannel.PUSH, true))[0].jsonObject["detection"]!!.jsonObject["zones"]!!
            .jsonArray[0].jsonObject["object_rules"]!!.jsonArray[0].jsonObject
        assertEquals(JsonPrimitive("20:00"), person["active_start"])
        // Not carried onto the schedule either.
        assertFalse("active_start" in person["alert_schedules"]!!.jsonArray[0].jsonObject)
    }

    @Test
    fun listeningTimesSetBackLeaveNothingToSave() {
        val state = AlertsUiState(stored = AlertConfig(users, timed, faceRules))
        val key = state.targets.single { it.isSound }.key
        val changed = state.withTarget(key) { it.withListening(null) }
        assertEquals(setOf(AlertSource.CAMERAS), changed.changed)
        assertFalse(changed.withTarget(key) { it.withListening("08:00" to "09:00") }.dirty)
    }
}
