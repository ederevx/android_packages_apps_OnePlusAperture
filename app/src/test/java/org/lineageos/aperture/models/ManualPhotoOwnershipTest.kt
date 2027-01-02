/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualPhotoOwnershipTest {
    @Test
    fun acquiringOwnershipMarksTokenOwned() {
        val ownership = ManualPhotoOwnership()

        assertTrue(ownership.acquire(7, 7, true, true, true, true))
        assertTrue(ownership.isOwned)

        assertFalse(ownership.acquire(8, 8, true, true, true, true))
        assertTrue(ownership.owns(7))
        assertFalse(ownership.owns(8))
    }

    @Test
    fun staleRevisionCannotAcquireManualOwnership() {
        val ownership = ManualPhotoOwnership()

        assertFalse(ownership.acquire(7, 6, true, true, true, true))
        assertFalse(ownership.isOwned)
    }

    @Test
    fun captureCannotStartDuringOrdinaryRestoration() {
        val ownership = ManualPhotoOwnership()
        assertTrue(ownership.acquire(7, 7, true, true, true, true))
        assertTrue(ownership.release(7))

        assertFalse(ownership.acquire(9, 8, false, true, true, true))
        assertFalse(ownership.isOwned)
    }

    @Test
    fun lateCallbackCannotReleaseNewOwnership() {
        val ownership = ManualPhotoOwnership()
        assertTrue(ownership.acquire(7, 7, true, true, true, true))
        assertTrue(ownership.release(7))
        assertTrue(ownership.acquire(9, 9, true, true, true, true))

        assertFalse(ownership.release(7))
        assertTrue(ownership.owns(9))
    }

    @Test
    fun failedBindingRequiresMatchingRequestState() {
        val ownership = ManualPhotoOwnership()

        assertFalse(ownership.acquire(7, 7, false, true, true, true))
        assertFalse(ownership.isOwned)
    }

    @Test
    fun releaseClearsOwnedToken() {
        val ownership = ManualPhotoOwnership()
        assertTrue(ownership.acquire(7, 7, true, true, true, true))

        assertTrue(ownership.release(7))
        assertFalse(ownership.isOwned)
    }

    @Test
    fun acquireRequiresFreshAcknowledgement() {
        val ownership = ManualPhotoOwnership()
        assertTrue(ownership.acquire(7, 7, true, true, true, true))
        assertTrue(ownership.release(7))

        assertFalse(ownership.acquire(8, 8, false, true, true, true))
        assertTrue(ownership.acquire(8, 8, true, true, true, true))
    }
}
