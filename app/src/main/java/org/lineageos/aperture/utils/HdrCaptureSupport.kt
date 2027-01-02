/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.lineageos.aperture.models.Camera
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.CameraFacing
import org.lineageos.aperture.models.HdrCapturePolicy
import org.lineageos.aperture.models.VendorHdrCapability
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class HdrCaptureRequest(
    val requestId: Long,
    val configuration: CameraConfiguration.Photo,
    val capability: VendorHdrCapability,
    val screenRotation: org.lineageos.aperture.models.Rotation,
    val timestamp: Long,
    val location: android.location.Location?,
    val jpegQuality: Int,
)

internal data class MeteredExposure(
    val exposureTimeNs: Long,
    val sensitivity: Int,
)

internal object HdrCaptureSupport {
    private const val TAG = "HdrBracketCapture"
    const val METERING_TIMEOUT_MS = 3_000L
    const val METERING_RELEASE_TIMEOUT_MS = 2_000L

    suspend fun meter(cameraManager: CameraManager, cameraId: String): MeteredExposure {
        val thread = HandlerThread("HdrMetering").apply { start() }
        val handler = Handler(thread.looper)
        val cameraHandler = Handler(Looper.getMainLooper())
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var opening = false
        val released = CompletableDeferred<Unit>()
        val reader = ImageReader.newInstance(64, 64, ImageFormat.YUV_420_888, 1)
        reader.setOnImageAvailableListener({ source ->
            runCatching { source.acquireLatestImage()?.close() }
        }, handler)
        try {
            opening = true
            val opened = openDevice(cameraManager, cameraId, cameraHandler, released)
            device = opened
            opening = false
            session = createSession(opened, reader, handler)
            val request = opened.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
                set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
            }.build()
            val result = CompletableDeferred<TotalCaptureResult>()
            Log.i(
                TAG,
                "meter request camera=$cameraId " +
                    "boost=${request.get(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST)}",
            )
            session.setRepeatingRequest(
                request,
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        captureSession: CameraCaptureSession,
                        request: CaptureRequest,
                        total: TotalCaptureResult,
                    ) {
                        val aeState = total.get(CaptureResult.CONTROL_AE_STATE)
                        val exposure = total.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                        val sensitivity = total.get(CaptureResult.SENSOR_SENSITIVITY)
                        if (HdrCapturePolicy.acceptsMetering(
                                aeState,
                                exposure,
                                sensitivity,
                            )
                        ) {
                            if (!result.isCompleted) result.complete(total)
                        }
                    }

                    override fun onCaptureFailed(
                        captureSession: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: android.hardware.camera2.CaptureFailure,
                    ) {
                        if (!result.isCompleted) {
                            result.completeExceptionally(
                                IllegalStateException(
                                    "HDR metering failed: ${failure.reason}",
                                ),
                            )
                        }
                    }
                },
                handler,
            )
            val total = result.await()
            val exposure = total.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                ?: error("HDR metering missing exposure")
            val sensitivity = total.get(CaptureResult.SENSOR_SENSITIVITY)
                ?: error("HDR metering missing sensitivity")
            val aeState = total.get(CaptureResult.CONTROL_AE_STATE)
            if (!HdrCapturePolicy.acceptsMetering(aeState, exposure, sensitivity)) {
                error("HDR metering AE did not converge")
            }
            Log.i(
                TAG,
                "meter result camera=$cameraId " +
                    "frame=${total.frameNumber} " +
                    "ts=${total.get(CaptureResult.SENSOR_TIMESTAMP)} " +
                    "exp=$exposure iso=$sensitivity " +
                    "duration=${total.get(CaptureResult.SENSOR_FRAME_DURATION)} " +
                    "aeMode=${total.get(CaptureResult.CONTROL_AE_MODE)} " +
                    "aeState=$aeState " +
                    "aeLock=${total.get(CaptureResult.CONTROL_AE_LOCK)} " +
                    "awbState=${total.get(CaptureResult.CONTROL_AWB_STATE)} " +
                    "boost=${total.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)}",
            )
            return MeteredExposure(exposure, sensitivity)
        } finally {
            withContext(NonCancellable) {
                try {
                    runCatching { session?.stopRepeating() }
                    runCatching { session?.close() }
                    val current = device
                    if (current != null) {
                        runCatching { current.close() }
                    }
                    val closed = if (!opening && current == null) {
                        released.complete(Unit)
                        true
                    } else {
                        withTimeoutOrNull(METERING_RELEASE_TIMEOUT_MS) {
                            released.await()
                            true
                        } ?: false
                    }
                    if (!closed) {
                        error("HDR_CAMERA_RELEASE_UNCONFIRMED")
                    }
                } finally {
                    runCatching { reader.close() }
                    handler.removeCallbacksAndMessages(null)
                    thread.quitSafely()
                }
            }
        }
    }

    fun buildPlan(
        camera: Camera,
        characteristics: CameraCharacteristics,
        metered: MeteredExposure,
    ): HdrCapturePolicy.Plan? {
        val cameraId = camera.cameraId.toIntOrNull() ?: return null
        val capabilities = characteristics.get(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
        )?.toSet() ?: emptySet()
        val keys = camera.availableCaptureRequestKeys
        val streamMap = characteristics.get(
            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
        ) ?: return null
        val minFrameDuration = streamMap.getOutputMinFrameDuration(
            ImageFormat.YUV_420_888,
            Size(HdrCapturePolicy.QUALIFIED_WIDTH, HdrCapturePolicy.QUALIFIED_HEIGHT),
        ) ?: return null
        val maxFrameDuration = characteristics.get(
            CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION
        ) ?: return null
        val exposureRange = characteristics.get(
            CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE
        ) ?: return null
        val sensitivityRange = characteristics.get(
            CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE
        ) ?: return null
        val sensorOrientation = characteristics.get(
            CameraCharacteristics.SENSOR_ORIENTATION
        ) ?: 0
        val inputs = HdrCapturePolicy.Inputs(
            cameraId = cameraId,
            facingBack = camera.cameraFacing == CameraFacing.BACK,
            width = HdrCapturePolicy.QUALIFIED_WIDTH,
            height = HdrCapturePolicy.QUALIFIED_HEIGHT,
            outputFormat = HdrCapturePolicy.OUTPUT_FORMAT,
            supportsManualSensor = capabilities.contains(
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
            ),
            supportsPerFrameControl =
                CaptureRequest.SENSOR_EXPOSURE_TIME in keys &&
                    CaptureRequest.SENSOR_SENSITIVITY in keys &&
                    CaptureRequest.SENSOR_FRAME_DURATION in keys &&
                    CaptureRequest.CONTROL_AE_MODE in keys,
            supportsAeLock = CaptureRequest.CONTROL_AE_LOCK in keys,
            supportsAwbLock = CaptureRequest.CONTROL_AWB_LOCK in keys,
            supportsSensorTimestamp = characteristics.get(
                CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE
            ) != null,
            flashDisabled = true,
            orientationDegrees = sensorOrientation,
            baseExposureTimeNs = metered.exposureTimeNs,
            baseSensitivity = metered.sensitivity,
            limits = HdrCapturePolicy.Limits(
                exposureTimeNs = exposureRange.lower..exposureRange.upper,
                sensitivity = sensitivityRange.lower..sensitivityRange.upper,
                minFrameDurationNs = minFrameDuration,
                maxFrameDurationNs = maxFrameDuration,
            ),
        )
        val plan = HdrCapturePolicy.plan(inputs)
        val analogMax = characteristics.get(
            CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY,
        )
        val boostRange = characteristics.get(
            CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE,
        )
        Log.i(
            TAG,
            "plan limits camera=$cameraId " +
                "isoRange=$sensitivityRange analogMax=$analogMax " +
                "boostRange=$boostRange " +
                "expRange=$exposureRange " +
                "minDuration=$minFrameDuration " +
                "maxDuration=$maxFrameDuration " +
                "meterExp=${metered.exposureTimeNs} " +
                "meterIso=${metered.sensitivity}",
        )
        if (plan == null) {
            Log.w(TAG, "plan rejected camera=$cameraId")
            return null
        }
        val reference = plan.exposures[plan.referenceIndex]
        Log.i(
            TAG,
            "plan accepted camera=$cameraId " +
                "reference=${plan.referenceIndex} " +
                "plannedIso=${reference.sensitivity} " +
                "isoClamped=${reference.sensitivity != metered.sensitivity} " +
                "timeoutMs=${plan.timeoutMs}",
        )
        plan.exposures.forEach { exposure ->
            Log.i(
                TAG,
                "plan frame=${exposure.index} role=${exposure.role} " +
                    "exp=${exposure.exposureTimeNs} " +
                    "iso=${exposure.sensitivity} " +
                    "duration=${exposure.frameDurationNs} " +
                    "ev=${exposure.evOffset}",
            )
        }
        return plan
    }

    private suspend fun openDevice(
        cameraManager: CameraManager,
        cameraId: String,
        handler: Handler,
        released: CompletableDeferred<Unit>,
    ): CameraDevice = suspendCancellableCoroutine { continuation ->
        val callback = object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (!continuation.isActive) {
                    camera.close()
                    return
                }
                continuation.resume(camera) { _, undelivered, _ ->
                    undelivered.close()
                }
            }

            override fun onDisconnected(camera: CameraDevice) {
                camera.close()
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        IllegalStateException("HDR metering camera disconnected"),
                    )
                }
            }

            override fun onError(camera: CameraDevice, error: Int) {
                camera.close()
                if (continuation.isActive) {
                    continuation.resumeWithException(
                        IllegalStateException("HDR metering camera error $error"),
                    )
                }
            }

            override fun onClosed(camera: CameraDevice) {
                released.complete(Unit)
            }
        }
        try {
            cameraManager.openCamera(cameraId, callback, handler)
        } catch (error: Exception) {
            released.complete(Unit)
            if (continuation.isActive) {
                continuation.resumeWithException(error)
            }
        }
    }

    private suspend fun createSession(
        device: CameraDevice,
        reader: ImageReader,
        handler: Handler,
    ): CameraCaptureSession = suspendCancellableCoroutine { continuation ->
        @Suppress("DEPRECATION")
        device.createCaptureSession(
            listOf(reader.surface),
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (!continuation.isActive) {
                        session.close()
                        return
                    }
                    continuation.resume(session)
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            IllegalStateException("HDR metering session failed"),
                        )
                    }
                }
            },
            handler,
        )
    }

    fun jpegOrientation(
        sensorOrientation: Int,
        displayRotation: Int,
        front: Boolean,
    ): Int {
        val deviceDegrees = when (displayRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val result = if (front) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
        return result
    }
}
