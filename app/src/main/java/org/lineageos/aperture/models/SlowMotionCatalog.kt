/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

data class HighSpeedFormat(
    val width: Int,
    val height: Int,
    val fps: Int,
)

object SlowMotionCatalog {
    const val PLAYBACK_FRAME_RATE = 30
    const val MIN_CAPTURE_FRAME_RATE = 120

    fun playbackFactor(captureFrameRate: Int): Int =
        captureFrameRate / PLAYBACK_FRAME_RATE

    fun acceptsRange(lower: Int, upper: Int): Boolean =
        lower == upper &&
            upper >= MIN_CAPTURE_FRAME_RATE &&
            upper % PLAYBACK_FRAME_RATE == 0

    fun ordered(formats: Collection<HighSpeedFormat>): List<HighSpeedFormat> =
        formats.distinct().sortedWith(
            compareByDescending<HighSpeedFormat> { it.width * it.height }
                .thenByDescending { it.fps }
                .thenBy { it.width }
                .thenBy { it.height }
        )
}
