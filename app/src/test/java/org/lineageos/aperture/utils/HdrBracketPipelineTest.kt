/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
import java.util.Collections
import java.util.concurrent.TimeoutException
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

    private fun collectorResult(index: Int, timestamp: Long = 100L + index) =
        HdrBurstCollector.Result(
            index = index,
            timestampNs = timestamp,
            exposureTimeNs = 10_000_000L,
            sensitivity = 100,
        )

    private fun burstFrame(index: Int) =
        HdrBurstCollector.Frame(
            collectorResult(index),
            byteArrayOf(index.toByte()),
        )

    private fun deliverFrame(collector: HdrBurstCollector, index: Int) {
        val timestamp = 100L + index
        collector.onResult(collectorResult(index, timestamp))
        collector.onImage(timestamp, byteArrayOf(index.toByte()))
    }

    @Test
    fun collectBurstDeliversOrderedFramesAndReleasesBeforeFinalDecode() = runBlocking {
        val order = Collections.synchronizedList(mutableListOf<String>())
        val releases = AtomicInteger()
        val frames = HdrBracketPipeline.collectBurst<Int>(
            count = 3,
            awaitFrame = { index ->
                order.add("acquire$index")
                burstFrame(index)
            },
            awaitAcquisition = { order.add("acquire2") },
            decode = { index, _, _ ->
                order.add("decode$index")
                index
            },
            onAcquisitionComplete = {
                order.add("release")
                releases.incrementAndGet()
            },
            onAcquisitionAborted = {},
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
            awaitFrame = { index -> burstFrame(index) },
            awaitAcquisition = {},
            decode = { index, _, _ ->
                val current = active.incrementAndGet()
                maximum.accumulateAndGet(current) { previous, candidate ->
                    maxOf(previous, candidate)
                }
                active.decrementAndGet()
                index
            },
            onAcquisitionComplete = {},
            onAcquisitionAborted = {},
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
                awaitAcquisition = {},
                decode = { _, _, _ -> 0 },
                onAcquisitionComplete = {},
                onAcquisitionAborted = {},
            )
            fail("Expected unsupported frame count")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun timelyBurstReleasesWhileFirstDecodeIsBlocked() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val collector = HdrBurstCollector(3, 1024L)
            val decodeStarted = CompletableDeferred<Unit>()
            val releaseDecode = CompletableDeferred<Unit>()
            val released = CompletableDeferred<Unit>()
            val deadlineArmed = CompletableDeferred<Unit>()
            val aborted = AtomicInteger()
            val job = async {
                HdrBracketPipeline.collectBurst<Int>(
                    count = 3,
                    awaitFrame = collector::awaitFrame,
                    awaitAcquisition = {
                        decodeStarted.await()
                        val deadlineNs = System.nanoTime() + 500_000_000L
                        deadlineArmed.complete(Unit)
                        collector.awaitAcquisitionBefore(deadlineNs)
                    },
                    decode = { index, _, _ ->
                        if (index == 0) {
                            decodeStarted.complete(Unit)
                            releaseDecode.await()
                        }
                        index
                    },
                    onAcquisitionComplete = { released.complete(Unit) },
                    onAcquisitionAborted = { aborted.incrementAndGet() },
                    dispatcher = Dispatchers.Default,
                )
            }
            deliverFrame(collector, 0)
            decodeStarted.await()
            deadlineArmed.await()
            deliverFrame(collector, 1)
            deliverFrame(collector, 2)
            released.await()
            delay(600L)
            assertEquals(0, aborted.get())
            assertFalse(job.isCompleted)
            releaseDecode.complete(Unit)
            assertEquals(listOf(0, 1, 2), job.await())
            collector.close()
        }
    }

    @Test
    fun missingThirdFrameTimesOutDuringBlockedDecode() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val collector = HdrBurstCollector(3, 1024L)
            val decodeStarted = CompletableDeferred<Unit>()
            val releaseDecode = CompletableDeferred<Unit>()
            val decoderExited = CompletableDeferred<Unit>()
            val deadlineArmed = CompletableDeferred<Unit>()
            val aborted = CompletableDeferred<Unit>()
            val completions = AtomicInteger()
            val failure = CompletableDeferred<Throwable>()
            val job = launch {
                try {
                    HdrBracketPipeline.collectBurst<Int>(
                        count = 3,
                        awaitFrame = collector::awaitFrame,
                        awaitAcquisition = {
                            decodeStarted.await()
                            val deadlineNs = System.nanoTime() + 500_000_000L
                            deadlineArmed.complete(Unit)
                            collector.awaitAcquisitionBefore(deadlineNs)
                        },
                        decode = { index, _, _ ->
                            if (index == 0) {
                                decodeStarted.complete(Unit)
                                try {
                                    withContext(NonCancellable) {
                                        releaseDecode.await()
                                    }
                                } finally {
                                    decoderExited.complete(Unit)
                                }
                            }
                            index
                        },
                        onAcquisitionComplete = { completions.incrementAndGet() },
                        onAcquisitionAborted = { aborted.complete(Unit) },
                        dispatcher = Dispatchers.Default,
                    )
                    failure.complete(AssertionError("Expected timeout"))
                } catch (e: Throwable) {
                    failure.complete(e)
                }
            }
            try {
                deliverFrame(collector, 0)
                decodeStarted.await()
                deadlineArmed.await()
                deliverFrame(collector, 1)
                aborted.await()
                assertFalse(decoderExited.isCompleted)
                assertEquals(0, completions.get())
            } finally {
                releaseDecode.complete(Unit)
            }
            val error = failure.await()
            job.join()
            assertTrue(error is TimeoutException)
            collector.close()
        }
    }

    @Test
    fun cancellationDuringAcquisitionReleasesSession() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val collector = HdrBurstCollector(3, 1024L)
            val acquisitionStarted = CompletableDeferred<Unit>()
            val aborted = AtomicInteger()
            val completed = AtomicInteger()
            val job = launch {
                HdrBracketPipeline.collectBurst<Int>(
                    count = 3,
                    awaitFrame = collector::awaitFrame,
                    awaitAcquisition = {
                        acquisitionStarted.complete(Unit)
                        awaitCancellation()
                    },
                    decode = { index, _, _ -> index },
                    onAcquisitionComplete = { completed.incrementAndGet() },
                    onAcquisitionAborted = {
                        aborted.incrementAndGet()
                        collector.close()
                    },
                    dispatcher = Dispatchers.Default,
                )
            }
            acquisitionStarted.await()
            job.cancelAndJoin()
            assertEquals(1, aborted.get())
            assertEquals(0, completed.get())
            try {
                collector.awaitAcquisitionComplete()
                fail("Expected closed collector failure")
            } catch (_: IllegalStateException) {
            }
        }
    }

    @Test
    fun cancellationDuringDeferredDecodingPreservesRelease() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val collector = HdrBurstCollector(3, 1024L)
            val releaseDone = CompletableDeferred<Unit>()
            val decodeStarted = CompletableDeferred<Unit>()
            val aborted = AtomicInteger()
            val completed = AtomicInteger()
            val job = launch {
                HdrBracketPipeline.collectBurst<Int>(
                    count = 3,
                    awaitFrame = collector::awaitFrame,
                    awaitAcquisition = {
                        collector.awaitAcquisitionBefore(
                            System.nanoTime() + 1_000_000_000L
                        )
                    },
                    decode = { index, _, _ ->
                        if (index == 0) {
                            decodeStarted.complete(Unit)
                            awaitCancellation()
                        }
                        index
                    },
                    onAcquisitionComplete = {
                        completed.incrementAndGet()
                        releaseDone.complete(Unit)
                    },
                    onAcquisitionAborted = { aborted.incrementAndGet() },
                    dispatcher = Dispatchers.Default,
                )
            }
            deliverFrame(collector, 0)
            decodeStarted.await()
            deliverFrame(collector, 1)
            deliverFrame(collector, 2)
            releaseDone.await()
            assertEquals(1, completed.get())
            job.cancelAndJoin()
            assertEquals(0, aborted.get())
            assertEquals(1, completed.get())
            collector.close()
        }
    }

    @Test
    fun decoderFailureAbortsOutstandingAcquisition() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val aborted = AtomicInteger()
            val failure = CompletableDeferred<Throwable>()
            val job = launch {
                try {
                    HdrBracketPipeline.collectBurst<Int>(
                        count = 2,
                        awaitFrame = { index -> burstFrame(index) },
                        awaitAcquisition = { awaitCancellation() },
                        decode = { _, _, _ -> error("decode failed") },
                        onAcquisitionComplete = {},
                        onAcquisitionAborted = { aborted.incrementAndGet() },
                        dispatcher = Dispatchers.Default,
                    )
                    failure.complete(AssertionError("Expected decode failure"))
                } catch (e: Throwable) {
                    failure.complete(e)
                }
            }
            val error = failure.await()
            job.join()
            assertTrue(error is IllegalStateException)
            assertEquals("decode failed", error.message)
            assertEquals(1, aborted.get())
        }
    }

    @Test
    fun releaseFailurePreventsFinalBurstDecode() = runBlocking {
        val finalDecodes = AtomicInteger()
        val aborted = AtomicInteger()
        try {
            HdrBracketPipeline.collectBurst<Int>(
                count = 2,
                awaitFrame = { index -> burstFrame(index) },
                awaitAcquisition = {},
                decode = { index, _, _ ->
                    if (index == 1) finalDecodes.incrementAndGet()
                    index
                },
                onAcquisitionComplete = { error("release failed") },
                onAcquisitionAborted = { aborted.incrementAndGet() },
                dispatcher = Dispatchers.Default,
            )
            fail("Expected release failure")
        } catch (e: IllegalStateException) {
            assertEquals("release failed", e.message)
        }
        assertEquals(0, finalDecodes.get())
        assertEquals(1, aborted.get())
    }

    @Test
    fun twoFrameBurstReleasesIndependentlyOfDecode() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val collector = HdrBurstCollector(2, 1024L)
            val releaseDone = CompletableDeferred<Unit>()
            val decodeStarted = CompletableDeferred<Unit>()
            val releaseDecode = CompletableDeferred<Unit>()
            val job = async {
                HdrBracketPipeline.collectBurst<Int>(
                    count = 2,
                    awaitFrame = collector::awaitFrame,
                    awaitAcquisition = {
                        collector.awaitAcquisitionBefore(
                            System.nanoTime() + 500_000_000L
                        )
                    },
                    decode = { index, _, _ ->
                        if (index == 0) {
                            decodeStarted.complete(Unit)
                            releaseDecode.await()
                        }
                        index
                    },
                    onAcquisitionComplete = { releaseDone.complete(Unit) },
                    onAcquisitionAborted = {},
                    dispatcher = Dispatchers.Default,
                )
            }
            deliverFrame(collector, 0)
            decodeStarted.await()
            deliverFrame(collector, 1)
            releaseDone.await()
            assertFalse(job.isCompleted)
            releaseDecode.complete(Unit)
            assertEquals(listOf(0, 1), job.await())
            collector.close()
        }
    }
}
