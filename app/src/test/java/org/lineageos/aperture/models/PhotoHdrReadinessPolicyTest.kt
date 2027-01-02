/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoHdrReadinessPolicyTest {
    private val hash = "a".repeat(64)
    private val capability = VendorHdrCapability(
        feature = PhotoHdrReadinessPolicy.FEATURE,
        cameraId = "0",
        width = PhotoHdrReadinessPolicy.QUALIFIED_WIDTH,
        height = PhotoHdrReadinessPolicy.QUALIFIED_HEIGHT,
        format = PhotoHdrReadinessPolicy.QUALIFIED_FORMAT,
        blobSha256 = hash,
    )

    @Test
    fun requiresFeatureCameraSizeFormatAndBlobHash() {
        assertTrue(PhotoHdrReadinessPolicy.isReady(capability, "0"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(null, "0"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(capability.copy(feature = "other"), "0"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(capability, "1"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(capability.copy(width = 3840), "0"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(capability.copy(height = 2160), "0"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(capability.copy(format = "JPEG"), "0"))
        assertFalse(PhotoHdrReadinessPolicy.isReady(capability.copy(blobSha256 = "short"), "0"))
        assertFalse(
            PhotoHdrReadinessPolicy.isReady(capability.copy(blobSha256 = "A".repeat(64)), "0")
        )
    }

    @Test
    fun storedOptInHonoredOnlyAfterMigrationMarkerAndUiAvailable() {
        assertFalse(
            PhotoHdrReadinessPolicy.effectiveRequested(
                stored = true,
                uiAvailable = true,
                migrationVersion = 0,
            )
        )
        assertFalse(
            PhotoHdrReadinessPolicy.effectiveRequested(
                stored = true,
                uiAvailable = false,
                migrationVersion = 1,
            )
        )
        assertTrue(
            PhotoHdrReadinessPolicy.effectiveRequested(
                stored = true,
                uiAvailable = true,
                migrationVersion = 1,
            )
        )
        assertFalse(
            PhotoHdrReadinessPolicy.effectiveRequested(
                stored = false,
                uiAvailable = true,
                migrationVersion = 1,
            )
        )
    }

    @Test
    fun migrationMarkerOnlyMovesForwardWhenUiShown() {
        assertEquals(
            0,
            PhotoHdrReadinessPolicy.migrationVersionAfterUiShown(0, uiAvailable = false),
        )
        assertEquals(
            1,
            PhotoHdrReadinessPolicy.migrationVersionAfterUiShown(0, uiAvailable = true),
        )
        assertEquals(
            1,
            PhotoHdrReadinessPolicy.migrationVersionAfterUiShown(1, uiAvailable = true),
        )
    }
}
