/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ext

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.os.Build
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.StillCaptureInterop
import androidx.core.util.toRange
import org.lineageos.aperture.models.ColorCorrectionAberrationMode
import org.lineageos.aperture.models.DistortionCorrectionMode
import org.lineageos.aperture.models.EdgeMode
import org.lineageos.aperture.models.FrameRate
import org.lineageos.aperture.models.HotPixelMode
import org.lineageos.aperture.models.ManualControls
import org.lineageos.aperture.models.ManualExposureRequest
import org.lineageos.aperture.models.NoiseReductionMode
import org.lineageos.aperture.models.QcCamera3VendorTags
import org.lineageos.aperture.models.ShadingMode
import org.lineageos.aperture.models.VideoStabilizationMode

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun <ValueT> CaptureRequestOptions.Builder.setOrClearCaptureRequestOption(
    key: CaptureRequest.Key<ValueT>,
    value: ValueT?
): CaptureRequestOptions.Builder = value?.let {
    setCaptureRequestOption(key, it)
} ?: clearCaptureRequestOption(key)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setFrameRate(
    frameRate: FrameRate?
) = setOrClearCaptureRequestOption(
    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
    frameRate?.range?.toRange(),
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setVideoStabilizationMode(
    videoStabilizationMode: VideoStabilizationMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
    when (videoStabilizationMode) {
        VideoStabilizationMode.OFF -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        VideoStabilizationMode.ON -> CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
        VideoStabilizationMode.ON_PREVIEW ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
            } else {
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            }

        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setVideoHdrMode(
    enabled: Boolean?,
) = setOrClearCaptureRequestOption(
    QcCamera3VendorTags.VIDEO_HDR_MODE,
    when (enabled) {
        true -> QcCamera3VendorTags.VIDEO_HDR_MODE_ON
        false -> QcCamera3VendorTags.VIDEO_HDR_MODE_OFF
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setEdgeMode(
    edgeMode: EdgeMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.EDGE_MODE,
    when (edgeMode) {
        EdgeMode.OFF -> CameraMetadata.EDGE_MODE_OFF
        EdgeMode.FAST -> CameraMetadata.EDGE_MODE_FAST
        EdgeMode.HIGH_QUALITY -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
        EdgeMode.ZERO_SHUTTER_LAG -> CameraMetadata.EDGE_MODE_ZERO_SHUTTER_LAG
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setNoiseReductionMode(
    noiseReductionMode: NoiseReductionMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.NOISE_REDUCTION_MODE,
    when (noiseReductionMode) {
        NoiseReductionMode.OFF -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
        NoiseReductionMode.FAST -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
        NoiseReductionMode.HIGH_QUALITY -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        NoiseReductionMode.MINIMAL -> CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
        NoiseReductionMode.ZERO_SHUTTER_LAG -> CameraMetadata.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setShadingMode(
    shadingMode: ShadingMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.SHADING_MODE,
    when (shadingMode) {
        ShadingMode.OFF -> CameraMetadata.SHADING_MODE_OFF
        ShadingMode.FAST -> CameraMetadata.SHADING_MODE_FAST
        ShadingMode.HIGH_QUALITY -> CameraMetadata.SHADING_MODE_HIGH_QUALITY
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setColorCorrectionAberrationMode(
    colorCorrectionAberrationMode: ColorCorrectionAberrationMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
    when (colorCorrectionAberrationMode) {
        ColorCorrectionAberrationMode.OFF -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF
        ColorCorrectionAberrationMode.FAST -> CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_FAST
        ColorCorrectionAberrationMode.HIGH_QUALITY ->
            CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY

        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setDistortionCorrectionMode(
    distortionCorrectionMode: DistortionCorrectionMode?
) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    setOrClearCaptureRequestOption(
        CaptureRequest.DISTORTION_CORRECTION_MODE,
        when (distortionCorrectionMode) {
            DistortionCorrectionMode.OFF -> CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
            DistortionCorrectionMode.FAST -> CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
            DistortionCorrectionMode.HIGH_QUALITY ->
                CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY

            null -> null
        }
    )
} else {
    this
}

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setHotPixelMode(
    hotPixelMode: HotPixelMode?
) = setOrClearCaptureRequestOption(
    CaptureRequest.HOT_PIXEL_MODE,
    when (hotPixelMode) {
        HotPixelMode.OFF -> CameraMetadata.HOT_PIXEL_MODE_OFF
        HotPixelMode.FAST -> CameraMetadata.HOT_PIXEL_MODE_FAST
        HotPixelMode.HIGH_QUALITY -> CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY
        null -> null
    }
)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
fun CaptureRequestOptions.Builder.setManualControls(
    controls: ManualControls?,
) = setManualExposureRequest(ManualExposureRequest.of(controls?.exposure))
    .setOrClearCaptureRequestOption(
        CaptureRequest.CONTROL_AWB_MODE,
        controls?.whiteBalance?.camera2Mode,
    )
    .setOrClearCaptureRequestOption(
        CaptureRequest.CONTROL_AF_MODE,
        controls?.focusDistance?.let {
            CameraMetadata.CONTROL_AF_MODE_OFF
        },
    )
    .setOrClearCaptureRequestOption(
        CaptureRequest.LENS_FOCUS_DISTANCE,
        controls?.focusDistance,
    )

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
internal fun CaptureRequestOptions.Builder.setManualExposureRequest(
    request: ManualExposureRequest,
): CaptureRequestOptions.Builder = when (request) {
    ManualExposureRequest.Auto -> withNoSensorOverrides()

    is ManualExposureRequest.FullManual -> withNoSensorOverrides()
        .setOrClearCaptureRequestOption(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_OFF,
        )
        .setOrClearCaptureRequestOption(
            CaptureRequest.SENSOR_SENSITIVITY,
            request.sensitivity,
        )
        .setOrClearCaptureRequestOption(
            CaptureRequest.SENSOR_EXPOSURE_TIME,
            request.exposureTimeNs,
        )
        .setOrClearCaptureRequestOption(
            CaptureRequest.SENSOR_FRAME_DURATION,
            request.exposureTimeNs,
        )

    is ManualExposureRequest.IsoPriority -> withNoSensorOverrides()
        .setOrClearCaptureRequestOption(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_ON,
        )
        .setOrClearCaptureRequestOption(
            QcCamera3VendorTags.USE_ISO_EXP_PRIORITY,
            request.sensitivity.toLong(),
        )
        .setOrClearCaptureRequestOption(
            QcCamera3VendorTags.SELECT_PRIORITY,
            QcCamera3VendorTags.ISO_PRIORITY,
        )

    is ManualExposureRequest.ExposurePriority -> withNoSensorOverrides()
        .setOrClearCaptureRequestOption(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_ON,
        )
        .setOrClearCaptureRequestOption(
            QcCamera3VendorTags.USE_ISO_EXP_PRIORITY,
            request.exposureTimeNs,
        )
        .setOrClearCaptureRequestOption(
            QcCamera3VendorTags.SELECT_PRIORITY,
            QcCamera3VendorTags.EXPOSURE_PRIORITY,
        )
}

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
private fun CaptureRequestOptions.Builder.withNoSensorOverrides() =
    setOrClearCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, null)
        .setOrClearCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, null)
        .setOrClearCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, null)
        .setOrClearCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, null)
        .setOrClearCaptureRequestOption(QcCamera3VendorTags.USE_ISO_EXP_PRIORITY, null)
        .setOrClearCaptureRequestOption(QcCamera3VendorTags.SELECT_PRIORITY, null)

@androidx.camera.camera2.interop.ExperimentalCamera2Interop
internal fun StillCaptureInterop.setManualExposureRequest(
    request: ManualExposureRequest,
) {
    when (request) {
        ManualExposureRequest.Auto -> Unit

        is ManualExposureRequest.FullManual -> {
            setStillCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_OFF,
            )
            setStillCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                request.sensitivity,
            )
            setStillCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                request.exposureTimeNs,
            )
            setStillCaptureRequestOption(
                CaptureRequest.SENSOR_FRAME_DURATION,
                request.exposureTimeNs,
            )
        }

        is ManualExposureRequest.IsoPriority -> {
            setStillCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_ON,
            )
            setStillCaptureRequestOption(
                QcCamera3VendorTags.USE_ISO_EXP_PRIORITY,
                request.sensitivity.toLong(),
            )
            setStillCaptureRequestOption(
                QcCamera3VendorTags.SELECT_PRIORITY,
                QcCamera3VendorTags.ISO_PRIORITY,
            )
        }

        is ManualExposureRequest.ExposurePriority -> {
            setStillCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_ON,
            )
            setStillCaptureRequestOption(
                QcCamera3VendorTags.USE_ISO_EXP_PRIORITY,
                request.exposureTimeNs,
            )
            setStillCaptureRequestOption(
                QcCamera3VendorTags.SELECT_PRIORITY,
                QcCamera3VendorTags.EXPOSURE_PRIORITY,
            )
        }
    }
}
