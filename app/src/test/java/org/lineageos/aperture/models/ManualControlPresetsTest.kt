/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualControlPresetsTest {
    @Test
    fun shutterCyclesThroughRestrictedEndpoints() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits()),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val shutter = ManualControlPresets.Parameter.SHUTTER
        var current: ManualControls? = null

        val expected = listOf(
            62_500L, 125_000L, 250_000L, 500_000L,
            1_000_000L, 2_000_000L, 4_000_000L,
            8_000_000L, 16_666_667L, 33_333_333L,
            66_666_667L, 125_000_000L, 250_000_000L,
            500_000_000L, 1_000_000_000L, 2_000_000_000L,
            4_000_000_000L, 8_000_000_000L,
            15_000_000_000L, 30_000_000_000L,
        )

        for (time in expected) {
            val next = requireNotNull(presets.next(shutter, current))
            assertTrue(limits.contains(next))
            assertEquals(time, requireNotNull(next.exposure).exposureTimeNs)
            current = next
        }

        assertNull(presets.next(shutter, current))
    }

    @Test
    fun exposureLimitsRestrictWideHardwareRange() {
        val limits = requireNotNull(exposureLimits())

        assertEquals(62_500L..30_000_000_000L, limits.exposureTimeNs)
        assertEquals(48_370_072_800L, limits.maxFrameDurationNs)
        assertTrue(limits.contains(ManualControls.Exposure(100, 62_500L)))
        assertTrue(limits.contains(ManualControls.Exposure(100, 30_000_000_000L)))
        assertFalse(limits.contains(ManualControls.Exposure(100, 62_499L)))
        assertFalse(limits.contains(ManualControls.Exposure(100, 30_000_000_001L)))
    }

    @Test
    fun exposureLimitsRespectNarrowerHardwareAndFrameDuration() {
        val narrower = requireNotNull(
            exposureLimits(
                range = 100_000L..12_000_000_000L,
                maxDuration = 48_370_072_800L,
            ),
        )
        assertEquals(100_000L..12_000_000_000L, narrower.exposureTimeNs)

        val frameLimited = requireNotNull(
            exposureLimits(
                range = 100_000L..12_000_000_000L,
                maxDuration = 5_000_000_000L,
            ),
        )
        assertEquals(100_000L..5_000_000_000L, frameLimited.exposureTimeNs)
    }

    @Test
    fun exposureLimitsRejectEmptyIntersection() {
        assertNull(
            exposureLimits(
                range = 1L..62_499L,
                maxDuration = 48_370_072_800L,
            ),
        )
        assertNull(
            exposureLimits(
                range = 30_000_000_001L..40_000_000_000L,
                maxDuration = 48_370_072_800L,
            ),
        )
        assertNull(
            exposureLimits(
                range = 62_500L..1_000_000_000L,
                maxDuration = 62_499L,
            ),
        )
        assertNull(
            exposureLimits(
                range = 0L..1_000_000_000L,
                maxDuration = 48_370_072_800L,
            ),
        )
    }

    @Test
    fun exposureLimitsAllowSingleEndpoint() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    range = 1L..62_500L,
                    maxDuration = 48_370_072_800L,
                ),
            ),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val shutter = ManualControlPresets.Parameter.SHUTTER

        val only = requireNotNull(presets.next(shutter, null))
        assertEquals(62_500L, requireNotNull(only.exposure).exposureTimeNs)
        assertNull(presets.next(shutter, only))
    }

    @Test
    fun reconcileDropsExposureOutsideProRange() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits()),
            whiteBalances = listOf(WhiteBalance.DAYLIGHT),
        )

        listOf(62_499L, 30_000_000_001L).forEach { invalid ->
            val reconciled = ManualControls.reconcile(
                previousCameraId = "0",
                newCameraId = "0",
                controls = ManualControls(
                    exposure = ManualControls.Exposure(100, invalid),
                    whiteBalance = WhiteBalance.DAYLIGHT,
                ),
                limits = limits,
            )
            assertNull(reconciled?.exposure)
            assertEquals(WhiteBalance.DAYLIGHT, reconciled?.whiteBalance)
        }
    }

    @Test
    fun isoFirstUsesRestrictedExposureRange() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits()),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)

        val first = requireNotNull(
            presets.next(ManualControlPresets.Parameter.ISO, null),
        )
        assertEquals(
            ManualControls.midpointOf(62_500L..30_000_000_000L),
            requireNotNull(first.exposure).exposureTimeNs,
        )
        assertTrue(limits.contains(first))
    }

    @Test
    fun frontSensorUsesItsOwnIsoRange() {
        val limits = requireNotNull(
            exposureLimits(
                sensitivityRange = 100..1600,
                range = 13_841L..28_431_606_786L,
                maxDuration = 28_431_704_400L,
            ),
        )

        assertEquals(100..1600, limits.sensitivity)
        assertTrue(limits.contains(ManualControls.Exposure(1600, 1_000_000_000L)))
        assertFalse(limits.contains(ManualControls.Exposure(3200, 1_000_000_000L)))
    }

    @Test
    fun frontSensorUpperEndpointIsNotRoundedToThirtySeconds() {
        val limits = requireNotNull(
            exposureLimits(
                sensitivityRange = 100..1600,
                range = 13_841L..28_431_606_786L,
                maxDuration = 28_431_704_400L,
            ),
        )

        assertEquals(62_500L..28_431_606_786L, limits.exposureTimeNs)
        assertFalse(limits.contains(ManualControls.Exposure(400, 30_000_000_000L)))
    }

    @Test
    fun missingAeOffRejectsExposure() {
        assertNull(exposureLimits(supportsAeOff = false))
    }

    @Test
    fun missingExposureRequestKeyRejectsExposure() {
        assertNull(exposureLimits(hasRequiredRequestKeys = false))
    }

    @Test
    fun missingManualSensorCapabilityRejectsExposure() {
        assertNull(exposureLimits(hasManualSensorCapability = false))
    }

    @Test
    fun fixedFocusDoesNotSuppressExposure() {
        val exposure = exposureLimits()
        val focus = ManualControls.FocusLimits.fromCamera(
            isBackFacing = true,
            hasManualSensorCapability = true,
            supportsAfOff = true,
            hasRequiredRequestKeys = true,
            isCalibrated = true,
            minimumFocusDistance = 0f,
        )

        assertTrue(exposure != null)
        assertNull(focus)
    }

    @Test
    fun cameraSwitchDropsInvalidExposure() {
        val frontLimits = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    sensitivityRange = 100..1600,
                    range = 13_841L..28_431_606_786L,
                    maxDuration = 28_431_704_400L,
                ),
            ),
            whiteBalances = listOf(WhiteBalance.DAYLIGHT),
        )
        val rearSelection = ManualControls(
            exposure = ManualControls.Exposure(3200, 30_000_000_000L),
            whiteBalance = WhiteBalance.DAYLIGHT,
        )

        val reconciled = ManualControls.reconcile(
            previousCameraId = "0",
            newCameraId = "1",
            controls = rearSelection,
            limits = frontLimits,
        )

        assertNull(reconciled)
    }

    private fun exposureLimits(
        sensitivityRange: IntRange = 100..3200,
        range: LongRange = 13_181L..48_369_980_540L,
        maxDuration: Long = 48_370_072_800L,
        hasManualSensorCapability: Boolean = true,
        supportsAeOff: Boolean = true,
        hasRequiredRequestKeys: Boolean = true,
    ): ManualControls.ExposureLimits? =
        ManualControls.ExposureLimits.fromCamera(
            hasManualSensorCapability = hasManualSensorCapability,
            supportsAeOff = supportsAeOff,
            hasRequiredRequestKeys = hasRequiredRequestKeys,
            sensitivityRange = sensitivityRange,
            exposureTimeRange = range,
            maxFrameDurationNs = maxDuration,
        )
}
