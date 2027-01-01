/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Tuning bounds for the application-owned HDR photo pipeline.
 *
 * The processing pixel budget bounds peak fusion memory; the bracket ceiling
 * keeps manual exposures within a preview-compatible frame budget; alignment
 * bounds trade local motion correction against false translation on noise.
 */
internal object HdrProcessingConfig {
    const val MAX_PROCESSING_PIXELS = 4_000_000L
    const val ALIGNMENT_GRID_WIDTH = 512
    const val REFINE_GRID_WIDTH = 2048
    const val MAX_SEARCH_RADIUS = 6
    const val MIN_ALIGNMENT_IMPROVEMENT_RATIO = 0.85
    const val JPEG_QUALITY = 95
    const val MAX_BRACKET_EXPOSURE_NS = 250_000_000L
    val NOMINAL_EV_OFFSETS = intArrayOf(-2, 0, 2)
}
