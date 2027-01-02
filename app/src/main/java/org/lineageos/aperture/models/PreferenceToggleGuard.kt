/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks a toolbar preference toggle until the observer that owns its configuration rebuild
 * finishes. A superseded observer cannot clear a newer toggle.
 */
class PreferenceToggleGuard {
    private var generation = 0L
    private val _inFlight = MutableStateFlow(false)

    val inFlight: StateFlow<Boolean> = _inFlight.asStateFlow()

    val isInFlight: Boolean
        get() = _inFlight.value

    fun beginToggle(): Long {
        generation++
        _inFlight.value = true
        return generation
    }

    fun captureGeneration(): Long = generation

    fun completeObserver(observerGeneration: Long) {
        if (PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = observerGeneration,
                activeGeneration = generation,
            )
        ) {
            _inFlight.value = false
        }
    }
}
