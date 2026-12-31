/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

/**
 * Camera mode owned controls that pop in or out on a mode switch.
 *
 * Controls that animate themselves (the options palette, the shutter morph and the mode
 * selector) are deliberately not part of this set. The Pro drop down keeps its own expand and
 * collapse animation while open, but the chrome it is made of is faded with the mode switch.
 *
 * @param inOptionsPalette Whether the control only ever shows up inside the options palette,
 *   which a mode switch closes anyway, and therefore never makes a switch visible on its own
 */
enum class ModeChrome(val inOptionsPalette: Boolean) {
    PRO_BUTTON(false),
    GOOGLE_LENS_BUTTON(false),
    LENS_SELECTOR(false),
    FLIP_CAMERA_BUTTON(false),
    PRO_TOOLBAR(false),
    ASPECT_RATIO_BUTTON(true),
    EFFECT_BUTTON(true),
    VIDEO_QUALITY_BUTTON(true),
    VIDEO_FRAME_RATE_BUTTON(true),
    VIDEO_DYNAMIC_RANGE_BUTTON(true),
    MIC_BUTTON(true),
    TIMER_BUTTON(true),
    GRID_BUTTON(true),
    SETTINGS_BUTTON(true),
    ;

    companion object {
        /**
         * Chrome the [mode] shows, ignoring device capabilities: capability gated chrome is
         * reported visible so a switch that toggles its mode condition still fades. Fading a
         * view that the device keeps hidden is a no-op.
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
                if (mode == CameraMode.PHOTO) add(EFFECT_BUTTON)
                if (spec.showVideoControls) {
                    add(VIDEO_QUALITY_BUTTON)
                    add(VIDEO_FRAME_RATE_BUTTON)
                    add(VIDEO_DYNAMIC_RANGE_BUTTON)
                    add(MIC_BUTTON)
                }
                if (spec.showTimer) add(TIMER_BUTTON)
                if (spec.showGrid) add(GRID_BUTTON)
                if (spec.showSettings) add(SETTINGS_BUTTON)
            }
        }

        /** Chrome whose visibility differs between [from] and [to]. */
        fun changed(from: CameraMode, to: CameraMode): Set<ModeChrome> {
            val fromChrome = visibleIn(from)
            val toChrome = visibleIn(to)
            return (fromChrome - toChrome) + (toChrome - fromChrome)
        }

        /**
         * Whether [from] -> [to] visibly changes on screen chrome, i.e. whether the switch needs
         * a fade. Switches that only reshuffle options palette controls are applied straight
         * away.
         */
        fun hasVisibleChange(from: CameraMode, to: CameraMode): Boolean =
            changed(from, to).any { !it.inOptionsPalette }
    }
}
