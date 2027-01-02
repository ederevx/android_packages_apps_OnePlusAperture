/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Test

class ManualExposureRequestTest {
    @Test
    fun nullExposureIsAuto() {
        assertEquals(
            ManualExposureRequest.Auto,
            ManualExposureRequest.of(null),
        )
    }

    @Test
    fun bothFieldsAreFullManual() {
        assertEquals(
            ManualExposureRequest.FullManual(
                sensitivity = 400,
                exposureTimeNs = 1_000_000L,
            ),
            ManualExposureRequest.of(
                ManualControls.Exposure(400, 1_000_000L)
            ),
        )
    }

    @Test
    fun isoOnlyIsIsoPriority() {
        assertEquals(
            ManualExposureRequest.IsoPriority(800),
            ManualExposureRequest.of(
                ManualControls.Exposure(sensitivity = 800)
            ),
        )
    }

    @Test
    fun shutterOnlyIsExposurePriority() {
        assertEquals(
            ManualExposureRequest.ExposurePriority(250_000_000L),
            ManualExposureRequest.of(
                ManualControls.Exposure(exposureTimeNs = 250_000_000L)
            ),
        )
    }
}
