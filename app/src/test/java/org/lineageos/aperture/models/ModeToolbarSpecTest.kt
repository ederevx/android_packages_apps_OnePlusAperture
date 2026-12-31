/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeToolbarSpecTest {
    @Test
    fun everyCameraModeHasAPreparedSpec() {
        val snapshot = PreparedModeCatalog.snapshot(CameraMode.entries)
        assertEquals(CameraMode.entries.size, snapshot.size)
        for (mode in CameraMode.entries) {
            assertEquals(mode, snapshot.getValue(mode).mode)
        }
        assertEquals(2, PreparedModeCatalog.snapshot(
            listOf(CameraMode.PRO, CameraMode.PHOTO, CameraMode.PRO)
        ).size)
    }

    @Test
    fun videoAndSlowMotionShareVideoControlVisibility() {
        val video = toolbarSpec(CameraMode.VIDEO)
        val slowMotion = toolbarSpec(CameraMode.SLOW_MOTION)

        assertEquals(video.showVideoControls, slowMotion.showVideoControls)
        assertEquals(video.showTimer, slowMotion.showTimer)
        assertEquals(video.showGrid, slowMotion.showGrid)
        assertEquals(video.showSettings, slowMotion.showSettings)
        assertTrue(slowMotion.showVideoControls)
        assertTrue(slowMotion.showTimer)
        assertTrue(slowMotion.showGrid)
        assertTrue(slowMotion.showSettings)
        assertFalse(slowMotion.showAspectRatio)
        assertFalse(slowMotion.showEffect)
        assertFalse(slowMotion.showLensSelector)
        assertFalse(slowMotion.showFlipCamera)
    }

    @Test
    fun proDefaultsToExpandedAndExposesProOptions() {
        val pro = toolbarSpec(CameraMode.PRO)
        assertTrue(pro.showProOptions)
        assertTrue(pro.showPhotoOptions)
        assertTrue(pro.showAspectRatio)
        assertTrue(pro.showTimer)
        assertTrue(pro.defaultProExpanded)
        assertFalse(toolbarSpec(CameraMode.PHOTO).showProOptions)
        assertFalse(toolbarSpec(CameraMode.VIDEO).defaultProExpanded)
    }

    @Test
    fun qrExposesNoOptionToolbar() {
        val qr = toolbarSpec(CameraMode.QR)
        assertFalse(qr.showPhotoOptions)
        assertFalse(qr.showProOptions)
        assertFalse(qr.showVideoControls)
        assertFalse(qr.showTimer)
        assertFalse(qr.showGrid)
        assertFalse(qr.showSettings)
        assertFalse(qr.showAspectRatio)
        assertFalse(qr.showEffect)
    }
}
