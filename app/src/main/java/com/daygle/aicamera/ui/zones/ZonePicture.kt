package com.daygle.aicamera.ui.zones

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.daygle.aicamera.data.IgnoredSpot
import com.daygle.aicamera.data.Zone
import com.daygle.aicamera.data.ZoneLine
import com.daygle.aicamera.data.ZonePoint
import com.daygle.aicamera.ui.formatEventLabel
import kotlin.math.hypot

/** Zones are told apart by colour, on the picture and in the list. */
private val ZONE_COLORS = listOf(
    Color(0xFF00A3FF), Color(0xFFFFB300), Color(0xFF3FB950), Color(0xFFFF6B9D), Color(0xFFB69DF8), Color(0xFF2DD4BF),
)
private val OFF_COLOR = Color(0xFFB0B8C1)

internal fun zoneColor(index: Int, zone: Zone): Color = if (zone.enabled) ZONE_COLORS[index % ZONE_COLORS.size] else OFF_COLOR

private val PICTURE_SHAPE = RoundedCornerShape(4.dp)

/** How close to a corner a finger has to land, about half a fingertip. */
private val REACH = 24.dp

/** A corner placed this close to the side of the picture goes on it. */
private const val SNAP = 0.02

/**
 * The camera's picture with its zones. Depending on the editor's mode a touch
 * opens a zone, changes the shape of the open one, or places the corners of a
 * new shape. Anywhere else on it still scrolls the page.
 */
@Composable
internal fun ZonePicture(
    url: String?,
    editor: ZonesEditor,
    enabled: Boolean,
    onEdit: ((ZonesEditor) -> ZonesEditor) -> Unit,
    modifier: Modifier = Modifier,
) {
    var ratio by rememberSaveable { mutableFloatStateOf(16f / 9f) }
    var failed by remember(url) { mutableStateOf(url == null) }
    val current by rememberUpdatedState(editor)
    val edit by rememberUpdatedState(onEdit)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = Color.White)
    // All of it stays in view, with room to scroll beside it in landscape.
    val maxHeight = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * 0.6f).toDp() }
    Box(
        modifier
            .heightIn(max = maxHeight)
            .aspectRatio(ratio)
            // Not a clip, which would cut off the corners of a zone at the side of the picture.
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, PICTURE_SHAPE),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = "${editor.camera.name} with its zones",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize().clip(PICTURE_SHAPE),
                onSuccess = { result ->
                    val image = result.result.image
                    if (image.width > 0 && image.height > 0) ratio = image.width.toFloat() / image.height
                },
                onError = { failed = true },
            )
        }
        if (failed) {
            Text(
                "No picture from this camera right now",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
        }
        Canvas(
            Modifier.fillMaxSize().pointerInput(editor.mode, enabled) {
                if (!enabled) return@pointerInput
                when (editor.mode) {
                    PictureMode.VIEW -> detectTapGestures { at ->
                        val zone = zoneAt(current.zones, at.toPoint(size))
                        if (zone != null) edit { it.copy(zone = zone) }
                    }
                    PictureMode.DRAW -> detectTapGestures { at ->
                        val first = current.drawing.firstOrNull()?.toOffset(size)
                        val closes = current.drawing.size >= 3 && first != null && (at - first).getDistance() <= REACH.toPx()
                        val now = System.currentTimeMillis()
                        edit { if (closes) it.finishDrawing(now) else it.copy(drawing = it.drawing + at.toPoint(size).snapped()) }
                    }
                    PictureMode.SHAPE -> dragShape({ current.openZone?.points.orEmpty() }) { change -> edit(change) }
                }
            },
        ) {
            editor.zones.forEachIndexed { index, zone ->
                if (index != editor.zone) drawZone(zone, zoneColor(index, zone), faded = editor.zone != null)
            }
            editor.openZone?.let { zone ->
                val color = zoneColor(editor.zone!!, zone)
                // The shape being drawn takes the place of the old one.
                if (editor.mode != PictureMode.DRAW) {
                    drawZone(zone, color, faded = false)
                    zone.ignoredSpots.forEach { drawSpot(it, measurer, labelStyle) }
                    zone.line?.let { drawLine(it) }
                    if (editor.mode == PictureMode.SHAPE) drawHandles(zone.points, color, editor.corner)
                }
            }
            if (editor.mode == PictureMode.VIEW && editor.zone == null) {
                editor.zones.forEachIndexed { index, zone -> drawName(zone, zoneColor(index, zone), measurer, labelStyle) }
            }
            if (editor.mode == PictureMode.DRAW) drawDraft(editor.drawing)
        }
    }
}

private fun Offset.toPoint(size: IntSize) = ZonePoint((x / size.width).toDouble(), (y / size.height).toDouble()).normalized()

