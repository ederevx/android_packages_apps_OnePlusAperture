/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeFadeTest {
    @Test
    fun incomingModeRevealsSlowerThanOutgoingHides() {
        assertTrue(ModeFade.FADE_OUT_DURATION_MS > 0L)
        assertTrue(ModeFade.FADE_IN_DURATION_MS > ModeFade.FADE_OUT_DURATION_MS)
    }

    @Test
    fun firstRequestStartsFadeOut() {
        val sequencer = ModeFadeSequencer()
        assertEquals(ModeFadeSequencer.Phase.IDLE, sequencer.phase)
        assertTrue(sequencer.requestFadeOut())
        assertEquals(ModeFadeSequencer.Phase.FADING_OUT, sequencer.phase)
    }

    @Test
    fun repeatedRequestsKeepRunningFadeOut() {
        val sequencer = ModeFadeSequencer()
        assertTrue(sequencer.requestFadeOut())
        assertFalse(sequencer.requestFadeOut())
        assertFalse(sequencer.requestFadeOut())
        assertEquals(ModeFadeSequencer.Phase.FADING_OUT, sequencer.phase)
    }

    @Test
    fun contentIsAppliedOncePerFadeOut() {
        val sequencer = ModeFadeSequencer()
        sequencer.requestFadeOut()
        assertTrue(sequencer.onFadedOut())
        assertEquals(ModeFadeSequencer.Phase.FADING_IN, sequencer.phase)
        assertFalse(sequencer.onFadedOut())
        assertEquals(ModeFadeSequencer.Phase.FADING_IN, sequencer.phase)
    }

    @Test
    fun requestDuringFadeInRestartsFadeOut() {
        val sequencer = ModeFadeSequencer()
        sequencer.requestFadeOut()
        sequencer.onFadedOut()
        assertTrue(sequencer.requestFadeOut())
        assertEquals(ModeFadeSequencer.Phase.FADING_OUT, sequencer.phase)
    }

    @Test
    fun completedTransitionIsIdle() {
        val sequencer = ModeFadeSequencer()
        sequencer.requestFadeOut()
        sequencer.onFadedOut()
        sequencer.onFadedIn()
        assertEquals(ModeFadeSequencer.Phase.IDLE, sequencer.phase)
        assertFalse(sequencer.onFadedOut())
    }

    @Test
    fun abortStopsPendingTransition() {
        val sequencer = ModeFadeSequencer()
        sequencer.requestFadeOut()
        sequencer.abort()
        assertEquals(ModeFadeSequencer.Phase.IDLE, sequencer.phase)
        assertFalse(sequencer.onFadedOut())
    }

    @Test
    fun fadeInWithoutFadeOutIsIgnored() {
        val sequencer = ModeFadeSequencer()
        sequencer.onFadedIn()
        assertEquals(ModeFadeSequencer.Phase.IDLE, sequencer.phase)
    }
}
