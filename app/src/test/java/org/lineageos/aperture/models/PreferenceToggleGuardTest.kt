/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferenceToggleGuardTest {
    @Test
    fun beginToggleSetsInFlight() {
        val guard = PreferenceToggleGuard()
        assertFalse(guard.isInFlight)
        val generation = guard.beginToggle()
        assertTrue(guard.isInFlight)
        assertTrue(generation > 0L)
    }

    @Test
    fun supersededObserverCannotClearNewToggleGuard() {
        val guard = PreferenceToggleGuard()
        val firstGeneration = guard.beginToggle()
        val newerGeneration = guard.beginToggle()

        guard.completeObserver(firstGeneration)
        assertTrue(guard.isInFlight)

        guard.completeObserver(newerGeneration)
        assertFalse(guard.isInFlight)
    }

    @Test
    fun cancelledObserverLeavesGuardForReplacementObserver() {
        val guard = PreferenceToggleGuard()
        guard.beginToggle()
        val sameToggleGeneration = guard.captureGeneration()

        // The superseded observer is cancelled before completing, so it must not clear.
        assertTrue(guard.isInFlight)

        guard.completeObserver(sameToggleGeneration)
        assertFalse(guard.isInFlight)
    }

    @Test
    fun rapidDoubleTapOnlyClearsAfterNewestObserverCompletes() {
        val guard = PreferenceToggleGuard()
        val first = guard.beginToggle()
        val second = guard.beginToggle()

        guard.completeObserver(first)
        assertTrue(guard.isInFlight)
        guard.completeObserver(second)
        assertFalse(guard.isInFlight)
    }
}