private fun ZonePoint.toOffset(size: IntSize) = Offset((x * size.width).toFloat(), (y * size.height).toFloat())

/** On the side of the picture when it is nearly there, which a finger can't place exactly. */
internal fun ZonePoint.snapped(): ZonePoint {
    fun snap(value: Double) = if (value < SNAP) 0.0 else if (value > 1 - SNAP) 1.0 else value
    return ZonePoint(snap(x), snap(y))
}

/** The zone at [point]; of several, the smallest, as the others can still be reached elsewhere. */
internal fun zoneAt(zones: List<Zone>, point: ZonePoint): Int? =
    zones.indices.filter { zones[it].contains(point) }.minByOrNull { area(zones[it].points) }

private fun area(points: List<ZonePoint>): Double =
    kotlin.math.abs(points.indices.sumOf { i -> points[i].let { a -> points[(i + 1) % points.size].let { b -> a.x * b.y - b.x * a.y } } }) / 2

/** What a finger took hold of. */
internal sealed interface Grab {
    data class Corner(val index: Int) : Grab

    /** The middle of the side after corner [index], where dragging adds a corner. */
    data class Side(val index: Int) : Grab
    data object Whole : Grab
}

/** What is at [at] on a picture of [size], within [reach] of a corner or the middle of a side. */
internal fun grabAt(points: List<ZonePoint>, at: Offset, size: IntSize, reach: Float): Grab? {
    fun nearest(spots: List<ZonePoint>) = spots.indices
        .map { it to (spots[it].toOffset(size) - at).getDistance() }
        .filter { it.second <= reach }.minByOrNull { it.second }
    val corner = nearest(points)
    val side = nearest(sides(points)).takeIf { points.size < MAX_CORNERS }
    if (corner != null && (side == null || corner.second <= side.second)) return Grab.Corner(corner.first)
    if (side != null) return Grab.Side(side.first)
    // One that is as wide and high as the picture has nowhere to go.
    val fixed = points.isEmpty() || (points.maxOf { it.x } - points.minOf { it.x } >= 1 && points.maxOf { it.y } - points.minOf { it.y } >= 1)
    val inside = zoneAt(listOf(Zone.new(points, emptyList(), 0)), at.toPoint(size)) != null
    return if (inside && !fixed) Grab.Whole else null
}

/** Enough for any outline, and few enough to still take hold of. */
private const val MAX_CORNERS = 40

private fun sides(points: List<ZonePoint>): List<ZonePoint> =
    points.indices.map { i -> points[(i + 1) % points.size].let { ZonePoint((points[i].x + it.x) / 2, (points[i].y + it.y) / 2) } }

/** [points] with what was grabbed moved by [dx], [dy], keeping all of it on the picture. */
internal fun moved(points: List<ZonePoint>, grab: Grab, dx: Double, dy: Double): List<ZonePoint> = when (grab) {
    is Grab.Corner -> points.mapIndexed { i, point -> if (i == grab.index) ZonePoint(point.x + dx, point.y + dy).normalized() else point }
    is Grab.Side -> {
        val middle = sides(points)[grab.index]
        points.toMutableList().apply { add(grab.index + 1, ZonePoint(middle.x + dx, middle.y + dy).normalized()) }
    }
    Grab.Whole -> {
        val x = dx.coerceIn(-points.minOf { it.x }, 1 - points.maxOf { it.x })
        val y = dy.coerceIn(-points.minOf { it.y }, 1 - points.maxOf { it.y })
        points.map { ZonePoint(it.x + x, it.y + y).normalized() }
    }
}

private suspend fun PointerInputScope.dragShape(points: () -> List<ZonePoint>, edit: ((ZonesEditor) -> ZonesEditor) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val start = points()
        val grab = grabAt(start, down.position, size, REACH.toPx())
        if (grab == null) {
            edit { it.copy(corner = null) }
            return@awaitEachGesture
        }
        // Held here from the start, so the page doesn't scroll away with the corner.
        down.consume()
        val corner = when (grab) {
            is Grab.Corner -> grab.index
            is Grab.Side -> grab.index + 1
            Grab.Whole -> null
        }
        edit { it.copy(corner = corner.takeIf { grab is Grab.Corner }) }
        var dragging = false
        drag(down.id) { change ->
            change.consume()
            val by = change.position - down.position
            if (!dragging && hypot(by.x, by.y) < viewConfiguration.touchSlop) return@drag
            val shape = moved(start, grab, (by.x / size.width).toDouble(), (by.y / size.height).toDouble())
            val continues = dragging
            dragging = true
            edit { editor -> editor.withOpenZone(continues) { it.withPoints(shape) }.copy(corner = corner) }
        }
    }
}

private fun DrawScope.at(point: ZonePoint) = Offset((point.x * size.width).toFloat(), (point.y * size.height).toFloat())

