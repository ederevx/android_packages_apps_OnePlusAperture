/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Tracks the single in-flight manual still capture that owns the camera session.
 */
internal class ManualPhotoOwnership {
    private var ownedRevision: Long? = null

    val isOwned: Boolean
        get() = ownedRevision != null

    fun acquire(
        requestRevision: Long,
        currentRevision: Long,
        requestReady: Boolean,
        bindingMatches: Boolean,
        configurationMatches: Boolean,
        controlsMatch: Boolean,
    ): Boolean {
        if (isOwned ||
            !requestReady ||
            currentRevision != requestRevision ||
            !bindingMatches ||
            !configurationMatches ||
            !controlsMatch
        ) {
            return false
        }
        ownedRevision = requestRevision
        return true
    }

    fun owns(requestRevision: Long): Boolean = ownedRevision == requestRevision

    fun ownedRevision(): Long? = ownedRevision

    fun release(requestRevision: Long): Boolean {
        if (ownedRevision != requestRevision) {
            return false
        }
        ownedRevision = null
        return true
    }
}
