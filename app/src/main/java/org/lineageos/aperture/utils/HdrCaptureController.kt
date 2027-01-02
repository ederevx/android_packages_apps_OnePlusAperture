/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.lineageos.aperture.models.HdrCaptureEvent
import org.lineageos.aperture.models.HdrCapturePhase
import org.lineageos.aperture.models.HdrCapturePolicy
import org.lineageos.aperture.models.HdrCaptureStateMachine
import org.lineageos.aperture.models.HdrCaptureUiState

internal interface HdrBracketCaptureBackend {
    suspend fun capture(
        plan: HdrCapturePolicy.Plan,
        onProgress: (Int) -> Unit,
    ): HdrCapturePolicy.CapturedBracket

    suspend fun close()
}

/**
 * Capture-only controller for viewfinder progress, cancellation, background
 * and timeout handling. It never calls a vendor library.
 */
internal class HdrCaptureController(
    private val scope: CoroutineScope,
    private val backendFactory: (HdrCapturePolicy.Plan) -> HdrBracketCaptureBackend,
) {
    private val _uiState = MutableStateFlow(HdrCaptureUiState())
    val uiState: StateFlow<HdrCaptureUiState> = _uiState.asStateFlow()

    private var job: Job? = null
    private var backend: HdrBracketCaptureBackend? = null
    private var cancellationEvent: HdrCaptureEvent = HdrCaptureEvent.Cancel
    private var activeRequestId = 0L
    private var activePlan: HdrCapturePolicy.Plan? = null

    fun start(
        requestId: Long,
        plan: HdrCapturePolicy.Plan,
        onComplete: (HdrCapturePolicy.CapturedBracket) -> Unit,
        onError: (Throwable) -> Unit,
    ): Boolean {
        if (_uiState.value.active) return false
        activeRequestId = requestId
        activePlan = plan
        cancellationEvent = HdrCaptureEvent.Cancel
        _uiState.value = HdrCaptureStateMachine.reduce(
            _uiState.value,
            HdrCaptureEvent.Start(requestId),
        )
        job = scope.launch {
            val created = backendFactory(plan)
            backend = created
            try {
                _uiState.update {
                    HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Prepared)
                }
                val result = withTimeout(plan.timeoutMs) {
                    created.capture(plan) { captured ->
                        _uiState.update { state ->
                            HdrCaptureStateMachine.reduce(
                                state,
                                HdrCaptureEvent.FrameCaptured(captured),
                            )
                        }
                    }
                }
                ensureActive()
                _uiState.update {
                    HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Complete)
                }
                onComplete(result)
            } catch (e: TimeoutCancellationException) {
                _uiState.update {
                    HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Timeout)
                }
                onError(e)
            } catch (e: CancellationException) {
                _uiState.update { state ->
                    HdrCaptureStateMachine.reduce(state, cancellationEvent)
                }
            } catch (e: Throwable) {
                _uiState.update { state ->
                    HdrCaptureStateMachine.reduce(
                        state,
                        HdrCaptureEvent.Fail(e.message ?: "HDR capture failed"),
                    )
                }
                onError(e)
            } finally {
                withContext(NonCancellable) {
                    runCatching { created.close() }
                }
                if (backend === created) backend = null
                if (activeRequestId == requestId) {
                    job = null
                }
            }
        }
        return true
    }

    fun cancel() {
        if (!_uiState.value.active) return
        cancellationEvent = HdrCaptureEvent.Cancel
        _uiState.update {
            HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Cancel)
        }
        job?.cancel()
    }

    fun onBackground() {
        if (!_uiState.value.active) return
        cancellationEvent = HdrCaptureEvent.Background
        _uiState.update {
            HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Background)
        }
        job?.cancel()
    }

    fun onForeground() {
        _uiState.update {
            HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Foreground)
        }
    }

    suspend fun close() {
        cancel()
        withContext(NonCancellable) {
            runCatching { backend?.close() }
            backend = null
            job = null
            _uiState.update {
                HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Release)
            }
        }
    }

    internal fun activeRequest(): Pair<Long, HdrCapturePolicy.Plan>? =
        if (_uiState.value.active) {
            activePlan?.let { activeRequestId to it }
        } else {
            null
        }

    internal fun isActivePhase(): Boolean = _uiState.value.phase ==
        HdrCapturePhase.PREPARING || _uiState.value.phase ==
        HdrCapturePhase.CAPTURING
}
