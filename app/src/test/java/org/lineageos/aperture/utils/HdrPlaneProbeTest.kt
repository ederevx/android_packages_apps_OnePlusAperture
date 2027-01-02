/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class HdrPlaneProbeTest {
    @Test
    fun zeroFullResolutionMatchesReportedSignature() {
        val bytes = ByteArray(4608 * 3456)
        val raw = PlaneProbe.samplePlane(
            ByteBuffer.wrap(bytes),
            0,
            3456,
            4608,
            4608,
            1,
        )
        val copied = PlaneProbe.sample(bytes, 0, bytes.size)
        assertEquals(copied, raw)
        assertEquals(3889, raw.samples)
        assertEquals(3889, raw.zero)
        assertEquals(0, raw.evidence)
        assertEquals(0xe2f1225f.toInt(), raw.checksum)
        assertFalse(PlaneProbe.hasEvidence(raw))
    }

    @Test
    fun paddedRowsIgnorePadding() {
        val rowStride = 8
        val rows = 4
        val columns = 4
        val bytes = ByteArray(rowStride * rows) { 0x77 }
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                bytes[row * rowStride + column] = (row * columns + column + 1).toByte()
            }
        }
        val stats = PlaneProbe.samplePlane(
            ByteBuffer.wrap(bytes),
            0,
            rows,
            columns,
            rowStride,
            1,
            stride = 1,
        )
        val expected = ByteArray(rows * columns)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                expected[row * columns + column] =
                    bytes[row * rowStride + column]
            }
        }
        val contiguous = PlaneProbe.sample(expected, 0, expected.size, 1)
        assertEquals(contiguous, stats)
        assertEquals(16, stats.evidence)
    }

    @Test
    fun interleavedChromaUsesOwnBaseAndPixelStride() {
        val bytes = byteArrayOf(
            10, 20, 11, 21,
            12, 22, 13, 23,
            30, 40, 31, 41,
            32, 42, 33, 43,
        )
        val u = PlaneProbe.samplePlane(
            ByteBuffer.wrap(bytes), 0, 2, 2, 4, 2, stride = 1,
        )
        val v = PlaneProbe.samplePlane(
            ByteBuffer.wrap(bytes), 1, 2, 2, 4, 2, stride = 1,
        )
        assertEquals(10, u.first)
        assertEquals(13, u.last)
        assertEquals(13, u.max)
        assertEquals(20, v.first)
        assertEquals(23, v.last)
        assertEquals(23, v.max)
    }

    @Test
    fun nonzeroPositionAndLimitPreserved() {
        val bytes = ByteArray(32) { (it + 1).toByte() }
        val buffer = ByteBuffer.wrap(bytes)
        buffer.position(4)
        buffer.limit(28)
        val stats = PlaneProbe.samplePlane(buffer, 4, 2, 4, 4, 1, stride = 1)
        assertEquals(4, buffer.position())
        assertEquals(28, buffer.limit())
        assertEquals(8, stats.samples)
        assertEquals(bytes[4].toInt() and 0xff, stats.first)
        assertEquals(bytes[11].toInt() and 0xff, stats.last)
    }

    @Test
    fun lastRowWithoutTrailingPaddingAccepted() {
        val bytes = ByteArray(28) { it.toByte() }
        val buffer = ByteBuffer.wrap(bytes)
        val stats = PlaneProbe.samplePlane(
            buffer, 0, 4, 4, 8, 1, stride = 1,
        )
        val expected = PlaneProbe.sample(
            byteArrayOf(
                0, 1, 2, 3,
                8, 9, 10, 11,
                16, 17, 18, 19,
                24, 25, 26, 27,
            ),
            0,
            16,
            1,
        )
        assertEquals(expected, stats)
        assertEquals(16, stats.samples)
        assertEquals(15, stats.evidence)
    }

    @Test
    fun truncatedFinalPixelRejected() {
        val buffer = ByteBuffer.wrap(ByteArray(27))
        try {
            PlaneProbe.samplePlane(buffer, 0, 4, 4, 8, 1)
            fail("expected truncation rejection")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun readOnlyDirectBufferSampled() {
        val direct = ByteBuffer.allocateDirect(16)
        for (index in 0 until 16) {
            direct.put(index, 0x30)
        }
        val readOnly = direct.asReadOnlyBuffer()
        val position = readOnly.position()
        val limit = readOnly.limit()
        val stats = PlaneProbe.samplePlane(
            readOnly, position, 4, 4, 4, 1, stride = 1,
        )
        assertEquals(position, readOnly.position())
        assertEquals(limit, readOnly.limit())
        assertEquals(16, stats.samples)
        assertEquals(16, stats.evidence)
        assertEquals(0x30, stats.first)
    }

    @Test
    fun independentChromaRowStridesUseOwnAddressing() {
        val u = ByteBuffer.wrap(
            byteArrayOf(99, 10, 0, 11, 0, 12, 0, 13),
        )
        val v = ByteBuffer.wrap(
            byteArrayOf(99, 99, 20, 0, 21, 0, 0, 0, 22, 0, 23),
        )
        u.position(1)
        v.position(2)
        val uStats = PlaneProbe.samplePlane(
            u, u.position(), 2, 2, 4, 2, stride = 1,
        )
        val vStats = PlaneProbe.samplePlane(
            v, v.position(), 2, 2, 6, 2, stride = 1,
        )
        assertEquals(10, uStats.first)
        assertEquals(13, uStats.last)
        assertEquals(20, vStats.first)
        assertEquals(23, vStats.last)
    }

    @Test
    fun neutralChromaReportsAllNeutralSamples() {
        val bytes = ByteArray(16) { 0x80.toByte() }
        val stats = PlaneProbe.samplePlane(
            ByteBuffer.wrap(bytes), 0, 4, 4, 4, 1, stride = 1,
        )
        assertEquals(16, stats.samples)
        assertEquals(16, stats.neutral)
        assertEquals(0, stats.zero)
        assertEquals(16, stats.evidence)
    }

    @Test
    fun logicalGridEndingOnLastByteCountsOnce() {
        val bytes = ByteArray(9) { 1 }
        val stats = PlaneProbe.samplePlane(
            ByteBuffer.wrap(bytes), 0, 3, 3, 3, 1, stride = 4,
        )
        assertEquals(3, stats.samples)
        assertEquals(1, stats.first)
        assertEquals(1, stats.last)
    }
}
