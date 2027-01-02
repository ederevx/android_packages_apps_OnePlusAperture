/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Decisions for reconciling persisted camera preferences with the active configuration.
 */
internal object PreferenceReconciliationPolicy {
    fun canApply(
        cameraState: CameraState,
        stopping: Boolean,
        slowMotionRecording: Boolean,
        cameraMode: CameraMode?,
    ): Boolean = cameraState == CameraState.IDLE &&
            !stopping &&
            !slowMotionRecording &&
            cameraMode != null &&
            cameraMode != CameraMode.SLOW_MOTION

    fun shouldClearToggleGuard(
        observerGeneration: Long,
        activeGeneration: Long,
    ): Boolean = observerGeneration == activeGeneration
}
