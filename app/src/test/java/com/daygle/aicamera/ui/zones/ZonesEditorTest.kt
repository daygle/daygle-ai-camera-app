package com.daygle.aicamera.ui.zones

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.daygle.aicamera.data.FACE
import com.daygle.aicamera.data.MOTION
import com.daygle.aicamera.data.Zone
import com.daygle.aicamera.data.ZonePoint
import com.daygle.aicamera.data.ZoneRule
import com.daygle.aicamera.data.ZonedCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZonesEditorTest {

    private fun points(vararg at: Pair<Double, Double>) = at.map { ZonePoint(it.first, it.second) }
    private val square = points(0.2 to 0.2, 0.6 to 0.2, 0.6 to 0.6, 0.2 to 0.6)
    private val small = points(0.3 to 0.3, 0.4 to 0.3, 0.4 to 0.4)
    private val a = Zone.new(square, emptyList(), 1).let { it.withRules(listOf(ZoneRule.new("person", 1), ZoneRule.new(MOTION, 1))) }
    private val b = Zone.new(small, listOf(a), 2)
    private val editor = ZonesEditor(ZonedCamera("c", "Front", listOf(a, b)))
    private val size = IntSize(1000, 500)

    @Test
    fun `a drag is undone in one go`() {
        val open = editor.copy(zone = 0, mode = PictureMode.SHAPE)
        val dragged = (1..5).fold(open) { e, i ->
            e.withOpenZone(continues = i > 1) { it.withPoints(moved(square, Grab.Corner(0), -0.01 * i, 0.0)) }
        }
        assertEquals(0.15, dragged.openZone!!.points[0].x, 0.0)
        assertTrue(dragged.changed)
        val undone = dragged.undo()
        assertFalse(undone.changed)
        assertTrue(undone.history.isEmpty())
        assertEquals(PictureMode.SHAPE, undone.mode)
        assertEquals(0, undone.zone)
    }

    @Test
    fun `undoing a new zone or rule closes it`() {
        val drawn = editor.copy(mode = PictureMode.DRAW, drawing = small).finishDrawing(now = 9)
        assertEquals(2, drawn.zone)
        assertEquals("Zone 3", drawn.openZone!!.name)
        assertNull(drawn.undo().zone)
        val ruled = drawn.openingRule("car", now = 9)
        assertEquals("car", ruled.openRule!!.label)
        val undone = ruled.undo()
        assertNull(undone.rule)
        assertEquals(2, undone.zone)
    }

    @Test
    fun `drawing again replaces the shape and keeps the rest`() {
        val drawn = editor.copy(zone = 0, mode = PictureMode.DRAW, drawing = small).finishDrawing(now = 9)
        assertEquals(small, drawn.openZone!!.points)
        assertEquals(a.rules, drawn.openZone!!.rules)
        assertEquals(2, drawn.zones.size)
        val short = editor.copy(mode = PictureMode.DRAW, drawing = small.take(2))
        assertEquals(short, short.finishDrawing(now = 9))
    }

    @Test
    fun `motion and faces have one rule each, objects can have more`() {
        val open = editor.copy(zone = 0)
        assertEquals(1, open.openingRule(MOTION, 5).rule)
        assertFalse(open.openingRule(MOTION, 5).changed)
        assertEquals(3, open.openingRule(FACE, 5).openZone!!.rules.size)
        assertEquals(2, open.openingRule("person", 5).rule)
        assertEquals(listOf(MOTION), open.copy(rule = 0).withoutOpenRule().openZone!!.rules.map { it.label })
    }

    @Test
    fun `a zone keeps at least three corners`() {
        val open = editor.copy(zone = 0, corner = 1).withoutCorner()
        assertEquals(points(0.2 to 0.2, 0.6 to 0.6, 0.2 to 0.6), open.openZone!!.points)
        assertNull(open.corner)
        val three = open.copy(corner = 0)
        assertEquals(three, three.withoutCorner())
    }

    @Test
    fun `back goes one page at a time`() {
        val rule = editor.copy(zone = 0, rule = 1)
        val zone = rule.back()!!
        assertEquals(0 to null, zone.zone to zone.rule)
        assertEquals(PictureMode.VIEW, zone.copy(mode = PictureMode.DRAW, drawing = small).back()!!.mode)
        assertNull(zone.back()!!.back())
    }

    @Test
    fun `discarding or saving stays on the page when it still exists`() {
        val changed = editor.copy(zone = 1).withOpenZone { it.withName("Porch") }
        assertEquals(1, changed.discarded().zone)
        assertFalse(changed.discarded().changed)
        assertNull(editor.withNewZone(small, 9).discarded().zone)
        val stored = ZonedCamera("c", "Front", listOf(b.withName("Porch"), a))
        assertEquals(0, changed.saved(stored).zone)
        assertFalse(changed.saved(stored).changed)
        assertNull(changed.withoutOpenZone().zone)
        assertNull(editor.copy(zone = 0, rule = 1).saved(ZonedCamera("c", "Front", listOf(a.withRules(a.rules.take(1))))).rule)
    }

    @Test
    fun `a finger takes the nearest corner, then a side, then the zone`() {
        fun grab(x: Float, y: Float) = grabAt(square, Offset(x, y), size, reach = 40f)
        assertEquals(Grab.Corner(0), grab(190f, 110f))
        assertEquals(Grab.Side(0), grab(400f, 110f))
        assertEquals(Grab.Side(3), grab(210f, 200f))
        assertEquals(Grab.Whole, grab(300f, 170f))
        assertNull(grab(900f, 450f))
        // Nowhere to move to, so the page can scroll from there.
        assertNull(grabAt(Zone.FULL_PICTURE, Offset(300f, 170f), size, 40f))
    }

    @Test
    fun `what is moved stays on the picture`() {
        assertEquals(points(0.6 to 0.0, 1.0 to 0.0, 1.0 to 0.4, 0.6 to 0.4), moved(square, Grab.Whole, 3.0, -3.0))
        assertEquals(ZonePoint(1.0, 0.0), moved(square, Grab.Corner(1), 3.0, -3.0)[1])
        assertEquals(points(0.2 to 0.2, 0.4 to 0.1, 0.6 to 0.2, 0.6 to 0.6, 0.2 to 0.6), moved(square, Grab.Side(0), 0.0, -0.1))
        assertEquals(5, moved(square, Grab.Side(3), 0.0, 0.0).size)
    }

    @Test
    fun `a tap opens the smallest zone there`() {
        assertEquals(1, zoneAt(editor.zones, ZonePoint(0.38, 0.32)))
        assertEquals(0, zoneAt(editor.zones, ZonePoint(0.5, 0.5)))
        assertNull(zoneAt(editor.zones, ZonePoint(0.9, 0.9)))
    }

    @Test
    fun `corners near the side go on it`() {
        assertEquals(ZonePoint(0.0, 1.0), ZonePoint(0.015, 0.985).snapped())
        assertEquals(ZonePoint(0.03, 0.5), ZonePoint(0.03, 0.5).snapped())
    }

    @Test
    fun `percentages are exact`() {
        assertEquals("7", toPercent(0.07))
        assertEquals("0.5", toPercent(0.005))
        assertEquals(0.07, fromPercent("7"), 0.0)
        assertEquals(0.0005, fromPercent("0.05"), 0.0)
        assertEquals("Normal (2% of the zone)", triggerName(0.02))
        assertEquals("Custom (3% of the zone)", triggerName(0.03))
    }

    @Test
    fun `lists say what a zone and its rules do`() {
        assertEquals("Person, Motion", zoneNote(a))
        assertEquals("Off · Person, Motion", zoneNote(a.withEnabled(false)))
        assertEquals("Detects nothing yet", zoneNote(b))
        assertEquals("Its 2 detections and their alerts go with it. The zone is deleted when you save.", deleteNote(a))
        assertEquals("The zone is deleted when you save.", deleteNote(b))
        assertEquals("Confidence from 0.5 · Records", ruleNote(a.rules[0]))
        assertEquals("Off", ruleNote(a.rules[0].withFlag("enabled", false)))
        assertEquals(
            "Confidence from 0.5 · Doesn't record · Set times · 1 size limit",
            ruleNote(a.rules[0].withFlag("record_on_detect", false).withWindow("18:00", "06:00").withNumber("min_box_area", 0.01)),
        )
    }
}
