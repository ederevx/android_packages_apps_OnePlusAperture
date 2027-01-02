/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class HdrPlaneCopyTest {
    @Test
    fun paddedRowsCopyOnlyLogicalColumns() {
        val rowStride = 8
        val rows = 4
        val columns = 4
        val bytes = ByteArray(rowStride * rows) { 0x77 }
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                bytes[row * rowStride + column] =
                    (row * columns + column + 1).toByte()
            }
        }
        val buffer = ByteBuffer.wrap(bytes)
        val base = HdrPlaneCopy.requirePlane(
            "Y", buffer, rows, columns, rowStride, 1,
        )
        val target = ByteArray(rows * columns)
        HdrPlaneCopy.copyPlane(
            buffer, base, rows, columns, rowStride, 1, target,
        )
        assertArrayEquals(
            byteArrayOf(
                1, 2, 3, 4,
                5, 6, 7, 8,
                9, 10, 11, 12,
                13, 14, 15, 16,
            ),
            target,
        )
    }

    @Test
    fun interleavedChromaCopiesComponentsIndependently() {
        val bytes = byteArrayOf(
            10, 20, 11, 21,
            12, 22, 13, 23,
            30, 40, 31, 41,
            32, 42, 33, 43,
        )
        val buffer = ByteBuffer.wrap(bytes)
        val u = ByteArray(4)
        val v = ByteArray(4)
        HdrPlaneCopy.copyPlane(buffer, 0, 2, 2, 4, 2, u)
        HdrPlaneCopy.copyPlane(buffer, 1, 2, 2, 4, 2, v)
        assertArrayEquals(byteArrayOf(10, 11, 12, 13), u)
        assertArrayEquals(byteArrayOf(20, 21, 22, 23), v)
    }

    @Test
    fun independentChromaRowStridesCopiedIndependently() {
        val u = ByteBuffer.wrap(
            byteArrayOf(99, 10, 0, 11, 0, 12, 0, 13),
        )
        val v = ByteBuffer.wrap(
            byteArrayOf(99, 99, 20, 0, 21, 0, 0, 0, 22, 0, 23),
        )
        u.position(1)
        v.position(2)
        val uBase = HdrPlaneCopy.requirePlane("U", u, 2, 2, 4, 2)
        val vBase = HdrPlaneCopy.requirePlane("V", v, 2, 2, 6, 2)
        assertEquals(1, uBase)
        assertEquals(2, vBase)
        val uCopy = ByteArray(4)
        val vCopy = ByteArray(4)
        HdrPlaneCopy.copyPlane(u, uBase, 2, 2, 4, 2, uCopy)
        HdrPlaneCopy.copyPlane(v, vBase, 2, 2, 6, 2, vCopy)
        assertArrayEquals(byteArrayOf(10, 11, 12, 13), uCopy)
        assertArrayEquals(byteArrayOf(20, 21, 22, 23), vCopy)
    }

    @Test
    fun nonzeroInitialPositionHonoredAndProbeMatches() {
        val bytes = ByteArray(32) { it.toByte() }
        val buffer = ByteBuffer.wrap(bytes)
        buffer.position(4)
        buffer.limit(28)
        val base = HdrPlaneCopy.requirePlane("Y", buffer, 2, 4, 4, 1)
        assertEquals(4, base)
        val copied = ByteArray(8)
        HdrPlaneCopy.copyPlane(buffer, base, 2, 4, 4, 1, copied)
        assertArrayEquals(bytes.copyOfRange(4, 12), copied)
        val raw = PlaneProbe.samplePlane(buffer, base, 2, 4, 4, 1)
        assertEquals(raw, PlaneProbe.sample(copied, 0, copied.size))
        copied[0] = 0x7f
        assertFalse(raw == PlaneProbe.sample(copied, 0, copied.size))
    }

    @Test
    fun truncatedFinalPixelRejectedBeforeCopy() {
        val buffer = ByteBuffer.wrap(ByteArray(27))
        try {
            HdrPlaneCopy.requirePlane("Y", buffer, 4, 4, 8, 1)
            fail("expected truncation rejection")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun lastRowWithoutTrailingPaddingCopied() {
        val bytes = ByteArray(28) { it.toByte() }
        val buffer = ByteBuffer.wrap(bytes)
        val base = HdrPlaneCopy.requirePlane("Y", buffer, 4, 4, 8, 1)
        val copied = ByteArray(16)
        HdrPlaneCopy.copyPlane(buffer, base, 4, 4, 8, 1, copied)
        assertArrayEquals(
            byteArrayOf(
                0, 1, 2, 3,
                8, 9, 10, 11,
                16, 17, 18, 19,
                24, 25, 26, 27,
            ),
            copied,
        )
    }

    @Test
    fun readOnlyDirectBufferCopiedPreservingPositionAndLimit() {
        val direct = ByteBuffer.allocateDirect(29)
        for (index in 0 until 29) {
            direct.put(index, index.toByte())
        }
        val readOnly = direct.asReadOnlyBuffer()
        readOnly.position(1)
        readOnly.limit(29)
        val position = readOnly.position()
        val limit = readOnly.limit()
        val base = HdrPlaneCopy.requirePlane("Y", readOnly, 4, 4, 8, 1)
        val expected = byteArrayOf(
            1, 2, 3, 4,
            9, 10, 11, 12,
            17, 18, 19, 20,
            25, 26, 27, 28,
        )
        assertEquals(
            PlaneProbe.sample(expected, 0, expected.size, 1),
            PlaneProbe.samplePlane(readOnly, base, 4, 4, 8, 1, stride = 1),
        )
        assertEquals(position, readOnly.position())
        assertEquals(limit, readOnly.limit())
        val copied = ByteArray(16)
        HdrPlaneCopy.copyPlane(readOnly, base, 4, 4, 8, 1, copied)
        assertArrayEquals(expected, copied)
    }

    @Test
    fun neutralChromaCopyPreservesNeutralSamples() {
        val bytes = ByteArray(16) { 0x80.toByte() }
        val buffer = ByteBuffer.wrap(bytes)
        val copied = ByteArray(16)
        HdrPlaneCopy.copyPlane(buffer, 0, 4, 4, 4, 1, copied)
        val stats = PlaneProbe.sample(copied, 0, copied.size, 1)
        assertEquals(16, stats.samples)
        assertEquals(16, stats.neutral)
        assertEquals(0, stats.zero)
    }
}
