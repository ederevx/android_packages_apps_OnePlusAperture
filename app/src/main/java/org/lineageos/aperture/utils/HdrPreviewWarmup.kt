/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

internal class HdrPreviewWarmup(
    private val requiredResults: Int,
) {
    init {
        require(requiredResults > 0)
    }

    private val ready = CompletableDeferred<Unit>()
    private val awaiting = AtomicBoolean(false)

    var results: Int = 0
        private set

    var images: Int = 0
        private set

    val isCompleted: Boolean
        get() = ready.isCompleted

    fun onResult() {
        if (ready.isCompleted) return
        results++
        checkReady()
    }

    fun onImage() {
        if (ready.isCompleted) return
        images++
        checkReady()
    }

    private fun checkReady() {
        if (results >= requiredResults && images >= 1) {
            ready.complete(Unit)
        }
    }

    suspend fun await(timeoutMs: Long) {
        require(timeoutMs > 0)
        check(awaiting.compareAndSet(false, true)) {
            "HDR preview warmup already awaited"
        }
        try {
            withTimeout(timeoutMs) {
                ready.await()
            }
        } finally {
            if (!ready.isCompleted) {
                ready.cancel()
            }
        }
    }

    fun fail(error: Throwable): Boolean =
        ready.completeExceptionally(error)

    fun cancel() {
        ready.cancel()
    }
}
