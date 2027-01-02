/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrCaptureStateTest {
    private fun reduce(
        state: HdrCaptureUiState,
        vararg events: HdrCaptureEvent,
    ): HdrCaptureUiState = events.fold(state) { current, event ->
        HdrCaptureStateMachine.reduce(current, event)
    }

    @Test
    fun progressAndCompletionReflectThreeFrames() {
        var state = HdrCaptureStateMachine.reduce(
            HdrCaptureUiState(),
            HdrCaptureEvent.Start(11L),
        )
        assertEquals(HdrCapturePhase.PREPARING, state.phase)
        assertTrue(state.progressVisible)
        assertTrue(state.cancelAvailable)
        state = reduce(
            state,
            HdrCaptureEvent.Prepared,
            HdrCaptureEvent.FrameCaptured(),
        )
        assertEquals(HdrCapturePhase.CAPTURING, state.phase)
        assertEquals(1, state.framesCaptured)
        assertEquals(1f / 3f, state.progress, 0.001f)
        state = reduce(
            state,
            HdrCaptureEvent.FrameCaptured(),
            HdrCaptureEvent.FrameCaptured(),
            HdrCaptureEvent.Complete,
        )
        assertEquals(HdrCapturePhase.COMPLETE, state.phase)
        assertEquals(3, state.framesCaptured)
        assertEquals(1f, state.progress, 0.001f)
        assertFalse(state.progressVisible)
        assertFalse(state.active)
    }

    @Test
    fun cancelAndBackgroundHideProgressAndIgnoreStaleEvents() {
        val started = reduce(
            HdrCaptureUiState(),
            HdrCaptureEvent.Start(3L),
            HdrCaptureEvent.Prepared,
            HdrCaptureEvent.FrameCaptured(),
        )
        val cancelled = reduce(
            started,
            HdrCaptureEvent.Cancel,
            HdrCaptureEvent.FrameCaptured(),
            HdrCaptureEvent.Complete,
        )
        assertEquals(HdrCapturePhase.CANCELLED, cancelled.phase)
        assertFalse(cancelled.progressVisible)
        assertFalse(cancelled.cancelAvailable)
        assertEquals(1, cancelled.framesCaptured)

        val backgrounded = reduce(
            started,
            HdrCaptureEvent.Background,
            HdrCaptureEvent.FrameCaptured(),
        )
        assertEquals(HdrCapturePhase.BACKGROUNDED, backgrounded.phase)
        assertFalse(backgrounded.progressVisible)
        assertFalse(backgrounded.active)
        val foregrounded = HdrCaptureStateMachine.reduce(
            backgrounded,
            HdrCaptureEvent.Foreground,
        )
        assertEquals(HdrCapturePhase.IDLE, foregrounded.phase)
        assertEquals(0, foregrounded.framesCaptured)
    }

    @Test
    fun incompleteCompleteIsIgnoredAndTimeoutFails() {
        val started = reduce(
            HdrCaptureUiState(),
            HdrCaptureEvent.Start(4L),
            HdrCaptureEvent.Prepared,
            HdrCaptureEvent.FrameCaptured(),
        )
        val incomplete = HdrCaptureStateMachine.reduce(
            started,
            HdrCaptureEvent.Complete,
        )
        assertEquals(HdrCapturePhase.CAPTURING, incomplete.phase)
        assertEquals(1, incomplete.framesCaptured)
        val timedOut = HdrCaptureStateMachine.reduce(
            started,
            HdrCaptureEvent.Timeout,
        )
        assertEquals(HdrCapturePhase.FAILED, timedOut.phase)
        assertEquals("timeout", timedOut.errorMessage)
        assertFalse(timedOut.progressVisible)
    }
}
