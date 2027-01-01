/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class HdrBracketPipelineTest {
    private companion object {
        const val TEST_TIMEOUT_MS = 5_000L
    }

    private data class FrameMetadata(val sampleSize: Int)

    @Test
    fun capturesRemainSequential() = runBlocking {
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val captures = AtomicInteger()
        val frames = HdrBracketPipeline.collect<Int, Pair<Int, Int>>(
            exposures = listOf(0, 1, 2),
            capture = { index ->
                captures.incrementAndGet()
                val current = active.incrementAndGet()
                maximum.accumulateAndGet(current) { previous, candidate ->
                    maxOf(previous, candidate)
                }
                active.decrementAndGet()
                byteArrayOf(index.toByte())
            },
            decode = { index, bytes, _ -> index to bytes.size },
            onAcquisitionComplete = {},
        )
        assertEquals(3, captures.get())
        assertEquals(1, maximum.get())
        assertEquals(listOf(0 to 1, 1 to 1, 2 to 1), frames)
    }

    @Test
    fun decodingOverlapsSubsequentCapture() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val secondCaptureStarted = CompletableDeferred<Unit>()
            val firstDecodeStarted = CompletableDeferred<Unit>()
            val frames = HdrBracketPipeline.collect<Int, Pair<Int, Int>>(
                exposures = listOf(0, 1),
                capture = { index ->
                    if (index == 1) {
                        secondCaptureStarted.complete(Unit)
                        firstDecodeStarted.await()
                    }
                    byteArrayOf(index.toByte())
                },
                decode = { index, bytes, _ ->
                    if (index == 0) {
                        firstDecodeStarted.complete(Unit)
                        secondCaptureStarted.await()
                    }
                    index to bytes.size
                },
                onAcquisitionComplete = {},
                dispatcher = Dispatchers.Default,
            )
            assertEquals(listOf(0 to 1, 1 to 1), frames)
        }
    }

    @Test
    fun acquisitionCompletionRunsExactlyOnce() = runBlocking {
        val completions = AtomicInteger()
        HdrBracketPipeline.collect<Int, Int>(
            exposures = listOf(0, 1, 2),
            capture = { byteArrayOf(it.toByte()) },
            decode = { index, _, _ -> index },
            onAcquisitionComplete = {
                completions.incrementAndGet()
            },
        )
        assertEquals(1, completions.get())
    }

    @Test
    fun acquisitionCompletesBeforeFinalDecodeFinishes() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val finalDecodeStarted = CompletableDeferred<Unit>()
            val releaseFinalDecode = CompletableDeferred<Unit>()
            val acquisitionDone = CompletableDeferred<Unit>()
            val job = launch {
                HdrBracketPipeline.collect<Int, Int>(
                    exposures = listOf(0, 1),
                    capture = { byteArrayOf(it.toByte()) },
                    decode = { index, _, _ ->
                        if (index == 1) {
                            finalDecodeStarted.complete(Unit)
                            releaseFinalDecode.await()
                        }
                        index
                    },
                    onAcquisitionComplete = {
                        acquisitionDone.complete(Unit)
                    },
                    dispatcher = Dispatchers.Default,
                )
            }
            finalDecodeStarted.await()
            acquisitionDone.await()
            releaseFinalDecode.complete(Unit)
            job.join()
        }
    }

    @Test
    fun captureFailureDoesNotSignalAcquisitionCompletion() = runBlocking {
        val completions = AtomicInteger()
        try {
            HdrBracketPipeline.collect<Int, Int>(
                exposures = listOf(0, 1),
                capture = { index ->
                    if (index == 1) error("capture failed")
                    byteArrayOf(index.toByte())
                },
                decode = { index, _, _ -> index },
                onAcquisitionComplete = {
                    completions.incrementAndGet()
                },
            )
            fail("Expected capture failure")
        } catch (_: IllegalStateException) {
        }
        assertEquals(0, completions.get())
    }

    @Test
    fun cancellationDoesNotBeginAnotherCapture() = runBlocking {
        val captures = AtomicInteger()
        try {
            HdrBracketPipeline.collect<Int, Int>(
                exposures = listOf(0, 1),
                capture = {
                    captures.incrementAndGet()
                    currentCoroutineContext().ensureActive()
                    throw CancellationException("cancelled")
                },
                decode = { index, _, _ -> index },
                onAcquisitionComplete = {},
            )
            fail("Expected cancellation")
        } catch (_: CancellationException) {
        }
        assertEquals(1, captures.get())
    }

    @Test
    fun releaseFailurePreventsFinalDecode() = runBlocking {
        val finalDecodes = AtomicInteger()
        try {
            HdrBracketPipeline.collect<Int, Int>(
                exposures = listOf(0, 1),
                capture = { byteArrayOf(it.toByte()) },
                decode = { index, _, _ ->
                    if (index == 1) finalDecodes.incrementAndGet()
                    index
                },
                onAcquisitionComplete = { error("release failed") },
                dispatcher = Dispatchers.Default,
            )
            fail("Expected release failure")
        } catch (_: IllegalStateException) {
        }
        assertEquals(0, finalDecodes.get())
    }

    @Test
    fun decoderFailureWhileNextCaptureWaitsPropagates() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val secondCaptureStarted = CompletableDeferred<Unit>()
            val captureCancelled = CompletableDeferred<Unit>()
            val completions = AtomicInteger()
            var failure: IllegalStateException? = null
            try {
                HdrBracketPipeline.collect<Int, Nothing>(
                    exposures = listOf(0, 1),
                    capture = { index ->
                        if (index == 1) {
                            secondCaptureStarted.complete(Unit)
                            try {
                                awaitCancellation()
                            } finally {
                                captureCancelled.complete(Unit)
                            }
                        }
                        byteArrayOf(index.toByte())
                    },
                    decode = { _, _, _ ->
                        secondCaptureStarted.await()
                        error("decode failed")
                    },
                    onAcquisitionComplete = {
                        completions.incrementAndGet()
                    },
                    dispatcher = Dispatchers.Default,
                )
                fail("Expected decode failure")
            } catch (e: IllegalStateException) {
                failure = e
            }
            assertEquals("decode failed", failure?.message)
            assertTrue(captureCancelled.isCompleted)
            assertEquals(0, completions.get())
        }
    }

    @Test
    fun parentCancellationWaitsForActiveDecoderCleanup() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val decoderStarted = CompletableDeferred<Unit>()
            val cleanupEntered = CompletableDeferred<Unit>()
            val releaseCleanup = CompletableDeferred<Unit>()
            val cleanupFinished = CompletableDeferred<Unit>()
            val job = launch {
                HdrBracketPipeline.collect<Int, Int>(
                    exposures = listOf(0, 1),
                    capture = { index ->
                        if (index == 0) {
                            byteArrayOf(0)
                        } else {
                            awaitCancellation()
                        }
                    },
                    decode = { _, _, _ ->
                        decoderStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            withContext(NonCancellable) {
                                cleanupEntered.complete(Unit)
                                releaseCleanup.await()
                            }
                            cleanupFinished.complete(Unit)
                        }
                        0
                    },
                    onAcquisitionComplete = {},
                    dispatcher = Dispatchers.Default,
                )
            }
            try {
                decoderStarted.await()
                job.cancel()
                cleanupEntered.await()
                assertFalse(job.isCompleted)
            } finally {
                releaseCleanup.complete(Unit)
            }
            job.join()
            assertTrue(cleanupFinished.isCompleted)
        }
    }

    @Test
    fun maximumSimultaneousDecodersIsOne() = runBlocking {
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        HdrBracketPipeline.collect<Int, Int>(
            exposures = listOf(0, 1, 2),
            capture = { index ->
                byteArrayOf(index.toByte())
            },
            decode = { index, _, _ ->
                val current = active.incrementAndGet()
                maximum.accumulateAndGet(current) { previous, candidate ->
                    maxOf(previous, candidate)
                }
                active.decrementAndGet()
                index
            },
            onAcquisitionComplete = {},
        )
        assertEquals(1, maximum.get())
    }

    @Test
    fun firstFrameMetadataIsReused() = runBlocking {
        val seen = mutableListOf<Int?>()
        HdrBracketPipeline.collect<Int, FrameMetadata>(
            exposures = listOf(0, 1, 2),
            capture = { index -> byteArrayOf(index.toByte()) },
            decode = { index, _, first ->
                seen.add(first?.sampleSize)
                FrameMetadata(
                    if (index == 0) 4 else first!!.sampleSize,
                )
            },
            onAcquisitionComplete = {},
        )
        assertEquals(listOf(null, 4, 4), seen)
    }

    @Test
    fun twoFrameFallbackReleasesAfterSecondCapture() = runBlocking {
        val completions = AtomicInteger()
        val order = mutableListOf<String>()
        HdrBracketPipeline.collect<Int, Int>(
            exposures = listOf(0, 1),
            capture = { index ->
                order.add("capture$index")
                byteArrayOf(index.toByte())
            },
            decode = { index, _, _ -> index },
            onAcquisitionComplete = {
                order.add("release")
                completions.incrementAndGet()
            },
        )
        assertEquals(1, completions.get())
        assertEquals("release", order.last())
    }

    @Test
    fun threeFrameBracketReleasesAfterThirdCapture() = runBlocking {
        val releasesAfter = AtomicInteger()
        val captures = AtomicInteger()
        HdrBracketPipeline.collect<Int, Int>(
            exposures = listOf(0, 1, 2),
            capture = { index ->
                captures.incrementAndGet()
                byteArrayOf(index.toByte())
            },
            decode = { index, _, _ -> index },
            onAcquisitionComplete = {
                releasesAfter.set(captures.get())
            },
        )
        assertEquals(3, releasesAfter.get())
    }

    @Test
    fun collectBurstDeliversOrderedFramesAndReleasesBeforeFinalDecode() = runBlocking {
        val order = mutableListOf<String>()
        val releases = AtomicInteger()
        val frames = HdrBracketPipeline.collectBurst<Int>(
            count = 3,
            awaitFrame = { index ->
                order.add("acquire$index")
                HdrBurstCollector.Frame(
                    HdrBurstCollector.Result(
                        index = index,
                        timestampNs = 100L + index,
                        exposureTimeNs = 10_000_000L,
                        sensitivity = 100,
                    ),
                    byteArrayOf(index.toByte()),
                )
            },
            decode = { index, _, _ ->
                order.add("decode$index")
                index
            },
            onAcquisitionComplete = {
                order.add("release")
                releases.incrementAndGet()
            },
        )
        assertEquals(listOf(0, 1, 2), frames)
        assertEquals(1, releases.get())
        assertTrue(order.indexOf("release") < order.indexOf("decode2"))
        assertTrue(order.indexOf("acquire2") < order.indexOf("decode2"))
    }

    @Test
    fun collectBurstUsesOneDecoderAtATime() = runBlocking {
        val active = AtomicInteger()
        val maximum = AtomicInteger()
        val frames = HdrBracketPipeline.collectBurst<Int>(
            count = 3,
            awaitFrame = { index ->
                HdrBurstCollector.Frame(
                    HdrBurstCollector.Result(
                        index = index,
                        timestampNs = 100L + index,
                        exposureTimeNs = 10_000_000L,
                        sensitivity = 100,
                    ),
                    byteArrayOf(index.toByte()),
                )
            },
            decode = { index, _, _ ->
                val current = active.incrementAndGet()
                maximum.accumulateAndGet(current) { previous, candidate ->
                    maxOf(previous, candidate)
                }
                active.decrementAndGet()
                index
            },
            onAcquisitionComplete = {},
            dispatcher = Dispatchers.Default,
        )
        assertEquals(listOf(0, 1, 2), frames)
        assertEquals(1, maximum.get())
    }

    @Test
    fun collectBurstRejectsUnsupportedFrameCount() = runBlocking {
        try {
            HdrBracketPipeline.collectBurst<Int>(
                count = 1,
                awaitFrame = { error("unused") },
                decode = { _, _, _ -> 0 },
                onAcquisitionComplete = {},
            )
            fail("Expected unsupported frame count")
        } catch (_: IllegalArgumentException) {
        }
    }
}
