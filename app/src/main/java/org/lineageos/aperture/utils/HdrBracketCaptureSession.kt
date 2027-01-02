/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.utils

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.lineageos.aperture.models.HdrCapturePolicy
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Minimal capture-only Camera2 session for the qualified three-exposure HDR
 * bracket. All burst requests target one offscreen YUV_420_888 surface so the
 * HAL never has to configure multiple simultaneous full-resolution outputs;
 * the optional preview surface is not part of the bracket session. No JPEG
 * output, alignment, fusion, gamma or tone-mapping happens here.
 */
internal class HdrBracketCaptureSession(
    private val cameraManager: CameraManager,
    private val cameraId: String,
    private val previewSurface: Surface?,
    private val plan: HdrCapturePolicy.Plan,
) : HdrBracketCaptureBackend {
    companion object {
        const val RELEASE_TIMEOUT_MS = 2_000L
    }

    private data class CaptureTag(val index: Int)

    private data class ResultMetadata(
        val timestampNs: Long,
        val exposureTimeNs: Long,
        val sensitivity: Int,
    )

    private val thread = HandlerThread("HdrBracketCapture").apply { start() }
    private val handler = Handler(thread.looper)
    private val cameraHandler = Handler(Looper.getMainLooper())
    private val imageLock = Any()
    private val closed = AtomicBoolean(false)
    private val deviceReleased = CompletableDeferred<Unit>()
    private var opening = false
    private var deviceOpened = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private val pendingImages = mutableListOf<Image>()
    private val imageFrames = arrayOfNulls<HdrCapturePolicy.CapturedFrame>(
        plan.frameCount,
    )
    private val resultMetadata = arrayOfNulls<ResultMetadata>(plan.frameCount)
    private var deferred: CompletableDeferred<HdrCapturePolicy.CapturedBracket>? = null
    private var onProgress: ((Int) -> Unit)? = null
    private val completed = BooleanArray(plan.frameCount)
    private var completedFrames = 0
    private var failure: Throwable? = null

    override suspend fun capture(
        plan: HdrCapturePolicy.Plan,
        onProgress: (Int) -> Unit,
    ): HdrCapturePolicy.CapturedBracket {
        check(!closed.get()) { "HDR capture session is closed" }
        check(plan == this.plan) { "HDR capture plan mismatch" }
        this.onProgress = onProgress
        val completion = CompletableDeferred<HdrCapturePolicy.CapturedBracket>()
        deferred = completion
        try {
            opening = true
            val camera = openCamera()
            createReader()
            val captureSession = createSession(camera)
            session = captureSession
            val yuvSurface = reader?.surface
                ?: error("HDR YUV reader is unavailable")
            val requests = plan.exposures.map { exposure ->
                val builder = camera.createCaptureRequest(
                    CameraDevice.TEMPLATE_STILL_CAPTURE,
                )
                builder.addTarget(yuvSurface)
                builder.setTag(CaptureTag(exposure.index))
                builder.set(
                    CaptureRequest.CONTROL_MODE,
                    CameraMetadata.CONTROL_MODE_AUTO,
                )
                builder.set(
                    CaptureRequest.CONTROL_AE_MODE,
                    CameraMetadata.CONTROL_AE_MODE_OFF,
                )
                builder.set(
                    CaptureRequest.CONTROL_AE_LOCK,
                    true,
                )
                builder.set(
                    CaptureRequest.CONTROL_AWB_MODE,
                    CameraMetadata.CONTROL_AWB_MODE_AUTO,
                )
                builder.set(CaptureRequest.CONTROL_AWB_LOCK, true)
                builder.set(
                    CaptureRequest.FLASH_MODE,
                    CameraMetadata.FLASH_MODE_OFF,
                )
                builder.set(
                    CaptureRequest.SENSOR_EXPOSURE_TIME,
                    exposure.exposureTimeNs,
                )
                builder.set(
                    CaptureRequest.SENSOR_SENSITIVITY,
                    exposure.sensitivity,
                )
                builder.set(
                    CaptureRequest.SENSOR_FRAME_DURATION,
                    exposure.frameDurationNs,
                )
                builder.build()
            }
            try {
                captureSession.stopRepeating()
            } catch (_: Exception) {
            }
            captureSession.captureBurst(requests, captureCallback, handler)
            return completion.await()
        } catch (e: Throwable) {
            failure = e
            throw e
        }
    }

    private suspend fun openCamera(): CameraDevice =
        suspendCancellableCoroutine { continuation ->
            val callback = object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opening = false
                    deviceOpened = true
                    if (!continuation.isActive) {
                        camera.close()
                        return
                    }
                    device = camera
                    continuation.resume(camera) { _, undelivered, _ ->
                        undelivered.close()
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    opening = false
                    deviceOpened = true
                    camera.close()
                    val exception = IllegalStateException(
                        "HDR camera disconnected",
                    )
                    if (continuation.isActive) {
                        continuation.resumeWithException(exception)
                    }
                    fail(exception)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    opening = false
                    deviceOpened = true
                    camera.close()
                    val exception = IllegalStateException(
                        "Unable to open HDR camera: $error",
                    )
                    if (continuation.isActive) {
                        continuation.resumeWithException(exception)
                    }
                    fail(exception)
                }

                override fun onClosed(camera: CameraDevice) {
                    deviceReleased.complete(Unit)
                }
            }
            try {
                cameraManager.openCamera(cameraId, callback, cameraHandler)
            } catch (e: Exception) {
                opening = false
                deviceReleased.complete(Unit)
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }
        }

    private fun createReader() {
        val yuvReader = ImageReader.newInstance(
            plan.width,
            plan.height,
            ImageFormat.YUV_420_888,
            plan.frameCount,
        )
        reader = yuvReader
        yuvReader.setOnImageAvailableListener({ imageReader ->
            try {
                while (failure == null) {
                    val image = try {
                        imageReader.acquireNextImage()
                    } catch (_: IllegalStateException) {
                        null
                    } ?: break
                    var keepOpen = false
                    try {
                        keepOpen = handleImage(image)
                    } finally {
                        if (!keepOpen) {
                            runCatching { image.close() }
                        }
                    }
                }
            } catch (e: Throwable) {
                fail(e)
            }
        }, handler)
    }

    private fun handleImage(image: Image): Boolean {
        if (failure != null || closed.get()) return false
        val timestampNs = image.timestamp
        val index = resultMetadata.indexOfFirst { it?.timestampNs == timestampNs }
        if (index >= 0) {
            val exposure = plan.exposures.getOrNull(index) ?: return false
            if (imageFrames[index] != null) {
                fail(IllegalStateException("Duplicate HDR image"))
                return false
            }
            imageFrames[index] = copyFrame(exposure, image)
            tryComplete(index)
            return false
        }
        synchronized(imageLock) {
            if (pendingImages.any { it.timestamp == timestampNs }) {
                fail(IllegalStateException("Duplicate HDR image"))
                return false
            }
            if (pendingImages.size >= plan.frameCount) {
                fail(IllegalStateException("Unexpected HDR image"))
                return false
            }
            pendingImages.add(image)
        }
        return true
    }

    private suspend fun createSession(camera: CameraDevice): CameraCaptureSession =
        suspendCancellableCoroutine { continuation ->
            val outputs = listOf(
                reader?.surface ?: error("HDR YUV reader missing"),
            )
            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                outputs,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(captureSession: CameraCaptureSession) {
                        if (!continuation.isActive) {
                            captureSession.close()
                            return
                        }
                        continuation.resume(captureSession)
                    }

                    override fun onConfigureFailed(
                        captureSession: CameraCaptureSession,
                    ) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                IllegalStateException(
                                    "HDR capture session configuration failed",
                                ),
                            )
                        }
                    }
                },
                handler,
            )
        }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            captureSession: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val tag = request.tag as? CaptureTag ?: return
            val exposure = plan.exposures.getOrNull(tag.index) ?: return
            if (resultMetadata[tag.index] != null) {
                fail(IllegalStateException("Duplicate HDR capture result"))
                return
            }
            val timestampNs = result.get(CaptureResult.SENSOR_TIMESTAMP)
            val exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val sensitivity = result.get(CaptureResult.SENSOR_SENSITIVITY)
            if (timestampNs == null ||
                exposureTimeNs == null ||
                sensitivity == null
            ) {
                fail(IllegalStateException("HDR capture result metadata missing"))
                return
            }
            for (index in resultMetadata.indices) {
                val existing = resultMetadata[index] ?: continue
                if (index != tag.index && existing.timestampNs == timestampNs) {
                    fail(
                        IllegalStateException(
                            "Duplicate HDR capture result timestamp",
                        ),
                    )
                    return
                }
            }
            resultMetadata[tag.index] = ResultMetadata(
                timestampNs = timestampNs,
                exposureTimeNs = exposureTimeNs,
                sensitivity = sensitivity,
            )
            val pending = synchronized(imageLock) {
                val pendingIndex = pendingImages.indexOfFirst {
                    it.timestamp == timestampNs
                }
                if (pendingIndex >= 0) {
                    pendingImages.removeAt(pendingIndex)
                } else {
                    null
                }
            }
            if (pending != null) {
                try {
                    if (imageFrames[tag.index] != null) {
                        fail(IllegalStateException("Duplicate HDR image"))
                        return
                    }
                    imageFrames[tag.index] = copyFrame(exposure, pending)
                } catch (e: Exception) {
                    fail(e)
                    return
                } finally {
                    pending.close()
                }
            } else if (imageFrames[tag.index] != null) {
                fail(IllegalStateException("Duplicate HDR image"))
                return
            }
            tryComplete(tag.index)
        }

        override fun onCaptureFailed(
            captureSession: CameraCaptureSession,
            request: CaptureRequest,
            failure: android.hardware.camera2.CaptureFailure,
        ) {
            fail(IllegalStateException("HDR capture failed: ${failure.reason}"))
        }

        override fun onCaptureSequenceAborted(
            captureSession: CameraCaptureSession,
            sequenceId: Int,
        ) {
            fail(IllegalStateException("HDR capture sequence aborted"))
        }

        override fun onCaptureBufferLost(
            captureSession: CameraCaptureSession,
            request: CaptureRequest,
            target: Surface,
            frameNumber: Long,
        ) {
            fail(IllegalStateException("HDR capture buffer lost"))
        }
    }

    private fun tryComplete(index: Int) {
        if (failure != null || closed.get()) return
        if (index !in completed.indices || completed[index]) return
        val frame = imageFrames[index] ?: return
        val metadata = resultMetadata[index] ?: return
        val exposure = plan.exposures.getOrNull(index) ?: return
        if (metadata.exposureTimeNs <= 0L || metadata.sensitivity <= 0 ||
            !HdrCapturePolicy.matchesCaptureResult(
                exposure = exposure,
                imageTimestampNs = frame.timestampNs,
                resultTimestampNs = metadata.timestampNs,
                resultExposureTimeNs = metadata.exposureTimeNs,
                resultSensitivity = metadata.sensitivity,
            )
        ) {
            fail(IllegalStateException("HDR frame does not match request"))
            return
        }
        completed[index] = true
        completedFrames += 1
        onProgress?.invoke(completedFrames)
        if (completedFrames == plan.frameCount) {
            val frames = plan.exposures.map { item ->
                val resultFrame = imageFrames[item.index]
                    ?: error("HDR frame metadata missing")
                val result = resultMetadata[item.index]
                    ?: error("HDR capture result metadata missing")
                resultFrame.copy(
                    resultExposureTimeNs = result.exposureTimeNs,
                    resultSensitivity = result.sensitivity,
                )
            }
            deferred?.let { completion ->
                if (!completion.isCompleted) {
                    completion.complete(
                        HdrCapturePolicy.CapturedBracket(plan, frames),
                    )
                }
            }
        }
    }

    private fun fail(throwable: Throwable) {
        if (failure != null) return
        failure = throwable
        deferred?.completeExceptionally(throwable)
    }

    private fun copyFrame(
        exposure: HdrCapturePolicy.Exposure,
        image: Image,
    ): HdrCapturePolicy.CapturedFrame {
        val width = image.width
        val height = image.height
        if (width != plan.width || height != plan.height) {
            error("HDR frame size mismatch")
        }
        val planes = image.planes
        if (planes.size < 3) error("HDR frame is not YUV")
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixelStride = uPlane.pixelStride
        val y = ByteArray(width * height)
        val uvWidth = width / 2
        val uvHeight = height / 2
        val u = ByteArray(uvWidth * uvHeight)
        val v = ByteArray(uvWidth * uvHeight)
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yBase = requirePlane(
            "Y", yBuffer, height, width, yRowStride, yPixelStride,
        )
        val uBase = requirePlane(
            "U", uBuffer, uvHeight, uvWidth, uvRowStride, uvPixelStride,
        )
        val vBase = requirePlane(
            "V", vBuffer, uvHeight, uvWidth,
            vPlane.rowStride, vPlane.pixelStride,
        )
        for (row in 0 until height) {
            for (col in 0 until width) {
                val source = yBase + row * yRowStride + col * yPixelStride
                y[row * width + col] = yBuffer.get(source)
            }
        }
        for (row in 0 until uvHeight) {
            for (col in 0 until uvWidth) {
                val uSource = uBase + row * uvRowStride + col * uvPixelStride
                val vSource = vBase +
                    row * vPlane.rowStride + col * vPlane.pixelStride
                val target = row * uvWidth + col
                u[target] = uBuffer.get(uSource)
                v[target] = vBuffer.get(vSource)
            }
        }
        return HdrCapturePolicy.CapturedFrame(
            index = exposure.index,
            exposure = exposure,
            timestampNs = image.timestamp,
            width = width,
            height = height,
            y = y,
            u = u,
            v = v,
            yRowStride = width,
            uvRowStride = uvWidth,
            uvPixelStride = 1,
        )
    }

    private fun requirePlane(
        name: String,
        buffer: ByteBuffer,
        rows: Int,
        columns: Int,
        rowStride: Int,
        pixelStride: Int,
    ): Int {
        require(rowStride > 0 && pixelStride > 0) {
            "HDR $name plane stride is invalid"
        }
        require(rows > 0 && columns > 0) {
            "HDR $name plane dimensions are invalid"
        }
        val base = buffer.position().toLong()
        val last = base +
            (rows - 1L) * rowStride +
            (columns - 1L) * pixelStride
        require(last < buffer.limit().toLong()) {
            "HDR plane buffer is truncated"
        }
        return base.toInt()
    }

    override suspend fun closeAndAwaitRelease(): Boolean {
        if (!closed.compareAndSet(false, true)) {
            return deviceReleased.isCompleted
        }
        return withContext(NonCancellable) {
            try {
                runCatching { session?.close() }
                val currentDevice = device
                if (currentDevice != null) {
                    runCatching { currentDevice.close() }
                }
                val completion = deferred
                if (completion != null && !completion.isCompleted) {
                    completion.cancel()
                }
                if (!opening && !deviceOpened && currentDevice == null) {
                    true
                } else {
                    withTimeoutOrNull(RELEASE_TIMEOUT_MS) {
                        deviceReleased.await()
                        true
                    } ?: false
                }
            } finally {
                synchronized(imageLock) {
                    for (image in pendingImages) {
                        runCatching { image.close() }
                    }
                    pendingImages.clear()
                }
                runCatching { reader?.close() }
                reader = null
                session = null
                device = null
                handler.removeCallbacksAndMessages(null)
                thread.quitSafely()
            }
        }
    }

}
