/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.util.Range
import android.util.Size
import androidx.camera.video.Quality

/**
 * Slow-motion recording profile.
 *
 * @param quality The [Quality] of the recording
 * @param size The recording size
 * @param frameRateRange The capture frame rate range
 */
data class SlowMotionProfile(
    val quality: Quality,
    val size: Size,
    val frameRateRange: Range<Int>,
) {
    val captureFrameRate: Int
        get() = frameRateRange.upper

    init {
        require(frameRateRange.lower == frameRateRange.upper)
        require(frameRateRange.upper == CAPTURE_FRAME_RATE)
    }

    companion object {
        // Slow motion requires a fixed 120 fps capture stream for quarter-speed playback.
        private const val CAPTURE_FRAME_RATE = 120
        private val FIXED_120_FPS_RANGE = Range(
            CAPTURE_FRAME_RATE,
            CAPTURE_FRAME_RATE,
        )

        val PREFERRED_PROFILES = listOf(
            SlowMotionProfile(Quality.FHD, Size(1920, 1080), FIXED_120_FPS_RANGE),
            SlowMotionProfile(Quality.HD, Size(1280, 720), FIXED_120_FPS_RANGE),
        )
    }
}
