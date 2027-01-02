/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorVideoHdrPolicyTest {
    @Test
    fun supportsOnlyOptInOrdinarySdrVideo() {
        assertTrue(
            VendorVideoHdrPolicy.supports(
                CameraMode.VIDEO,
                VideoDynamicRange.SDR,
                cameraSupportsVendorVideoHdr = true,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.supports(
                CameraMode.VIDEO,
                VideoDynamicRange.SDR,
                cameraSupportsVendorVideoHdr = false,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.supports(
                CameraMode.PHOTO,
                VideoDynamicRange.SDR,
                cameraSupportsVendorVideoHdr = true,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.supports(
                CameraMode.SLOW_MOTION,
                VideoDynamicRange.SDR,
                cameraSupportsVendorVideoHdr = true,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.supports(
                CameraMode.VIDEO,
                VideoDynamicRange.HLG_10_BIT,
                cameraSupportsVendorVideoHdr = true,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.supports(
                CameraMode.VIDEO,
                VideoDynamicRange.HDR10_10_BIT,
                cameraSupportsVendorVideoHdr = true,
            )
        )
    }

    @Test
    fun effectiveRequiresBothRequestAndSupport() {
        assertTrue(VendorVideoHdrPolicy.effective(true, true))
        assertFalse(VendorVideoHdrPolicy.effective(true, false))
        assertFalse(VendorVideoHdrPolicy.effective(false, true))
        assertFalse(VendorVideoHdrPolicy.effective(false, false))
    }

    @Test
    fun toggleEnabledRequiresVisibleIdleAndNoStopOrToggleInFlight() {
        assertTrue(
            VendorVideoHdrPolicy.toggleEnabled(
                visible = true,
                cameraState = CameraState.IDLE,
                stopping = false,
                toggleInFlight = false,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.toggleEnabled(
                visible = false,
                cameraState = CameraState.IDLE,
                stopping = false,
                toggleInFlight = false,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.toggleEnabled(
                visible = true,
                cameraState = CameraState.PRE_RECORDING_VIDEO,
                stopping = false,
                toggleInFlight = false,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.toggleEnabled(
                visible = true,
                cameraState = CameraState.IDLE,
                stopping = true,
                toggleInFlight = false,
            )
        )
        assertFalse(
            VendorVideoHdrPolicy.toggleEnabled(
                visible = true,
                cameraState = CameraState.IDLE,
                stopping = false,
                toggleInFlight = true,
            )
        )
    }
}
