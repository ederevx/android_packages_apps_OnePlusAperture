/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.viewmodels

import android.animation.ValueAnimator
import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.graphics.ImageFormat
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.OrientationEventListener
import androidx.camera.core.AspectRatio
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.extensions.ExtensionMode
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.video.AudioConfig
import androidx.core.animation.addListener
import androidx.core.content.ContextCompat
import androidx.core.location.LocationRequestCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.lineageos.aperture.ext.applicationContext
import org.lineageos.aperture.ext.broadcastReceiverFlow
import org.lineageos.aperture.ext.flashMode
import org.lineageos.aperture.ext.locationFlow
import org.lineageos.aperture.ext.mapToRange
import org.lineageos.aperture.ext.next
import org.lineageos.aperture.ext.nextPowerOfTwo
import org.lineageos.aperture.ext.previous
import org.lineageos.aperture.ext.previousPowerOfTwo
import org.lineageos.aperture.ext.thermalStatusFlow
import org.lineageos.aperture.models.Camera
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.CameraFacing
import org.lineageos.aperture.models.CameraMode
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.models.CaptureRequestSession
import org.lineageos.aperture.models.ColorCorrectionAberrationMode
import org.lineageos.aperture.models.DistortionCorrectionMode
import org.lineageos.aperture.models.EdgeMode
import org.lineageos.aperture.models.Event
import org.lineageos.aperture.models.FlashMode
import org.lineageos.aperture.models.GridMode
import org.lineageos.aperture.models.HardwareKey
import org.lineageos.aperture.models.HotPixelMode
import org.lineageos.aperture.models.IslandItem
import org.lineageos.aperture.models.ManualControls
import org.lineageos.aperture.models.NoiseReductionMode
import org.lineageos.aperture.models.PhotoOutputFormat
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ShadingMode
import org.lineageos.aperture.models.SlowMotionProfile
import org.lineageos.aperture.models.ThermalStatus
import org.lineageos.aperture.models.TimerMode
import org.lineageos.aperture.qr.QrImageAnalyzer
import org.lineageos.aperture.repositories.CameraRepository
import org.lineageos.aperture.utils.CameraSoundsUtils
import org.lineageos.aperture.utils.SlowMotionSession
import org.lineageos.aperture.utils.StorageUtils
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.safeCast

/**
 * [ViewModel] representing a camera session. This data is used to receive
 * live data regarding the setting currently enabled.
 */
class CameraViewModel(application: Application) : ApertureViewModel(application) {
    // System services
    private val locationManager = applicationContext.getSystemService(LocationManager::class.java)
    private val powerManager = applicationContext.getSystemService(PowerManager::class.java)

    // Camera sounds
    val cameraSoundsUtils = CameraSoundsUtils(preferencesRepository)

    // Orientation
    private val orientation = callbackFlow {
        val orientationEventListener = object : OrientationEventListener(applicationContext) {
            override fun onOrientationChanged(orientation: Int) {
                trySend(orientation)
            }
        }

        orientationEventListener.enable()

        awaitClose {
            orientationEventListener.disable()
        }
    }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    /**
     * [ExecutorService] for camera related operations.
     */
    val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /**
     * CameraX's [LifecycleCameraController].
     */
    val cameraController = LifecycleCameraController(applicationContext)

    private val _slowMotionEnabled = MutableStateFlow(false)
    val slowMotionEnabled = _slowMotionEnabled.asStateFlow()

    private val _slowMotionProfile = MutableStateFlow<SlowMotionProfile?>(null)
    val slowMotionProfile = _slowMotionProfile.asStateFlow()

    private val videoRecordingIsSlowMotion = MutableStateFlow(false)
    private val isStoppingVideoRecording = MutableStateFlow(false)

    val isSlowMotionOwned: Boolean
        get() = _slowMotionEnabled.value || videoRecordingIsSlowMotion.value

