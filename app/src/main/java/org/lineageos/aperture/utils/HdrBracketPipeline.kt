/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object HdrBracketPipeline {
    suspend fun <E, F> collect(
        exposures: List<E>,
        capture: suspend (E) -> ByteArray,
        decode: suspend (Int, ByteArray, F?) -> F,
        onAcquisitionComplete: suspend () -> Unit,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<F> = coroutineScope {
        val frames = ArrayList<F>(exposures.size)
        var pending: Deferred<F>? = null

        for ((index, exposure) in exposures.withIndex()) {
            currentCoroutineContext().ensureActive()
            val bytes = capture(exposure)

            if (index == exposures.lastIndex) {
                onAcquisitionComplete()
            }

            pending?.let { frames.add(it.await()) }
            currentCoroutineContext().ensureActive()

            val first = frames.firstOrNull()
            pending = async(dispatcher) {
                currentCoroutineContext().ensureActive()
                decode(index, bytes, first)
            }
        }

        pending?.let { frames.add(it.await()) }
        frames
    }

    suspend fun <F> collectBurst(
        count: Int,
        awaitFrame: suspend (Int) -> HdrBurstCollector.Frame,
        awaitAcquisition: suspend () -> Unit,
        decode: suspend (
            Int,
            HdrBurstCollector.Frame,
            F?,
        ) -> F,
        onAcquisitionComplete: suspend () -> Unit,
        onAcquisitionAborted: suspend () -> Unit,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<F> = coroutineScope {
        require(count in 2..3) { "HDR burst frame count is unsupported" }
        val released = CompletableDeferred<Unit>()
        val decoder = async(dispatcher) {
            val decoded = ArrayList<F>(count)
            for (index in 0 until count) {
                currentCoroutineContext().ensureActive()
                val frame = awaitFrame(index)
                if (index == count - 1) {
                    released.await()
                }
                currentCoroutineContext().ensureActive()
                decoded.add(decode(index, frame, decoded.firstOrNull()))
            }
            decoded
        }
        var acquisitionReleased = false
        try {
            awaitAcquisition()
            currentCoroutineContext().ensureActive()
            onAcquisitionComplete()
            acquisitionReleased = true
            released.complete(Unit)
            decoder.await()
        } finally {
            if (!acquisitionReleased) {
                decoder.cancel()
                released.cancel()
                withContext(NonCancellable) {
                    onAcquisitionAborted()
                }
            }
        }
    }
}
