/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import kotlin.math.abs
import java.util.function.BooleanSupplier

/**
 * Exposure-fusion boundary over ARGB pixel planes.
 *
 * All alignment and fusion math lives in the native libaperturehdr library;
 * this object only validates arguments and forwards the cancellation callback.
 */
internal object HdrFusion {
    private val nativeAvailable: Boolean = try {
        System.loadLibrary("aperturehdr")
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    }

    val isAvailable: Boolean get() = nativeAvailable

    fun fuse(
        frames: List<IntArray>,
        width: Int,
        height: Int,
        referenceIndex: Int = frames.size / 2,
        exposureRatios: DoubleArray? = null,
        isCancelled: () -> Boolean = { false },
    ): IntArray {
        require(width > 0 && height > 0) { "Frame dimensions must be positive" }
        require(frames.isNotEmpty()) { "At least one frame is required" }
        val pixelCount = width.toLong() * height.toLong()
        require(pixelCount <= Int.MAX_VALUE) {
            "HDR frame dimensions are too large"
        }
        frames.forEach { frame ->
            require(frame.size.toLong() == pixelCount) {
                "Frame dimensions do not match"
            }
        }
        require(referenceIndex in frames.indices) {
            "HDR reference index is out of range"
        }
        exposureRatios?.let { ratios ->
            require(ratios.size == frames.size) {
                "HDR exposure ratios do not match the frame count"
            }
            require(ratios.all { it.isFinite() && it > 0.0 }) {
                "HDR exposure ratios must be finite and positive"
            }
            require(abs(ratios[referenceIndex] - 1.0) < 1e-6) {
                "HDR reference exposure ratio must be one"
            }
        }
        if (frames.size == 1) {
            return frames[0].copyOf()
        }
        check(nativeAvailable) { "Native HDR fusion is unavailable" }
        if (isCancelled()) {
            throw InterruptedException("HDR fusion cancelled")
        }
        return nativeFuse(
            frames.toTypedArray(),
            width,
            height,
            referenceIndex,
            exposureRatios,
            BooleanSupplier { isCancelled() },
        )
    }

    private external fun nativeFuse(
        frames: Array<IntArray>,
        width: Int,
        height: Int,
        referenceIndex: Int,
        exposureRatios: DoubleArray?,
        isCancelled: BooleanSupplier,
    ): IntArray
}
