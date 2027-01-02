/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashRoutingTest {
    @Test
    fun existingModesKeepTheirFlashCapabilities() {
        assertEquals(
            setOf(FlashMode.OFF, FlashMode.AUTO, FlashMode.ON, FlashMode.SCREEN),
            CameraMode.PHOTO.supportedFlashModes,
        )
        assertEquals(setOf(FlashMode.OFF, FlashMode.TORCH), CameraMode.VIDEO.supportedFlashModes)
        assertEquals(setOf(FlashMode.OFF, FlashMode.TORCH), CameraMode.QR.supportedFlashModes)
        assertEquals(CameraMode.PHOTO.supportedFlashModes, CameraMode.PRO.supportedFlashModes)
        assertEquals(
            setOf(FlashMode.OFF, FlashMode.TORCH),
            CameraMode.SLOW_MOTION.supportedFlashModes,
        )
    }

    @Test
    fun highSpeedSessionOwnsTorchAndReturnsToOrdinaryController() {
        assertTrue(FlashRouting.isHighSpeedOwner(CameraMode.SLOW_MOTION, false, false))
        assertTrue(FlashRouting.isHighSpeedOwner(CameraMode.VIDEO, true, false))
        assertTrue(FlashRouting.isHighSpeedOwner(CameraMode.VIDEO, false, true))
        assertFalse(FlashRouting.isHighSpeedOwner(CameraMode.VIDEO, false, false))
        assertFalse(FlashRouting.isHighSpeedOwner(CameraMode.PRO, false, false))
    }

    @Test
    fun manualControlsSuppressProFlash() {
        val effective = FlashRouting.effectiveFlashMode(
            requestedMode = FlashMode.AUTO,
            supportedModes = CameraMode.PRO.supportedFlashModes,
            hasManualControls = true,
            forceTorch = false,
            mode = CameraMode.PRO,
            cameraSupportsTorch = true,
        )
        assertEquals(FlashMode.OFF, effective)
    }

    @Test
    fun slowMotionTorchRejectedRevertsToOffWithoutOverwritingNewerSelection() {
        assertTrue(
            FlashRouting.shouldSuppressTorchFailure(
                desiredTorch = true,
                applied = false,
                sessionStillActive = true,
                latestFlashIsTorch = true,
            )
        )
        assertFalse(
            FlashRouting.shouldSuppressTorchFailure(
                desiredTorch = true,
                applied = false,
                sessionStillActive = false,
                latestFlashIsTorch = true,
            )
        )
        assertFalse(
            FlashRouting.shouldSuppressTorchFailure(
                desiredTorch = true,
                applied = false,
                sessionStillActive = true,
                latestFlashIsTorch = false,
            )
        )
        assertFalse(
            FlashRouting.shouldSuppressTorchFailure(
                desiredTorch = false,
                applied = false,
                sessionStillActive = true,
                latestFlashIsTorch = false,
            )
        )
    }

    @Test
    fun proFlashCyclesOnlySupportedPhotoModes() {
        val supported = linkedSetOf(
            FlashMode.OFF,
            FlashMode.AUTO,
            FlashMode.ON,
        )
        assertEquals(
            FlashMode.AUTO,
            FlashRouting.nextSupportedMode(supported, FlashMode.OFF),
        )
        assertEquals(
            FlashMode.ON,
            FlashRouting.nextSupportedMode(supported, FlashMode.AUTO),
        )
        assertEquals(
            FlashMode.OFF,
            FlashRouting.nextSupportedMode(supported, FlashMode.ON),
        )
    }

    @Test
    fun flashCycleHandlesFrontOnlyAndDegenerateCapabilities() {
        val front = linkedSetOf(FlashMode.OFF, FlashMode.SCREEN)
        assertEquals(
            FlashMode.SCREEN,
            FlashRouting.nextSupportedMode(front, FlashMode.OFF),
        )
        assertEquals(
            FlashMode.OFF,
            FlashRouting.nextSupportedMode(front, FlashMode.SCREEN),
        )

        val onlyOff = linkedSetOf(FlashMode.OFF)
        assertEquals(
            FlashMode.OFF,
            FlashRouting.nextSupportedMode(onlyOff, FlashMode.OFF),
        )
        assertEquals(
            FlashMode.OFF,
            FlashRouting.nextSupportedMode(onlyOff, FlashMode.AUTO),
        )
        assertEquals(
            FlashMode.OFF,
            FlashRouting.nextSupportedMode(onlyOff, FlashMode.TORCH),
        )

        assertEquals(null, FlashRouting.nextSupportedMode(emptySet(), FlashMode.OFF))
    }

    @Test
    fun adjacentModesDoNotWrapAndSkipUnavailableModes() {
        val all = CameraMode.entries.toList()
        assertTrue(FlashRouting.adjacentModes(all, CameraMode.QR).none { it == CameraMode.PRO })
        assertEquals(listOf(CameraMode.PHOTO), FlashRouting.adjacentModes(all, CameraMode.PRO))
        assertEquals(listOf(CameraMode.PRO, CameraMode.VIDEO), FlashRouting.adjacentModes(all, CameraMode.PHOTO))
        assertEquals(listOf(CameraMode.SLOW_MOTION), FlashRouting.adjacentModes(all, CameraMode.QR))
        val withoutSlowMotion = all - CameraMode.SLOW_MOTION
        assertEquals(
            listOf(CameraMode.PHOTO, CameraMode.QR),
            FlashRouting.adjacentModes(withoutSlowMotion, CameraMode.VIDEO),
        )
    }
}
