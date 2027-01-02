/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.pow

/**
 * Capture-only policy for the qualified three-exposure HDR bracket.
 *
 * It deliberately performs no alignment, fusion, gamma or tone-mapping math;
 * it only validates the stream/resolution, plans manual exposures and checks
 * capture-result metadata before frames are handed to OpCameraProcessor.
 */
internal object HdrCapturePolicy {
    const val QUALIFIED_WIDTH = 4608
    const val QUALIFIED_HEIGHT = 3456
    const val FRAME_COUNT = 3
    const val OUTPUT_FORMAT = "YUV_420_888"
    const val MAX_BRACKET_EXPOSURE_NS = 250_000_000L
    const val ACQUISITION_CAP_MS = 5_000L
    const val SCHEDULING_MARGIN_MS = 3_000L
    const val FRAME_BYTES =
        QUALIFIED_WIDTH.toLong() * QUALIFIED_HEIGHT.toLong() * 3L / 2L
    const val DEFAULT_MEMORY_BUDGET_BYTES = 256L * 1024L * 1024L
    val NOMINAL_EV_OFFSETS = intArrayOf(-2, 0, 2)
    private val REAR_EV_OFFSETS = intArrayOf(-1, 0, 1)

    enum class Role {
        DARK,
        REFERENCE,
        LIGHT,
    }

    data class Limits(
        val exposureTimeNs: LongRange,
        val sensitivity: IntRange,
        val minFrameDurationNs: Long,
        val maxFrameDurationNs: Long,
    )

    data class Inputs(
        val cameraId: Int,
        val facingBack: Boolean,
        val width: Int,
        val height: Int,
        val outputFormat: String,
        val supportsManualSensor: Boolean,
        val supportsPerFrameControl: Boolean,
        val supportsAeLock: Boolean,
        val supportsAwbLock: Boolean,
        val supportsSensorTimestamp: Boolean,
        val flashDisabled: Boolean,
        val orientationDegrees: Int,
        val baseExposureTimeNs: Long,
        val baseSensitivity: Int,
        val limits: Limits,
        val memoryBudgetBytes: Long = DEFAULT_MEMORY_BUDGET_BYTES,
        val maxBracketExposureNs: Long = MAX_BRACKET_EXPOSURE_NS,
        val timeoutCapMs: Long = ACQUISITION_CAP_MS,
    )

    data class Exposure(
        val index: Int,
        val role: Role,
        val exposureTimeNs: Long,
        val sensitivity: Int,
        val frameDurationNs: Long,
        val evOffset: Int,
    )

    data class Plan(
        val cameraId: Int,
        val width: Int,
        val height: Int,
        val format: String,
        val exposures: List<Exposure>,
        val referenceIndex: Int,
        val orientationDegrees: Int,
        val timeoutMs: Long,
    ) {
        val frameCount: Int
            get() = exposures.size
    }

    data class CapturedFrame(
        val index: Int,
        val exposure: Exposure,
        val timestampNs: Long,
        val width: Int,
        val height: Int,
        val y: ByteArray,
        val u: ByteArray,
        val v: ByteArray,
        val yRowStride: Int,
        val uvRowStride: Int,
        val uvPixelStride: Int,
        val resultExposureTimeNs: Long = 0L,
        val resultSensitivity: Int = 0,
    )

    data class CapturedBracket(
        val plan: Plan,
        val frames: List<CapturedFrame>,
    )

    fun plan(inputs: Inputs): Plan? {
        if (inputs.cameraId !in 0..1) return null
        if (inputs.facingBack != (inputs.cameraId == 0)) return null
        if (inputs.width != QUALIFIED_WIDTH ||
            inputs.height != QUALIFIED_HEIGHT ||
            inputs.outputFormat != OUTPUT_FORMAT
        ) {
            return null
        }
        if (!inputs.supportsManualSensor ||
            !inputs.supportsPerFrameControl ||
            !inputs.supportsAeLock ||
            !inputs.supportsAwbLock ||
            !inputs.supportsSensorTimestamp ||
            !inputs.flashDisabled
        ) {
            return null
        }
        if (inputs.orientationDegrees !in 0..359) return null
        if (inputs.baseExposureTimeNs <= 0L || inputs.baseSensitivity <= 0) {
            return null
        }
        val limits = inputs.limits
        val lower = maxOf(1L, limits.exposureTimeNs.first)
        val upper = minOf(
            limits.exposureTimeNs.last,
            limits.maxFrameDurationNs,
            inputs.maxBracketExposureNs,
        )
        if (lower > upper ||
            limits.minFrameDurationNs <= 0L ||
            limits.maxFrameDurationNs < limits.minFrameDurationNs ||
            limits.sensitivity.first > limits.sensitivity.last ||
            limits.sensitivity.last <= 0
        ) {
            return null
        }
        if (inputs.memoryBudgetBytes < FRAME_COUNT * FRAME_BYTES) return null
        val sensitivity = inputs.baseSensitivity.coerceIn(
            limits.sensitivity.first,
            limits.sensitivity.last,
        )
        val offsets = if (inputs.facingBack) {
            REAR_EV_OFFSETS
        } else {
            NOMINAL_EV_OFFSETS
        }
        val exposures = offsets.mapIndexed { index, ev ->
            val scaled = (inputs.baseExposureTimeNs.toDouble() *
                2.0.pow(ev.toDouble())).toLong()
            val exposureNs = scaled.coerceIn(lower, upper)
            val frameDurationNs = maxOf(
                exposureNs,
                limits.minFrameDurationNs,
            )
            if (frameDurationNs > limits.maxFrameDurationNs) return null
            val role = when {
                ev < 0 -> Role.DARK
                ev > 0 -> Role.LIGHT
                else -> Role.REFERENCE
            }
            Exposure(
                index = index,
                role = role,
                exposureTimeNs = exposureNs,
                sensitivity = sensitivity,
                frameDurationNs = frameDurationNs,
                evOffset = ev,
            )
        }
        if (exposures.map { it.exposureTimeNs }.distinct().size != FRAME_COUNT) {
            return null
        }
        val referenceIndex = exposures.indexOfFirst { it.evOffset == 0 }
        if (referenceIndex < 0) return null
        val timeoutMs = acquisitionTimeoutMs(
            exposures,
            inputs.timeoutCapMs,
        ) ?: return null
        return Plan(
            cameraId = inputs.cameraId,
            width = inputs.width,
            height = inputs.height,
            format = inputs.outputFormat,
            exposures = exposures,
            referenceIndex = referenceIndex,
            orientationDegrees = inputs.orientationDegrees,
            timeoutMs = timeoutMs,
        )
    }

