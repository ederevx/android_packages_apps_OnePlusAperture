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

    /**
     * The repeating request the manual controls are applied to.
     */
    enum class RepeatingTarget {
        /**
         * The ordinary preview binding: the exposure is capped to the preview
         * frame budget so the viewfinder keeps streaming.
         */
        ORDINARY_PREVIEW,

        /**
         * The dedicated manual still session: the sensor latches exposure and
         * frame length at every SOF, so a short exposure here preempts the long
         * still integration. This request must carry the authoritative
         * exposure.
         */
        MANUAL_SESSION,
    }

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

    /**
     * Controls to apply to the repeating request of the dedicated manual still
     * session, for [controls] captured with the authoritative [exposure].
     */
    fun manualSessionControls(
        controls: ManualControls,
        exposure: ManualControls.Exposure,
    ): ManualControls = controls.copy(exposure = exposure)

    /**
     * Controls that end up on the repeating request [target] of the current
     * binding.
     */
    fun repeatingControls(
        controls: ManualControls?,
        previewExposureLimitNs: Long?,
        target: RepeatingTarget,
    ): ManualControls? = when (target) {
        RepeatingTarget.ORDINARY_PREVIEW ->
            resolve(controls, previewExposureLimitNs).repeating

        // Authoritative: projection here is exactly the bug this fixes.
        RepeatingTarget.MANUAL_SESSION -> controls
    }
}
