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
}
