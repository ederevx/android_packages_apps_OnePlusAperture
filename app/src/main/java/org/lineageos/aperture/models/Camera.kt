/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.models

import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.graphics.ImageFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.DynamicRange
import androidx.camera.core.ExperimentalLensFacing
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.ImageCapture
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.video.Quality
import androidx.camera.video.Recorder
import androidx.core.util.toClosedRange
import androidx.lifecycle.asFlow
import org.lineageos.aperture.ext.getSupportedModes
import org.lineageos.aperture.repositories.OverlaysRepository
import org.lineageos.aperture.utils.HdrFusion
import java.util.SortedMap
import kotlin.reflect.safeCast

/**
 * Class representing a device camera.
 */
@OptIn(
    ExperimentalCamera2Interop::class,
    ExperimentalLensFacing::class,
    ExperimentalZeroShutterLag::class,
)
class Camera private constructor(
    val cameraInfo: CameraInfo,
    val logicalZoomRatios: SortedMap<Float, Float>,
    additionalVideoFrameRates: Map<Quality, Map<FrameRate, Boolean>>,
    val supportedExtensionModes: Set<Int>,
    internal val availableCaptureRequestKeys: Set<CaptureRequest.Key<*>>,
    val supportsVendorVideoHdr: Boolean,
) {
    /**
     * The [androidx.camera.core.CameraSelector] for this camera.
     */
    val cameraSelector: CameraSelector = cameraInfo.cameraSelector

    /**
     * The [androidx.camera.camera2.interop.Camera2CameraInfo] of this camera.
     */
    private val camera2CameraInfo: Camera2CameraInfo = Camera2CameraInfo.from(cameraInfo)

    /**
     * Camera2's camera ID.
     */
    val cameraId: String = camera2CameraInfo.cameraId

    /**
     * The [CameraFacing] of this camera.
     */
    val cameraFacing = when (cameraInfo.lensFacing) {
        CameraSelector.LENS_FACING_UNKNOWN -> CameraFacing.UNKNOWN
        CameraSelector.LENS_FACING_FRONT -> CameraFacing.FRONT
        CameraSelector.LENS_FACING_BACK -> CameraFacing.BACK
        CameraSelector.LENS_FACING_EXTERNAL -> CameraFacing.EXTERNAL
        else -> throw Exception("Unknown lens facing value")
    }

    val exposureCompensationRange =
        cameraInfo.exposureState.exposureCompensationRange.toClosedRange<Int>()

    private val hasManualSensorCapability =
        ManualExposurePolicy.isEligibleFacing(cameraFacing) &&
                camera2CameraInfo.getCameraCharacteristic(
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
                )?.contains(
                    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
                ) == true

    val manualExposureLimits: ManualControls.ExposureLimits? =
        readManualExposureLimits(availableCaptureRequestKeys)

    /**
     * Maximum exposure duration that still fits an ordinary preview frame at
     * the camera's highest advertised non-high-speed frame rate.
     */
    val previewExposureLimitNs: Long? =
        manualExposureLimits?.previewExposureTimeNs

    val manualFocusLimits: ManualControls.FocusLimits? =
        readManualFocusLimits(availableCaptureRequestKeys)

    val supportedWhiteBalances = WhiteBalance.supported(
        availableModes = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES
        ),
        hasRequestKey = CaptureRequest.CONTROL_AWB_MODE in availableCaptureRequestKeys,
    )

    val supportsHdrPhotoAutoFocus: Boolean by lazy {
        camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES
        )?.contains(CameraMetadata.CONTROL_AF_MODE_AUTO) == true
    }

    val supportsHdrPhotoAwbLock: Boolean by lazy {
        camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE
        ) == true
    }

    val intrinsicZoomRatio = cameraInfo.intrinsicZoomRatio

    private val imageCaptureCapabilities = ImageCapture.getImageCaptureCapabilities(cameraInfo)

    val supportedPhotoOutputFormats = imageCaptureCapabilities.supportedOutputFormats.map {
        when (it) {
            ImageCapture.OUTPUT_FORMAT_JPEG -> PhotoOutputFormat.JPEG
            ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR -> PhotoOutputFormat.JPEG_ULTRA_HDR
            ImageCapture.OUTPUT_FORMAT_RAW -> PhotoOutputFormat.RAW
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> PhotoOutputFormat.RAW_JPEG
            else -> error("Unknown CameraX output format $it")
        }
    }

    val supportsHdrFusionPhoto: Boolean by lazy {
        HdrFusion.isAvailable &&
            cameraFacing == CameraFacing.BACK &&
            manualExposureLimits != null &&
            supportsHdrPhotoAutoFocus &&
            supportsHdrPhotoAwbLock &&
            supportedWhiteBalances.isNotEmpty() &&
            PhotoOutputFormat.JPEG in supportedPhotoOutputFormats
    }

    internal fun hdrBurstPolicyInputs(
        photoAspectRatio: Int,
        plannedExposures: List<org.lineageos.aperture.models.HdrFusionPolicy.Exposure> =
            emptyList(),
    ): org.lineageos.aperture.models.HdrBurstPolicy.Inputs {
        val capabilities = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
        )?.toSet().orEmpty()
        val map = streamConfigurationMap
        val jpegOutputs = map?.getOutputSizes(ImageFormat.JPEG)
            ?.map { size ->
                org.lineageos.aperture.models.HdrBurstPolicy.Output(
                    width = size.width,
                    height = size.height,
                    minFrameDurationNs = map.getOutputMinFrameDuration(
                        ImageFormat.JPEG,
                        size,
                    ),
                    stallDurationNs = map.getOutputStallDuration(
                        ImageFormat.JPEG,
                        size,
                    ),
                )
            }
            .orEmpty()
        val previewOutputs = map?.getOutputSizes(SurfaceTexture::class.java)
            ?.map { size ->
                org.lineageos.aperture.models.HdrBurstPolicy.Output(
                    width = size.width,
                    height = size.height,
                    minFrameDurationNs = map.getOutputMinFrameDuration(
                        SurfaceTexture::class.java,
                        size,
                    ),
                    stallDurationNs = map.getOutputStallDuration(
                        SurfaceTexture::class.java,
                        size,
                    ),
                )
            }
            .orEmpty()
        val requiredRequestKeys = setOf<CaptureRequest.Key<*>>(
            CaptureRequest.CONTROL_MODE,
            CaptureRequest.CONTROL_AE_MODE,
            CaptureRequest.CONTROL_AWB_MODE,
            CaptureRequest.CONTROL_AWB_LOCK,
            CaptureRequest.CONTROL_AF_MODE,
            CaptureRequest.FLASH_MODE,
            CaptureRequest.SENSOR_EXPOSURE_TIME,
            CaptureRequest.SENSOR_SENSITIVITY,
            CaptureRequest.SENSOR_FRAME_DURATION,
            CaptureRequest.JPEG_QUALITY,
            CaptureRequest.JPEG_ORIENTATION,
            CaptureRequest.SCALER_CROP_REGION,
        )
        val syncMaxLatency = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.SYNC_MAX_LATENCY
        )
        return org.lineageos.aperture.models.HdrBurstPolicy.Inputs(
            photoEligible = supportsHdrFusionPhoto,
            supportsManualSensor = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities,
            supportsBurstCapture = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE in capabilities,
            supportsPerFrameControl = syncMaxLatency ==
                CameraMetadata.SYNC_MAX_LATENCY_PER_FRAME_CONTROL,
            supportsRequiredRequestKeys =
                availableCaptureRequestKeys.containsAll(requiredRequestKeys),
            supportsRequiredResultKeys = hasManualSensorCapability && map != null,
            hasZoomControl = CaptureRequest.SCALER_CROP_REGION in availableCaptureRequestKeys,
            hasOrientationControl = CaptureRequest.JPEG_ORIENTATION in availableCaptureRequestKeys,
            photoAspectRatio = when (photoAspectRatio) {
                AspectRatio.RATIO_16_9 -> 16.0 / 9.0
                else -> 4.0 / 3.0
            },
            jpegOutputs = jpegOutputs,
            previewOutputs = previewOutputs,
            plannedExposures = plannedExposures,
        )
    }

    private val supportedVideoFrameRates = cameraInfo.supportedFrameRateRanges.mapNotNull {
        FrameRate.fromRange(it.toClosedRange())
    }.toSet()

    private val streamConfigurationMap by lazy {
        camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
        )
    }

    val slowMotionProfiles: List<SlowMotionProfile> by lazy {
        readSlowMotionProfiles()
    }

    private val videoCapabilities = Recorder.getVideoCapabilities(cameraInfo)

    private val supportedVideoDynamicRanges = videoCapabilities.supportedDynamicRanges.map {
        VideoDynamicRange.fromDynamicRange(it)
    }

    private val videoQualityForDynamicRanges = supportedVideoDynamicRanges.associateWith {
        videoCapabilities.getSupportedQualities(it.dynamicRange)
    }

    val supportedVideoQualities =
        videoQualityForDynamicRanges.values.flatten().toSet().associateWith {
            val resolution = videoCapabilities.getResolution(it, DynamicRange.SDR)
            val minFrameDuration = resolution?.let { size -> minFrameDurationFor(size) }
            val baseFrameRates = VideoFrameRateSupport.filter(
                supportedVideoFrameRates,
                minFrameDuration,
            )
            VideoQualityInfo(
                it,
                baseFrameRates.toMutableSet().apply {
                    additionalVideoFrameRates[it].orEmpty().forEach { (frameRate, remove) ->
                        if (remove) {
                            remove(frameRate)
                        } else {
                            add(frameRate)
                        }
                    }
                }.toSet(),
                videoQualityForDynamicRanges.entries.filter { dynamicRangeToQualities ->
                    dynamicRangeToQualities.value.contains(it)
                }.map { dynamicRangeToQualities -> dynamicRangeToQualities.key }.toSet(),
                previewAspectRatio = resolution?.let { size ->
                    PreviewAspectRatio.fromResolution(size.width, size.height)
                } ?: PreviewAspectRatio.RATIO_16_9,
            )
        }

    val hasVideoStabilizationRequestKey =
        CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE in availableCaptureRequestKeys

    val supportedVideoStabilizationModes = VideoStabilizationPolicy.supportedModes(
        hasRequestKey = hasVideoStabilizationRequestKey,
        advertisedModes = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES
        ),
        supportsPreviewApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
    )

    val supportsVideoStabilization =
        VideoStabilizationPolicy.supports(supportedVideoStabilizationModes)

    val supportsZsl = cameraInfo.isZslSupported

    val cameraXCameraState = cameraInfo.cameraState.asFlow<CameraState>()

    val supportedEdgeModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES,
    ) {
        when (it) {
            CameraCharacteristics.EDGE_MODE_OFF -> EdgeMode.OFF
            CameraCharacteristics.EDGE_MODE_FAST -> EdgeMode.FAST
            CameraCharacteristics.EDGE_MODE_HIGH_QUALITY -> EdgeMode.HIGH_QUALITY
            CameraCharacteristics.EDGE_MODE_ZERO_SHUTTER_LAG -> EdgeMode.ZERO_SHUTTER_LAG
            else -> null
        }
    }

    val supportedNoiseReductionModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
    ) {
        when (it) {
            CameraCharacteristics.NOISE_REDUCTION_MODE_OFF -> NoiseReductionMode.OFF
            CameraCharacteristics.NOISE_REDUCTION_MODE_FAST -> NoiseReductionMode.FAST
            CameraCharacteristics.NOISE_REDUCTION_MODE_HIGH_QUALITY ->
                NoiseReductionMode.HIGH_QUALITY

            CameraCharacteristics.NOISE_REDUCTION_MODE_MINIMAL -> NoiseReductionMode.MINIMAL
            CameraCharacteristics.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG ->
                NoiseReductionMode.ZERO_SHUTTER_LAG

            else -> null
        }
    }

    val supportedShadingModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.SHADING_AVAILABLE_MODES,
    ) {
        when (it) {
            CameraCharacteristics.SHADING_MODE_OFF -> ShadingMode.OFF
            CameraCharacteristics.SHADING_MODE_FAST -> ShadingMode.FAST
            CameraCharacteristics.SHADING_MODE_HIGH_QUALITY -> ShadingMode.HIGH_QUALITY
            else -> null
        }
    }

    val supportedColorCorrectionAberrationModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
    ) {
        when (it) {
            CameraCharacteristics.COLOR_CORRECTION_ABERRATION_MODE_OFF ->
                ColorCorrectionAberrationMode.OFF

            CameraCharacteristics.COLOR_CORRECTION_ABERRATION_MODE_FAST ->
                ColorCorrectionAberrationMode.FAST

            CameraCharacteristics.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY ->
                ColorCorrectionAberrationMode.HIGH_QUALITY

            else -> null
        }
    }

    val supportedDistortionCorrectionModes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        camera2CameraInfo.getAndMapCameraCharacteristics(
            CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES,
        ) {
            when (it) {
                CameraCharacteristics.DISTORTION_CORRECTION_MODE_OFF ->
                    DistortionCorrectionMode.OFF

                CameraCharacteristics.DISTORTION_CORRECTION_MODE_FAST ->
                    DistortionCorrectionMode.FAST

                CameraCharacteristics.DISTORTION_CORRECTION_MODE_HIGH_QUALITY ->
                    DistortionCorrectionMode.HIGH_QUALITY

                else -> null
            }
        }
    } else {
        setOf()
    }

    val supportedHotPixelModes = camera2CameraInfo.getAndMapCameraCharacteristics(
        CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES,
    ) {
        when (it) {
            CameraCharacteristics.HOT_PIXEL_MODE_OFF -> HotPixelMode.OFF
            CameraCharacteristics.HOT_PIXEL_MODE_FAST -> HotPixelMode.FAST
            CameraCharacteristics.HOT_PIXEL_MODE_HIGH_QUALITY -> HotPixelMode.HIGH_QUALITY
            else -> null
        }
    }

    /**
     * The supported flash modes of this camera.
     * Keep in mind that support also depends on the camera mode used.
     */
    val supportedFlashModes = buildSet {
        add(FlashMode.OFF)

        if (cameraInfo.hasFlashUnit()) {
            add(FlashMode.AUTO)
            add(FlashMode.ON)
            add(FlashMode.TORCH)
        }

        if (cameraFacing == CameraFacing.FRONT) {
            add(FlashMode.SCREEN)
        }
    }

    override fun equals(other: Any?) = this::class.safeCast(other)?.let {
        this.cameraId == it.cameraId
    } ?: false

    override fun hashCode() = this::class.qualifiedName.hashCode() + cameraId.hashCode()

    fun supportsExtensionMode(extensionMode: Int): Boolean {
        return supportedExtensionModes.contains(extensionMode)
    }

    fun supportsCameraMode(cameraMode: CameraMode): Boolean =
        when (cameraMode) {
            CameraMode.PRO ->
                (cameraFacing == CameraFacing.BACK ||
                        cameraFacing == CameraFacing.FRONT) &&
                        PhotoOutputFormat.JPEG in supportedPhotoOutputFormats &&
                        (manualExposureLimits != null ||
                                supportedWhiteBalances.isNotEmpty() ||
                                manualFocusLimits != null)

            CameraMode.PHOTO -> true

            CameraMode.VIDEO -> supportedVideoQualities.isNotEmpty()

            CameraMode.SLOW_MOTION ->
                supportedVideoQualities.isNotEmpty() &&
                        slowMotionProfiles.isNotEmpty()

            CameraMode.QR -> true
        }

    private inline fun <T : Enum<T>> Camera2CameraInfo.getAndMapCameraCharacteristics(
        key: CameraCharacteristics.Key<IntArray>,
        mapper: (Int) -> T?,
    ): Set<T> = getCameraCharacteristic(key)?.toSet().orEmpty().mapNotNull {
        mapper(it)
    }.toSet()

    private fun minFrameDurationFor(size: Size): Long? {
        val map = streamConfigurationMap ?: return null
        val mediaRecorder = map.getOutputMinFrameDuration(
            MediaRecorder::class.java,
            size,
        )
        if (mediaRecorder > 0) {
            return mediaRecorder
        }
        return map.getOutputMinFrameDuration(SurfaceTexture::class.java, size)
            .takeIf { it > 0 }
    }

    private fun readSlowMotionProfiles(): List<SlowMotionProfile> {
        return try {
            val capabilities = camera2CameraInfo.getCameraCharacteristic(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES
            ) ?: return emptyList()

            if (CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO
                    !in capabilities
            ) {
                return emptyList()
            }

            val streamConfigurationMap = camera2CameraInfo.getCameraCharacteristic(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
            ) ?: return emptyList()

            val highSpeedVideoSizes = streamConfigurationMap.highSpeedVideoSizes
                ?.toSet()
                .orEmpty()
            val videoCapabilities = Recorder.getHighSpeedVideoCapabilities(cameraInfo)
                ?: return emptyList()
            val supportedQualities = videoCapabilities.getSupportedQualities(
                DynamicRange.SDR
            ).toSet()

            val profiles = highSpeedVideoSizes.flatMap { size ->
                val quality = when {
                    size.width >= 1920 && size.height >= 1080 -> Quality.FHD
                    size.width >= 1280 && size.height >= 720 -> Quality.HD
                    else -> return@flatMap emptyList()
                }
                if (quality !in supportedQualities) {
                    return@flatMap emptyList()
                }

                val fpsRanges = streamConfigurationMap.getHighSpeedVideoFpsRangesFor(size)
                    ?: return@flatMap emptyList()

                fpsRanges.mapNotNull { range ->
                    if (!SlowMotionCatalog.acceptsRange(range.lower, range.upper)) {
                        return@mapNotNull null
                    }
                    SlowMotionProfile(quality, size, range)
                }
            }

            val ordered = SlowMotionCatalog.ordered(
                profiles.map { HighSpeedFormat(it.size.width, it.size.height, it.captureFrameRate) }
            )
            ordered.mapNotNull { format ->
                profiles.firstOrNull {
                    it.size.width == format.width &&
                        it.size.height == format.height &&
                        it.captureFrameRate == format.fps
                }
            }
        } catch (e: IllegalArgumentException) {
            logSlowMotionProfilesFailure(e)
            emptyList()
        } catch (e: IllegalStateException) {
            logSlowMotionProfilesFailure(e)
            emptyList()
        }
    }

    private fun logSlowMotionProfilesFailure(exception: Exception) {
        Log.w(LOG_TAG, "Unable to query slow-motion profiles for camera $cameraId", exception)
    }

    private fun readManualExposureLimits(
        requestKeys: Set<CaptureRequest.Key<*>>,
    ): ManualControls.ExposureLimits? {
        if (!ManualExposurePolicy.isEligibleFacing(cameraFacing)) {
            return null
        }

        val aeModes = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES
        ) ?: return null

        val iso = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE
        ) ?: return null

        val exposure = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE
        ) ?: return null

        val maxDuration = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION
        ) ?: return null

        val requiredKeys = setOf<CaptureRequest.Key<*>>(
            CaptureRequest.CONTROL_AE_MODE,
            CaptureRequest.SENSOR_SENSITIVITY,
            CaptureRequest.SENSOR_EXPOSURE_TIME,
            CaptureRequest.SENSOR_FRAME_DURATION,
        )

        return ManualControls.ExposureLimits.fromCamera(
            hasManualSensorCapability = hasManualSensorCapability,
            supportsAeOff = CameraMetadata.CONTROL_AE_MODE_OFF in aeModes,
            hasRequiredRequestKeys = requestKeys.containsAll(requiredKeys),
            sensitivityRange = iso.lower..iso.upper,
            exposureTimeRange = exposure.lower..exposure.upper,
            maxFrameDurationNs = maxDuration,
            framePeriodNs = readPreviewFramePeriodNs(),
            vendorIsoRange = readVendorIsoRange(iso.lower..iso.upper),
        )
    }

    /**
     * ISO range the vendor ISO/exposure priority path accepts, or null when the
     * camera does not advertise that path. Null keeps ISO and shutter coupled.
     */
    private fun readVendorIsoRange(
        sensitivityRange: IntRange,
    ): IntRange? {
        val modes = try {
            camera2CameraInfo.getCameraCharacteristic(
                QcCamera3VendorTags.ISO_AVAILABLE_MODES
            )
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "Vendor ISO modes unavailable for camera $cameraId", e)
            null
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "Vendor ISO modes unavailable for camera $cameraId", e)
            null
        } ?: return null

        return if (modes.any { it >= QcCamera3VendorTags.MIN_ISO_MODE }) {
            sensitivityRange
        } else {
            null
        }
    }

    /**
     * Frame period of the camera's highest advertised non-high-speed frame
     * rate, or null when it cannot be read.
     */
    private fun readPreviewFramePeriodNs(): Long? {
        val ranges = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES
        ) ?: return null

        val fps = ranges.map { it.upper }
            .filter { it > 0 }
            .maxOrNull() ?: return null

        return 1_000_000_000L / fps
    }

    private fun readManualFocusLimits(
        requestKeys: Set<CaptureRequest.Key<*>>,
    ): ManualControls.FocusLimits? {
        if (cameraFacing != CameraFacing.BACK) {
            return null
        }

        val afModes = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES
        ) ?: return null

        val calibration = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION
        )

        val minimumFocusDistance = camera2CameraInfo.getCameraCharacteristic(
            CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE
        )

        return ManualControls.FocusLimits.fromCamera(
            isBackFacing = true,
            hasManualSensorCapability = hasManualSensorCapability,
            supportsAfOff = CameraMetadata.CONTROL_AF_MODE_OFF in afModes,
            hasRequiredRequestKeys =
                CaptureRequest.CONTROL_AF_MODE in requestKeys &&
                        CaptureRequest.LENS_FOCUS_DISTANCE in requestKeys,
            isCalibrated = calibration ==
                    CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED,
            minimumFocusDistance = minimumFocusDistance,
        )
    }

    companion object {
        private val LOG_TAG = Camera::class.java.simpleName

        fun fromCameraX(
            cameraXCameraInfo: CameraInfo,
            extensionsManager: ExtensionsManager,
            overlaysRepository: OverlaysRepository,
            availableCaptureRequestKeys: Set<CaptureRequest.Key<*>>,
        ): Camera {
            val cameraId = Camera2CameraInfo.from(cameraXCameraInfo).cameraId

            val logicalZoomRatios = buildMap {
                put(1f, 1f)
                overlaysRepository.logicalZoomRatios[cameraId]?.let {
                    putAll(it)
                }
            }.toSortedMap()
            val additionalVideoFrameRates =
                overlaysRepository.additionalVideoConfigurations[cameraId].orEmpty()
            val supportedExtensionModes = extensionsManager.getSupportedModes(
                cameraXCameraInfo.cameraSelector
            )
            val supportsVendorVideoHdr =
                overlaysRepository.vendorVideoHdrCameraIds.contains(cameraId) &&
                    cameraXCameraInfo.lensFacing == CameraSelector.LENS_FACING_BACK

            return Camera(
                cameraXCameraInfo,
                logicalZoomRatios,
                additionalVideoFrameRates,
                supportedExtensionModes,
                availableCaptureRequestKeys,
                supportsVendorVideoHdr,
            )
        }
    }
}