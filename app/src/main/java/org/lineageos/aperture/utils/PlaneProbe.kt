/*
 * Copyright (C) 2026 The LineageOS Project
 * Copyright (C) 2026 Edrick Sinsuan <evcsinsuan@gmail.com>
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import java.nio.ByteBuffer

/**
 * Deterministic, sampled per-plane diagnostics plus the fail-closed
 * "does this plane carry any image data" guard. The healthy path never scans
 * a full 4608x3456 plane: it reads a fixed 4096-byte grid plus the last byte.
 */
internal object PlaneProbe {
    const val POISON = 0xa5
    const val NEUTRAL = 0x80
    const val SAMPLE_STRIDE = 4096
    const val MIN_EVIDENCE_PERMILLE = 15

    data class Stats(
        val length: Int,
        val samples: Int,
        val evidence: Int,
        val zero: Int,
        val poison: Int,
        val neutral: Int,
        val min: Int,
        val max: Int,
        val checksum: Int,
        val first: Int,
        val last: Int,
        val exact: Boolean,
    ) {
        fun describe(): String =
            "len=$length samples=$samples exact=$exact evidence=$evidence " +
                "zero=$zero poison=$poison neutral=$neutral min=$min max=$max " +
                "ck=${checksum.toUInt().toString(16)} " +
                "first=0x${first.toString(16)} last=0x${last.toString(16)}"
    }

    fun sample(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        stride: Int = SAMPLE_STRIDE,
    ): Stats {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size)
        require(stride >= 1)
        var samples = 0
        var evidence = 0
        var zero = 0
        var poison = 0
        var neutral = 0
        var min = 255
        var max = 0
        var hash = 2166136261u
        var index = 0
        while (index < length) {
            val value = bytes[offset + index].toInt() and 0xff
            samples += 1
            if (value != 0 && value != POISON) evidence += 1
            if (value == 0) zero += 1
            if (value == POISON) poison += 1
            if (value == NEUTRAL) neutral += 1
            if (value < min) min = value
            if (value > max) max = value
            hash = (hash xor value.toUInt()) * 16777619u
            index += stride
        }
        if (stride > 1 && length > 0 && (length - 1) % stride != 0) {
            val value = bytes[offset + length - 1].toInt() and 0xff
            samples += 1
            if (value != 0 && value != POISON) evidence += 1
            if (value == 0) zero += 1
            if (value == POISON) poison += 1
            if (value == NEUTRAL) neutral += 1
            if (value < min) min = value
            if (value > max) max = value
            hash = (hash xor value.toUInt()) * 16777619u
        }
        return Stats(
            length = length,
            samples = samples,
            evidence = evidence,
            zero = zero,
            poison = poison,
            neutral = neutral,
            min = if (length > 0) min else 0,
            max = max,
            checksum = hash.toInt(),
            first = if (length > 0) bytes[offset].toInt() and 0xff else 0,
            last = if (length > 0) {
                bytes[offset + length - 1].toInt() and 0xff
            } else {
                0
            },
            exact = stride == 1,
        )
    }

    fun sample(
        buffer: ByteBuffer,
        offset: Int,
        length: Int,
        stride: Int = SAMPLE_STRIDE,
    ): Stats {
        require(offset >= 0 && length >= 0 && offset + length <= buffer.limit())
        require(stride >= 1)
        var samples = 0
        var evidence = 0
        var zero = 0
        var poison = 0
        var neutral = 0
        var min = 255
        var max = 0
        var hash = 2166136261u
        var index = 0
        while (index < length) {
            val value = buffer.get(offset + index).toInt() and 0xff
            samples += 1
            if (value != 0 && value != POISON) evidence += 1
            if (value == 0) zero += 1
            if (value == POISON) poison += 1
            if (value == NEUTRAL) neutral += 1
            if (value < min) min = value
            if (value > max) max = value
            hash = (hash xor value.toUInt()) * 16777619u
            index += stride
        }
        if (stride > 1 && length > 0 && (length - 1) % stride != 0) {
            val value = buffer.get(offset + length - 1).toInt() and 0xff
            samples += 1
            if (value != 0 && value != POISON) evidence += 1
            if (value == 0) zero += 1
            if (value == POISON) poison += 1
            if (value == NEUTRAL) neutral += 1
            if (value < min) min = value
            if (value > max) max = value
            hash = (hash xor value.toUInt()) * 16777619u
        }
        return Stats(
            length = length,
            samples = samples,
            evidence = evidence,
            zero = zero,
            poison = poison,
            neutral = neutral,
            min = if (length > 0) min else 0,
            max = max,
            checksum = hash.toInt(),
            first = if (length > 0) buffer.get(offset).toInt() and 0xff else 0,
            last = if (length > 0) {
                buffer.get(offset + length - 1).toInt() and 0xff
            } else {
                0
            },
            exact = stride == 1,
        )
    }

    fun samplePlane(
        buffer: ByteBuffer,
        base: Int,
        rows: Int,
        columns: Int,
        rowStride: Int,
        pixelStride: Int,
        stride: Int = SAMPLE_STRIDE,
    ): Stats {
        require(base >= 0)
        require(rows > 0 && columns > 0)
        require(rowStride > 0 && pixelStride > 0)
        require(stride > 0)
        val length = Math.multiplyExact(rows, columns)
        val lastOffset = base.toLong() +
            (rows - 1L) * rowStride +
            (columns - 1L) * pixelStride
        require(lastOffset < buffer.limit().toLong())
        if (pixelStride == 1 && rowStride == columns) {
            return sample(buffer, base, length, stride)
        }

        fun read(index: Int): Int {
            val row = index / columns
            val column = index % columns
            val offset = base + row * rowStride + column * pixelStride
            return buffer.get(offset).toInt() and 0xff
        }

        var samples = 0
        var evidence = 0
        var zero = 0
        var poison = 0
        var neutral = 0
        var min = 255
        var max = 0
        var hash = 2166136261u

        fun accumulate(index: Int) {
            val value = read(index)
            samples += 1
            if (value != 0 && value != POISON) evidence += 1
            if (value == 0) zero += 1
            if (value == POISON) poison += 1
            if (value == NEUTRAL) neutral += 1
            min = minOf(min, value)
            max = maxOf(max, value)
            hash = (hash xor value.toUInt()) * 16777619u
        }

        var index = 0L
        while (index < length.toLong()) {
            accumulate(index.toInt())
            index += stride.toLong()
        }
        if ((length - 1) % stride != 0) {
            accumulate(length - 1)
        }
        return Stats(
            length = length,
            samples = samples,
            evidence = evidence,
            zero = zero,
            poison = poison,
            neutral = neutral,
            min = min,
            max = max,
            checksum = hash.toInt(),
            first = read(0),
            last = read(length - 1),
            exact = stride == 1,
        )
    }

    /** Full-plane scan; only call on a failure or when diagnostics are forced. */
    fun exact(bytes: ByteArray, offset: Int, length: Int): Stats =
        sample(bytes, offset, length, 1)

    fun exact(buffer: ByteBuffer, offset: Int, length: Int): Stats =
        sample(buffer, offset, length, 1)

    fun required(samples: Int): Int =
        maxOf(1, samples * MIN_EVIDENCE_PERMILLE / 1000)

    fun hasEvidence(stats: Stats): Boolean =
        stats.evidence >= required(stats.samples)
}
