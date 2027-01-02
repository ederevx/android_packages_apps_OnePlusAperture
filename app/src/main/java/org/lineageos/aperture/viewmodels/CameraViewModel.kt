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
import android.hardware.camera2.CameraManager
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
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
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import org.lineageos.aperture.models.FlashRouting
import org.lineageos.aperture.models.GridMode
import org.lineageos.aperture.models.HardwareKey
import org.lineageos.aperture.models.HotPixelMode
import org.lineageos.aperture.models.IslandItem
import org.lineageos.aperture.models.ManualControlPresets
import org.lineageos.aperture.models.ManualControls
import org.lineageos.aperture.models.ManualExposurePolicy
import org.lineageos.aperture.models.ManualPhotoOwnership
import org.lineageos.aperture.models.NoiseReductionMode
import org.lineageos.aperture.models.PhotoCapabilityPolicy
import org.lineageos.aperture.models.PhotoHdrReadinessPolicy
import org.lineageos.aperture.models.VendorHdrCapability
import org.lineageos.aperture.models.PhotoOutputFormat
import org.lineageos.aperture.models.PreferenceReconciliationPolicy
import org.lineageos.aperture.models.PreferenceToggleGuard
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ShadingMode
import org.lineageos.aperture.models.SlowMotionOptions
import org.lineageos.aperture.models.SlowMotionProfile
import org.lineageos.aperture.models.ThermalStatus
import org.lineageos.aperture.models.TimerMode
import org.lineageos.aperture.models.VendorVideoHdrPolicy
import org.lineageos.aperture.models.VideoDynamicRange
import org.lineageos.aperture.qr.QrImageAnalyzer
import org.lineageos.aperture.repositories.CameraRepository
import org.lineageos.aperture.utils.AndroidVendorHdrCapabilityRepository
import org.lineageos.aperture.utils.CameraSoundsUtils
import org.lineageos.aperture.utils.HdrBracketCaptureSession
import org.lineageos.aperture.utils.HdrCaptureController
import org.lineageos.aperture.utils.HdrCaptureHandler
import org.lineageos.aperture.utils.HdrCaptureRequest
import org.lineageos.aperture.utils.HdrProcessingCoordinator
import org.lineageos.aperture.utils.HdrProcessingResult
import org.lineageos.aperture.utils.HdrSaveMetadata
import org.lineageos.aperture.utils.VendorHdrCapabilityRepository
import org.lineageos.aperture.utils.ManualPhotoCaptureHandler
import org.lineageos.opcamera.client.HdrProcessingRequestBuilder
import org.lineageos.opcamera.processing.ProcessingMetadata
import org.lineageos.aperture.utils.ManualPhotoRequest
import org.lineageos.aperture.utils.SlowMotionSession
import org.lineageos.aperture.utils.StorageUtils
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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

    /**
     * Handler that owns the dedicated still-capture session for long manual exposures.
     */
    internal var manualPhotoCaptureHandler: ManualPhotoCaptureHandler? = null

    /**
     * Whether a dedicated manual still session currently owns the camera.
     */
    private val manualPhotoOwnership = ManualPhotoOwnership()

    /** Vendor HDR readiness reported by OpCameraProcessor; null means unavailable. */
    private val vendorHdrCapability = MutableStateFlow<VendorHdrCapability?>(null)

    private val cameraManager =
        applicationContext.getSystemService(CameraManager::class.java)

    internal var hdrPhotoCaptureHandler: HdrCaptureHandler? = null

    private val vendorHdrCapabilityRepository: VendorHdrCapabilityRepository =
        AndroidVendorHdrCapabilityRepository(applicationContext)
    private var hdrCapabilityGeneration = 0L
    private var hdrCapabilityJob: Job? = null

    private val hdrCaptureController = HdrCaptureController(viewModelScope) { plan ->
        HdrBracketCaptureSession(
            cameraManager,
            plan.cameraId.toString(),
            null,
            plan,
        )
    }
    internal val hdrCaptureUiState = hdrCaptureController.uiState

    private val hdrProcessingCoordinator =
        HdrProcessingCoordinator.getInstance(applicationContext)
    internal val hdrProcessingUiState = hdrProcessingCoordinator.state

    private var activeHdrRequestId = 0L
    private var hdrCaptureActive = false
    private val hdrRequestCounter = AtomicLong(1L)

    private val _slowMotionProfile = MutableStateFlow<SlowMotionProfile?>(null)
    val slowMotionProfile = _slowMotionProfile.asStateFlow()

    private val _slowMotionBindingRevision = MutableStateFlow<Long?>(null)
    private var slowMotionBindingRevision: Long?
        get() = _slowMotionBindingRevision.value
        set(value) {
            _slowMotionBindingRevision.value = value
        }

    private val videoRecordingIsSlowMotion = MutableStateFlow(false)
    private val isStoppingVideoRecording = MutableStateFlow(false)

    private val isSlowMotionSelected: Boolean
        get() = _cameraConfiguration.value?.cameraMode == CameraMode.SLOW_MOTION

    val isSlowMotionOwned: Boolean
        get() = isSlowMotionSelected || videoRecordingIsSlowMotion.value

    private val _slowMotionSession = MutableStateFlow<SlowMotionSession?>(null)
    private var slowMotionSession: SlowMotionSession?
        get() = _slowMotionSession.value
        set(value) {
            _slowMotionSession.value = value
        }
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

    /**
     * Guards toolbar preference toggles that are waiting for their configuration rebuild.
     */
    private val preferenceToggleGuard = PreferenceToggleGuard()

    private val _cameraConfiguration = MutableStateFlow<CameraConfiguration?>(null)
    val cameraConfiguration = _cameraConfiguration
        .filterNotNull()
        .shareIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            replay = 1,
        )

    val isSlowMotionActive = combine(
        cameraConfiguration,
        videoRecordingIsSlowMotion,
    ) { configuration, recording ->
        configuration.cameraMode == CameraMode.SLOW_MOTION || recording
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false,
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

    private val currentSlowMotionSessionFlow = combine(
        cameraConfiguration,
        _slowMotionSession,
        _slowMotionBindingRevision,
        captureRequestState,
    ) { configuration, session, revision, requestState ->
        matchingSlowMotionSession(configuration, session, revision, requestState)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = null,
        )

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

    private val slowMotionLaunchAllowed = MutableStateFlow(false)

    private var modeSelectionJob: Job? = null
    private var modeSelectionGeneration = 0L

    data class ModeSelection(
        val generation: Long,
        val requested: CameraMode?,
    )

    private val _modeSelection = MutableStateFlow(ModeSelection(0L, null))
    val modeSelection = _modeSelection.asStateFlow()

    private data class FlashTarget(
        val flashMode: FlashMode,
        val mode: CameraMode,
        val session: SlowMotionSession?,
        val recordingSlowMotion: Boolean,
    )

    private data class PreparedMode(
        val camera: Camera,
    )

    private data class PreparedModeSnapshot(
        val source: CameraConfiguration,
        val cameras: List<Camera>,
        val modes: List<CameraMode>,
        val entries: Map<CameraMode, PreparedMode>,
    )

    private data class PrefetchInput(
        val source: CameraConfiguration,
        val cameras: List<Camera>,
        val modes: List<CameraMode>,
        val eligible: Boolean,
    )

    private var preparedModeSnapshot: PreparedModeSnapshot? = null

    val availableCameraModes = combine(
        cameraRepository.cameras,
        inSingleCaptureMode,
        slowMotionLaunchAllowed,
    ) { cameras, singleCapture, allowSlowMotion ->
        CameraMode.entries.filter { mode ->
            when {
                singleCapture && (
                    mode == CameraMode.PRO ||
                        mode == CameraMode.SLOW_MOTION
                ) -> false

                mode == CameraMode.SLOW_MOTION && !allowSlowMotion -> false

                else -> cameras.any { it.supportsCameraMode(mode) }
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            emptyList(),
        )

    fun setSlowMotionLaunchAllowed(allowed: Boolean) {
        slowMotionLaunchAllowed.value = allowed
    }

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
    ) { cameraConfiguration, photoFlashMode, videoFlashMode, qrFlashMode ->
        when (cameraConfiguration.cameraMode) {
            CameraMode.PRO,
            CameraMode.PHOTO -> photoFlashMode
            CameraMode.VIDEO,
            CameraMode.SLOW_MOTION -> videoFlashMode
            CameraMode.QR -> qrFlashMode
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
    private val slowMotionTorchFailed = MutableStateFlow(false)

    private val effectiveWantedFlashMode = combine(
        wantedFlashMode,
        slowMotionTorchFailed,
    ) { wantedFlashMode, torchFailed ->
        if (torchFailed) FlashMode.OFF else wantedFlashMode
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = FlashMode.OFF,
        )

    val flashMode = combine(
        supportedFlashModes,
        effectiveWantedFlashMode,
        forceTorch,
        cameraConfiguration,
        manualControls,
    ) { supportedFlashModes, wantedFlashMode, forceTorch, cameraConfiguration, manualControls ->
        FlashRouting.effectiveFlashMode(
            requestedMode = wantedFlashMode,
            supportedModes = supportedFlashModes,
            hasManualControls = manualControls != null,
            forceTorch = forceTorch,
            mode = cameraConfiguration.cameraMode,
            cameraSupportsTorch = FlashMode.TORCH in
                cameraConfiguration.camera.supportedFlashModes,
        )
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
        cameraConfiguration,
    ) { cameraState, cameraMode, manualControls, isSlowMotionActive, cameraConfiguration ->
        (!isSlowMotionActive || cameraMode == CameraMode.SLOW_MOTION) &&
                manualControls == null &&
                (cameraState == CameraState.IDLE || cameraMode == CameraMode.VIDEO)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    val isManualControlsEnabled = combine(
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
        currentSlowMotionSessionFlow,
        isStoppingVideoRecording,
    ) { cameraMode, cameraState, captureRequestReady, slowMotionSession, isStopping ->
        when (cameraState) {
            CameraState.IDLE -> when (cameraMode) {
                CameraMode.PHOTO,
                CameraMode.PRO -> captureRequestReady

                CameraMode.VIDEO -> true

                CameraMode.SLOW_MOTION ->
                    slowMotionSession != null && !isStopping

                CameraMode.QR -> false
            }

            CameraState.COUNTDOWN -> cameraMode == CameraMode.VIDEO
            CameraState.TAKING_PHOTO,
            CameraState.PRE_RECORDING_VIDEO -> false

            CameraState.RECORDING_VIDEO ->
                cameraMode.isVideo && !isStopping

            CameraState.RECORDING_VIDEO_PAUSED ->
                cameraMode == CameraMode.VIDEO && !isStopping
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
     * Extension modes actually available on the active camera.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val photoExtensionModes = cameraConfiguration
        .mapLatest { cameraConfiguration ->
            cameraConfiguration.camera.supportedExtensionModes
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = emptySet(),
        )

    /**
     * Whether the user should be able to select a photo effect.
     */
    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    val isPhotoEffectButtonVisible = combine(
        cameraConfiguration,
        photoCaptureMode,
    ) { cameraConfiguration, photoCaptureMode ->
        // The camera mode check belongs to the UI, which applies it together with the
        // displayed mode so the button never flickers while the mode switches.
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

    data class PhotoUltraHdrUiState(
        val visible: Boolean,
        val enabled: Boolean,
        val selected: Boolean,
    )

    val photoUltraHdrUiState = combine(
        cameraConfiguration,
        cameraState,
        inSingleCaptureMode,
    ) { configuration, state, inSingleCapture ->
        val photo = configuration as? CameraConfiguration.Photo
        val supportsUltraHdr = photo?.camera?.supportedPhotoOutputFormats?.contains(
            PhotoOutputFormat.JPEG_ULTRA_HDR
        ) == true
        val visible = PhotoCapabilityPolicy.shouldShowUltraHdrShortcut(
            cameraMode = configuration.cameraMode,
            extensionMode = photo?.extensionMode ?: ExtensionMode.NONE,
            inSingleCapture = inSingleCapture,
            photoOutputFormat = photo?.photoOutputFormat,
            supportsUltraHdr = supportsUltraHdr,
        )
        PhotoUltraHdrUiState(
            visible = visible,
            enabled = visible && state == CameraState.IDLE,
            selected = PhotoCapabilityPolicy.isUltraHdrSelected(photo?.photoOutputFormat),
        )
    }.combine(preferenceToggleGuard.inFlight) { uiState, toggleInFlight ->
        uiState.copy(enabled = uiState.enabled && !toggleInFlight)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = PhotoUltraHdrUiState(
                visible = false,
                enabled = false,
                selected = false,
            ),
        )

    data class PhotoHdrUiState(
        val visible: Boolean,
        val enabled: Boolean,
        val selected: Boolean,
    )

    private val photoHdrAvailability = combine(
        cameraConfiguration,
        inSingleCaptureMode,
        vendorHdrCapability,
    ) { configuration, inSingleCapture, capability ->
        val photo = configuration as? CameraConfiguration.Photo
        val uiAvailable = configuration.cameraMode == CameraMode.PHOTO &&
            photo != null &&
            !inSingleCapture &&
            PhotoHdrReadinessPolicy.isReady(
                capability = capability,
                cameraId = photo.camera.cameraId,
            )
        photo to uiAvailable
    }

    val photoHdrUiState = combine(
        photoHdrAvailability,
        cameraState,
        preferencesRepository.usePhotoHdr,
        preferencesRepository.prefMigrationVersion,
    ) { availability, state, stored, migrationVersion ->
        val photo = availability.first
        val uiAvailable = availability.second && photo != null
        val visible = uiAvailable
        val selected = visible &&
            PhotoHdrReadinessPolicy.effectiveRequested(
                stored = stored,
                uiAvailable = uiAvailable,
                migrationVersion = migrationVersion,
            )
        val enabled = visible &&
            photo != null &&
            state == CameraState.IDLE &&
            photo.photoOutputFormat == PhotoOutputFormat.JPEG &&
            photo.extensionMode == ExtensionMode.NONE &&
            photo.photoCaptureMode != ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG &&
            !preferencesRepository.enableRawImageCapture.value
        PhotoHdrUiState(
            visible = visible,
            enabled = enabled,
            selected = selected,
        )
    }.combine(preferenceToggleGuard.inFlight) { uiState, toggleInFlight ->
        uiState.copy(enabled = uiState.enabled && !toggleInFlight)
    }
        .onEach { uiState ->
            if (uiState.visible) {
                val current = preferencesRepository.prefMigrationVersion.value
                val next = PhotoHdrReadinessPolicy.migrationVersionAfterUiShown(
                    currentVersion = current,
                    uiAvailable = true,
                )
                if (next != current) {
                    preferencesRepository.prefMigrationVersion.value = next
                }
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = PhotoHdrUiState(
                visible = false,
                enabled = false,
                selected = false,
            ),
        )

    /**
     * Record vendor HDR capability reported by OpCameraProcessor.
     *
     * The migration marker is written only once the vendor HDR UI has been
     * shown as available; `use_photo_hdr` itself is never rewritten here.
     */
    fun onVendorHdrCapabilityChanged(capability: VendorHdrCapability?) {
        vendorHdrCapability.value = capability
    }

    private fun refreshVendorHdrCapability(configuration: CameraConfiguration) {
        hdrCapabilityGeneration += 1
        val generation = hdrCapabilityGeneration
        hdrCapabilityJob?.cancel()
        vendorHdrCapability.value = null
        val photo = configuration as? CameraConfiguration.Photo ?: return
        if (configuration.cameraMode != CameraMode.PHOTO ||
            inSingleCaptureMode.value ||
            photo.camera.cameraId !in setOf("0", "1")
        ) {
            return
        }
        val cameraId = photo.camera.cameraId
        hdrCapabilityJob = viewModelScope.launch {
            val capability = withContext(Dispatchers.IO) {
                vendorHdrCapabilityRepository.query(cameraId)
            }
            if (generation != hdrCapabilityGeneration) return@launch
            val current = _cameraConfiguration.value
            if (current?.camera?.cameraId != cameraId ||
                current.cameraMode != CameraMode.PHOTO ||
                inSingleCaptureMode.value
            ) {
                return@launch
            }
            onVendorHdrCapabilityChanged(
                capability.takeIf {
                    PhotoHdrReadinessPolicy.isReady(it, cameraId)
                }
            )
        }
    }

    // Video

    data class VideoToolbarState(
        val quality: Quality?,
        val frameRate: Int?,
        val qualityEnabled: Boolean,
        val frameRateEnabled: Boolean,
        val binding: Boolean = false,
    )

    private data class VideoToolbarSnapshot(
        val configuration: CameraConfiguration?,
        val cameraState: CameraState,
        val session: SlowMotionSession?,
        val bindingRevision: Long?,
        val requestState: CaptureRequestSession.State<CameraConfiguration, ManualControls>?,
    )

    val videoToolbarState = combine(
        combine(
            cameraConfiguration,
            cameraState,
            _slowMotionSession,
            _slowMotionBindingRevision,
            captureRequestState,
        ) { configuration, state, session, revision, requestState ->
            VideoToolbarSnapshot(configuration, state, session, revision, requestState)
        },
        videoRecordingIsSlowMotion,
        isStoppingVideoRecording,
    ) { snapshot, recordingSlowMotion, stopping ->
        val configuration = snapshot.configuration
        if (configuration !is CameraConfiguration.Video) {
            return@combine VideoToolbarState(null, null, false, false)
        }

        val editable = snapshot.cameraState == CameraState.IDLE &&
            !recordingSlowMotion && !stopping

        if (configuration.cameraMode == CameraMode.SLOW_MOTION) {
            val active = matchingSlowMotionSession(
                configuration,
                snapshot.session,
                snapshot.bindingRevision,
                snapshot.requestState,
            )
            if (active == null) {
                val availability = SlowMotionOptions.toolbarAvailability(
                    activeSession = false,
                    editable = editable,
                    qualityChoiceCount = 0,
                    frameRateChoiceCount = 0,
                )
                return@combine VideoToolbarState(
                    quality = null,
                    frameRate = null,
                    qualityEnabled = availability.qualityEnabled,
                    frameRateEnabled = availability.frameRateEnabled,
                    binding = availability.binding,
                )
            }

            val profile = active.profile
            val profiles = active.supportedProfiles
            val qualityChoices = profiles
                .filter { it.frameRateRange == profile.frameRateRange }
                .distinctBy { it.quality }
            val frameRateChoices = profiles
                .filter {
                    it.quality == profile.quality &&
                        it.size == profile.size
                }
                .distinctBy { it.captureFrameRate }
            val availability = SlowMotionOptions.toolbarAvailability(
                activeSession = true,
                editable = editable,
                qualityChoiceCount = qualityChoices.size,
                frameRateChoiceCount = frameRateChoices.size,
            )

            return@combine VideoToolbarState(
                quality = profile.quality,
                frameRate = profile.captureFrameRate,
                qualityEnabled = availability.qualityEnabled,
                frameRateEnabled = availability.frameRateEnabled,
                binding = availability.binding,
            )
        }

        val qualityInfo = configuration.camera.supportedVideoQualities[
            configuration.videoQuality
        ]
        VideoToolbarState(
            quality = configuration.videoQuality,
            frameRate = configuration.videoFrameRate?.value,
            qualityEnabled = editable &&
                configuration.camera.supportedVideoQualities.size > 1,
            frameRateEnabled = editable && qualityInfo != null &&
                qualityInfo.supportedFrameRates.size > 1,
        )
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = VideoToolbarState(
                quality = null,
                frameRate = null,
                qualityEnabled = false,
                frameRateEnabled = false,
            ),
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

                videoQualityInfo.supportedDynamicRanges.size > 1 &&
                    !cameraConfiguration.vendorHdrEnabled
            }

            else -> false
        }
    }

    data class VideoStabilizationUiState(
        val visible: Boolean,
        val enabled: Boolean,
        val requested: Boolean,
    )

    val videoStabilizationUiState = combine(
        cameraConfiguration,
        cameraState,
        isSlowMotionActive,
        isStoppingVideoRecording,
        videoRecordingIsSlowMotion,
    ) { configuration, state, slowMotionActive, stopping, recordingSlowMotion ->
        val video = configuration as? CameraConfiguration.Video
        val visible = video != null &&
            video.cameraMode == CameraMode.VIDEO &&
            video.camera.supportsVideoStabilization &&
            !slowMotionActive &&
            !recordingSlowMotion
        VideoStabilizationUiState(
            visible = visible,
            enabled = visible && state == CameraState.IDLE && !stopping,
            requested = video?.enableVideoStabilization == true,
        )
    }.combine(preferenceToggleGuard.inFlight) { uiState, toggleInFlight ->
        uiState.copy(enabled = uiState.enabled && !toggleInFlight)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = VideoStabilizationUiState(
                visible = false,
                enabled = false,
                requested = false,
            ),
        )

    data class VideoVendorHdrUiState(
        val visible: Boolean,
        val enabled: Boolean,
        val selected: Boolean,
    )

    val videoVendorHdrUiState = combine(
        cameraConfiguration,
        cameraState,
        isSlowMotionActive,
        isStoppingVideoRecording,
        videoRecordingIsSlowMotion,
    ) { configuration, state, slowMotionActive, stopping, recordingSlowMotion ->
        val video = configuration as? CameraConfiguration.Video
        val visible = video != null &&
            video.cameraMode == CameraMode.VIDEO &&
            video.camera.supportsVendorVideoHdr &&
            !slowMotionActive &&
            !recordingSlowMotion
        val selected = video?.vendorHdrEnabled == true
        val enabled = visible &&
            video?.videoDynamicRange == VideoDynamicRange.SDR &&
            VendorVideoHdrPolicy.toggleEnabled(
                visible = true,
                cameraState = state,
                stopping = stopping,
                toggleInFlight = false,
            )
        VideoVendorHdrUiState(
            visible = visible,
            enabled = enabled,
            selected = selected,
        )
    }.combine(preferenceToggleGuard.inFlight) { uiState, toggleInFlight ->
        uiState.copy(enabled = uiState.enabled && !toggleInFlight)
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = VideoVendorHdrUiState(
                visible = false,
                enabled = false,
                selected = false,
            ),
        )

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
                    if (cameraConfiguration.cameraMode == CameraMode.SLOW_MOTION ||
                        !videoMicMode
                    ) {
                        add(IslandItem.VideoMicMuted)
                    }
                }

                is CameraConfiguration.Qr -> {}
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
                cameraConfiguration.collectLatest { configuration ->
                    refreshVendorHdrCapability(configuration)
                }
            }
            launch {
                combine(
                    flashMode,
                    cameraConfiguration,
                    _slowMotionSession,
                    videoRecordingIsSlowMotion,
                ) { flashMode, configuration, session, recordingSlowMotion ->
                    FlashTarget(
                        flashMode = flashMode,
                        mode = configuration.cameraMode,
                        session = session,
                        recordingSlowMotion = recordingSlowMotion,
                    )
                }.collectLatest { target ->
                    val highSpeedOwner = FlashRouting.isHighSpeedOwner(
                        target.mode,
                        target.session != null,
                        target.recordingSlowMotion,
                    )
                    if (highSpeedOwner) {
                        if (target.session != null && target.mode == CameraMode.SLOW_MOTION) {
                            val desiredTorch = target.flashMode == FlashMode.TORCH
                            val applied = target.session.setTorchEnabled(desiredTorch)
                            if (FlashRouting.shouldSuppressTorchFailure(
                                    desiredTorch = desiredTorch,
                                    applied = applied,
                                    sessionStillActive =
                                        _slowMotionSession.value === target.session,
                                    latestFlashIsTorch = flashMode.value == FlashMode.TORCH,
                                )
                            ) {
                                slowMotionTorchFailed.value = true
                            }
                        }
                    } else {
                        cameraController.flashMode = target.flashMode
                    }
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
                val eligibility = combine(
                    cameraState,
                    captureRequestReady,
                    inSingleCaptureMode,
                    isStoppingVideoRecording,
                    videoRecordingIsSlowMotion,
                ) { state, ready, singleCapture, stopping, recordingSlowMotion ->
                    state == CameraState.IDLE &&
                        ready &&
                        !singleCapture &&
                        !stopping &&
                        !recordingSlowMotion
                }

                combine(
                    cameraConfiguration,
                    cameraRepository.cameras,
                    availableCameraModes,
                    eligibility,
                ) { configuration, cameras, modes, eligible ->
                    PrefetchInput(configuration, cameras, modes, eligible)
                }.collectLatest { input ->
                    preparedModeSnapshot = null

                    if (!input.eligible || input.source.cameraMode == CameraMode.SLOW_MOTION) {
                        return@collectLatest
                    }

                    val prepared = try {
                        withContext(Dispatchers.IO) {
                            prepareModes(
                                input.source,
                                input.cameras,
                                input.modes,
                            )
                        }
                    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(LOG_TAG, "Unable to prepare mode candidates", e)
                        null
                    } ?: return@collectLatest

                    if (_cameraConfiguration.value === input.source &&
                        availableCameraModes.value == input.modes &&
                        cameraRepository.cameras.replayCache.lastOrNull() === input.cameras
                    ) {
                        preparedModeSnapshot = PreparedModeSnapshot(
                            source = input.source,
                            cameras = input.cameras,
                            modes = input.modes,
                            entries = prepared,
                        )
                        Log.d(
                            LOG_TAG,
                            "Prepared mode candidates: ${prepared.keys}",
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
                    preferencesRepository.usePhotoHdr,
                    preferencesRepository.enableRawImageCapture,
                    preferencesRepository.disableJpegWithRaw,
                    preferencesRepository.videoStabilization,
                    preferencesRepository.vendorVideoHdr,
                    preferencesRepository.videoMirrorMode,
                    preferencesRepository.edgeMode,
                    preferencesRepository.noiseReductionMode,
                    preferencesRepository.shadingMode,
                    preferencesRepository.colorCorrectionAberrationMode,
                    preferencesRepository.distortionCorrectionMode,
                    preferencesRepository.hotPixelMode,
                ) { }.drop(1).collectLatest {
                    val generation = preferenceToggleGuard.captureGeneration()
                    reconcilePreferenceConfiguration()
                    preferenceToggleGuard.completeObserver(generation)
                }
            }
        }
    }

    override fun onCleared() {
        isCleared = true
        cancelPendingVideoStart()
        stopVideoRecording()
        slowMotionSession = null
        slowMotionBindingRevision = null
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

        val requestedMode = initialCameraMode
        val cameraFacing = initialCameraFacing

        val effectiveMode = when (requestedMode) {
            CameraMode.SLOW_MOTION ->
                if (slowMotionLaunchAllowed.value) CameraMode.SLOW_MOTION else CameraMode.VIDEO

            else -> requestedMode
        }

        var camera = getSuitableCamera(
            cameraMode = effectiveMode,
            cameraFacing = cameraFacing,
        )
        var resolvedMode = effectiveMode

        if (camera == null && effectiveMode == CameraMode.VIDEO) {
            resolvedMode = CameraMode.PHOTO
            camera = getSuitableCamera(
                cameraMode = resolvedMode,
                cameraFacing = cameraFacing,
            )
        }
        if (camera == null && effectiveMode == CameraMode.SLOW_MOTION) {
            resolvedMode = CameraMode.VIDEO
            camera = getSuitableCamera(
                cameraMode = resolvedMode,
                cameraFacing = cameraFacing,
            )
            if (camera == null) {
                resolvedMode = CameraMode.PHOTO
                camera = getSuitableCamera(
                    cameraMode = resolvedMode,
                    cameraFacing = cameraFacing,
                )
            }
        }
        if (camera == null && effectiveMode == CameraMode.PRO) {
            resolvedMode = CameraMode.PHOTO
            camera = getSuitableCamera(
                cameraMode = resolvedMode,
                cameraFacing = cameraFacing,
            )
        }
        if (camera == null) {
            return false
        }

        val cameraConfiguration = createInitialCameraConfiguration(
            camera = camera,
            cameraMode = resolvedMode,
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
            return false
        }

        if (!camera.supportsCameraMode(_cameraConfiguration.value?.cameraMode ?: return false)) {
            return false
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
            !_captureRequestReady.value ||
            manualPhotoOwnership.isOwned ||
            hdrCaptureActive
        ) {
            return
        }

        val hdrUiState = photoHdrUiState.value
        val hdrConfiguration = _cameraConfiguration.value as? CameraConfiguration.Photo
        val hdrCapability = vendorHdrCapability.value
        if (hdrUiState.selected) {
            if (!hdrUiState.enabled ||
                inSingleCaptureMode.value ||
                hdrConfiguration == null ||
                hdrCapability == null ||
                !PhotoHdrReadinessPolicy.isReady(
                    hdrCapability,
                    hdrConfiguration.camera.cameraId,
                )
            ) {
                emitEvent(Event.HdrPhotoError("HDR_NOT_READY"))
                return
            }
            cameraState.value = CameraState.TAKING_PHOTO
            hdrCaptureActive = true
            val requestId = hdrRequestCounter.getAndIncrement()
            activeHdrRequestId = requestId
            emitEvent(Event.PhotoCaptureStatus.CaptureStarted)
            cameraSoundsUtils.playShutterClick()
            val request = HdrCaptureRequest(
                requestId = requestId,
                configuration = hdrConfiguration,
                capability = hdrCapability,
                screenRotation = screenRotation.value,
                timestamp = System.currentTimeMillis(),
                location = location.value.takeIf {
                    saveLocation.value == true && !inSingleCaptureMode.value
                },
                jpegQuality = 95,
            )
            if (hdrPhotoCaptureHandler?.submit(request) != true) {
                activeHdrRequestId = 0L
                hdrCaptureActive = false
                cameraState.value = CameraState.IDLE
                emitEvent(Event.HdrPhotoError("HDR_HANDLER_UNAVAILABLE"))
            }
            return
        }

        cameraState.value = CameraState.TAKING_PHOTO

        val photoOutputStream = if (inSingleCaptureMode.value) {
            ByteArrayOutputStream(SINGLE_CAPTURE_PHOTO_BUFFER_INITIAL_SIZE_BYTES)
        } else {
            null
        }

        val imageOutputFormat = cameraController.imageOutputFormat

        val photoConfiguration = _cameraConfiguration.value as? CameraConfiguration.Photo
        val controls = _manualControls.value
        val requestState = _captureRequestState.value
        val plan = if (
            photoConfiguration != null &&
            photoConfiguration.cameraMode == CameraMode.PRO &&
            photoConfiguration.extensionMode == ExtensionMode.NONE &&
            photoConfiguration.photoOutputFormat == PhotoOutputFormat.JPEG &&
            controls != null &&
            requestState != null
        ) {
            ManualExposurePolicy.resolve(
                controls,
                photoConfiguration.camera.previewExposureLimitNs,
            )
        } else {
            null
        }
        val stillExposure = plan?.stillExposure
        val manualSessionCapture =
            stillExposure != null && imageOutputFormat == ImageCapture.OUTPUT_FORMAT_JPEG
        val dedicatedSessionCapture = manualSessionCapture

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

                if (!dedicatedSessionCapture && imageCount.decrementAndGet() == 0) {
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
                if (!dedicatedSessionCapture) {
                    cameraState.value = CameraState.IDLE
                }
            }
        }

        when (imageOutputFormat) {
            ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> {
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

            else -> {
                if (manualSessionCapture &&
                    photoConfiguration != null &&
                    controls != null &&
                    requestState != null &&
                    stillExposure != null
                ) {
                    val accepted = manualPhotoCaptureHandler?.submit(
                        ManualPhotoRequest(
                            bindingRevision = requestState.configurationRevision,
                            requestRevision = requestState.revision,
                            configuration = photoConfiguration,
                            controls = controls,
                            exposure = stillExposure,
                            zoomRatio = zoomState.value?.zoomRatio,
                            rotation = screenRotation.value,
                            outputOptions = outputOptions,
                            callback = onImageSavedCallback,
                        )
                    ) == true
                    if (!accepted) {
                        onImageSavedCallback.onError(
                            ImageCaptureException(
                                ImageCapture.ERROR_CAPTURE_FAILED,
                                "Manual photo session unavailable",
                                null,
                            )
                        )
                        cameraState.value = CameraState.IDLE
                    }
                    return
                }

                cameraController.takePicture(
                    outputOptions,
                    ContextCompat.getMainExecutor(applicationContext),
                    onImageSavedCallback,
                )
            }
        }
    }

    fun captureVideo() {
        if (cameraState.value != CameraState.IDLE) {
            stopVideoRecording()
            return
        }

        val configuration = _cameraConfiguration.value
        if (configuration == null || !configuration.cameraMode.isVideo) {
            return
        }

        val activeSlowMotionSession = if (configuration.cameraMode == CameraMode.SLOW_MOTION) {
            currentSlowMotionSession() ?: run {
                emitEvent(Event.SlowMotionError)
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
                    activeSlowMotionSession !== currentSlowMotionSession()
                ) {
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
                var exitToVideo = false
                if (lifetime.generation == videoRecordingGeneration) {
                    exitToVideo = pendingSlowMotionExit
                    pendingSlowMotionExit = false
                    cameraState.value = CameraState.IDLE
                    videoRecording.value = null
                    videoRecordingIsSlowMotion.value = false
                    if (lifetime.isSlowMotion) {
                        videoRecordingDuration.value = 0L
                    }
                    isStoppingVideoRecording.value = false
                }
                if (exitToVideo && !isCleared) {
                    exitSlowMotionToVideo(persistSelection = true)
                }
            } finally {
                lifetime.dispose()
            }
        }
    }

    private suspend fun exitSlowMotionToVideo(
        persistSelection: Boolean,
        force: Boolean = false,
    ): Boolean {
        val currentConfiguration = _cameraConfiguration.value ?: return false
        if (currentConfiguration.cameraMode != CameraMode.SLOW_MOTION) {
            return false
        }
        if (inSingleCaptureMode.value) {
            return false
        }
        if (!force &&
            (cameraState.value != CameraState.IDLE || isStoppingVideoRecording.value)
        ) {
            return false
        }
        val camera = currentConfiguration.camera.takeIf {
            it.supportsCameraMode(CameraMode.VIDEO)
        } ?: getSuitableCamera(
            CameraMode.VIDEO,
            currentConfiguration.camera.cameraFacing,
        ) ?: return false
        if (!rebindMutex.tryLock()) {
            return false
        }
        return try {
            val latestConfiguration = _cameraConfiguration.value ?: return false
            if (latestConfiguration.cameraMode != CameraMode.SLOW_MOTION ||
                latestConfiguration !== currentConfiguration
            ) {
                return false
            }
            if (camera.cameraFacing != latestConfiguration.camera.cameraFacing) {
                preferencesRepository.lastCameraFacing.value = camera.cameraFacing
            }
            if (persistSelection) {
                preferencesRepository.lastCameraMode.value = CameraMode.VIDEO
            }
            publishCameraConfiguration(
                createInitialCameraConfiguration(
                    camera = camera,
                    cameraMode = CameraMode.VIDEO,
                )
            )
            true
        } finally {
            rebindMutex.unlock()
        }
    }

    fun isCurrentSlowMotionBinding(bindingRevision: Long): Boolean {
        val state = captureRequestState.value ?: return false
        return isSlowMotionSelected &&
                state.configurationRevision == bindingRevision &&
                isCurrentCaptureRequestState(
                    bindingRevision,
                    state,
                    state.configuration,
                )
    }

    fun requestSlowMotionExit() {
        if (!isSlowMotionSelected || pendingSlowMotionExit) {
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
        viewModelScope.launch {
            exitSlowMotionToVideo(persistSelection = true)
        }
    }

    fun interruptSlowMotion() {
        if (!isSlowMotionOwned) {
            return
        }

        cancelPendingVideoStart()
        stopSlowMotionRecordingIfActive()
        pendingSlowMotionExit = false
        viewModelScope.launch {
            exitSlowMotionToVideo(persistSelection = false, force = true)
        }
    }

    fun onSlowMotionUnavailable(bindingRevision: Long? = null) {
        if (bindingRevision != null && !isCurrentSlowMotionBinding(bindingRevision)) {
            return
        }
        val wasSelected = isSlowMotionSelected
        cancelPendingVideoStart()
        stopSlowMotionRecordingIfActive()
        pendingSlowMotionExit = false
        if (wasSelected) {
            emitEvent(Event.SlowMotionError)
            viewModelScope.launch {
                exitSlowMotionToVideo(persistSelection = true, force = true)
            }
        }
    }

    private fun matchingSlowMotionSession(
        configuration: CameraConfiguration?,
        session: SlowMotionSession?,
        revision: Long?,
        requestState: CaptureRequestSession.State<CameraConfiguration, ManualControls>?,
    ): SlowMotionSession? {
        if (session == null || revision == null) {
            return null
        }
        if (configuration !is CameraConfiguration.Video ||
            configuration.cameraMode != CameraMode.SLOW_MOTION
        ) {
            return null
        }
        if (requestState == null) {
            return null
        }

        return session.takeIf {
            SlowMotionOptions.matchesSession(
                mode = configuration.cameraMode,
                requestedProfile = configuration.slowMotionProfile,
                boundProfile = it.profile,
                bindingRevision = revision,
                requestConfigurationRevision = requestState.configurationRevision,
                requestConfigurationMatches = requestState.configuration === configuration,
                requestCameraMatches = requestState.cameraId == configuration.camera.cameraId,
            )
        }
    }

    private fun currentSlowMotionSession(): SlowMotionSession? {
        val revision = slowMotionBindingRevision ?: return null
        if (!isCurrentSlowMotionBinding(revision)) {
            return null
        }

        return matchingSlowMotionSession(
            _cameraConfiguration.value,
            slowMotionSession,
            revision,
            captureRequestState.value,
        )
    }

    fun onSlowMotionSessionBound(
        session: SlowMotionSession,
        bindingRevision: Long,
    ): Boolean {
        if (!isCurrentSlowMotionBinding(bindingRevision)) {
            return false
        }
        val configuration = _cameraConfiguration.value as? CameraConfiguration.Video
            ?: return false
        val requested = configuration.slowMotionProfile
        if (requested != null && requested != session.profile) {
            return false
        }
        if (session.profile !in session.supportedProfiles) {
            return false
        }
        slowMotionTorchFailed.value = false
        slowMotionSession = session
        slowMotionBindingRevision = bindingRevision
        _slowMotionProfile.value = session.profile
        return true
    }

    fun onSlowMotionSessionReleased(session: SlowMotionSession) {
        if (slowMotionSession !== session) {
            return
        }
        slowMotionSession = null
        slowMotionBindingRevision = null
        slowMotionTorchFailed.value = false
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
            return false
        }

        return updateConfiguration<CameraConfiguration> { cameraConfiguration ->
            val cameraForCycling = camerasForCycling.value
            val currentMode = cameraConfiguration.cameraMode

            val cameraFacing = cameraForCycling.keys.sortedWith(
                cameraFacingComparator
            ).next(cameraConfiguration.camera.cameraFacing) ?: error("No camera available")

            val camera = when (cameraFacing) {
                CameraFacing.UNKNOWN -> null
                CameraFacing.FRONT -> cameraRepository.mainFrontCamera?.takeIf {
                    it.supportsCameraMode(currentMode)
                }

                CameraFacing.BACK -> cameraRepository.mainBackCamera?.takeIf {
                    it.supportsCameraMode(currentMode)
                }

                CameraFacing.EXTERNAL -> null
            } ?: cameraForCycling[cameraFacing]?.firstOrNull() ?: error(
                "Camera with facing $cameraFacing not available"
            )

            preferencesRepository.lastCameraFacing.value = camera.cameraFacing

            emitEvent(Event.FlipCameraAnimation)

            createInitialCameraConfiguration(
                camera = camera,
                cameraMode = currentMode,
            )
        }
    }

    fun setCameraMode(
        cameraMode: CameraMode,
    ): Job {
        val generation = ++modeSelectionGeneration
        modeSelectionJob?.cancel()
        _modeSelection.value = ModeSelection(
            generation,
            cameraMode,
        )

        return viewModelScope.launch {
            try {
                if (applyCameraMode(cameraMode, generation)) {
                    // Hold the selection until the mode the UI follows reflects it, so the
                    // selector and the mode chrome keep presenting the requested mode for the
                    // whole transition instead of flashing the outgoing one.
                    withTimeoutOrNull(MODE_SELECTION_SETTLE_TIMEOUT_MS) {
                        this@CameraViewModel.cameraMode.first { it == cameraMode }
                    }
                }
            } finally {
                if (generation == modeSelectionGeneration) {
                    _modeSelection.value = ModeSelection(
                        generation,
                        null,
                    )
                }
            }
        }.also {
            modeSelectionJob = it
        }
    }

    private suspend fun applyCameraMode(
        cameraMode: CameraMode,
        generation: Long,
    ): Boolean {
        while (true) {
            currentCoroutineContext().ensureActive()

            if (generation != modeSelectionGeneration ||
                inSingleCaptureMode.value ||
                cameraMode == CameraMode.SLOW_MOTION && !slowMotionLaunchAllowed.value ||
                cameraState.value != CameraState.IDLE ||
                isStoppingVideoRecording.value ||
                videoRecordingIsSlowMotion.value
            ) {
                return false
            }

            val currentConfiguration = _cameraConfiguration.value ?: return false
            if (currentConfiguration.cameraMode == cameraMode) {
                return true
            }

            val inventorySnapshot = cameraRepository.cameras.replayCache.lastOrNull()
            val currentCamera = currentConfiguration.camera.takeIf {
                (inventorySnapshot == null ||
                    inventorySnapshot.any { candidate -> candidate === it }) &&
                    it.supportsCameraMode(cameraMode)
            }

            val preparedCamera = preparedModeSnapshot
                ?.takeIf {
                    it.source === currentConfiguration &&
                        it.modes == availableCameraModes.value &&
                        cameraRepository.cameras.replayCache.lastOrNull() === it.cameras
                }
                ?.entries
                ?.get(cameraMode)
                ?.camera
                ?.takeIf { candidate ->
                    candidate.supportsCameraMode(cameraMode) &&
                        cameraRepository.cameras.replayCache.lastOrNull()
                            ?.any { it === candidate } == true
                }

            val camera = currentCamera ?: preparedCamera ?: getSuitableCamera(
                cameraMode,
                currentConfiguration.camera.cameraFacing,
            ) ?: run {
                Log.e(LOG_TAG, "No camera supports the requested camera mode $cameraMode")
                return false
            }

            currentCoroutineContext().ensureActive()
            if (generation != modeSelectionGeneration) {
                return false
            }
            if (_cameraConfiguration.value !== currentConfiguration) {
                continue
            }

            var retry = false
            val applied = rebindMutex.withLock {
                currentCoroutineContext().ensureActive()

                if (generation != modeSelectionGeneration ||
                    inSingleCaptureMode.value ||
                    isStoppingVideoRecording.value ||
                    videoRecordingIsSlowMotion.value ||
                    cameraMode == CameraMode.SLOW_MOTION &&
                    !slowMotionLaunchAllowed.value ||
                    !canRestartCamera()
                ) {
                    return@withLock false
                }

                val latestConfiguration = _cameraConfiguration.value
                    ?: return@withLock false
                if (latestConfiguration !== currentConfiguration) {
                    retry = true
                    return@withLock false
                }
                if (latestConfiguration.cameraMode == cameraMode) {
                    return@withLock true
                }

                val latestInventory = cameraRepository.cameras.replayCache.lastOrNull()
                if (latestInventory != null &&
                    latestInventory.none { candidate -> candidate === camera }
                ) {
                    retry = true
                    return@withLock false
                }

                if (camera.cameraFacing != latestConfiguration.camera.cameraFacing) {
                    preferencesRepository.lastCameraFacing.value = camera.cameraFacing
                }
                preferencesRepository.lastCameraMode.value = cameraMode
                if (cameraMode == CameraMode.SLOW_MOTION) {
                    forceTorch.value = false
                    videoRecordingDuration.value = 0L
                }

                publishCameraConfiguration(
                    createInitialCameraConfiguration(
                        camera = camera,
                        cameraMode = cameraMode,
                    )
                )
                true
            }

            if (applied) {
                return true
            }
            if (!retry || generation != modeSelectionGeneration) {
                return false
            }
        }
    }

    /**
     * Switch to the previous camera mode.
     */
    fun previousCameraMode() {
        if (inSingleCaptureMode.value) return

        val current = _cameraConfiguration.value?.cameraMode ?: return
        availableCameraModes.value.previous(current)?.let {
            setCameraMode(it)
        }
    }

    /**
     * Switch to the next camera mode.
     */
    fun nextCameraMode() {
        if (inSingleCaptureMode.value) return

        val current = _cameraConfiguration.value?.cameraMode ?: return
        availableCameraModes.value.next(current)?.let {
            setCameraMode(it)
        }
    }

    /**
     * Cycle flash mode
     *
     * @param forceTorch Whether force torch mode should be toggled
     * @return true if the flash mode was changed, false otherwise
     */
    fun cycleFlashMode(forceTorch: Boolean): Boolean {
        val cameraConfiguration = _cameraConfiguration.value ?: return false
        val mode = cameraConfiguration.cameraMode
        if ((isSlowMotionOwned && mode != CameraMode.SLOW_MOTION) ||
            _manualControls.value != null
        ) {
            return false
        }
        if (mode == CameraMode.SLOW_MOTION && cameraState.value != CameraState.IDLE) {
            return false
        }
        slowMotionTorchFailed.value = false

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

                false -> FlashRouting.nextSupportedMode(
                    supportedFlashModes.value,
                    flashMode.value,
                )?.let {
                    when (cameraConfiguration.cameraMode) {
                        CameraMode.PHOTO,
                        CameraMode.PRO -> preferencesRepository.photoFlashMode.value = it
                        CameraMode.VIDEO,
                        CameraMode.SLOW_MOTION -> preferencesRepository.videoFlashMode.value = it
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
     * Toggle whether JPEG Ultra HDR is used for ordinary photos.
     */
    fun togglePhotoUltraHdr(): Boolean {
        val photo = _cameraConfiguration.value as? CameraConfiguration.Photo ?: return false

        if (photo.cameraMode != CameraMode.PHOTO ||
            inSingleCaptureMode.value ||
            photo.extensionMode != ExtensionMode.NONE ||
            PhotoOutputFormat.JPEG_ULTRA_HDR !in photo.camera.supportedPhotoOutputFormats ||
            photo.photoOutputFormat !in setOf(
                PhotoOutputFormat.JPEG,
                PhotoOutputFormat.JPEG_ULTRA_HDR,
            ) ||
            preferenceToggleGuard.isInFlight ||
            !canRestartCamera()
        ) {
            return false
        }

        preferenceToggleGuard.beginToggle()
        preferencesRepository.usePhotoJpegUltraHdr.value =
            !preferencesRepository.usePhotoJpegUltraHdr.value
        return true
    }

    /**
     * Toggle vendor photo HDR when OpCameraProcessor has reported it ready.
     */
    fun togglePhotoHdr(): Boolean {
        val uiState = photoHdrUiState.value
        if (!uiState.visible ||
            preferenceToggleGuard.isInFlight ||
            !canRestartCamera()
        ) {
            return false
        }

        preferenceToggleGuard.beginToggle()
        preferencesRepository.usePhotoHdr.value = !preferencesRepository.usePhotoHdr.value
        return true
    }

    /**
     * Toggle standard video stabilization for ordinary Video.
     */
    fun toggleVideoStabilization(): Boolean {
        val video = _cameraConfiguration.value as? CameraConfiguration.Video ?: return false

        if (video.cameraMode != CameraMode.VIDEO ||
            !video.camera.supportsVideoStabilization ||
            isSlowMotionOwned ||
            isStoppingVideoRecording.value ||
            preferenceToggleGuard.isInFlight ||
            !canRestartCamera()
        ) {
            return false
        }

        preferenceToggleGuard.beginToggle()
        preferencesRepository.videoStabilization.value =
            !preferencesRepository.videoStabilization.value
        return true
    }

    /**
     * Toggle vendor in-sensor video HDR for ordinary SDR Video.
     */
    fun toggleVendorVideoHdr(): Boolean {
        val video = _cameraConfiguration.value as? CameraConfiguration.Video ?: return false

        if (video.cameraMode != CameraMode.VIDEO ||
            !video.camera.supportsVendorVideoHdr ||
            video.videoDynamicRange != VideoDynamicRange.SDR ||
            isSlowMotionOwned ||
            isStoppingVideoRecording.value ||
            preferenceToggleGuard.isInFlight ||
            !canRestartCamera()
        ) {
            return false
        }

        preferenceToggleGuard.beginToggle()
        preferencesRepository.vendorVideoHdr.value =
            !preferencesRepository.vendorVideoHdr.value
        return true
    }

    /**
     * Cycle the extension mode.
     */
    fun cycleExtensionMode(): Boolean {
        if (_manualControls.value != null ||
            _cameraConfiguration.value?.cameraMode != CameraMode.PHOTO
        ) {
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
                photoOutputFormat = photoOutputFormatFor(
                    camera = cameraConfiguration.camera,
                    extensionMode = extensionMode,
                    isPro = false,
                ),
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

            val videoDynamicRange = if (cameraConfiguration.vendorHdrEnabled) {
                VideoDynamicRange.SDR
            } else {
                cameraConfiguration.videoDynamicRange.takeIf {
                    videoQualityInfo.supportedDynamicRanges.contains(it)
                } ?: videoQualityInfo.supportedDynamicRanges.firstOrNull() ?: error(
                    "No video dynamic range supported by the camera"
                )
            }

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
     * Cycle the validated slow-motion resolution.
     */
    fun cycleSlowMotionQuality() = cycleSlowMotionProfile { profiles, current ->
        SlowMotionOptions.nextProfile(
            profiles.filter { it.frameRateRange == current.frameRateRange },
            current,
        ) { it.quality }
    }

    /**
     * Cycle the validated slow-motion capture frame rate.
     */
    fun cycleSlowMotionFrameRate() = cycleSlowMotionProfile { profiles, current ->
        SlowMotionOptions.nextProfile(
            profiles.filter {
                it.quality == current.quality &&
                    it.size == current.size
            },
            current,
        ) { it.captureFrameRate }
    }

    private fun cycleSlowMotionProfile(
        select: (
            List<SlowMotionProfile>,
            SlowMotionProfile,
        ) -> SlowMotionProfile?,
    ) {
        if (!rebindMutex.tryLock()) {
            return
        }

        try {
            if (!isSlowMotionSelected ||
                !slowMotionLaunchAllowed.value ||
                !canRestartCamera() ||
                videoRecordingIsSlowMotion.value ||
                isStoppingVideoRecording.value ||
                pendingSlowMotionExit
            ) {
                return
            }

            val configuration = _cameraConfiguration.value
                as? CameraConfiguration.Video ?: return
            val session = currentSlowMotionSession() ?: return
            val next = select(session.supportedProfiles, session.profile)
                ?: return

            if (next == session.profile || next !in session.supportedProfiles) {
                return
            }

            publishCameraConfiguration(
                configuration.copy(slowMotionProfile = next)
            )
        } finally {
            rebindMutex.unlock()
        }
    }

    /**
     * Cycle the video dynamic range.
     */
    fun cycleVideoDynamicRange() {
        if ((_cameraConfiguration.value as? CameraConfiguration.Video)?.vendorHdrEnabled == true) {
            return
        }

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

    internal fun cycleManualControl(
        parameter: ManualControlPresets.Parameter,
        expectedRevision: Long,
    ): Boolean {
        val state = _captureRequestState.value ?: return false
        val configuration = _cameraConfiguration.value ?: return false
        val current = _manualControls.value

        if (state.revision != expectedRevision ||
            state.configuration !== configuration ||
            state.manualControls != current ||
            configuration.cameraMode != CameraMode.PRO ||
            cameraState.value != CameraState.IDLE ||
            !_captureRequestReady.value ||
            isSlowMotionOwned ||
            inSingleCaptureMode.value
        ) {
            return false
        }

        val limits = manualLimits(configuration) ?: return false
        if (current != null && !limits.contains(current)) {
            return false
        }

        val presets = ManualControlPresets(limits)
        if (!presets.supports(parameter)) {
            return false
        }

        return setManualControls(presets.next(parameter, current))
    }

    fun setManualControls(controls: ManualControls?): Boolean {
        if (cameraState.value != CameraState.IDLE || !_captureRequestReady.value) {
            return false
        }

        val configuration = _cameraConfiguration.value ?: return false
        if (configuration.cameraMode != CameraMode.PRO) {
            return false
        }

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

    internal fun beginManualPhotoOwnership(request: ManualPhotoRequest): Boolean {
        val state = captureRequestSession.requestState ?: return false
        if (!manualPhotoOwnership.acquire(
                requestRevision = request.requestRevision,
                currentRevision = state.revision,
                requestReady = captureRequestSession.requestReady,
                bindingMatches = state.configurationRevision == request.bindingRevision,
                configurationMatches = state.configuration === request.configuration,
                controlsMatch = state.manualControls == request.controls,
            )
        ) {
            return false
        }
        if (!captureRequestSession.endBinding(request.bindingRevision)) {
            manualPhotoOwnership.release(request.requestRevision)
            return false
        }
        syncCaptureRequestSession()
        return true
    }

    internal fun hasManualPhotoOwnership(requestRevision: Long): Boolean =
        manualPhotoOwnership.owns(requestRevision)

    internal fun manualPhotoOwnershipRevision(): Long? =
        manualPhotoOwnership.ownedRevision()

    internal fun endManualPhotoOwnership(requestRevision: Long): Boolean {
        val released = manualPhotoOwnership.release(requestRevision)
        if (released) {
            syncCaptureRequestSession()
        }
        return released
    }

    internal fun completeManualPhotoCapture(requestRevision: Long): Boolean {
        if (!manualPhotoOwnership.owns(requestRevision)) {
            return false
        }
        if (cameraState.value == CameraState.TAKING_PHOTO) {
            cameraState.value = CameraState.IDLE
        }
        return true
    }

    internal fun onManualPhotoReleaseFailed(requestRevision: Long) {
        if (manualPhotoOwnership.owns(requestRevision)) {
            emitEvent(Event.CameraConfigurationError)
        }
    }

    internal fun abortUnstartedManualPhotoCapture() {
        if (!manualPhotoOwnership.isOwned &&
            cameraState.value == CameraState.TAKING_PHOTO
        ) {
            cameraState.value = CameraState.IDLE
        }
    }

    internal fun startHdrCapture(
        requestId: Long,
        plan: org.lineageos.aperture.models.HdrCapturePolicy.Plan,
        onComplete: (org.lineageos.aperture.models.HdrCapturePolicy.CapturedBracket) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): Boolean = hdrCaptureController.start(
        requestId,
        plan,
        onComplete,
        onError,
        onCancelled,
    )

    internal fun cancelHdrPhoto() {
        hdrCaptureController.cancel()
        hdrProcessingCoordinator.cancel(activeHdrRequestId)
    }

    internal fun onHdrPhotoBackground() {
        hdrCaptureController.onBackground()
    }

    internal fun onHdrPhotoForeground() {
        hdrCaptureController.onForeground()
    }

    internal fun onHdrCaptureCancelled(requestId: Long) {
        Log.w(LOG_TAG, "HDR capture cancelled request=$requestId")
        if (activeHdrRequestId == requestId) {
            activeHdrRequestId = 0L
            hdrCaptureActive = false
            if (cameraState.value == CameraState.TAKING_PHOTO) {
                cameraState.value = CameraState.IDLE
            }
        }
    }

    internal fun onHdrCaptureFailed(requestId: Long, reason: String) {
        Log.w(LOG_TAG, "HDR capture failed request=$requestId reason=$reason")
        if (activeHdrRequestId == requestId) {
            activeHdrRequestId = 0L
            hdrCaptureActive = false
            if (cameraState.value == CameraState.TAKING_PHOTO) {
                cameraState.value = CameraState.IDLE
            }
            emitEvent(Event.HdrPhotoError(reason))
        }
    }

    internal fun onHdrCameraReleaseUnconfirmed(requestId: Long) {
        if (activeHdrRequestId == requestId) {
            emitEvent(Event.HdrPhotoError("HDR_CAMERA_RELEASE_UNCONFIRMED"))
        }
    }

    internal fun submitHdrProcessing(
        request: HdrCaptureRequest,
        bracket: org.lineageos.aperture.models.HdrCapturePolicy.CapturedBracket,
        orientationDegrees: Int,
    ): Boolean {
        if (bracket.frames.size != bracket.plan.frameCount ||
            bracket.frames.any {
                it.resultExposureTimeNs <= 0L || it.resultSensitivity <= 0
            }
        ) {
            onHdrCaptureFailed(request.requestId, "HDR_BRACKET_INVALID")
            return false
        }
        val frames = bracket.frames.map { frame ->
            val role = when (frame.exposure.role) {
                org.lineageos.aperture.models.HdrCapturePolicy.Role.DARK ->
                    ProcessingMetadata.ROLE_DARK
                org.lineageos.aperture.models.HdrCapturePolicy.Role.REFERENCE ->
                    ProcessingMetadata.ROLE_REFERENCE
                org.lineageos.aperture.models.HdrCapturePolicy.Role.LIGHT ->
                    ProcessingMetadata.ROLE_LIGHT
            }
            HdrProcessingRequestBuilder.FrameInput(
                role = role,
                y = frame.y,
                u = frame.u,
                v = frame.v,
                exposureTimeNs = frame.resultExposureTimeNs,
                sensitivity = frame.resultSensitivity,
                evOffset = frame.exposure.evOffset,
            )
        }
        val reference = frames.firstOrNull {
            it.role == ProcessingMetadata.ROLE_REFERENCE
        } ?: run {
            onHdrCaptureFailed(request.requestId, "HDR_BRACKET_INVALID")
            return false
        }
        val metadata = HdrSaveMetadata(
            timestamp = request.timestamp,
            orientationDegrees = orientationDegrees,
            frontMirror = request.configuration.camera.cameraFacing ==
                CameraFacing.FRONT && preferencesRepository.photoFfcMirror.value,
            iso = reference.sensitivity,
            exposureTimeNs = reference.exposureTimeNs,
            jpegQuality = request.jpegQuality,
            location = request.location,
        )
        val accepted = hdrProcessingCoordinator.submit(
            requestId = request.requestId,
            cameraId = bracket.plan.cameraId,
            digestSha256 = request.capability.blobSha256,
            frames = frames,
            saveMetadata = metadata,
        ) { result ->
            Log.d(LOG_TAG, "HDR processing result request=${request.requestId} result=$result")
            if (activeHdrRequestId == request.requestId) {
                activeHdrRequestId = 0L
                hdrCaptureActive = false
                if (cameraState.value == CameraState.TAKING_PHOTO) {
                    cameraState.value = CameraState.IDLE
                }
            }
            when (result) {
                is HdrProcessingResult.Saved ->
                    emitEvent(Event.HdrPhotoSaved(result.uri))
                is HdrProcessingResult.Failed ->
                    emitEvent(Event.HdrPhotoError(result.reason))
                HdrProcessingResult.Cancelled -> Unit
            }
        }
        if (!accepted) {
            Log.w(LOG_TAG, "HDR processing submit rejected request=${request.requestId}")
            onHdrCaptureFailed(request.requestId, "HDR_PROCESSOR_BUSY")
        } else {
            Log.d(LOG_TAG, "HDR processing submitted request=${request.requestId}")
        }
        return accepted
    }

    fun isCurrentCaptureRequestState(
        bindingRevision: Long,
        state: CaptureRequestSession.State<CameraConfiguration, ManualControls>,
        configuration: CameraConfiguration,
    ): Boolean = !manualPhotoOwnership.isOwned &&
            captureRequestSession.isCurrentRequestState(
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
        if (manualPhotoOwnership.isOwned) {
            return
        }
        if (captureRequestSession.onRequestApplied(revision)) {
            syncCaptureRequestSession()
        }
    }

    fun onCaptureRequestFailed(
        revision: Long,
    ): CaptureRequestSession.FailureKind? {
        if (manualPhotoOwnership.isOwned) {
            return null
        }
        return captureRequestSession.onRequestFailed(revision)?.also {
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

    private fun prepareModes(
        source: CameraConfiguration,
        cameras: List<Camera>,
        modes: List<CameraMode>,
    ): Map<CameraMode, PreparedMode>? {
        if (source.cameraMode !in modes) {
            return null
        }

        return buildMap(modes.size) {
            for (mode in modes) {
                val camera = resolveCompatibleCamera(
                    cameras = cameras,
                    cameraMode = mode,
                    cameraFacing = source.camera.cameraFacing,
                    preferredCamera = source.camera,
                ) ?: continue
                put(
                    mode,
                    PreparedMode(
                        camera = camera,
                    ),
                )
            }
        }
    }

    private fun resolveCompatibleCamera(
        cameras: List<Camera>,
        cameraMode: CameraMode,
        cameraFacing: CameraFacing,
        preferredCamera: Camera? = null,
    ): Camera? {
        if (preferredCamera != null &&
            cameras.any { it === preferredCamera } &&
            preferredCamera.supportsCameraMode(cameraMode)
        ) {
            return preferredCamera
        }

        val compatible = cameras.filter { camera ->
            camera.supportsCameraMode(cameraMode)
        }

        return compatible.firstOrNull { camera ->
            camera.cameraFacing == cameraFacing
        } ?: compatible.firstOrNull()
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
    ): Camera? = resolveCompatibleCamera(
        cameras = cameraRepository.cameras.first(),
        cameraMode = cameraMode,
        cameraFacing = cameraFacing,
    )

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun manualLimits(
        configuration: CameraConfiguration?,
    ): ManualControls.Limits? {
        val photo = configuration as? CameraConfiguration.Photo
            ?: return null

        if (photo.cameraMode != CameraMode.PRO) {
            return null
        }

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

    private fun photoOutputFormatFor(
        camera: Camera,
        extensionMode: Int,
        isPro: Boolean,
    ): PhotoOutputFormat = PhotoCapabilityPolicy.photoOutputFormat(
        isPro = isPro,
        inSingleCapture = inSingleCaptureMode.value,
        enableRawImageCapture = preferencesRepository.enableRawImageCapture.value,
        disableJpegWithRaw = preferencesRepository.disableJpegWithRaw.value,
        usePhotoJpegUltraHdr = preferencesRepository.usePhotoJpegUltraHdr.value,
        extensionMode = extensionMode,
        supported = camera.supportedPhotoOutputFormats.toSet(),
    )

    @androidx.annotation.OptIn(ExperimentalZeroShutterLag::class)
    private fun createInitialCameraConfiguration(
        camera: Camera,
        cameraMode: CameraMode,
    ) = when (cameraMode) {
        CameraMode.PHOTO, CameraMode.PRO -> {
            val isPro = cameraMode == CameraMode.PRO
            // Enable ZSL when requested by the user and supported by the camera
            val photoCaptureMode = when (
                val requestedCaptureMode = preferencesRepository.photoCaptureMode.value
            ) {
                ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY -> when (
                    !isPro &&
                            preferencesRepository.enableZsl.value &&
                            camera.supportsZsl
                ) {
                    true -> ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                    false -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                }

                ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG -> {
                    if (isPro) {
                        ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                    } else {
                        requestedCaptureMode
                    }
                }

                else -> requestedCaptureMode
            }

            val extensionMode = PhotoCapabilityPolicy.extensionMode(
                requested = preferencesRepository.photoEffect.value,
                supported = camera.supportedExtensionModes,
                isPro = isPro,
            )
            val requestedPhotoOutputFormat = photoOutputFormatFor(
                camera = camera,
                extensionMode = extensionMode,
                isPro = isPro,
            )
            CameraConfiguration.Photo(
                camera = camera,
                cameraMode = cameraMode,
                extensionMode = extensionMode,
                camera2Options = buildPhotoCamera2Options(camera, photoCaptureMode),
                photoCaptureMode = photoCaptureMode,
                photoAspectRatio = preferencesRepository.photoAspectRatio.value,
                enableHighResolution = overlaysRepository.enableHighResolution,
                photoOutputFormat = requestedPhotoOutputFormat,
            )
        }

        CameraMode.VIDEO, CameraMode.SLOW_MOTION -> {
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
            val vendorHdrSupported = VendorVideoHdrPolicy.supports(
                cameraMode = cameraMode,
                dynamicRange = videoDynamicRange,
                cameraSupportsVendorVideoHdr = camera.supportsVendorVideoHdr,
            )
            val vendorHdrEnabled = VendorVideoHdrPolicy.effective(
                requested = preferencesRepository.vendorVideoHdr.value,
                supports = vendorHdrSupported,
            )

            CameraConfiguration.Video(
                camera = camera,
                cameraMode = cameraMode,
                camera2Options = buildVideoCamera2Options(camera),
                videoQuality = videoQuality,
                videoFrameRate = videoFrameRate,
                videoDynamicRange = videoDynamicRange,
                videoMirrorMode = preferencesRepository.videoMirrorMode.value,
                enableVideoStabilization = preferencesRepository.videoStabilization.value,
                vendorHdrEnabled = vendorHdrEnabled,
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

    private suspend fun reconcilePreferenceConfiguration() {
        while (currentCoroutineContext().isActive) {
            combine(
                cameraState,
                isStoppingVideoRecording,
                videoRecordingIsSlowMotion,
                cameraConfiguration,
            ) { state, stopping, slowRecording, configuration ->
                PreferenceReconciliationPolicy.canApply(
                    cameraState = state,
                    stopping = stopping,
                    slowMotionRecording = slowRecording,
                    cameraMode = configuration.cameraMode,
                )
            }.first { it }

            val applied = rebindMutex.withLock {
                currentCoroutineContext().ensureActive()

                val current = _cameraConfiguration.value ?: return@withLock false
                if (!PreferenceReconciliationPolicy.canApply(
                        cameraState = cameraState.value,
                        stopping = isStoppingVideoRecording.value,
                        slowMotionRecording = videoRecordingIsSlowMotion.value,
                        cameraMode = current.cameraMode,
                    ) ||
                    !canRestartCamera() ||
                    isSlowMotionOwned
                ) {
                    return@withLock false
                }

                val updated = createInitialCameraConfiguration(
                    camera = current.camera,
                    cameraMode = current.cameraMode,
                )
                if (updated == current) {
                    return@withLock true
                }

                publishCameraConfiguration(updated)
                _cameraConfiguration.value == updated
            }
            if (applied) {
                return
            }
        }
    }

    /**
     * Reconfigure the camera session. This helper method will also handle concurrency.
     *
     * @param block A block that will be executed with the current [CameraConfiguration] and should
     *   return a new one.
     */
    private inline fun <reified T : CameraConfiguration> updateConfiguration(
        allowSlowMotionExit: Boolean = false,
        block: (T) -> CameraConfiguration,
    ): Boolean {
        if (videoRecordingIsSlowMotion.value ||
            isStoppingVideoRecording.value ||
            (isSlowMotionSelected && !allowSlowMotionExit) ||
            !canRestartCamera()
        ) {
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

        private const val MODE_SELECTION_SETTLE_TIMEOUT_MS = 1_000L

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
