/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Test

class ProDropdownGeometryTest {
    @Test
    fun collapsedTriggerStartsAtDisplayTop() {
        val layout = ProDropdownGeometry.layout(
            progress = 0f,
            safeTop = 28,
            rowHeight = 80,
        )

        assertEquals(0f, layout.triggerTranslationY)
        assertEquals(28f, layout.iconTop)
        assertEquals(-80f, layout.rowTranslationY)
        assertEquals(0f, layout.chevronRotation)
    }

    @Test
    fun expandedTriggerFollowsMeasuredRow() {
        val layout = ProDropdownGeometry.layout(
            progress = 1f,
            safeTop = 28,
            rowHeight = 80,
        )

        assertEquals(80f, layout.triggerTranslationY)
        assertEquals(108f, layout.iconTop)
        assertEquals(0f, layout.rowTranslationY)
        assertEquals(108, layout.backgroundBottom)
        assertEquals(180f, layout.chevronRotation)
    }

    @Test
    fun iconTracksPanelThroughoutAnimation() {
        val safeTop = 28
        val rowHeight = 80
        for (progress in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val layout = ProDropdownGeometry.layout(progress, safeTop, rowHeight)
            val panelBottom = safeTop + layout.rowTranslationY + rowHeight
            assertEquals(panelBottom, layout.iconTop)
        }
    }

    @Test
    fun backgroundStartsAtDisplayTop() {
        val layout = ProDropdownGeometry.layout(0.25f, 28, 80)
        assertEquals(0, layout.backgroundTop)
        assertEquals(48, layout.backgroundBottom)
    }

    @Test
    fun islandIntersectingSettingsRaisesClearance() {
        val clearance = ProDropdownGeometry.clearance(
            safeInsetTop = 20,
            gap = 10,
            finderWidth = 1000,
            safeInsetLeft = 0,
            safeInsetRight = 0,
            triggerSize = 48,
            rowHeight = 80,
            island = ProDropdownGeometry.Bounds(20, 0, 100, 50),
        )
        assertEquals(60, clearance)
    }

    @Test
    fun islandOutsideOccupiedAreaKeepsBaseline() {
        val clearance = ProDropdownGeometry.clearance(
            safeInsetTop = 20,
            gap = 10,
            finderWidth = 1000,
            safeInsetLeft = 0,
            safeInsetRight = 0,
            triggerSize = 48,
            rowHeight = 80,
            island = ProDropdownGeometry.Bounds(0, 500, 100, 600),
        )
        assertEquals(30, clearance)
    }

    @Test
    fun insetsNeverDecreaseAfterCollision() {
        val baseline = 30
        val clearance = ProDropdownGeometry.clearance(
            safeInsetTop = 20,
            gap = 10,
            finderWidth = 1000,
            safeInsetLeft = 0,
            safeInsetRight = 0,
            triggerSize = 48,
            rowHeight = 80,
            island = ProDropdownGeometry.Bounds(0, 0, 100, 10),
        )
        assertEquals(baseline, clearance)
    }

    @Test
    fun changedRowHeightPreservesProgress() {
        val halfHeight = ProDropdownGeometry.layout(0.5f, 28, 80)
        val newHeight = ProDropdownGeometry.layout(0.5f, 28, 120)

        assertEquals(40f, halfHeight.triggerTranslationY)
        assertEquals(60f, newHeight.triggerTranslationY)
        assertEquals(88f, newHeight.iconTop)
    }

    @Test
    fun asymmetricInsetsCenterTrigger() {
        val clearance = ProDropdownGeometry.clearance(
            safeInsetTop = 20,
            gap = 10,
            finderWidth = 1000,
            safeInsetLeft = 100,
            safeInsetRight = 200,
            triggerSize = 48,
            rowHeight = 80,
            island = ProDropdownGeometry.Bounds(440, 120, 460, 140),
        )
        assertEquals(150, clearance)
    }

    @Test
    fun increasedRowHeightMovesTriggerAndBackground() {
        val closed = ProDropdownGeometry.layout(0f, 28, 120)
        val half = ProDropdownGeometry.layout(0.5f, 28, 120)
        val open = ProDropdownGeometry.layout(1f, 28, 120)

        assertEquals(0f, closed.triggerTranslationY)
        assertEquals(-120f, closed.rowTranslationY)
        assertEquals(60f, half.triggerTranslationY)
        assertEquals(88f, half.iconTop)
        assertEquals(88, half.backgroundBottom)
        assertEquals(120f, open.triggerTranslationY)
        assertEquals(148f, open.iconTop)
        assertEquals(148, open.backgroundBottom)
    }

    @Test
    fun tallerRowIntersectsIslandAndRaisesClearance() {
        val clearance = ProDropdownGeometry.clearance(
            safeInsetTop = 20,
            gap = 10,
            finderWidth = 1000,
            safeInsetLeft = 0,
            safeInsetRight = 0,
            triggerSize = 48,
            rowHeight = 140,
            island = ProDropdownGeometry.Bounds(0, 100, 100, 120),
        )
        assertEquals(130, clearance)
    }

    @Test
    fun expandedGapSeparatesChevronBackdropFromToolbar() {
        val half = ProDropdownGeometry.layout(0.5f, 28, 80, gap = 8)
        val open = ProDropdownGeometry.layout(1f, 28, 80, gap = 8)

        assertEquals(44f, half.triggerTranslationY)
        assertEquals(72f, half.iconTop)
        assertEquals(68, half.backgroundBottom)
        assertEquals(88f, open.triggerTranslationY)
        assertEquals(116f, open.iconTop)
        assertEquals(108, open.backgroundBottom)
    }

    @Test
    fun zeroHeightInitialMeasurementIsRecomputedOnLayout() {
        val zero = ProDropdownGeometry.layout(1f, 28, 0)
        val measured = ProDropdownGeometry.layout(1f, 28, 96)

        assertEquals(0f, zero.triggerTranslationY)
        assertEquals(28, zero.backgroundBottom)
        assertEquals(96f, measured.triggerTranslationY)
        assertEquals(124, measured.backgroundBottom)
    }
}
