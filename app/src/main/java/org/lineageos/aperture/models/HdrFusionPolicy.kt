/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.pow

/**
 * Capability and exposure-bracket policy for the application-owned photo HDR
 * exposure-fusion pipeline.
 */
internal object HdrFusionPolicy {
    data class Inputs(
        val cameraMode: CameraMode,
        val facing: CameraFacing,
        val nativeAvailable: Boolean,
        val inSingleCapture: Boolean,
        val hasManualExposure: Boolean,
        val hasAutoFocus: Boolean,
        val hasAwbLock: Boolean,
        val hasFixedWhiteBalance: Boolean,
        val supportsJpeg: Boolean,
        val rawEnabled: Boolean,
        val ultraHdrSelected: Boolean,
        val hasExtension: Boolean,
        val captureModeIsZsl: Boolean,
    )

    data class Exposure(
        val exposureTimeNs: Long,
        val sensitivity: Int,
    )

    fun supportsPhotoHdr(inputs: Inputs): Boolean =
        inputs.nativeAvailable &&
            inputs.cameraMode == CameraMode.PHOTO &&
            inputs.facing == CameraFacing.BACK &&
            !inputs.inSingleCapture &&
            inputs.hasManualExposure &&
            inputs.hasAutoFocus &&
            inputs.hasAwbLock &&
            inputs.hasFixedWhiteBalance &&
            inputs.supportsJpeg &&
            !inputs.rawEnabled &&
            !inputs.ultraHdrSelected &&
            !inputs.hasExtension &&
            !inputs.captureModeIsZsl

    /**
     * Plans a nominal three-frame exposure bracket, with a two-frame fallback
     * when hardware or frame-duration bounds collapse one of the exposures.
     */
    fun plan(
        baseExposureTimeNs: Long,
        baseSensitivity: Int,
        exposureRangeNs: LongRange,
        sensitivityRange: IntRange,
        maxFrameDurationNs: Long,
        maxBracketExposureNs: Long = HdrProcessingConfig.MAX_BRACKET_EXPOSURE_NS,
    ): List<Exposure>? {
        if (baseExposureTimeNs <= 0L || maxFrameDurationNs <= 0L) {
            return null
        }
        val sensitivity = baseSensitivity.coerceIn(sensitivityRange)
        val lower = maxOf(1L, exposureRangeNs.first)
        val upper = minOf(exposureRangeNs.last, maxFrameDurationNs, maxBracketExposureNs)
        if (lower > upper) {
            return null
        }

        val exposures = HdrProcessingConfig.NOMINAL_EV_OFFSETS.map { ev ->
            val scaled = (baseExposureTimeNs.toDouble() * 2.0.pow(ev)).toLong()
            Exposure(scaled.coerceIn(lower, upper), sensitivity)
        }.distinct()
        return exposures.takeIf { it.size >= 2 }?.sortedBy { it.exposureTimeNs }
    }
}
