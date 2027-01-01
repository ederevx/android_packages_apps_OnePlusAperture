/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

/**
 * Tracks the frozen HDR preview cover and the fresh ordinary stream that is
 * allowed to replace it. Every observer event carries its binding revision so
 * late events from superseded bindings cannot reveal the preview.
 */
internal class HdrPreviewRestoration {
    private var coverRevision: Long? = null
    private var revealBindingRevision: Long? = null
    private var activeBindingRevision: Long? = null
    private var sawNonStreaming = false
    private var freshStreamReady = false
    private var ordinaryBindingReady = false

    val hasCover: Boolean
        get() = coverRevision != null

    fun coverForCapture(requestRevision: Long) {
        coverRevision = requestRevision
        revealBindingRevision = null
    }

    fun beginBinding(bindingRevision: Long) {
        activeBindingRevision = bindingRevision
        sawNonStreaming = false
        freshStreamReady = false
        ordinaryBindingReady = false
        revealBindingRevision = if (coverRevision != null) bindingRevision else null
    }

    fun onStreamState(
        bindingRevision: Long,
        streaming: Boolean,
    ) {
        if (bindingRevision != activeBindingRevision) {
            return
        }
        if (!streaming) {
            sawNonStreaming = true
            freshStreamReady = false
        } else if (sawNonStreaming) {
            freshStreamReady = true
        }
    }

    fun onBindingReady(bindingRevision: Long) {
        if (bindingRevision == activeBindingRevision) {
            ordinaryBindingReady = true
        }
    }

    fun shouldReveal(
        bindingRevision: Long,
        ownershipRevision: Long?,
        controllerMatches: Boolean,
    ): Boolean {
        if (bindingRevision != activeBindingRevision ||
            !ordinaryBindingReady ||
            !freshStreamReady ||
            coverRevision == null ||
            revealBindingRevision != bindingRevision ||
            ownershipRevision != null ||
            !controllerMatches
        ) {
            return false
        }
        clearCover()
        return true
    }

    fun onRestorationFailure(bindingRevision: Long): Boolean {
        if (bindingRevision != revealBindingRevision) {
            return false
        }
        val cleared = coverRevision != null
        clearCover()
        return cleared
    }

    private fun clearCover() {
        coverRevision = null
        revealBindingRevision = null
        freshStreamReady = false
        sawNonStreaming = false
        ordinaryBindingReady = false
    }
}
