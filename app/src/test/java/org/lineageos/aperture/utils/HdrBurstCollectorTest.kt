/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HdrBurstCollectorTest {
    private fun result(index: Int, timestamp: Long) =
        HdrBurstCollector.Result(
            index = index,
            timestampNs = timestamp,
            exposureTimeNs = 10_000_000L * (index + 1),
            sensitivity = 100,
        )

    private fun jpeg(size: Int, value: Byte): ByteArray =
        ByteArray(size) { value }

    @Test
    fun deliversAllSixOrderingsForThreeFrameBracket() = runBlocking {
        val orders = listOf(
            listOf("R0", "I0", "R1", "I1", "R2", "I2"),
            listOf("I0", "R0", "I1", "R1", "I2", "R2"),
            listOf("R2", "R1", "R0", "I2", "I1", "I0"),
            listOf("I2", "I1", "I0", "R2", "R1", "R0"),
            listOf("R0", "R1", "I0", "I1", "R2", "I2"),
            listOf("I0", "I1", "R2", "R1", "R0", "I2"),
        )
        for (order in orders) {
            val collector = HdrBurstCollector(3, 1024L)
            for (event in order) {
                val index = event[1].digitToInt()
                val timestamp = 100L + index
                if (event[0] == 'R') {
                    collector.onResult(result(index, timestamp))
                } else {
                    collector.onImage(timestamp, jpeg(16, index.toByte()))
                }
            }
            for (index in 0..2) {
                val frame = collector.awaitFrame(index)
                assertEquals(index, frame.result.index)
                assertEquals(100L + index, frame.result.timestampNs)
                assertEquals(index.toByte(), frame.jpeg[0])
            }
            collector.close()
        }
    }

    @Test
    fun deliversMatchedFrameBeforeLaterFramesArrive() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.onImage(100L, jpeg(8, 1))
        val first = collector.awaitFrame(0)
        assertEquals(0, first.result.index)
        collector.close()
    }

    @Test
    fun rejectsDuplicateResultTimestamp() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.onResult(result(1, 100L))
        assertFails { collector.awaitFrame(0) }
        collector.close()
    }

    @Test
    fun rejectsDuplicateImageTimestamp() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.onImage(100L, jpeg(8, 1))
        collector.onImage(100L, jpeg(8, 2))
        assertFails { collector.awaitFrame(1) }
        collector.close()
    }

    @Test
    fun rejectsDuplicateFrameIndex() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.onResult(result(0, 200L))
        assertFails { collector.awaitFrame(1) }
        collector.close()
    }

    @Test
    fun rejectsInvalidResultIndexAndConstructorBounds() = runBlocking {
        try {
            HdrBurstCollector(1, 1024L)
            fail("Expected invalid frame count")
        } catch (_: IllegalArgumentException) {
        }
        try {
            HdrBurstCollector(3, 0L)
            fail("Expected invalid byte budget")
        } catch (_: IllegalArgumentException) {
        }
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(3, 100L))
        assertFails { collector.awaitFrame(2) }
        assertFails { collector.awaitFrame(3) }
        collector.close()
    }

    @Test
    fun enforcesAggregateEncodedByteBudget() = runBlocking {
        val collector = HdrBurstCollector(3, 10L)
        collector.onImage(1L, jpeg(6, 1))
        collector.onImage(2L, jpeg(5, 2))
        assertFails { collector.awaitFrame(0) }
        collector.close()
    }

    @Test
    fun failureCompletesOutstandingWaitersAndPreservesDeliveredFrames() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.onImage(100L, jpeg(8, 1))
        assertEquals(0, collector.awaitFrame(0).result.index)
        collector.fail(IllegalStateException("aborted"))
        assertFails { collector.awaitFrame(1) }
        assertEquals(0, collector.awaitFrame(0).result.index)
        collector.close()
    }

    @Test
    fun lateCallbacksAfterCloseAreIgnored() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.close()
        collector.onResult(result(1, 200L))
        collector.onImage(200L, jpeg(8, 2))
        assertFails { collector.awaitFrame(0) }
        collector.close()
    }

    @Test
    fun rejectsTooManyUnmatchedResults() = runBlocking {
        val collector = HdrBurstCollector(3, 1024L)
        collector.onResult(result(0, 100L))
        collector.onResult(result(1, 101L))
        collector.onResult(result(2, 102L))
        collector.onResult(result(0, 103L))
        assertFails { collector.awaitFrame(2) }
        collector.close()
    }

    private suspend fun assertFails(block: suspend () -> Unit) {
        try {
            block()
            fail("Expected failure")
        } catch (e: Exception) {
            assertNotNull(e)
            assertTrue(e is IllegalStateException || e is IllegalArgumentException)
        }
    }
}
