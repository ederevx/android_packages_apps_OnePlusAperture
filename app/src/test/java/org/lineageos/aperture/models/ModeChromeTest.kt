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
    fun photoToVideoOnlyTogglesPaletteControls() {
        assertEquals(
            setOf(
                ModeChrome.ASPECT_RATIO_BUTTON,
                ModeChrome.EFFECT_BUTTON,
                ModeChrome.VIDEO_QUALITY_BUTTON,
                ModeChrome.VIDEO_FRAME_RATE_BUTTON,
                ModeChrome.VIDEO_DYNAMIC_RANGE_BUTTON,
                ModeChrome.MIC_BUTTON,
            ),
            ModeChrome.changed(CameraMode.PHOTO, CameraMode.VIDEO),
        )
    }

    @Test
    fun videoToSlowMotionOnlyHidesLensSelectorAndFlip() {
        assertEquals(
            setOf(ModeChrome.LENS_SELECTOR, ModeChrome.FLIP_CAMERA_BUTTON),
            ModeChrome.changed(CameraMode.VIDEO, CameraMode.SLOW_MOTION),
        )
    }

    @Test
    fun proDiffersFromPhotoByTheEffectButtonAndProToolbar() {
        assertEquals(
            setOf(ModeChrome.EFFECT_BUTTON, ModeChrome.PRO_TOOLBAR),
            ModeChrome.changed(CameraMode.PRO, CameraMode.PHOTO),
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
    fun everySwitchToOrFromProFades() {
        for (mode in CameraMode.entries) {
            if (mode == CameraMode.PRO) {
                continue
            }
            assertTrue(ModeChrome.PRO_TOOLBAR in ModeChrome.changed(CameraMode.PRO, mode))
            assertTrue(ModeChrome.PRO_TOOLBAR in ModeChrome.changed(mode, CameraMode.PRO))
            assertTrue(ModeChrome.hasVisibleChange(CameraMode.PRO, mode))
            assertTrue(ModeChrome.hasVisibleChange(mode, CameraMode.PRO))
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
        assertFalse(ModeChrome.PRO_BUTTON in ModeChrome.visibleIn(CameraMode.QR))
        assertFalse(ModeChrome.TIMER_BUTTON in ModeChrome.visibleIn(CameraMode.QR))
    }

    @Test
    fun changeIsSymmetricAndEmptyForTheSameMode() {
        for (from in CameraMode.entries) {
            assertTrue(ModeChrome.changed(from, from).isEmpty())
            for (to in CameraMode.entries) {
                assertEquals(ModeChrome.changed(from, to), ModeChrome.changed(to, from))
                if (from != to) {
                    assertTrue(ModeChrome.changed(from, to).isNotEmpty())
                }
            }
        }
    }

    @Test
    fun everyChromeChangesInSomeSwitch() {
        val seen = CameraMode.entries.flatMap { from ->
            CameraMode.entries.flatMap { to -> ModeChrome.changed(from, to) }
        }.toSet()
        assertEquals(ModeChrome.entries.toSet(), seen)
    }

    @Test
    fun switchesThatOnlyReshuffleTheOptionsPaletteAreAppliedWithoutAFade() {
        assertFalse(ModeChrome.hasVisibleChange(CameraMode.PHOTO, CameraMode.VIDEO))
        assertFalse(ModeChrome.hasVisibleChange(CameraMode.VIDEO, CameraMode.PHOTO))
    }

    @Test
    fun appearingBottomBarControlsMakeTheSwitchVisible() {
        assertEquals(
            setOf(ModeChrome.LENS_SELECTOR, ModeChrome.FLIP_CAMERA_BUTTON),
            ModeChrome.changed(CameraMode.SLOW_MOTION, CameraMode.VIDEO),
        )
        assertTrue(ModeChrome.hasVisibleChange(CameraMode.SLOW_MOTION, CameraMode.VIDEO))
        assertTrue(ModeChrome.hasVisibleChange(CameraMode.VIDEO, CameraMode.SLOW_MOTION))
        assertTrue(ModeChrome.hasVisibleChange(CameraMode.QR, CameraMode.VIDEO))
        assertTrue(ModeChrome.hasVisibleChange(CameraMode.VIDEO, CameraMode.QR))
        assertTrue(ModeChrome.hasVisibleChange(CameraMode.PHOTO, CameraMode.QR))
        assertTrue(ModeChrome.hasVisibleChange(CameraMode.PHOTO, CameraMode.SLOW_MOTION))
    }

    @Test
    fun everySwitchToOrFromQrIsVisible() {
        for (mode in CameraMode.entries) {
            if (mode == CameraMode.QR) {
                continue
            }
            assertTrue(ModeChrome.hasVisibleChange(mode, CameraMode.QR))
            assertTrue(ModeChrome.hasVisibleChange(CameraMode.QR, mode))
        }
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
