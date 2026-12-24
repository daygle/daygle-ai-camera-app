package com.daygle.aicamera.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomStateTest {

    private val container = IntSize(100, 50)

    @Test
    fun zoomIsLimitedAndPanningStaysWithinTheContainer() {
        val state = ZoomState()
        state.transform(pan = Offset(1_000f, -1_000f), zoom = 2f, container = container)
        assertEquals(2f, state.scale)
        assertEquals(Offset(50f, -25f), state.offset)

        state.transform(pan = Offset.Zero, zoom = 100f, container = container)
        assertEquals(5f, state.scale)
    }

    @Test
    fun zoomingBackOutRecenters() {
        val state = ZoomState()
        state.transform(pan = Offset(10f, 10f), zoom = 3f, container = container)
        state.transform(pan = Offset(10f, 10f), zoom = 0.1f, container = container)
        assertEquals(1f, state.scale)
        assertEquals(Offset.Zero, state.offset)
    }

    @Test
    fun toggleSwitchesBetweenFitAndTwice() {
        val state = ZoomState()
        state.toggle()
        assertEquals(2f, state.scale)
        state.toggle()
        assertEquals(1f, state.scale)
    }
}
