/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeoutException

/**
 * Matches Camera2 capture results and JPEG images by sensor timestamp and
 * delivers frames in requested exposure order without retaining unbounded
 * compressed data.
 */
internal class HdrBurstCollector(
    private val frameCount: Int,
    private val maxEncodedBytes: Long,
) {
    data class Result(
        val index: Int,
        val timestampNs: Long,
        val exposureTimeNs: Long,
        val sensitivity: Int,
    )

    data class Frame(
        val result: Result,
        val jpeg: ByteArray,
    )

    private val lock = Any()
    private val frames = Array(frameCount) { CompletableDeferred<Frame>() }
    private val acquisitionComplete = CompletableDeferred<Long>()
    private var matchedCount = 0
    private var completedAtNs: Long? = null
    private val results = HashMap<Long, Result>()
    private val images = HashMap<Long, ByteArray>()
    private val seenResultTimestamps = HashSet<Long>()
    private val seenImageTimestamps = HashSet<Long>()
    private val seenIndices = BooleanArray(frameCount)
    private var pendingBytes = 0L
    private var failure: Throwable? = null
    private var closed = false

    init {
        require(frameCount in 2..3) { "HDR burst frame count is unsupported" }
        require(maxEncodedBytes > 0L) { "HDR burst encoded byte budget must be positive" }
    }

    fun onResult(result: Result) {
        synchronized(lock) {
            if (closed || failure != null) return
            if (result.index !in 0 until frameCount) {
                failLocked(IllegalArgumentException("HDR burst result index is out of range"))
                return
            }
            if (result.timestampNs <= 0L ||
                result.exposureTimeNs <= 0L ||
                result.sensitivity <= 0
            ) {
                failLocked(IllegalArgumentException("HDR burst result metadata is invalid"))
                return
            }
            if (seenIndices[result.index]) {
                failLocked(IllegalStateException("Duplicate HDR burst result index"))
                return
            }
            if (results.containsKey(result.timestampNs) ||
                result.timestampNs in seenResultTimestamps
            ) {
                failLocked(IllegalStateException("Duplicate HDR burst result timestamp"))
                return
            }
            if (results.size >= frameCount) {
                failLocked(IllegalStateException("Too many unmatched HDR burst results"))
                return
            }
            seenIndices[result.index] = true
            seenResultTimestamps.add(result.timestampNs)
            results[result.timestampNs] = result
            matchLocked(result.timestampNs)
        }
    }

    fun onImage(timestampNs: Long, jpeg: ByteArray) {
        synchronized(lock) {
            if (closed || failure != null) return
            if (timestampNs <= 0L || jpeg.isEmpty()) {
                failLocked(IllegalArgumentException("HDR burst image is invalid"))
                return
            }
            if (images.containsKey(timestampNs) ||
                timestampNs in seenImageTimestamps
            ) {
                failLocked(IllegalStateException("Duplicate HDR burst image timestamp"))
                return
            }
            if (images.size >= frameCount) {
                failLocked(IllegalStateException("Too many unmatched HDR burst images"))
                return
            }
            val size = jpeg.size.toLong()
            if (size > maxEncodedBytes - pendingBytes) {
                failLocked(IllegalStateException("HDR burst encoded byte budget exceeded"))
                return
            }
            seenImageTimestamps.add(timestampNs)
            images[timestampNs] = jpeg
            pendingBytes += size
            matchLocked(timestampNs)
        }
    }

    fun fail(cause: Throwable) {
        synchronized(lock) {
            failLocked(cause)
        }
    }

    suspend fun awaitFrame(index: Int): Frame {
        if (index !in 0 until frameCount) {
            throw IllegalArgumentException("HDR burst frame index is out of range")
        }
        return frames[index].await()
    }

    suspend fun awaitAcquisitionComplete(): Long = acquisitionComplete.await()

    fun acquisitionCompletedAtNs(): Long? =
        synchronized(lock) { completedAtNs }

    suspend fun awaitAcquisitionBefore(deadlineNs: Long): Long {
        val remainingNs = deadlineNs - System.nanoTime()
        val completed = if (remainingNs > 0L) {
            val remainingMs = (remainingNs + 999_999L) / 1_000_000L
            withTimeoutOrNull(remainingMs) {
                awaitAcquisitionComplete()
            }
        } else {
            null
        }
        currentCoroutineContext().ensureActive()
        val receivedAt = completed ?: acquisitionCompletedAtNs()
        if (receivedAt == null || receivedAt - deadlineNs > 0L) {
            throw TimeoutException("HDR Camera2 burst acquisition timed out")
        }
        return receivedAt
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            results.clear()
            images.clear()
            seenResultTimestamps.clear()
            seenImageTimestamps.clear()
            pendingBytes = 0L
            val cause = IllegalStateException("HDR burst collector closed")
            acquisitionComplete.completeExceptionally(cause)
            for (frame in frames) {
                if (!frame.isCompleted) {
                    frame.completeExceptionally(cause)
                }
            }
        }
    }

    private fun failLocked(cause: Throwable) {
        if (closed || failure != null) return
        failure = cause
        results.clear()
        images.clear()
        seenResultTimestamps.clear()
        seenImageTimestamps.clear()
        pendingBytes = 0L
        acquisitionComplete.completeExceptionally(cause)
        for (frame in frames) {
            if (!frame.isCompleted) {
                frame.completeExceptionally(cause)
            }
        }
    }

    private fun matchLocked(timestampNs: Long) {
        val result = results[timestampNs] ?: return
        val jpeg = images[timestampNs] ?: return
        results.remove(timestampNs)
        images.remove(timestampNs)
        pendingBytes -= jpeg.size.toLong()
        if (pendingBytes < 0L) pendingBytes = 0L
        val deferred = frames[result.index]
        if (deferred.isCompleted) {
            failLocked(IllegalStateException("Duplicate HDR burst frame delivery"))
            return
        }
        matchedCount++
        val matchedAtNs = if (matchedCount == frameCount) {
            System.nanoTime()
        } else {
            null
        }
        deferred.complete(Frame(result, jpeg))
        if (matchedAtNs != null) {
            completedAtNs = matchedAtNs
            acquisitionComplete.complete(matchedAtNs)
        }
    }
}
