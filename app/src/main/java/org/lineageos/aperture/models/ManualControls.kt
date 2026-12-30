/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

data class ManualControls(
    val sensitivity: Int,
    val exposureTimeNs: Long,
) {
    data class Limits(
        val sensitivity: IntRange,
        val exposureTimeNs: LongRange,
        val maxFrameDurationNs: Long,
    ) {
        fun contains(controls: ManualControls): Boolean =
            controls.sensitivity in sensitivity &&
                    controls.exposureTimeNs in exposureTimeNs &&
                    controls.exposureTimeNs <= maxFrameDurationNs

        companion object {
            fun fromCamera(
                isBackFacing: Boolean,
                hasManualSensorCapability: Boolean,
                supportsAeOff: Boolean,
                hasRequiredRequestKeys: Boolean,
                sensitivityRange: IntRange?,
                exposureTimeRange: LongRange?,
                maxFrameDurationNs: Long?,
            ): Limits? {
                if (!isBackFacing ||
                    !hasManualSensorCapability ||
                    !supportsAeOff ||
                    !hasRequiredRequestKeys
                ) {
                    return null
                }

                val sensitivity = sensitivityRange ?: return null
                val exposure = exposureTimeRange ?: return null
                val maxDuration = maxFrameDurationNs ?: return null

                if (sensitivity.first <= 0 || sensitivity.first > sensitivity.last ||
                    exposure.first <= 0L
                ) {
                    return null
                }

                val upperExposure = minOf(exposure.last, maxDuration)
                if (exposure.first > upperExposure) {
                    return null
                }

                return Limits(
                    sensitivity = sensitivity,
                    exposureTimeNs = exposure.first..upperExposure,
                    maxFrameDurationNs = maxDuration,
                )
            }
        }
    }

    companion object {
        fun reconcile(
            previousCameraId: String?,
            newCameraId: String,
            controls: ManualControls?,
            limits: Limits?,
        ): ManualControls? {
            if (controls == null || previousCameraId != newCameraId || limits == null) {
                return null
            }

            return controls.takeIf { limits.contains(it) }
        }

        fun midpointOf(range: LongRange): Long {
            if (range.first == range.last) {
                return range.first
            }

            return exp((ln(range.first.toDouble()) + ln(range.last.toDouble())) / 2.0)
                .roundToLong()
                .coerceIn(range)
        }

        fun valueAt(
            position: Float,
            range: LongRange,
        ): Long {
            if (range.first == range.last) {
                return range.first
            }

            val lower = ln(range.first.toDouble())
            val upper = ln(range.last.toDouble())

            return exp(
                lower + (upper - lower) * position.coerceIn(0f, 1f)
            ).roundToLong().coerceIn(range)
        }

        fun positionOf(
            value: Long,
            range: LongRange,
        ): Float {
            if (range.first == range.last) {
                return 0f
            }

            val lower = ln(range.first.toDouble())
            val upper = ln(range.last.toDouble())

            return (
                (ln(value.coerceIn(range).toDouble()) - lower) /
                        (upper - lower)
            ).toFloat().coerceIn(0f, 1f)
        }
    }
}
