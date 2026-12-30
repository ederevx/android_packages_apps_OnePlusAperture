/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

data class ManualControls(
    val exposure: Exposure?,
    val whiteBalance: WhiteBalance?,
) {
    init {
        require(exposure != null || whiteBalance != null)
    }

    data class Exposure(
        val sensitivity: Int,
        val exposureTimeNs: Long,
    )

    data class ExposureLimits(
        val sensitivity: IntRange,
        val exposureTimeNs: LongRange,
        val maxFrameDurationNs: Long,
    ) {
        fun contains(exposure: Exposure): Boolean =
            exposure.sensitivity in sensitivity &&
                    exposure.exposureTimeNs in exposureTimeNs &&
                    exposure.exposureTimeNs <= maxFrameDurationNs

        companion object {
            fun fromCamera(
                isBackFacing: Boolean,
                hasManualSensorCapability: Boolean,
                supportsAeOff: Boolean,
                hasRequiredRequestKeys: Boolean,
                sensitivityRange: IntRange?,
                exposureTimeRange: LongRange?,
                maxFrameDurationNs: Long?,
            ): ExposureLimits? {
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

                return ExposureLimits(
                    sensitivity = sensitivity,
                    exposureTimeNs = exposure.first..upperExposure,
                    maxFrameDurationNs = maxDuration,
                )
            }
        }
    }

    data class Limits(
        val exposure: ExposureLimits?,
        val whiteBalances: List<WhiteBalance>,
    ) {
        fun contains(controls: ManualControls): Boolean =
            (controls.exposure == null ||
                    exposure?.contains(controls.exposure) == true) &&
                    (controls.whiteBalance == null ||
                            controls.whiteBalance in whiteBalances)
    }

    companion object {
        fun create(
            exposure: Exposure?,
            whiteBalance: WhiteBalance?,
        ): ManualControls? =
            if (exposure == null && whiteBalance == null) {
                null
            } else {
                ManualControls(exposure, whiteBalance)
            }

        fun reconcile(
            previousCameraId: String?,
            newCameraId: String,
            controls: ManualControls?,
            limits: Limits?,
        ): ManualControls? {
            if (controls == null || previousCameraId != newCameraId || limits == null) {
                return null
            }

            return create(
                exposure = controls.exposure?.takeIf {
                    limits.exposure?.contains(it) == true
                },
                whiteBalance = controls.whiteBalance?.takeIf {
                    it in limits.whiteBalances
                },
            )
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
