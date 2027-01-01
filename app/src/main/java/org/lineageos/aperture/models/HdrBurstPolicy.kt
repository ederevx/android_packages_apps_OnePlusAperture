/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.abs

/**
 * Host-testable eligibility and stream-selection policy for a dedicated
 * Camera2 JPEG HDR burst. Framework objects stay out of this class.
 */
internal object HdrBurstPolicy {
    data class Output(
        val width: Int,
        val height: Int,
        val minFrameDurationNs: Long,
        val stallDurationNs: Long,
    ) {
        val pixelCount: Long
            get() = width.toLong() * height.toLong()
    }

    data class Inputs(
        val photoEligible: Boolean,
        val supportsManualSensor: Boolean,
        val supportsBurstCapture: Boolean,
        val supportsPerFrameControl: Boolean,
        val supportsRequiredRequestKeys: Boolean,
        val supportsRequiredResultKeys: Boolean,
        val hasZoomControl: Boolean,
        val hasOrientationControl: Boolean,
        val photoAspectRatio: Double,
        val jpegOutputs: List<Output>,
        val previewOutputs: List<Output>,
        val sessionConfigurationSupported: Boolean = true,
        val plannedExposures: List<HdrFusionPolicy.Exposure> = emptyList(),
        val maxEncodedBytes: Long =
            HdrProcessingConfig.HDR_BURST_MAX_ENCODED_BYTES,
        val processMemoryAllowanceBytes: Long =
            HdrProcessingConfig.HDR_BURST_PROCESS_MEMORY_ALLOWANCE_BYTES,
    )

    data class Selection(
        val jpeg: Output,
        val preview: Output,
        val acquisitionTimeoutMs: Long,
        val maxEncodedBytes: Long,
    )

    fun select(inputs: Inputs): Selection? {
        if (!inputs.photoEligible ||
            !inputs.supportsManualSensor ||
            !inputs.supportsBurstCapture ||
            !inputs.supportsPerFrameControl ||
            !inputs.supportsRequiredRequestKeys ||
            !inputs.supportsRequiredResultKeys ||
            !inputs.hasZoomControl ||
            !inputs.hasOrientationControl ||
            !inputs.sessionConfigurationSupported
        ) {
            return null
        }
        if (!inputs.photoAspectRatio.isFinite() || inputs.photoAspectRatio <= 0.0) {
            return null
        }
        if (inputs.maxEncodedBytes <= 0L ||
            inputs.processMemoryAllowanceBytes <= 0L
        ) {
            return null
        }
        val frameCount = if (inputs.plannedExposures.isEmpty()) {
            HdrProcessingConfig.HDR_BURST_MAX_FRAMES
        } else {
            inputs.plannedExposures.size
        }
        if (frameCount !in 2..HdrProcessingConfig.HDR_BURST_MAX_FRAMES) {
            return null
        }
        val jpeg = inputs.jpegOutputs
            .filter { output ->
                validOutput(output) &&
                    output.pixelCount <= HdrProcessingConfig.MAX_PROCESSING_PIXELS &&
                    output.pixelCount >= HdrProcessingConfig.HDR_BURST_MIN_JPEG_PIXELS &&
                    aspectMatches(output, inputs.photoAspectRatio)
            }
            .maxByOrNull { it.pixelCount }
            ?: return null
        val preview = inputs.previewOutputs
            .filter { output ->
                validOutput(output) &&
                    aspectMatches(output, inputs.photoAspectRatio)
            }
            .minByOrNull { output ->
                if (output.pixelCount <= HdrProcessingConfig.HDR_BURST_MAX_PREVIEW_PIXELS) {
                    0
                } else {
                    1
                }
            }
            ?.let { candidate ->
                inputs.previewOutputs
                    .filter { output ->
                        validOutput(output) &&
                            aspectMatches(output, inputs.photoAspectRatio) &&
                            output.pixelCount <=
                            HdrProcessingConfig.HDR_BURST_MAX_PREVIEW_PIXELS
                    }
                    .maxByOrNull { it.pixelCount }
                    ?: candidate
            }
            ?: return null
        val peakBytes = estimatePeakMemoryBytes(jpeg.pixelCount, frameCount)
            ?: return null
        if (peakBytes > Long.MAX_VALUE - inputs.maxEncodedBytes) {
            return null
        }
        if (peakBytes + inputs.maxEncodedBytes >
            inputs.processMemoryAllowanceBytes
        ) {
            return null
        }
        val exposures = inputs.plannedExposures.ifEmpty {
            List(frameCount) {
                HdrFusionPolicy.Exposure(
                    HdrProcessingConfig.MAX_BRACKET_EXPOSURE_NS,
                    100,
                )
            }
        }
        val timeoutMs = acquisitionTimeoutMs(exposures, jpeg) ?: return null
        return Selection(
            jpeg = jpeg,
            preview = preview,
            acquisitionTimeoutMs = timeoutMs,
            maxEncodedBytes = inputs.maxEncodedBytes,
        )
    }

