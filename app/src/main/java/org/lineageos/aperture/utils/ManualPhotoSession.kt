/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.util.Log
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.camera2.interop.camera2Interop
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
import kotlinx.coroutines.withContext
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.ManualControls
import org.lineageos.aperture.models.Rotation
import java.util.concurrent.Executor

/**
 * A dedicated still-capture session that carries the selected long exposure on
 * its repeating request, so the sensor actually integrates it, while the
 * ordinary preview binding keeps a short projected exposure. Unbinding also
 * clears the session's capture request options, which CameraX shares with the
 * ordinary binding for the same camera.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
internal class ManualPhotoSession private constructor(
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

    suspend fun unbind(provider: ProcessCameraProvider): Boolean =
        withContext(NonCancellable) {
            // The session applied the authoritative exposure to the shared
            // Camera2CameraControl capture request options bundle. CameraX
            // keeps that bundle per camera, across use case graphs, so it
            // would leak into the ordinary rebind and freeze the viewfinder
            // for one full exposure. Drop it before unbinding.
            //
            // Fire and forget: the call is posted to the camera's sequential
            // executor ahead of provider.unbind(), and awaiting it would wait
            // for a frame acknowledgement that is a whole exposure away.
            boundCamera?.let { camera ->
                try {
                    Camera2CameraControl.from(camera.cameraControl)
                        .clearCaptureRequestOptions()
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Unable to clear manual capture request options", e)
                }
            }
            boundCamera = null
            try {
                provider.unbind(preview, imageCapture)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to unbind manual photo session", e)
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
        private const val LOG_TAG = "ManualPhotoSession"

        fun create(
            configuration: CameraConfiguration.Photo,
            exposure: ManualControls.Exposure,
            targetRotation: Int,
        ): ManualPhotoSession {
            val preview = Preview.Builder()
                .setTargetRotation(targetRotation)
                .setResolutionSelector(
                    aspectRatioSelector(configuration).build()
                )
                .build()
            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(configuration.photoCaptureMode)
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
                .apply {
                    camera2Interop {
                        // Still options are merged over the session options for
                        // the still request. They stay in sync with the session
                        // repeating exposure applied by CameraActivity.
                        setStillCaptureRequestOption(
                            CaptureRequest.CONTROL_AE_MODE,
                            CameraMetadata.CONTROL_AE_MODE_OFF,
                        )
                        setStillCaptureRequestOption(
                            CaptureRequest.SENSOR_SENSITIVITY,
                            exposure.sensitivity,
                        )
                        setStillCaptureRequestOption(
                            CaptureRequest.SENSOR_EXPOSURE_TIME,
                            exposure.exposureTimeNs,
                        )
                        setStillCaptureRequestOption(
                            CaptureRequest.SENSOR_FRAME_DURATION,
                            exposure.exposureTimeNs,
                        )
                    }
                }
                .build()

            return ManualPhotoSession(preview, imageCapture)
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

internal data class ManualPhotoRequest(
    val bindingRevision: Long,
    val requestRevision: Long,
    val configuration: CameraConfiguration.Photo,
    val controls: ManualControls,
    val exposure: ManualControls.Exposure,
    val zoomRatio: Float?,
    val rotation: Rotation,
    val outputOptions: ImageCapture.OutputFileOptions,
    val callback: ImageCapture.OnImageSavedCallback,
)

internal fun interface ManualPhotoCaptureHandler {
    fun submit(request: ManualPhotoRequest): Boolean
}
