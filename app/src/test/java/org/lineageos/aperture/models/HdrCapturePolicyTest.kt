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
        assertEquals(listOf(-2, 0, 2), plan.exposures.map { it.evOffset })
        assertEquals(
            listOf(
                HdrCapturePolicy.Role.DARK,
                HdrCapturePolicy.Role.REFERENCE,
                HdrCapturePolicy.Role.LIGHT,
            ),
            plan.exposures.map { it.role },
        )
        assertEquals(1, plan.referenceIndex)
        assertEquals(10_000_000L, plan.exposures[0].exposureTimeNs)
        assertEquals(40_000_000L, plan.exposures[1].exposureTimeNs)
        assertEquals(160_000_000L, plan.exposures[2].exposureTimeNs)
        assertTrue(plan.timeoutMs > 0L)
        assertEquals(90, plan.orientationDegrees)
    }

    @Test
    fun acceptsFrontCameraAndRejectsWrongFacingOrId() {
        assertNotNull(HdrCapturePolicy.plan(inputs(cameraId = 1)))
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
                    exposure.exposureTimeNs + exposure.exposureTimeNs / 10L,
                resultSensitivity =
                    exposure.sensitivity + exposure.sensitivity / 10,
            ),
        )
    }
}