    val isSlowMotionActive = combine(
        slowMotionEnabled,
        videoRecordingIsSlowMotion,
    ) { slowMotionEnabled, videoRecordingIsSlowMotion ->
        slowMotionEnabled || videoRecordingIsSlowMotion
    }
        .stateIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
        )

    private var slowMotionSession: SlowMotionSession? = null
    private var isCleared = false

    /**
     * Mutex used to rebind the camera.
     */
    val rebindMutex = Mutex()

    /**
     * Mutex used to zoom the camera.
     */
    private var zoomGestureMutex = Mutex()

    /**
     * QR image analyzer.
     */
    val qrImageAnalyzer = QrImageAnalyzer(applicationContext, viewModelScope)

    /**
     * Do not emit here directly, use [emitEvent].
     */
    private val _event = MutableSharedFlow<Event>()

    /**
     * Events.
     */
    val event = _event.asSharedFlow()

    /**
     * The initial camera mode.
     */
    var initialCameraMode = preferencesRepository.lastCameraMode.value

    /**
     * The initial camera facing.
     */
    var initialCameraFacing = preferencesRepository.lastCameraFacing.value

    /**
     * Whether the current session is in single capture mode.
     */
    val inSingleCaptureMode = MutableStateFlow(false)

    private val _cameraConfiguration = MutableStateFlow<CameraConfiguration?>(null)
    val cameraConfiguration = _cameraConfiguration
        .filterNotNull()
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            replay = 1,
        )

    private val captureRequestSession = CaptureRequestSession<CameraConfiguration, ManualControls>(
        cameraIdOf = { configuration -> configuration.camera.cameraId },
        reconcileManualControls = { previousConfiguration, configuration, controls ->
            if (controls == null) {
                null
            } else {
                ManualControls.reconcile(
                    previousCameraId = previousConfiguration?.camera?.cameraId,
                    newCameraId = configuration.camera.cameraId,
                    controls = controls,
                    limits = manualLimits(configuration),
                )
            }
        },
        onFailure = { failureKind ->
            when (failureKind) {
                CaptureRequestSession.FailureKind.MANUAL_CONTROLS ->
                    emitEvent(Event.ManualControlsError(persistent = false))

                CaptureRequestSession.FailureKind.CAMERA_CONFIGURATION ->
                    emitEvent(Event.CameraConfigurationError)
            }
        },
    )

    private val _manualControls = MutableStateFlow<ManualControls?>(null)
    val manualControls = _manualControls.asStateFlow()

    private val _captureRequestReady = MutableStateFlow(false)
    val captureRequestReady = _captureRequestReady.asStateFlow()

    private val _captureRequestState =
        MutableStateFlow<CaptureRequestSession.State<CameraConfiguration, ManualControls>?>(null)
    val captureRequestState = _captureRequestState.asStateFlow()

    val manualControlLimits = combine(
        cameraConfiguration,
        inSingleCaptureMode,
    ) { configuration, _ ->
        manualLimits(configuration)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null,
        )

    /**
     * The current camera.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val camera = cameraConfiguration
        .mapLatest { cameraConfiguration -> cameraConfiguration.camera }
        .flowOn(Dispatchers.IO)
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1,
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val cameraFacing = camera
        .mapLatest { camera -> camera.cameraFacing }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesRepository.lastCameraFacing.value,
        )

    /**
     * The current camera mode.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val cameraMode = cameraConfiguration
        .mapLatest { cameraConfiguration -> cameraConfiguration.cameraMode }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.lastCameraMode.value,
        )

    /**
     * The list of [Camera]s to use for cycling.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val camerasForCycling = combine(
        cameraRepository.cameras,
        cameraMode,
    ) { cameras, cameraMode ->
        cameras.filter { it.supportsCameraMode(cameraMode) }.groupBy(Camera::cameraFacing)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = mapOf(),
        )

    /**
     * Flow used for camera mode animations.
     */
    val cameraModeTransition = cameraMode
        .runningFold(null as CameraMode? to cameraMode.value) { acc, value ->
            acc.second to value
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
        )

    /**
     * Pair of active camera to the available cameras.
     */
    val lenses = combine(
        cameraRepository.cameras,
        camera,
        cameraMode,
    ) { cameras, camera, cameraMode ->
        camera to cameras.filter {
            it.cameraFacing == camera.cameraFacing && it.supportsCameraMode(cameraMode)
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null to listOf(),
        )

    /**
     * CameraX's state of the current camera.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val cameraXCameraState = camera
        .flatMapLatest { camera ->
            camera.cameraXCameraState
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    /**
     * Current camera state.
     */
    val cameraState = MutableStateFlow(CameraState.IDLE)

    /**
     * Current screen rotation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val screenRotation = orientation
        .filter { it != OrientationEventListener.ORIENTATION_UNKNOWN }
        .mapLatest { orientation ->
            Rotation.fromDegreesInAperture(orientation)
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = Rotation.ROTATION_0
        )

    /**
     * Captured media [Uri]s
     */
    val capturedMedia = mediaRepository.capturedMedia()
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = listOf(),
        )

    /**
     * The current list of supported [FlashMode]s.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val supportedFlashModes = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            cameraConfiguration.cameraMode.supportedFlashModes.intersect(
                cameraConfiguration.camera.supportedFlashModes
            )
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = setOf()
        )

    /**
     * Whether force torch mode should be enabled.
     */
    private val forceTorch = MutableStateFlow(false)

    /**
     * Whether QR torch mode should be enabled.
     */
    private val qrFlashMode = MutableStateFlow(FlashMode.OFF)

    /**
     * The user selected flash mode.
     */
    private val wantedFlashMode = combine(
        cameraConfiguration,
        preferencesRepository.photoFlashMode,
        preferencesRepository.videoFlashMode,
        qrFlashMode,
        isSlowMotionActive,
    ) { cameraConfiguration, photoFlashMode, videoFlashMode, qrFlashMode, isSlowMotionActive ->
        when {
            isSlowMotionActive -> FlashMode.OFF
            else -> when (cameraConfiguration.cameraMode) {
                CameraMode.PHOTO -> photoFlashMode
                CameraMode.VIDEO -> videoFlashMode
                CameraMode.QR -> qrFlashMode
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            replay = 1
        )

    /**
     * The flash mode that will actually be used.
     */
    val flashMode = combine(
        supportedFlashModes,
        wantedFlashMode,
        forceTorch,
        cameraConfiguration,
        manualControls,
    ) { supportedFlashModes, wantedFlashMode, forceTorch, cameraConfiguration, manualControls ->
        if (manualControls != null) {
            FlashMode.OFF
        } else {
            val flashMode = wantedFlashMode.takeIf { it in supportedFlashModes } ?: FlashMode.OFF

            val shouldForceTorch = forceTorch
                    && cameraConfiguration.cameraMode == CameraMode.PHOTO
                    && FlashMode.TORCH in cameraConfiguration.camera.supportedFlashModes

            when (shouldForceTorch) {
                true -> FlashMode.TORCH
                false -> flashMode
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = FlashMode.OFF
        )

    /**
     * Whether the user should be able to cycle between different flash modes.
     */
    val isFlashButtonEnabled = combine(
        cameraState,
        cameraMode,
        manualControls,
        isSlowMotionActive,
    ) { cameraState, cameraMode, manualControls, isSlowMotionActive ->
        !isSlowMotionActive &&
                manualControls == null &&
                (cameraState == CameraState.IDLE || cameraMode == CameraMode.VIDEO)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    val isManualControlsButtonEnabled = combine(
        manualControlLimits,
        cameraState,
        captureRequestReady,
    ) { manualControlLimits, cameraState, captureRequestReady ->
        manualControlLimits != null &&
                cameraState == CameraState.IDLE &&
                captureRequestReady
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    /**
     * Grid mode.
     */
    val gridMode = combine(
        preferencesRepository.lastGridMode,
        cameraConfiguration,
    ) { gridMode, cameraConfiguration ->
        gridMode.takeIf { cameraConfiguration.cameraMode != CameraMode.QR } ?: GridMode.OFF
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = GridMode.OFF
        )

    /**
     * Timer mode.
     */
    val timerMode = preferencesRepository.timerMode
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = TimerMode.OFF
        )

    /**
     * Whether the leveler is enabled.
     */
    val levelerEnabled = preferencesRepository.leveler
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    /**
     * Whether screen brightness should be forced to full.
     */
    val fullScreenBrightness = preferencesRepository.brightScreen
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        powerManager.thermalStatusFlow().mapLatest { thermalStatus ->
            when (thermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> ThermalStatus.NONE
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalStatus.LIGHT
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalStatus.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalStatus.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL -> ThermalStatus.CRITICAL
                PowerManager.THERMAL_STATUS_EMERGENCY -> ThermalStatus.EMERGENCY
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalStatus.SHUTDOWN
                else -> error("Unknown thermal status: $thermalStatus")
            }
        }
    } else {
        flowOf(ThermalStatus.NONE)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = ThermalStatus.NONE,
        )

    /**
     * The current zoom state.
     */
    val zoomState = cameraController.zoomState.asFlow()
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null
        )

    val tapToFocusInfoState = cameraController.tapToFocusInfoState.asFlow()
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    @Suppress("MissingPermission")
    val location = locationManager.locationFlow(
        LocationRequestCompat.Builder(1000)
            .setMinUpdateDistanceMeters(1f)
            .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
            .build()
    )
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null
        )

    val saveLocation = combine(
        preferencesRepository.saveLocation,
        inSingleCaptureMode,
    ) { saveLocation, inSingleCaptureMode ->
        when (inSingleCaptureMode) {
            true -> false
            false -> saveLocation
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesRepository.saveLocation,
        )

    private val batteryIntent = applicationContext.broadcastReceiverFlow(
        IntentFilter(Intent.ACTION_BATTERY_CHANGED)
    )
        .onStart { emit(null) }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null
        )

    /**
     * The current, exposure compensation level, from 0 to 1
     */
    private val exposureCompensationLevel = MutableStateFlow(0.5f)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val exposureCompensationRange = cameraConfiguration
        .mapLatest { it.camera.exposureCompensationRange }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    val exposureCompensationRangeToLevel = combine(
        exposureCompensationLevel,
        exposureCompensationRange,
    ) { exposureCompensationLevel, exposureCompensationRange ->
        exposureCompensationRange to exposureCompensationLevel
    }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val exposureCompensationIndex = exposureCompensationRangeToLevel
        .mapLatest { (exposureCompensationLevel, exposureCompensationRange) ->
            Int.mapToRange(exposureCompensationLevel, exposureCompensationRange)
        }
        .flowOn(Dispatchers.IO)
        .shareIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            replay = 1
        )

    val isShutterButtonEnabled = combine(
        cameraMode,
        cameraState,
        captureRequestReady,
    ) { cameraMode, cameraState, captureRequestReady ->
        when (cameraState) {
            CameraState.IDLE -> cameraMode != CameraMode.PHOTO || captureRequestReady
            CameraState.COUNTDOWN -> cameraMode == CameraMode.VIDEO
            CameraState.TAKING_PHOTO -> false
            CameraState.PRE_RECORDING_VIDEO -> false
            CameraState.RECORDING_VIDEO -> true
            CameraState.RECORDING_VIDEO_PAUSED -> true
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    // Photo

    /**
     * Photo capture mode.
     * @see ImageCapture.CaptureMode
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoCaptureMode = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Photo -> cameraConfiguration.photoCaptureMode
                else -> preferencesRepository.photoCaptureMode.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.photoCaptureMode.value,
        )

    /**
     * Photo aspect ratio.
     * @see AspectRatio.Ratio
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoAspectRatio = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Photo -> cameraConfiguration.photoAspectRatio
                else -> preferencesRepository.photoAspectRatio.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.photoAspectRatio.value,
        )

    /**
     * Photo effect.
     * @see ExtensionMode
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoEffect = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            cameraConfiguration.extensionMode
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.photoEffect.value,
        )

    /**
     * Whether the user should be able to select a photo effect.
     */
    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    val isPhotoEffectButtonVisible = combine(
        cameraConfiguration,
        cameraMode,
        photoCaptureMode,
    ) { cameraConfiguration, cameraMode, photoCaptureMode ->
        cameraMode == CameraMode.PHOTO &&
                photoCaptureMode != ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG &&
                cameraConfiguration.camera.supportedExtensionModes.size > 1
    }

    val isPhotoEffectButtonEnabled = combine(
        cameraState,
        manualControls,
    ) { cameraState, manualControls ->
        cameraState == CameraState.IDLE && manualControls == null
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false,
        )

    // Video

    /**
     * Video quality.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videoQuality = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Video -> cameraConfiguration.videoQuality
                else -> preferencesRepository.videoQuality.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.videoQuality.value,
        )

    val isVideoQualityButtonEnabled = combine(
        camera,
        cameraState,
        isSlowMotionActive,
    ) { camera, cameraState, isSlowMotionActive ->
        !isSlowMotionActive &&
                cameraState == CameraState.IDLE &&
                camera.supportedVideoQualities.size > 1
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false,
        )

    /**
     * Video frame rate.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videoFrameRate = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Video -> cameraConfiguration.videoFrameRate
                else -> preferencesRepository.videoFrameRate.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.videoFrameRate.value,
        )

    val isVideoFrameRateButtonEnabled = combine(
        cameraConfiguration,
        cameraState,
        isSlowMotionActive,
    ) { cameraConfiguration, cameraState, isSlowMotionActive ->
        !isSlowMotionActive &&
                cameraState == CameraState.IDLE && when (cameraConfiguration) {
            is CameraConfiguration.Video -> {
                val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ] ?: error("Video quality not supported")

                videoQualityInfo.supportedFrameRates.size > 1
            }

            else -> false
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false,
        )

    /**
     * Video dynamic range.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videoDynamicRange = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            when (cameraConfiguration) {
                is CameraConfiguration.Video -> cameraConfiguration.videoDynamicRange
                else -> preferencesRepository.videoDynamicRange.value
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = preferencesRepository.videoDynamicRange.value,
        )

    val isVideoDynamicRangeButtonEnabled = combine(
        cameraConfiguration,
        cameraState,
        isSlowMotionActive,
    ) { cameraConfiguration, cameraState, isSlowMotionActive ->
        !isSlowMotionActive &&
                cameraState == CameraState.IDLE && when (cameraConfiguration) {
            is CameraConfiguration.Video -> {
                val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ] ?: error("Video quality not supported")

                videoQualityInfo.supportedDynamicRanges.size > 1
            }

            else -> false
        }
    }

    /**
     * Video mic mode.
     */
    val videoMicMode = MutableStateFlow(preferencesRepository.videoMicMode.value)

    /**
     * Video [AudioConfig].
     */
    var videoAudioConfig: AudioConfig = AudioConfig.AUDIO_DISABLED

    /**
     * Video [Recording].
     */
    val videoRecording = MutableStateFlow<Recording?>(null)

    private var videoStartJob: Job? = null
    private var videoRecordingGeneration = 0L
    private var pendingSlowMotionExit = false

    val isVideoMicButtonEnabled = combine(
        cameraState,
        videoRecording,
        isSlowMotionActive,
    ) { cameraState, videoRecording, isSlowMotionActive ->
        !isSlowMotionActive &&
                (cameraState == CameraState.IDLE || videoRecording?.isAudioSourceConfigured == true)
    }

    /**
     * Video recording duration.
     */
    val videoRecordingDuration = MutableStateFlow(0L)

    /**
     * Video record event.
     */
    val videoRecordEvent = MutableSharedFlow<VideoRecordEvent>()

    // QR

    /**
     * QR result.
     */
    val qrResult = qrImageAnalyzer.qrResult
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
        )

    /**
     * Whether the camera can be flipped.
     */
    val canFlipCamera = combine(
        camerasForCycling,
        cameraState,
    ) { camerasForCycling, cameraState ->
        camerasForCycling.keys.size > 1 && !cameraState.isRecordingVideo
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    /**
     * Island items.
     */
    val islandItems = combine(
        cameraConfiguration,
        videoMicMode,
        batteryIntent,
        thermalStatus,
    ) { cameraConfiguration, videoMicMode, batteryIntent, thermalStatus ->
        buildList {
            when (thermalStatus) {
                ThermalStatus.NONE,
                ThermalStatus.LIGHT -> Unit

                ThermalStatus.MODERATE,
                ThermalStatus.SEVERE -> add(
                    IslandItem.ThermalThrottling(false)
                )

                ThermalStatus.CRITICAL,
                ThermalStatus.EMERGENCY,
                ThermalStatus.SHUTDOWN -> add(
                    IslandItem.ThermalThrottling(true)
                )
            }

            batteryIntent?.let {
                val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)

                val percentage = level.times(100).div(scale)

                if (percentage <= 15) {
                    add(
                        IslandItem.LowBattery(
                            isCharging = it.getIntExtra(
                                BatteryManager.EXTRA_PLUGGED,
                                0,
                            ) != 0,
                        )
                    )
                }

                when (cameraConfiguration) {
                    is CameraConfiguration.Photo -> {
                        when (cameraConfiguration.photoOutputFormat) {
                            PhotoOutputFormat.JPEG -> {}

                            PhotoOutputFormat.JPEG_ULTRA_HDR -> add(
                                IslandItem.PhotoJpegUltraHdr
                            )

                            PhotoOutputFormat.RAW -> add(
                                IslandItem.PhotoRawEnabled(false)
                            )

                            PhotoOutputFormat.RAW_JPEG -> add(
                                IslandItem.PhotoRawEnabled(true)
                            )
                        }
                    }

                    is CameraConfiguration.Video -> {
                        if (!videoMicMode) {
                            add(IslandItem.VideoMicMuted)
                        }
                    }

                    is CameraConfiguration.Qr -> {}
                }
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = listOf(),
        )

    init {
        viewModelScope.launch {
            launch {
                flashMode.collectLatest { flashMode ->
                    cameraController.flashMode = flashMode
                }
            }

            launch {
                combine(
                    exposureCompensationIndex,
                    manualControls,
                ) { exposureCompensationIndex, manualControls ->
                    exposureCompensationIndex.takeIf { manualControls == null }
                }.collectLatest { exposureCompensationIndex ->
                    if (exposureCompensationIndex != null) {
                        cameraController.cameraControl?.setExposureCompensationIndex(
                            exposureCompensationIndex
                        )
                    }
                }
            }

            launch {
                // Track all user preferences that requires a rebind
                combine<Any?, _>(
                    preferencesRepository.photoCaptureMode,
                    preferencesRepository.enableZsl,
                    preferencesRepository.usePhotoJpegUltraHdr,
                    preferencesRepository.enableRawImageCapture,
                    preferencesRepository.disableJpegWithRaw,
                    preferencesRepository.videoStabilization,
                    preferencesRepository.videoMirrorMode,
                    preferencesRepository.edgeMode,
                    preferencesRepository.noiseReductionMode,
                    preferencesRepository.shadingMode,
                    preferencesRepository.colorCorrectionAberrationMode,
                    preferencesRepository.distortionCorrectionMode,
                    preferencesRepository.hotPixelMode,
                ) { }.drop(1).collectLatest {
                    updateConfiguration<CameraConfiguration> { cameraConfiguration ->
                        createInitialCameraConfiguration(
                            camera = cameraConfiguration.camera,
                            cameraMode = cameraConfiguration.cameraMode,
                        )
                    }
                }
            }
        }
    }

    override fun onCleared() {
        isCleared = true
        cancelPendingVideoStart()
        stopVideoRecording()
        slowMotionSession = null
        _slowMotionProfile.value = null
        cameraController.unbind()

        cameraExecutor.shutdown()

        cameraSoundsUtils.release()
    }

    /**
     * Initialize [cameraConfiguration].
     * [initialCameraMode] and [initialCameraFacing] must be initialized.
     */
    suspend fun initializeCameraConfiguration(): Boolean {
        if (_cameraConfiguration.value != null) {
            return true
        }

        val cameraMode = initialCameraMode
        val cameraFacing = initialCameraFacing

        val camera = getSuitableCamera(
            cameraMode = cameraMode,
            cameraFacing = cameraFacing,
        ) ?: return false

        val cameraConfiguration = createInitialCameraConfiguration(
            camera = camera,
            cameraMode = cameraMode,
        )

        publishCameraConfiguration(cameraConfiguration)

        return true
    }

    /**
     * @see CameraRepository.getExtensionEnabledCameraSelector
     */
    fun getExtensionEnabledCameraSelector(
        camera: Camera,
        mode: Int,
    ) = cameraRepository.getExtensionEnabledCameraSelector(camera, mode)

    suspend fun getCameraProvider(): ProcessCameraProvider =
        cameraRepository.getCameraProvider()

    /**
     * Get whether we can restart the camera.
     */
    fun canRestartCamera() = cameraState.value == CameraState.IDLE

    /**
     * Select another camera.
     *
     * @param camera The new camera
     */
    fun selectCamera(
        camera: Camera,
    ): Boolean {
        if (isSlowMotionOwned) {
            requestSlowMotionExit()
            if (isSlowMotionOwned) return false
        }

        return updateConfiguration<CameraConfiguration> { cameraConfiguration ->
            createInitialCameraConfiguration(
                camera = camera,
                cameraMode = cameraConfiguration.cameraMode,
            )
        }
    }

    fun takePhoto() {
        if (cameraState.value != CameraState.IDLE ||
            !_captureRequestReady.value
        ) {
            return
        }

        cameraState.value = CameraState.TAKING_PHOTO

        val photoOutputStream = if (inSingleCaptureMode.value) {
            ByteArrayOutputStream(SINGLE_CAPTURE_PHOTO_BUFFER_INITIAL_SIZE_BYTES)
        } else {
            null
        }

        val imageOutputFormat = cameraController.imageOutputFormat

        val mimeType = when (imageOutputFormat) {
            ImageCapture.OUTPUT_FORMAT_JPEG,
            ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR,
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> "image/jpeg"

            ImageCapture.OUTPUT_FORMAT_RAW -> "image/x-adobe-dng"

            else -> error("Unknown image output format")
        }

        val imageCount = AtomicInteger(
            when (imageOutputFormat) {
                ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> 2
                else -> 1
            }
        )

        // Create output options object which contains file + metadata
        val timestamp = System.currentTimeMillis()
        val outputOptions = StorageUtils.getPhotoMediaStoreOutputOptions(
            applicationContext.contentResolver,
            ImageCapture.Metadata().apply {
                if (!inSingleCaptureMode.value) {
                    location = this@CameraViewModel.location.value
                }
                if (cameraFacing.value == CameraFacing.FRONT) {
                    isReversedHorizontal = preferencesRepository.photoFfcMirror.value
                }
            },
            mimeType,
            timestamp,
            photoOutputStream,
        )

        // Set up image capture listener, which is triggered after photo has
        // been taken
        val onImageSavedCallback = object : ImageCapture.OnImageSavedCallback {
            override fun onCaptureStarted() {
                emitEvent(Event.PhotoCaptureStatus.CaptureStarted)

                cameraSoundsUtils.playShutterClick()
            }

            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                Log.d(
                    LOG_TAG,
                    "Photo capture succeeded: ${output.savedUri} format = ${output.imageFormat}"
                )

                if (!inSingleCaptureMode.value) {
                    output.savedUri?.let {
                        mediaRepository.broadcastNewPicture(it)
                    }
                }

                if (imageCount.decrementAndGet() == 0) {
                    cameraState.value = CameraState.IDLE
                }

                // We only care about JPEG-like formats
                if (imageOutputFormat == ImageCapture.OUTPUT_FORMAT_RAW_JPEG
                    && output.imageFormat in RAW_FORMATS
                ) {
                    return
                }

                emitEvent(
                    Event.PhotoCaptureStatus.ImageSaved(
                        output,
                        photoOutputStream,
                    )
                )
            }

            override fun onError(exc: ImageCaptureException) {
                emitEvent(Event.PhotoCaptureStatus.Error(exc))

                Log.e(LOG_TAG, "Photo capture failed", exc)
                cameraState.value = CameraState.IDLE
            }
        }

        when (imageOutputFormat) {
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> {
                // Create output options object which contains raw file + metadata
                val rawOutputOptions = StorageUtils.getPhotoMediaStoreOutputOptions(
                    applicationContext.contentResolver,
                    ImageCapture.Metadata().apply {
                        if (!inSingleCaptureMode.value) {
                            location = this@CameraViewModel.location.value
                        }
                        if (cameraFacing.value == CameraFacing.FRONT) {
                            isReversedHorizontal = preferencesRepository.photoFfcMirror.value
                        }
                    },
                    "image/x-adobe-dng",
                    timestamp,
                )

                cameraController.takePicture(
                    rawOutputOptions,
                    outputOptions,
                    ContextCompat.getMainExecutor(applicationContext),
                    onImageSavedCallback,
                )
            }

            else -> cameraController.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(applicationContext),
                onImageSavedCallback,
            )
        }
    }

    fun captureVideo() {
        if (cameraState.value != CameraState.IDLE) {
            stopVideoRecording()
            return
        }

        val activeSlowMotionSession = if (_slowMotionEnabled.value) {
            slowMotionSession ?: run {
                onSlowMotionUnavailable()
                return
            }
        } else {
            null
        }

        // Disallow state changes while we are about to prepare for recording video
        cameraState.value = CameraState.PRE_RECORDING_VIDEO

        // Update duration text
        videoRecordingDuration.value = 0L
        isStoppingVideoRecording.value = false
        pendingSlowMotionExit = false

        // Create output options object which contains file + metadata
        val outputOptions = StorageUtils.getVideoMediaStoreOutputOptions(
            applicationContext.contentResolver,
            System.currentTimeMillis(),
            location.value.takeUnless { inSingleCaptureMode.value }
        )

        // Play shutter sound
        val delayTime = if (cameraSoundsUtils.playStartVideoRecording()) 500L else 0L
        val generation = ++videoRecordingGeneration
        videoRecordingIsSlowMotion.value = activeSlowMotionSession != null

        var lifetime: RecordingLifetime? = null
        videoStartJob?.cancel()
        videoStartJob = viewModelScope.launch {
            try {
                delay(delayTime)

                if (generation != videoRecordingGeneration ||
                    cameraState.value != CameraState.PRE_RECORDING_VIDEO
                ) {
                    return@launch
                }
                if (activeSlowMotionSession != null &&
                    activeSlowMotionSession !== slowMotionSession
                ) {
                    return@launch
                }
                if (activeSlowMotionSession == null && _slowMotionEnabled.value) {
                    return@launch
                }

                val newLifetime = RecordingLifetime(
                    generation = generation,
                    isSlowMotion = activeSlowMotionSession != null,
                )
                lifetime = newLifetime
                val recording = if (activeSlowMotionSession != null) {
                    activeSlowMotionSession.prepareRecording(applicationContext, outputOptions)
                        .start(newLifetime.executor) { event ->
                            onVideoRecordEvent(newLifetime, event)
                        }
                } else {
                    cameraController.startRecording(
                        outputOptions,
                        videoAudioConfig,
                        newLifetime.executor,
                    ) { event ->
                        onVideoRecordEvent(newLifetime, event)
                    }
                }

                if (generation != videoRecordingGeneration ||
                    cameraState.value != CameraState.PRE_RECORDING_VIDEO
                ) {
                    recording.stop()
                    return@launch
                }

                videoRecording.value = recording
                videoStartJob = null
            } catch (e: CancellationException) {
                lifetime?.dispose()
                throw e
            } catch (e: Exception) {
                lifetime?.dispose()
                if (generation == videoRecordingGeneration) {
                    videoStartJob = null
                    isStoppingVideoRecording.value = false
                    videoRecordingIsSlowMotion.value = false
                    cameraState.value = CameraState.IDLE
                    if (activeSlowMotionSession != null) {
                        emitEvent(Event.SlowMotionError)
                    } else {
                        Log.e(LOG_TAG, "Video capture failed to start", e)
                    }
                }
            }
        }
    }

    private fun stopVideoRecording() {
        if (isStoppingVideoRecording.value) {
            return
        }
        val recording = videoRecording.value ?: return
        isStoppingVideoRecording.value = true
        recording.stop()
    }

    private fun stopSlowMotionRecordingIfActive() {
        if (!videoRecordingIsSlowMotion.value) {
            return
        }
        stopVideoRecording()
    }

    private fun cancelPendingVideoStart() {
        val job = videoStartJob
        if (job?.isActive == true) {
            job.cancel()
        }
        videoStartJob = null

        if (cameraState.value != CameraState.PRE_RECORDING_VIDEO) {
            return
        }

        if (videoRecording.value != null) {
            stopVideoRecording()
            return
        }

        videoRecordingGeneration++
        cameraState.value = CameraState.IDLE
        videoRecordingDuration.value = 0L
        isStoppingVideoRecording.value = false
        videoRecordingIsSlowMotion.value = false
    }

    private fun onVideoRecordEvent(
        lifetime: RecordingLifetime,
        event: VideoRecordEvent,
    ) {
        lifetime.scope.launch {
            if (lifetime.generation != videoRecordingGeneration) {
                if (event is VideoRecordEvent.Finalize) {
                    handleVideoRecordFinalize(lifetime, event)
                }
                return@launch
            }
            when (event) {
                is VideoRecordEvent.Start -> {
                    if (lifetime.isSlowMotion) {
                        lifetime.startedAtNanos = SystemClock.elapsedRealtimeNanos()
                    }
                    cameraState.value = CameraState.RECORDING_VIDEO
                    videoRecordEvent.emit(event)
                }

                is VideoRecordEvent.Pause -> {
                    cameraState.value = CameraState.RECORDING_VIDEO_PAUSED
                    videoRecordEvent.emit(event)
                }

                is VideoRecordEvent.Resume -> {
                    cameraState.value = CameraState.RECORDING_VIDEO
                    videoRecordEvent.emit(event)
                }

                is VideoRecordEvent.Status -> {
                    videoRecordingDuration.value = if (lifetime.isSlowMotion) {
                        lifetime.startedAtNanos?.let { startedAtNanos ->
                            SystemClock.elapsedRealtimeNanos() - startedAtNanos
                        } ?: 0L
                    } else {
                        event.recordingStats.recordedDurationNanos
                    }
                    videoRecordEvent.emit(event)
                }

                is VideoRecordEvent.Finalize ->
                    handleVideoRecordFinalize(lifetime, event)
            }
        }
    }

    private suspend fun broadcastRecordedVideo(uri: Uri) {
        try {
            withContext(Dispatchers.IO) {
                mediaRepository.broadcastNewVideo(uri)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to broadcast recorded video", e)
        }
    }

    private suspend fun finalizeSlowMotionOutput(
        event: VideoRecordEvent.Finalize,
    ): Uri? {
        val outputUri: Uri? = event.outputResults.outputUri
        if (!event.hasError() && outputUri != null && outputUri != Uri.EMPTY) {
            broadcastRecordedVideo(outputUri)
            return outputUri
        }

        if (outputUri != null && outputUri != Uri.EMPTY) {
            val deleted = withContext(Dispatchers.IO) {
                mediaRepository.deleteMedia(outputUri)
            }
            if (!deleted) {
                Log.w(LOG_TAG, "Unable to delete failed slow-motion output: $outputUri")
            }
        }
        return null
    }

    private suspend fun handleVideoRecordFinalize(
        lifetime: RecordingLifetime,
        event: VideoRecordEvent.Finalize,
    ) {
        if (lifetime.generation == videoRecordingGeneration) {
            isStoppingVideoRecording.value = true
            videoStartJob = null
        }

        try {
            if (lifetime.isSlowMotion) {
                val outputUri = finalizeSlowMotionOutput(event)
                if (lifetime.generation == videoRecordingGeneration) {
                    if (outputUri != null) {
                        Log.d(LOG_TAG, "Slow-motion video capture succeeded: $outputUri")
                        _event.emit(Event.SlowMotionCaptured(outputUri))
                    } else {
                        Log.w(
                            LOG_TAG,
                            "Slow-motion video capture failed: ${event.error}",
                            event.cause,
                        )
                        _event.emit(Event.SlowMotionError)
                    }
                }
            } else {
                if (event.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                    Log.d(
                        LOG_TAG,
                        "Video capture succeeded: ${event.outputResults.outputUri}",
                    )
                    if (!inSingleCaptureMode.value) {
                        broadcastRecordedVideo(event.outputResults.outputUri)
                    }
                }
                if (lifetime.generation == videoRecordingGeneration) {
                    videoRecordEvent.emit(event)
                }
            }
        } finally {
            try {
                if (!isCleared && lifetime.generation == videoRecordingGeneration) {
                    cameraSoundsUtils.playStopVideoRecording()
                }
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to play stop video sound", e)
            }
            try {
                if (lifetime.generation == videoRecordingGeneration) {
                    cameraState.value = CameraState.IDLE
                    videoRecording.value = null
                    videoRecordingIsSlowMotion.value = false
                    if (lifetime.isSlowMotion) {
                        videoRecordingDuration.value = 0L
                    }
                    if (pendingSlowMotionExit) {
                        pendingSlowMotionExit = false
                        _slowMotionEnabled.value = false
                    }
                    isStoppingVideoRecording.value = false
                }
            } finally {
                lifetime.dispose()
            }
        }
    }

    fun enterSlowMotion(allowUnlockedOrdinaryLaunch: Boolean): Boolean {
        if (!allowUnlockedOrdinaryLaunch ||
            inSingleCaptureMode.value ||
            cameraState.value != CameraState.IDLE ||
            !_captureRequestReady.value ||
            isSlowMotionOwned
        ) {
            return false
        }

        val configuration = _cameraConfiguration.value as? CameraConfiguration.Video
            ?: return false

        if (configuration.extensionMode != ExtensionMode.NONE ||
            configuration.camera.slowMotionProfiles.isEmpty()
        ) {
            return false
        }

        forceTorch.value = false
        videoRecordingDuration.value = 0L
        _slowMotionEnabled.value = true
        return true
    }

    fun requestSlowMotionExit() {
        if (!_slowMotionEnabled.value || pendingSlowMotionExit) {
            return
        }

        if (videoRecording.value != null) {
            pendingSlowMotionExit = true
            stopVideoRecording()
            return
        }

        if (cameraState.value == CameraState.PRE_RECORDING_VIDEO) {
            cancelPendingVideoStart()
        }
        _slowMotionEnabled.value = false
    }

    fun interruptSlowMotion() {
        if (!_slowMotionEnabled.value && !videoRecordingIsSlowMotion.value) {
            return
        }

        cancelPendingVideoStart()
        stopSlowMotionRecordingIfActive()
        pendingSlowMotionExit = false
        _slowMotionEnabled.value = false
    }

    fun onSlowMotionUnavailable() {
        cancelPendingVideoStart()
        stopSlowMotionRecordingIfActive()
        pendingSlowMotionExit = false
        if (_slowMotionEnabled.value) {
            _slowMotionEnabled.value = false
            emitEvent(Event.SlowMotionError)
        }
    }

    fun onSlowMotionSessionBound(session: SlowMotionSession): Boolean {
        if (!_slowMotionEnabled.value) {
            return false
        }
        slowMotionSession = session
        _slowMotionProfile.value = session.profile
        return true
    }

    fun onSlowMotionSessionReleased(session: SlowMotionSession) {
        if (slowMotionSession !== session) {
            return
        }
        slowMotionSession = null
        _slowMotionProfile.value = null
        cancelPendingVideoStart()
        stopSlowMotionRecordingIfActive()
    }

    fun onVideoRecordingStateButtonPress() {
        if (isSlowMotionOwned || isStoppingVideoRecording.value) {
            return
        }
        when (cameraState.value) {
            CameraState.RECORDING_VIDEO -> videoRecording.value?.pause()
            CameraState.RECORDING_VIDEO_PAUSED -> videoRecording.value?.resume()
            else -> error(
                "videoRecordingStateButton clicked while in invalid state: ${cameraState.value}"
            )
        }
    }

    /**
     * Flip the camera.
     */
    fun flipCamera(): Boolean {
        if (isSlowMotionOwned) {
            requestSlowMotionExit()
            if (isSlowMotionOwned) return false
        }

        return updateConfiguration<CameraConfiguration> { cameraConfiguration ->
            val cameraForCycling = camerasForCycling.value

            val cameraFacing = cameraForCycling.keys.sortedWith(
                cameraFacingComparator
            ).next(cameraConfiguration.camera.cameraFacing) ?: error("No camera available")

            val camera = when (cameraFacing) {
                CameraFacing.UNKNOWN -> null
                CameraFacing.FRONT -> cameraRepository.mainFrontCamera
                CameraFacing.BACK -> cameraRepository.mainBackCamera
                CameraFacing.EXTERNAL -> null
            } ?: cameraForCycling[cameraFacing]?.firstOrNull() ?: error(
                "Camera with facing $cameraFacing not available"
            )

            preferencesRepository.lastCameraFacing.value = camera.cameraFacing

            emitEvent(Event.FlipCameraAnimation)

            createInitialCameraConfiguration(
                camera = camera,
                cameraMode = cameraConfiguration.cameraMode,
            )
        }
    }

    fun setCameraMode(
        cameraMode: CameraMode,
    ) = viewModelScope.launch {
        if (isSlowMotionOwned) {
            return@launch
        }
        updateConfiguration<CameraConfiguration> { cameraConfiguration ->
            if (cameraConfiguration.cameraMode == cameraMode) {
                return@updateConfiguration cameraConfiguration
            }

            val camera = cameraConfiguration.camera.takeIf {
                it.supportsCameraMode(cameraMode)
            } ?: getSuitableCamera(
                cameraMode,
                cameraConfiguration.camera.cameraFacing,
            ) ?: run {
                Log.e(LOG_TAG, "No camera supports the requested camera mode $cameraMode")
                return@updateConfiguration cameraConfiguration
            }

            preferencesRepository.lastCameraMode.value = cameraMode

            createInitialCameraConfiguration(
                camera = camera,
                cameraMode = cameraMode,
            )
        }
    }

    /**
     * Switch to the previous camera mode.
     */
    fun previousCameraMode() {
        if (isSlowMotionOwned) return
        cameraMode.value.previous()?.let { setCameraMode(it) }
    }

    /**
     * Switch to the next camera mode.
     */
    fun nextCameraMode() {
        if (isSlowMotionOwned) return
        cameraMode.value.next()?.let { setCameraMode(it) }
    }

    /**
     * Cycle flash mode
     *
     * @param forceTorch Whether force torch mode should be toggled
     * @return true if the flash mode was changed, false otherwise
     */
    fun cycleFlashMode(forceTorch: Boolean): Boolean {
        if (isSlowMotionOwned || _manualControls.value != null) {
            return false
        }

        val cameraConfiguration = _cameraConfiguration.value ?: return false

        // Long-press is supported only on photo mode and if torch mode is available
        val forceTorchAvailable = cameraConfiguration.cameraMode == CameraMode.PHOTO
                && cameraConfiguration.camera.supportedFlashModes.contains(FlashMode.TORCH)
        if (forceTorch && !forceTorchAvailable) {
            this.forceTorch.value = false

            return false
        }

        when (forceTorch) {
            true -> {
                this.forceTorch.value = this.forceTorch.value.not()
            }

            else -> when (this.forceTorch.value) {
                true -> {
                    // Just disable torch mode
                    this.forceTorch.value = false
                }

                false -> supportedFlashModes.value.toList().next(flashMode.value)?.let {
                    when (cameraConfiguration.cameraMode) {
                        CameraMode.PHOTO -> preferencesRepository.photoFlashMode.value = it
                        CameraMode.VIDEO -> preferencesRepository.videoFlashMode.value = it
                        CameraMode.QR -> qrFlashMode.value = it
                    }
                }
            }
        }

        // Check if we should show the force torch suggestion
        if (!preferencesRepository.forceTorchHelpShown.value) {
            if (forceTorch) {
                // The user figured it out by themself
                preferencesRepository.forceTorchHelpShown.value = true
            } else {
                emitEvent(Event.ShowForceTorchHelp)
            }
        }

        return true
    }

    /**
     * Set whether the force torch help has been shown.
     */
    fun setForceModeHelpShown(forceTorchHelpShown: Boolean) {
        preferencesRepository.forceTorchHelpShown.value = forceTorchHelpShown
    }

    /**
     * Cycle to the next grid mode.
     */
    fun cycleGridMode() {
        gridMode.value.next()?.let {
            preferencesRepository.lastGridMode.value = it
        }
    }

    /**
     * Toggle the timer mode.
     */
    fun toggleTimerMode() {
        if (isSlowMotionOwned) {
            return
        }
        timerMode.value.next()?.let {
            preferencesRepository.timerMode.value = it
        }
    }

    /**
     * Cycle the extension mode.
     */
    fun cycleExtensionMode(): Boolean {
        if (_manualControls.value != null) {
            return false
        }

        return updateConfiguration<CameraConfiguration.Photo> { cameraConfiguration ->
            val supportedExtensionModes = cameraConfiguration.camera.supportedExtensionModes
            val extensionMode = supportedExtensionModes.toList().sorted().next(
                cameraConfiguration.extensionMode
            ) ?: error("No extension mode supported by the camera")

            preferencesRepository.photoEffect.value = extensionMode

            cameraConfiguration.copy(
                extensionMode = extensionMode,
            )
        }
    }

    /**
     * Cycle the photo aspect ratio.
     */
    fun cyclePhotoAspectRatio() =
        updateConfiguration<CameraConfiguration.Photo> { cameraConfiguration ->
            val newAspectRatio = when (cameraConfiguration.photoAspectRatio) {
                AspectRatio.RATIO_4_3 -> AspectRatio.RATIO_16_9
                AspectRatio.RATIO_16_9 -> AspectRatio.RATIO_4_3
                else -> AspectRatio.RATIO_4_3
            }

            preferencesRepository.photoAspectRatio.value = newAspectRatio

            cameraConfiguration.copy(
                photoAspectRatio = newAspectRatio,
            )
        }

    /**
     * Cycle the video quality.
     */
    fun cycleVideoQuality() =
        updateConfiguration<CameraConfiguration.Video> { cameraConfiguration ->
            val videoQuality =
                cameraConfiguration.camera.supportedVideoQualities.keys.toList()
                    .sortedWith { a, b ->
                        listOf(Quality.SD, Quality.HD, Quality.FHD, Quality.QHD, Quality.UHD).let {
                            it.indexOf(a) - it.indexOf(b)
                        }
                    }.next(cameraConfiguration.videoQuality) ?: error(
                    "No video quality supported by the camera"
                )

            val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                videoQuality
            ] ?: error("Video quality not supported")

            val videoFrameRate = cameraConfiguration.videoFrameRate.takeIf {
                videoQualityInfo.supportedFrameRates.contains(it)
            } ?: videoQualityInfo.supportedFrameRates.firstOrNull()

            val videoDynamicRange = cameraConfiguration.videoDynamicRange.takeIf {
                videoQualityInfo.supportedDynamicRanges.contains(it)
            } ?: videoQualityInfo.supportedDynamicRanges.firstOrNull() ?: error(
                "No video dynamic range supported by the camera"
            )

            preferencesRepository.videoQuality.value = videoQuality

            cameraConfiguration.copy(
                videoQuality = videoQuality,
                videoFrameRate = videoFrameRate,
                videoDynamicRange = videoDynamicRange,
            )
        }

    /**
     * Cycle the video frame rate.
     */
    fun cycleVideoFrameRate() =
        updateConfiguration<CameraConfiguration.Video> { cameraConfiguration ->
            val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                cameraConfiguration.videoQuality
            ] ?: error(
                "Camera ${cameraConfiguration.camera.cameraId} does not support video quality ${cameraConfiguration.videoQuality}"
            )

            val videoFrameRate = videoQualityInfo.supportedFrameRates.toList().sorted().next(
                cameraConfiguration.videoFrameRate
            )

            preferencesRepository.videoFrameRate.value = videoFrameRate

            cameraConfiguration.copy(
                videoFrameRate = videoFrameRate,
            )
        }

    /**
     * Cycle the video dynamic range.
     */
    fun cycleVideoDynamicRange() =
        updateConfiguration<CameraConfiguration.Video> { cameraConfiguration ->
            val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                cameraConfiguration.videoQuality
            ] ?: error(
                "Camera ${cameraConfiguration.camera.cameraId} does not support video quality ${cameraConfiguration.videoQuality}"
            )

            val videoDynamicRange = videoQualityInfo.supportedDynamicRanges.toList().next(
                cameraConfiguration.videoDynamicRange
            ) ?: error("No video dynamic range supported by the camera")

            preferencesRepository.videoDynamicRange.value = videoDynamicRange

            cameraConfiguration.copy(
                videoDynamicRange = videoDynamicRange,
            )
        }

    /**
     * Toggle the video microphone status.
     */
    fun toggleVideoMicrophoneEnabled() = setVideoMicrophoneEnabled(!videoMicMode.value)

    /**
     * Set whether the video microphone is enabled.
     *
     * @param videoMicrophoneEnabled Whether the video microphone should be enabled
     */
    @Suppress("MissingPermission")
    fun setVideoMicrophoneEnabled(videoMicrophoneEnabled: Boolean) {
        if (isSlowMotionOwned || isStoppingVideoRecording.value) {
            return
        }
        videoAudioConfig = when (videoMicrophoneEnabled) {
            true -> AudioConfig.create(true)
            false -> AudioConfig.AUDIO_DISABLED
        }

        videoRecording.value?.mute(!videoMicrophoneEnabled)

        this.videoMicMode.value = videoMicrophoneEnabled

        preferencesRepository.videoMicMode.value = videoMicrophoneEnabled
    }

    /**
     * Set the desired exposure compensation range.
     *
     * @param exposureCompensationLevel A value between 0 and 1, with 0.5 being 0 EV
     */
    fun setExposureCompensationLevel(exposureCompensationLevel: Float) {
        require(exposureCompensationLevel in 0f..1f) {
            "Exposure compensation level must be between 0 and 1, got $exposureCompensationLevel"
        }

        this.exposureCompensationLevel.value = exposureCompensationLevel
    }

    fun setManualControls(controls: ManualControls?): Boolean {
        if (cameraState.value != CameraState.IDLE || !_captureRequestReady.value) {
            return false
        }

        val configuration = _cameraConfiguration.value ?: return false

        if (controls != null) {
            val limits = manualLimits(configuration) ?: return false

            if (!limits.contains(controls)) {
                return false
            }
        }

        if (_manualControls.value == controls) {
            return true
        }

        if (controls != null) {
            forceTorch.value = false
            cameraController.flashMode = FlashMode.OFF
        }

        if (captureRequestSession.setManualControls(controls)) {
            syncCaptureRequestSession()
        }
        return true
    }

    fun beginCameraBinding(configuration: CameraConfiguration): Long? {
        val bindingRevision = captureRequestSession.beginBinding(configuration)
        if (bindingRevision != null) {
            syncCaptureRequestSession()
        }
        return bindingRevision
    }

    fun endCameraBinding(bindingRevision: Long) {
        if (captureRequestSession.endBinding(bindingRevision)) {
            syncCaptureRequestSession()
        }
    }

    fun isCurrentCaptureRequestState(
        bindingRevision: Long,
        state: CaptureRequestSession.State<CameraConfiguration, ManualControls>,
        configuration: CameraConfiguration,
    ): Boolean = captureRequestSession.isCurrentRequestState(
        bindingRevision,
        state,
        configuration,
    )

    suspend fun <T> runCameraBinding(
        bindingRevision: Long,
        block: suspend () -> T,
    ): CaptureRequestSession.BindingResult<T> {
        val result = captureRequestSession.runBinding(
            bindingRevision = bindingRevision,
            block = block,
        )
        syncCaptureRequestSession()
        return result
    }

    fun onCameraBindingFailed(bindingRevision: Long) {
        if (captureRequestSession.onBindingFailed(bindingRevision) != null) {
            syncCaptureRequestSession()
        }
    }

    fun onCaptureRequestApplied(revision: Long) {
        if (captureRequestSession.onRequestApplied(revision)) {
            syncCaptureRequestSession()
        }
    }

    fun onCaptureRequestFailed(revision: Long) {
        if (captureRequestSession.onRequestFailed(revision) != null) {
            syncCaptureRequestSession()
        }
    }

    /**
     * Apply the specified zoom smoothly. The value will be automatically clamped
     * between min and max.
     * @param zoomRatio The zoom ratio to apply
     */
    fun smoothZoom(zoomRatio: Float) {
        if (isSlowMotionOwned) {
            return
        }

        val acquired = zoomGestureMutex.tryLock()
        if (!acquired) {
            return
        }

        val zoomState = zoomState.value ?: return

        ValueAnimator.ofFloat(
            zoomState.zoomRatio,
            zoomRatio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        ).apply {
            addUpdateListener {
                cameraController.setZoomRatio(it.animatedValue as Float)
            }
            addListener(
                onEnd = {
                    zoomGestureMutex.unlock()
                }
            )
        }.start()
    }

    /**
     * Reset the zoom to 1.0x (value relative to the lens, not of the FOV).
     */
    fun resetZoom() = smoothZoom(1f)

    /**
     * Zoom in by a power of 2.
     */
    fun zoomIn() = zoomState.value?.zoomRatio?.let {
        smoothZoom(it.nextPowerOfTwo())
    }

    /**
     * Zoom out by a power of 2.
     */
    fun zoomOut() = zoomState.value?.zoomRatio?.let {
        smoothZoom(it.previousPowerOfTwo())
    }

    fun setSaveLocation(saveLocation: Boolean?) {
        preferencesRepository.saveLocation.value = saveLocation
    }

    fun onQrDialogDismissed() {
        qrImageAnalyzer.dismissResult()
    }

    fun getHardwareKeyAction(
        hardwareKey: HardwareKey,
    ) = preferencesRepository.hardwareKeyActionPreferences[
        hardwareKey
    ]?.value ?: hardwareKey.defaultAction

    fun getHardwareKeyInvert(
        hardwareKey: HardwareKey,
    ) = hardwareKey.isTwoWayKey && preferencesRepository.hardwareKeyInvertPreferences[
        hardwareKey
    ]?.value ?: false

    fun fileExists(uri: Uri) = mediaRepository.fileExists(uri)

    /**
     * Get whether or not any camera currently supports video mode.
     */
    suspend fun isVideoRecordingAvailable() = cameraRepository.cameras.first().any {
        it.supportsCameraMode(CameraMode.VIDEO)
    }

    /**
     * Emit a new event to let the activity handle it.
     */
    private fun emitEvent(event: Event) = viewModelScope.launch {
        _event.emit(event)
    }

    /**
     * Get a suitable [Camera] for the provided [CameraFacing] and the current [CameraMode].
     *
     * @param cameraMode The requested [CameraMode]
     * @param cameraFacing The requested [CameraFacing]
     * @return A [Camera] that is compatible with the provided configuration or null
     */
    private suspend fun getSuitableCamera(
        cameraMode: CameraMode,
        cameraFacing: CameraFacing,
    ): Camera? {
        val compatibleCameras = cameraRepository.cameras.first()
            .filter { camera ->
                camera.supportsCameraMode(cameraMode)
            }

        return compatibleCameras.firstOrNull { camera ->
            camera.cameraFacing == cameraFacing
        } ?: compatibleCameras.firstOrNull()
    }

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun manualLimits(
        configuration: CameraConfiguration?,
    ): ManualControls.Limits? {
        val photo = configuration as? CameraConfiguration.Photo
            ?: return null

        if (inSingleCaptureMode.value ||
            photo.extensionMode != ExtensionMode.NONE ||
            photo.photoOutputFormat != PhotoOutputFormat.JPEG ||
            photo.photoCaptureMode == ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
        ) {
            return null
        }

        if (photo.camera.cameraFacing != CameraFacing.BACK &&
            photo.camera.cameraFacing != CameraFacing.FRONT
        ) {
            return null
        }

        val exposure = photo.camera.manualExposureLimits
        val whiteBalances = photo.camera.supportedWhiteBalances
        val focus = photo.camera.manualFocusLimits

        if (exposure == null && whiteBalances.isEmpty() && focus == null) {
            return null
        }

        return ManualControls.Limits(
            exposure = exposure,
            whiteBalances = whiteBalances,
            focus = focus,
        )
    }

    private fun publishCameraConfiguration(
        configuration: CameraConfiguration,
    ) {
        if (!captureRequestSession.publishConfiguration(configuration)) {
            return
        }

        _cameraConfiguration.value = configuration
        syncCaptureRequestSession()
    }

    private fun isTapToFocusAvailable(): Boolean {
        val session = captureRequestSession
        if (session.manualControls?.focusDistance != null) {
            return false
        }

        return session.configuration !is CameraConfiguration.Photo ||
                session.requestReady
    }

    private fun syncCaptureRequestSession() {
        val tapToFocusAvailable = isTapToFocusAvailable()

        if (cameraController.isTapToFocusEnabled != tapToFocusAvailable) {
            cameraController.isTapToFocusEnabled = tapToFocusAvailable
        }

        _manualControls.value = captureRequestSession.manualControls
        _captureRequestReady.value = captureRequestSession.requestReady
        _captureRequestState.value = captureRequestSession.requestState
    }

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun createInitialCameraConfiguration(
        camera: Camera,
        cameraMode: CameraMode,
    ) = when (cameraMode) {
        CameraMode.PHOTO -> {
            // Enable ZSL when requested by the user and supported by the camera
            val photoCaptureMode = when (
                val photoCaptureMode = preferencesRepository.photoCaptureMode.value
            ) {
                ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY -> when (
                    preferencesRepository.enableZsl.value && camera.supportsZsl
                ) {
                    true -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                    false -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                }

                else -> photoCaptureMode
            }

            val usePhotoJpegUltraHdr = preferencesRepository.usePhotoJpegUltraHdr.value
            val enableRawImageCapture = preferencesRepository.enableRawImageCapture.value
            val disableJpegWithRaw = preferencesRepository.disableJpegWithRaw.value
            val photoOutputFormat = when {
                inSingleCaptureMode.value -> PhotoOutputFormat.JPEG

                enableRawImageCapture
                        && disableJpegWithRaw
                        && camera.supportedPhotoOutputFormats.contains(
                    PhotoOutputFormat.RAW
                ) -> PhotoOutputFormat.RAW

                enableRawImageCapture && camera.supportedPhotoOutputFormats.contains(
                    PhotoOutputFormat.RAW_JPEG
                ) -> PhotoOutputFormat.RAW_JPEG

                usePhotoJpegUltraHdr && camera.supportedPhotoOutputFormats.contains(
                    PhotoOutputFormat.JPEG_ULTRA_HDR
                ) -> PhotoOutputFormat.JPEG_ULTRA_HDR

                else -> PhotoOutputFormat.JPEG
            }

            CameraConfiguration.Photo(
                camera = camera,
                extensionMode = preferencesRepository.photoEffect.value,
                camera2Options = buildPhotoCamera2Options(camera, photoCaptureMode),
                photoCaptureMode = photoCaptureMode,
                photoAspectRatio = preferencesRepository.photoAspectRatio.value,
                enableHighResolution = overlaysRepository.enableHighResolution,
                photoOutputFormat = photoOutputFormat,
            )
        }

        CameraMode.VIDEO -> {
            val videoQuality = preferencesRepository.videoQuality.value.takeIf {
                camera.supportedVideoQualities.contains(it)
            } ?: camera.supportedVideoQualities.keys.firstOrNull() ?: error(
                "Camera ${camera.cameraId} does not support any video quality"
            )

            val videoQualityInfo = camera.supportedVideoQualities[videoQuality] ?: error(
                "Camera ${camera.cameraId} does not support video quality $videoQuality"
            )

            val videoFrameRate = preferencesRepository.videoFrameRate.value.takeIf {
                videoQualityInfo.supportedFrameRates.contains(it)
            } ?: videoQualityInfo.supportedFrameRates.firstOrNull()

            val videoDynamicRange = preferencesRepository.videoDynamicRange.value.takeIf {
                videoQualityInfo.supportedDynamicRanges.contains(it)
            } ?: videoQualityInfo.supportedDynamicRanges.firstOrNull() ?: error(
                "No video dynamic range supported by the camera"
            )

            CameraConfiguration.Video(
                camera = camera,
                camera2Options = buildVideoCamera2Options(camera),
                videoQuality = videoQuality,
                videoFrameRate = videoFrameRate,
                videoDynamicRange = videoDynamicRange,
                videoMirrorMode = preferencesRepository.videoMirrorMode.value,
                enableVideoStabilization = preferencesRepository.videoStabilization.value,
            )
        }

        CameraMode.QR -> CameraConfiguration.Qr(
            camera = camera,
        )
    }

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun buildPhotoCamera2Options(
        camera: Camera,
        photoCaptureMode: Int,
    ) = CameraConfiguration.Camera2Options(
        edgeMode = preferencesRepository.edgeMode.value?.takeIf {
            camera.supportedEdgeModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    EdgeMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        noiseReductionMode = preferencesRepository.noiseReductionMode.value?.takeIf {
            camera.supportedNoiseReductionModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    NoiseReductionMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        shadingMode = preferencesRepository.shadingMode.value?.takeIf {
            camera.supportedShadingModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    ShadingMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        colorCorrectionAberrationMode = preferencesRepository.colorCorrectionAberrationMode.value?.takeIf {
            camera.supportedColorCorrectionAberrationModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    ColorCorrectionAberrationMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        distortionCorrectionMode = preferencesRepository.distortionCorrectionMode.value?.takeIf {
            camera.supportedDistortionCorrectionModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    DistortionCorrectionMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
        hotPixelMode = preferencesRepository.hotPixelMode.value?.takeIf {
            camera.supportedHotPixelModes.contains(it) && when (
                photoCaptureMode
            ) {
                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG ->
                    HotPixelMode.ALLOWED_MODES_ON_ZSL.contains(it)

                else -> true
            }
        },
    )

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun buildVideoCamera2Options(
        camera: Camera,
    ) = CameraConfiguration.Camera2Options(
        edgeMode = preferencesRepository.edgeMode.value?.takeIf {
            camera.supportedEdgeModes.contains(it)
                    && EdgeMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        noiseReductionMode = preferencesRepository.noiseReductionMode.value?.takeIf {
            camera.supportedNoiseReductionModes.contains(it)
                    && NoiseReductionMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        shadingMode = preferencesRepository.shadingMode.value?.takeIf {
            camera.supportedShadingModes.contains(it)
                    && ShadingMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        colorCorrectionAberrationMode = preferencesRepository.colorCorrectionAberrationMode.value?.takeIf {
            camera.supportedColorCorrectionAberrationModes.contains(it)
                    && ColorCorrectionAberrationMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        distortionCorrectionMode = preferencesRepository.distortionCorrectionMode.value?.takeIf {
            camera.supportedDistortionCorrectionModes.contains(it)
                    && DistortionCorrectionMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
        hotPixelMode = preferencesRepository.hotPixelMode.value?.takeIf {
            camera.supportedHotPixelModes.contains(it)
                    && HotPixelMode.ALLOWED_MODES_ON_VIDEO_MODE.contains(it)
        },
    )

    /**
     * Reconfigure the camera session. This helper method will also handle concurrency.
     *
     * @param block A block that will be executed with the current [CameraConfiguration] and should
     *   return a new one.
     */
    private inline fun <reified T : CameraConfiguration> updateConfiguration(
        block: (T) -> CameraConfiguration,
    ): Boolean {
        if (isSlowMotionOwned || !canRestartCamera()) {
            return false
        }

        if (!rebindMutex.tryLock()) {
            return false
        }

        return try {
            val currentCameraConfiguration = _cameraConfiguration.value ?: error(
                "Camera configuration is null"
            )

            T::class.safeCast(currentCameraConfiguration)?.let {
                val newCameraConfiguration = block(it)

                publishCameraConfiguration(newCameraConfiguration)

                true
            } ?: false
        } finally {
            rebindMutex.unlock()
        }
    }

    private class RecordingLifetime(
        val generation: Long,
        val isSlowMotion: Boolean,
    ) {
        var startedAtNanos: Long? = null
        val executor: ExecutorService = Executors.newSingleThreadExecutor()
        val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        fun dispose() {
            scope.cancel()
            executor.shutdown()
        }
    }

    companion object {
        private val LOG_TAG = CameraViewModel::class.simpleName!!

        private const val SINGLE_CAPTURE_PHOTO_BUFFER_INITIAL_SIZE_BYTES = 8 * 1024 * 1024 // 8 MiB

        private val cameraFacingComparator = Comparator.comparingInt<CameraFacing> {
            when (it) {
                CameraFacing.UNKNOWN -> 3
                CameraFacing.FRONT -> 1
                CameraFacing.BACK -> 0
                CameraFacing.EXTERNAL -> 2
            }
        }

        private val RAW_FORMATS = listOf(
            ImageFormat.RAW10,
            ImageFormat.RAW12,
            ImageFormat.RAW_SENSOR,
            ImageFormat.RAW_PRIVATE,
        )
    }
}
