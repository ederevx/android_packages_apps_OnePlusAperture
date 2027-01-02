/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HdrPreviewWarmupTest {
    @Test
    fun threeResultsWithoutImageRemainPending() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        var bursts = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            warmup.await(1_000L)
            bursts++
        }
        repeat(3) { warmup.onResult() }
        assertFalse(job.isCompleted)
        assertEquals(0, bursts)
        warmup.onImage()
        withTimeout(1_000L) { job.join() }
        assertEquals(1, bursts)
    }

    @Test
    fun imageThenThreeResultsAllowsExactlyOneBurst() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        var bursts = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            warmup.await(1_000L)
            bursts++
        }
        warmup.onImage()
        repeat(2) { warmup.onResult() }
        assertFalse(job.isCompleted)
        assertEquals(0, bursts)
        warmup.onResult()
        withTimeout(1_000L) { job.join() }
        repeat(5) {
            warmup.onImage()
            warmup.onResult()
        }
        assertEquals(1, bursts)
        assertEquals(3, warmup.results)
        assertEquals(1, warmup.images)
    }

    @Test
    fun threeResultsThenImageAllowsExactlyOneBurst() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        var bursts = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            warmup.await(1_000L)
            bursts++
        }
        repeat(3) { warmup.onResult() }
        assertFalse(job.isCompleted)
        warmup.onImage()
        withTimeout(1_000L) { job.join() }
        assertEquals(1, bursts)
    }

    @Test
    fun failureBeforeReadyPreventsBurst() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        val error = IllegalStateException("preview failed")
        var bursts = 0
        assertTrue(warmup.fail(error))
        try {
            warmup.await(1_000L)
            bursts++
            fail("Expected preview failure")
        } catch (e: IllegalStateException) {
            assertEquals("preview failed", e.message)
        }
        assertEquals(0, bursts)
        assertTrue(warmup.isCompleted)
        assertFalse(warmup.fail(IllegalStateException("duplicate")))
    }

    @Test
    fun timeoutPreventsBurstAndTerminatesWarmup() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        try {
            warmup.await(50L)
            fail("Expected preview timeout")
        } catch (_: TimeoutCancellationException) {
        }
        assertTrue(warmup.isCompleted)
        warmup.onImage()
        repeat(3) { warmup.onResult() }
        assertEquals(0, warmup.images)
        assertEquals(0, warmup.results)
    }

    @Test
    fun cancellationReleasesWaiterAndPreventsBurst() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        var bursts = 0
        var cleaned = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                warmup.await(1_000L)
                bursts++
            } finally {
                cleaned = true
            }
        }
        warmup.cancel()
        withTimeout(1_000L) { job.join() }
        assertTrue(cleaned)
        assertTrue(warmup.isCompleted)
        assertEquals(0, bursts)
        warmup.onImage()
        repeat(3) { warmup.onResult() }
        assertEquals(0, warmup.results)
    }

    @Test
    fun secondAwaitRejected() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        warmup.onImage()
        repeat(3) { warmup.onResult() }
        warmup.await(1_000L)
        try {
            warmup.await(1_000L)
            fail("Expected second await rejection")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun invalidRequiredResultCountRejected() {
        try {
            HdrPreviewWarmup(0)
            fail("Expected invalid warmup count rejection")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun additionalCallbacksDoNotRepeatProgress() = runBlocking {
        val warmup = HdrPreviewWarmup(3)
        warmup.onImage()
        repeat(3) { warmup.onResult() }
        warmup.await(1_000L)
        repeat(5) {
            warmup.onImage()
            warmup.onResult()
        }
        assertEquals(3, warmup.results)
        assertEquals(1, warmup.images)
    }
}
