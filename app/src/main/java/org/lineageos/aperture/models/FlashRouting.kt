/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.lineageos.aperture.ext.next

/**
 * Pure flash ownership and capability decisions shared by the ViewModel.
 */
object FlashRouting {
    fun isHighSpeedOwner(
        mode: CameraMode,
        hasSession: Boolean,
        recordingSlowMotion: Boolean,
    ): Boolean = mode == CameraMode.SLOW_MOTION ||
        hasSession ||
        recordingSlowMotion

    fun effectiveFlashMode(
        requestedMode: FlashMode,
        supportedModes: Set<FlashMode>,
        hasManualControls: Boolean,
        forceTorch: Boolean,
        mode: CameraMode,
        cameraSupportsTorch: Boolean,
    ): FlashMode {
        if (hasManualControls) {
            return FlashMode.OFF
        }

        val modeSupported = requestedMode.takeIf { it in supportedModes } ?: FlashMode.OFF
        val shouldForceTorch = forceTorch &&
            mode == CameraMode.PHOTO &&
            cameraSupportsTorch

        return if (shouldForceTorch) FlashMode.TORCH else modeSupported
    }

    fun shouldSuppressTorchFailure(
        desiredTorch: Boolean,
        applied: Boolean,
        sessionStillActive: Boolean,
        latestFlashIsTorch: Boolean,
    ): Boolean = desiredTorch &&
        !applied &&
        sessionStillActive &&
        latestFlashIsTorch

    fun nextSupportedMode(
        supportedModes: Set<FlashMode>,
        current: FlashMode,
    ): FlashMode? = supportedModes.toList().next(current)

    fun adjacentModes(
        modes: List<CameraMode>,
        source: CameraMode,
    ): List<CameraMode> {
        val index = modes.indexOf(source)
        if (index < 0) {
            return emptyList()
        }
        return listOfNotNull(
            modes.getOrNull(index - 1),
            modes.getOrNull(index + 1),
        )
    }
}
