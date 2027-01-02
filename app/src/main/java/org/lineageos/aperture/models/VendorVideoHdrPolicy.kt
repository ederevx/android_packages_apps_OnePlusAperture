/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Policy for the vendor in-sensor video HDR request tag.
 *
 * The vendor HAL does not advertise the request tag in
 * availableCaptureRequestKeys, so devices opt in through the
 * config_vendorVideoHdrCameraIds overlay. Opt-in requires vendor pproc
 * SVHDR support (for example, libmmcamera2_pproc_modules.so registering
 * bayer_proc_svhdr), not just the HAL request tag; otherwise in-sensor
 * HDR is left unprocessed. Only ordinary SDR Video is supported; the HAL
 * tone-maps the result into an 8-bit SDR stream, not HDR10/HLG.
 */
internal object VendorVideoHdrPolicy {
    fun supports(
        cameraMode: CameraMode,
        dynamicRange: VideoDynamicRange,
        cameraSupportsVendorVideoHdr: Boolean,
    ): Boolean = cameraMode == CameraMode.VIDEO &&
        dynamicRange == VideoDynamicRange.SDR &&
        cameraSupportsVendorVideoHdr

    fun effective(requested: Boolean, supports: Boolean): Boolean =
        requested && supports

    fun toggleEnabled(
        visible: Boolean,
        cameraState: CameraState,
        stopping: Boolean,
        toggleInFlight: Boolean,
    ): Boolean = visible &&
        cameraState == CameraState.IDLE &&
        !stopping &&
        !toggleInFlight
}
