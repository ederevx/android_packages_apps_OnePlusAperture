/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Capability reported by OpCameraProcessor for vendor HDR.
 *
 * The processor is the only component allowed to load the proprietary vendor
 * libraries; Aperture only receives this handshake.
 */
data class VendorHdrCapability(
    val feature: String,
    val cameraId: String,
    val width: Int,
    val height: Int,
    val format: String,
    val blobSha256: String,
)

/**
 * Preference migration and UI readiness policy for vendor HDR.
 *
 * `use_photo_hdr` keeps its key and boolean semantics. An existing `true`
 * opt-in is not honored until the vendor HDR UI has actually been presented
 * as available, tracked by `pref_migration_version`. The stored preference is
 * never rewritten automatically.
 */
internal object PhotoHdrReadinessPolicy {
    const val FEATURE = "hdr"
    const val MIGRATION_VERSION = 1
    const val QUALIFIED_WIDTH = HdrCapturePolicy.QUALIFIED_WIDTH
    const val QUALIFIED_HEIGHT = HdrCapturePolicy.QUALIFIED_HEIGHT
    const val QUALIFIED_FORMAT = HdrCapturePolicy.OUTPUT_FORMAT

    private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

    fun isReady(
        capability: VendorHdrCapability?,
        cameraId: String,
        width: Int = QUALIFIED_WIDTH,
        height: Int = QUALIFIED_HEIGHT,
        format: String = QUALIFIED_FORMAT,
    ): Boolean {
        if (capability == null) return false
        if (capability.feature != FEATURE) return false
        if (capability.cameraId != cameraId) return false
        if (capability.width != width || capability.height != height) return false
        if (capability.format != format) return false
        if (!SHA256_PATTERN.matches(capability.blobSha256)) return false
        return true
    }

    fun effectiveRequested(
        stored: Boolean,
        uiAvailable: Boolean,
        migrationVersion: Int,
    ): Boolean = stored && uiAvailable && migrationVersion >= MIGRATION_VERSION

    fun migrationVersionAfterUiShown(
        currentVersion: Int,
        uiAvailable: Boolean,
    ): Int = if (uiAvailable && currentVersion < MIGRATION_VERSION) {
        MIGRATION_VERSION
    } else {
        currentVersion
    }
}
