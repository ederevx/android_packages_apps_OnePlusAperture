/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

object ToolbarGeometry {
    // Keeps ceil() from rounding exact quarter turns up on cos/sin residue.
    private const val ROTATION_EPSILON = 1e-6

    data class Extent(
        val width: Int,
        val height: Int,
    )

    fun rotatedExtentAt(
        width: Int,
        height: Int,
        degrees: Float,
    ): Extent {
        require(width >= 0 && height >= 0)
        val radians = Math.toRadians(degrees.toDouble())
        val cosine = abs(cos(radians))
        val sine = abs(sin(radians))
        return Extent(
            width = ceil(width * cosine + height * sine - ROTATION_EPSILON).toInt(),
            height = ceil(width * sine + height * cosine - ROTATION_EPSILON).toInt(),
        )
    }
}
