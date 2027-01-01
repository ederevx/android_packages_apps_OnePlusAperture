/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.fail
import org.junit.Assume.assumeFalse
import org.junit.Test

class HdrFusionTest {
    @Test
    fun returnsSingleFrameCopy() {
        val frame = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt())
        val fused = HdrFusion.fuse(listOf(frame), 2, 1)
        assertArrayEquals(frame, fused)
        assertNotSame(frame, fused)
    }

    @Test
    fun rejectsNonPositiveDimensions() {
        assertIllegalArgument { HdrFusion.fuse(emptyList(), 0, 1) }
        assertIllegalArgument { HdrFusion.fuse(emptyList(), 1, 0) }
    }

    @Test
    fun rejectsEmptyFrames() {
        assertIllegalArgument { HdrFusion.fuse(emptyList(), 2, 2) }
    }

    @Test
    fun rejectsFrameDimensionMismatch() {
        assertIllegalArgument { HdrFusion.fuse(listOf(IntArray(3)), 2, 2) }
    }

    @Test
    fun rejectsOverflowingFrameDimensions() {
        assertIllegalArgument {
            HdrFusion.fuse(listOf(IntArray(0)), 65536, 65536)
        }
    }

    @Test
    fun rejectsMismatchedLaterFrame() {
        assertIllegalArgument {
            HdrFusion.fuse(listOf(IntArray(4), IntArray(3)), 2, 2)
        }
    }

    @Test
    fun rejectsOverflowBeforeSingleFrameShortcut() {
        assertIllegalArgument {
            HdrFusion.fuse(listOf(IntArray(0)), 65536, 65536)
        }
    }

    @Test
    fun rejectsInvalidReferenceIndex() {
        assertIllegalArgument {
            HdrFusion.fuse(listOf(IntArray(1), IntArray(1)), 1, 1, -1)
        }
        assertIllegalArgument {
            HdrFusion.fuse(listOf(IntArray(1), IntArray(1)), 1, 1, 2)
        }
    }

    @Test
    fun rejectsInvalidExposureRatios() {
        assertIllegalArgument {
            HdrFusion.fuse(
                listOf(IntArray(1), IntArray(1)),
                1,
                1,
                0,
                doubleArrayOf(1.0),
            )
        }
        assertIllegalArgument {
            HdrFusion.fuse(
                listOf(IntArray(1), IntArray(1)),
                1,
                1,
                0,
                doubleArrayOf(0.0, 1.0),
            )
        }
        assertIllegalArgument {
            HdrFusion.fuse(
                listOf(IntArray(1), IntArray(1)),
                1,
                1,
                0,
                doubleArrayOf(1.0, Double.NaN),
            )
        }
        assertIllegalArgument {
            HdrFusion.fuse(
                listOf(IntArray(1), IntArray(1)),
                1,
                1,
                0,
                doubleArrayOf(2.0, 0.5),
            )
        }
    }

    @Test
    fun rejectsUnavailableNativeMultiFrameFusion() {
        assumeFalse(HdrFusion.isAvailable)
        try {
            HdrFusion.fuse(listOf(IntArray(1), IntArray(1)), 1, 1)
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun singleFrameCopyDoesNotRequireNativeLibrary() {
        assumeFalse(HdrFusion.isAvailable)
        val frame = intArrayOf(0xFF00FF00.toInt())
        assertArrayEquals(frame, HdrFusion.fuse(listOf(frame), 1, 1))
    }

    private fun assertIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
