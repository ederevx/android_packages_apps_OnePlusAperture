/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import java.nio.ByteBuffer

internal object HdrPlaneCopy {
    fun copyPlane(
        source: ByteBuffer,
        base: Int,
        rows: Int,
        columns: Int,
        rowStride: Int,
        pixelStride: Int,
        target: ByteArray,
    ) {
        if (pixelStride == 1) {
            for (row in 0 until rows) {
                source.position(base + row * rowStride)
                source.get(target, row * columns, columns)
            }
            return
        }
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                target[row * columns + column] = source.get(
                    base + row * rowStride + column * pixelStride,
                )
            }
        }
    }

    fun requirePlane(
        name: String,
        buffer: ByteBuffer,
        rows: Int,
        columns: Int,
        rowStride: Int,
        pixelStride: Int,
    ): Int {
        require(rowStride > 0 && pixelStride > 0) {
            "HDR $name plane stride is invalid"
        }
        require(rows > 0 && columns > 0) {
            "HDR $name plane dimensions are invalid"
        }
        val base = buffer.position().toLong()
        val last = base +
            (rows - 1L) * rowStride +
            (columns - 1L) * pixelStride
        require(last < buffer.limit().toLong()) {
            "HDR plane buffer is truncated"
        }
        return base.toInt()
    }
}
