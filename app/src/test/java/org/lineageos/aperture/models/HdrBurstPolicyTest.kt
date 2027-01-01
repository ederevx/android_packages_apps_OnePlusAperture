/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HdrBurstPolicyTest {
    private val jpeg = HdrBurstPolicy.Output(
        width = 2304,
        height = 1728,
        minFrameDurationNs = 33_333_333L,
        stallDurationNs = 30_000_000L,
    )
    private val preview = HdrBurstPolicy.Output(
        width = 1440,
        height = 1080,
        minFrameDurationNs = 16_666_666L,
        stallDurationNs = 0L,
    )
    private val exposures = listOf(
        HdrFusionPolicy.Exposure(14_705_882L, 3200),
        HdrFusionPolicy.Exposure(58_823_529L, 3200),
        HdrFusionPolicy.Exposure(235_294_117L, 3200),
    )
    private val base = HdrBurstPolicy.Inputs(
        photoEligible = true,
        supportsManualSensor = true,
        supportsBurstCapture = true,
        supportsPerFrameControl = true,
        supportsRequiredRequestKeys = true,
        supportsRequiredResultKeys = true,
        hasZoomControl = true,
        hasOrientationControl = true,
        photoAspectRatio = 4.0 / 3.0,
        jpegOutputs = listOf(jpeg),
        previewOutputs = listOf(preview),
        plannedExposures = exposures,
    )

    @Test
    fun selectsQualifiedJpegAndPreviewStreams() {
        val selection = HdrBurstPolicy.select(base)
        assertNotNull(selection)
        assertEquals(jpeg, selection!!.jpeg)
        assertEquals(preview, selection.preview)
        assertEquals(1_168L, selection.acquisitionTimeoutMs)
        assertEquals(HdrProcessingConfig.HDR_BURST_MAX_ENCODED_BYTES, selection.maxEncodedBytes)
    }

    @Test
    fun prefersLargestBoundedMatchingJpegAndPreview() {
        val large = HdrBurstPolicy.Output(4608, 3456, 33_333_333L, 30_000_000L)
        val small = HdrBurstPolicy.Output(1152, 864, 16_666_666L, 10_000_000L)
        val smallPreview = HdrBurstPolicy.Output(640, 480, 16_666_666L, 0L)
        val selection = HdrBurstPolicy.select(
            base.copy(
                jpegOutputs = listOf(small, jpeg, large),
                previewOutputs = listOf(smallPreview, preview),
            )
        )
        assertNotNull(selection)
        assertEquals(jpeg, selection!!.jpeg)
        assertEquals(preview, selection.preview)
    }

    @Test
    fun rejectsOversizedPreviewOutputs() {
        val oversizedPreview = HdrBurstPolicy.Output(
            1920,
            1440,
            16_666_666L,
            0L,
        )
        assertNull(
            HdrBurstPolicy.select(
                base.copy(previewOutputs = listOf(oversizedPreview))
            )
        )
    }

    @Test
    fun rejectsMissingCapabilitiesAndControlKeys() {
        val rejected = listOf(
            base.copy(photoEligible = false),
            base.copy(supportsManualSensor = false),
            base.copy(supportsBurstCapture = false),
            base.copy(supportsPerFrameControl = false),
            base.copy(supportsRequiredRequestKeys = false),
            base.copy(supportsRequiredResultKeys = false),
            base.copy(hasZoomControl = false),
            base.copy(hasOrientationControl = false),
            base.copy(sessionConfigurationSupported = false),
        )
        rejected.forEach { input ->
            assertNull(HdrBurstPolicy.select(input))
        }
    }

    @Test
    fun rejectsUnsupportedOrTooSmallJpegOutputs() {
        assertNull(
            HdrBurstPolicy.select(
                base.copy(jpegOutputs = emptyList())
            )
        )
        assertNull(
            HdrBurstPolicy.select(
                base.copy(
                    jpegOutputs = listOf(
                        HdrBurstPolicy.Output(1152, 864, 16_666_666L, 10_000_000L)
                    )
                )
            )
        )
        assertNull(
            HdrBurstPolicy.select(
                base.copy(
                    jpegOutputs = listOf(
                        HdrBurstPolicy.Output(1728, 1728, 33_333_333L, 30_000_000L)
                    )
                )
            )
        )
        assertNull(
            HdrBurstPolicy.select(
                base.copy(
                    jpegOutputs = listOf(
                        HdrBurstPolicy.Output(2304, 1728, 0L, 30_000_000L)
                    )
                )
            )
        )
        assertNull(
            HdrBurstPolicy.select(
                base.copy(
                    jpegOutputs = listOf(
                        HdrBurstPolicy.Output(2304, 1728, 33_333_333L, -1L)
                    )
                )
            )
        )
    }

    @Test
    fun rejectsExcessiveStallOrMemoryRequirement() {
        val slowJpeg = jpeg.copy(stallDurationNs = 2_000_000_000L)
        assertNull(
            HdrBurstPolicy.select(base.copy(jpegOutputs = listOf(slowJpeg)))
        )
        assertNull(
            HdrBurstPolicy.select(
                base.copy(processMemoryAllowanceBytes = 64L * 1024L * 1024L)
            )
        )
        assertNull(base.copy(maxEncodedBytes = 0L).let(HdrBurstPolicy::select))
    }

    @Test
    fun computesBoundedAcquisitionTimeoutAndPeakMemory() {
        val timeout = HdrBurstPolicy.acquisitionTimeoutMs(
            exposures,
            jpeg,
            marginMs = 750L,
            capMs = 5_000L,
        )
        assertNotNull(timeout)
        assertEquals(1_168L, timeout)
        assertNull(
            HdrBurstPolicy.acquisitionTimeoutMs(
                exposures,
                jpeg,
                marginMs = 750L,
                capMs = 1_000L,
            )
        )
        assertNull(
            HdrBurstPolicy.acquisitionTimeoutMs(
                listOf(HdrFusionPolicy.Exposure(0L, 100)),
                jpeg,
            )
        )
        assertEquals(
            2304L * 1728L * 32L,
            HdrBurstPolicy.estimatePeakMemoryBytes(2304L * 1728L, 3),
        )
        assertNull(HdrBurstPolicy.estimatePeakMemoryBytes(0L, 3))
        assertNull(HdrBurstPolicy.estimatePeakMemoryBytes(100L, 4))
    }
}
