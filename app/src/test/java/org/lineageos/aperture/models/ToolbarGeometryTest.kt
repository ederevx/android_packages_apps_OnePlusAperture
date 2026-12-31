/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolbarGeometryTest {
    @Test
    fun evenQuarterTurnsPreserveDimensions() {
        assertEquals(ToolbarGeometry.Extent(96, 60), ToolbarGeometry.rotatedExtent(96, 60, 0))
        assertEquals(ToolbarGeometry.Extent(96, 60), ToolbarGeometry.rotatedExtent(96, 60, 2))
        assertEquals(ToolbarGeometry.Extent(96, 60), ToolbarGeometry.rotatedExtent(96, 60, 4))
    }

    @Test
    fun oddQuarterTurnsExchangeDimensions() {
        assertEquals(ToolbarGeometry.Extent(60, 96), ToolbarGeometry.rotatedExtent(96, 60, 1))
        assertEquals(ToolbarGeometry.Extent(60, 96), ToolbarGeometry.rotatedExtent(96, 60, 3))
    }

    @Test
    fun negativeQuarterTurnsNormalize() {
        assertEquals(ToolbarGeometry.Extent(60, 96), ToolbarGeometry.rotatedExtent(96, 60, -1))
        assertEquals(ToolbarGeometry.Extent(96, 60), ToolbarGeometry.rotatedExtent(96, 60, -2))
    }

    @Test
    fun quarterTurnReservesWideButtonHeight() {
        val extent = ToolbarGeometry.rotatedExtent(96, 60, 1)
        assertEquals(96, extent.height)
        assertEquals(60, extent.width)
    }

    @Test
    fun tallLabelReceivesHorizontalSeparation() {
        val extent = ToolbarGeometry.rotatedExtent(96, 120, 1)
        assertEquals(120, extent.width)
        assertEquals(96, extent.height)
    }

    @Test
    fun animationEnvelopeCoversIntermediateAngles() {
        val envelope = ToolbarGeometry.projectedEnvelope(96, 60)
        assertEquals(113, envelope.width)
        assertEquals(113, envelope.height)
        assertEquals(0, ToolbarGeometry.quarterTurnsFromRotation(0f))
        assertEquals(1, ToolbarGeometry.quarterTurnsFromRotation(90f))
        assertEquals(3, ToolbarGeometry.quarterTurnsFromRotation(270f))
        assertEquals(1, ToolbarGeometry.quarterTurnsFromRotation(450f))
    }

    @Test
    fun returningToPortraitRestoresBaseline() {
        var extent = ToolbarGeometry.rotatedExtent(96, 60, 1)
        assertEquals(96, extent.height)
        extent = ToolbarGeometry.rotatedExtent(96, 60, 0)
        assertEquals(60, extent.height)
    }
}
