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
    val focusDistance: Float? = null,
) {
    init {
        require(
            exposure != null ||
                    whiteBalance != null ||
                    focusDistance != null
        )
        require(
            focusDistance == null ||
                    (focusDistance.isFinite() && focusDistance >= 0f)
        )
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
            // Pro shutter limits in Camera2 nanoseconds.
            private const val MIN_EXPOSURE_TIME_NS =
                1_000_000_000L / 16_000L
            private const val MAX_EXPOSURE_TIME_NS =
                30L * 1_000_000_000L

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

                val lowerExposure = maxOf(exposure.first, MIN_EXPOSURE_TIME_NS)
                val upperExposure = minOf(
                    exposure.last,
                    maxDuration,
                    MAX_EXPOSURE_TIME_NS,
                )
                if (lowerExposure > upperExposure) {
                    return null
                }

                return ExposureLimits(
                    sensitivity = sensitivity,
                    exposureTimeNs = lowerExposure..upperExposure,
                    maxFrameDurationNs = maxDuration,
                )
            }
        }
    }

    data class FocusLimits(
        val maxDiopters: Float,
    ) {
        init {
            require(maxDiopters.isFinite() && maxDiopters > 0f)
        }

        fun contains(distance: Float): Boolean =
            distance.isFinite() && distance in 0f..maxDiopters

        fun valueAt(position: Float): Float {
            require(position.isFinite())
            return position.coerceIn(0f, 1f) * maxDiopters
        }

        fun positionOf(distance: Float): Float {
            require(contains(distance))
            return distance / maxDiopters
        }

        companion object {
            fun fromCamera(
                isBackFacing: Boolean,
                hasManualSensorCapability: Boolean,
                supportsAfOff: Boolean,
                hasRequiredRequestKeys: Boolean,
                isCalibrated: Boolean,
                minimumFocusDistance: Float?,
            ): FocusLimits? {
                if (!isBackFacing ||
                    !hasManualSensorCapability ||
                    !supportsAfOff ||
                    !hasRequiredRequestKeys ||
                    !isCalibrated
                ) {
                    return null
                }

                val distance = minimumFocusDistance ?: return null
                return if (distance.isFinite() && distance > 0f) {
                    FocusLimits(distance)
                } else {
                    null
                }
            }
        }
    }

    data class Limits(
        val exposure: ExposureLimits?,
        val whiteBalances: List<WhiteBalance>,
        val focus: FocusLimits? = null,
    ) {
        fun contains(controls: ManualControls): Boolean =
            (controls.exposure == null ||
                    exposure?.contains(controls.exposure) == true) &&
                    (controls.whiteBalance == null ||
                            controls.whiteBalance in whiteBalances) &&
                    (controls.focusDistance == null ||
                            focus?.contains(controls.focusDistance) == true)
    }

    companion object {
        fun create(
            exposure: Exposure?,
            whiteBalance: WhiteBalance?,
            focusDistance: Float? = null,
        ): ManualControls? =
            if (exposure == null &&
                whiteBalance == null &&
                focusDistance == null
            ) {
                null
            } else {
                ManualControls(exposure, whiteBalance, focusDistance)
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
                focusDistance = controls.focusDistance?.takeIf {
                    limits.focus?.contains(it) == true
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