    fun acquisitionTimeoutMs(
        exposures: List<HdrFusionPolicy.Exposure>,
        jpeg: Output,
        marginMs: Long = HdrProcessingConfig.HDR_BURST_SCHEDULING_MARGIN_MS,
        capMs: Long = HdrProcessingConfig.HDR_BURST_ACQUISITION_CAP_MS,
    ): Long? {
        if (exposures.isEmpty() ||
            exposures.size > HdrProcessingConfig.HDR_BURST_MAX_FRAMES
        ) {
            return null
        }
        if (!validOutput(jpeg) || marginMs < 0L || capMs <= 0L) {
            return null
        }
        var totalNs = 0L
        for (exposure in exposures) {
            if (exposure.exposureTimeNs <= 0L || exposure.sensitivity <= 0) {
                return null
            }
            val frameNs = maxOf(
                exposure.exposureTimeNs,
                jpeg.minFrameDurationNs,
            )
            if (frameNs > Long.MAX_VALUE - totalNs) return null
            totalNs += frameNs
        }
        val stallNs = if (jpeg.stallDurationNs == 0L) {
            0L
        } else {
            if (jpeg.stallDurationNs >
                Long.MAX_VALUE / exposures.size
            ) {
                return null
            }
            jpeg.stallDurationNs * exposures.size
        }
        if (stallNs > Long.MAX_VALUE - totalNs) return null
        totalNs += stallNs
        if (marginMs > (Long.MAX_VALUE / 1_000_000L)) return null
        val marginNs = marginMs * 1_000_000L
        if (marginNs > Long.MAX_VALUE - totalNs) return null
        totalNs += marginNs
        val roundedMs = totalNs / 1_000_000L +
            if (totalNs % 1_000_000L == 0L) 0L else 1L
        if (roundedMs <= 0L || roundedMs > capMs) return null
        return roundedMs
    }

    fun estimatePeakMemoryBytes(
        pixelCount: Long,
        frameCount: Int,
    ): Long? {
        if (pixelCount <= 0L ||
            frameCount !in 1..HdrProcessingConfig.HDR_BURST_MAX_FRAMES
        ) {
            return null
        }
        val planes = frameCount.toLong() * 2L + 2L
        if (planes > Long.MAX_VALUE / 4L) return null
        val bytesPerPixel = planes * 4L
        if (bytesPerPixel > Long.MAX_VALUE / pixelCount) return null
        return pixelCount * bytesPerPixel
    }

    private fun validOutput(output: Output): Boolean =
        output.width > 0 &&
            output.height > 0 &&
            output.minFrameDurationNs > 0L &&
            output.stallDurationNs >= 0L

    private fun aspectMatches(output: Output, target: Double): Boolean {
        if (output.height <= 0) return false
        val actual = output.width.toDouble() / output.height.toDouble()
        return abs(actual - target) <= HdrProcessingConfig.HDR_BURST_ASPECT_TOLERANCE
    }
}
