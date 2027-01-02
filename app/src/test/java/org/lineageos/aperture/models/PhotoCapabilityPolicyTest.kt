/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import androidx.camera.extensions.ExtensionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCapabilityPolicyTest {
    @Test
    fun unsupportedStoredEffectFallsBackToNone() {
        assertEquals(
            ExtensionMode.NONE,
            PhotoCapabilityPolicy.extensionMode(
                requested = ExtensionMode.BOKEH,
                supported = setOf(ExtensionMode.NONE, ExtensionMode.HDR),
                isPro = false,
            ),
        )
    }

    @Test
    fun supportedHdrIsPreserved() {
        assertEquals(
            ExtensionMode.HDR,
            PhotoCapabilityPolicy.extensionMode(
                requested = ExtensionMode.HDR,
                supported = setOf(ExtensionMode.NONE, ExtensionMode.HDR),
                isPro = false,
            ),
        )
    }

    @Test
    fun proAlwaysUsesNone() {
        assertEquals(
            ExtensionMode.NONE,
            PhotoCapabilityPolicy.extensionMode(
                requested = ExtensionMode.HDR,
                supported = setOf(ExtensionMode.NONE, ExtensionMode.HDR),
                isPro = true,
            ),
        )
    }

    @Test
    fun noneOnlyHidesEffects() {
        assertFalse(
            PhotoCapabilityPolicy.isHdrOnlyEffectSet(setOf(ExtensionMode.NONE)),
        )
    }

    @Test
    fun hdrOnlyUsesDirectHdrPresentation() {
        assertTrue(
            PhotoCapabilityPolicy.isHdrOnlyEffectSet(
                setOf(ExtensionMode.NONE, ExtensionMode.HDR),
            ),
        )
    }

    @Test
    fun multipleEffectsPreserveCycling() {
        assertFalse(
            PhotoCapabilityPolicy.isHdrOnlyEffectSet(
                setOf(ExtensionMode.NONE, ExtensionMode.HDR, ExtensionMode.NIGHT),
            ),
        )
        assertFalse(
            PhotoCapabilityPolicy.isHdrOnlyEffectSet(
                setOf(ExtensionMode.NONE, ExtensionMode.BOKEH),
            ),
        )
    }

    @Test
    fun rawTakesPrecedenceOverUltraHdr() {
        assertEquals(
            PhotoOutputFormat.RAW,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = true,
                disableJpegWithRaw = true,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                    PhotoOutputFormat.RAW,
                    PhotoOutputFormat.RAW_JPEG,
                ),
            ),
        )
    }

    @Test
    fun rawJpegTakesPrecedenceWhenJpegIsNotDisabled() {
        assertEquals(
            PhotoOutputFormat.RAW_JPEG,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = true,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                    PhotoOutputFormat.RAW_JPEG,
                ),
            ),
        )
    }

    @Test
    fun singleCaptureUsesJpeg() {
        assertEquals(
            PhotoOutputFormat.JPEG,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = true,
                enableRawImageCapture = true,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                    PhotoOutputFormat.RAW,
                    PhotoOutputFormat.RAW_JPEG,
                ),
            ),
        )
    }

    @Test
    fun proUsesJpeg() {
        assertEquals(
            PhotoOutputFormat.JPEG,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = true,
                inSingleCapture = false,
                enableRawImageCapture = false,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                ),
            ),
        )
    }

    @Test
    fun unsupportedUltraHdrFallsBackToJpeg() {
        assertEquals(
            PhotoOutputFormat.JPEG,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = false,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(PhotoOutputFormat.JPEG),
            ),
        )
    }

    @Test
    fun supportedUltraHdrIsSelectedWhenRequested() {
        assertEquals(
            PhotoOutputFormat.JPEG_ULTRA_HDR,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = false,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                ),
            ),
        )
        assertTrue(
            PhotoCapabilityPolicy.isUltraHdrSelected(PhotoOutputFormat.JPEG_ULTRA_HDR),
        )
        assertFalse(
            PhotoCapabilityPolicy.isUltraHdrSelected(PhotoOutputFormat.JPEG),
        )
    }

    @Test
    fun ultraHdrShortcutRequiresOrdinaryPhotoAndNoExtension() {
        assertTrue(
            PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
                cameraMode = CameraMode.PHOTO,
                extensionMode = ExtensionMode.NONE,
                inSingleCapture = false,
                photoOutputFormat = PhotoOutputFormat.JPEG,
                supportsUltraHdr = true,
            ),
        )
        assertFalse(
            PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
                cameraMode = CameraMode.PRO,
                extensionMode = ExtensionMode.NONE,
                inSingleCapture = false,
                photoOutputFormat = PhotoOutputFormat.JPEG,
                supportsUltraHdr = true,
            ),
        )
        assertFalse(
            PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
                cameraMode = CameraMode.PHOTO,
                extensionMode = ExtensionMode.HDR,
                inSingleCapture = false,
                photoOutputFormat = PhotoOutputFormat.JPEG,
                supportsUltraHdr = true,
            ),
        )
        assertFalse(
            PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
                cameraMode = CameraMode.PHOTO,
                extensionMode = ExtensionMode.NONE,
                inSingleCapture = true,
                photoOutputFormat = PhotoOutputFormat.JPEG,
                supportsUltraHdr = true,
            ),
        )
        assertFalse(
            PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
                cameraMode = CameraMode.PHOTO,
                extensionMode = ExtensionMode.NONE,
                inSingleCapture = false,
                photoOutputFormat = PhotoOutputFormat.RAW,
                supportsUltraHdr = true,
            ),
        )
        assertFalse(
            PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
                cameraMode = CameraMode.PHOTO,
                extensionMode = ExtensionMode.NONE,
                inSingleCapture = false,
                photoOutputFormat = PhotoOutputFormat.JPEG,
                supportsUltraHdr = false,
            ),
        )
    }

    @Test
    fun extensionAndUltraHdrIncompatibleCombinationFallsBackToJpeg() {
        assertEquals(
            PhotoOutputFormat.JPEG,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = false,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.HDR,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                ),
            ),
        )
    }

    @Test
    fun enablingExtensionWhileUltraHdrSelectedFallsBackToJpeg() {
        assertEquals(
            PhotoOutputFormat.JPEG,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = false,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NIGHT,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                ),
            ),
        )
    }

    @Test
    fun disablingExtensionRestoresPersistedUltraHdrPreference() {
        assertEquals(
            PhotoOutputFormat.JPEG_ULTRA_HDR,
            PhotoCapabilityPolicy.photoOutputFormat(
                isPro = false,
                inSingleCapture = false,
                enableRawImageCapture = false,
                disableJpegWithRaw = false,
                usePhotoJpegUltraHdr = true,
                extensionMode = ExtensionMode.NONE,
                supported = setOf(
                    PhotoOutputFormat.JPEG,
                    PhotoOutputFormat.JPEG_ULTRA_HDR,
                ),
            ),
        )
    }
}
