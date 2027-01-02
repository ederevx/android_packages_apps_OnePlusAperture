/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

data class ModeToolbarSpec(
    val showPhotoOptions: Boolean,
    val showProOptions: Boolean,
    val showAspectRatio: Boolean,
    val showVideoControls: Boolean,
    val showTimer: Boolean,
    val showGrid: Boolean,
    val showSettings: Boolean,
    val showLensSelector: Boolean,
    val showFlipCamera: Boolean,
)

fun toolbarSpec(mode: CameraMode): ModeToolbarSpec {
    val photo = mode.isPhoto
    val video = mode.isVideo
    val common = photo || video
    val slowMotion = mode == CameraMode.SLOW_MOTION
    return ModeToolbarSpec(
        showPhotoOptions = common,
        showProOptions = mode == CameraMode.PRO,
        showAspectRatio = photo,
        showVideoControls = video,
        showTimer = common,
        showGrid = common,
        showSettings = common,
        showLensSelector = !slowMotion,
        showFlipCamera = !slowMotion,
    )
}

object PreparedModeCatalog {
    fun snapshot(modes: Collection<CameraMode>): Map<CameraMode, ModeToolbarSpec> =
        modes.distinct().associateWith(::toolbarSpec)
}
