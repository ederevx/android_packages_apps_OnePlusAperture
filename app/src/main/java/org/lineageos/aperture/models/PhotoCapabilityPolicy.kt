/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import androidx.camera.extensions.ExtensionMode

/**
 * Capability and output format policy for ordinary photo capture.
 */
internal object PhotoCapabilityPolicy {
    fun extensionMode(
        requested: Int,
        supported: Set<Int>,
        isPro: Boolean,
    ): Int = when {
        isPro -> ExtensionMode.NONE
        requested in supported -> requested
        else -> ExtensionMode.NONE
    }

    fun photoOutputFormat(
        isPro: Boolean,
        inSingleCapture: Boolean,
        enableRawImageCapture: Boolean,
        disableJpegWithRaw: Boolean,
        usePhotoJpegUltraHdr: Boolean,
        extensionMode: Int,
        supported: Set<PhotoOutputFormat>,
    ): PhotoOutputFormat = when {
        isPro || inSingleCapture -> PhotoOutputFormat.JPEG

        enableRawImageCapture &&
            disableJpegWithRaw &&
            PhotoOutputFormat.RAW in supported -> PhotoOutputFormat.RAW

        enableRawImageCapture &&
            PhotoOutputFormat.RAW_JPEG in supported -> PhotoOutputFormat.RAW_JPEG

        usePhotoJpegUltraHdr &&
            extensionMode == ExtensionMode.NONE &&
            PhotoOutputFormat.JPEG_ULTRA_HDR in supported ->
            PhotoOutputFormat.JPEG_ULTRA_HDR

        else -> PhotoOutputFormat.JPEG
    }

    fun shouldShowUltraHdrShortcut(
        cameraMode: CameraMode?,
        extensionMode: Int,
        inSingleCapture: Boolean,
        photoOutputFormat: PhotoOutputFormat?,
        supportsUltraHdr: Boolean,
    ): Boolean = cameraMode == CameraMode.PHOTO &&
        !inSingleCapture &&
        extensionMode == ExtensionMode.NONE &&
        supportsUltraHdr &&
        (photoOutputFormat == PhotoOutputFormat.JPEG ||
            photoOutputFormat == PhotoOutputFormat.JPEG_ULTRA_HDR)

    fun isUltraHdrSelected(
        photoOutputFormat: PhotoOutputFormat?,
    ): Boolean = photoOutputFormat == PhotoOutputFormat.JPEG_ULTRA_HDR

    fun isHdrOnlyEffectSet(
        supportedModes: Set<Int>,
    ): Boolean = supportedModes == setOf(ExtensionMode.NONE, ExtensionMode.HDR)
}
