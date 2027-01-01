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
    fun rejectsStoppingState() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = true,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun rejectsNonIdleRecordingState() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.RECORDING_VIDEO,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun rejectsSlowMotionRecordingState() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = true,
                cameraMode = CameraMode.VIDEO,
            ),
        )
    }

    @Test
    fun rejectsSlowMotionMode() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = CameraMode.SLOW_MOTION,
            ),
        )
    }

    @Test
    fun rejectsMissingCameraMode() {
        assertFalse(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
                stopping = false,
                slowMotionRecording = false,
                cameraMode = null,
            ),
        )
    }

    @Test
    fun acceptsIdleOrdinaryMode() {
        assertTrue(
            PreferenceReconciliationPolicy.canApply(
                cameraState = CameraState.IDLE,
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
                cameraMode = CameraMode.PHOTO,
            ),
        )
    }

    @Test
    fun staleObserverCannotClearNewToggleGuard() {
        assertFalse(
            PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = 1L,
                activeGeneration = 2L,
            ),
        )
    }

    @Test
    fun currentObserverClearsToggleGuard() {
        assertTrue(
            PreferenceReconciliationPolicy.shouldClearToggleGuard(
                observerGeneration = 2L,
                activeGeneration = 2L,
            ),
        )
    }
}
