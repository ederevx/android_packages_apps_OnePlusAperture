/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeChromeTest {
    @Test
    fun photoShowsPaletteControls() {
        assertEquals(
            setOf(
                ModeChrome.PRO_BUTTON,
                ModeChrome.LENS_SELECTOR,
                ModeChrome.FLIP_CAMERA_BUTTON,
                ModeChrome.ASPECT_RATIO_BUTTON,
                ModeChrome.EFFECT_BUTTON,
                ModeChrome.PHOTO_ULTRA_HDR_BUTTON,
                ModeChrome.PHOTO_HDR_BUTTON,
                ModeChrome.TIMER_BUTTON,
                ModeChrome.GRID_BUTTON,
                ModeChrome.SETTINGS_BUTTON,
            ),
            ModeChrome.visibleIn(CameraMode.PHOTO),
        )
    }

    @Test
    fun videoShowsVideoControlsWithoutPhotoOptions() {
        assertEquals(
            setOf(
                ModeChrome.PRO_BUTTON,
                ModeChrome.LENS_SELECTOR,
                ModeChrome.FLIP_CAMERA_BUTTON,
                ModeChrome.VIDEO_QUALITY_BUTTON,
                ModeChrome.VIDEO_FRAME_RATE_BUTTON,
                ModeChrome.VIDEO_DYNAMIC_RANGE_BUTTON,
                ModeChrome.VIDEO_VENDOR_HDR_BUTTON,
                ModeChrome.VIDEO_STABILIZATION_BUTTON,
                ModeChrome.MIC_BUTTON,
                ModeChrome.TIMER_BUTTON,
                ModeChrome.GRID_BUTTON,
                ModeChrome.SETTINGS_BUTTON,
            ),
            ModeChrome.visibleIn(CameraMode.VIDEO),
        )
    }

    @Test
    fun slowMotionShowsVideoControlsWithoutLensSelectorAndFlip() {
        val chrome = ModeChrome.visibleIn(CameraMode.SLOW_MOTION)
        assertTrue(ModeChrome.VIDEO_QUALITY_BUTTON in chrome)
        assertTrue(ModeChrome.VIDEO_FRAME_RATE_BUTTON in chrome)
        assertTrue(ModeChrome.VIDEO_DYNAMIC_RANGE_BUTTON in chrome)
        assertFalse(ModeChrome.VIDEO_VENDOR_HDR_BUTTON in chrome)
        assertFalse(ModeChrome.VIDEO_STABILIZATION_BUTTON in chrome)
        assertTrue(ModeChrome.MIC_BUTTON in chrome)
        assertFalse(ModeChrome.LENS_SELECTOR in chrome)
        assertFalse(ModeChrome.FLIP_CAMERA_BUTTON in chrome)
    }

    @Test
    fun proShowsPhotoOptionsAndProToolbar() {
        assertEquals(
            setOf(
                ModeChrome.PRO_BUTTON,
                ModeChrome.LENS_SELECTOR,
                ModeChrome.FLIP_CAMERA_BUTTON,
                ModeChrome.PRO_TOOLBAR,
                ModeChrome.ASPECT_RATIO_BUTTON,
                ModeChrome.TIMER_BUTTON,
                ModeChrome.GRID_BUTTON,
                ModeChrome.SETTINGS_BUTTON,
            ),
            ModeChrome.visibleIn(CameraMode.PRO),
        )
    }

    @Test
    fun onlyProOwnsTheProToolbar() {
        assertTrue(ModeChrome.PRO_TOOLBAR in ModeChrome.visibleIn(CameraMode.PRO))
        for (mode in CameraMode.entries) {
            if (mode == CameraMode.PRO) {
                continue
            }
            assertFalse(ModeChrome.PRO_TOOLBAR in ModeChrome.visibleIn(mode))
        }
    }

    @Test
    fun qrSwapsCommonControlsForGoogleLens() {
        assertEquals(
            setOf(
                ModeChrome.GOOGLE_LENS_BUTTON,
                ModeChrome.LENS_SELECTOR,
                ModeChrome.FLIP_CAMERA_BUTTON,
            ),
            ModeChrome.visibleIn(CameraMode.QR),
        )
    }

    @Test
    fun onlyBottomBarPrimaryBarAndProToolbarSitOutsideTheOptionsPalette() {
        assertEquals(
            setOf(
                ModeChrome.PRO_BUTTON,
                ModeChrome.GOOGLE_LENS_BUTTON,
                ModeChrome.LENS_SELECTOR,
                ModeChrome.FLIP_CAMERA_BUTTON,
                ModeChrome.PRO_TOOLBAR,
            ),
            ModeChrome.entries.filter { !it.inOptionsPalette }.toSet(),
        )
    }
}
