package com.daygle.aicamera.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2f

/**
 * Digital zoom of one picture (1x to 5x), shared by the live view, the
 * recording player and the snapshot viewers so all of them behave alike.
 * Feed it gestures with [zoomGestures] and draw it with [zoomed].
 */
@Stable
class ZoomState {
    var scale by mutableFloatStateOf(MIN_ZOOM)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    /**
     * Apply a pinch or drag. Panning is clamped so the magnified picture stays
     * within [container]; zooming back out to 1x recenters it.
     */
    fun transform(pan: Offset, zoom: Float, container: IntSize) {
        val newScale = (scale * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
        offset = if (newScale > MIN_ZOOM) {
            val maxX = container.width * (newScale - 1f) / 2f
            val maxY = container.height * (newScale - 1f) / 2f
            Offset(
                (offset.x + pan.x).coerceIn(-maxX, maxX),
                (offset.y + pan.y).coerceIn(-maxY, maxY),
            )
        } else {
            Offset.Zero
        }
        scale = newScale
    }

    /** Switch between fit and 2x (a double tap). */
    fun toggle() {
        scale = if (scale > MIN_ZOOM) MIN_ZOOM else DOUBLE_TAP_ZOOM
        offset = Offset.Zero
    }
}

@Composable
fun rememberZoomState(): ZoomState = remember { ZoomState() }

/**
 * Pinch, pan and, with [doubleTap], double-tap gestures driving [state]. Goes
 * on the fixed container, not on the picture that [zoomed] scales.
 */
fun Modifier.zoomGestures(state: ZoomState, doubleTap: Boolean = true): Modifier {
    val transform = pointerInput(state) {
        detectTransformGestures { _, pan, zoom, _ -> state.transform(pan, zoom, size) }
    }
    if (!doubleTap) return transform
    return transform.pointerInput(state) {
        detectTapGestures(onDoubleTap = { state.toggle() })
    }
}

/** Draws the content at [state]'s zoom and position. */
fun Modifier.zoomed(state: ZoomState): Modifier = graphicsLayer {
    scaleX = state.scale
    scaleY = state.scale
    translationX = state.offset.x
    translationY = state.offset.y
}
