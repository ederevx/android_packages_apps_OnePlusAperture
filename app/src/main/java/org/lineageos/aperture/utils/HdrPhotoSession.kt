/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.location.Location
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.HdrFusionPolicy
import org.lineageos.aperture.models.Rotation
import java.util.concurrent.Executor

/**
 * Dedicated still-capture session for the application-owned HDR exposure
 * bracket. The ordinary preview is detached while the bracket is captured.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
internal class HdrPhotoSession private constructor(
    private val preview: Preview,
    private val imageCapture: ImageCapture,
) {
    private var boundCamera: Camera? = null

    fun attachPreview(surfaceProvider: Preview.SurfaceProvider) {
        preview.setSurfaceProvider(surfaceProvider)
    }

    fun clearPreviewSurfaceProvider() {
        preview.setSurfaceProvider(null)
    }

    fun bind(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        viewPort: ViewPort,
    ): Camera {
        val group = UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(imageCapture)
            .setViewPort(viewPort)
            .build()
        val camera = provider.bindToLifecycle(lifecycleOwner, cameraSelector, group)
        boundCamera = camera
        return camera
    }

    suspend fun applyOptions(options: CaptureRequestOptions) {
        val camera = boundCamera ?: error("HDR photo session is not bound")
        Camera2CameraControl.from(camera.cameraControl)
            .setCaptureRequestOptions(options)
            .await()
    }

    suspend fun clearOptions() {
        val camera = boundCamera ?: return
        try {
            Camera2CameraControl.from(camera.cameraControl)
                .clearCaptureRequestOptions()
                .await()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to clear HDR capture request options", e)
        }
    }

    suspend fun unbind(provider: ProcessCameraProvider): Boolean =
        withContext(NonCancellable) {
            boundCamera?.let { camera ->
                try {
                    Camera2CameraControl.from(camera.cameraControl)
                        .clearCaptureRequestOptions()
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Unable to clear HDR capture request options", e)
                }
            }
            boundCamera = null
            try {
                provider.unbind(preview, imageCapture)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to unbind HDR photo session", e)
            }
            !provider.isBound(preview) && !provider.isBound(imageCapture)
        }

    fun takePicture(
        outputOptions: ImageCapture.OutputFileOptions,
        executor: Executor,
        callback: ImageCapture.OnImageSavedCallback,
    ) {
        imageCapture.takePicture(outputOptions, executor, callback)
    }

    companion object {
        private const val LOG_TAG = "HdrPhotoSession"

        fun create(
            configuration: CameraConfiguration.Photo,
            targetRotation: Int,
        ): HdrPhotoSession {
            val preview = Preview.Builder()
                .setTargetRotation(targetRotation)
                .setResolutionSelector(aspectRatioSelector(configuration).build())
                .build()
            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG)
                .setResolutionSelector(
                    aspectRatioSelector(configuration)
                        .setAllowedResolutionMode(
                            if (configuration.enableHighResolution) {
                                ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                            } else {
                                ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION
                            }
                        )
                        .build()
                )
                .setTargetRotation(targetRotation)
                .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                .build()
            return HdrPhotoSession(preview, imageCapture)
        }

        private fun aspectRatioSelector(
            configuration: CameraConfiguration.Photo,
        ) = ResolutionSelector.Builder()
            .setAspectRatioStrategy(
                AspectRatioStrategy(
                    configuration.photoAspectRatio,
                    AspectRatioStrategy.FALLBACK_RULE_AUTO,
                )
            )
    }
}

internal data class HdrPhotoRequest(
    val bindingRevision: Long,
    val requestRevision: Long,
    val configuration: CameraConfiguration.Photo,
    val zoomRatio: Float?,
    val rotation: Rotation,
    val timestamp: Long,
    val location: Location?,
    val callback: ImageCapture.OnImageSavedCallback,
)

internal fun interface HdrPhotoCaptureHandler {
    fun submit(request: HdrPhotoRequest): Boolean
}

internal fun HdrPhotoSession.whiteBalanceLockOptions(): CaptureRequestOptions =
    CaptureRequestOptions.Builder()
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_ON,
        )
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_MODE,
            CameraMetadata.CONTROL_AWB_MODE_AUTO,
        )
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_LOCK,
            true,
        )
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AF_MODE,
            CameraMetadata.CONTROL_AF_MODE_AUTO,
        )
        .build()

internal fun HdrPhotoSession.exposureOptions(
    exposure: HdrFusionPolicy.Exposure,
): CaptureRequestOptions {
    return CaptureRequestOptions.Builder()
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_OFF,
        )
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_MODE,
            CameraMetadata.CONTROL_AWB_MODE_AUTO,
        )
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_LOCK,
            true,
        )
        .setCaptureRequestOption(
            CaptureRequest.SENSOR_SENSITIVITY,
            exposure.sensitivity,
        )
        .setCaptureRequestOption(
            CaptureRequest.SENSOR_EXPOSURE_TIME,
            exposure.exposureTimeNs,
        )
        .setCaptureRequestOption(
            CaptureRequest.SENSOR_FRAME_DURATION,
            exposure.exposureTimeNs,
        )
        .setCaptureRequestOption(
            CaptureRequest.CONTROL_AF_MODE,
            CameraMetadata.CONTROL_AF_MODE_AUTO,
        )
        .build()
}
