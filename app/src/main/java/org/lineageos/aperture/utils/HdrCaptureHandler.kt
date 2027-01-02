/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

internal fun interface HdrCaptureHandler {
    fun submit(request: HdrCaptureRequest): Boolean
}
