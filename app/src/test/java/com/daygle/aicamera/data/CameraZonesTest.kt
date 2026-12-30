package com.daygle.aicamera.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraZonesTest {

    private val camera = Json.parseToJsonElement(
        """{"id":"front","name":"Front Door","detection":{"model_path":"m.onnx","zones":[
        {"id":"drive","name":"Driveway","x":0.1,"y":0.1,"width":0.5,"height":0.5,"enabled":true,
         "points":[{"x":0.1,"y":0.1},{"x":0.6,"y":0.1},{"x":0.6,"y":0.6},{"x":0.1,"y":0.6}],
         "object_rules":[
           {"id":"p","label":"person","enabled":true,"record_on_detect":true,"min_confidence":0.5,"max_confidence":0.9,
            "min_box_area":null,"max_box_area":0.4,"min_aspect_ratio":null,"max_aspect_ratio":null,"active_start":null,"active_end":null,
            "alert_schedules":[{"id":"day","push_enabled":true,"push_recipients":["user:1"]}],"later":{"a":1}},
           {"label":"motion","enabled":false,"trigger_fraction":0.01,"confirm_cycles":3,"alert_schedules":[{"id":"s"}]}],
         "tripwire":{"a":{"x":0.2,"y":0.3},"b":{"x":0.4,"y":0.5},"name":"Gate"},
         "ignore_areas":[{"label":"dog","x":0.2,"y":0.2,"width":0.1,"height":0.1},{"label":"cat","x":0.8,"y":0.8,"width":0.1,"height":0.1}],
         "future":[1,2]},
        {"id":"path","name":"Path","enabled":false,"points":[{"x":0,"y":0},{"x":1,"y":0},{"x":1,"y":1},{"x":0,"y":1}],"object_rules":[]}]}}""",
    ).jsonObject
    private val zones = zonedCamera(camera)!!.zones
    private val drive = zones[0]
    private val path = zones[1]

    @Test
    fun `reads what a zone holds`() {
        assertEquals("Driveway", drive.name)
        assertTrue(drive.enabled)
        assertFalse(path.enabled)
        assertTrue(path.coversPicture)
        assertFalse(drive.coversPicture)
        assertEquals(listOf("Line Crossing"), drive.webOnlyRules)
        assertEquals(ZoneLine(ZonePoint(0.2, 0.3), ZonePoint(0.4, 0.5)), drive.line)
        assertEquals(listOf("dog", "cat"), drive.ignoredSpots.map { it.label })
        val (person, motion) = drive.rules
        assertTrue(person.alerts)
        assertEquals(1, person.limits)
        assertNull(person.window)
        assertFalse(motion.alerts)
        assertEquals(0.01, motion.motionTrigger, 0.0)
        assertEquals(3, motion.motionChecks)
    }

    @Test
    fun `a camera without zones or an id`() {
        assertEquals(ZonedCamera("yard", "yard", emptyList()), zonedCamera(JsonObject(mapOf("id" to JsonPrimitive("yard")))))
        assertNull(zonedCamera(JsonObject(emptyMap())))
    }

    @Test
    fun `an edit changes only its own part of the zone`() {
        val edited = drive.withName(" Drive ").withRule(0, drive.rules[0].withNumber("min_confidence", 0.6))
        assertEquals(setOf("name", "object_rules"), drive.json.keys.filter { drive.json[it] != edited.json[it] }.toSet())
        val rule = edited.rules[0].json
        assertEquals(listOf("min_confidence"), rule.keys.filter { rule[it] != drive.rules[0].json[it] })
        assertEquals(drive.rules[1], edited.rules[1])
        assertEquals("Drive", edited.name)
    }

    @Test
    fun `entering what is stored is no change`() {
        val rule = drive.rules[0]
        assertSame(rule, rule.withNumber("min_confidence", 0.50))
        assertSame(rule, rule.withNumber("min_box_area", null))
        assertSame(path, path.withPoints(Zone.FULL_PICTURE))
        assertEquals(rule, rule.withWindow("18:00", "06:00").withWindow(null, null))
        assertEquals(rule, rule.withFlag("enabled", false).withFlag("enabled", true))
    }

    @Test
    fun `a maximum is raised to its minimum as the server does`() {
        val rule = drive.rules[0]
        val limited = rule.withNumber("min_box_area", 0.5)
        assertEquals(0.5, limited.number("max_box_area")!!, 0.0)
        assertEquals(0.95, rule.withNumber("min_confidence", 0.95).maxConfidence, 0.0)
        assertEquals(JsonNull, limited.withNumber("max_box_area", null).json["max_box_area"])
    }

    @Test
    fun `times count only when both are set and differ`() {
        val rule = drive.rules[0]
        assertEquals("18:00" to "06:00", rule.withWindow("18:00", "06:00").window)
        assertNull(rule.withWindow("18:00", null).window)
        assertNull(rule.withWindow("18:00", "18:00").window)
    }

    @Test
    fun `corners are kept on the picture as precisely as the server stores them`() {
        val moved = drive.withPoints(listOf(ZonePoint(-0.2, 0.123456), ZonePoint(1.3, 0.0), ZonePoint(0.5, 1.0)))
        assertEquals(listOf(ZonePoint(0.0, 0.1235), ZonePoint(1.0, 0.0), ZonePoint(0.5, 1.0)), moved.points)
    }

    @Test
    fun `knows what is inside a zone that bends inwards`() {
        // A U shape, open at the top.
        val zone = drive.withPoints(
            listOf(0.0 to 0.0, 0.3 to 0.0, 0.3 to 0.7, 0.7 to 0.7, 0.7 to 0.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0).map { ZonePoint(it.first, it.second) },
        )
        assertTrue(zone.contains(ZonePoint(0.1, 0.5)))
        assertTrue(zone.contains(ZonePoint(0.5, 0.9)))
        assertFalse(zone.contains(ZonePoint(0.5, 0.3)))
        assertEquals(listOf(true, false), drive.ignoredSpots.map { drive.contains(it.center) })
    }

    @Test
    fun `a new zone gets a name of its own and detects nothing yet`() {
        val zone = Zone.new(Zone.FULL_PICTURE, zones + path.withName("Zone 4"), now = 5)
        assertEquals("Zone 5", zone.name)
        assertEquals("zone-5", zone.id)
        assertTrue(zone.enabled)
        assertTrue(zone.rules.isEmpty())
    }

    @Test
    fun `new rules start as on the web page`() {
        val motion = ZoneRule.new(MOTION, 1)
        assertEquals(0.0, motion.minConfidence, 0.0)
        assertEquals(0.02, motion.motionTrigger, 0.0)
        assertEquals(2, motion.motionChecks)
        assertEquals(0.45, ZoneRule.new(FACE, 1).minConfidence, 0.0)
        val car = ZoneRule.new("sports ball", 1)
        assertEquals(0.5, car.minConfidence, 0.0)
        assertTrue(car.enabled && car.records && !car.alerts && car.isObject)
        assertEquals(JsonPrimitive("sports-ball-1"), car.json["id"])
    }

    @Test
    fun `removing an ignored spot keeps the others`() {
        assertEquals(listOf("cat"), drive.withoutSpot(0).ignoredSpots.map { it.label })
    }

    @Test
    fun `only the zones are sent`() {
        val body = zonesBody(zones)
        assertEquals(setOf("detection"), body.keys)
        assertEquals(setOf("zones"), body["detection"]!!.jsonObject.keys)
        assertEquals(camera["detection"]!!.jsonObject["zones"]!!.jsonArray, body["detection"]!!.jsonObject["zones"] as JsonArray)
    }

    @Test
    fun `changes made elsewhere to other zones are kept`() {
        val mine = drive.withName("Mine")
        val theirs = path.withName("Theirs")
        val added = Zone.new(Zone.FULL_PICTURE, zones, 1)
        val addedThere = Zone.new(Zone.FULL_PICTURE, zones, 2)
        assertEquals(listOf(mine, path, added), mergeZones(zones, listOf(mine, path, added), zones))
        assertEquals(listOf(mine, theirs, addedThere, added), mergeZones(zones, listOf(mine, path, added), listOf(drive, theirs, addedThere)))
        // Deleted here, and deleted there.
        assertEquals(listOf(theirs), mergeZones(zones, listOf(path), listOf(drive, theirs)))
        assertEquals(listOf(mine), mergeZones(zones, listOf(mine, path), listOf(drive)))
    }

    @Test
    fun `a zone changed in both places is not saved`() {
        val mine = drive.withName("Mine")
        assertNull(mergeZones(zones, listOf(mine, path), listOf(drive.withName("Theirs"), path)))
        assertNull(mergeZones(zones, listOf(mine, path), listOf(path)))
        assertNull(mergeZones(zones, listOf(path), listOf(drive.withName("Theirs"), path)))
        // The same change is no conflict.
        assertEquals(listOf(mine, path), mergeZones(zones, listOf(mine, path), listOf(mine, path)))
    }

    @Test
    fun `zones that share an id can't be told apart`() {
        val twins = listOf(drive, drive.withName("Twin"))
        val edited = listOf(drive, drive.withName("Edited"))
        assertEquals(edited, mergeZones(twins, edited, twins))
        assertNull(mergeZones(twins, edited, listOf(drive.withName("Moved"), twins[1])))
    }

    @Test
    fun `a save whose answer got lost is only taken as saved when its own changes are there`() {
        val mine = drive.withName("Mine")
        val theirs = path.withName("Theirs")
        val added = Zone.new(Zone.FULL_PICTURE, zones, 1)
        // Tidied by the server, and with someone else's change.
        assertTrue(zonesSaved(zones, listOf(mine, path), listOf(drive.withName("Mine."), theirs)))
        // Only someone else's change is there.
        assertFalse(zonesSaved(zones, listOf(mine, path), listOf(drive, theirs)))
        assertFalse(zonesSaved(zones, listOf(mine, path), listOf(path)))
        assertTrue(zonesSaved(zones, listOf(path), listOf(theirs)))
        assertFalse(zonesSaved(zones, listOf(path), listOf(drive, theirs)))
        assertTrue(zonesSaved(zones, zones + added, listOf(drive, theirs, added)))
        assertFalse(zonesSaved(zones, zones + added, listOf(drive, theirs)))
        val twins = listOf(drive, drive.withName("Twin"))
        assertFalse(zonesSaved(twins, listOf(mine, twins[1]), twins))
    }
}
