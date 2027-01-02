/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

/**
 * Owns acquired bracket images and result metadata until they are matched by
 * timestamp, copied by the caller, and released. All ownership transitions
 * are serialized so reader teardown cannot invalidate an active copy.
 */
internal class HdrBracketPairing<I : AutoCloseable, M>(
    private val frameCount: Int,
    private val imageTimestamp: (I) -> Long,
    private val resultTimestamp: (M) -> Long,
    private val onMatched: (Int, I, M) -> Unit,
    private val onFailure: (Throwable) -> Unit,
) : AutoCloseable {
    private val lock = Any()
    private var closed = false
    private val pendingImages = mutableMapOf<Long, I>()
    private val pendingResults = mutableMapOf<Int, M>()
    private val seenImages = mutableSetOf<Long>()
    private val seenResults = mutableSetOf<Int>()
    private val resultTimestamps = mutableMapOf<Int, Long>()

    fun onImage(image: I) {
        synchronized(lock) {
            if (closed) {
                runCatching { image.close() }
                return
            }
            val timestamp = imageTimestamp(image)
            if (!seenImages.add(timestamp)) {
                runCatching { image.close() }
                onFailure(IllegalStateException("Duplicate HDR image"))
                return
            }
            val resultIndex = pendingResults.entries
                .firstOrNull { resultTimestamp(it.value) == timestamp }
                ?.key
            if (resultIndex == null) {
                pendingImages[timestamp] = image
                return
            }
            val metadata = pendingResults.remove(resultIndex) ?: return
            complete(resultIndex, image, metadata)
        }
    }

    fun onResult(index: Int, metadata: M) {
        synchronized(lock) {
            if (closed) return
            if (index !in 0 until frameCount) {
                onFailure(IllegalStateException("Invalid HDR result index"))
                return
            }
            if (!seenResults.add(index)) {
                onFailure(IllegalStateException("Duplicate HDR capture result"))
                return
            }
            val timestamp = resultTimestamp(metadata)
            if (resultTimestamps.values.any { it == timestamp }) {
                onFailure(
                    IllegalStateException(
                        "Duplicate HDR capture result timestamp",
                    ),
                )
                return
            }
            resultTimestamps[index] = timestamp
            val image = pendingImages.remove(timestamp)
            if (image == null) {
                pendingResults[index] = metadata
                return
            }
            complete(index, image, metadata)
        }
    }

    private fun complete(index: Int, image: I, metadata: M) {
        try {
            onMatched(index, image, metadata)
        } catch (error: Throwable) {
            onFailure(error)
        } finally {
            runCatching { image.close() }
        }
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            for (image in pendingImages.values) {
                runCatching { image.close() }
            }
            pendingImages.clear()
            pendingResults.clear()
            seenImages.clear()
            seenResults.clear()
            resultTimestamps.clear()
        }
    }
}
