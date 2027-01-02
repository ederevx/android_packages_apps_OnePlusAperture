/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import kotlin.math.roundToInt

object ProDropdownGeometry {
    data class Layout(
        val triggerTranslationY: Float,
        val iconTop: Float,
        val rowTranslationY: Float,
        val backgroundTop: Int = 0,
        val backgroundBottom: Int,
        val chevronRotation: Float,
    )

    data class Bounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        fun intersects(other: Bounds): Boolean =
            left < other.right &&
                right > other.left &&
                top < other.bottom &&
                bottom > other.top
    }

    fun layout(
        progress: Float,
        safeTop: Int,
        rowHeight: Int,
        gap: Int = 0,
    ): Layout {
        val clamped = progress.coerceIn(0f, 1f)
        val displacement = rowHeight * clamped
        val triggerTranslationY = displacement + gap * clamped
        return Layout(
            triggerTranslationY = triggerTranslationY,
            iconTop = safeTop + triggerTranslationY,
            rowTranslationY = displacement - rowHeight,
            backgroundBottom = (safeTop + displacement).roundToInt(),
            chevronRotation = 180f * clamped,
        )
    }

    fun clearance(
        safeInsetTop: Int,
        gap: Int,
        finderWidth: Int,
        safeInsetLeft: Int,
        safeInsetRight: Int,
        triggerSize: Int,
        rowHeight: Int,
        island: Bounds?,
    ): Int {
        val baseline = safeInsetTop + gap
        if (island == null) {
            return baseline
        }

        val left = safeInsetLeft
        val right = (finderWidth - safeInsetRight).coerceAtLeast(left)
        val center = left + (right - left) / 2
        val triggerLeft = center - triggerSize / 2
        val trigger = Bounds(
            left = triggerLeft,
            top = baseline,
            right = triggerLeft + triggerSize,
            bottom = baseline + rowHeight + triggerSize,
        )
        val panel = Bounds(
            left = left,
            top = baseline,
            right = right,
            bottom = baseline + rowHeight,
        )

        return if (trigger.intersects(island) || panel.intersects(island)) {
            maxOf(baseline, island.bottom + gap)
        } else {
            baseline
        }
    }
}
