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

class HdrCapturePolicyTest {
    private fun inputs(
        cameraId: Int = 0,
        width: Int = HdrCapturePolicy.QUALIFIED_WIDTH,
        height: Int = HdrCapturePolicy.QUALIFIED_HEIGHT,
        baseExposureTimeNs: Long = 40_000_000L,
        baseSensitivity: Int = 400,
        timeoutCapMs: Long = HdrCapturePolicy.ACQUISITION_CAP_MS,
        limits: HdrCapturePolicy.Limits = HdrCapturePolicy.Limits(
            exposureTimeNs = 1_000_000L..200_000_000L,
            sensitivity = 100..3200,
            minFrameDurationNs = 10_000_000L,
            maxFrameDurationNs = 250_000_000L,
        ),
    ) = HdrCapturePolicy.Inputs(
        cameraId = cameraId,
        facingBack = cameraId == 0,
        width = width,
        height = height,
        outputFormat = HdrCapturePolicy.OUTPUT_FORMAT,
        supportsManualSensor = true,
        supportsPerFrameControl = true,
        supportsAeLock = true,
        supportsAwbLock = true,
        supportsSensorTimestamp = true,
        flashDisabled = true,
        orientationDegrees = 90,
        baseExposureTimeNs = baseExposureTimeNs,
        baseSensitivity = baseSensitivity,
        timeoutCapMs = timeoutCapMs,
        limits = limits,
    )

    @Test
    fun plansQualifiedThreeExposureBracket() {
        val plan = HdrCapturePolicy.plan(inputs())
        assertNotNull(plan)
        plan!!
        assertEquals(4608, plan.width)
        assertEquals(3456, plan.height)
        assertEquals(HdrCapturePolicy.OUTPUT_FORMAT, plan.format)
        assertEquals(3, plan.exposures.size)
        assertEquals(listOf(-1, 0, 1), plan.exposures.map { it.evOffset })
        assertEquals(
            listOf(
                HdrCapturePolicy.Role.DARK,
                HdrCapturePolicy.Role.REFERENCE,
                HdrCapturePolicy.Role.LIGHT,
            ),
            plan.exposures.map { it.role },
        )
        assertEquals(1, plan.referenceIndex)
        assertEquals(20_000_000L, plan.exposures[0].exposureTimeNs)
        assertEquals(40_000_000L, plan.exposures[1].exposureTimeNs)
        assertEquals(80_000_000L, plan.exposures[2].exposureTimeNs)
        assertTrue(plan.timeoutMs > 0L)
        assertTrue(plan.timeoutMs >= 3_000L)
        assertTrue(plan.timeoutMs <= HdrCapturePolicy.ACQUISITION_CAP_MS)
        assertEquals(90, plan.orientationDegrees)
    }

    @Test
    fun acceptsFrontCameraAndRejectsWrongFacingOrId() {
        val front = requireNotNull(HdrCapturePolicy.plan(inputs(cameraId = 1)))
        assertEquals(listOf(-2, 0, 2), front.exposures.map { it.evOffset })
        assertEquals(
            listOf(10_000_000L, 40_000_000L, 160_000_000L),
            front.exposures.map { it.exposureTimeNs },
        )
        assertNull(HdrCapturePolicy.plan(inputs(cameraId = 0).copy(facingBack = false)))
        assertNull(HdrCapturePolicy.plan(inputs(cameraId = 1).copy(facingBack = true)))
        assertNull(HdrCapturePolicy.plan(inputs(cameraId = 2)))
    }

    @Test
    fun rejectsUnqualifiedResolutionNeverDownscales() {
        assertNull(HdrCapturePolicy.plan(inputs(width = 3840, height = 2160)))
        assertNull(HdrCapturePolicy.plan(inputs(width = 4607)))
    }

    @Test
    fun rejectsMissingCapabilitiesOrUnsafeRequest() {
        assertNull(HdrCapturePolicy.plan(inputs().copy(supportsManualSensor = false)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(supportsPerFrameControl = false)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(supportsAeLock = false)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(supportsAwbLock = false)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(supportsSensorTimestamp = false)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(flashDisabled = false)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(outputFormat = "JPEG")))
        assertNull(HdrCapturePolicy.plan(inputs().copy(memoryBudgetBytes = 1024L)))
        assertNull(HdrCapturePolicy.plan(inputs().copy(orientationDegrees = 360)))
    }

    @Test
    fun rejectsCollapsedExposuresAndInvalidRanges() {
        val collapsed = HdrCapturePolicy.Limits(
            exposureTimeNs = 40_000_000L..40_000_000L,
            sensitivity = 100..3200,
            minFrameDurationNs = 10_000_000L,
            maxFrameDurationNs = 250_000_000L,
        )
        assertNull(HdrCapturePolicy.plan(inputs(limits = collapsed)))
        assertNull(
            HdrCapturePolicy.plan(
                inputs(
                    limits = HdrCapturePolicy.Limits(
                        exposureTimeNs = 10_000_000L..5_000_000L,
                        sensitivity = 100..3200,
                        minFrameDurationNs = 10_000_000L,
                        maxFrameDurationNs = 250_000_000L,
                    ),
                ),
            ),
        )
        assertNull(HdrCapturePolicy.plan(inputs(baseExposureTimeNs = 0L)))
        assertNull(HdrCapturePolicy.plan(inputs(timeoutCapMs = 1L)))
    }

