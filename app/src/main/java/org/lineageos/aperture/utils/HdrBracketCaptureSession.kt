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
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.lineageos.aperture.models.HdrCapturePolicy
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Minimal Camera2 session for the qualified three-exposure HDR bracket. All
 * burst requests target one offscreen full-resolution YUV_420_888 surface; an
 * owned offscreen small preview reader is drained and configured so the HAL
 * keeps an active preview pipeline while the manual still burst runs.
 */
internal class HdrBracketCaptureSession(
    private val cameraManager: CameraManager,
    private val cameraId: String,
    private val plan: HdrCapturePolicy.Plan,
) : HdrBracketCaptureBackend {
    companion object {
        const val RELEASE_TIMEOUT_MS = 2_000L
        private const val PREVIEW_WARMUP_TIMEOUT_MS = 1_000L
        private const val PREVIEW_WARMUP_FRAMES = 3
        private const val EXACT_RAW_DIAGNOSTICS = false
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
    private var previewReader: ImageReader? = null
    private val warmup = HdrPreviewWarmup(PREVIEW_WARMUP_FRAMES)
    private val usePreviewStream = plan.cameraId == 0
    private val imageFrames = arrayOfNulls<HdrCapturePolicy.CapturedFrame>(
        plan.frameCount,
    )
    private val resultMetadata = arrayOfNulls<ResultMetadata>(plan.frameCount)
    private var deferred: CompletableDeferred<HdrCapturePolicy.CapturedBracket>? = null
    private var onProgress: ((Int) -> Unit)? = null
    private val completed = BooleanArray(plan.frameCount)
    private var completedFrames = 0
    @Volatile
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
            if (usePreviewStream) {
                createPreviewReader()
            }
            val captureSession = createSession(camera)
            session = captureSession
            val yuvSurface = reader?.surface
                ?: error("HDR YUV reader is unavailable")
            val requests = plan.exposures.map { exposure ->
                camera.createCaptureRequest(
                    CameraDevice.TEMPLATE_STILL_CAPTURE,
                ).apply {
                    addTarget(yuvSurface)
                    setTag(CaptureTag(exposure.index))
                    applyManualExposure(
                        exposure = exposure,
                        lockAwb = true,
                        lockAe = !usePreviewStream,
                    )
                }.build()
            }
            requests.forEachIndexed { index, request ->
                logRequest("burst[$index]", request)
            }
            if (usePreviewStream) {
                startPreview(camera, captureSession)
            }
            currentCoroutineContext().ensureActive()
            failure?.let { throw it }
            check(!closed.get()) { "HDR capture session is closed" }
            val sequenceId = captureSession.captureBurst(
                requests,
                captureCallback,
                handler,
            )
            Log.i(
                TAG,
                "burst sequence=$sequenceId frames=${requests.size} " +
                    "preview=$usePreviewStream",
            )
            return completion.await()
        } catch (e: Throwable) {
            fail(e)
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

    private fun choosePreviewSize(): Size {
        val characteristics =
            cameraManager.getCameraCharacteristics(cameraId)
        val map = requireNotNull(
            characteristics.get(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
            ),
        )
        val sizes = map.getOutputSizes(ImageFormat.YUV_420_888)
            ?.toList()
            .orEmpty()
        return sizes.firstOrNull {
            it.width == 1280 && it.height == 720
        } ?: sizes.firstOrNull {
            it.width == 640 && it.height == 480
        } ?: sizes.filter {
            it.width <= 1280 && it.height <= 720
        }.maxByOrNull {
            it.width.toLong() * it.height
        } ?: error("HDR_PREVIEW_SIZE_UNAVAILABLE")
    }

    private fun createPreviewReader() {
        val size = choosePreviewSize()
        val created = ImageReader.newInstance(
            size.width,
            size.height,
            ImageFormat.YUV_420_888,
            2,
        )
        previewReader = created
        Log.i(TAG, "preview reader size=$size format=YUV_420_888")
        created.setOnImageAvailableListener({ source ->
            if (!closed.get()) {
                try {
                    val image = source.acquireLatestImage()
                        ?: return@setOnImageAvailableListener
                    image.use {
                        if (!warmup.isCompleted &&
                            warmup.images < PREVIEW_WARMUP_FRAMES
                        ) {
                            val planes = image.planes
                            val yStats = if (planes.isNotEmpty()) {
                                val plane = planes[0]
                                PlaneProbe.samplePlane(
                                    plane.buffer,
                                    plane.buffer.position(),
                                    image.height,
                                    image.width,
                                    plane.rowStride,
                                    plane.pixelStride,
                                )
                            } else {
                                null
                            }
                            Log.i(
                                TAG,
                                "preview image=${warmup.images + 1} " +
                                    "ts=${image.timestamp} " +
                                    "size=${image.width}x${image.height} " +
                                    "format=${image.format} " +
                                    "y=[${yStats?.describe()}]",
                            )
                        }
                    }
                    warmup.onImage()
                } catch (e: Exception) {
                    if (!closed.get()) fail(e)
                }
            }
        }, handler)
    }

    private val previewCallback =
        object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                captureSession: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult,
            ) {
                if (closed.get()) return
                if (!warmup.isCompleted &&
                    warmup.results < PREVIEW_WARMUP_FRAMES
                ) {
                    logSensorResult(
                        "preview[${warmup.results}]",
                        request,
                        result,
                    )
                    val actualExp =
                        result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                    val actualIso =
                        result.get(CaptureResult.SENSOR_SENSITIVITY)
                    if (actualExp == null || actualIso == null) {
                        Log.w(TAG, "HDR_PREVIEW_SENSOR_METADATA_MISSING")
                    } else if (!HdrCapturePolicy.matchesSensorSettings(
                            plan.exposures[plan.referenceIndex],
                            actualExp,
                            actualIso,
                        )
                    ) {
                        Log.w(
                            TAG,
                            "HDR_PREVIEW_SENSOR_MISMATCH " +
                                "frame=${result.frameNumber} " +
                                "exp=$actualExp iso=$actualIso",
                        )
                    }
                }
                warmup.onResult()
            }

            override fun onCaptureFailed(
                captureSession: CameraCaptureSession,
                request: CaptureRequest,
                failure: android.hardware.camera2.CaptureFailure,
            ) {
                if (!closed.get() && !warmup.isCompleted) {
                    fail(
                        IllegalStateException(
                            "HDR_PREVIEW_FAILED reason=${failure.reason}",
                        ),
                    )
                }
            }

            override fun onCaptureSequenceAborted(
                captureSession: CameraCaptureSession,
                sequenceId: Int,
            ) {
                if (!closed.get() && !warmup.isCompleted) {
                    fail(IllegalStateException("HDR_PREVIEW_ABORTED"))
                }
            }

            override fun onCaptureBufferLost(
                captureSession: CameraCaptureSession,
                request: CaptureRequest,
                target: Surface,
                frameNumber: Long,
            ) {
                if (!closed.get() && !warmup.isCompleted) {
                    fail(IllegalStateException("HDR_PREVIEW_BUFFER_LOST"))
                }
            }
        }

    private fun CaptureRequest.Builder.applyManualExposure(
        exposure: HdrCapturePolicy.Exposure,
        lockAwb: Boolean,
        lockAe: Boolean,
    ) {
        set(
            CaptureRequest.CONTROL_MODE,
            CameraMetadata.CONTROL_MODE_AUTO,
        )
        set(
            CaptureRequest.CONTROL_AE_MODE,
            CameraMetadata.CONTROL_AE_MODE_OFF,
        )
        set(CaptureRequest.CONTROL_AE_LOCK, lockAe)
        set(
            CaptureRequest.CONTROL_AWB_MODE,
            CameraMetadata.CONTROL_AWB_MODE_AUTO,
        )
        set(CaptureRequest.CONTROL_AWB_LOCK, lockAwb)
        set(
            CaptureRequest.FLASH_MODE,
            CameraMetadata.FLASH_MODE_OFF,
        )
        set(
            CaptureRequest.SENSOR_EXPOSURE_TIME,
            exposure.exposureTimeNs,
        )
        set(
            CaptureRequest.SENSOR_SENSITIVITY,
            exposure.sensitivity,
        )
        set(
            CaptureRequest.SENSOR_FRAME_DURATION,
            exposure.frameDurationNs,
        )
    }

    private fun logRequest(
        label: String,
        request: CaptureRequest,
    ) {
        Log.i(
            TAG,
            "$label request " +
                "mode=${request.get(CaptureRequest.CONTROL_MODE)} " +
                "ae=${request.get(CaptureRequest.CONTROL_AE_MODE)} " +
                "aeLock=${request.get(CaptureRequest.CONTROL_AE_LOCK)} " +
                "awb=${request.get(CaptureRequest.CONTROL_AWB_MODE)} " +
                "awbLock=${request.get(CaptureRequest.CONTROL_AWB_LOCK)} " +
                "exp=${request.get(CaptureRequest.SENSOR_EXPOSURE_TIME)} " +
                "iso=${request.get(CaptureRequest.SENSOR_SENSITIVITY)} " +
                "duration=${request.get(CaptureRequest.SENSOR_FRAME_DURATION)} " +
                "boost=${request.get(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST)}",
        )
    }

    private fun logSensorResult(
        label: String,
        request: CaptureRequest,
        result: TotalCaptureResult,
    ) {
        Log.i(
            TAG,
            "$label result frame=${result.frameNumber} " +
                "ts=${result.get(CaptureResult.SENSOR_TIMESTAMP)} " +
                "exp=${result.get(CaptureResult.SENSOR_EXPOSURE_TIME)} " +
                "iso=${result.get(CaptureResult.SENSOR_SENSITIVITY)} " +
                "reqExp=${request.get(CaptureRequest.SENSOR_EXPOSURE_TIME)} " +
                "reqIso=${request.get(CaptureRequest.SENSOR_SENSITIVITY)} " +
                "duration=${result.get(CaptureResult.SENSOR_FRAME_DURATION)} " +
                "reqDuration=${request.get(CaptureRequest.SENSOR_FRAME_DURATION)} " +
                "aeMode=${result.get(CaptureResult.CONTROL_AE_MODE)} " +
                "aeState=${result.get(CaptureResult.CONTROL_AE_STATE)} " +
                "aeLock=${result.get(CaptureResult.CONTROL_AE_LOCK)} " +
                "awbState=${result.get(CaptureResult.CONTROL_AWB_STATE)} " +
                "awbLock=${result.get(CaptureResult.CONTROL_AWB_LOCK)} " +
                "boost=${result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST)}",
        )
    }

    private suspend fun startPreview(
        camera: CameraDevice,
        captureSession: CameraCaptureSession,
    ) {
        val surface = previewReader?.surface
            ?: error("HDR preview reader missing")
        val reference = plan.exposures[plan.referenceIndex]
        check(reference.role == HdrCapturePolicy.Role.REFERENCE)
        val request = camera.createCaptureRequest(
            CameraDevice.TEMPLATE_PREVIEW,
        ).apply {
            addTarget(surface)
            applyManualExposure(
                exposure = reference,
                lockAwb = false,
                lockAe = false,
            )
        }.build()
        logRequest("preview", request)
        val sequenceId = captureSession.setRepeatingRequest(
            request,
            previewCallback,
            handler,
        )
        Log.i(TAG, "preview repeating sequence=$sequenceId manual=true")
        warmup.await(PREVIEW_WARMUP_TIMEOUT_MS)
        Log.i(TAG, "preview warmup complete sequence=$sequenceId")
    }

    private suspend fun createSession(camera: CameraDevice): CameraCaptureSession =
        suspendCancellableCoroutine { continuation ->
            val outputs = buildList {
                add(reader?.surface ?: error("HDR YUV reader missing"))
                if (usePreviewStream) {
                    add(
                        previewReader?.surface
                            ?: error("HDR preview reader missing"),
                    )
                }
            }
            Log.i(TAG, "capture session outputs=${outputs.size}")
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
            logSensorResult("burst[${tag.index}]", request, result)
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
        synchronized(this) {
            if (failure != null) return
            failure = throwable
        }
        warmup.fail(throwable)
        deferred?.completeExceptionally(throwable)
    }

    private fun copyFrame(
        exposure: HdrCapturePolicy.Exposure,
        image: Image,
    ): HdrCapturePolicy.CapturedFrame {
        val width = image.width
        val height = image.height
        val timestampNs = image.timestamp
        val planes = image.planes
        Log.i(
            TAG,
            "image index=${exposure.index} ts=$timestampNs " +
                "size=${width}x$height format=${image.format} " +
                "crop=${image.cropRect} planes=${planes.size}",
        )
        require(image.format == ImageFormat.YUV_420_888) {
            "HDR image format mismatch"
        }
        require(width == plan.width && height == plan.height) {
            "HDR frame size mismatch"
        }
        require(planes.size == 3) {
            "HDR frame is not three-plane YUV"
        }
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
        val yBase = HdrPlaneCopy.requirePlane(
            "Y", yBuffer, height, width, yRowStride, yPixelStride,
        )
        val uBase = HdrPlaneCopy.requirePlane(
            "U", uBuffer, uvHeight, uvWidth, uvRowStride, uvPixelStride,
        )
        val vBase = HdrPlaneCopy.requirePlane(
            "V", vBuffer, uvHeight, uvWidth,
            vPlane.rowStride, vPlane.pixelStride,
        )
        val rawY = probeSourcePlane(
            exposure.index, timestampNs, "Y", yBuffer, yBase,
            height, width, yRowStride, yPixelStride,
        )
        val rawU = probeSourcePlane(
            exposure.index, timestampNs, "U", uBuffer, uBase,
            uvHeight, uvWidth, uvRowStride, uvPixelStride,
        )
        val rawV = probeSourcePlane(
            exposure.index, timestampNs, "V", vBuffer, vBase,
            uvHeight, uvWidth, vPlane.rowStride, vPlane.pixelStride,
        )
        if (EXACT_RAW_DIAGNOSTICS &&
            exposure.index == 0 &&
            !PlaneProbe.hasEvidence(rawY)
        ) {
            val exactRaw = PlaneProbe.samplePlane(
                yBuffer, yBase, height, width,
                yRowStride, yPixelStride, stride = 1,
            )
            Log.w(
                TAG,
                "rawExact index=${exposure.index} ts=$timestampNs " +
                    "Y=[${exactRaw.describe()}]",
            )
        }
        HdrPlaneCopy.copyPlane(
            yBuffer, yBase, height, width,
            yRowStride, yPixelStride, y,
        )
        HdrPlaneCopy.copyPlane(
            uBuffer, uBase, uvHeight, uvWidth,
            uvRowStride, uvPixelStride, u,
        )
        HdrPlaneCopy.copyPlane(
            vBuffer, vBase, uvHeight, uvWidth,
            vPlane.rowStride, vPlane.pixelStride, v,
        )
        probeCopiedPlane(exposure.index, timestampNs, "Y", rawY, y)
        probeCopiedPlane(exposure.index, timestampNs, "U", rawU, u)
        probeCopiedPlane(exposure.index, timestampNs, "V", rawV, v)
        return HdrCapturePolicy.CapturedFrame(
            index = exposure.index,
            exposure = exposure,
            timestampNs = timestampNs,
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

    private fun probeSourcePlane(
        index: Int,
        timestampNs: Long,
        name: String,
        buffer: ByteBuffer,
        base: Int,
        rows: Int,
        columns: Int,
        rowStride: Int,
        pixelStride: Int,
    ): PlaneProbe.Stats {
        val stats = PlaneProbe.samplePlane(
            buffer, base, rows, columns, rowStride, pixelStride,
        )
        Log.i(
            TAG,
            "raw index=$index ts=$timestampNs plane=$name " +
                "pos=${buffer.position()} limit=${buffer.limit()} " +
                "remaining=${buffer.remaining()} " +
                "capacity=${buffer.capacity()} direct=${buffer.isDirect} " +
                "readOnly=${buffer.isReadOnly} rows=$rows columns=$columns " +
                "rowStride=$rowStride pixelStride=$pixelStride " +
                "nonzero=${stats.samples - stats.zero} " +
                "[${stats.describe()}] ${edgeBytes(buffer)}",
        )
        return stats
    }

    private fun edgeBytes(buffer: ByteBuffer): String {
        val start = buffer.position()
        val end = buffer.limit()
        val count = minOf(8, end - start)
        fun hex(offset: Int): String =
            (buffer.get(offset).toInt() and 0xff)
                .toString(16)
                .padStart(2, '0')
        val first = (0 until count).joinToString(" ") { hex(start + it) }
        val last = (0 until count).joinToString(" ") {
            hex(end - count + it)
        }
        return "head=[$first] tail=[$last]"
    }

    private fun probeCopiedPlane(
        index: Int,
        timestampNs: Long,
        name: String,
        source: PlaneProbe.Stats,
        bytes: ByteArray,
    ) {
        val copied = PlaneProbe.sample(bytes, 0, bytes.size)
        val matches = source == copied
        val message =
            "copied index=$index ts=$timestampNs plane=$name " +
                "matchesRaw=$matches " +
                "nonzero=${copied.samples - copied.zero} " +
                "[${copied.describe()}]"
        if (matches) Log.i(TAG, message) else Log.e(
            TAG,
            "HDR_PLANE_COPY_MISMATCH $message",
        )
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
        warmup.cancel()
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
                val previewClosed = runCatching {
                    previewReader?.close()
                }.isSuccess
                reader = null
                previewReader = null
                session = null
                device = null
                val shutdownRequested = thread.quitSafely()
                cleanup.complete(
                    readerClosed && previewClosed && shutdownRequested,
                )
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
            runCatching { previewReader?.close() }
            reader = null
            previewReader = null
            session = null
            device = null
            false
        }
        return cameraReleased && cleanupConfirmed
    }

}
