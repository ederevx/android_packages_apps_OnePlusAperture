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
}
