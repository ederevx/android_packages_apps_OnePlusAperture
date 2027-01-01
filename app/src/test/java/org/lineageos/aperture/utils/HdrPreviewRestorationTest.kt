/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrPreviewRestorationTest {
    @Test
    fun staleOutgoingObserverCannotRevealNewBinding() {
        val restoration = coveredRestoration()
        restoration.beginBinding(2)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        restoration.onBindingReady(1)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
        assertFalse(restoration.shouldReveal(2, ownershipRevision = null, controllerMatches = true))
        assertTrue(restoration.hasCover)
    }

    @Test
    fun streamingBeforeOrdinaryBindingSuccessWaitsForBindingReady() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
        restoration.onBindingReady(1)
        assertTrue(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun ordinaryBindingSuccessBeforeStreamingWaitsForFreshStream() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onBindingReady(1)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
        restoration.onStreamState(1, streaming = true)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        assertTrue(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun failedHdrReleaseRetainsCoverUntilOwnershipClears() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        restoration.onBindingReady(1)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = 7, controllerMatches = true))
        assertTrue(restoration.hasCover)
        assertTrue(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun supersededRestorationBindingNeedsItsOwnStreamAndReadyState() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        restoration.onBindingReady(1)
        restoration.beginBinding(2)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
        assertFalse(restoration.shouldReveal(2, ownershipRevision = null, controllerMatches = true))
        restoration.onStreamState(2, streaming = false)
        restoration.onStreamState(2, streaming = true)
        restoration.onBindingReady(2)
        assertTrue(restoration.shouldReveal(2, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun successfulOrdinaryRestorationRevealsOnce() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        restoration.onBindingReady(1)
        assertTrue(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
        assertFalse(restoration.hasCover)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun staleConfigurationFailureCannotClearNewerRestoration() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.beginBinding(2)
        assertFalse(restoration.onRestorationFailure(1))
        assertTrue(restoration.hasCover)
        restoration.onStreamState(2, streaming = false)
        restoration.onStreamState(2, streaming = true)
        restoration.onBindingReady(2)
        assertTrue(restoration.shouldReveal(2, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun matchingConfigurationFailureClearsCover() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        assertTrue(restoration.onRestorationFailure(1))
        assertFalse(restoration.hasCover)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun terminalInitialRequestFailureClearsCoverBeforeBindingReady() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        assertTrue(restoration.onRestorationFailure(1))
        assertFalse(restoration.hasCover)
        restoration.onBindingReady(1)
        assertFalse(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    @Test
    fun manualControlFailureKeepsCoverAndAllowsRecovery() {
        val restoration = coveredRestoration()
        restoration.beginBinding(1)
        restoration.onStreamState(1, streaming = false)
        restoration.onStreamState(1, streaming = true)
        assertTrue(restoration.hasCover)
        restoration.onBindingReady(1)
        assertTrue(restoration.shouldReveal(1, ownershipRevision = null, controllerMatches = true))
    }

    private fun coveredRestoration() =
        HdrPreviewRestoration().apply { coverForCapture(requestRevision = 7) }
}
