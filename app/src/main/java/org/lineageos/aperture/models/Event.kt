/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import java.io.ByteArrayOutputStream

/**
 * A generic event, emitted by the VM, handled by the activity.
 * Consider those as one-shot events, so they shouldn't be handled more than once per emission.
 */
sealed interface Event {
    /**
     * No camera is available on the device, the app should close.
     */
    data object NoCamera : Event

    /**
     * Show the force torch introduction.
     */
    data object ShowForceTorchHelp : Event

    /**
     * Start the flip camera button animation.
     */
    data object FlipCameraAnimation : Event

    /**
     * The session has cleared all overrides and requested automatic settings.
     */
    data class ManualControlsError(
        val persistent: Boolean,
    ) : Event

    /**
     * Show a camera configuration failure.
     */
    data object CameraConfigurationError : Event

    /**
     * Slow-motion video was saved successfully.
     */
    data class SlowMotionCaptured(
        val uri: Uri,
    ) : Event

    /**
     * Vendor HDR photo was saved successfully.
     */
    data class HdrPhotoSaved(
        val uri: Uri,
    ) : Event

    /**
     * Vendor HDR photo capture or processing failed.
     */
    data class HdrPhotoError(
        val reason: String,
    ) : Event

    /**
     * Slow motion is unavailable or its recording failed.
     */
    data object SlowMotionError : Event

    /**
     * Photo capture event.
     */
    sealed interface PhotoCaptureStatus : Event {
        data object CaptureStarted : PhotoCaptureStatus

        data class ImageSaved(
            val output: ImageCapture.OutputFileResults,
            val photoOutputStream: ByteArrayOutputStream?,
        ) : PhotoCaptureStatus

        data class Error(
            val exception: ImageCaptureException,
        ) : PhotoCaptureStatus
    }
}
