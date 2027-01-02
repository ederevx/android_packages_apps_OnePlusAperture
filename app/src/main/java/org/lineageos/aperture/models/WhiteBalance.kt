/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.hardware.camera2.CameraMetadata

enum class WhiteBalance(
    val camera2Mode: Int,
) {
    INCANDESCENT(CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT),
    FLUORESCENT(CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT),
    WARM_FLUORESCENT(CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT),
    DAYLIGHT(CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
    CLOUDY_DAYLIGHT(CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
    TWILIGHT(CameraMetadata.CONTROL_AWB_MODE_TWILIGHT),
    SHADE(CameraMetadata.CONTROL_AWB_MODE_SHADE);

    companion object {
        fun supported(
            availableModes: IntArray?,
            hasRequestKey: Boolean,
        ): List<WhiteBalance> {
            if (!hasRequestKey || availableModes == null ||
                CameraMetadata.CONTROL_AWB_MODE_AUTO !in availableModes
            ) {
                return emptyList()
            }

            return entries.filter { it.camera2Mode in availableModes }
        }
    }
}
