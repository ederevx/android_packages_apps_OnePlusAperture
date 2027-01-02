/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Camera mode owned controls configured by the activity on a mode switch.
 *
 * Controls that animate themselves (the options palette, the shutter morph and the mode
 * selector) are deliberately not part of this set.
 *
 * @param inOptionsPalette Whether the control only ever shows up inside the options palette,
 *   which a mode switch closes anyway
 */
enum class ModeChrome(val inOptionsPalette: Boolean) {
    PRO_BUTTON(false),
    GOOGLE_LENS_BUTTON(false),
    LENS_SELECTOR(false),
    FLIP_CAMERA_BUTTON(false),
    PRO_TOOLBAR(false),
    ASPECT_RATIO_BUTTON(true),
    EFFECT_BUTTON(true),
    PHOTO_ULTRA_HDR_BUTTON(true),
    PHOTO_HDR_BUTTON(true),
    VIDEO_QUALITY_BUTTON(true),
    VIDEO_FRAME_RATE_BUTTON(true),
    VIDEO_DYNAMIC_RANGE_BUTTON(true),
    VIDEO_VENDOR_HDR_BUTTON(true),
    VIDEO_STABILIZATION_BUTTON(true),
    MIC_BUTTON(true),
    TIMER_BUTTON(true),
    GRID_BUTTON(true),
    SETTINGS_BUTTON(true),
    ;

    companion object {
        /**
         * Chrome the [mode] shows, ignoring device capabilities: capability gated chrome is
         * still reported visible here and hidden by its dedicated capability gate.
         */
        fun visibleIn(mode: CameraMode): Set<ModeChrome> {
            val spec = toolbarSpec(mode)
            return buildSet {
                if (spec.showPhotoOptions) add(PRO_BUTTON)
                if (mode == CameraMode.QR) add(GOOGLE_LENS_BUTTON)
                if (spec.showLensSelector) add(LENS_SELECTOR)
                if (spec.showFlipCamera) add(FLIP_CAMERA_BUTTON)
                if (spec.showProOptions) add(PRO_TOOLBAR)
                if (spec.showAspectRatio) add(ASPECT_RATIO_BUTTON)
                if (mode == CameraMode.PHOTO) {
                    add(EFFECT_BUTTON)
                    add(PHOTO_ULTRA_HDR_BUTTON)
                    add(PHOTO_HDR_BUTTON)
                }
                if (spec.showVideoControls) {
                    add(VIDEO_QUALITY_BUTTON)
                    add(VIDEO_FRAME_RATE_BUTTON)
                    add(VIDEO_DYNAMIC_RANGE_BUTTON)
                    if (mode == CameraMode.VIDEO) {
                        add(VIDEO_VENDOR_HDR_BUTTON)
                        add(VIDEO_STABILIZATION_BUTTON)
                    }
                    add(MIC_BUTTON)
                }
                if (spec.showTimer) add(TIMER_BUTTON)
                if (spec.showGrid) add(GRID_BUTTON)
                if (spec.showSettings) add(SETTINGS_BUTTON)
            }
        }

    }
}
