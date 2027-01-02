/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ext

import androidx.camera.core.CameraSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager

val extensionModes = IntProgression.fromClosedRange(ExtensionMode.NONE, ExtensionMode.AUTO, 1)

internal fun ExtensionsManager.getSupportedModes(
    cameraSelector: CameraSelector,
): Set<Int> = buildSet {
    add(ExtensionMode.NONE)

    for (mode in extensionModes) {
        if (mode != ExtensionMode.NONE && isExtensionAvailable(cameraSelector, mode)) {
            add(mode)
        }
    }
}
