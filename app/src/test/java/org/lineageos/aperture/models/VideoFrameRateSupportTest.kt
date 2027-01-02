/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoFrameRateSupportTest {
    @Test
    fun filtersFrameRatesByResolutionMinimumFrameDuration() {
        val allRates = setOf(
            FrameRate.FPS_24,
            FrameRate.FPS_30,
            FrameRate.FPS_60,
            FrameRate.FPS_120,
        )

        assertEquals(
            setOf(FrameRate.FPS_24, FrameRate.FPS_30),
            VideoFrameRateSupport.filter(allRates, 33_333_333L),
        )
        assertEquals(
            setOf(FrameRate.FPS_24, FrameRate.FPS_30, FrameRate.FPS_60),
            VideoFrameRateSupport.filter(allRates, 16_666_667L),
        )
        assertEquals(
            allRates,
            VideoFrameRateSupport.filter(allRates, null),
        )
    }
}
