/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import org.lineageos.aperture.models.HdrProcessingConfig
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure exposure-fusion math over ARGB pixel planes. Frames are aligned by a
 * bounded translation search on a small luma grid and fused with Mertens-style
 * well-exposedness and saturation weights.
 */
internal object HdrFusion {
    private val maxSearchRadius = HdrProcessingConfig.MAX_SEARCH_RADIUS
    private val alignmentGridWidth = HdrProcessingConfig.ALIGNMENT_GRID_WIDTH
    private val refineGridWidth = HdrProcessingConfig.REFINE_GRID_WIDTH
    private val minImprovementRatio = HdrProcessingConfig.MIN_ALIGNMENT_IMPROVEMENT_RATIO

    data class Offset(val x: Int, val y: Int)

    fun fuse(
        frames: List<IntArray>,
        width: Int,
        height: Int,
        isCancelled: () -> Boolean = { false },
    ): IntArray {
        require(width > 0 && height > 0) { "Frame dimensions must be positive" }
        require(frames.isNotEmpty()) { "At least one frame is required" }
        val pixelCount = width * height
        frames.forEach { frame ->
            require(frame.size == pixelCount) { "Frame dimensions do not match" }
        }
        if (frames.size == 1) {
            return frames[0].copyOf()
        }

        val referenceIndex = frames.size / 2
        val reference = frames[referenceIndex]
        val offsets = alignFrames(frames, reference, width, height)
        val output = IntArray(pixelCount)

        for (y in 0 until height) {
            if ((y and 15) == 0 && isCancelled()) {
                throw InterruptedException("HDR fusion cancelled")
            }
            for (x in 0 until width) {
                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumW = 0.0
                for (index in frames.indices) {
                    val offset = offsets[index]
                    val sx = (x + offset.x).coerceIn(0, width - 1)
                    val sy = (y + offset.y).coerceIn(0, height - 1)
                    val pixel = frames[index][sy * width + sx]
                    val r = ((pixel shr 16) and 0xFF) / 255.0
                    val g = ((pixel shr 8) and 0xFF) / 255.0
                    val b = (pixel and 0xFF) / 255.0
                    val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                    val high = max(r, max(g, b))
                    val low = min(r, min(g, b))
                    val saturation = high - low
                    val wellExposed = max(0.0, 1.0 - abs(2.0 * luma - 1.0))
                    val weight = (wellExposed * wellExposed + 0.001) * (0.1 + saturation)
                    sumR += weight * r
                    sumG += weight * g
                    sumB += weight * b
                    sumW += weight
                }
                if (sumW <= 0.0) {
                    output[y * width + x] = reference[y * width + x] or (0xFF shl 24)
                } else {
                    val r = (sumR / sumW * 255.0 + 0.5).toInt().coerceIn(0, 255)
                    val g = (sumG / sumW * 255.0 + 0.5).toInt().coerceIn(0, 255)
                    val b = (sumB / sumW * 255.0 + 0.5).toInt().coerceIn(0, 255)
                    output[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
        return output
    }

    internal fun estimateOffsets(
        frames: List<IntArray>,
        width: Int,
        height: Int,
    ): List<Offset> {
        val referenceIndex = frames.size / 2
        return alignFrames(frames, frames[referenceIndex], width, height)
    }

    private fun alignFrames(
        frames: List<IntArray>,
        reference: IntArray,
        width: Int,
        height: Int,
    ): List<Offset> {
        if (frames.size < 2) return List(frames.size) { Offset(0, 0) }
        val gridWidth = min(width, alignmentGridWidth)
        val gridHeight = max(1, height * gridWidth / width)
        val scaleX = max(1, width / gridWidth)
        val scaleY = max(1, height / gridHeight)
        val referenceGrid = normalizedLumaGrid(
            lumaGrid(reference, width, gridWidth, gridHeight, scaleX, scaleY),
        )

        return frames.map { frame ->
            if (frame === reference) {
                Offset(0, 0)
            } else {
                val grid = normalizedLumaGrid(
                    lumaGrid(frame, width, gridWidth, gridHeight, scaleX, scaleY),
                )
                val gridOffset = searchOffset(referenceGrid, grid, gridWidth, gridHeight)
                val coarse = Offset(gridOffset.x * scaleX, gridOffset.y * scaleY)
                refineOffset(
                    reference = reference,
                    frame = frame,
                    width = width,
                    height = height,
                    initial = coarse,
                    initialScaleX = scaleX,
                    initialScaleY = scaleY,
                )
            }
        }
    }

    private fun refineOffset(
        reference: IntArray,
        frame: IntArray,
        width: Int,
        height: Int,
        initial: Offset,
        initialScaleX: Int,
        initialScaleY: Int,
    ): Offset {
        var current = initial
        var currentScaleX = initialScaleX
        var currentScaleY = initialScaleY
        val levels = buildList {
            if (width > alignmentGridWidth) add(min(width, refineGridWidth))
        }
        for (targetWidth in levels) {
            val gridWidth = min(width, targetWidth)
            val gridHeight = max(1, height * gridWidth / width)
            val scaleX = max(1, width / gridWidth)
            val scaleY = max(1, height / gridHeight)
            val referenceGrid = normalizedLumaGrid(
                lumaGrid(reference, width, gridWidth, gridHeight, scaleX, scaleY),
            )
            val frameGrid = normalizedLumaGrid(
                lumaGrid(frame, width, gridWidth, gridHeight, scaleX, scaleY),
            )
            val centerX = (current.x.toDouble() / scaleX).roundToInt()
            val centerY = (current.y.toDouble() / scaleY).roundToInt()
            val radiusX = max(maxSearchRadius, max(1, ceil(currentScaleX.toDouble() / scaleX).toInt() + 1))
            val radiusY = max(maxSearchRadius, max(1, ceil(currentScaleY.toDouble() / scaleY).toInt() + 1))
            val marginX = abs(centerX) + radiusX
            val marginY = abs(centerY) + radiusY
            val zeroScore = gridScore(
                referenceGrid, frameGrid, gridWidth, gridHeight, 0, 0,
                marginX, marginY,
            )
            if (zeroScore <= 1e-6) {
                current = Offset(0, 0)
                currentScaleX = scaleX
                currentScaleY = scaleY
                continue
            }
            var bestX = 0
            var bestY = 0
            var bestScore = zeroScore
            for (dy in centerY - radiusY..centerY + radiusY) {
                for (dx in centerX - radiusX..centerX + radiusX) {
                    val score = gridScore(
                        referenceGrid, frameGrid, gridWidth, gridHeight, dx, dy,
                        marginX, marginY,
                    )
                    if (score + 1e-6 < bestScore) {
                        bestScore = score
                        bestX = dx
                        bestY = dy
                    }
                }
            }
            current = if (bestScore < zeroScore * minImprovementRatio) {
                Offset(bestX * scaleX, bestY * scaleY)
            } else {
                Offset(0, 0)
            }
            currentScaleX = scaleX
            currentScaleY = scaleY
        }
        return current
    }

    private fun normalizedLumaGrid(grid: FloatArray): FloatArray {
        var sum = 0.0
        for (value in grid) sum += value
        val mean = sum / grid.size
        var variance = 0.0
        for (value in grid) {
            val delta = value - mean
            variance += delta * delta
        }
        val standardDeviation = sqrt(variance / grid.size)
        if (standardDeviation < 1e-6) {
            return FloatArray(grid.size)
        }
        return FloatArray(grid.size) { index ->
            ((grid[index] - mean) / standardDeviation).toFloat()
        }
    }

    private fun lumaGrid(
        frame: IntArray,
        width: Int,
        gridWidth: Int,
        gridHeight: Int,
        scaleX: Int,
        scaleY: Int,
    ): FloatArray {
        val grid = FloatArray(gridWidth * gridHeight)
        for (gy in 0 until gridHeight) {
            val y = (gy * scaleY).coerceAtMost((frame.size / width) - 1)
            for (gx in 0 until gridWidth) {
                val x = (gx * scaleX).coerceAtMost(width - 1)
                val pixel = frame[y * width + x]
                grid[gy * gridWidth + gx] =
                    0.2126f * ((pixel shr 16) and 0xFF) +
                        0.7152f * ((pixel shr 8) and 0xFF) +
                        0.0722f * (pixel and 0xFF)
            }
        }
        return grid
    }

    private fun searchOffset(
        reference: FloatArray,
        frame: FloatArray,
        width: Int,
        height: Int,
    ): Offset {
        val startY = max(0, maxSearchRadius)
        val endY = height - maxSearchRadius
        val startX = max(0, maxSearchRadius)
        val endX = width - maxSearchRadius
        if (startY >= endY || startX >= endX) return Offset(0, 0)

        val zeroScore = gridScore(reference, frame, width, height, 0, 0)
        if (zeroScore <= 1e-6) return Offset(0, 0)
        var bestX = 0
        var bestY = 0
        var bestScore = zeroScore
        for (dy in -maxSearchRadius..maxSearchRadius) {
            for (dx in -maxSearchRadius..maxSearchRadius) {
                val score = gridScore(reference, frame, width, height, dx, dy)
                if (score + 1e-6 < bestScore) {
                    bestScore = score
                    bestX = dx
                    bestY = dy
                }
            }
        }
        // Require clear evidence of motion; weak or repeating textures stay still.
        return if (bestScore < zeroScore * minImprovementRatio) {
            Offset(bestX, bestY)
        } else {
            Offset(0, 0)
        }
    }

    private fun gridScore(
        reference: FloatArray,
        frame: FloatArray,
        width: Int,
        height: Int,
        dx: Int,
        dy: Int,
        marginX: Int = maxSearchRadius,
        marginY: Int = maxSearchRadius,
    ): Double {
        val startY = max(0, marginY)
        val endY = height - marginY
        val startX = max(0, marginX)
        val endX = width - marginX
        if (startY >= endY || startX >= endX) return Double.POSITIVE_INFINITY
        if (startX + dx < 0 || endX - 1 + dx >= width ||
            startY + dy < 0 || endY - 1 + dy >= height
        ) {
            return Double.POSITIVE_INFINITY
        }
        var score = 0.0
        var count = 0
        var y = startY
        while (y < endY) {
            val row = y * width
            val shifted = (y + dy) * width
            var x = startX
            while (x < endX) {
                val diff = reference[row + x] - frame[shifted + x + dx]
                score += diff * diff
                count++
                x += 2
            }
            y += 2
        }
        return if (count > 0) score / count else Double.POSITIVE_INFINITY
    }
}
