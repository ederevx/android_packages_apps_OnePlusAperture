/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models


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
    }
}
