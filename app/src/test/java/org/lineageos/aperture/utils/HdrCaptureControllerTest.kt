/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.lineageos.aperture.models.HdrCapturePhase
import org.lineageos.aperture.models.HdrCapturePolicy

class HdrCaptureControllerTest {
    private fun testPlan(timeoutMs: Long? = null): HdrCapturePolicy.Plan {
        val limits = HdrCapturePolicy.Limits(
            exposureTimeNs = 1_000_000L..200_000_000L,
            sensitivity = 100..3200,
            minFrameDurationNs = 10_000_000L,
            maxFrameDurationNs = 250_000_000L,
        )
        val plan = HdrCapturePolicy.plan(
            HdrCapturePolicy.Inputs(
                cameraId = 0,
                facingBack = true,
                sensorName = "imx398",
                width = HdrCapturePolicy.QUALIFIED_WIDTH,
                height = HdrCapturePolicy.QUALIFIED_HEIGHT,
                outputFormat = HdrCapturePolicy.OUTPUT_FORMAT,
                supportsManualSensor = true,
                supportsPerFrameControl = true,
                supportsAeLock = true,
                supportsAwbLock = true,
                supportsSensorTimestamp = true,
                flashDisabled = true,
                orientationDegrees = 0,
                baseExposureTimeNs = 40_000_000L,
                baseSensitivity = 400,
                limits = limits,
            ),
        )
        requireNotNull(plan)
        return if (timeoutMs == null) plan else plan.copy(timeoutMs = timeoutMs)
    }

    private class FakeBackend(
        private val gate: CompletableDeferred<Unit>? = null,
        private val fail: Throwable? = null,
        private val releaseResult: Boolean = true,
    ) : HdrBracketCaptureBackend {
        var started = false
        var closed = false
        var progressCalls = 0

        override suspend fun capture(
            plan: HdrCapturePolicy.Plan,
            onProgress: (Int) -> Unit,
        ): HdrCapturePolicy.CapturedBracket {
            started = true
            onProgress(1)
            onProgress(2)
            gate?.await()
            fail?.let { throw it }
            progressCalls = plan.frameCount
            onProgress(plan.frameCount)
            return HdrCapturePolicy.CapturedBracket(plan, emptyList())
        }

        override suspend fun closeAndAwaitRelease(): Boolean {
            closed = true
            return releaseResult
        }
    }

    @Test
    fun publishesProgressAndCompletes() = runBlocking {
        var captured: HdrCapturePolicy.CapturedBracket? = null
        var failure: Throwable? = null
        val backend = FakeBackend()
        val controller = HdrCaptureController(this) { backend }
        assertTrue(
            controller.start(5L, testPlan(), { captured = it }, { failure = it }),
        )
        while (controller.uiState.value.phase != HdrCapturePhase.COMPLETE) {
            yield()
        }
        assertNotNull(captured)
        assertNull(failure)
        assertEquals(3, controller.uiState.value.framesCaptured)
        assertEquals(1f, controller.uiState.value.progress, 0.001f)
        assertFalse(controller.uiState.value.progressVisible)
        assertTrue(backend.closed)
    }

    @Test
    fun cancelAndBackgroundAbortAndRelease() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend(gate = gate)
        val controller = HdrCaptureController(this) { backend }
        assertTrue(
            controller.start(6L, testPlan(), {}, { }),
        )
        while (!backend.started) yield()
        assertFalse(
            controller.start(7L, testPlan(), {}, { }),
        )
        controller.cancel()
        while (!backend.closed) yield()
        assertEquals(HdrCapturePhase.CANCELLED, controller.uiState.value.phase)
        assertFalse(controller.uiState.value.progressVisible)
        assertFalse(controller.uiState.value.cancelAvailable)
        assertTrue(backend.closed)

        val gate2 = CompletableDeferred<Unit>()
        val backend2 = FakeBackend(gate = gate2)
        val controller2 = HdrCaptureController(this) { backend2 }
        assertTrue(controller2.start(8L, testPlan(), {}, { }))
        while (!backend2.started) yield()
        controller2.onBackground()
        while (!backend2.closed) yield()
        assertEquals(
            HdrCapturePhase.BACKGROUNDED,
            controller2.uiState.value.phase,
        )
        assertFalse(controller2.uiState.value.progressVisible)
        controller2.onForeground()
        assertEquals(HdrCapturePhase.IDLE, controller2.uiState.value.phase)
    }

    @Test
    fun timeoutAndBackendFailureReleaseSession() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val backend = FakeBackend(gate = gate)
        var error: Throwable? = null
        val controller = HdrCaptureController(this) { backend }
        assertTrue(
            controller.start(9L, testPlan(timeoutMs = 20L), {}, { error = it }),
        )
        while (controller.uiState.value.phase != HdrCapturePhase.FAILED) {
            delay(5L)
        }
        assertNotNull(error)
        assertEquals("timeout", controller.uiState.value.errorMessage)
        assertTrue(backend.closed)

        val failing = FakeBackend(fail = IllegalStateException("backend failed"))
        var failure: Throwable? = null
        val controller2 = HdrCaptureController(this) { failing }
        assertTrue(
            controller2.start(10L, testPlan(), {}, { failure = it }),
        )
        while (controller2.uiState.value.phase != HdrCapturePhase.FAILED) {
            yield()
        }
        assertEquals("backend failed", controller2.uiState.value.errorMessage)
        assertNotNull(failure)
        assertTrue(failing.closed)
    }

    @Test
    fun unconfirmedReleaseNeverDeliversBracket() = runBlocking {
        val backend = FakeBackend(releaseResult = false)
        var captured: HdrCapturePolicy.CapturedBracket? = null
        var error: Throwable? = null
        val controller = HdrCaptureController(this) { backend }
        assertTrue(controller.start(13L, testPlan(), { captured = it }, { error = it }))
        while (controller.uiState.value.phase != HdrCapturePhase.FAILED) {
            yield()
        }
        assertNull(captured)
        assertNotNull(error)
        assertEquals(
            "HDR_CAMERA_RELEASE_UNCONFIRMED",
            controller.uiState.value.errorMessage,
        )
        assertTrue(backend.closed)
    }

    @Test
    fun closeReleasesController() = runBlocking {
        val backend = FakeBackend(gate = CompletableDeferred())
        val controller = HdrCaptureController(this) { backend }
        assertTrue(controller.start(12L, testPlan(), {}, { }))
        while (!backend.started) yield()
        controller.close()
        assertEquals(HdrCapturePhase.RELEASED, controller.uiState.value.phase)
        assertFalse(controller.uiState.value.progressVisible)
    }
}
