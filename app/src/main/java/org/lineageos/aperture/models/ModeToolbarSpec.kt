/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

data class ModeToolbarSpec(
    val mode: CameraMode,
    val showPhotoOptions: Boolean,
    val showProOptions: Boolean,
    val showAspectRatio: Boolean,
    val showEffect: Boolean,
    val showVideoControls: Boolean,
    val showTimer: Boolean,
    val showGrid: Boolean,
    val showSettings: Boolean,
    val showLensSelector: Boolean,
    val showFlipCamera: Boolean,
    val defaultProExpanded: Boolean,
)

fun toolbarSpec(mode: CameraMode): ModeToolbarSpec {
    val photo = mode.isPhoto
    val video = mode.isVideo
    val common = photo || video
    val pro = mode == CameraMode.PRO
    val slowMotion = mode == CameraMode.SLOW_MOTION
    return ModeToolbarSpec(
        mode = mode,
        showPhotoOptions = common,
        showProOptions = pro,
        showAspectRatio = photo,
        showEffect = mode == CameraMode.PHOTO,
        showVideoControls = video,
        showTimer = common,
        showGrid = common,
        showSettings = common,
        showLensSelector = !slowMotion,
        showFlipCamera = !slowMotion,
        defaultProExpanded = pro,
    )
}

object PreparedModeCatalog {
    fun snapshot(modes: Collection<CameraMode>): Map<CameraMode, ModeToolbarSpec> =
        modes.distinct().associateWith(::toolbarSpec)
}
