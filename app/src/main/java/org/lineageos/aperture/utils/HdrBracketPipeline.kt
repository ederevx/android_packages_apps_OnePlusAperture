/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
        decode: suspend (
            Int,
            HdrBurstCollector.Frame,
            F?,
        ) -> F,
        onAcquisitionComplete: suspend () -> Unit,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): List<F> = coroutineScope {
        require(count in 2..3) { "HDR burst frame count is unsupported" }
        val frames = ArrayList<F>(count)
        var pending: Deferred<F>? = null
        for (index in 0 until count) {
            currentCoroutineContext().ensureActive()
            val frame = awaitFrame(index)
            if (index == count - 1) {
                onAcquisitionComplete()
            }
            pending?.let { frames.add(it.await()) }
            currentCoroutineContext().ensureActive()
            val first = frames.firstOrNull()
            pending = async(dispatcher) {
                currentCoroutineContext().ensureActive()
                decode(index, frame, first)
            }
        }
        pending?.let { frames.add(it.await()) }
        frames
    }
}
