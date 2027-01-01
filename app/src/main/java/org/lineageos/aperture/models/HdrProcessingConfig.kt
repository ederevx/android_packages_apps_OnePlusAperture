/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Tuning bounds for the application-owned HDR photo pipeline.
 *
 * The processing pixel budget bounds peak fusion memory; the bracket ceiling
 * keeps manual exposures within a preview-compatible frame budget. Native
 * alignment bounds live in hdr_fusion_core.h.
 */
internal object HdrProcessingConfig {
    const val MAX_PROCESSING_PIXELS = 4_000_000L
    const val JPEG_QUALITY = 95
    const val MAX_BRACKET_EXPOSURE_NS = 250_000_000L
    val NOMINAL_EV_OFFSETS = intArrayOf(-2, 0, 2)

    const val HDR_BURST_MAX_FRAMES = 3
    const val HDR_BURST_MIN_JPEG_PIXELS = 3_000_000L
    const val HDR_BURST_MAX_PREVIEW_PIXELS = 2_073_600L
    const val HDR_BURST_ASPECT_TOLERANCE = 0.02
    const val HDR_BURST_OPEN_TIMEOUT_MS = 3_000L
    const val HDR_BURST_METERING_TIMEOUT_MS = 2_000L
    const val HDR_BURST_METERING_SETTLE_MS = 800L
    const val HDR_BURST_ACQUISITION_CAP_MS = 5_000L
    const val HDR_BURST_CLOSE_TIMEOUT_MS = 2_000L
    const val HDR_BURST_SCHEDULING_MARGIN_MS = 750L
    const val HDR_BURST_MAX_ENCODED_BYTES = 24L * 1024L * 1024L
    const val HDR_BURST_PROCESS_MEMORY_ALLOWANCE_BYTES =
        256L * 1024L * 1024L
}
