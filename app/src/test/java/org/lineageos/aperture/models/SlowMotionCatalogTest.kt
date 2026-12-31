/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowMotionCatalogTest {
    @Test
    fun acceptsOnlyFixedSupportedCaptureRates() {
        assertTrue(SlowMotionCatalog.acceptsRange(120, 120))
        assertTrue(SlowMotionCatalog.acceptsRange(240, 240))
        assertFalse(SlowMotionCatalog.acceptsRange(120, 240))
        assertFalse(SlowMotionCatalog.acceptsRange(30, 30))
        assertFalse(SlowMotionCatalog.acceptsRange(125, 125))
    }

    @Test
    fun ordersByResolutionThenFrameRate() {
        val ordered = SlowMotionCatalog.ordered(
            listOf(
                HighSpeedFormat(1280, 720, 120),
                HighSpeedFormat(1920, 1080, 120),
                HighSpeedFormat(1280, 720, 240),
                HighSpeedFormat(1920, 1080, 120),
            )
        )

        assertEquals(
            listOf(
                HighSpeedFormat(1920, 1080, 120),
                HighSpeedFormat(1280, 720, 240),
                HighSpeedFormat(1280, 720, 120),
            ),
            ordered,
        )
    }

    @Test
    fun playbackFactorComesFromCaptureRate() {
        assertEquals(4, SlowMotionCatalog.playbackFactor(120))
        assertEquals(8, SlowMotionCatalog.playbackFactor(240))
    }
}
