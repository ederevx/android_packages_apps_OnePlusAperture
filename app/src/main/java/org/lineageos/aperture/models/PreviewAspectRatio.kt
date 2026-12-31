/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Aspect ratio a camera configuration is previewed and captured at.
 */
enum class PreviewAspectRatio {
    RATIO_4_3,
    RATIO_16_9,
    ;

    companion object {
        /**
         * Map an output resolution to the closest preview aspect ratio.
         *
         * Anything narrower than 16:9 (4:3, 3:2, ...) is framed as 4:3 so the preview never
         * crops the captured frame.
         */
        fun fromResolution(width: Int, height: Int): PreviewAspectRatio {
            if (width <= 0 || height <= 0) {
                return RATIO_16_9
            }

            val landscapeWidth = maxOf(width, height)
            val landscapeHeight = minOf(width, height)

            return if (landscapeWidth * 9 < landscapeHeight * 16) {
                RATIO_4_3
            } else {
                RATIO_16_9
            }
        }
    }
}
