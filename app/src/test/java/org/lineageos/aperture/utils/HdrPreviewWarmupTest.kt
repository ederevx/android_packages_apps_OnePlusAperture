/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrPreviewWarmupTest {
    @Test
    fun threeResultsWithoutImageRemainPending() {
        assertFalse(HdrPreviewWarmup.isReady(results = 3, images = 0, requiredResults = 3))
    }

    @Test
    fun oneImageFollowedByThreeResultsCompletes() {
        assertTrue(HdrPreviewWarmup.isReady(results = 3, images = 1, requiredResults = 3))
    }

    @Test
    fun insufficientResultsRemainPending() {
        assertFalse(HdrPreviewWarmup.isReady(results = 2, images = 5, requiredResults = 3))
        assertFalse(HdrPreviewWarmup.isReady(results = 4, images = 1, requiredResults = 0))
    }
}