    fun acquisitionTimeoutMs(
        exposures: List<Exposure>,
        capMs: Long = ACQUISITION_CAP_MS,
        marginMs: Long = SCHEDULING_MARGIN_MS,
    ): Long? {
        if (exposures.size != FRAME_COUNT || capMs <= 0L || marginMs < 0L) {
            return null
        }
        var totalNs = 0L
        for (exposure in exposures) {
            if (exposure.exposureTimeNs <= 0L ||
                exposure.frameDurationNs <= 0L ||
                exposure.frameDurationNs < exposure.exposureTimeNs ||
                exposure.sensitivity <= 0
            ) {
                return null
            }
            if (exposure.frameDurationNs > Long.MAX_VALUE - totalNs) return null
            totalNs += exposure.frameDurationNs
        }
        if (marginMs > (Long.MAX_VALUE / 1_000_000L)) return null
        val marginNs = marginMs * 1_000_000L
        if (marginNs > Long.MAX_VALUE - totalNs) return null
        totalNs += marginNs
        val roundedMs = totalNs / 1_000_000L +
            if (totalNs % 1_000_000L == 0L) 0L else 1L
        if (roundedMs <= 0L || roundedMs > capMs) return null
        return roundedMs
    }

    fun matchesSensorSettings(
        exposure: Exposure,
        resultExposureTimeNs: Long,
        resultSensitivity: Int,
    ): Boolean = resultExposureTimeNs > 0L && resultSensitivity > 0 &&
        withinSensorTolerance(resultExposureTimeNs, exposure.exposureTimeNs) &&
        withinSensorTolerance(
            resultSensitivity.toLong(),
            exposure.sensitivity.toLong(),
        )

    fun matchesCaptureResult(
        exposure: Exposure,
        imageTimestampNs: Long,
        resultTimestampNs: Long,
        resultExposureTimeNs: Long,
        resultSensitivity: Int,
    ): Boolean = imageTimestampNs == resultTimestampNs &&
        matchesSensorSettings(
            exposure,
            resultExposureTimeNs,
            resultSensitivity,
        )

    /**
     * Allow bounded sensor quantization for individual requests.
     * Measured bracket ordering is validated after all frames arrive.
     */
    private fun withinSensorTolerance(actual: Long, requested: Long): Boolean {
        if (actual <= 0L || requested <= 0L) return false
        val slack = (requested / 100L) * MAX_SENSOR_MISMATCH_PERCENT +
            ((requested % 100L) * MAX_SENSOR_MISMATCH_PERCENT) / 100L
        val difference = if (actual >= requested) {
            actual - requested
        } else {
            requested - actual
        }
        return difference <= slack
    }

    fun hasOrderedMeasuredExposure(frames: List<CapturedFrame>): Boolean {
        if (frames.size != FRAME_COUNT) return false
        val dark = frames.singleOrNull {
            it.exposure.role == Role.DARK
        } ?: return false
        val reference = frames.singleOrNull {
            it.exposure.role == Role.REFERENCE
        } ?: return false
        val light = frames.singleOrNull {
            it.exposure.role == Role.LIGHT
        } ?: return false
        if (frames.any {
                it.resultExposureTimeNs !in 1L..MAX_BRACKET_EXPOSURE_NS ||
                    it.resultSensitivity <= 0
            }
        ) {
            return false
        }
        fun measuredExposure(frame: CapturedFrame): Long =
            frame.resultExposureTimeNs * frame.resultSensitivity.toLong()
        return measuredExposure(dark) < measuredExposure(reference) &&
            measuredExposure(reference) < measuredExposure(light)
    }

    const val MAX_SENSOR_MISMATCH_PERCENT = 5L

    fun acceptsMetering(
        aeState: Int?,
        exposureTimeNs: Long?,
        sensitivity: Int?,
    ): Boolean = (aeState == AE_STATE_CONVERGED || aeState == AE_STATE_LOCKED) &&
        exposureTimeNs != null && exposureTimeNs > 0L &&
        sensitivity != null && sensitivity > 0

    const val AE_STATE_CONVERGED = 2
    const val AE_STATE_LOCKED = 3
}
