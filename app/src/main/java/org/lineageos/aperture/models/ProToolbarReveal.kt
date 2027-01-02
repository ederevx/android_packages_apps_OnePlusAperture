/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Tracks the Pro toolbar reveal request against the camera binding that owns the preview.
 *
 * The reveal is consumed only after a binding for Pro has produced preview readiness. Stream
 * events from an outgoing binding and failed bindings cannot satisfy it.
 */
class ProToolbarReveal {
    private var configuredMode: CameraMode? = null
    private var awaitingPreview = false
    private var previewBindingRevision: Long? = null
    private var currentBindingRevision: Long? = null
    private var currentBindingMode: CameraMode? = null
    private var readyBindingRevision: Long? = null

    val isAwaitingPreview: Boolean
        get() = awaitingPreview

    fun shouldConfigure(mode: CameraMode): Boolean = configuredMode != mode

    fun onModeConfigured(mode: CameraMode) {
        configuredMode = mode
        if (mode != CameraMode.PRO) {
            awaitingPreview = false
            previewBindingRevision = null
            return
        }

        awaitingPreview = true
        previewBindingRevision = currentBindingRevision
            ?.takeIf { currentBindingMode == CameraMode.PRO }
    }

    fun onBindingAttemptStarted() {
        currentBindingRevision = null
        currentBindingMode = null
        readyBindingRevision = null
        previewBindingRevision = null
    }

    fun onBindingStarted(
        revision: Long,
        mode: CameraMode,
    ) {
        currentBindingRevision = revision
        currentBindingMode = mode
        readyBindingRevision = null
        previewBindingRevision = if (awaitingPreview && mode == CameraMode.PRO) {
            revision
        } else {
            null
        }
    }

    fun onPreviewReady(revision: Long) {
        if (revision != currentBindingRevision) {
            return
        }
        readyBindingRevision = revision
    }

    fun shouldReveal(): Boolean {
        val revision = previewBindingRevision ?: return false
        return awaitingPreview &&
                currentBindingRevision == revision &&
                currentBindingMode == CameraMode.PRO &&
                readyBindingRevision == revision
    }

    fun consumeReveal(): Boolean {
        if (!shouldReveal()) {
            return false
        }
        awaitingPreview = false
        previewBindingRevision = null
        return true
    }

    fun onBindingInvalidated(revision: Long) {
        if (currentBindingRevision == revision) {
            currentBindingRevision = null
            currentBindingMode = null
            readyBindingRevision = null
        }
        if (previewBindingRevision == revision) {
            previewBindingRevision = null
        }
    }

    fun onToolbarCancelled() {
        awaitingPreview = false
        previewBindingRevision = null
    }

    fun reset() {
        configuredMode = null
        awaitingPreview = false
        previewBindingRevision = null
        currentBindingRevision = null
        currentBindingMode = null
        readyBindingRevision = null
    }
}
