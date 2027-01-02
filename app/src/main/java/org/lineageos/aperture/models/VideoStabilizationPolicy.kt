/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.hardware.camera2.CameraMetadata

/**
 * Capability and request policy for standard Camera2 video stabilization.
 */
internal object VideoStabilizationPolicy {
    fun supportedModes(
        hasRequestKey: Boolean,
        advertisedModes: IntArray?,
        supportsPreviewApi: Boolean,
    ): List<VideoStabilizationMode> = buildList {
        add(VideoStabilizationMode.OFF)

        if (!hasRequestKey) {
            return@buildList
        }

        val modes = advertisedModes ?: return@buildList

        if (CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON in modes) {
            add(VideoStabilizationMode.ON)
        }

        if (supportsPreviewApi &&
            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in modes
        ) {
            add(VideoStabilizationMode.ON_PREVIEW)
        }
    }

    fun preferredMode(
        supportedModes: Collection<VideoStabilizationMode>,
    ): VideoStabilizationMode? = when {
        VideoStabilizationMode.ON_PREVIEW in supportedModes ->
            VideoStabilizationMode.ON_PREVIEW

        VideoStabilizationMode.ON in supportedModes ->
            VideoStabilizationMode.ON

        else -> null
    }

    fun supports(
        supportedModes: Collection<VideoStabilizationMode>,
    ): Boolean = preferredMode(supportedModes) != null

    fun resolve(
        ordinaryVideo: Boolean,
        enabled: Boolean,
        supportedModes: Collection<VideoStabilizationMode>,
    ): VideoStabilizationMode? {
        if (!ordinaryVideo) {
            return null
        }

        val preferred = preferredMode(supportedModes) ?: return null

        return if (enabled) preferred else VideoStabilizationMode.OFF
    }
}
