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
        /** null = ISO AUTO. */
        val sensitivity: Int? = null,
        /** null = SHUTTER AUTO. */
        val exposureTimeNs: Long? = null,
    ) {
        init {
            require(sensitivity != null || exposureTimeNs != null)
            require(sensitivity == null || sensitivity > 0)
            require(exposureTimeNs == null || exposureTimeNs > 0L)
        }
    }

    data class ExposureLimits(
        val sensitivity: IntRange,
        val exposureTimeNs: LongRange,
        val maxFrameDurationNs: Long,
        /**
         * Longest exposure that still fits an ordinary preview frame, or null
         * when the camera does not advertise a usable frame period.
         */
        val previewExposureTimeNs: Long? = null,
        val vendorIsoExpPriority: VendorIsoExpPriority? = null,
    ) {
        /**
         * ISO range the vendor ISO/exposure priority path advertises. The path
         * runs AE with one fixed parameter, which is the only way Camera2 can
         * express a half-manual exposure.
         */
        data class VendorIsoExpPriority(
            val isoRange: IntRange,
            /**
             * Longest exposure used on this path. With AE still driving the
             * sensor, a multi-second exposure priority request freezes the
             * legacy HAL sensor and the camera never recovers.
             */
            val maxExposureTimeNs: Long,
        )

        /** True when ISO and shutter can be manual independently. */
        val supportsIndependentExposure: Boolean
            get() = vendorIsoExpPriority != null

        fun contains(exposure: Exposure): Boolean {
            val iso = exposure.sensitivity
            val time = exposure.exposureTimeNs

            if (iso != null && iso !in sensitivity) {
                return false
            }
            if (time != null && (time !in exposureTimeNs || time > maxFrameDurationNs)) {
                return false
            }
            if (iso != null && time != null) {
                return true
            }

            val vendor = vendorIsoExpPriority ?: return false
            return when {
                iso != null -> iso in vendor.isoRange
                time != null -> time <= vendor.maxExposureTimeNs
                else -> false
            }
        }

        companion object {
            // Pro shutter limits in Camera2 nanoseconds.
            private const val MIN_EXPOSURE_TIME_NS =
                1_000_000_000L / 16_000L
            private const val MAX_EXPOSURE_TIME_NS =
                30L * 1_000_000_000L

            fun fromCamera(
                hasManualSensorCapability: Boolean,
                supportsAeOff: Boolean,
                hasRequiredRequestKeys: Boolean,
                sensitivityRange: IntRange?,
                exposureTimeRange: LongRange?,
                maxFrameDurationNs: Long?,
                framePeriodNs: Long?,
                vendorIsoRange: IntRange? = null,
            ): ExposureLimits? {
                if (!hasManualSensorCapability ||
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

                val previewBudget = framePeriodNs
                    ?.let { minOf(it, upperExposure, maxDuration) }
                    ?.takeIf { it >= lowerExposure }

                return ExposureLimits(
                    sensitivity = sensitivity,
                    exposureTimeNs = lowerExposure..upperExposure,
                    maxFrameDurationNs = maxDuration,
                    previewExposureTimeNs = previewBudget,
                    vendorIsoExpPriority = vendorIsoRange
                        ?.let { range ->
                            maxOf(range.first, sensitivity.first)..
                                    minOf(range.last, sensitivity.last)
                        }
                        ?.takeIf { it.first <= it.last }
                        ?.let { isoRange ->
                            previewBudget?.let {
                                VendorIsoExpPriority(
                                    isoRange = isoRange,
                                    maxExposureTimeNs = it,
                                )
                            }
                        },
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
