/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

object VideoFrameRateSupport {
    private const val NANOS_PER_SECOND = 1_000_000_000L
    // HALs round 1/fps up by up to a nanosecond.
    private const val DURATION_TOLERANCE_NANOS = 1L

    fun filter(
        frameRates: Set<FrameRate>,
        minFrameDurationNanos: Long?,
    ): Set<FrameRate> = frameRates.filterTo(linkedSetOf()) { frameRate ->
        minFrameDurationNanos == null ||
            minFrameDurationNanos <=
            NANOS_PER_SECOND / frameRate.value + DURATION_TOLERANCE_NANOS
    }
}
