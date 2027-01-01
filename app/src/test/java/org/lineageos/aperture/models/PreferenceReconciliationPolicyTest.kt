/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferenceReconciliationPolicyTest {
    @Test
    fun preferenceChangeSurvivesRebindLongerThan500ms() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = true,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
        assertTrue(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun preferenceChangeDuringRecordingAppliesAfterIdle() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.RECORDING_VIDEO,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
        assertTrue(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun supersededObserverCannotClearNewToggleGuard() {
        assertFalse(
            PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = 1L,
                activeGeneration = 2L,
            ),
        )
        assertTrue(
            PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = 2L,
                activeGeneration = 2L,
            ),
        )
    }

    @Test
    fun cameraSwitchReconcilesLatestPreference() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = true,
                cameraMode = CameraMode.VIDEO,
            ),
        )
        assertTrue(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun slowMotionExitReconcilesPendingPreference() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.SLOW_MOTION,
            ),
        )
        assertTrue(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun rapidDoubleTapProducesOneEffectiveToggle() {
        assertFalse(
            PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = 0L,
                activeGeneration = 1L,
            ),
        )
        assertTrue(
            PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = 1L,
                activeGeneration = 1L,
            ),
        )
    }
}
