/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest

/**
 * Qualcomm camera3 vendor tags (QCamera3VendorTags.h / QCamera3HWI.cpp) that
 * pin ISO or exposure time while AE keeps running.
 *
 * Vendor keys do not have a framework tag id, so they are built by name. The
 * declared type must match the HAL's tag type exactly, otherwise
 * CameraMetadataNative#set throws.
 */
internal object QcCamera3VendorTags {
    val USE_ISO_EXP_PRIORITY = CaptureRequest.Key(
        "org.codeaurora.qcamera3.iso_exp_priority.use_iso_exp_priority",
        Long::class.javaObjectType,
    )

    val SELECT_PRIORITY = CaptureRequest.Key(
        "org.codeaurora.qcamera3.iso_exp_priority.select_priority",
        Int::class.javaObjectType,
    )

    val ISO_AVAILABLE_MODES = CameraCharacteristics.Key(
        "org.codeaurora.qcamera3.iso_exp_priority.iso_available_modes",
        IntArray::class.java,
    )

    /** Video HDR mode request tag (QCamera3VendorTags: video_hdr_mode.vhdr_mode). */
    val VIDEO_HDR_MODE = CaptureRequest.Key(
        "org.codeaurora.qcamera3.video_hdr_mode.vhdr_mode",
        Int::class.javaObjectType,
    )

    const val VIDEO_HDR_MODE_OFF = 0
    const val VIDEO_HDR_MODE_ON = 1

    /** iso_available_modes starts with 0 auto and 1 deblur before ISO values. */
    const val MIN_ISO_MODE = 2

    /** select_priority value: use_iso_exp_priority carries an ISO value. */
    const val ISO_PRIORITY = 0

    /** select_priority value: use_iso_exp_priority carries an exposure time. */
    const val EXPOSURE_PRIORITY = 1
}
