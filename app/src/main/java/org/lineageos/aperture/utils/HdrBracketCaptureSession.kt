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
import kotlinx.coroutines.Dispatchers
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
        private const val TAG = "HdrBracketCapture"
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
    private val closed = AtomicBoolean(false)
    private val deviceReleased = CompletableDeferred<Unit>()
    private val closeResult = CompletableDeferred<Boolean>()
    private val openAttempted = AtomicBoolean(false)
    @Volatile
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private val imageFrames = arrayOfNulls<HdrCapturePolicy.CapturedFrame>(
        plan.frameCount,
    )
    private val resultMetadata = arrayOfNulls<ResultMetadata>(plan.frameCount)
    private var deferred: CompletableDeferred<HdrCapturePolicy.CapturedBracket>? = null
    private var onProgress: ((Int) -> Unit)? = null
    private val completed = BooleanArray(plan.frameCount)
    private var completedFrames = 0
    private var failure: Throwable? = null
    private val pairing = HdrBracketPairing<Image, ResultMetadata>(
        frameCount = plan.frameCount,
        imageTimestamp = { image -> image.timestamp },
        resultTimestamp = { metadata -> metadata.timestampNs },
        onMatched = { index, image, metadata ->
            onMatched(index, image, metadata)
        },
        onFailure = { throwable -> fail(throwable) },
    )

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
            openAttempted.set(true)
            val camera = openCamera()
            if (closed.get()) {
                runCatching { camera.close() }
                throw IllegalStateException("HDR capture session is closed")
            }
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
                while (failure == null && !closed.get()) {
                    val image = try {
                        imageReader.acquireNextImage()
                    } catch (_: IllegalStateException) {
                        null
                    } ?: break
                    pairing.onImage(image)
                }
            } catch (e: Throwable) {
                fail(e)
            }
        }, handler)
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
            val exposure = plan.exposures.getOrNull(tag.index)
            if (exposure == null) {
                fail(IllegalStateException("Invalid HDR capture tag"))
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
            Log.d(
                TAG,
                "result index=${tag.index} ts=$timestampNs " +
                    "exp=$exposureTimeNs iso=$sensitivity " +
                    "reqExp=${exposure.exposureTimeNs} " +
                    "reqIso=${exposure.sensitivity}",
            )
            pairing.onResult(
                tag.index,
                ResultMetadata(
                    timestampNs = timestampNs,
                    exposureTimeNs = exposureTimeNs,
                    sensitivity = sensitivity,
                ),
            )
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

    private fun onMatched(
        index: Int,
        image: Image,
        metadata: ResultMetadata,
    ) {
        if (failure != null || closed.get()) return
        val exposure = plan.exposures.getOrNull(index) ?: return
        if (imageFrames[index] != null || resultMetadata[index] != null) {
            fail(IllegalStateException("Duplicate HDR capture result"))
            return
        }
        imageFrames[index] = copyFrame(exposure, image)
        resultMetadata[index] = metadata
        tryComplete(index)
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
            val reason = "HDR frame does not match request: index=$index " +
                "reqExp=${exposure.exposureTimeNs} " +
                "reqIso=${exposure.sensitivity} " +
                "resultExp=${metadata.exposureTimeNs} " +
                "resultIso=${metadata.sensitivity} " +
                "imageTs=${frame.timestampNs} " +
                "resultTs=${metadata.timestampNs} " +
                "tolerance=${HdrCapturePolicy.MAX_SENSOR_MISMATCH_PERCENT}%"
            Log.w(TAG, reason)
            fail(IllegalStateException(reason))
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
            if (!HdrCapturePolicy.hasOrderedMeasuredExposure(frames)) {
                fail(IllegalStateException("HDR_BRACKET_INVALID"))
                return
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
        copyPlane(
            yBuffer, yBase, height, width,
            yRowStride, yPixelStride, y,
        )
        copyPlane(
            uBuffer, uBase, uvHeight, uvWidth,
            uvRowStride, uvPixelStride, u,
        )
        copyPlane(
            vBuffer, vBase, uvHeight, uvWidth,
            vPlane.rowStride, vPlane.pixelStride, v,
        )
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

    private fun copyPlane(
        source: ByteBuffer,
        base: Int,
        rows: Int,
        columns: Int,
        rowStride: Int,
        pixelStride: Int,
        target: ByteArray,
    ) {
        if (pixelStride == 1) {
            for (row in 0 until rows) {
                source.position(base + row * rowStride)
                source.get(target, row * columns, columns)
            }
            return
        }
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                target[row * columns + column] = source.get(
                    base + row * rowStride + column * pixelStride,
                )
            }
        }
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

    override suspend fun closeAndAwaitRelease(): Boolean =
        withContext(NonCancellable) {
            if (closed.compareAndSet(false, true)) {
                try {
                    closeResult.complete(
                        withContext(Dispatchers.Default) {
                            releaseResources()
                        },
                    )
                } catch (error: Throwable) {
                    closeResult.completeExceptionally(error)
                }
            }
            closeResult.await()
        }

    private suspend fun releaseResources(): Boolean {
        runCatching { session?.close() }
        val currentDevice = device
        if (currentDevice != null) {
            runCatching { currentDevice.close() }
        }
        val completion = deferred
        if (completion != null && !completion.isCompleted) {
            completion.cancel()
        }
        val cameraReleased = if (!openAttempted.get() && currentDevice == null) {
            true
        } else {
            withTimeoutOrNull(RELEASE_TIMEOUT_MS) {
                deviceReleased.await()
                true
            } ?: false
        }
        pairing.close()
        val cleanup = CompletableDeferred<Boolean>()
        val posted = handler.post {
            try {
                val readerClosed = runCatching { reader?.close() }.isSuccess
                reader = null
                session = null
                device = null
                val shutdownRequested = thread.quitSafely()
                cleanup.complete(readerClosed && shutdownRequested)
            } catch (error: Throwable) {
                cleanup.completeExceptionally(error)
            }
        }
        val cleanupConfirmed = if (posted) {
            withTimeoutOrNull(RELEASE_TIMEOUT_MS) {
                cleanup.await()
            } ?: false
        } else {
            runCatching { thread.quitSafely() }
            runCatching { thread.join(RELEASE_TIMEOUT_MS) }
            runCatching { reader?.close() }
            reader = null
            session = null
            device = null
            false
        }
        return cameraReleased && cleanupConfirmed
    }

}
