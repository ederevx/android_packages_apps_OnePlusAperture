/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    @Test
    fun independentIsoCycleStartsAndEndsOnAutoWithoutTouchingShutter() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val iso = ManualControlPresets.Parameter.ISO
        var current: ManualControls? = null

        val expected = listOf(100, 200, 400, 800)
        for (sensitivity in expected) {
            val next = requireNotNull(presets.next(iso, current))
            assertTrue(limits.contains(next))
            assertEquals(
                ManualControls.Exposure(sensitivity = sensitivity),
                next.exposure,
            )
            current = next
        }

        assertNull(presets.next(iso, current))
    }

    @Test
    fun independentIsoCycleKeepsManualShutter() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val iso = ManualControlPresets.Parameter.ISO
        var current: ManualControls? = ManualControls(
            exposure = ManualControls.Exposure(exposureTimeNs = 1_000_000L),
            whiteBalance = null,
        )

        for (sensitivity in listOf(100, 200, 400, 800, 1600, 3200)) {
            val next = requireNotNull(presets.next(iso, current))
            assertTrue(limits.contains(next))
            assertEquals(
                ManualControls.Exposure(
                    sensitivity = sensitivity,
                    exposureTimeNs = 1_000_000L,
                ),
                next.exposure,
            )
            current = next
        }

        val auto = requireNotNull(presets.next(iso, current))
        assertEquals(
            ManualControls.Exposure(exposureTimeNs = 1_000_000L),
            auto.exposure,
        )
    }

    @Test
    fun independentShutterCycleKeepsManualIso() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val shutter = ManualControlPresets.Parameter.SHUTTER
        var current: ManualControls? = ManualControls(
            exposure = ManualControls.Exposure(sensitivity = 400),
            whiteBalance = null,
        )

        val first = requireNotNull(presets.next(shutter, current))
        assertEquals(
            ManualControls.Exposure(sensitivity = 400, exposureTimeNs = 62_500L),
            first.exposure,
        )
        current = first

        while (requireNotNull(current).exposure?.exposureTimeNs != null) {
            current = requireNotNull(presets.next(shutter, current))
        }
        assertEquals(
            ManualControls.Exposure(sensitivity = 400),
            requireNotNull(current).exposure,
        )
    }

    @Test
    fun isoStopsAreRestrictedToVendorRangeWhileShutterIsAuto() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    sensitivityRange = 100..3200,
                    vendorIsoRange = 100..800,
                )
            ),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val iso = ManualControlPresets.Parameter.ISO
        var current: ManualControls? = null
        val seen = mutableListOf<Int>()

        while (true) {
            val next = presets.next(iso, current) ?: break
            seen += requireNotNull(next.exposure?.sensitivity)
            current = next
        }

        assertEquals(listOf(100, 200, 400, 800), seen)
    }

    @Test
    fun isoStopsUseStandardRangeWhileShutterIsManual() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val current = ManualControls(
            exposure = ManualControls.Exposure(
                sensitivity = 800,
                exposureTimeNs = 1_000_000L,
            ),
            whiteBalance = null,
        )

        val next = requireNotNull(
            presets.next(ManualControlPresets.Parameter.ISO, current),
        )
        assertEquals(
            ManualControls.Exposure(
                sensitivity = 1600,
                exposureTimeNs = 1_000_000L,
            ),
            next.exposure,
        )
    }

    @Test
    fun shutterToAutoClampsIsoToVendorRange() {
        val rear = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    sensitivityRange = 100..3200,
                    vendorIsoRange = 100..800,
                )
            ),
            whiteBalances = emptyList(),
        )
        val rearPresets = ManualControlPresets(rear)

        for (sensitivity in listOf(1600, 3200)) {
            val current = ManualControls(
                exposure = ManualControls.Exposure(
                    sensitivity = sensitivity,
                    exposureTimeNs = 30_000_000_000L,
                ),
                whiteBalance = null,
            )
            val next = requireNotNull(
                rearPresets.next(ManualControlPresets.Parameter.SHUTTER, current),
            )
            assertEquals(
                ManualControls.Exposure(sensitivity = 800),
                next.exposure,
            )
        }

        val front = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    sensitivityRange = 100..1600,
                    range = 13_841L..28_431_606_786L,
                    maxDuration = 28_431_704_400L,
                    vendorIsoRange = 100..1600,
                )
            ),
            whiteBalances = emptyList(),
        )
        val frontPresets = ManualControlPresets(front)
        val current = ManualControls(
            exposure = ManualControls.Exposure(
                sensitivity = 1600,
                exposureTimeNs = 28_431_606_786L,
            ),
            whiteBalance = null,
        )
        val next = requireNotNull(
            frontPresets.next(ManualControlPresets.Parameter.SHUTTER, current),
        )
        assertEquals(ManualControls.Exposure(sensitivity = 1600), next.exposure)
    }

    @Test
    fun halfManualExposureRequiresVendorPriority() {
        val coupled = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits()),
            whiteBalances = emptyList(),
        )
        assertFalse(requireNotNull(coupled.exposure).contains(
            ManualControls.Exposure(sensitivity = 400)
        ))
        assertFalse(requireNotNull(coupled.exposure).contains(
            ManualControls.Exposure(exposureTimeNs = 1_000_000L)
        ))

        val independent = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val limits = requireNotNull(independent.exposure)
        assertTrue(limits.contains(ManualControls.Exposure(sensitivity = 400)))
        assertTrue(limits.contains(ManualControls.Exposure(exposureTimeNs = 1_000_000L)))
        assertFalse(limits.contains(ManualControls.Exposure(sensitivity = 1600)))
        assertThrows(IllegalArgumentException::class.java) {
            ManualControls.Exposure()
        }
    }

    @Test
    fun bothManualStopsUnchangedByVendorPriority() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    sensitivityRange = 100..3200,
                    vendorIsoRange = 100..800,
                )
            ),
            whiteBalances = emptyList(),
        )
        val exposure = requireNotNull(limits.exposure)

        assertTrue(exposure.contains(ManualControls.Exposure(3200, 30_000_000_000L)))
        assertTrue(exposure.contains(ManualControls.Exposure(100, 62_500L)))
    }

    @Test
    fun autoIsoShutterStopsEndAtThePreviewBudget() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val shutter = ManualControlPresets.Parameter.SHUTTER
        var current: ManualControls? = null
        val seen = mutableListOf<Long>()

        while (true) {
            val next = presets.next(shutter, current) ?: break
            assertTrue(limits.contains(next))
            seen += requireNotNull(next.exposure?.exposureTimeNs)
            current = next
        }

        assertEquals(
            listOf(
                62_500L, 125_000L, 250_000L, 500_000L,
                1_000_000L, 2_000_000L, 4_000_000L,
                8_000_000L, 16_666_667L, 33_333_333L,
            ),
            seen,
        )
    }

    @Test
    fun manualIsoShutterStopsStillReachThirtySeconds() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val shutter = ManualControlPresets.Parameter.SHUTTER
        var current: ManualControls? = ManualControls(
            exposure = ManualControls.Exposure(sensitivity = 400),
            whiteBalance = null,
        )
        val seen = mutableListOf<Long>()

        while (true) {
            val next = requireNotNull(presets.next(shutter, current))
            assertTrue(limits.contains(next))
            val time = next.exposure?.exposureTimeNs
            if (time == null) {
                assertEquals(
                    ManualControls.Exposure(sensitivity = 400),
                    next.exposure,
                )
                break
            }
            seen += time
            current = next
        }

        assertEquals(30_000_000_000L, seen.last())
    }

    @Test
    fun isoBackToAutoClampsLongShutterToThePreviewBudget() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val iso = ManualControlPresets.Parameter.ISO
        var current: ManualControls? = ManualControls(
            exposure = ManualControls.Exposure(
                sensitivity = 400,
                exposureTimeNs = 30_000_000_000L,
            ),
            whiteBalance = null,
        )

        while (current?.exposure?.sensitivity != null) {
            current = presets.next(iso, current)
        }

        val exposure = requireNotNull(current?.exposure)
        assertEquals(33_333_333L, exposure.exposureTimeNs)
        assertTrue(requireNotNull(limits.exposure).contains(exposure))
    }

    @Test
    fun autoIsoShutterStopsUseTheBudgetItselfWhenItIsNotAStandardStop() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    framePeriodNs = 41_666_666L,
                    vendorIsoRange = 100..800,
                )
            ),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val shutter = ManualControlPresets.Parameter.SHUTTER
        var current: ManualControls? = null
        var last: ManualControls? = null

        while (true) {
            val next = presets.next(shutter, current) ?: break
            last = next
            current = next
        }

        assertEquals(41_666_666L, requireNotNull(last?.exposure).exposureTimeNs)
    }

    @Test
    fun halfManualShutterAboveThePreviewBudgetIsRejected() {
        val exposure = requireNotNull(
            exposureLimits(vendorIsoRange = 100..800)
        )

        assertTrue(exposure.contains(ManualControls.Exposure(exposureTimeNs = 33_333_333L)))
        assertFalse(exposure.contains(ManualControls.Exposure(exposureTimeNs = 62_500_000L)))
        assertTrue(exposure.contains(ManualControls.Exposure(400, 30_000_000_000L)))
        assertTrue(exposure.contains(ManualControls.Exposure(400, 33_333_333L)))
    }

    @Test
    fun unknownPreviewBudgetKeepsExposureCoupled() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(
                exposureLimits(
                    framePeriodNs = null,
                    vendorIsoRange = 100..800,
                )
            ),
            whiteBalances = emptyList(),
        )
        val exposure = requireNotNull(limits.exposure)
        val presets = ManualControlPresets(limits)

        assertNull(exposure.vendorIsoExpPriority)
        assertFalse(exposure.supportsIndependentExposure)
        assertFalse(exposure.contains(ManualControls.Exposure(sensitivity = 400)))
        assertEquals(62_500L..30_000_000_000L, exposure.exposureTimeNs)

        val next = requireNotNull(
            presets.next(ManualControlPresets.Parameter.SHUTTER, null)
        )
        assertEquals(62_500L, requireNotNull(next.exposure).exposureTimeNs)
        assertTrue(requireNotNull(next.exposure).sensitivity != null)
    }

    @Test
    fun exposureLimitsExposeThePreviewBudget() {
        assertEquals(33_333_333L, requireNotNull(exposureLimits()).previewExposureTimeNs)
        assertEquals(
            1_000_000_000L,
            requireNotNull(exposureLimits(framePeriodNs = 1_000_000_000L))
                .previewExposureTimeNs,
        )
    }

    @Test
    fun everyProducedStateIsAcceptedByLimits() {
        val limits = ManualControls.Limits(
            exposure = requireNotNull(exposureLimits(vendorIsoRange = 100..800)),
            whiteBalances = emptyList(),
        )
        val presets = ManualControlPresets(limits)
        val starts = listOf(
            null,
            ManualControls(
                exposure = ManualControls.Exposure(sensitivity = 400),
                whiteBalance = null,
            ),
            ManualControls(
                exposure = ManualControls.Exposure(exposureTimeNs = 1_000_000L),
                whiteBalance = null,
            ),
            ManualControls(
                exposure = ManualControls.Exposure(400, 30_000_000_000L),
                whiteBalance = null,
            ),
        )

        for (start in starts) {
            for (parameter in listOf(
                ManualControlPresets.Parameter.ISO,
                ManualControlPresets.Parameter.SHUTTER,
            )) {
                var current = start
                for (step in 0 until 24) {
                    val next = presets.next(parameter, current)
                    if (next == null) {
                        assertNull(current?.whiteBalance)
                        assertNull(current?.focusDistance)
                        break
                    }
                    assertTrue(limits.contains(next))
                    current = next
                }
            }
        }
    }

    private fun exposureLimits(
        sensitivityRange: IntRange = 100..3200,
        range: LongRange = 13_181L..48_369_980_540L,
        maxDuration: Long = 48_370_072_800L,
        framePeriodNs: Long? = 33_333_333L,
        hasManualSensorCapability: Boolean = true,
        supportsAeOff: Boolean = true,
        hasRequiredRequestKeys: Boolean = true,
        vendorIsoRange: IntRange? = null,
    ): ManualControls.ExposureLimits? =
        ManualControls.ExposureLimits.fromCamera(
            hasManualSensorCapability = hasManualSensorCapability,
            supportsAeOff = supportsAeOff,
            hasRequiredRequestKeys = hasRequiredRequestKeys,
            sensitivityRange = sensitivityRange,
            exposureTimeRange = range,
            maxFrameDurationNs = maxDuration,
            framePeriodNs = framePeriodNs,
            vendorIsoRange = vendorIsoRange,
        )
}
