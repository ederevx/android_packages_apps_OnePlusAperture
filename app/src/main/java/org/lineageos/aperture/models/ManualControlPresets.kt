/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.roundToLong

internal class ManualControlPresets(
    private val limits: ManualControls.Limits,
) {
    enum class Parameter {
        ISO,
        SHUTTER,
        WHITE_BALANCE,
        FOCUS,
    }

    private val sensitivities = limits.exposure?.let {
        stops(
            it.sensitivity.first.toLong()..it.sensitivity.last.toLong(),
            ISO_STOPS,
        ).map(Long::toInt)
    }.orEmpty()

    private val vendorIsoRange: IntRange? =
        limits.exposure?.vendorIsoExpPriority?.isoRange

    private val vendorSensitivities = vendorIsoRange?.let {
        stops(it.first.toLong()..it.last.toLong(), ISO_STOPS).map(Long::toInt)
    }.orEmpty()

    private val exposureTimes = limits.exposure?.let {
        stops(it.exposureTimeNs, SHUTTER_STOPS)
    }.orEmpty()

    /**
     * Shutter stops offered while ISO is automatic. The vendor exposure
     * priority path keeps AE running; the HAL freezes the sensor when that
     * request has to integrate for seconds, so the selection stays inside the
     * preview budget and never reaches the dedicated long exposure session.
     */
    private val autoIsoExposureTimes = limits.exposure?.let { exposure ->
        val budget = exposure.vendorIsoExpPriority?.maxExposureTimeNs
            ?: return@let emptyList()
        val upper = minOf(exposure.exposureTimeNs.last, budget)
        if (upper < exposure.exposureTimeNs.first) {
            emptyList()
        } else {
            stops(exposure.exposureTimeNs.first..upper, SHUTTER_STOPS)
        }
    }.orEmpty()

    private val focusDistances = limits.focus?.let { focus ->
        FOCUS_POSITIONS.map(focus::valueAt).distinct()
    }.orEmpty()

    fun supports(parameter: Parameter): Boolean = when (parameter) {
        Parameter.ISO -> sensitivities.isNotEmpty()
        Parameter.SHUTTER -> exposureTimes.isNotEmpty()
        Parameter.WHITE_BALANCE -> limits.whiteBalances.isNotEmpty()
        Parameter.FOCUS -> focusDistances.isNotEmpty()
    }

    fun next(
        parameter: Parameter,
        current: ManualControls?,
    ): ManualControls? {
        require(supports(parameter))
        require(current == null || limits.contains(current))

        var exposure = current?.exposure
        var whiteBalance = current?.whiteBalance
        var focusDistance = current?.focusDistance

        when (parameter) {
            Parameter.ISO -> {
                val previous = exposure
                val independent = vendorIsoRange != null
                val stopsForIso = when {
                    independent && previous?.exposureTimeNs == null -> vendorSensitivities
                    else -> sensitivities
                }
                val sensitivity = nextStop(stopsForIso, previous?.sensitivity)
                exposure = when {
                    sensitivity == null -> if (independent) {
                        previous?.exposureTimeNs?.let { time ->
                            ManualControls.Exposure(
                                exposureTimeNs = clampToAutoIsoExposureTime(time),
                            )
                        }
                    } else {
                        null
                    }

                    independent -> ManualControls.Exposure(
                        sensitivity = sensitivity,
                        exposureTimeNs = previous?.exposureTimeNs,
                    )

                    else -> ManualControls.Exposure(
                        sensitivity = sensitivity,
                        exposureTimeNs = previous?.exposureTimeNs
                            ?: defaultExposureTime(),
                    )
                }
            }

            Parameter.SHUTTER -> {
                val previous = exposure
                val independent = vendorIsoRange != null
                val stopsForShutter = when {
                    // ISO automatic: the shutter runs on the vendor exposure
                    // priority path, which is capped to the preview budget.
                    independent && previous?.sensitivity == null -> autoIsoExposureTimes
                    else -> exposureTimes
                }
                val exposureTimeNs = nextStop(stopsForShutter, previous?.exposureTimeNs)
                exposure = when {
                    exposureTimeNs == null -> if (independent) {
                        previous?.sensitivity?.let { sensitivity ->
                            ManualControls.Exposure(
                                sensitivity = clampToVendorIso(sensitivity),
                            )
                        }
                    } else {
                        null
                    }

                    independent -> ManualControls.Exposure(
                        sensitivity = previous?.sensitivity,
                        exposureTimeNs = exposureTimeNs,
                    )

                    else -> ManualControls.Exposure(
                        sensitivity = previous?.sensitivity ?: defaultSensitivity(),
                        exposureTimeNs = exposureTimeNs,
                    )
                }
            }

            Parameter.WHITE_BALANCE -> {
                whiteBalance = nextStop(
                    limits.whiteBalances,
                    whiteBalance,
                )
            }

            Parameter.FOCUS -> {
                focusDistance = nextStop(
                    focusDistances,
                    focusDistance,
                )
            }
        }

        return ManualControls.create(
            exposure,
            whiteBalance,
            focusDistance,
        )
    }

    private fun clampToVendorIso(sensitivity: Int): Int {
        val range = requireNotNull(vendorIsoRange)
        if (sensitivity in range) {
            return sensitivity
        }
        return vendorSensitivities.lastOrNull { it <= sensitivity }
            ?: vendorSensitivities.first()
    }

    /**
     * Turning ISO automatic moves the shutter onto the vendor exposure
     * priority path, which is capped to the preview budget, so a longer
     * selection snaps down to the longest stop it can still express.
     * Returns null when no stop fits, which leaves the shutter automatic too.
     */
    private fun clampToAutoIsoExposureTime(exposureTimeNs: Long): Long? {
        val exposure = requireNotNull(limits.exposure)
        val budget = requireNotNull(exposure.vendorIsoExpPriority).maxExposureTimeNs
        if (exposureTimeNs <= budget) {
            return exposureTimeNs
        }
        return autoIsoExposureTimes.lastOrNull { it <= budget }
    }

    private fun defaultSensitivity(): Int {
        val range = requireNotNull(limits.exposure).sensitivity
        return ManualControls.midpointOf(
            range.first.toLong()..range.last.toLong()
        ).toInt()
    }

    private fun defaultExposureTime(): Long =
        ManualControls.midpointOf(
            requireNotNull(limits.exposure).exposureTimeNs
        )

    private fun <T : Comparable<T>> nextStop(
        values: List<T>,
        current: T?,
    ): T? = if (current == null) {
        values.firstOrNull()
    } else {
        values.firstOrNull { it > current }
    }

    private fun stops(
        range: LongRange,
        candidates: List<Long>,
    ): List<Long> {
        val values = candidates.filter { it in range }.toMutableList()
        if (values.none { it > range.first && it < range.last }) {
            values += ManualControls.midpointOf(range)
        }
        values += range.first
        values += range.last
        return values.distinct().sorted()
    }

    companion object {
        private val ISO_STOPS = listOf(
            50L, 100L, 200L, 400L, 800L, 1600L,
            3200L, 6400L, 12800L,
        )

        private val SHUTTER_STOPS = listOf(
            8000, 4000, 2000, 1000, 500, 250,
            125, 60, 30, 15, 8, 4, 2,
        ).map {
            // Camera2 represents exposure time in nanoseconds.
            (1_000_000_000.0 / it).roundToLong()
        } + listOf(1L, 2L, 4L, 8L, 15L, 30L).map {
            it * 1_000_000_000L
        }

        private val FOCUS_POSITIONS =
            listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
    }
}
