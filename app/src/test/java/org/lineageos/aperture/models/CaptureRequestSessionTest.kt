/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureRequestSessionTest {
    @Test
    fun acquisitionEndsReadyOrdinaryBinding() {
        val session = session()
        session.publishConfiguration("config")
        val binding = requireNotNull(session.beginBinding("config"))
        val state = requireNotNull(session.requestState)
        session.onRequestApplied(state.revision)
        assertTrue(session.requestReady)

        val ownership = ManualPhotoOwnership()
        assertTrue(
            ownership.acquire(
                requestRevision = state.revision,
                currentRevision = requireNotNull(session.requestState).revision,
                requestReady = session.requestReady,
                bindingMatches = state.configurationRevision == binding,
                configurationMatches = state.configuration === "config",
                controlsMatch = state.manualControls == null,
            )
        )
        assertTrue(session.endBinding(binding))

        assertFalse(session.requestReady)
        assertFalse(session.isCurrentRequestState(binding, state, "config"))
    }

    @Test
    fun equalConfigurationRebindRejectsPreviousAcknowledgement() {
        val session = session()
        session.publishConfiguration("config")
        val firstBinding = requireNotNull(session.beginBinding("config"))
        val firstState = requireNotNull(session.requestState)
        session.onRequestApplied(firstState.revision)
        assertTrue(session.endBinding(firstBinding))

        val secondBinding = requireNotNull(session.beginBinding("config"))
        val secondState = requireNotNull(session.requestState)
        assertTrue(secondBinding != firstBinding)
        assertFalse(session.onRequestApplied(firstState.revision))

        assertTrue(session.onRequestApplied(secondState.revision))
        assertEquals(secondBinding, secondState.configurationRevision)
    }

    @Test
    fun stalePreviewAcknowledgementCannotEnableShutter() {
        val session = session()
        session.publishConfiguration("config")
        val binding = requireNotNull(session.beginBinding("config"))
        val firstState = requireNotNull(session.requestState)
        session.setManualControls("manual")
        val secondState = requireNotNull(session.requestState)

        assertFalse(session.onRequestApplied(firstState.revision))
        assertFalse(session.requestReady)
        assertTrue(session.onRequestApplied(secondState.revision))
        assertTrue(session.requestReady)
        assertTrue(session.isCurrentRequestState(binding, secondState, "config"))
    }

    @Test
    fun terminalInitialRequestFailureReportsCameraConfigurationFailure() {
        val session = session()
        session.publishConfiguration("config")
        requireNotNull(session.beginBinding("config"))
        val state = requireNotNull(session.requestState)

        assertEquals(
            CaptureRequestSession.FailureKind.CAMERA_CONFIGURATION,
            session.onRequestFailed(state.revision),
        )
        assertFalse(session.requestReady)
    }

    @Test
    fun manualControlFailureReportsRecoverableFailureAndAllowsRecovery() {
        val session = session()
        session.publishConfiguration("config")
        requireNotNull(session.beginBinding("config"))
        session.setManualControls("manual")
        val failedState = requireNotNull(session.requestState)

        assertEquals(
            CaptureRequestSession.FailureKind.MANUAL_CONTROLS,
            session.onRequestFailed(failedState.revision),
        )
        assertFalse(session.requestReady)
        val recoveredState = requireNotNull(session.requestState)
        assertTrue(session.onRequestApplied(recoveredState.revision))
        assertTrue(session.requestReady)
    }

    private fun session() = CaptureRequestSession<String, String>(
        cameraIdOf = { it },
        reconcileManualControls = { _, _, _ -> null },
    )
}
