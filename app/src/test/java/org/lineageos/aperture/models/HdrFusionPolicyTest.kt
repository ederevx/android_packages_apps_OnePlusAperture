/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrFusionPolicyTest {
    private val supported = HdrFusionPolicy.Inputs(
        cameraMode = CameraMode.PHOTO,
        facing = CameraFacing.BACK,
        nativeAvailable = true,
        inSingleCapture = false,
        hasManualExposure = true,
        hasAutoFocus = true,
        hasAwbLock = true,
        hasFixedWhiteBalance = true,
        supportsJpeg = true,
        rawEnabled = false,
        ultraHdrSelected = false,
        hasExtension = false,
        captureModeIsZsl = false,
    )

    @Test
    fun supportsEligibleRearPhotoCapture() {
        assertTrue(HdrFusionPolicy.supportsPhotoHdr(supported))
    }

    @Test
    fun rejectsIneligibleCaptureConfigurations() {
        val rejected = listOf(
            supported.copy(cameraMode = CameraMode.PRO),
            supported.copy(cameraMode = CameraMode.VIDEO),
            supported.copy(facing = CameraFacing.FRONT),
            supported.copy(nativeAvailable = false),
            supported.copy(inSingleCapture = true),
            supported.copy(hasManualExposure = false),
            supported.copy(hasAutoFocus = false),
            supported.copy(hasAwbLock = false),
            supported.copy(hasFixedWhiteBalance = false),
            supported.copy(supportsJpeg = false),
            supported.copy(rawEnabled = true),
            supported.copy(ultraHdrSelected = true),
            supported.copy(hasExtension = true),
            supported.copy(captureModeIsZsl = true),
        )
        rejected.forEach { input ->
            assertFalse("Expected rejection for $input", HdrFusionPolicy.supportsPhotoHdr(input))
        }
    }

    @Test
    fun plansThreeOrderedBracketsWithinRanges() {
        val plan = HdrFusionPolicy.plan(
            baseExposureTimeNs = 10_000_000L,
            baseSensitivity = 320,
            exposureRangeNs = 1_000_000L..30_000_000_000L,
            sensitivityRange = 100..3200,
            maxFrameDurationNs = 100_000_000L,
        )
        assertNotNull(plan)
        assertEquals(3, plan!!.size)
        assertEquals(listOf(2_500_000L, 10_000_000L, 40_000_000L), plan.map {
            it.exposureTimeNs
        })
        assertTrue(plan.all { it.sensitivity == 320 })
    }

    @Test
    fun clampsBracketAndKeepsDistinctExposures() {
        val plan = HdrFusionPolicy.plan(
            baseExposureTimeNs = 100_000_000L,
            baseSensitivity = 5_000,
            exposureRangeNs = 1_000_000L..10_000_000_000L,
            sensitivityRange = 100..800,
            maxFrameDurationNs = 500_000_000L,
        )
        assertNotNull(plan)
        assertEquals(listOf(25_000_000L, 100_000_000L, 250_000_000L), plan!!.map {
            it.exposureTimeNs
        })
        assertTrue(plan.all { it.sensitivity == 800 })
    }

    @Test
    fun plansTwoFrameFallbackWhenBoundsCollapseOneExposure() {
        val plan = HdrFusionPolicy.plan(
            baseExposureTimeNs = 1_000_000L,
            baseSensitivity = 200,
            exposureRangeNs = 1_000_000L..20_000_000L,
            sensitivityRange = 100..800,
            maxFrameDurationNs = 20_000_000L,
        )
        assertNotNull(plan)
        assertEquals(
            listOf(1_000_000L, 4_000_000L),
            plan!!.map { it.exposureTimeNs },
        )
    }

    @Test
    fun returnsNullForInvalidOrDegenerateExposureRanges() {
        assertNull(
            HdrFusionPolicy.plan(
                baseExposureTimeNs = 0L,
                baseSensitivity = 100,
                exposureRangeNs = 1_000_000L..1_000_000_000L,
                sensitivityRange = 100..800,
                maxFrameDurationNs = 1_000_000_000L,
            )
        )
        assertNull(
            HdrFusionPolicy.plan(
                baseExposureTimeNs = 10_000_000L,
                baseSensitivity = 100,
                exposureRangeNs = 2_000_000L..2_000_000L,
                sensitivityRange = 100..800,
                maxFrameDurationNs = 1_000_000_000L,
            )
        )
    }
}
