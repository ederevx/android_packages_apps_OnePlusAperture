/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrBracketPairingTest {
    private class FakeImage(val timestamp: Long) : AutoCloseable {
        var closed = 0
        override fun close() {
            closed += 1
        }
    }

    private data class FakeResult(val timestamp: Long)

    private fun pairing(
        failures: MutableList<Throwable>,
        matched: MutableList<Triple<Int, Long, Long>>,
        onMatch: (Int, FakeImage, FakeResult) -> Unit = { _, _, _ -> },
    ) = HdrBracketPairing<FakeImage, FakeResult>(
        frameCount = 3,
        imageTimestamp = { it.timestamp },
        resultTimestamp = { it.timestamp },
        onMatched = { index, image, result ->
            matched.add(Triple(index, image.timestamp, result.timestamp))
            onMatch(index, image, result)
        },
        onFailure = { failures.add(it) },
    )

    @Test
    fun imageFirstMatchesOnce() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched)
        val image = FakeImage(10L)
        p.onImage(image)
        p.onResult(0, FakeResult(10L))
        assertTrue(failures.isEmpty())
        assertEquals(listOf(Triple(0, 10L, 10L)), matched)
        assertEquals(1, image.closed)
    }

    @Test
    fun resultFirstMatchesOnce() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched)
        val image = FakeImage(11L)
        p.onResult(1, FakeResult(11L))
        p.onImage(image)
        assertTrue(failures.isEmpty())
        assertEquals(listOf(Triple(1, 11L, 11L)), matched)
        assertEquals(1, image.closed)
    }

    @Test
    fun interleavedOutOfOrderAssociatesCorrectIndices() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched)
        val a = FakeImage(20L)
        val b = FakeImage(21L)
        val c = FakeImage(22L)
        p.onImage(c)
        p.onResult(2, FakeResult(22L))
        p.onResult(0, FakeResult(20L))
        p.onImage(b)
        p.onResult(1, FakeResult(21L))
        p.onImage(a)
        assertTrue(failures.isEmpty())
        assertEquals(
            setOf(
                Triple(0, 20L, 20L),
                Triple(1, 21L, 21L),
                Triple(2, 22L, 22L),
            ),
            matched.toSet(),
        )
        assertEquals(1, a.closed)
        assertEquals(1, b.closed)
        assertEquals(1, c.closed)
    }

    @Test
    fun duplicateImageFailsImmediately() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched)
        val a = FakeImage(30L)
        val b = FakeImage(30L)
        p.onImage(a)
        p.onImage(b)
        assertEquals(1, failures.size)
        assertEquals("Duplicate HDR image", failures.single().message)
        assertEquals(1, b.closed)
        p.close()
        assertEquals(1, a.closed)
    }

    @Test
    fun duplicateResultIndexAndTimestampFail() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched)
        p.onResult(0, FakeResult(40L))
        p.onResult(0, FakeResult(41L))
        p.onResult(1, FakeResult(40L))
        assertEquals(2, failures.size)
        assertEquals("Duplicate HDR capture result", failures[0].message)
        assertEquals(
            "Duplicate HDR capture result timestamp",
            failures[1].message,
        )
    }

    @Test
    fun copyFailurePropagatesAndReleasesImage() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched) { _, _, _ ->
            error("copy failed")
        }
        val image = FakeImage(50L)
        p.onImage(image)
        p.onResult(0, FakeResult(50L))
        assertEquals(1, failures.size)
        assertEquals("copy failed", failures.single().message)
        assertEquals(1, image.closed)
    }

    @Test
    fun closeReleasesPendingImagesAndLateImage() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val p = pairing(failures, matched)
        val pending = FakeImage(60L)
        p.onImage(pending)
        p.close()
        assertEquals(1, pending.closed)
        val late = FakeImage(61L)
        p.onImage(late)
        assertEquals(1, late.closed)
        assertTrue(matched.isEmpty())
    }

    @Test
    fun closeWaitsForActiveCopyBeforeReleasing() {
        val failures = mutableListOf<Throwable>()
        val matched = mutableListOf<Triple<Int, Long, Long>>()
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val closeStarted = java.util.concurrent.CountDownLatch(1)
        val closeFinished = java.util.concurrent.CountDownLatch(1)
        val p = pairing(failures, matched) { _, _, _ ->
            entered.countDown()
            if (!release.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                error("copy release timed out")
            }
        }
        val image = FakeImage(70L)
        val worker = Thread {
            p.onImage(image)
            p.onResult(0, FakeResult(70L))
        }
        val closer = Thread {
            closeStarted.countDown()
            try {
                p.close()
            } finally {
                closeFinished.countDown()
            }
        }
        try {
            worker.start()
            assertTrue(
                entered.await(2, java.util.concurrent.TimeUnit.SECONDS),
            )
            closer.start()
            assertTrue(
                closeStarted.await(2, java.util.concurrent.TimeUnit.SECONDS),
            )
            assertTrue(
                !closeFinished.await(100, java.util.concurrent.TimeUnit.MILLISECONDS),
            )
            assertEquals(0, image.closed)
        } finally {
            release.countDown()
        }
        closer.join(2_000)
        worker.join(2_000)
        assertTrue(!closer.isAlive)
        assertTrue(!worker.isAlive)
        assertTrue(closeFinished.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, image.closed)
        assertTrue(failures.isEmpty())
    }
}
