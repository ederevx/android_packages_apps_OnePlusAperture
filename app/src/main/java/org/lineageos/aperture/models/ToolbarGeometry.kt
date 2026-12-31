/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.ceil
import kotlin.math.hypot

object ToolbarGeometry {
    data class Extent(
        val width: Int,
        val height: Int,
    )

    fun rotatedExtent(
        width: Int,
        height: Int,
        quarterTurns: Int,
    ): Extent {
        require(width >= 0 && height >= 0)
        val turns = ((quarterTurns % 4) + 4) % 4
        return if (turns % 2 == 0) {
            Extent(width, height)
        } else {
            Extent(height, width)
        }
    }

    fun projectedEnvelope(
        width: Int,
        height: Int,
    ): Extent {
        require(width >= 0 && height >= 0)
        val diagonal = ceil(hypot(width.toDouble(), height.toDouble())).toInt()
        return Extent(
            width = maxOf(width, diagonal),
            height = maxOf(height, diagonal),
        )
    }

    fun quarterTurnsFromRotation(degrees: Float): Int {
        val normalized = ((degrees % 360f) + 360f) % 360f
        return (((normalized + 45f) / 90f).toInt()) % 4
    }
}
