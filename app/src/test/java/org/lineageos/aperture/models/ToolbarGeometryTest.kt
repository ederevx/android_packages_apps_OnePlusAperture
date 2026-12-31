/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolbarGeometryTest {
    @Test
    fun animationTracksIntermediateAnglesWithoutOverReserving() {
        assertEquals(
            ToolbarGeometry.Extent(96, 60),
            ToolbarGeometry.rotatedExtentAt(96, 60, 0f),
        )
        assertEquals(
            ToolbarGeometry.Extent(60, 96),
            ToolbarGeometry.rotatedExtentAt(96, 60, 90f),
        )
        assertEquals(
            ToolbarGeometry.Extent(96, 60),
            ToolbarGeometry.rotatedExtentAt(96, 60, 180f),
        )
        assertEquals(
            ToolbarGeometry.Extent(60, 96),
            ToolbarGeometry.rotatedExtentAt(96, 60, 270f),
        )
        val mid = ToolbarGeometry.rotatedExtentAt(96, 60, 45f)
        assertEquals(111, mid.width)
        assertEquals(111, mid.height)
        val peak = ToolbarGeometry.rotatedExtentAt(96, 60, 32f)
        assertEquals(114, peak.width)
        assertTrue(peak.height < peak.width)
    }
}