private fun DrawScope.outline(points: List<ZonePoint>, close: Boolean = true) = Path().apply {
    points.forEachIndexed { i, point -> at(point).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
    if (close) close()
}

private fun DrawScope.dashes() = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))

private fun DrawScope.drawZone(zone: Zone, color: Color, faded: Boolean) {
    val path = outline(zone.points)
    val alpha = if (faded) 0.45f else 1f
    drawPath(path, color.copy(alpha = if (faded) 0.05f else 0.18f))
    drawPath(
        path,
        color.copy(alpha = alpha),
        style = Stroke(2.dp.toPx(), join = StrokeJoin.Round, pathEffect = if (zone.enabled) null else dashes()),
    )
}

private fun DrawScope.drawName(zone: Zone, color: Color, measurer: TextMeasurer, style: TextStyle) {
    val left = at(ZonePoint(zone.points.minOfOrNull { it.x } ?: return, zone.points.minOf { it.y }))
    drawTag(zone.name, left, color, measurer, style)
}

/** [text] on a dark plate just inside [corner], or [above] it. */
private fun DrawScope.drawTag(text: String, corner: Offset, color: Color, measurer: TextMeasurer, style: TextStyle, above: Boolean = false) {
    val pad = 4.dp.toPx()
    val layout = measurer.measure(
        text, style, overflow = TextOverflow.Ellipsis, maxLines = 1,
        constraints = Constraints(maxWidth = (size.width * 0.5f).toInt().coerceAtLeast(1)),
    )
    val plate = Size(layout.size.width + 2 * pad, layout.size.height + pad)
    val origin = Offset(
        (if (above) corner.x else corner.x + pad).coerceIn(0f, (size.width - plate.width).coerceAtLeast(0f)),
        (if (above) corner.y - plate.height - pad else corner.y + pad).coerceIn(0f, (size.height - plate.height).coerceAtLeast(0f)),
    )
    drawRoundRect(Color.Black.copy(alpha = 0.65f), origin, plate, CornerRadius(4.dp.toPx()))
    drawRect(color, origin.copy(y = origin.y + plate.height - 2.dp.toPx()), Size(plate.width, 2.dp.toPx()))
    drawText(layout, topLeft = origin + Offset(pad, pad / 2))
}

private fun DrawScope.drawSpot(spot: IgnoredSpot, measurer: TextMeasurer, style: TextStyle) {
    val color = Color(0xFFF85149)
    val origin = at(ZonePoint(spot.x, spot.y))
    drawRect(color, origin, at(ZonePoint(spot.width, spot.height)).let { Size(it.x, it.y) }, style = Stroke(1.5.dp.toPx(), pathEffect = dashes()))
    // Above it, as a spot is often no bigger than its name.
    drawTag("No ${formatEventLabel(spot.label)}", origin, color, measurer, style, above = true)
}

private fun DrawScope.drawLine(line: ZoneLine) {
    drawLine(Color.Black.copy(alpha = 0.5f), at(line.from), at(line.to), 5.dp.toPx())
    drawLine(Color.White, at(line.from), at(line.to), 2.dp.toPx(), pathEffect = dashes())
}

private fun DrawScope.drawHandles(points: List<ZonePoint>, color: Color, selected: Int?) {
    if (points.size < MAX_CORNERS) {
        sides(points).forEach { middle ->
            val center = at(middle)
            val arm = 3.5.dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.6f), 8.dp.toPx(), center)
            drawLine(Color.White, center - Offset(arm, 0f), center + Offset(arm, 0f), 1.5.dp.toPx())
            drawLine(Color.White, center - Offset(0f, arm), center + Offset(0f, arm), 1.5.dp.toPx())
        }
    }
    points.forEachIndexed { index, point -> drawCorner(at(point), if (index == selected) Color.White else color, if (index == selected) color else Color.White) }
}

private fun DrawScope.drawCorner(center: Offset, fill: Color, ring: Color) {
    drawCircle(Color.Black.copy(alpha = 0.5f), 10.dp.toPx(), center)
    drawCircle(ring, 9.dp.toPx(), center)
    drawCircle(fill, 6.5.dp.toPx(), center)
}

private fun DrawScope.drawDraft(points: List<ZonePoint>) {
    val color = ZONE_COLORS.first()
    if (points.size >= 3) drawPath(outline(points), color.copy(alpha = 0.18f))
    if (points.size >= 2) drawPath(outline(points, close = false), color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
    points.forEachIndexed { index, point ->
        // The first one closes the shape once there are enough.
        val closes = index == 0 && points.size >= 3
        if (closes) drawCircle(Color.White.copy(alpha = 0.35f), 16.dp.toPx(), at(point))
        drawCorner(at(point), color, Color.White)
    }
}
