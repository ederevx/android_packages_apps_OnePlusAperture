/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewAspectRatioTest {
    @Test
    fun sixteenByNineResolutions() {
        assertEquals(PreviewAspectRatio.RATIO_16_9, PreviewAspectRatio.fromResolution(1920, 1080))
        assertEquals(PreviewAspectRatio.RATIO_16_9, PreviewAspectRatio.fromResolution(1280, 720))
        assertEquals(PreviewAspectRatio.RATIO_16_9, PreviewAspectRatio.fromResolution(3840, 2160))
    }

    @Test
    fun fourByThreeResolutions() {
        assertEquals(PreviewAspectRatio.RATIO_4_3, PreviewAspectRatio.fromResolution(1440, 1080))
        assertEquals(PreviewAspectRatio.RATIO_4_3, PreviewAspectRatio.fromResolution(640, 480))
    }

    @Test
    fun threeByTwoFallsBackToFourByThree() {
        assertEquals(PreviewAspectRatio.RATIO_4_3, PreviewAspectRatio.fromResolution(720, 480))
    }

    @Test
    fun portraitResolutionsMatchTheirLandscapeTwin() {
        assertEquals(
            PreviewAspectRatio.fromResolution(1920, 1080),
            PreviewAspectRatio.fromResolution(1080, 1920),
        )
        assertEquals(
            PreviewAspectRatio.fromResolution(1440, 1080),
            PreviewAspectRatio.fromResolution(1080, 1440),
        )
    }

    @Test
    fun invalidResolutionDefaultsToSixteenByNine() {
        assertEquals(PreviewAspectRatio.RATIO_16_9, PreviewAspectRatio.fromResolution(0, 0))
        assertEquals(PreviewAspectRatio.RATIO_16_9, PreviewAspectRatio.fromResolution(-1, 1080))
    }
}
