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

    suspend fun closeAndAwaitRelease(): Boolean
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
        onCancelled: () -> Unit = {},
    ): Boolean {
        if (_uiState.value.active || job?.isCompleted == false) return false
        activeRequestId = requestId
        activePlan = plan
        cancellationEvent = HdrCaptureEvent.Cancel
        _uiState.value = HdrCaptureStateMachine.reduce(
            _uiState.value,
            HdrCaptureEvent.Start(requestId),
        )
        job = scope.launch {
            var created: HdrBracketCaptureBackend? = null
            var captured: HdrCapturePolicy.CapturedBracket? = null
            var failure: Throwable? = null
            var notifyError = false
            try {
                created = backendFactory(plan)
                backend = created
                _uiState.update {
                    HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Prepared)
                }
                captured = withTimeout(plan.timeoutMs) {
                    created.capture(plan) { count ->
                        _uiState.update { state ->
                            HdrCaptureStateMachine.reduce(
                                state,
                                HdrCaptureEvent.FrameCaptured(count),
                            )
                        }
                    }
                }
                ensureActive()
            } catch (e: TimeoutCancellationException) {
                failure = e
                notifyError = true
                _uiState.update {
                    HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Timeout)
                }
            } catch (e: CancellationException) {
                failure = e
                _uiState.update { state ->
                    HdrCaptureStateMachine.reduce(state, cancellationEvent)
                }
            } catch (e: Throwable) {
                failure = e
                notifyError = true
                _uiState.update { state ->
                    HdrCaptureStateMachine.reduce(
                        state,
                        HdrCaptureEvent.Fail(e.message ?: "HDR capture failed"),
                    )
                }
            } finally {
                withContext(NonCancellable) {
                    val released = created?.let { backend ->
                        runCatching { backend.closeAndAwaitRelease() }.getOrDefault(false)
                    } ?: true
                    if (!released) {
                        captured = null
                        failure = IllegalStateException("HDR_CAMERA_RELEASE_UNCONFIRMED")
                        notifyError = true
                        _uiState.update { state ->
                            HdrCaptureStateMachine.reduce(
                                state,
                                HdrCaptureEvent.Fail("HDR_CAMERA_RELEASE_UNCONFIRMED"),
                            )
                        }
                    }
                    if (backend === created) backend = null
                }
            }
            if (activeRequestId == requestId) {
                job = null
            }
            val bracket = captured
            if (failure == null && bracket != null) {
                val frameIndices = bracket.frames.map { it.index }
                val validBracket =
                    bracket.plan == plan &&
                        bracket.frames.size == plan.frameCount &&
                        frameIndices.toSet().size == plan.frameCount &&
                        bracket.frames.all { frame ->
                            val expected = plan.exposures.getOrNull(frame.index)
                            expected != null && expected == frame.exposure
                        }
                if (!validBracket) {
                    _uiState.update {
                        HdrCaptureStateMachine.reduce(
                            it,
                            HdrCaptureEvent.Fail("HDR_BRACKET_INVALID"),
                        )
                    }
                    onError(IllegalStateException("HDR_BRACKET_INVALID"))
                } else {
                    _uiState.update {
                        HdrCaptureStateMachine.reduce(it, HdrCaptureEvent.Complete)
                    }
                    onComplete(bracket)
                }
            } else if (failure is CancellationException && !notifyError) {
                onCancelled()
            } else if (notifyError) {
                failure?.let(onError)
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
            val created = backend
            val released = created?.let { backend ->
                runCatching { backend.closeAndAwaitRelease() }.getOrDefault(false)
            } ?: true
            if (!released) {
                _uiState.update { state ->
                    HdrCaptureStateMachine.reduce(
                        state,
                        HdrCaptureEvent.Fail("HDR_CAMERA_RELEASE_UNCONFIRMED"),
                    )
                }
                return@withContext
            }
            backend = null
            job?.join()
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
