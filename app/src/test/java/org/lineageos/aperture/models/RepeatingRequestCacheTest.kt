/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatingRequestCacheTest {
    @Test
    fun failedManualSubmissionReappliesAutoEvenWhenAutoWasCached() {
        val cache = RepeatingRequestCache<String>()
        val auto = "auto"

        assertTrue(cache.beginApply(auto))
        cache.markApplied(auto)
        assertFalse(cache.beginApply(auto))

        assertTrue(cache.beginApply("manual"))
        // Submission fails before markApplied(), leaving the cache invalidated.
        assertTrue(cache.beginApply(auto))
    }

    @Test
    fun unchangedKeySkipsRedundantSubmission() {
        val cache = RepeatingRequestCache<String>()

        assertTrue(cache.beginApply("projected"))
        cache.markApplied("projected")

        assertFalse(cache.beginApply("projected"))
    }

    @Test
    fun invalidateForcesNextSubmission() {
        val cache = RepeatingRequestCache<String>()
        cache.markApplied("projected")

        cache.invalidate()

        assertTrue(cache.beginApply("projected"))
    }
}
