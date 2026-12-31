/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.lineageos.aperture.ext.next

object SlowMotionOptions {
    data class ToolbarAvailability(
        val active: Boolean,
        val qualityEnabled: Boolean,
        val frameRateEnabled: Boolean,
        val binding: Boolean,
    )

    fun matchesSession(
        mode: CameraMode?,
        requestedProfile: Any?,
        boundProfile: Any?,
        bindingRevision: Long?,
        requestConfigurationRevision: Long?,
        requestConfigurationMatches: Boolean,
        requestCameraMatches: Boolean,
    ): Boolean {
        if (mode != CameraMode.SLOW_MOTION || bindingRevision == null) {
            return false
        }
        if (requestConfigurationRevision != bindingRevision) {
            return false
        }
        if (!requestConfigurationMatches || !requestCameraMatches) {
            return false
        }
        return requestedProfile == null || requestedProfile == boundProfile
    }

    fun toolbarAvailability(
        activeSession: Boolean,
        editable: Boolean,
        qualityChoiceCount: Int,
        frameRateChoiceCount: Int,
    ): ToolbarAvailability {
        if (!activeSession) {
            return ToolbarAvailability(
                active = false,
                qualityEnabled = false,
                frameRateEnabled = false,
                binding = true,
            )
        }
        return ToolbarAvailability(
            active = true,
            qualityEnabled = editable && qualityChoiceCount > 1,
            frameRateEnabled = editable && frameRateChoiceCount > 1,
            binding = false,
        )
    }

    fun <T, K> nextProfile(
        profiles: List<T>,
        current: T,
        key: (T) -> K,
    ): T? {
        if (current !in profiles) {
            return null
        }

        val choices = profiles.distinctBy(key)
        if (choices.size < 2) {
            return null
        }

        val currentChoice = choices.first { key(it) == key(current) }
        return choices.next(currentChoice)
    }
}