    @Test
    fun validatesMeteringAeStateAndMeasuredMetadata() {
        assertTrue(
            HdrCapturePolicy.acceptsMetering(
                HdrCapturePolicy.AE_STATE_CONVERGED,
                40_000_000L,
                400,
            ),
        )
        assertTrue(
            HdrCapturePolicy.acceptsMetering(
                HdrCapturePolicy.AE_STATE_LOCKED,
                40_000_000L,
                400,
            ),
        )
        assertFalse(HdrCapturePolicy.acceptsMetering(1, 40_000_000L, 400))
        assertFalse(HdrCapturePolicy.acceptsMetering(4, 40_000_000L, 400))
        assertFalse(HdrCapturePolicy.acceptsMetering(null, 40_000_000L, 400))
        assertFalse(
            HdrCapturePolicy.acceptsMetering(
                HdrCapturePolicy.AE_STATE_CONVERGED,
                0L,
                400,
            ),
        )
        assertFalse(
            HdrCapturePolicy.acceptsMetering(
                HdrCapturePolicy.AE_STATE_CONVERGED,
                40_000_000L,
                0,
            ),
        )
        assertFalse(
            HdrCapturePolicy.acceptsMetering(
                HdrCapturePolicy.AE_STATE_CONVERGED,
                null,
                400,
            ),
        )
    }

    private fun frame(
        plan: HdrCapturePolicy.Plan,
        index: Int,
        exposureNs: Long,
        sensitivity: Int,
    ) = HdrCapturePolicy.CapturedFrame(
        index = index,
        exposure = plan.exposures[index],
        timestampNs = 1L,
        width = plan.width,
        height = plan.height,
        y = ByteArray(0),
        u = ByteArray(0),
        v = ByteArray(0),
        yRowStride = plan.width,
        uvRowStride = plan.width / 2,
        uvPixelStride = 1,
        resultExposureTimeNs = exposureNs,
        resultSensitivity = sensitivity,
    )

