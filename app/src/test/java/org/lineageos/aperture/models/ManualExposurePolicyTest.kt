/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualExposurePolicyTest {
    @Test
    fun backAndFrontFacingAreEligibleForManualExposure() {
        assertEquals(true, ManualExposurePolicy.isEligibleFacing(CameraFacing.BACK))
        assertEquals(true, ManualExposurePolicy.isEligibleFacing(CameraFacing.FRONT))
        assertEquals(false, ManualExposurePolicy.isEligibleFacing(CameraFacing.EXTERNAL))
        assertEquals(false, ManualExposurePolicy.isEligibleFacing(CameraFacing.UNKNOWN))
    }

    @Test
    fun autoLeavesAllSensorOverridesAbsent() {
        val plan = ManualExposurePolicy.resolve(null, PREVIEW_LIMIT_NS)

        assertNull(plan.repeating)
        assertNull(plan.stillExposure)
    }

    @Test
    fun shortExposureRemainsUnchanged() {
        val selected = controls(8_000_000L)

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(selected, plan.repeating)
        assertNull(plan.stillExposure)
    }

    @Test
    fun exposureAtPreviewLimitRemainsUnchanged() {
        val selected = controls(PREVIEW_LIMIT_NS)

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(selected, plan.repeating)
        assertNull(plan.stillExposure)
    }

    @Test
    fun longExposureCapsOnlyRepeatingExposure() {
        val selected = controls(1_000_000_000L)

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(PREVIEW_LIMIT_NS, plan.repeating?.exposure?.exposureTimeNs)
        assertEquals(1_000_000_000L, plan.stillExposure?.exposureTimeNs)
    }

    @Test
    fun thirtySecondStillRetainsExactNanoseconds() {
        val selected = controls(30_000_000_000L)

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(30_000_000_000L, plan.stillExposure?.exposureTimeNs)
    }

    @Test
    fun projectedExposurePreservesIso() {
        val selected = controls(30_000_000_000L, sensitivity = 400)

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(400, plan.repeating?.exposure?.sensitivity)
        assertEquals(400, plan.stillExposure?.sensitivity)
    }

    @Test
    fun projectionPreservesWhiteBalanceAndFocus() {
        val selected = ManualControls(
            exposure = ManualControls.Exposure(400, 30_000_000_000L),
            whiteBalance = WhiteBalance.DAYLIGHT,
            focusDistance = 0f,
        )

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(WhiteBalance.DAYLIGHT, plan.repeating?.whiteBalance)
        assertEquals(0f, plan.repeating?.focusDistance)
        assertEquals(WhiteBalance.DAYLIGHT, selected.whiteBalance)
        assertEquals(0f, selected.focusDistance)
    }

    @Test
    fun missingPreviewBudgetUsesAutomaticRepeatingExposure() {
        val selected = controls(30_000_000_000L)

        val plan = ManualExposurePolicy.resolve(selected, null)

        assertNull(plan.repeating?.exposure)
        assertEquals(WhiteBalance.DAYLIGHT, plan.repeating?.whiteBalance)
        assertEquals(0f, plan.repeating?.focusDistance)
    }

    @Test
    fun missingPreviewBudgetStillPreservesSelectedExposure() {
        val selected = controls(30_000_000_000L)

        val plan = ManualExposurePolicy.resolve(selected, null)

        assertEquals(30_000_000_000L, plan.stillExposure?.exposureTimeNs)
    }

    @Test
    fun returningToAutoClearsStillOverride() {
        val plan = ManualExposurePolicy.resolve(null, PREVIEW_LIMIT_NS)

        assertNull(plan.repeating)
        assertNull(plan.stillExposure)
    }

    private fun controls(
        exposureTimeNs: Long,
        sensitivity: Int = 400,
    ) = ManualControls(
        exposure = ManualControls.Exposure(
            sensitivity = sensitivity,
            exposureTimeNs = exposureTimeNs,
        ),
        whiteBalance = WhiteBalance.DAYLIGHT,
        focusDistance = 0f,
    )

    private companion object {
        const val PREVIEW_LIMIT_NS = 33_333_333L
    }
}
