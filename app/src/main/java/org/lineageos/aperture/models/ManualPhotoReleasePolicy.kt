/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Retains a failed manual-session release until the matching ownership can be
 * released again and the ordinary camera binding restarted.
 */
internal class ManualPhotoReleasePolicy {
    private var pendingRevision: Long? = null
    private var inheritedRevision: Long? = null

    fun captureInheritedRevision(ownedRevision: Long?) {
        inheritedRevision = ownedRevision
    }

    fun consumeInheritedRevision(
        manualJobActive: Boolean,
        ownershipRevision: Long?,
    ): Long? {
        val inherited = inheritedRevision
        inheritedRevision = null
        return inherited?.takeIf {
            !manualJobActive && ownershipRevision == it
        }
    }

    fun recordFailedRelease(revision: Long) {
        pendingRevision = revision
    }

    fun clear() {
        pendingRevision = null
    }

    fun canRecover(ownedRevision: Long?): Boolean {
        val pending = pendingRevision ?: return false
        if (ownedRevision != pending) {
            pendingRevision = null
            return false
        }
        return true
    }

    fun completeRecovery(revision: Long): Boolean {
        if (pendingRevision != revision) {
            return false
        }
        pendingRevision = null
        return true
    }
}
