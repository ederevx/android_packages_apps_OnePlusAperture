/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

enum class HdrCapturePhase {
    IDLE,
    PREPARING,
    CAPTURING,
    COMPLETE,
    CANCELLED,
    BACKGROUNDED,
    FAILED,
    RELEASED,
}

data class HdrCaptureUiState(
    val phase: HdrCapturePhase = HdrCapturePhase.IDLE,
    val requestId: Long = 0L,
    val framesCaptured: Int = 0,
    val totalFrames: Int = HdrCapturePolicy.FRAME_COUNT,
    val errorMessage: String? = null,
) {
    val active: Boolean
        get() = phase == HdrCapturePhase.PREPARING ||
            phase == HdrCapturePhase.CAPTURING
    val progressVisible: Boolean
        get() = active
    val cancelAvailable: Boolean
        get() = active
    val progress: Float
        get() = if (totalFrames <= 0) {
            0f
        } else {
            framesCaptured.toFloat() / totalFrames.toFloat()
        }
}

sealed interface HdrCaptureEvent {
    data class Start(val requestId: Long) : HdrCaptureEvent
    data object Prepared : HdrCaptureEvent
    data class FrameCaptured(val count: Int = 1) : HdrCaptureEvent
    data object Complete : HdrCaptureEvent
    data object Cancel : HdrCaptureEvent
    data object Background : HdrCaptureEvent
    data object Foreground : HdrCaptureEvent
    data class Fail(val message: String) : HdrCaptureEvent
    data object Timeout : HdrCaptureEvent
    data object Release : HdrCaptureEvent
}

internal object HdrCaptureStateMachine {
    fun reduce(
        state: HdrCaptureUiState,
        event: HdrCaptureEvent,
    ): HdrCaptureUiState = when (event) {
        is HdrCaptureEvent.Start -> {
            if (state.active) state else HdrCaptureUiState(
                phase = HdrCapturePhase.PREPARING,
                requestId = event.requestId,
                framesCaptured = 0,
                totalFrames = HdrCapturePolicy.FRAME_COUNT,
            )
        }
        HdrCaptureEvent.Prepared -> when (state.phase) {
            HdrCapturePhase.PREPARING -> state.copy(
                phase = HdrCapturePhase.CAPTURING,
            )
            else -> state
        }
        is HdrCaptureEvent.FrameCaptured -> when (state.phase) {
            HdrCapturePhase.PREPARING,
            HdrCapturePhase.CAPTURING,
            -> state.copy(
                phase = HdrCapturePhase.CAPTURING,
                framesCaptured = (state.framesCaptured + event.count)
                    .coerceIn(0, state.totalFrames),
            )
            else -> state
        }
        HdrCaptureEvent.Complete -> when (state.phase) {
            HdrCapturePhase.CAPTURING -> if (
                state.framesCaptured >= state.totalFrames
            ) {
                state.copy(phase = HdrCapturePhase.COMPLETE)
            } else {
                state
            }
            else -> state
        }
        HdrCaptureEvent.Cancel -> when (state.phase) {
            HdrCapturePhase.PREPARING,
            HdrCapturePhase.CAPTURING,
            -> state.copy(
                phase = HdrCapturePhase.CANCELLED,
                errorMessage = "cancelled",
            )
            else -> state
        }
        HdrCaptureEvent.Background -> when (state.phase) {
            HdrCapturePhase.PREPARING,
            HdrCapturePhase.CAPTURING,
            HdrCapturePhase.BACKGROUNDED,
            -> state.copy(
                phase = HdrCapturePhase.BACKGROUNDED,
                errorMessage = "backgrounded",
            )
            else -> state
        }
        HdrCaptureEvent.Foreground -> when (state.phase) {
            HdrCapturePhase.BACKGROUNDED -> HdrCaptureUiState()
            else -> state
        }
        is HdrCaptureEvent.Fail -> when (state.phase) {
            HdrCapturePhase.PREPARING,
            HdrCapturePhase.CAPTURING,
            -> state.copy(
                phase = HdrCapturePhase.FAILED,
                errorMessage = event.message,
            )
            else -> state
        }
        HdrCaptureEvent.Timeout -> when (state.phase) {
            HdrCapturePhase.PREPARING,
            HdrCapturePhase.CAPTURING,
            -> state.copy(
                phase = HdrCapturePhase.FAILED,
                errorMessage = "timeout",
            )
            else -> state
        }
        HdrCaptureEvent.Release -> state.copy(
            phase = HdrCapturePhase.RELEASED,
        )
    }
}
