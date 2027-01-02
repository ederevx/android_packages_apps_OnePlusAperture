/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualPhotoReleasePolicyTest {
    @Test
    fun failedReleaseRetainsRecoverableSession() {
        val policy = ManualPhotoReleasePolicy()
        policy.recordFailedRelease(7)

        assertTrue(policy.canRecover(7))
    }

    @Test
    fun matchingRetryClearsPendingRevision() {
        val policy = ManualPhotoReleasePolicy()
        policy.recordFailedRelease(7)

        assertTrue(policy.canRecover(7))
        assertTrue(policy.completeRecovery(7))
        assertFalse(policy.canRecover(7))
    }

    @Test
    fun staleReleaseRetryCannotCompleteNewCapture() {
        val policy = ManualPhotoReleasePolicy()
        policy.recordFailedRelease(7)

        assertFalse(policy.canRecover(9))
        assertFalse(policy.completeRecovery(7))
        assertFalse(policy.canRecover(7))
    }

    @Test
    fun recreatedActivityRecoversOnlyInheritedRevision() {
        val policy = ManualPhotoReleasePolicy()
        policy.captureInheritedRevision(7)

        assertEquals(7L, policy.consumeInheritedRevision(false, 7))
        assertNull(policy.consumeInheritedRevision(false, 7))
    }

    @Test
    fun secondResumeDoesNotReleaseNewCapture() {
        val policy = ManualPhotoReleasePolicy()
        policy.captureInheritedRevision(7)
        assertEquals(7L, policy.consumeInheritedRevision(false, 7))

        assertNull(policy.consumeInheritedRevision(false, 9))
    }

    @Test
    fun recreationWithoutInheritedOwnershipCannotReleaseLaterCapture() {
        val policy = ManualPhotoReleasePolicy()
        policy.captureInheritedRevision(null)

        assertNull(policy.consumeInheritedRevision(false, 9))
    }

    @Test
    fun activeManualJobPreventsRecreationRecovery() {
        val policy = ManualPhotoReleasePolicy()
        policy.captureInheritedRevision(7)

        assertNull(policy.consumeInheritedRevision(true, 7))
        assertNull(policy.consumeInheritedRevision(false, 7))
    }
}
