/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

class CaptureRequestSession<C : Any, M : Any>(
    private val cameraIdOf: (C) -> String,
    private val reconcileManualControls: (previous: C?, new: C, controls: M?) -> M?,
    private val onFailure: (FailureKind) -> Unit = {},
) {
    data class State<C, M>(
        val revision: Long,
        val cameraId: String,
        val configurationRevision: Long,
        val configuration: C,
        val manualControls: M?,
    )

    enum class FailureKind {
        MANUAL_CONTROLS,
        CAMERA_CONFIGURATION,
    }

    sealed interface BindingResult<out T> {
        data class Success<T>(val value: T) : BindingResult<T>
        data object Failure : BindingResult<Nothing>
    }

    var configuration: C? = null
        private set
    var manualControls: M? = null
        private set
    var requestReady: Boolean = false
        private set
    var requestState: State<C, M>? = null
        private set
    var activeBindingRevision: Long? = null
        private set

    private var nextRequestRevision = 0L
    private var nextBindingRevision = 0L

    fun publishConfiguration(configuration: C): Boolean {
        val previousConfiguration = this.configuration
        if (previousConfiguration == configuration) {
            return false
        }
        manualControls = reconcileManualControls(
            previousConfiguration,
            configuration,
            manualControls,
        )
        this.configuration = configuration
        requestReady = false
        activeBindingRevision = null
        requestState = null
        return true
    }

    fun beginBinding(configuration: C): Long? {
        if (this.configuration !== configuration) {
            return null
        }
        val bindingRevision = ++nextBindingRevision
        activeBindingRevision = bindingRevision
        requestReady = false
        requestState = State(
            revision = ++nextRequestRevision,
            cameraId = cameraIdOf(configuration),
            configurationRevision = bindingRevision,
            configuration = configuration,
            manualControls = manualControls,
        )
        return bindingRevision
    }

    fun endBinding(bindingRevision: Long): Boolean {
        if (activeBindingRevision != bindingRevision) {
            return false
        }
        activeBindingRevision = null
        requestReady = false
        return true
    }

    fun isCurrentRequestState(
        bindingRevision: Long,
        state: State<C, M>,
        configuration: C,
    ): Boolean =
        activeBindingRevision == bindingRevision &&
                state.configurationRevision == bindingRevision &&
                state.configuration === configuration &&
                state.cameraId == cameraIdOf(configuration)

    fun setManualControls(controls: M?): Boolean {
        if (manualControls == controls) {
            return false
        }
        manualControls = controls
        requestReady = false
        val currentConfiguration = configuration
        val bindingRevision = activeBindingRevision
        requestState = if (currentConfiguration != null && bindingRevision != null) {
            State(
                revision = ++nextRequestRevision,
                cameraId = cameraIdOf(currentConfiguration),
                configurationRevision = bindingRevision,
                configuration = currentConfiguration,
                manualControls = controls,
            )
        } else {
            null
        }
        return true
    }

    fun onRequestApplied(revision: Long): Boolean {
        val state = requestState ?: return false
        val bindingRevision = activeBindingRevision ?: return false
        if (state.revision != revision ||
            state.configurationRevision != bindingRevision
        ) {
            return false
        }
        requestReady = true
        return true
    }

    fun onRequestFailed(revision: Long): FailureKind? {
        val state = requestState ?: return null
        val bindingRevision = activeBindingRevision ?: return null
        if (state.revision != revision ||
            state.configurationRevision != bindingRevision
        ) {
            return null
        }
        requestReady = false
        return if (state.manualControls != null) {
            manualControls = null
            requestState = State(
                revision = ++nextRequestRevision,
                cameraId = state.cameraId,
                configurationRevision = bindingRevision,
                configuration = state.configuration,
                manualControls = null,
            )
            onFailure(FailureKind.MANUAL_CONTROLS)
            FailureKind.MANUAL_CONTROLS
        } else {
            onFailure(FailureKind.CAMERA_CONFIGURATION)
            FailureKind.CAMERA_CONFIGURATION
        }
    }

    fun onBindingFailed(bindingRevision: Long): FailureKind? {
        if (activeBindingRevision != bindingRevision) {
            return null
        }
        requestReady = false
        activeBindingRevision = null
        onFailure(FailureKind.CAMERA_CONFIGURATION)
        return FailureKind.CAMERA_CONFIGURATION
    }

    suspend fun <T> runBinding(
        bindingRevision: Long,
        block: suspend () -> T,
    ): BindingResult<T> {
        return try {
            BindingResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ApertureDebug", "Camera binding failed", e)
            onBindingFailed(bindingRevision)
            BindingResult.Failure
        }
    }
}
