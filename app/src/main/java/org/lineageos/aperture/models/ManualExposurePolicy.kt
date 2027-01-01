/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Projects the selected manual controls onto repeating preview requests while
 * preserving the authoritative still exposure separately.
 */
internal object ManualExposurePolicy {
    fun isEligibleFacing(facing: CameraFacing): Boolean =
        facing == CameraFacing.BACK || facing == CameraFacing.FRONT

    data class Plan(
        val repeating: ManualControls?,
        val stillExposure: ManualControls.Exposure?,
    )

    fun resolve(
        controls: ManualControls?,
        previewExposureLimitNs: Long?,
    ): Plan {
        val exposure = controls?.exposure
            ?: return Plan(controls, null)

        if (previewExposureLimitNs != null &&
            exposure.exposureTimeNs <= previewExposureLimitNs
        ) {
            return Plan(controls, null)
        }

        val repeatingExposure = previewExposureLimitNs?.let {
            exposure.copy(exposureTimeNs = it)
        }

        return Plan(
            repeating = ManualControls.create(
                exposure = repeatingExposure,
                whiteBalance = controls.whiteBalance,
                focusDistance = controls.focusDistance,
            ),
            stillExposure = exposure,
        )
    }
}
