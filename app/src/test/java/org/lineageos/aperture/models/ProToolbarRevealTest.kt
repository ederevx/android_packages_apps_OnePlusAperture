/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProToolbarRevealTest {
    @Test
    fun outgoingStreamingDoesNotConsumePendingProReveal() {
        val reveal = ProToolbarReveal()
        reveal.onBindingStarted(1L, CameraMode.PHOTO)
        reveal.onModeConfigured(CameraMode.PRO)

        reveal.onPreviewReady()
        assertFalse(reveal.shouldReveal())
        assertFalse(reveal.consumeReveal())

        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(2L, CameraMode.PRO)
        assertFalse(reveal.shouldReveal())

        reveal.onPreviewReady()
        assertTrue(reveal.consumeReveal())
    }

    @Test
    fun proRevealsOnceAfterCurrentBindingProducesPreview() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(3L, CameraMode.PRO)

        assertFalse(reveal.shouldReveal())
        reveal.onPreviewReady()
        assertTrue(reveal.consumeReveal())
        assertFalse(reveal.consumeReveal())
    }

    @Test
    fun initialProLaunchRevealsAfterPreview() {
        val reveal = ProToolbarReveal()
        assertTrue(reveal.shouldConfigure(CameraMode.PRO))
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(4L, CameraMode.PRO)

        reveal.onPreviewReady()
        assertTrue(reveal.consumeReveal())
    }

    @Test
    fun previewAlreadyReadyBeforeToolbarConfiguredReveals() {
        val reveal = ProToolbarReveal()
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(5L, CameraMode.PRO)
        reveal.onPreviewReady()

        reveal.onModeConfigured(CameraMode.PRO)
        assertTrue(reveal.consumeReveal())
    }

    @Test
    fun manualCloseBeforeStreamingCancelsReveal() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(6L, CameraMode.PRO)
        reveal.onToolbarCancelled()

        reveal.onPreviewReady()
        assertFalse(reveal.shouldReveal())
    }

    @Test
    fun backBeforeStreamingCancelsReveal() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(7L, CameraMode.PRO)
        reveal.onToolbarCancelled()

        assertFalse(reveal.isAwaitingPreview)
        reveal.onPreviewReady()
        assertFalse(reveal.consumeReveal())
    }

    @Test
    fun leavingProBeforeStreamingInvalidatesReveal() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(8L, CameraMode.PRO)
        reveal.onModeConfigured(CameraMode.PHOTO)

        reveal.onPreviewReady()
        assertFalse(reveal.shouldReveal())
    }

    @Test
    fun sameModeReapplicationDoesNotReopenManuallyClosedPro() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(9L, CameraMode.PRO)
        reveal.onPreviewReady()
        assertTrue(reveal.consumeReveal())

        reveal.onToolbarCancelled()
        assertFalse(reveal.shouldConfigure(CameraMode.PRO))
        reveal.onPreviewReady()
        assertFalse(reveal.shouldReveal())
    }

    @Test
    fun failedBindingCannotRevealProToolbar() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onPreviewReady()
        reveal.onBindingInvalidated(10L)

        assertFalse(reveal.shouldReveal())
        assertFalse(reveal.consumeReveal())
    }
}
