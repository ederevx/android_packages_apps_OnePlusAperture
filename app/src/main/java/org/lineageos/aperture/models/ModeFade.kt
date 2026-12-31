/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Timing shared by the camera mode fade transitions.
 *
 * The outgoing mode UI hides faster than the incoming one is revealed, so a mode switch
 * reads as a dismiss followed by a reveal.
 */
object ModeFade {
    /** Duration of the outgoing mode UI fade out. */
    const val FADE_OUT_DURATION_MS = 120L

    /** Duration of the incoming mode UI and freshly bound preview fade in. */
    const val FADE_IN_DURATION_MS = 200L
}

/**
 * Sequencer for the camera mode chrome fade.
 *
 * A mode switch fades the outgoing chrome out, applies the incoming mode content while the
 * chrome is fully transparent and fades the chrome back in. Requests raised while a
 * transition is running are folded into the running transition: only the pending content is
 * replaced and the chrome always ends up fully opaque.
 */
class ModeFadeSequencer {
    enum class Phase {
        IDLE,
        FADING_OUT,
        FADING_IN,
    }

    var phase = Phase.IDLE
        private set

    /**
     * Request a fade out.
     *
     * @return true when the caller must start the fade out animator, false when a fade out is
     * already running and only the pending content has to be replaced.
     */
    fun requestFadeOut(): Boolean = when (phase) {
        Phase.FADING_OUT -> false

        Phase.IDLE,
        Phase.FADING_IN -> {
            phase = Phase.FADING_OUT
            true
        }
    }

    /**
     * Report that the fade out completed.
     *
     * @return true when the caller must apply the pending content and fade back in.
     */
    fun onFadedOut(): Boolean {
        if (phase != Phase.FADING_OUT) {
            return false
        }
        phase = Phase.FADING_IN
        return true
    }

    /** Report that the fade in completed. */
    fun onFadedIn() {
        if (phase == Phase.FADING_IN) {
            phase = Phase.IDLE
        }
    }

    /** Drop any running transition, the caller restores full opacity itself. */
    fun abort() {
        phase = Phase.IDLE
    }
}