    @Test
    fun validatesCaptureResultTimestampAndExposure() {
        val plan = HdrCapturePolicy.plan(inputs())!!
        val exposure = plan.exposures[1]
        assertTrue(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs = exposure.exposureTimeNs,
                resultSensitivity = exposure.sensitivity,
            ),
        )
        assertFalse(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12346L,
                resultExposureTimeNs = exposure.exposureTimeNs,
                resultSensitivity = exposure.sensitivity,
            ),
        )
        assertFalse(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs = exposure.exposureTimeNs * 2L,
                resultSensitivity = exposure.sensitivity,
            ),
        )
        assertFalse(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs = exposure.exposureTimeNs,
                resultSensitivity = exposure.sensitivity * 2,
            ),
        )
        assertTrue(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs =
                    exposure.exposureTimeNs + exposure.exposureTimeNs / 100L,
                resultSensitivity =
                    exposure.sensitivity + exposure.sensitivity / 100,
            ),
        )
        val boundary = exposure.exposureTimeNs * 105L / 100L
        assertTrue(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs = boundary,
                resultSensitivity = exposure.sensitivity,
            ),
        )
        assertFalse(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs = boundary + 1L,
                resultSensitivity = exposure.sensitivity,
            ),
        )
        assertFalse(
            HdrCapturePolicy.matchesCaptureResult(
                exposure,
                imageTimestampNs = 12345L,
                resultTimestampNs = 12345L,
                resultExposureTimeNs = Long.MAX_VALUE,
                resultSensitivity = Int.MAX_VALUE,
            ),
        )
    }

    @Test
    fun requiresStrictlyOrderedMeasuredExposures() {
        val plan = HdrCapturePolicy.plan(inputs())!!
        val valid = listOf(
            frame(plan, 0, 20_000_000L, 400),
            frame(plan, 1, 40_000_000L, 400),
            frame(plan, 2, 80_000_000L, 400),
        )
        assertTrue(HdrCapturePolicy.hasOrderedMeasuredExposure(valid))
        assertFalse(
            HdrCapturePolicy.hasOrderedMeasuredExposure(
                listOf(
                    frame(plan, 0, 50_000_000L, 400),
                    frame(plan, 1, 200_000_000L, 400),
                    frame(plan, 2, 200_000_000L, 400),
                ),
            ),
        )
        assertFalse(
            HdrCapturePolicy.hasOrderedMeasuredExposure(
                listOf(
                    frame(plan, 0, 40_000_000L, 400),
                    frame(plan, 1, 160_000_000L, 400),
                    frame(plan, 2, 10_000_000L, 400),
                ),
            ),
        )
        assertFalse(
            HdrCapturePolicy.hasOrderedMeasuredExposure(
                listOf(
                    frame(plan, 0, 10_000_000L, 3200),
                    frame(plan, 1, 40_000_000L, 400),
                    frame(plan, 2, 160_000_000L, 100),
                ),
            ),
        )
        assertFalse(
            HdrCapturePolicy.hasOrderedMeasuredExposure(
                listOf(
                    frame(plan, 0, HdrCapturePolicy.MAX_BRACKET_EXPOSURE_NS + 1L, 400),
                    frame(plan, 1, 40_000_000L, 400),
                    frame(plan, 2, 160_000_000L, 400),
                ),
            ),
        )
        val clampedPlan = HdrCapturePolicy.plan(
            inputs(
                baseExposureTimeNs = 200_000_000L,
                limits = HdrCapturePolicy.Limits(
                    exposureTimeNs = 1_000_000L..250_000_000L,
                    sensitivity = 100..3200,
                    minFrameDurationNs = 10_000_000L,
                    maxFrameDurationNs = 250_000_000L,
                ),
            ),
        )!!
        val clampedFrames = listOf(
            frame(clampedPlan, 0, 100_000_000L, 400),
            frame(clampedPlan, 1, 200_000_000L, 400),
            frame(clampedPlan, 2, 200_000_000L, 400),
        )
        assertFalse(HdrCapturePolicy.hasOrderedMeasuredExposure(clampedFrames))
        val quantizedFrames = listOf(
            frame(clampedPlan, 0, 100_000_000L, 400),
            frame(clampedPlan, 1, 200_000_000L, 400),
            frame(clampedPlan, 2, 238_000_000L, 400),
        )
        quantizedFrames.forEach { frame ->
            assertTrue(
                HdrCapturePolicy.matchesCaptureResult(
                    exposure = frame.exposure,
                    imageTimestampNs = 1L,
                    resultTimestampNs = 1L,
                    resultExposureTimeNs = frame.resultExposureTimeNs,
                    resultSensitivity = frame.resultSensitivity,
                ),
            )
        }
        assertTrue(HdrCapturePolicy.hasOrderedMeasuredExposure(quantizedFrames))
    }

    @Test
    fun meteredIso9600ClampsToPublished3200() {
        val plan = requireNotNull(
            HdrCapturePolicy.plan(
                inputs(
                    baseExposureTimeNs = 60_000_060L,
                    baseSensitivity = 9600,
                    limits = HdrCapturePolicy.Limits(
                        exposureTimeNs = 1_000_000L..250_000_000L,
                        sensitivity = 100..3200,
                        minFrameDurationNs = 41_666_666L,
                        maxFrameDurationNs = 250_000_000L,
                    ),
                ),
            ),
        )
        assertEquals(1, plan.referenceIndex)
        assertEquals(listOf(-1, 0, 1), plan.exposures.map { it.evOffset })
        assertEquals(
            listOf(30_000_030L, 60_000_060L, 120_000_120L),
            plan.exposures.map { it.exposureTimeNs },
        )
        assertTrue(plan.exposures.all { it.sensitivity == 3200 })
        assertEquals(41_666_666L, plan.exposures[0].frameDurationNs)
        val reference = plan.exposures[plan.referenceIndex]
        assertEquals(60_000_060L, reference.frameDurationNs)
        assertEquals(3222L, plan.timeoutMs)
    }

    @Test
    fun rejectsReportedIso9600ForRequested3200() {
        val exposure = HdrCapturePolicy.Exposure(
            index = 0,
            role = HdrCapturePolicy.Role.DARK,
            exposureTimeNs = 15_000_015L,
            sensitivity = 3200,
            frameDurationNs = 41_666_666L,
            evOffset = -2,
        )
        fun matches(iso: Int) =
            HdrCapturePolicy.matchesCaptureResult(
                exposure = exposure,
                imageTimestampNs = 1_866_565_178_369L,
                resultTimestampNs = 1_866_565_178_369L,
                resultExposureTimeNs = 14_995_398L,
                resultSensitivity = iso,
            )

        assertFalse(matches(9600))
        assertTrue(matches(3200))
        assertTrue(matches(3040))
        assertTrue(matches(3360))
        assertFalse(matches(3039))
        assertFalse(matches(3361))
        assertFalse(
            HdrCapturePolicy.matchesCaptureResult(
                exposure = exposure,
                imageTimestampNs = 1L,
                resultTimestampNs = 2L,
                resultExposureTimeNs = 14_995_398L,
                resultSensitivity = 3200,
            ),
        )
        assertTrue(
            HdrCapturePolicy.matchesSensorSettings(
                exposure = exposure,
                resultExposureTimeNs = 14_995_398L,
                resultSensitivity = 3200,
            ),
        )
    }
}
