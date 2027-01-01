/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrFusionTest {
    @Test
    fun returnsSingleFrameCopy() {
        val frame = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt())
        assertArrayEquals(frame, HdrFusion.fuse(listOf(frame), 2, 1))
    }

    @Test
    fun preservesDimensionsAndFusesBrightAndDarkFrames() {
        val dark = IntArray(4) { 0xFF101010.toInt() }
        val bright = IntArray(4) { 0xFFF0F0F0.toInt() }
        val fused = HdrFusion.fuse(listOf(dark, bright), 2, 2)
        assertEquals(4, fused.size)
        assertTrue(fused.all { (it ushr 24) == 0xFF })
        val red = (fused[0] shr 16) and 0xFF
        assertTrue(red in 0x10..0xF0)
    }

    @Test
    fun uniformFramesPreferZeroTranslation() {
        val width = 16
        val height = 16
        val dark = IntArray(width * height) { 0xFF202020.toInt() }
        val bright = IntArray(width * height) { 0xFFE0E0E0.toInt() }
        val offsets = HdrFusion.estimateOffsets(listOf(dark, bright), width, height)
        assertEquals(HdrFusion.Offset(0, 0), offsets[0])
    }

    @Test
    fun zeroMotionInputsStayStill() {
        val width = 32
        val height = 32
        val reference = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val value = (x * 37 + y * 17 + (x xor y) * 23) and 0xFF
            (0xFF shl 24) or (value shl 16) or (value shl 8) or value
        }
        val offsets = HdrFusion.estimateOffsets(listOf(reference, reference.copyOf()), width, height)
        assertEquals(HdrFusion.Offset(0, 0), offsets[0])
    }

    private fun texturedReference(width: Int, height: Int): IntArray =
        IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val value = (x * 37 + y * 17 + (x xor y) * 23) and 0xFF
            (0xFF shl 24) or (value shl 16) or (value shl 8) or value
        }

    private fun shiftedFrame(
        reference: IntArray,
        width: Int,
        height: Int,
        shiftX: Int,
        shiftY: Int,
    ): IntArray = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        val sx = x + shiftX
        val sy = y + shiftY
        val source = if (sx < width && sy < height) {
            reference[sy * width + sx]
        } else {
            0xFF404040.toInt()
        }
        val luma = ((source shr 16) and 0xFF) / 2
        (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
    }

    @Test
    fun texturedTranslationIsRecoveredDespiteExposureDifference() {
        val width = 512
        val height = 384
        val reference = texturedReference(width, height)
        val shifted = shiftedFrame(reference, width, height, 2, 1)
        val offsets = HdrFusion.estimateOffsets(listOf(shifted, reference), width, height)
        assertFalse(offsets[0] == HdrFusion.Offset(0, 0))
        assertEquals(-2, offsets[0].x)
        assertEquals(-1, offsets[0].y)
    }

    @Test
    fun refinementRecoversTranslationAtRefinementScale() {
        val width = 1024
        val height = 768
        val reference = texturedReference(width, height)
        val shifted = shiftedFrame(reference, width, height, 2, 1)
        val offsets = HdrFusion.estimateOffsets(listOf(shifted, reference), width, height)
        assertEquals("offset=${offsets[0]}", -2, offsets[0].x)
        assertEquals("offset=${offsets[0]}", -1, offsets[0].y)
    }

    @Test
    fun refinementRecoversCoarseDisplacementBeyondSearchMargin() {
        val width = 2304
        val height = 1728
        val reference = texturedReference(width, height)
        val shifted = shiftedFrame(reference, width, height, 12, 8)
        val offsets = HdrFusion.estimateOffsets(listOf(shifted, reference), width, height)
        assertEquals("offset=${offsets[0]}", -12, offsets[0].x)
        assertEquals("offset=${offsets[0]}", -8, offsets[0].y)
    }

    @Test
    fun fullSizeZeroMotionStaysStill() {
        val width = 2304
        val height = 1728
        val reference = texturedReference(width, height)
        val offsets = HdrFusion.estimateOffsets(
            listOf(shiftedFrame(reference, width, height, 0, 0), reference),
            width,
            height,
        )
        assertEquals(HdrFusion.Offset(0, 0), offsets[0])
    }

    @Test
    fun repeatingTextureShiftedByFullPeriodPrefersZero() {
        val width = 512
        val height = 384
        val period = 16
        val reference = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val value = if (((x / 8) + (y / 8)) % 2 == 0) 0xFF202020.toInt() else 0xFFE0E0E0.toInt()
            value
        }
        val shifted = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            reference[y * width + ((x + period) % width)]
        }
        val offsets = HdrFusion.estimateOffsets(listOf(shifted, reference), width, height)
        assertEquals(HdrFusion.Offset(0, 0), offsets[0])
    }

    @Test
    fun cancellationIsReportedDuringFusion() {
        val frame = IntArray(16 * 16) { 0xFF808080.toInt() }
        var threw = false
        try {
            HdrFusion.fuse(listOf(frame, frame), 16, 16, isCancelled = { true })
        } catch (e: InterruptedException) {
            threw = true
        }
        assertTrue(threw)
    }
}
