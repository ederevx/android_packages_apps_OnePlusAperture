/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * The capture request shape that expresses the selected exposure.
 *
 * Camera2 can only carry a manual exposure as a pair: AE_MODE_OFF requires
 * both SENSOR_SENSITIVITY and SENSOR_EXPOSURE_TIME. A half-manual selection is
 * expressed instead by keeping AE_MODE_ON and pinning one parameter through the
 * vendor ISO/exposure priority tags.
 */
internal sealed interface ManualExposureRequest {
    /** Both fields automatic: AE_MODE_ON, no sensor overrides. */
    data object Auto : ManualExposureRequest

    /** Both fields manual: AE_MODE_OFF plus the three standard sensor keys. */
    data class FullManual(
        val sensitivity: Int,
        val exposureTimeNs: Long,
    ) : ManualExposureRequest

    /** ISO manual, shutter automatic: vendor ISO priority. */
    data class IsoPriority(val sensitivity: Int) : ManualExposureRequest

    /** ISO automatic, shutter manual: vendor exposure time priority. */
    data class ExposurePriority(val exposureTimeNs: Long) : ManualExposureRequest

    companion object {
        fun of(exposure: ManualControls.Exposure?): ManualExposureRequest {
            val sensitivity = exposure?.sensitivity
            val exposureTimeNs = exposure?.exposureTimeNs

            return when {
                sensitivity != null && exposureTimeNs != null ->
                    FullManual(sensitivity, exposureTimeNs)

                sensitivity != null -> IsoPriority(sensitivity)
                exposureTimeNs != null -> ExposurePriority(exposureTimeNs)
                else -> Auto
            }
        }
    }
}
