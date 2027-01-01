/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    @Test
    fun manualSessionRepeatingCarriesAuthoritativeExposure() {
        val selected = controls(1_000_000_000L)
        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)
        val stillExposure = requireNotNull(plan.stillExposure)

        val repeating = ManualExposurePolicy.repeatingControls(
            ManualExposurePolicy.manualSessionControls(selected, stillExposure),
            PREVIEW_LIMIT_NS,
            ManualExposurePolicy.RepeatingTarget.MANUAL_SESSION,
        )

        assertEquals(1_000_000_000L, repeating?.exposure?.exposureTimeNs)
        assertEquals(400, repeating?.exposure?.sensitivity)
        assertEquals(WhiteBalance.DAYLIGHT, repeating?.whiteBalance)
        assertEquals(0f, repeating?.focusDistance)
        assertEquals(stillExposure, repeating?.exposure)
    }

    @Test
    fun manualSessionRepeatingCarriesThirtySecondExposure() {
        val selected = controls(30_000_000_000L, sensitivity = 800)
        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)
        val stillExposure = requireNotNull(plan.stillExposure)

        val repeating = ManualExposurePolicy.repeatingControls(
            ManualExposurePolicy.manualSessionControls(selected, stillExposure),
            PREVIEW_LIMIT_NS,
            ManualExposurePolicy.RepeatingTarget.MANUAL_SESSION,
        )

        assertEquals(30_000_000_000L, repeating?.exposure?.exposureTimeNs)
        assertEquals(800, repeating?.exposure?.sensitivity)
    }

    @Test
    fun manualSessionRepeatingIsNotTheProjectedPreviewExposure() {
        val selected = controls(1_000_000_000L)
        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)
        val stillExposure = requireNotNull(plan.stillExposure)

        val repeating = ManualExposurePolicy.repeatingControls(
            ManualExposurePolicy.manualSessionControls(selected, stillExposure),
            PREVIEW_LIMIT_NS,
            ManualExposurePolicy.RepeatingTarget.MANUAL_SESSION,
        )

        assertNotEquals(plan.repeating?.exposure, repeating?.exposure)
        assertEquals(PREVIEW_LIMIT_NS, plan.repeating?.exposure?.exposureTimeNs)
    }

    @Test
    fun ordinaryPreviewRepeatingStaysProjected() {
        val selected = controls(30_000_000_000L)

        val repeating = ManualExposurePolicy.repeatingControls(
            selected,
            PREVIEW_LIMIT_NS,
            ManualExposurePolicy.RepeatingTarget.ORDINARY_PREVIEW,
        )

        assertEquals(PREVIEW_LIMIT_NS, repeating?.exposure?.exposureTimeNs)
        assertEquals(
            ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS).repeating,
            repeating,
        )
    }

    @Test
    fun bothTargetsAgreeAtOrBelowPreviewBudget() {
        val selected = controls(PREVIEW_LIMIT_NS)

        for (target in ManualExposurePolicy.RepeatingTarget.entries) {
            assertEquals(
                selected,
                ManualExposurePolicy.repeatingControls(selected, PREVIEW_LIMIT_NS, target),
            )
        }
    }

    @Test
    fun releasingManualSessionRestoresProjectedOrdinaryExposure() {
        val selected = controls(30_000_000_000L)

        // Manual session: authoritative exposure on the repeating request.
        assertEquals(
            30_000_000_000L,
            ManualExposurePolicy.repeatingControls(
                selected,
                PREVIEW_LIMIT_NS,
                ManualExposurePolicy.RepeatingTarget.MANUAL_SESSION,
            )?.exposure?.exposureTimeNs,
        )

        // Ordinary preview rebound afterwards: projected exposure again.
        assertEquals(
            PREVIEW_LIMIT_NS,
            ManualExposurePolicy.repeatingControls(
                selected,
                PREVIEW_LIMIT_NS,
                ManualExposurePolicy.RepeatingTarget.ORDINARY_PREVIEW,
            )?.exposure?.exposureTimeNs,
        )
    }

    @Test
    fun automaticControlsLeaveBothTargetsWithoutSensorOverrides() {
        for (target in ManualExposurePolicy.RepeatingTarget.entries) {
            assertNull(
                ManualExposurePolicy.repeatingControls(null, PREVIEW_LIMIT_NS, target)
            )
            assertNull(ManualExposurePolicy.repeatingControls(null, null, target))
        }
    }

    @Test
    fun manualSessionControlsKeepNonExposureControls() {
        val selected = controls(1_000_000_000L, sensitivity = 400)
        val exposure = ManualControls.Exposure(1250, 2_000_000_000L)

        val session = ManualExposurePolicy.manualSessionControls(selected, exposure)

        assertEquals(exposure, session.exposure)
        assertEquals(selected.whiteBalance, session.whiteBalance)
        assertEquals(selected.focusDistance, session.focusDistance)
    }

    @Test
    fun isoOnlySelectionIsNotProjected() {
        val selected = ManualControls(
            exposure = ManualControls.Exposure(sensitivity = 400),
            whiteBalance = WhiteBalance.DAYLIGHT,
            focusDistance = 0f,
        )

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(selected, plan.repeating)
        assertNull(plan.stillExposure)
    }

    @Test
    fun shortHalfManualExposureRemainsUnchanged() {
        val selected = ManualControls(
            exposure = ManualControls.Exposure(exposureTimeNs = 8_000_000L),
            whiteBalance = WhiteBalance.DAYLIGHT,
            focusDistance = 0f,
        )

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(selected, plan.repeating)
        assertEquals(8_000_000L, plan.repeating?.exposure?.exposureTimeNs)
        assertNull(plan.stillExposure)
    }

    @Test
    fun halfManualExposureAtPreviewLimitRemainsUnchanged() {
        val selected = ManualControls(
            exposure = ManualControls.Exposure(exposureTimeNs = PREVIEW_LIMIT_NS),
            whiteBalance = WhiteBalance.DAYLIGHT,
            focusDistance = 0f,
        )

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertEquals(selected, plan.repeating)
        assertNull(plan.stillExposure)
    }

    @Test
    fun halfManualLongExposureNeverFeedsTheManualSession() {
        val selected = ManualControls(
            exposure = ManualControls.Exposure(exposureTimeNs = 30_000_000_000L),
            whiteBalance = WhiteBalance.DAYLIGHT,
            focusDistance = 0f,
        )

        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)

        assertNull(plan.stillExposure)
        assertEquals(
            ManualControls.Exposure(exposureTimeNs = PREVIEW_LIMIT_NS),
            plan.repeating?.exposure,
        )
    }

    @Test
    fun halfManualLongExposureWithoutBudgetDropsTheExposure() {
        val selected = ManualControls(
            exposure = ManualControls.Exposure(exposureTimeNs = 30_000_000_000L),
            whiteBalance = WhiteBalance.DAYLIGHT,
            focusDistance = 0f,
        )

        val plan = ManualExposurePolicy.resolve(selected, null)

        assertNull(plan.stillExposure)
        assertNull(plan.repeating?.exposure)
        assertEquals(WhiteBalance.DAYLIGHT, plan.repeating?.whiteBalance)
        assertEquals(0f, plan.repeating?.focusDistance)
    }

    @Test
    fun bothManualLongExposureStillFeedsTheManualSession() {
        val selected = controls(30_000_000_000L)
        val plan = ManualExposurePolicy.resolve(selected, PREVIEW_LIMIT_NS)
        val stillExposure = requireNotNull(plan.stillExposure)

        val repeating = ManualExposurePolicy.repeatingControls(
            ManualExposurePolicy.manualSessionControls(selected, stillExposure),
            PREVIEW_LIMIT_NS,
            ManualExposurePolicy.RepeatingTarget.MANUAL_SESSION,
        )

        assertEquals(stillExposure, repeating?.exposure)
        assertEquals(400, repeating?.exposure?.sensitivity)
        assertEquals(30_000_000_000L, repeating?.exposure?.exposureTimeNs)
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
