/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
                bytes[row * rowStride + column] = (row * columns + column + 1).toByte()
            }
        }
        val buffer = ByteBuffer.wrap(bytes)
        val base = HdrPlaneCopy.requirePlane("Y", buffer, rows, columns, rowStride, 1)
        val target = ByteArray(rows * columns)
        HdrPlaneCopy.copyPlane(buffer, base, rows, columns, rowStride, 1, target)
        assertArrayEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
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
    fun nonzeroInitialPositionHonoredAndProbeMatches() {
        val bytes = ByteArray(32) { 0x20 }
        val buffer = ByteBuffer.wrap(bytes)
        buffer.position(4)
        buffer.limit(28)
        val base = HdrPlaneCopy.requirePlane("Y", buffer, 2, 4, 4, 1)
        assertEquals(4, base)
        val copied = ByteArray(8)
        HdrPlaneCopy.copyPlane(buffer, base, 2, 4, 4, 1, copied)
        val raw = PlaneProbe.samplePlane(buffer, base, 2, 4, 4, 1)
        val after = PlaneProbe.sample(copied, 0, copied.size)
        assertEquals(raw, after)
    }

    @Test
    fun truncatedFinalPixelRejectedBeforeCopy() {
        val buffer = ByteBuffer.wrap(ByteArray(15))
        try {
            HdrPlaneCopy.requirePlane("Y", buffer, 4, 4, 4, 1)
            fail("expected truncation rejection")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun lastRowWithoutTrailingPaddingCopied() {
        val bytes = ByteArray(16) { 0x30 }
        val buffer = ByteBuffer.wrap(bytes)
        val base = HdrPlaneCopy.requirePlane("Y", buffer, 4, 4, 4, 1)
        val copied = ByteArray(16)
        HdrPlaneCopy.copyPlane(buffer, base, 4, 4, 4, 1, copied)
        assertEquals(16, copied.count { (it.toInt() and 0xff) == 0x30 })
    }
}
