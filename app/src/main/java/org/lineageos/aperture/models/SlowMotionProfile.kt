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

    val playbackFactor: Int
        get() = SlowMotionCatalog.playbackFactor(captureFrameRate)

    init {
        require(SlowMotionCatalog.acceptsRange(frameRateRange.lower, frameRateRange.upper))
    }
}
