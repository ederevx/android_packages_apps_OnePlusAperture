/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SlowMotionOptionsTest {
    private data class Profile(
        val quality: String,
        val fps: Int,
    )

    @Test
    fun emptyProfilesHaveNoNextSelection() {
        assertNull(
            SlowMotionOptions.nextProfile<Profile, String>(
                emptyList(),
                Profile("HD", 120),
            ) { it.quality }
        )
    }

    @Test
    fun singleProfileCannotCycle() {
        val hd = Profile("HD", 120)
        assertNull(
            SlowMotionOptions.nextProfile(listOf(hd), hd) { it.quality }
        )
    }

    @Test
    fun duplicateQualityDoesNotEnableCycling() {
        val hd = Profile("HD", 120)
        assertNull(
            SlowMotionOptions.nextProfile(
                listOf(hd, hd.copy()),
                hd,
            ) { it.quality }
        )
    }

    @Test
    fun missingCurrentProfileCannotCycle() {
        val fhd = Profile("FHD", 120)
        val hd = Profile("HD", 120)
        assertNull(
            SlowMotionOptions.nextProfile(
                listOf(fhd, hd),
                Profile("SD", 120),
            ) { it.quality }
        )
    }

    @Test
    fun qualityCyclesOnlyWithinTheCurrentCaptureRate() {
        val fhd = Profile("FHD", 120)
        val hd = Profile("HD", 120)
        val otherRate = Profile("HD", 240)
        val profiles = listOf(fhd, hd, otherRate)

        assertEquals(
            hd,
            SlowMotionOptions.nextProfile(
                profiles.filter { it.fps == fhd.fps },
                fhd,
            ) { it.quality }
        )
        assertEquals(
            fhd,
            SlowMotionOptions.nextProfile(
                profiles.filter { it.fps == hd.fps },
                hd,
            ) { it.quality }
        )
    }

    @Test
    fun frameRateCyclesOnlyWithinTheCurrentQuality() {
        val hd120 = Profile("HD", 120)
        val hd240 = Profile("HD", 240)
        val fhd120 = Profile("FHD", 120)
        val profiles = listOf(hd120, hd240, fhd120)

        assertEquals(
            hd240,
            SlowMotionOptions.nextProfile(
                profiles.filter { it.quality == hd120.quality },
                hd120,
            ) { it.fps }
        )
        assertEquals(
            hd120,
            SlowMotionOptions.nextProfile(
                profiles.filter { it.quality == hd240.quality },
                hd240,
            ) { it.fps }
        )
    }

    @Test
    fun singleFixedRateCannotCycle() {
        val hd = Profile("HD", 120)
        val hdCopy = Profile("HD", 120)
        assertNull(
            SlowMotionOptions.nextProfile(listOf(hd, hdCopy), hd) { it.fps }
        )
    }

    @Test
    fun selectionPreservesPreferredOrdering() {
        val fhd = Profile("FHD", 120)
        val hd = Profile("HD", 120)
        val profiles = listOf(fhd, hd)

        assertEquals(
            hd,
            SlowMotionOptions.nextProfile(profiles, fhd) { it.quality }
        )
        assertEquals(
            fhd,
            SlowMotionOptions.nextProfile(profiles, hd) { it.quality }
        )
    }

    @Test
    fun ordinaryVideoConfigurationCannotMatchSlowMotionSession() {
        assertEquals(
            false,
            SlowMotionOptions.matchesSession(
                mode = CameraMode.VIDEO,
                requestedProfile = "HD",
                boundProfile = "HD",
                bindingRevision = 1L,
                requestConfigurationRevision = 1L,
                requestConfigurationMatches = true,
                requestCameraMatches = true,
            ),
        )
    }

    @Test
    fun staleBindingRevisionHasNoActiveSession() {
        assertEquals(
            false,
            SlowMotionOptions.matchesSession(
                mode = CameraMode.SLOW_MOTION,
                requestedProfile = null,
                boundProfile = "HD",
                bindingRevision = 1L,
                requestConfigurationRevision = 2L,
                requestConfigurationMatches = true,
                requestCameraMatches = true,
            ),
        )
    }

    @Test
    fun differentConfigurationObjectCannotMatchOldBinding() {
        assertEquals(
            false,
            SlowMotionOptions.matchesSession(
                mode = CameraMode.SLOW_MOTION,
                requestedProfile = "HD",
                boundProfile = "HD",
                bindingRevision = 1L,
                requestConfigurationRevision = 1L,
                requestConfigurationMatches = false,
                requestCameraMatches = true,
            ),
        )
    }

    @Test
    fun requestedProfileMustMatchBoundProfile() {
        assertEquals(
            true,
            SlowMotionOptions.matchesSession(
                mode = CameraMode.SLOW_MOTION,
                requestedProfile = "HD",
                boundProfile = "HD",
                bindingRevision = 1L,
                requestConfigurationRevision = 1L,
                requestConfigurationMatches = true,
                requestCameraMatches = true,
            ),
        )
        assertEquals(
            false,
            SlowMotionOptions.matchesSession(
                mode = CameraMode.SLOW_MOTION,
                requestedProfile = "FHD",
                boundProfile = "HD",
                bindingRevision = 1L,
                requestConfigurationRevision = 1L,
                requestConfigurationMatches = true,
                requestCameraMatches = true,
            ),
        )
    }

    @Test
    fun pendingBindingHidesBothControls() {
        val availability = SlowMotionOptions.toolbarAvailability(
            activeSession = false,
            editable = false,
            qualityChoiceCount = 0,
            frameRateChoiceCount = 0,
        )
        assertEquals(false, availability.active)
        assertEquals(true, availability.binding)
        assertEquals(false, availability.qualityEnabled)
        assertEquals(false, availability.frameRateEnabled)
    }

    @Test
    fun singleValidatedProfileDisplaysBothControlsDisabled() {
        val availability = SlowMotionOptions.toolbarAvailability(
            activeSession = true,
            editable = true,
            qualityChoiceCount = 1,
            frameRateChoiceCount = 1,
        )
        assertEquals(true, availability.active)
        assertEquals(false, availability.binding)
        assertEquals(false, availability.qualityEnabled)
        assertEquals(false, availability.frameRateEnabled)
    }

    @Test
    fun recordingAndStoppingDisableProfileSelection() {
        val recording = SlowMotionOptions.toolbarAvailability(
            activeSession = true,
            editable = false,
            qualityChoiceCount = 2,
            frameRateChoiceCount = 2,
        )
        assertEquals(false, recording.qualityEnabled)
        assertEquals(false, recording.frameRateEnabled)

        val stopping = SlowMotionOptions.toolbarAvailability(
            activeSession = true,
            editable = false,
            qualityChoiceCount = 2,
            frameRateChoiceCount = 2,
        )
        assertEquals(false, stopping.qualityEnabled)
        assertEquals(false, stopping.frameRateEnabled)
    }
}
