/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.lineageos.aperture.models.HdrBurstPolicy
import org.lineageos.aperture.models.HdrFusionPolicy
import org.lineageos.aperture.models.HdrProcessingConfig
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal data class HdrBurstTag(
    val requestRevision: Long,
    val frameIndex: Int,
)

internal class HdrCamera2Session(
    private val cameraManager: CameraManager,
    private val cameraId: String,
    private val availableRequestKeys: Set<CaptureRequest.Key<*>>,
    private val previewSurface: Surface,
    private val selection: HdrBurstPolicy.Selection,
    private val request: HdrPhotoRequest,
) {
    private val requestRevision = request.requestRevision
    private val zslDisableKey: CaptureRequest.Key<Boolean>? =
        availableRequestKeys.firstOrNull { it.name == "android.control.enableZsl" }
            ?.let { key ->
                @Suppress("UNCHECKED_CAST")
                key as CaptureRequest.Key<Boolean>
            }
    data class Metering(
        val exposureTimeNs: Long,
        val sensitivity: Int,
        val frameDurationNs: Long?,
        val orientation: Int,
        val jpegOrientation: Int,
    )

    private enum class State {
        CLOSED,
        OPENING,
        METERING,
        READY,
        SUBMITTED,
        DRAINING,
        CLOSING,
    }

    private val cameraThread = HandlerThread("HdrCamera2Session").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val cleanupLock = Any()

    private var state = State.CLOSED
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var jpegReader: ImageReader? = null
    private var characteristics: CameraCharacteristics? = null
    private var activeArray: Rect? = null
    private var maxFrameDurationNs: Long = Long.MAX_VALUE
    private var sensorOrientation = 0
    private var jpegOrientation = 0
    private var outputOrientation = ExifInterface.ORIENTATION_NORMAL
    private var selectedAfMode = CameraMetadata.CONTROL_AF_MODE_AUTO
    private var hasLensFocusDistance = false
    private var meteredFocusDistance: Float? = null
    private var meteringDeferred: CompletableDeferred<Metering>? = null
    private var activeCollector: HdrBurstCollector? = null
    private var currentSequenceId: Int? = null
    private var closedDeferred: CompletableDeferred<Unit>? = null
    private var closeCompleted = false
    private var meteringStartedAtMs: Long = 0L
    private var awbLockRequested = false

    var hasSubmitted: Boolean = false
        private set

    var openedAtMs: Long? = null
        private set

    var meteredAtMs: Long? = null
        private set

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            handlePreviewResult(session, request, result)
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: android.hardware.camera2.CaptureFailure,
        ) {
            Log.w(LOG_TAG, "HDR metering capture failed: ${failure.reason}")
            failMetering(IllegalStateException("HDR metering capture failed: ${failure.reason}"))
        }

        override fun onCaptureSequenceAborted(
            session: CameraCaptureSession,
            sequenceId: Int,
        ) {
            if (state == State.METERING) {
                failMetering(IllegalStateException("HDR metering sequence aborted"))
            }
        }
    }

    private val burstCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val tag = request.tag as? HdrBurstTag ?: return
            if (tag.requestRevision != requestRevision) return
            val collector = activeCollector ?: return
            val timestampNs = result.get(CaptureResult.SENSOR_TIMESTAMP)
            val exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val sensitivity = result.get(CaptureResult.SENSOR_SENSITIVITY)
            if (timestampNs == null || exposureTimeNs == null || sensitivity == null) {
                collector.fail(
                    IllegalStateException("HDR burst result metadata is missing")
                )
                return
            }
            collector.onResult(
                HdrBurstCollector.Result(
                    index = tag.frameIndex,
                    timestampNs = timestampNs,
                    exposureTimeNs = exposureTimeNs,
                    sensitivity = sensitivity,
                )
            )
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: android.hardware.camera2.CaptureFailure,
        ) {
            activeCollector?.fail(
                IllegalStateException("HDR burst capture failed: ${failure.reason}")
            )
        }

        override fun onCaptureSequenceAborted(
            session: CameraCaptureSession,
            sequenceId: Int,
        ) {
            if (currentSequenceId == null || currentSequenceId == sequenceId) {
                activeCollector?.fail(
                    IllegalStateException("HDR burst sequence aborted")
                )
            }
        }

        override fun onCaptureBufferLost(
            session: CameraCaptureSession,
            request: CaptureRequest,
            target: Surface,
            frameNumber: Long,
        ) {
            activeCollector?.fail(
                IllegalStateException("HDR burst JPEG buffer was lost")
            )
        }
    }

    // Device lifecycle is handled by the callback created during open.
    suspend fun openAndMeter(): Metering {
        check(state == State.CLOSED) { "HDR Camera2 session is not closed" }
        state = State.OPENING
        characteristics = cameraManager.getCameraCharacteristics(cameraId)
        val chars = characteristics
            ?: throw IllegalStateException("HDR camera characteristics are unavailable")
        activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        maxFrameDurationNs = chars.get(
            CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION
        ) ?: Long.MAX_VALUE
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        jpegOrientation = computeJpegOrientation(sensorOrientation)
        outputOrientation = exifOrientationForDegrees(jpegOrientation)
        val afModes = chars.get(
            CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES
        )?.toSet().orEmpty()
        selectedAfMode = when {
            CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE in afModes ->
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            CameraMetadata.CONTROL_AF_MODE_AUTO in afModes ->
                CameraMetadata.CONTROL_AF_MODE_AUTO
            else -> afModes.firstOrNull() ?: CameraMetadata.CONTROL_AF_MODE_OFF
        }
        hasLensFocusDistance =
            CaptureRequest.LENS_FOCUS_DISTANCE in availableRequestKeys
        check(hasLensFocusDistance || selectedAfMode != CameraMetadata.CONTROL_AF_MODE_OFF) {
            "HDR camera has no usable focus lock"
        }

        try {
            val device = openCameraWithTimeout()
            openedAtMs = SystemClock.elapsedRealtime()
            cameraDevice = device
            if (closedDeferred == null) closedDeferred = CompletableDeferred()
            val reader = ImageReader.newInstance(
                selection.jpeg.width,
                selection.jpeg.height,
                ImageFormat.JPEG,
                HdrProcessingConfig.HDR_BURST_MAX_FRAMES,
            )
            jpegReader = reader
            reader.setOnImageAvailableListener({ imageReader ->
                drainImages(imageReader)
            }, cameraHandler)
            val session = createCaptureSession(device)
            captureSession = session
            state = State.METERING
            meteringStartedAtMs = SystemClock.elapsedRealtime()
            awbLockRequested = false
            val deferred = CompletableDeferred<Metering>()
            meteringDeferred = deferred
            val previewRequest = buildPreviewRequest(lockAwb = false)
            session.setRepeatingRequest(previewRequest, previewCallback, cameraHandler)
            val metering = withTimeoutOrNull(
                HdrProcessingConfig.HDR_BURST_METERING_TIMEOUT_MS
            ) {
                deferred.await()
            } ?: throw TimeoutException(
                "HDR Camera2 metering timed out"
            )
            meteredAtMs = SystemClock.elapsedRealtime()
            state = State.READY
            return metering
        } catch (e: Exception) {
            failMetering(e)
            throw e
        }
    }

    suspend fun submit(bracket: HdrFusionPolicy.Bracket): HdrBurstCollector {
        check(state == State.READY) { "HDR Camera2 session is not ready" }
        val session = captureSession
            ?: throw IllegalStateException("HDR Camera2 capture session is unavailable")
        val device = cameraDevice
            ?: throw IllegalStateException("HDR Camera2 device is unavailable")
        val reader = jpegReader
            ?: throw IllegalStateException("HDR Camera2 JPEG reader is unavailable")
        if (HdrBurstPolicy.acquisitionTimeoutMs(
                bracket.exposures,
                selection.jpeg,
            ) == null
        ) {
            throw IllegalStateException("HDR burst acquisition budget exceeds cap")
        }
        val collector = HdrBurstCollector(
            bracket.exposures.size,
            selection.maxEncodedBytes,
        )
        activeCollector = collector
        val requests = bracket.exposures.mapIndexed { index, exposure ->
            val builder = device.createCaptureRequest(
                CameraDevice.TEMPLATE_STILL_CAPTURE
            )
            builder.addTarget(reader.surface)
            builder.setTag(HdrBurstTag(requestRevision, index))
            builder.set(
                CaptureRequest.CONTROL_MODE,
                CameraMetadata.CONTROL_MODE_AUTO,
            )
            builder.set(
                CaptureRequest.CONTROL_AE_MODE,
                CameraMetadata.CONTROL_AE_MODE_OFF,
            )
            builder.set(
                CaptureRequest.CONTROL_AWB_MODE,
                CameraMetadata.CONTROL_AWB_MODE_AUTO,
            )
            builder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
            builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
            if (zslDisableKey != null) {
                builder.set(zslDisableKey, false)
            }
            builder.set(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                exposure.exposureTimeNs,
            )
            builder.set(
                CaptureRequest.SENSOR_SENSITIVITY,
                exposure.sensitivity,
            )
            val frameDurationNs = maxOf(
                exposure.exposureTimeNs,
                selection.jpeg.minFrameDurationNs,
            )
            check(frameDurationNs <= maxFrameDurationNs) {
                "HDR burst frame duration exceeds sensor maximum"
            }
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, frameDurationNs)
            builder.set(
                CaptureRequest.JPEG_QUALITY,
                HdrProcessingConfig.JPEG_QUALITY.toByte(),
            )
            builder.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
            applyFocus(builder)
            applyZoom(builder)
            builder.build()
        }
        try {
            session.stopRepeating()
        } catch (_: Exception) {
        }
        try {
            state = State.SUBMITTED
            val sequenceId = try {
                session.captureBurst(requests, burstCallback, cameraHandler)
            } catch (e: Exception) {
                collector.fail(e)
                throw e
            }
            currentSequenceId = sequenceId
            hasSubmitted = true
            state = State.DRAINING
            return collector
        } catch (e: Exception) {
            throw e
        }
    }

    suspend fun closeAndAwait(): Boolean = withContext(NonCancellable) {
        closeAndAwaitInternal()
    }

    private suspend fun closeAndAwaitInternal(): Boolean {
        if (closeCompleted) return true
        synchronized(cleanupLock) {
            if (closeCompleted) return true
            state = State.CLOSING
        }
        meteringDeferred?.let {
            if (!it.isCompleted) {
                it.completeExceptionally(IllegalStateException("HDR session closed"))
            }
        }
        val device = cameraDevice
        val session = captureSession
        val reader = jpegReader
        var clean = true
        var deviceClosed = true
        var resourcesReleased = reader == null
        try {
            session?.let {
                try {
                    it.stopRepeating()
                } catch (_: Exception) {
                }
                try {
                    it.abortCaptures()
                } catch (_: Exception) {
                }
                it.close()
            }
            captureSession = null
            device?.let {
                it.close()
                val deferred = closedDeferred
                val closed = if (deferred != null) {
                    withTimeoutOrNull(
                        HdrProcessingConfig.HDR_BURST_CLOSE_TIMEOUT_MS
                    ) {
                        deferred.await()
                    } != null
                } else {
                    false
                }
                if (!closed) {
                    deviceClosed = false
                    clean = false
                }
            }
            val cleanupDone = CompletableDeferred<Unit>()
            val posted = cameraHandler.post {
                try {
                    reader?.setOnImageAvailableListener(null, null)
                    reader?.close()
                    cleanupDone.complete(Unit)
                } catch (e: Exception) {
                    cleanupDone.completeExceptionally(e)
                }
            }
            if (!posted) {
                resourcesReleased = reader == null
                clean = false
            } else {
                val cleanupResult = try {
                    withTimeoutOrNull(
                        HdrProcessingConfig.HDR_BURST_CLOSE_TIMEOUT_MS
                    ) {
                        cleanupDone.await()
                    }
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Unable to release HDR Camera2 resources", e)
                    null
                }
                if (cleanupResult == null) {
                    resourcesReleased = false
                    clean = false
                } else {
                    resourcesReleased = true
                }
            }
            if (deviceClosed && resourcesReleased) {
                cameraThread.quitSafely()
                cameraThread.join(HdrProcessingConfig.HDR_BURST_CLOSE_TIMEOUT_MS)
                if (cameraThread.isAlive) {
                    cameraThread.quit()
                    clean = false
                }
            } else {
                clean = false
            }
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to close HDR Camera2 session cleanly", e)
            clean = false
        } finally {
            if (deviceClosed) {
                cameraDevice = null
            }
            captureSession = null
            if (resourcesReleased) {
                jpegReader = null
            }
            activeCollector?.close()
            state = if (clean) State.CLOSED else State.CLOSING
            closeCompleted = clean
        }
        return clean
    }

    private fun handlePreviewResult(
        session: CameraCaptureSession,
        request: CaptureRequest,
        result: TotalCaptureResult,
    ) {
        if (state != State.METERING) return
        val deferred = meteringDeferred ?: return
        if (deferred.isCompleted) return
        val exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        val sensitivity = result.get(CaptureResult.SENSOR_SENSITIVITY)
        if (exposureTimeNs == null || sensitivity == null ||
            exposureTimeNs <= 0L || sensitivity <= 0
        ) {
            return
        }
        val locked = request.get(CaptureRequest.CONTROL_AWB_LOCK) == true
        if (result.get(CaptureResult.CONTROL_AE_STATE) ==
            CameraMetadata.CONTROL_AE_STATE_SEARCHING
        ) {
            return
        }
        if (!locked) {
            if (awbLockRequested) return
            if (!isMeteringSettled(result) &&
                SystemClock.elapsedRealtime() - meteringStartedAtMs <
                HdrProcessingConfig.HDR_BURST_METERING_SETTLE_MS
            ) {
                return
            }
            awbLockRequested = true
            try {
                if (Log.isLoggable(LOG_TAG, Log.DEBUG)) {
                    Log.d(LOG_TAG, "metering settled; locking AWB")
                }
                session.setRepeatingRequest(
                    buildPreviewRequest(lockAwb = true),
                    previewCallback,
                    cameraHandler,
                )
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Failed to issue locked AWB preview request", e)
                failMetering(e)
            }
            return
        }
        val focusDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
            ?.takeIf { it.isFinite() && it >= 0f }
        meteredFocusDistance = focusDistance
        val frameDurationNs = result.get(CaptureResult.SENSOR_FRAME_DURATION)
            ?.takeIf { it > 0L }
        deferred.complete(
            Metering(
                exposureTimeNs = exposureTimeNs,
                sensitivity = sensitivity,
                frameDurationNs = frameDurationNs,
                orientation = outputOrientation,
                jpegOrientation = jpegOrientation,
            )
        )
        state = State.READY
    }

    private fun isMeteringSettled(result: TotalCaptureResult): Boolean {
        val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
        if (aeState != null &&
            aeState == CameraMetadata.CONTROL_AE_STATE_SEARCHING
        ) {
            return false
        }
        val awbState = result.get(CaptureResult.CONTROL_AWB_STATE)
        if (awbState != null &&
            awbState == CameraMetadata.CONTROL_AWB_STATE_SEARCHING
        ) {
            return false
        }
        val afState = result.get(CaptureResult.CONTROL_AF_STATE)
        if (afState != null &&
            (afState == CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN ||
                afState == CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN)
        ) {
            return false
        }
        return true
    }

    private fun buildPreviewRequest(lockAwb: Boolean): CaptureRequest {
        val builder = cameraDevice!!.createCaptureRequest(
            CameraDevice.TEMPLATE_PREVIEW
        )
        builder.addTarget(previewSurface)
        builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
        builder.set(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_ON,
        )
        builder.set(
            CaptureRequest.CONTROL_AWB_MODE,
            CameraMetadata.CONTROL_AWB_MODE_AUTO,
        )
        builder.set(CaptureRequest.CONTROL_AWB_LOCK, lockAwb)
        builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
        builder.set(CaptureRequest.CONTROL_AF_MODE, selectedAfMode)
        applyZoom(builder)
        return builder.build()
    }

    private fun applyFocus(builder: CaptureRequest.Builder) {
        val focusDistance = meteredFocusDistance
        if (hasLensFocusDistance && focusDistance != null) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDistance)
        } else {
            builder.set(CaptureRequest.CONTROL_AF_MODE, selectedAfMode)
        }
    }

    private fun applyZoom(builder: CaptureRequest.Builder) {
        val active = activeArray ?: return
        if (CaptureRequest.SCALER_CROP_REGION !in availableRequestKeys) return
        val zoom = request.zoomRatio
            ?.takeIf { it.isFinite() && it > 1.0001f }
            ?: return
        val width = (active.width() / zoom).toInt().coerceAtLeast(1)
        val height = (active.height() / zoom).toInt().coerceAtLeast(1)
        val left = active.left + (active.width() - width) / 2
        val top = active.top + (active.height() - height) / 2
        builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + width, top + height))
    }

    private fun drainImages(reader: ImageReader) {
        while (true) {
            val image: Image = reader.acquireNextImage() ?: break
            try {
                if (state == State.CLOSING || state == State.CLOSED) continue
                val buffer = image.planes[0].buffer
                val remaining = buffer.remaining().toLong()
                if (remaining <= 0L || remaining > selection.maxEncodedBytes) {
                    activeCollector?.fail(
                        IllegalStateException("HDR burst JPEG size is invalid")
                    )
                    continue
                }
                val bytes = ByteArray(remaining.toInt())
                buffer.get(bytes)
                activeCollector?.onImage(image.timestamp, bytes)
            } catch (e: Exception) {
                activeCollector?.fail(e)
            } finally {
                image.close()
            }
        }
    }

    private fun failMetering(cause: Throwable) {
        val deferred = meteringDeferred
        if (deferred != null && !deferred.isCompleted) {
            deferred.completeExceptionally(cause)
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun openCameraWithTimeout(): CameraDevice =
        suspendCancellableCoroutine { continuation ->
            val deadline = SystemClock.elapsedRealtime() +
                HdrProcessingConfig.HDR_BURST_OPEN_TIMEOUT_MS
            var finished = false
            var pendingDevice: CameraDevice? = null

            fun finishFailure(cause: Throwable) {
                if (finished) return
                finished = true
                cameraHandler.removeCallbacksAndMessages(null)
                if (continuation.isActive) continuation.resumeWithException(cause)
            }

            fun finishSuccess(device: CameraDevice) {
                if (finished) {
                    device.close()
                    return
                }
                finished = true
                cameraHandler.removeCallbacksAndMessages(null)
                if (continuation.isActive) continuation.resume(device)
            }

            val timeout = Runnable {
                pendingDevice?.close()
                finishFailure(TimeoutException("HDR camera open timed out"))
            }
            lateinit var attempt: Runnable
            attempt = Runnable {
                if (finished) return@Runnable
                if (SystemClock.elapsedRealtime() >= deadline) {
                    finishFailure(TimeoutException("HDR camera open timed out"))
                    return@Runnable
                }
                try {
                    cameraManager.openCamera(
                        cameraId,
                        object : CameraDevice.StateCallback() {
                            override fun onOpened(camera: CameraDevice) {
                                pendingDevice = camera
                                if (closedDeferred == null) {
                                    closedDeferred = CompletableDeferred()
                                }
                                finishSuccess(camera)
                            }

                            override fun onDisconnected(camera: CameraDevice) {
                                if (finished) {
                                    activeCollector?.fail(
                                        IllegalStateException("HDR camera was disconnected")
                                    )
                                    failMetering(
                                        IllegalStateException("HDR camera was disconnected")
                                    )
                                    camera.close()
                                    closedDeferred?.let {
                                        if (!it.isCompleted) it.complete(Unit)
                                    }
                                    return
                                }
                                camera.close()
                                finishFailure(
                                    IllegalStateException(
                                        "HDR camera disconnected while opening"
                                    )
                                )
                            }

                            override fun onError(camera: CameraDevice, error: Int) {
                                if (finished) {
                                    activeCollector?.fail(
                                        IllegalStateException("HDR camera error $error")
                                    )
                                    failMetering(
                                        IllegalStateException("HDR camera error $error")
                                    )
                                    camera.close()
                                    closedDeferred?.let {
                                        if (!it.isCompleted) it.complete(Unit)
                                    }
                                    return
                                }
                                camera.close()
                                if ((error == ERROR_CAMERA_IN_USE ||
                                        error == ERROR_MAX_CAMERAS_IN_USE) &&
                                    SystemClock.elapsedRealtime() < deadline &&
                                    !finished
                                ) {
                                    cameraHandler.postDelayed(attempt, 100L)
                                } else {
                                    finishFailure(
                                        IllegalStateException(
                                            "Unable to open HDR camera: $error"
                                        )
                                    )
                                }
                            }

                            override fun onClosed(camera: CameraDevice) {
                                closedDeferred?.let {
                                    if (!it.isCompleted) it.complete(Unit)
                                }
                            }
                        },
                        cameraHandler,
                    )
                } catch (e: Exception) {
                    finishFailure(e)
                }
            }
            continuation.invokeOnCancellation {
                finished = true
                cameraHandler.removeCallbacksAndMessages(null)
                pendingDevice?.close()
            }
            cameraHandler.postDelayed(
                timeout,
                HdrProcessingConfig.HDR_BURST_OPEN_TIMEOUT_MS,
            )
            cameraHandler.post(attempt)
        }

    @Suppress("DEPRECATION")
    private suspend fun createCaptureSession(device: CameraDevice): CameraCaptureSession =
        suspendCancellableCoroutine { continuation ->
            val reader = jpegReader
                ?: throw IllegalStateException("HDR JPEG reader is unavailable")
            validateSessionConfiguration(device, previewSurface, reader.surface)
            device.createCaptureSession(
                listOf(previewSurface, reader.surface),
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
                                IllegalStateException("HDR capture session configuration failed")
                            )
                        }
                    }
                },
                cameraHandler,
            )
        }

    private fun validateSessionConfiguration(
        device: CameraDevice,
        preview: Surface,
        jpeg: Surface,
    ) {
        val configuration = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            listOf(
                OutputConfiguration(preview),
                OutputConfiguration(jpeg),
            ),
            java.util.concurrent.Executor { command -> command.run() },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    session.close()
                }

                override fun onConfigureFailed(session: CameraCaptureSession) = Unit
            },
        )
        try {
            if (!device.isSessionConfigurationSupported(configuration)) {
                throw IllegalStateException(
                    "HDR capture session configuration is unsupported"
                )
            }
        } catch (_: UnsupportedOperationException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: android.hardware.camera2.CameraAccessException) {
        }
    }

    private fun computeJpegOrientation(sensorOrientation: Int): Int {
        val targetRotation = when (request.rotation) {
            org.lineageos.aperture.models.Rotation.ROTATION_0 -> Surface.ROTATION_0
            org.lineageos.aperture.models.Rotation.ROTATION_90 -> Surface.ROTATION_270
            org.lineageos.aperture.models.Rotation.ROTATION_180 -> Surface.ROTATION_180
            org.lineageos.aperture.models.Rotation.ROTATION_270 -> Surface.ROTATION_90
        }
        val deviceRotation = when (targetRotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return (sensorOrientation - deviceRotation + 360) % 360
    }

    private fun exifOrientationForDegrees(degrees: Int): Int = when (degrees) {
        90 -> ExifInterface.ORIENTATION_ROTATE_90
        180 -> ExifInterface.ORIENTATION_ROTATE_180
        270 -> ExifInterface.ORIENTATION_ROTATE_270
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    companion object {
        private const val LOG_TAG = "HdrCamera2Session"
        private const val ERROR_CAMERA_IN_USE = 1
        private const val ERROR_MAX_CAMERAS_IN_USE = 2
    }
}
