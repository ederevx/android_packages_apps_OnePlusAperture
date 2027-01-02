/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.hardware.camera2.CameraMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoStabilizationPolicyTest {
    @Test
    fun missingRequestKeyDisablesStabilization() {
        assertEquals(
            listOf(VideoStabilizationMode.OFF),
            VideoStabilizationPolicy.supportedModes(
                hasRequestKey = false,
                advertisedModes = intArrayOf(
                    CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON,
                ),
                supportsPreviewApi = true,
            ),
        )
    }

    @Test
    fun missingCharacteristicDisablesStabilization() {
        assertEquals(
            listOf(VideoStabilizationMode.OFF),
            VideoStabilizationPolicy.supportedModes(
                hasRequestKey = true,
                advertisedModes = null,
                supportsPreviewApi = true,
            ),
        )
    }

    @Test
    fun offOnlyDoesNotExposeControl() {
        val modes = VideoStabilizationPolicy.supportedModes(
            hasRequestKey = true,
            advertisedModes = intArrayOf(
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
            ),
            supportsPreviewApi = true,
        )
        assertEquals(listOf(VideoStabilizationMode.OFF), modes)
        assertFalse(VideoStabilizationPolicy.supports(modes))
    }

    @Test
    fun ordinaryOnIsSelectable() {
        val modes = VideoStabilizationPolicy.supportedModes(
            hasRequestKey = true,
            advertisedModes = intArrayOf(
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON,
            ),
            supportsPreviewApi = true,
        )
        assertEquals(
            listOf(VideoStabilizationMode.OFF, VideoStabilizationMode.ON),
            modes,
        )
        assertTrue(VideoStabilizationPolicy.supports(modes))
        assertEquals(VideoStabilizationMode.ON, VideoStabilizationPolicy.preferredMode(modes))
    }

    @Test
    fun previewRequiresSupportedApi() {
        val advertised = intArrayOf(
            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON,
            CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION,
        )
        assertEquals(
            listOf(VideoStabilizationMode.OFF, VideoStabilizationMode.ON),
            VideoStabilizationPolicy.supportedModes(
                hasRequestKey = true,
                advertisedModes = advertised,
                supportsPreviewApi = false,
            ),
        )
        assertEquals(
            listOf(
                VideoStabilizationMode.OFF,
                VideoStabilizationMode.ON,
                VideoStabilizationMode.ON_PREVIEW,
            ),
            VideoStabilizationPolicy.supportedModes(
                hasRequestKey = true,
                advertisedModes = advertised,
                supportsPreviewApi = true,
            ),
        )
    }

    @Test
    fun previewIsPreferredWhenAdvertised() {
        assertEquals(
            VideoStabilizationMode.ON_PREVIEW,
            VideoStabilizationPolicy.preferredMode(
                listOf(
                    VideoStabilizationMode.OFF,
                    VideoStabilizationMode.ON,
                    VideoStabilizationMode.ON_PREVIEW,
                ),
            ),
        )
    }

    @Test
    fun unsupportedModesAreIgnored() {
        assertEquals(
            listOf(VideoStabilizationMode.OFF),
            VideoStabilizationPolicy.supportedModes(
                hasRequestKey = true,
                advertisedModes = intArrayOf(
                    CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
                    99,
                ),
                supportsPreviewApi = true,
            ),
        )
    }

    @Test
    fun disabledSupportedVideoRequestsOff() {
        assertEquals(
            VideoStabilizationMode.OFF,
            VideoStabilizationPolicy.resolve(
                ordinaryVideo = true,
                enabled = false,
                supportedModes = listOf(
                    VideoStabilizationMode.OFF,
                    VideoStabilizationMode.ON,
                ),
            ),
        )
    }

    @Test
    fun unsupportedVideoClearsOverride() {
        assertNull(
            VideoStabilizationPolicy.resolve(
                ordinaryVideo = true,
                enabled = true,
                supportedModes = listOf(VideoStabilizationMode.OFF),
            ),
        )
    }

    @Test
    fun slowMotionClearsOverride() {
        assertNull(
            VideoStabilizationPolicy.resolve(
                ordinaryVideo = false,
                enabled = true,
                supportedModes = listOf(
                    VideoStabilizationMode.OFF,
                    VideoStabilizationMode.ON,
                ),
            ),
        )
    }

    @Test
    fun nonVideoClearsOverride() {
        assertNull(
            VideoStabilizationPolicy.resolve(
                ordinaryVideo = false,
                enabled = false,
                supportedModes = listOf(
                    VideoStabilizationMode.OFF,
                    VideoStabilizationMode.ON,
                ),
            ),
        )
    }
}
