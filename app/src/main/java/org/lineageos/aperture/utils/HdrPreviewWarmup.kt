/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

internal object HdrPreviewWarmup {
    fun isReady(results: Int, images: Int, requiredResults: Int): Boolean =
        requiredResults > 0 && results >= requiredResults && images >= 1
}
