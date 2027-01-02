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

        reveal.onPreviewReady(1L)
        assertFalse(reveal.shouldReveal())
        assertFalse(reveal.consumeReveal())

        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(2L, CameraMode.PRO)
        assertFalse(reveal.shouldReveal())

        reveal.onPreviewReady(1L)
        assertFalse(reveal.shouldReveal())
        reveal.onPreviewReady(2L)
        assertTrue(reveal.consumeReveal())
    }

    @Test
    fun delayedOutgoingFrameCannotRevealReplacementProBinding() {
        val reveal = ProToolbarReveal()

        reveal.onBindingStarted(1L, CameraMode.PHOTO)
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(2L, CameraMode.PRO)

        reveal.onPreviewReady(1L)
        assertFalse(reveal.consumeReveal())

        reveal.onPreviewReady(2L)
        assertTrue(reveal.consumeReveal())
    }

    @Test
    fun proRevealsOnceAfterCurrentBindingProducesPreview() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(3L, CameraMode.PRO)

        assertFalse(reveal.shouldReveal())
        reveal.onPreviewReady(3L)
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

        reveal.onPreviewReady(4L)
        assertTrue(reveal.consumeReveal())
    }

    @Test
    fun previewAlreadyReadyBeforeToolbarConfiguredReveals() {
        val reveal = ProToolbarReveal()
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(5L, CameraMode.PRO)
        reveal.onPreviewReady(5L)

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

        reveal.onPreviewReady(6L)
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
        reveal.onPreviewReady(7L)
        assertFalse(reveal.consumeReveal())
    }

    @Test
    fun leavingProBeforeStreamingInvalidatesReveal() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(8L, CameraMode.PRO)
        reveal.onModeConfigured(CameraMode.PHOTO)

        reveal.onPreviewReady(8L)
        assertFalse(reveal.shouldReveal())
    }

    @Test
    fun sameModeReapplicationDoesNotReopenManuallyClosedPro() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onBindingStarted(9L, CameraMode.PRO)
        reveal.onPreviewReady(9L)
        assertTrue(reveal.consumeReveal())

        reveal.onToolbarCancelled()
        assertFalse(reveal.shouldConfigure(CameraMode.PRO))
        reveal.onPreviewReady(9L)
        assertFalse(reveal.shouldReveal())
    }

    @Test
    fun failedBindingCannotRevealProToolbar() {
        val reveal = ProToolbarReveal()
        reveal.onModeConfigured(CameraMode.PRO)
        reveal.onBindingAttemptStarted()
        reveal.onPreviewReady(10L)
        reveal.onBindingInvalidated(10L)

        assertFalse(reveal.shouldReveal())
        assertFalse(reveal.consumeReveal())
    }
}
