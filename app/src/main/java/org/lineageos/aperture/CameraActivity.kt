/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.ColorDrawable
import android.icu.text.DecimalFormat
import android.net.Uri
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MirrorMode
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.ScreenFlashView
import androidx.camera.viewfinder.core.ZoomGestureDetector
import androidx.exifinterface.media.ExifInterface
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.children
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.asFlow
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import coil3.request.fallback
import coil3.size.Scale
import coil3.video.VideoFrameDecoder
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.slider.Slider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import org.lineageos.aperture.ext.camera2CameraControl
import org.lineageos.aperture.ext.flashMode
import org.lineageos.aperture.ext.mapToRange
import org.lineageos.aperture.ext.px
import org.lineageos.aperture.ext.scale
import org.lineageos.aperture.ext.setColorCorrectionAberrationMode
import org.lineageos.aperture.ext.setDistortionCorrectionMode
import org.lineageos.aperture.ext.setEdgeMode
import org.lineageos.aperture.ext.setFrameRate
import org.lineageos.aperture.ext.setHotPixelMode
import org.lineageos.aperture.ext.setManualControls
import org.lineageos.aperture.ext.setNoiseReductionMode
import org.lineageos.aperture.ext.setPadding
import org.lineageos.aperture.ext.setShadingMode
import org.lineageos.aperture.ext.setVideoHdrMode
import org.lineageos.aperture.ext.setVideoStabilizationMode
import org.lineageos.aperture.ext.slideDown
import org.lineageos.aperture.ext.slideUp
import org.lineageos.aperture.ext.smoothRotate
import org.lineageos.aperture.ext.transform
import org.lineageos.aperture.ext.updateBarsVisibility
import org.lineageos.aperture.models.AssistantIntent
import org.lineageos.aperture.models.CameraConfiguration
import org.lineageos.aperture.models.CameraFacing
import org.lineageos.aperture.models.CameraMode
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.models.CaptureRequestSession
import org.lineageos.aperture.models.Event
import org.lineageos.aperture.models.FlashMode
import org.lineageos.aperture.models.GestureAction
import org.lineageos.aperture.models.GridMode
import org.lineageos.aperture.models.HardwareKey
import org.lineageos.aperture.models.HdrBurstPolicy
import org.lineageos.aperture.models.HdrFusionPolicy
import org.lineageos.aperture.models.HdrProcessingConfig
import org.lineageos.aperture.models.ManualControlPresets
import org.lineageos.aperture.models.ManualControls
import org.lineageos.aperture.models.ManualExposurePolicy
import org.lineageos.aperture.models.ManualPhotoReleasePolicy
import org.lineageos.aperture.models.ModeChrome
import org.lineageos.aperture.models.MediaType
import org.lineageos.aperture.models.Permission
import org.lineageos.aperture.models.PermissionState
import org.lineageos.aperture.models.PhotoCapabilityPolicy
import org.lineageos.aperture.models.PhotoOutputFormat
import org.lineageos.aperture.models.PreviewAspectRatio
import org.lineageos.aperture.models.ProDropdownGeometry
import org.lineageos.aperture.models.ProToolbarReveal
import org.lineageos.aperture.models.RepeatingRequestCache
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ThermalStatus
import org.lineageos.aperture.models.TimerMode
import org.lineageos.aperture.models.VideoDynamicRange
import org.lineageos.aperture.models.VideoMirrorMode
import org.lineageos.aperture.models.VideoStabilizationPolicy
import org.lineageos.aperture.models.WhiteBalance
import org.lineageos.aperture.ui.dialogs.LocationPermissionsDialog
import org.lineageos.aperture.ui.dialogs.QrBottomSheetDialog
import org.lineageos.aperture.ui.views.AdaptiveToolbarRow
import org.lineageos.aperture.ui.views.CameraModeSelectorLayout
import org.lineageos.aperture.ui.views.CapturePreviewLayout
import org.lineageos.aperture.ui.views.CountDownView
import org.lineageos.aperture.ui.views.GridView
import org.lineageos.aperture.ui.views.HorizontalSlider
import org.lineageos.aperture.ui.views.IslandView
import org.lineageos.aperture.ui.views.LensSelectorLayout
import org.lineageos.aperture.ui.views.LevelerView
import org.lineageos.aperture.ui.views.PreviewBlurView
import org.lineageos.aperture.ui.views.VerticalSlider
import org.lineageos.aperture.utils.ExifUtils
import org.lineageos.aperture.utils.GoogleLensUtils
import org.lineageos.aperture.utils.HdrBracketPipeline
import org.lineageos.aperture.utils.HdrBurstCollector
import org.lineageos.aperture.utils.HdrCamera2Session
import org.lineageos.aperture.utils.HdrFusion
import org.lineageos.aperture.utils.HdrPhotoCaptureHandler
import org.lineageos.aperture.utils.HdrPhotoRequest
import org.lineageos.aperture.utils.HdrPreviewRestoration
import org.lineageos.aperture.utils.HdrPhotoSession
import org.lineageos.aperture.utils.ManualPhotoCaptureHandler
import org.lineageos.aperture.utils.ManualPhotoRequest
import org.lineageos.aperture.utils.ManualPhotoSession
import org.lineageos.aperture.utils.PermissionsManager
import org.lineageos.aperture.utils.ShortcutsUtils
import org.lineageos.aperture.utils.SlowMotionSession
import org.lineageos.aperture.utils.StorageUtils
import org.lineageos.aperture.utils.TimeUtils
import org.lineageos.aperture.utils.exposureOptions
import org.lineageos.aperture.utils.whiteBalanceLockOptions
import org.lineageos.aperture.viewmodels.CameraViewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToLong
import androidx.camera.core.CameraState as CameraXCameraState

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class, ExperimentalZeroShutterLag::class)
open class CameraActivity : AppCompatActivity(R.layout.activity_camera) {
    // View models
    private val viewModel by viewModels<CameraViewModel>()

    // Views
    private val aspectRatioButton by lazy { findViewById<Button>(R.id.aspectRatioButton) }
    private val cameraModeSelectorLayout by lazy { findViewById<CameraModeSelectorLayout>(R.id.cameraModeSelectorLayout) }
    private val capturePreviewLayout by lazy { findViewById<CapturePreviewLayout>(R.id.capturePreviewLayout) }
    private val countDownView by lazy { findViewById<CountDownView>(R.id.countDownView) }
    private val effectButton by lazy { findViewById<Button>(R.id.effectButton) }
    private val exposureLevel by lazy { findViewById<VerticalSlider>(R.id.exposureLevel) }
    private val flashButton by lazy { findViewById<ImageButton>(R.id.flashButton) }
    private val flipCameraButton by lazy { findViewById<ImageButton>(R.id.flipCameraButton) }
    private val galleryButtonCardView by lazy { findViewById<CardView>(R.id.galleryButtonCardView) }
    private val galleryButtonIconImageView by lazy { findViewById<ImageView>(R.id.galleryButtonIconImageView) }
    private val galleryButtonPreviewImageView by lazy { findViewById<ImageView>(R.id.galleryButtonPreviewImageView) }
    private val googleLensButton by lazy { findViewById<ImageButton>(R.id.googleLensButton) }
    private val gridButton by lazy { findViewById<Button>(R.id.gridButton) }
    private val gridView by lazy { findViewById<GridView>(R.id.gridView) }
    private val islandView by lazy { findViewById<IslandView>(R.id.islandView) }
    private val lensSelectorLayout by lazy { findViewById<LensSelectorLayout>(R.id.lensSelectorLayout) }
    private val levelerView by lazy { findViewById<LevelerView>(R.id.levelerView) }
    private val mainLayout by lazy { findViewById<ConstraintLayout>(R.id.mainLayout) }
    private val manualButtons by lazy {
        mapOf(
            ManualControlPresets.Parameter.ISO to findViewById<Button>(R.id.manualIsoButton),
            ManualControlPresets.Parameter.SHUTTER to findViewById<Button>(R.id.manualShutterButton),
            ManualControlPresets.Parameter.WHITE_BALANCE to findViewById<Button>(R.id.manualWhiteBalanceButton),
            ManualControlPresets.Parameter.FOCUS to findViewById<Button>(R.id.manualFocusButton),
        )
    }
    private val micButton by lazy { findViewById<Button>(R.id.micButton) }
    private val photoUltraHdrButton by lazy { findViewById<Button>(R.id.photoUltraHdrButton) }
    private val photoHdrButton by lazy { findViewById<Button>(R.id.photoHdrButton) }
    private val previewBlurView by lazy { findViewById<PreviewBlurView>(R.id.previewBlurView) }
    private val hdrPreviewSurface by lazy { findViewById<SurfaceView>(R.id.hdrPreviewSurface) }
    private val proButton by lazy { findViewById<ImageButton>(R.id.proButton) }
    private val proChevron by lazy { findViewById<ImageView>(R.id.proChevron) }
    private val proDropdownBackground by lazy { findViewById<View>(R.id.proDropdownBackground) }
    private val proDropdownContainer by lazy { findViewById<FrameLayout>(R.id.proDropdownContainer) }
    private val proOptionsButton by lazy { findViewById<FrameLayout>(R.id.proOptionsButton) }
    private val proTopBarButtons by lazy { findViewById<AdaptiveToolbarRow>(R.id.proTopBarButtons) }
    private val proTopBarLayout by lazy { findViewById<HorizontalScrollView>(R.id.proTopBarLayout) }
    private val screenFlashView by lazy { findViewById<ScreenFlashView>(R.id.screenFlashView) }
    private val secondaryBottomBarLayout by lazy { findViewById<ConstraintLayout>(R.id.secondaryBottomBarLayout) }
    private val secondaryTopBarButtons by lazy { findViewById<AdaptiveToolbarRow>(R.id.secondaryTopBarButtons) }
    private val secondaryTopBarLayout by lazy { findViewById<HorizontalScrollView>(R.id.secondaryTopBarLayout) }
    private val settingsButton by lazy { findViewById<Button>(R.id.settingsButton) }
    private val shutterButton by lazy { findViewById<ImageButton>(R.id.shutterButton) }
    private val timerButton by lazy { findViewById<Button>(R.id.timerButton) }
    private val videoFrameRateButton by lazy { findViewById<Button>(R.id.videoFrameRateButton) }
    private val videoQualityButton by lazy { findViewById<Button>(R.id.videoQualityButton) }
    private val videoRecordingStateButton by lazy { findViewById<ImageButton>(R.id.videoRecordingStateButton) }
    private val videoDynamicRangeButton by lazy { findViewById<Button>(R.id.videoDynamicRangeButton) }
    private val videoVendorHdrButton by lazy { findViewById<Button>(R.id.videoVendorHdrButton) }
    private val videoStabilizationButton by lazy { findViewById<Button>(R.id.videoStabilizationButton) }
    private val viewFinder by lazy { findViewById<PreviewView>(R.id.viewFinder) }
    private val viewFinderFocus by lazy { findViewById<ImageView>(R.id.viewFinderFocus) }
    private val zoomLevel by lazy { findViewById<HorizontalSlider>(R.id.zoomLevel) }

    // System services
    private val keyguardManager by lazy { getSystemService(KeyguardManager::class.java) }

    /**
     * The currently shown URI.
     */
    private var galleryButtonUri: Uri? = null

    private var wasSlowMotionRecording = false

    /**
     * Camera mode the mode owned UI currently displays.
     *
     * Mode driven toolbars follow the selected mode immediately instead of waiting for the
     * camera to publish the applied configuration.
     */
    private val displayedCameraMode by lazy {
        MutableStateFlow(viewModel.cameraMode.value)
    }

    private var pendingChromeMode: CameraMode? = null
    private var previewBlurAnimator: ValueAnimator? = null
    private val bindingRestart = MutableStateFlow(0)
    private var manualPhotoJob: Job? = null
    private var manualPhotoCaptureHandler: ManualPhotoCaptureHandler? = null
    private var hdrPhotoJob: Job? = null
    private var hdrPhotoCaptureHandler: HdrPhotoCaptureHandler? = null
    private data class PendingPhotoZoom(
        val cameraId: String,
        val ratio: Float,
    )
    private var pendingOrdinaryZoom: PendingPhotoZoom? = null
    private data class PendingManualRelease(
        val revision: Long,
        val provider: androidx.camera.lifecycle.ProcessCameraProvider,
        val session: ManualPhotoSession,
    )
    private var pendingManualRelease: PendingManualRelease? = null
    private val manualPhotoReleasePolicy = ManualPhotoReleasePolicy()

    private data class PendingHdrRelease(
        val revision: Long,
        val release: suspend () -> Boolean,
    )
    private var pendingHdrRelease: PendingHdrRelease? = null
    private val hdrPhotoReleasePolicy = ManualPhotoReleasePolicy()
    private val hdrPreviewRestoration = HdrPreviewRestoration()
    private val hdrCaptureExecutor = Dispatchers.Default.asExecutor()

    private data class HdrAcquisition(
        val orientation: Int,
        val bracket: HdrFusionPolicy.Bracket,
    )

    private data class DecodedHdrFrame(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
        val sampleSize: Int,
        val exposureTimeNs: Long?,
        val sensitivity: Int,
        val sensorTimestampNs: Long? = null,
    )

    private object DiscardHdrOutput : OutputStream() {
        override fun write(value: Int) = Unit

        override fun write(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ) = Unit
    }

    private data class ManualToolbarSnapshot(
        val cameraMode: CameraMode,
        val cameraState: CameraState,
        val captureRequestReady: Boolean,
        val limits: ManualControls.Limits?,
        val state: CaptureRequestSession.State<CameraConfiguration, ManualControls>?,
    )

    private var manualToolbarRevision: Long? = null

    private enum class OptionsToolbar {
        PHOTO,
        PRO,
    }

    private var openOptionsToolbar: OptionsToolbar? = null
    private val proToolbarReveal = ProToolbarReveal()
    private var proDropdownProgress = 0f
    private var proDropdownAnimator: ValueAnimator? = null
    private var proDropdownRequestGeneration = 0
    private var pendingProToolbarScroll = false
    private val proDropdownClip = Rect()
    private var safeInsetTop = 0
    private var safeInsetLeft = 0
    private var safeInsetRight = 0

    private val optionsToolbarBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (openOptionsToolbar != null) {
                setOpenOptionsToolbar(null)
            }
        }
    }

    /**
     * Medias captured from secure activity will be stored here
     * NOTE: Order is important, the first element is the newest one.
     */
    private val secureMediaUris = ArrayDeque<Uri>()

    // QR
    private val qrBottomSheetDialog by lazy { QrBottomSheetDialog(this) }
    private val isGoogleLensAvailable by lazy { GoogleLensUtils.isGoogleLensAvailable(this) }

    private var viewFinderTouchEvent: MotionEvent? = null
    private val gestureDetector by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                viewFinderTouchEvent = if (viewModel.isSlowMotionOwned) null else e
                return false
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
            ): Boolean {
                return e1?.let {
                    if (!handler.hasMessages(MSG_ON_PINCH_TO_ZOOM) &&
                        abs(it.x - e2.x) > 75 * resources.displayMetrics.density
                    ) {
                        if (viewModel.inSingleCaptureMode.value ||
                            viewModel.cameraState.value != CameraState.IDLE
                        ) {
                            return@let true
                        }
                        viewModel.setSlowMotionLaunchAllowed(isSlowMotionLaunchAllowed())
                        if (e2.x > it.x) {
                            // Left to right
                            viewModel.previousCameraMode()
                        } else {
                            // Right to left
                            viewModel.nextCameraMode()
                        }
                    }
                    true
                } ?: false
            }
        })
    }
    private val zoomGestureDetector by lazy {
        ZoomGestureDetector(this) {
            when (it) {
                is ZoomGestureDetector.ZoomEvent.Begin -> {
                    zoomGestureDetectorIsInProgress = true
                }

                is ZoomGestureDetector.ZoomEvent.Move -> {
                    viewModel.cameraController.onPinchToZoom(it.incrementalScaleFactor)
                    handler.removeMessages(MSG_ON_PINCH_TO_ZOOM)
                    handler.sendMessageDelayed(handler.obtainMessage(MSG_ON_PINCH_TO_ZOOM), 500)
                }

                is ZoomGestureDetector.ZoomEvent.End -> {
                    zoomGestureDetectorIsInProgress = false
                }
            }
            true
        }
    }
    private var zoomGestureDetectorIsInProgress = false

    private val handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            super.handleMessage(msg)
            when (msg.what) {
                MSG_HIDE_ZOOM_SLIDER -> {
                    zoomLevel.isVisible = false
                }

                MSG_HIDE_FOCUS_RING -> {
                    viewFinderFocus.isVisible = false
                }

                MSG_HIDE_EXPOSURE_SLIDER -> {
                    exposureLevel.isVisible = false
                }
            }
        }
    }

    private val slowMotionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (viewModel.cameraMode.value == CameraMode.SLOW_MOTION ||
                viewModel.isSlowMotionOwned
            ) {
                viewModel.requestSlowMotionExit()
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    // Permissions
    private val permissionsManager = PermissionsManager(this)

    private val locationPermissionsDialog by lazy {
        LocationPermissionsDialog(this).also {
            it.onResultCallback = { result ->
                if (result) {
                    lifecycleScope.launch {
                        val permissionState = permissionsManager.requestPermission(
                            Permission.LOCATION
                        )
                        viewModel.setSaveLocation(permissionState == PermissionState.GRANTED)
                    }
                } else {
                    viewModel.setSaveLocation(false)
                }
            }
        }
    }

    private val forceTorchSnackbar by lazy {
        Snackbar.make(
            secondaryBottomBarLayout, R.string.force_torch_help, Snackbar.LENGTH_INDEFINITE
        )
            .setAnchorView(secondaryBottomBarLayout)
            .setAction(android.R.string.ok) {
                viewModel.setForceModeHelpShown(true)
            }
    }

    enum class ShutterAnimation(val resourceId: Int) {
        InitPhoto(R.drawable.avd_photo_capture),
        InitVideo(R.drawable.avd_mode_video_photo),

        PhotoCapture(R.drawable.avd_photo_capture),
        PhotoToVideo(R.drawable.avd_mode_photo_video),

        VideoToPhoto(R.drawable.avd_mode_video_photo),
        VideoStart(R.drawable.avd_video_start),
        VideoEnd(R.drawable.avd_video_end),
    }

    enum class VideoRecordingStateAnimation(val resourceId: Int) {
        Init(R.drawable.avd_video_recording_pause),
        ResumeToPause(R.drawable.avd_video_recording_pause),
        PauseToResume(R.drawable.avd_video_recording_resume),
    }

    private val intentActions = mapOf(
        // Intents
        MediaStore.ACTION_IMAGE_CAPTURE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
            viewModel.inSingleCaptureMode.value = true
        },
        MediaStore.ACTION_IMAGE_CAPTURE_SECURE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
            viewModel.inSingleCaptureMode.value = true
        },
        MediaStore.ACTION_VIDEO_CAPTURE to {
            viewModel.initialCameraMode = CameraMode.VIDEO
            viewModel.inSingleCaptureMode.value = true
        },
        MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA to {
            viewModel.initialCameraMode = CameraMode.PHOTO
        },
        MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
        },
        MediaStore.INTENT_ACTION_VIDEO_CAMERA to {
            viewModel.initialCameraMode = CameraMode.VIDEO
        },

        // Shortcuts
        ShortcutsUtils.SHORTCUT_ID_SELFIE to {
            viewModel.initialCameraMode = CameraMode.PHOTO
            viewModel.initialCameraFacing = CameraFacing.FRONT
        },
        ShortcutsUtils.SHORTCUT_ID_VIDEO to {
            viewModel.initialCameraMode = CameraMode.VIDEO
            viewModel.initialCameraFacing = CameraFacing.BACK
        },
        ShortcutsUtils.SHORTCUT_ID_QR to {
            viewModel.initialCameraMode = CameraMode.QR
        },
    )
    private val assistantIntent
        get() = AssistantIntent.fromIntent(intent)
    private val launchedViaVoiceIntent
        get() = isVoiceInteractionRoot && intent.hasCategory(Intent.CATEGORY_VOICE)

    @Suppress("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            manualPhotoReleasePolicy.captureInheritedRevision(
                viewModel.manualPhotoOwnershipRevision()
            )
            hdrPhotoReleasePolicy.captureInheritedRevision(
                viewModel.hdrPhotoOwnershipRevision()
            )
        }
        setupManualToolbar()

        viewModel.manualPhotoCaptureHandler = ManualPhotoCaptureHandler { request ->
            if (manualPhotoJob?.isActive == true) {
                false
            } else {
                manualPhotoJob = lifecycleScope.launch {
                    executeManualPhotoCapture(request)
                }
                true
            }
        }.also {
            manualPhotoCaptureHandler = it
        }

        viewModel.hdrPhotoCaptureHandler = HdrPhotoCaptureHandler { request ->
            if (hdrPhotoJob?.isActive == true) {
                false
            } else {
                hdrPhotoJob = lifecycleScope.launch {
                    executeHdrPhotoCapture(request)
                }
                true
            }
        }.also {
            hdrPhotoCaptureHandler = it
        }

        onBackPressedDispatcher.addCallback(this, slowMotionBackCallback)
        onBackPressedDispatcher.addCallback(this, optionsToolbarBackCallback)

        // Enable edge-to-edge
        enableEdgeToEdge()

        // Hide the status bars
        window.updateBarsVisibility(
            WindowInsetsControllerCompat.BEHAVIOR_DEFAULT,
            statusBars = false,
        )

        // Force dark navigation bar
        WindowCompat.getInsetsController(window, window.decorView)
            .isAppearanceLightNavigationBars = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
            && keyguardManager.isKeyguardLocked
        ) {
            setShowWhenLocked(true)

            @Suppress("SourceLockedOrientationActivity")
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        // Register shortcuts
        ShortcutsUtils.registerShortcuts(this)

        // Initialize initial camera mode
        overrideInitialCameraMode()?.let {
            viewModel.initialCameraMode = it
        }

        // Handle intent
        intent.action?.let {
            intentActions[it]?.invoke()
        }

        // Handle assistant intent
        assistantIntent?.useFrontCamera?.let {
            viewModel.initialCameraFacing = if (it) {
                CameraFacing.FRONT
            } else {
                CameraFacing.BACK
            }
        }

        // Setup window insets
        ViewCompat.setOnApplyWindowInsetsListener(mainLayout) { _, windowInsets ->
            val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val safeInsets = windowInsets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )

            cameraModeSelectorLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = insets.bottom
                leftMargin = insets.left
                rightMargin = insets.right
            }

            capturePreviewLayout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = insets.bottom
                leftMargin = insets.left
                rightMargin = insets.right
            }

            safeInsetTop = safeInsets.top
            safeInsetLeft = safeInsets.left
            safeInsetRight = safeInsets.right
            proDropdownContainer.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = safeInsets.left
                rightMargin = safeInsets.right
            }
            proOptionsButton.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = safeInsets.left
                rightMargin = safeInsets.right
            }
            updateProDropdownPlacement()

            windowInsets
        }

        mainLayout.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateProDropdownPlacement()
        }
        islandView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateProDropdownPlacement()
        }
        islandView.onVisibilityChangedCallback = {
            updateProDropdownPlacement()
        }
        proTopBarLayout.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateProDropdownPlacement()
        }
        proDropdownBackground.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            renderProDropdown(proDropdownProgress)
        }
        proDropdownContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            renderProDropdown(proDropdownProgress)
        }
        proOptionsButton.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: AccessibilityNodeInfo,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }

        // Set secondary top bar button callbacks
        aspectRatioButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cyclePhotoAspectRatio()
        }
        videoQualityButton.setOnClickListener {
            when (viewModel.cameraMode.value) {
                CameraMode.SLOW_MOTION -> viewModel.cycleSlowMotionQuality()
                CameraMode.VIDEO -> {
                    if (!viewModel.isSlowMotionOwned) {
                        viewModel.cycleVideoQuality()
                    }
                }
                else -> Unit
            }
        }
        videoFrameRateButton.setOnClickListener {
            when (viewModel.cameraMode.value) {
                CameraMode.SLOW_MOTION -> viewModel.cycleSlowMotionFrameRate()
                CameraMode.VIDEO -> {
                    if (!viewModel.isSlowMotionOwned) {
                        viewModel.cycleVideoFrameRate()
                    }
                }
                else -> Unit
            }
        }
        videoDynamicRangeButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleVideoDynamicRange()
        }
        videoVendorHdrButton.setOnClickListener {
            viewModel.toggleVendorVideoHdr()
        }
        videoStabilizationButton.setOnClickListener {
            viewModel.toggleVideoStabilization()
        }
        effectButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleExtensionMode()
        }
        photoUltraHdrButton.setOnClickListener {
            viewModel.togglePhotoUltraHdr()
        }
        photoHdrButton.setOnClickListener {
            viewModel.togglePhotoHdr()
        }
        gridButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned ||
                (viewModel.cameraMode.value == CameraMode.SLOW_MOTION &&
                    viewModel.cameraState.value == CameraState.IDLE)
            ) {
                viewModel.cycleGridMode()
            }
        }
        timerButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.toggleTimerMode()
        }
        micButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.toggleVideoMicrophoneEnabled()
        }
        settingsButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned ||
                (viewModel.cameraMode.value == CameraMode.SLOW_MOTION &&
                    viewModel.cameraState.value == CameraState.IDLE)
            ) {
                openSettings()
            }
        }

        // Set secondary bottom bar button callbacks
        proButton.setOnClickListener {
            toggleOptionsToolbar(OptionsToolbar.PHOTO)
        }
        proOptionsButton.setOnClickListener {
            toggleOptionsToolbar(OptionsToolbar.PRO)
        }
        googleLensButton.setOnClickListener {
            dismissKeyguardAndRun {
                GoogleLensUtils.launchGoogleLens(this)
            }
        }
        flashButton.setOnClickListener {
            viewModel.cycleFlashMode(false)
        }
        flashButton.setOnLongClickListener {
            if (viewModel.cameraMode.value == CameraMode.SLOW_MOTION) {
                true
            } else {
                viewModel.cycleFlashMode(true)
            }
        }

        // Observe manual focus
        viewFinder.setOnTouchListener { _, event ->
            if (viewModel.isSlowMotionOwned) {
                viewFinderTouchEvent = null
                if (viewModel.cameraState.value == CameraState.IDLE) {
                    gestureDetector.onTouchEvent(event)
                }
                return@setOnTouchListener true
            }
            if (zoomGestureDetector.onTouchEvent(event) && zoomGestureDetectorIsInProgress) {
                return@setOnTouchListener true
            }
            return@setOnTouchListener gestureDetector.onTouchEvent(event)
        }
        viewFinder.setOnClickListener {
            if (openOptionsToolbar != null) {
                setOpenOptionsToolbar(null)
                return@setOnClickListener
            }
            if (viewModel.isSlowMotionOwned) {
                return@setOnClickListener
            }
            if (viewModel.manualControls.value == null) {
                // Reset exposure level to 0 EV
                viewModel.setExposureCompensationLevel(0.5f)

                exposureLevel.isVisible = true
                handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
                handler.sendMessageDelayed(handler.obtainMessage(MSG_HIDE_EXPOSURE_SLIDER), 2000)
            }
        }

        // Observe preview stream state
        viewFinder.previewStreamState.observe(this) {
            when (it) {
                PreviewView.StreamState.STREAMING -> {
                    if (hdrPreviewRestoration.hasCover) {
                        return@observe
                    }

                    // Reveal the freshly bound preview
                    revealPreview()

                    // Issue capture if requested via assistant
                    if ((launchedViaVoiceIntent || assistantIntent?.cameraOpenOnly != null)
                        && assistantIntent?.cameraOpenOnly != true
                    ) {
                        shutterButton.performClick()
                    }
                }

                else -> {}
            }
        }

        zoomLevel.onProgressChangedByUser = {
            if (!viewModel.isSlowMotionOwned) {
                viewModel.cameraController.setLinearZoom(it)
            }
        }
        zoomLevel.textFormatter = {
            "%.1fx".format(viewModel.zoomState.value?.zoomRatio)
        }

        // Set expose level callback & text formatter
        exposureLevel.onProgressChangedByUser = {
            if (viewModel.manualControls.value == null &&
                !viewModel.isSlowMotionOwned
            ) {
                viewModel.setExposureCompensationLevel(it)

                handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
                handler.sendMessageDelayed(handler.obtainMessage(MSG_HIDE_EXPOSURE_SLIDER), 2000)
            }
        }

        // Set primary bar button callbacks
        flipCameraButton.setOnClickListener { viewModel.flipCamera() }

        videoRecordingStateButton.setOnClickListener {
            viewModel.onVideoRecordingStateButtonPress()
        }

        shutterButton.setOnClickListener {
            if (viewModel.cameraMode.value == CameraMode.SLOW_MOTION) {
                triggerSlowMotionRecordingAction()
                return@setOnClickListener
            }
            // Shutter animation
            when (viewModel.cameraMode.value) {
                CameraMode.PRO,
                CameraMode.PHOTO -> {
                    if (viewModel.cameraState.value != CameraState.IDLE ||
                        !viewModel.captureRequestReady.value
                    ) {
                        return@setOnClickListener
                    }

                    startShutterAnimation(ShutterAnimation.PhotoCapture)
                }

                CameraMode.VIDEO -> {
                    if (countDownView.cancelCountDown()) {
                        viewModel.cameraState.value = CameraState.IDLE
                        startShutterAnimation(ShutterAnimation.VideoEnd)
                        return@setOnClickListener
                    }
                    if (viewModel.cameraState.value == CameraState.IDLE) {
                        startShutterAnimation(ShutterAnimation.VideoStart)
                    }
                }

                CameraMode.SLOW_MOTION,
                CameraMode.QR -> {}
            }

            startTimerAndRun {
                when (viewModel.cameraMode.value) {
                    CameraMode.PRO,
                    CameraMode.PHOTO -> viewModel.takePhoto()

                    CameraMode.VIDEO -> viewModel.captureVideo()

                    else -> {}
                }
            }
        }

        galleryButtonCardView.setOnClickListener { openGallery() }

        // Set lens switching callback
        lensSelectorLayout.onCameraChangeCallback = {
            viewModel.selectCamera(it)
        }
        lensSelectorLayout.onZoomRatioChangeCallback = {
            viewModel.smoothZoom(it)
        }
        lensSelectorLayout.onResetZoomRatioCallback = {
            viewModel.resetZoom()
        }

        // Set capture preview callback
        capturePreviewLayout.onChoiceCallback = { input ->
            when (input) {
                null -> {
                    capturePreviewLayout.isVisible = false
                }

                is InputStream,
                is Uri -> sendIntentResultAndExit(input)

                else -> throw Exception("Invalid input")
            }
        }

        // Set mode selector callback
        cameraModeSelectorLayout.onModeSelectedCallback = { mode ->
            viewModel.setSlowMotionLaunchAllowed(isSlowMotionLaunchAllowed())
            viewModel.setCameraMode(mode)
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.modeSelection.collectLatest { selection ->
                    cameraModeSelectorLayout.applyModeSelection(
                        selection.generation,
                        selection.requested,
                    )
                    applyModeChromeSelection(selection)
                }
            }
        }

        // Bind viewfinder and preview blur view
        previewBlurView.previewView = viewFinder

        // Observe QR dialog dismiss
        qrBottomSheetDialog.setOnDismissListener {
            viewModel.onQrDialogDismissed()
        }

        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                permissionsManager.withPermissionGranted(Permission.CAMERA) {
                    loadData()
                }
            }
        }

        // Also collect location
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                permissionsManager.withPermissionGranted(Permission.LOCATION) {
                    viewModel.location.collect()
                }
            }
        }

        // Check for permissions
        lifecycleScope.launch {
            permissionsManager.permissionStateFlow(
                Permission.CAMERA
            ).collectLatest { permissionState ->
                if (permissionState != PermissionState.GRANTED) {
                    viewModel.interruptSlowMotion()
                    when (permissionsManager.requestPermission(Permission.CAMERA)) {
                        PermissionState.GRANTED -> {
                            // This is a good time to ask the user for location permissions
                            if (viewModel.saveLocation.value == null) {
                                locationPermissionsDialog.show()
                            }
                        }

                        else -> {
                            Toast.makeText(
                                this@CameraActivity,
                                R.string.app_permissions_toast,
                                Toast.LENGTH_LONG,
                            ).show()
                            finish()
                        }
                    }
                }
            }
        }

        // Initialize stuff after camera permissions are granted
        lifecycleScope.launch {
            queueSetupWithCameraPermissions()
        }
    }

    override fun onStop() {
        pendingChromeMode = null
        proToolbarReveal.reset()
        setOpenOptionsToolbar(null, animate = false)
        if (viewModel.isSlowMotionOwned) {
            viewModel.interruptSlowMotion()
        }
        manualPhotoJob?.cancel()
        hdrPhotoJob?.cancel()
        slowMotionBackCallback.isEnabled = false
        optionsToolbarBackCallback.isEnabled = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        viewModel.setSlowMotionLaunchAllowed(isSlowMotionLaunchAllowed())
        lifecycleScope.launch {
            retryManualPhotoRelease()
            retryHdrPhotoRelease()
        }
    }

    override fun onDestroy() {
        manualPhotoCaptureHandler?.let { handler ->
            if (viewModel.manualPhotoCaptureHandler === handler) {
                viewModel.manualPhotoCaptureHandler = null
            }
        }
        hdrPhotoCaptureHandler?.let { handler ->
            if (viewModel.hdrPhotoCaptureHandler === handler) {
                viewModel.hdrPhotoCaptureHandler = null
            }
        }
        pendingManualRelease?.let { pending ->
            pendingManualRelease = null
            finishManualPhotoRelease(pending.revision)
        }
        pendingHdrRelease?.let { pending ->
            pendingHdrRelease = null
            finishHdrPhotoRelease(pending.revision)
        }
        // Detach CameraController from ScreenFlashView
        screenFlashView.setController(null)

        // Detach CameraController from PreviewView
        viewFinder.controller = null

        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?) = when (capturePreviewLayout.isVisible) {
        true -> super.onKeyDown(keyCode, event)
        false -> handleHardwareKeyDown(keyCode, event) ?: super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?) = when (capturePreviewLayout.isVisible) {
        true -> super.onKeyUp(keyCode, event)
        false -> handleHardwareKeyUp(keyCode, event) ?: super.onKeyUp(keyCode, event)
    }

    /**
     * This is a method that can be overridden to set the initial camera mode and facing.
     * It's gonna have priority over shared preferences and intents.
     */
    protected open fun overrideInitialCameraMode(): CameraMode? = null

    private fun CoroutineScope.loadData() {
        launch {
            viewModel.event.collect { event ->
                when (event) {
                    is Event.NoCamera -> noCamera()

                    is Event.ShowForceTorchHelp -> if (!forceTorchSnackbar.isShownOrQueued) {
                        forceTorchSnackbar.show()
                    }

                    is Event.ManualControlsError -> {
                        Snackbar.make(
                            secondaryBottomBarLayout,
                            R.string.manual_controls_error,
                            when (event.persistent) {
                                true -> Snackbar.LENGTH_INDEFINITE
                                false -> Snackbar.LENGTH_LONG
                            },
                        )
                            .setAnchorView(secondaryBottomBarLayout)
                            .setAction(android.R.string.ok) {}
                            .show()
                    }

                    Event.CameraConfigurationError -> {
                        Snackbar.make(
                            secondaryBottomBarLayout,
                            R.string.camera_configuration_error,
                            Snackbar.LENGTH_INDEFINITE,
                        )
                            .setAnchorView(secondaryBottomBarLayout)
                            .setAction(android.R.string.ok) {}
                            .show()
                    }

                    Event.SlowMotionError -> {
                        Snackbar.make(
                            secondaryBottomBarLayout,
                            R.string.slow_motion_error,
                            Snackbar.LENGTH_LONG,
                        )
                            .setAnchorView(secondaryBottomBarLayout)
                            .setAction(android.R.string.ok) {}
                            .show()
                    }

                    is Event.SlowMotionCaptured -> onCapturedMedia(event.uri)

                    is Event.FlipCameraAnimation ->
                        (flipCameraButton.drawable as AnimatedVectorDrawable).start()

                    is Event.PhotoCaptureStatus -> when (event) {
                        is Event.PhotoCaptureStatus.CaptureStarted -> {
                            viewFinder.foreground = ColorDrawable(Color.BLACK)
                            ValueAnimator.ofInt(0, 255, 0).apply {
                                addUpdateListener { anim ->
                                    viewFinder.foreground.alpha = anim.animatedValue as Int
                                }
                            }.start()
                        }

                        is Event.PhotoCaptureStatus.ImageSaved -> {
                            if (!viewModel.inSingleCaptureMode.value) {
                                onCapturedMedia(event.output.savedUri)
                            } else {
                                event.output.savedUri?.let {
                                    openCapturePreview(it, MediaType.PHOTO)
                                }
                                event.photoOutputStream?.use {
                                    openCapturePreview(
                                        ByteArrayInputStream(
                                            event.photoOutputStream.toByteArray()
                                        )
                                    )
                                }
                            }
                        }

                        is Event.PhotoCaptureStatus.Error -> {
                            // Do nothing
                        }
                    }
                }
            }
        }

        launch {
            combine(viewModel.cameraConfiguration, bindingRestart) { configuration, _ ->
                configuration
            }.collectLatest { configuration ->
                val bindingRevision = viewModel.beginCameraBinding(configuration)
                    ?: return@collectLatest
                var hdrPreviewObserver: Observer<PreviewView.StreamState>? = null
                var proToolbarPreviewObserver: Observer<PreviewView.StreamState>? = null

                try {
                    proToolbarReveal.onBindingAttemptStarted()
                    if (configuration.cameraMode == CameraMode.SLOW_MOTION) {
                        bindSlowMotionSession(configuration, bindingRevision)
                        return@collectLatest
                    }

                    hdrPreviewRestoration.beginBinding(bindingRevision)

                    fun revealHdrPreviewIfReady(): Boolean {
                        if (!hdrPreviewRestoration.shouldReveal(
                                bindingRevision,
                                viewModel.hdrPhotoOwnershipRevision(),
                                viewFinder.controller === viewModel.cameraController,
                            )
                        ) {
                            return false
                        }
                        revealPreview()
                        return true
                    }

                    fun handleHdrRestorationFailure() {
                        if (hdrPreviewRestoration.onRestorationFailure(bindingRevision)) {
                            hidePreviewBlur()
                        }
                    }

                    val observer = Observer<PreviewView.StreamState> { state ->
                        val streaming = state == PreviewView.StreamState.STREAMING
                        hdrPreviewRestoration.onStreamState(bindingRevision, streaming)
                        if (streaming) {
                            revealHdrPreviewIfReady()
                        }
                    }
                    hdrPreviewObserver = observer
                    viewFinder.previewStreamState.observe(
                        this@CameraActivity,
                        observer,
                    )

                    viewModel.cameraState.first { it == CameraState.IDLE }
                    val binding = viewModel.runCameraBinding(bindingRevision) {
                        restoreOrdinaryPhotoPreview()
                        bindCameraUseCases(configuration)
                        proToolbarReveal.onBindingStarted(
                            bindingRevision,
                            configuration.cameraMode,
                        )
                        viewModel.cameraController.initializationFuture.await()
                        viewModel.cameraController.camera2CameraControl
                    }

                    val control = when (binding) {
                        is CaptureRequestSession.BindingResult.Failure -> {
                            handleHdrRestorationFailure()
                            return@collectLatest
                        }

                        is CaptureRequestSession.BindingResult.Success ->
                            binding.value
                    }

                    if (control == null) {
                        Log.wtf(
                            "ApertureDebug",
                            "Camera2CameraControl not available even with camera ready?",
                        )
                        handleHdrRestorationFailure()
                        viewModel.onCameraBindingFailed(bindingRevision)
                        return@collectLatest
                    }

                    pendingOrdinaryZoom?.let { pending ->
                        if (pending.cameraId != configuration.camera.cameraId) {
                            pendingOrdinaryZoom = null
                        } else {
                            try {
                                viewModel.cameraController
                                    .setZoomRatio(pending.ratio)
                                    .await()
                                if (pendingOrdinaryZoom === pending) {
                                    pendingOrdinaryZoom = null
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w(
                                    LOG_TAG,
                                    "Unable to restore zoom after manual photo",
                                    e,
                                )
                                pendingOrdinaryZoom = null
                                handleHdrRestorationFailure()
                                viewModel.onCameraBindingFailed(bindingRevision)
                                return@collectLatest
                            }
                        }
                    }

                    var wasManualFocusActive = false
                    val requestCache = RepeatingRequestCache<Pair<CameraConfiguration, ManualControls?>>()
                    viewModel.captureRequestState.collectLatest request@{ state ->
                        val currentState = state ?: return@request

                        if (!viewModel.isCurrentCaptureRequestState(
                                bindingRevision,
                                currentState,
                                configuration,
                            )
                        ) {
                            return@request
                        }

                        try {
                            val manualFocusActive =
                                currentState.manualControls?.focusDistance != null
                            if (manualFocusActive && !wasManualFocusActive) {
                                wasManualFocusActive = true
                                try {
                                    viewModel.cameraController.cameraControl
                                        ?.cancelFocusAndMetering()
                                        ?.await()
                                } catch (e: CancellationException) {
                                    currentCoroutineContext().ensureActive()
                                }

                                if (!viewModel.isCurrentCaptureRequestState(
                                        bindingRevision,
                                        currentState,
                                        configuration,
                                    )
                                ) {
                                    return@request
                                }
                            } else {
                                wasManualFocusActive = manualFocusActive
                            }

                            val repeatingControls = repeatingManualControls(
                                configuration,
                                currentState.manualControls,
                                ManualExposurePolicy.RepeatingTarget.ORDINARY_PREVIEW,
                            )
                            val requestKey = configuration to repeatingControls
                            if (requestCache.beginApply(requestKey)) {
                                val options = buildCaptureRequestOptions(
                                    configuration,
                                    currentState.manualControls,
                                    ManualExposurePolicy.RepeatingTarget.ORDINARY_PREVIEW,
                                )
                                control.setCaptureRequestOptions(options).await()
                                if (!viewModel.isCurrentCaptureRequestState(
                                        bindingRevision,
                                        currentState,
                                        configuration,
                                    )
                                ) {
                                    return@request
                                }
                                requestCache.markApplied(requestKey)
                            }

                            viewModel.onCaptureRequestApplied(currentState.revision)

                            if (proToolbarPreviewObserver == null) {
                                val observer = Observer<PreviewView.StreamState> { state ->
                                    if (state == PreviewView.StreamState.STREAMING) {
                                        proToolbarReveal.onPreviewReady(bindingRevision)
                                        revealProToolbarIfReady()
                                    }
                                }
                                proToolbarPreviewObserver = observer
                                viewFinder.previewStreamState.observe(
                                    this@CameraActivity,
                                    observer,
                                )
                            }
                            hdrPreviewRestoration.onBindingReady(bindingRevision)
                            revealHdrPreviewIfReady()

                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("ApertureDebug", "Capture request options failed", e)
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                                viewModel.isCurrentCaptureRequestState(
                                    bindingRevision,
                                    currentState,
                                    configuration,
                                )
                            ) {
                                if (viewModel.onCaptureRequestFailed(currentState.revision) ==
                                    CaptureRequestSession.FailureKind.CAMERA_CONFIGURATION
                                ) {
                                    handleHdrRestorationFailure()
                                }
                            }
                        }
                    }
                } finally {
                    hdrPreviewObserver?.let {
                        viewFinder.previewStreamState.removeObserver(it)
                    }
                    proToolbarPreviewObserver?.let {
                        viewFinder.previewStreamState.removeObserver(it)
                    }
                    viewModel.endCameraBinding(bindingRevision)
                    proToolbarReveal.onBindingInvalidated(bindingRevision)
                }
            }
        }

        launch {
            viewModel.cameraMode.collectLatest { cameraMode ->
                // Update camera mode selector
                cameraModeSelectorLayout.isVisible = true
                cameraModeSelectorLayout.setCurrentCameraMode(cameraMode)

                when (pendingChromeMode) {
                    null -> applyCameraModeChrome(cameraMode)
                    cameraMode -> pendingChromeMode = null
                    else -> Unit
                }
                revealProToolbarIfReady()
            }
        }

        launch {
            viewModel.availableCameraModes.collectLatest { availableCameraModes ->
                cameraModeSelectorLayout.setAvailableCameraModes(availableCameraModes)
            }
        }

        launch {
            viewModel.cameraModeTransition.collectLatest { (oldCameraMode, newCameraMode) ->
                wasSlowMotionRecording = false
                when {
                    newCameraMode == CameraMode.QR -> Unit

                    oldCameraMode?.isPhoto == true && newCameraMode.isVideo ->
                        startShutterAnimation(ShutterAnimation.PhotoToVideo)

                    oldCameraMode?.isVideo == true && newCameraMode.isPhoto ->
                        startShutterAnimation(ShutterAnimation.VideoToPhoto)

                    newCameraMode.isPhoto ->
                        startShutterAnimation(ShutterAnimation.InitPhoto)

                    newCameraMode.isVideo ->
                        startShutterAnimation(ShutterAnimation.InitVideo)
                }
            }
        }

        launch {
            viewModel.lenses.collectLatest { (activeCamera, availableCameras) ->
                // Update lens selector
                activeCamera?.let {
                    lensSelectorLayout.setCamera(
                        it,
                        availableCameras,
                    )
                }
            }
        }

        launch {
            viewModel.cameraXCameraState.collect { cameraXCameraState ->
                cameraXCameraState.error?.let {
                    // Log the error
                    Log.e(
                        LOG_TAG,
                        "Error: code: ${it.code}, type: ${it.type}",
                        it.cause
                    )

                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        return@collect
                    }

                    val showToast = { stringId: Int ->
                        Toast.makeText(
                            this@CameraActivity,
                            stringId,
                            Toast.LENGTH_SHORT
                        ).show()
                    }

                    when (it.code) {
                        CameraXCameraState.ERROR_MAX_CAMERAS_IN_USE -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_max_cameras_in_use)
                            finish()
                        }

                        CameraXCameraState.ERROR_CAMERA_IN_USE -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_camera_in_use)
                            finish()
                        }

                        CameraXCameraState.ERROR_OTHER_RECOVERABLE_ERROR -> {
                            // Warn the user and don't do anything
                            showToast(R.string.error_other_recoverable_error)
                        }

                        CameraXCameraState.ERROR_STREAM_CONFIG -> {
                            // CameraX use case misconfiguration, no way to recover
                            showToast(R.string.error_stream_config)
                            finish()
                        }

                        CameraXCameraState.ERROR_CAMERA_DISABLED -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_camera_disabled)
                            finish()
                        }

                        CameraXCameraState.ERROR_CAMERA_FATAL_ERROR -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_camera_fatal_error)
                            finish()
                        }

                        CameraXCameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> {
                            // No way to fix it without user action, bail out
                            showToast(R.string.error_do_not_disturb_mode_enabled)
                            finish()
                        }

                        else -> {
                            // We know anything about it, just check if it's recoverable or
                            // critical
                            when (it.type) {
                                CameraXCameraState.ErrorType.RECOVERABLE -> {
                                    showToast(R.string.error_unknown_recoverable)
                                }

                                CameraXCameraState.ErrorType.CRITICAL -> {
                                    showToast(R.string.error_unknown_critical)
                                    finish()
                                }

                                null -> {
                                    // Do nothing
                                }
                            }
                        }
                    }
                }
            }
        }

        launch {
            viewModel.inSingleCaptureMode.collectLatest { inSingleCaptureMode ->
                // Update primary bar buttons
                galleryButtonCardView.isInvisible = inSingleCaptureMode

                // Update camera mode selector
                cameraModeSelectorLayout.setInSingleCaptureMode(inSingleCaptureMode)
            }
        }

        launch {
            combine(
                viewModel.cameraMode,
                viewModel.cameraState,
                viewModel.isSlowMotionActive,
            ) { cameraMode, cameraState, isSlowMotionActive ->
                Triple(cameraMode, cameraState, isSlowMotionActive)
            }.collectLatest { (cameraMode, cameraState, isSlowMotionActive) ->
                // Update secondary bar buttons
                val slowMotionBusy =
                    cameraMode == CameraMode.SLOW_MOTION && cameraState != CameraState.IDLE
                proButton.isEnabled = !slowMotionBusy
                if (slowMotionBusy && openOptionsToolbar == OptionsToolbar.PHOTO) {
                    setOpenOptionsToolbar(null, animate = false)
                }
                timerButton.isEnabled = !isSlowMotionActive && cameraState == CameraState.IDLE
                aspectRatioButton.isEnabled = !isSlowMotionActive && cameraState == CameraState.IDLE
                settingsButton.isEnabled = cameraState == CameraState.IDLE
                gridButton.isEnabled = cameraState == CameraState.IDLE

                lensSelectorLayout.setCameraState(cameraState)

                // Update primary bar buttons
                galleryButtonCardView.isEnabled = cameraState == CameraState.IDLE
                flipCameraButton.isEnabled = cameraState == CameraState.IDLE
                videoRecordingStateButton.isVisible =
                    cameraState.isRecordingVideo && !isSlowMotionActive

                // Update camera mode selector
                cameraModeSelectorLayout.setCameraState(cameraState)
                shutterButton.contentDescription = getString(
                    when {
                        cameraMode == CameraMode.SLOW_MOTION ->
                            if (cameraState.isRecordingVideo) {
                                R.string.slow_motion_stop
                            } else {
                                R.string.slow_motion_record
                            }

                        else -> R.string.shutter_button_description
                    }
                )

                // Update slow-motion ownership navigation and shutter animation
                slowMotionBackCallback.isEnabled =
                    cameraMode == CameraMode.SLOW_MOTION || isSlowMotionActive
                val recordingSlowMotion =
                    cameraMode == CameraMode.SLOW_MOTION && cameraState.isRecordingVideo
                if (recordingSlowMotion && !wasSlowMotionRecording) {
                    startShutterAnimation(ShutterAnimation.VideoStart)
                } else if (!recordingSlowMotion && wasSlowMotionRecording &&
                    cameraMode == CameraMode.SLOW_MOTION &&
                    cameraState != CameraState.PRE_RECORDING_VIDEO &&
                    cameraState != CameraState.RECORDING_VIDEO_PAUSED
                ) {
                    startShutterAnimation(ShutterAnimation.VideoEnd)
                }
                wasSlowMotionRecording = recordingSlowMotion
            }
        }

        launch {
            combine(
                viewModel.isSlowMotionActive,
                displayedCameraMode,
            ) { isSlowMotionActive, cameraMode ->
                isSlowMotionActive && cameraMode == CameraMode.SLOW_MOTION
            }.collectLatest { slowMotionOwned ->
                if (!slowMotionOwned) {
                    return@collectLatest
                }
                secondaryTopBarLayout.isVisible = false
                setOpenOptionsToolbar(null, animate = false)
                proOptionsButton.isVisible = false
                proDropdownContainer.visibility = View.GONE
                proDropdownBackground.visibility = View.GONE
                handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
                handler.removeMessages(MSG_HIDE_FOCUS_RING)
                handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
                zoomLevel.isVisible = false
                viewFinderFocus.isVisible = false
                exposureLevel.isVisible = false
            }
        }

        launch {
            viewModel.screenRotation.collectLatest { screenRotation ->
                val compensationValue = screenRotation.compensationValue.toFloat()

                // Rotate sliders
                exposureLevel.screenRotation = screenRotation
                zoomLevel.screenRotation = screenRotation

                // Rotate info chip
                islandView.setScreenRotation(screenRotation)
                updateProDropdownPlacement()

                // Rotate secondary top bar buttons
                secondaryTopBarButtons.setCompensationRotation(compensationValue)
                proTopBarButtons.setCompensationRotation(compensationValue)

                // Rotate secondary bottom bar buttons
                proButton.smoothRotate(compensationValue)
                lensSelectorLayout.setScreenRotation(screenRotation)
                flashButton.smoothRotate(compensationValue)

                // Rotate primary bar buttons
                galleryButtonCardView.smoothRotate(compensationValue)
                shutterButton.smoothRotate(compensationValue)
                flipCameraButton.smoothRotate(compensationValue)

                // Rotate capture preview
                capturePreviewLayout.setScreenRotation(screenRotation)

                // Rotate count down view
                countDownView.setScreenRotation(screenRotation)
            }
        }

        launch {
            viewModel.capturedMedia.collectLatest { capturedMedia ->
                // CameraX publishes an interruption resilient recording in the MediaStore
                // while it's being written, no frame can be decoded from it yet. The
                // recorded video is set once the recording gets finalized.
                val cameraState = viewModel.cameraState.value
                if (cameraState.isRecordingVideo ||
                    cameraState == CameraState.PRE_RECORDING_VIDEO
                ) {
                    return@collectLatest
                }

                updateGalleryButton(capturedMedia.firstOrNull(), false)
            }
        }

        launch {
            combine(
                viewModel.supportedFlashModes,
                viewModel.isSlowMotionActive,
                viewModel.cameraMode,
            ) { supportedFlashModes, isSlowMotionActive, cameraMode ->
                Triple(supportedFlashModes, isSlowMotionActive, cameraMode)
            }.collectLatest { (supportedFlashModes, isSlowMotionActive, cameraMode) ->
                // Hide the button if the only available mode is off,
                // we want the user to know if any other mode is being used
                flashButton.isVisible =
                    (!isSlowMotionActive || cameraMode == CameraMode.SLOW_MOTION) &&
                        (supportedFlashModes.size != 1 ||
                                supportedFlashModes.firstOrNull() != FlashMode.OFF)
            }
        }

        launch {
            viewModel.flashMode.collectLatest { flashMode ->
                // Update secondary bar buttons
                flashButton.setImageResource(
                    when (flashMode) {
                        FlashMode.OFF -> R.drawable.ic_flash_off
                        FlashMode.AUTO -> R.drawable.ic_flash_auto
                        FlashMode.ON -> R.drawable.ic_flash_on
                        FlashMode.TORCH -> R.drawable.ic_flashlight_on
                        FlashMode.SCREEN -> R.drawable.ic_flash_screen
                    }
                )
            }
        }

        launch {
            viewModel.isFlashButtonEnabled.collectLatest { isFlashButtonEnabled ->
                flashButton.isEnabled = isFlashButtonEnabled
            }
        }

        launch {
            viewModel.gridMode.collectLatest { gridMode ->
                gridView.mode = gridMode

                // Update secondary bar buttons
                gridButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (gridMode) {
                        GridMode.OFF -> R.drawable.ic_grid_3x3_off
                        GridMode.ON_3 -> R.drawable.ic_grid_3x3
                        GridMode.ON_4 -> R.drawable.ic_grid_4x4
                        GridMode.ON_GOLDEN_RATIO -> R.drawable.ic_grid_goldenratio
                    },
                    0,
                    0
                )
                gridButton.setText(
                    when (gridMode) {
                        GridMode.OFF -> R.string.grid_off
                        GridMode.ON_3 -> R.string.grid_on_3
                        GridMode.ON_4 -> R.string.grid_on_4
                        GridMode.ON_GOLDEN_RATIO -> R.string.grid_on_goldenratio
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.timerMode,
                displayedCameraMode,
            ) { timerMode, mode ->
                if (mode == CameraMode.SLOW_MOTION) TimerMode.OFF else timerMode
            }.collectLatest { effectiveTimer ->
                // Update secondary bar buttons
                timerButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (effectiveTimer) {
                        TimerMode.OFF -> R.drawable.ic_timer_off
                        TimerMode.ON_3S -> R.drawable.ic_timer_3_alt_1
                        TimerMode.ON_10S -> R.drawable.ic_timer_10_alt_1
                    },
                    0,
                    0
                )
                timerButton.setText(
                    when (effectiveTimer) {
                        TimerMode.OFF -> R.string.timer_off
                        TimerMode.ON_3S -> R.string.timer_3
                        TimerMode.ON_10S -> R.string.timer_10
                    }
                )
            }
        }

        launch {
            viewModel.levelerEnabled.collectLatest { levelerEnabled ->
                levelerView.isVisible = levelerEnabled
            }
        }

        launch {
            viewModel.fullScreenBrightness.collectLatest { fullScreenBrightness ->
                window.attributes = window.attributes.apply {
                    screenBrightness = when (fullScreenBrightness) {
                        true -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                        false -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
                }
            }
        }

        launch {
            viewModel.thermalStatus.collectLatest { thermalStatus ->
                val showSnackBar = { stringId: Int ->
                    Snackbar.make(
                        secondaryBottomBarLayout,
                        stringId,
                        Snackbar.LENGTH_INDEFINITE
                    )
                        .setAnchorView(secondaryBottomBarLayout)
                        .setAction(android.R.string.ok) {
                            // Do nothing
                        }
                        .show()
                }

                when (thermalStatus) {
                    ThermalStatus.NONE,
                    ThermalStatus.LIGHT -> Unit

                    ThermalStatus.MODERATE -> {
                        showSnackBar(R.string.thermal_status_moderate)
                    }

                    ThermalStatus.SEVERE -> {
                        showSnackBar(R.string.thermal_status_severe)
                    }

                    ThermalStatus.CRITICAL -> {
                        showSnackBar(R.string.thermal_status_critical)
                    }

                    ThermalStatus.EMERGENCY -> {
                        showSnackBar(R.string.thermal_status_emergency)
                        finish()
                    }

                    ThermalStatus.SHUTDOWN -> {
                        showSnackBar(R.string.thermal_status_shutdown)
                        finish()
                    }
                }
            }
        }

        launch {
            viewModel.zoomState.collectLatest { zoomState ->
                zoomState?.takeIf {
                    !viewModel.isSlowMotionOwned && it.minZoomRatio != it.maxZoomRatio
                }?.let {
                    zoomLevel.progress = it.linearZoom
                    zoomLevel.isVisible = true

                    handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
                    handler.sendMessageDelayed(handler.obtainMessage(MSG_HIDE_ZOOM_SLIDER), 2000)

                    lensSelectorLayout.onZoomRatioChanged(it.zoomRatio)
                }
            }
        }

        launch {
            viewModel.tapToFocusInfoState.collectLatest { tapToFocusInfoState ->
                if (!viewModel.cameraController.isTapToFocusEnabled) {
                    handler.removeMessages(MSG_HIDE_FOCUS_RING)
                    viewFinderFocus.isVisible = false
                    return@collectLatest
                }

                when (tapToFocusInfoState.focusState) {
                    CameraController.TAP_TO_FOCUS_STARTED -> {
                        viewFinderFocus.x =
                            tapToFocusInfoState.tapPoint!!.x - (viewFinderFocus.width / 2)
                        viewFinderFocus.y =
                            tapToFocusInfoState.tapPoint!!.y - (viewFinderFocus.height / 2)
                        viewFinderFocus.isVisible = true
                        handler.removeMessages(MSG_HIDE_FOCUS_RING)
                        ValueAnimator.ofInt(0.px, 8.px).apply {
                            addUpdateListener { anim ->
                                viewFinderFocus.setPadding(anim.animatedValue as Int)
                            }
                        }.start()
                    }

                    else -> {
                        handler.removeMessages(MSG_HIDE_FOCUS_RING)
                        ValueAnimator.ofInt(8.px, 0.px).apply {
                            addUpdateListener { anim ->
                                viewFinderFocus.setPadding(anim.animatedValue as Int)
                            }
                        }.start()

                        handler.sendMessageDelayed(handler.obtainMessage(MSG_HIDE_FOCUS_RING), 500)
                    }
                }
            }
        }

        launch {
            viewModel.exposureCompensationRangeToLevel.collectLatest { (range, level) ->
                exposureLevel.steps = range.endInclusive - range.start
                exposureLevel.progress = level
                exposureLevel.textFormatter = {
                    val ev = Int.mapToRange(range, it)
                    when (ev == 0) {
                        true -> "0"
                        false -> EXPOSURE_LEVEL_FORMATTER.format(ev).toString()
                    }
                }
            }
        }

        launch {
            viewModel.isShutterButtonEnabled.collectLatest { isShutterButtonEnabled ->
                shutterButton.isEnabled = isShutterButtonEnabled
            }
        }

        launch {
            viewModel.photoAspectRatio.collectLatest { photoAspectRatio ->
                // Update secondary bar buttons
                aspectRatioButton.setText(
                    when (photoAspectRatio) {
                        AspectRatio.RATIO_4_3 -> R.string.aspect_ratio_4_3
                        AspectRatio.RATIO_16_9 -> R.string.aspect_ratio_16_9
                        else -> throw Exception("Unknown aspect ratio $photoAspectRatio")
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.photoEffect,
                viewModel.photoExtensionModes,
            ) { photoEffect, supportedModes ->
                photoEffect to supportedModes
            }.collectLatest { (photoEffect, supportedModes) ->
                val hdrOnly = PhotoCapabilityPolicy.isHdrOnlyEffectSet(supportedModes)
                // Update secondary bar buttons
                effectButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when {
                        hdrOnly && photoEffect == ExtensionMode.NONE ->
                            R.drawable.ic_hdr_off

                        else -> when (photoEffect) {
                            ExtensionMode.NONE -> R.drawable.ic_blur_off
                            ExtensionMode.BOKEH -> R.drawable.ic_effect_bokeh
                            ExtensionMode.HDR -> R.drawable.ic_hdr_on
                            ExtensionMode.NIGHT -> R.drawable.ic_clear_night
                            ExtensionMode.FACE_RETOUCH -> R.drawable.ic_face_retouching_natural
                            ExtensionMode.AUTO -> R.drawable.ic_hdr_auto
                            else -> R.drawable.ic_blur_off
                        }
                    },
                    0,
                    0
                )
                effectButton.setText(
                    when {
                        hdrOnly -> if (photoEffect == ExtensionMode.HDR) {
                            R.string.effect_hdr_on
                        } else {
                            R.string.effect_hdr_off
                        }

                        else -> when (photoEffect) {
                            ExtensionMode.NONE -> R.string.effect_none
                            ExtensionMode.BOKEH -> R.string.effect_bokeh
                            ExtensionMode.HDR -> R.string.effect_hdr
                            ExtensionMode.NIGHT -> R.string.effect_night
                            ExtensionMode.FACE_RETOUCH -> R.string.effect_face_retouch
                            ExtensionMode.AUTO -> R.string.effect_auto
                            else -> R.string.effect_none
                        }
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.photoUltraHdrUiState,
                displayedCameraMode,
            ) { state, mode -> state to mode }.collectLatest { (state, mode) ->
                val visible = mode == CameraMode.PHOTO && state.visible
                photoUltraHdrButton.isVisible = visible
                photoUltraHdrButton.isEnabled = visible && state.enabled
                if (!visible) {
                    return@collectLatest
                }

                photoUltraHdrButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    if (state.selected) R.drawable.ic_hdr_on else R.drawable.ic_hdr_off,
                    0,
                    0,
                )
                photoUltraHdrButton.setText(
                    if (state.selected) R.string.photo_ultra_hdr_on else R.string.photo_ultra_hdr_off
                )
                photoUltraHdrButton.contentDescription = getString(
                    if (state.selected) {
                        R.string.photo_ultra_hdr_on_description
                    } else {
                        R.string.photo_ultra_hdr_off_description
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.photoHdrUiState,
                displayedCameraMode,
            ) { state, mode -> state to mode }.collectLatest { (state, mode) ->
                val visible = mode == CameraMode.PHOTO && state.visible
                photoHdrButton.isVisible = visible
                photoHdrButton.isEnabled = visible && state.enabled
                if (!visible) {
                    return@collectLatest
                }

                photoHdrButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    if (state.selected) R.drawable.ic_hdr_on else R.drawable.ic_hdr_off,
                    0,
                    0,
                )
                photoHdrButton.setText(
                    if (state.selected) R.string.photo_hdr_on else R.string.photo_hdr_off
                )
                photoHdrButton.contentDescription = getString(
                    if (state.selected) {
                        R.string.photo_hdr_on_description
                    } else {
                        R.string.photo_hdr_off_description
                    }
                )
            }
        }

        launch {
            combine(
                displayedCameraMode,
                viewModel.isPhotoEffectButtonVisible,
            ) { mode, available ->
                mode == CameraMode.PHOTO && available
            }.collectLatest { isPhotoEffectButtonVisible ->
                effectButton.isVisible = isPhotoEffectButtonVisible
            }
        }

        launch {
            viewModel.isPhotoEffectButtonEnabled.collectLatest { isPhotoEffectButtonEnabled ->
                effectButton.isEnabled = isPhotoEffectButtonEnabled
            }
        }

        launch {
            combine(
                combine(
                    viewModel.cameraMode,
                    viewModel.cameraState,
                    viewModel.captureRequestReady,
                    viewModel.manualControlLimits,
                    viewModel.captureRequestState,
                ) { cameraMode, cameraState, captureRequestReady, limits, state ->
                    ManualToolbarSnapshot(
                        cameraMode,
                        cameraState,
                        captureRequestReady,
                        limits,
                        state,
                    )
                },
                displayedCameraMode,
            ) { snapshot, displayedMode -> snapshot to displayedMode }
                .collectLatest { (snapshot, displayedMode) ->
                    val controls = snapshot.state?.manualControls
                    if (controls?.focusDistance != null) {
                        handler.removeMessages(MSG_HIDE_FOCUS_RING)
                        viewFinderFocus.isVisible = false
                    }
                    if (controls != null) {
                        exposureLevel.isVisible = false
                        handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
                    }
                    // Hold the manual row to the mode the chrome presents so the incoming
                    // row does not land before the outgoing mode is replaced.
                    if (snapshot.cameraMode != displayedMode) {
                        return@collectLatest
                    }
                    renderManualToolbar(
                        displayedMode,
                        snapshot.cameraState,
                        snapshot.captureRequestReady,
                        snapshot.limits,
                        snapshot.state,
                    )
                }
        }

        launch {
            combine(
                viewModel.videoToolbarState,
                displayedCameraMode,
            ) { state, mode -> state to mode }.collectLatest { (state, mode) ->
                val videoVisible = mode.isVideo
                videoQualityButton.isVisible = videoVisible
                videoFrameRateButton.isVisible = videoVisible
                if (!videoVisible) {
                    videoQualityButton.isEnabled = false
                    videoFrameRateButton.isEnabled = false
                    return@collectLatest
                }
                if (state.quality != null) {
                    updateVideoQualityButton(state.quality)
                } else {
                    videoQualityButton.setCompoundDrawablesWithIntrinsicBounds(
                        0,
                        R.drawable.ic_hd,
                        0,
                        0,
                    )
                    videoQualityButton.setText(R.string.video_quality_loading)
                }
                videoFrameRateButton.text = state.frameRate?.let {
                    resources.getString(R.string.video_framerate_value, it)
                } ?: resources.getString(
                    if (state.binding) R.string.video_fps_loading else R.string.video_framerate_auto
                )
                videoQualityButton.isEnabled = state.qualityEnabled
                videoFrameRateButton.isEnabled = state.frameRateEnabled
            }
        }

        launch {
            combine(
                viewModel.videoDynamicRange,
                displayedCameraMode,
            ) { dynamicRange, mode ->
                if (mode == CameraMode.SLOW_MOTION) VideoDynamicRange.SDR else dynamicRange
            }.collectLatest { videoDynamicRange ->
                // Update secondary bar buttons
                videoDynamicRangeButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (videoDynamicRange) {
                        VideoDynamicRange.SDR -> R.drawable.ic_hdr_off
                        VideoDynamicRange.HLG_10_BIT -> R.drawable.ic_hdr_on
                        VideoDynamicRange.HDR10_10_BIT -> R.drawable.ic_hdr_on
                        VideoDynamicRange.HDR10_PLUS_10_BIT -> R.drawable.ic_hdr_on
                        VideoDynamicRange.DOLBY_VISION_10_BIT -> R.drawable.ic_dolby
                        VideoDynamicRange.DOLBY_VISION_8_BIT -> R.drawable.ic_dolby
                    },
                    0,
                    0,
                )
                videoDynamicRangeButton.setText(
                    when (videoDynamicRange) {
                        VideoDynamicRange.SDR -> R.string.video_dynamic_range_sdr
                        VideoDynamicRange.HLG_10_BIT -> R.string.video_dynamic_range_hlg_short
                        VideoDynamicRange.HDR10_10_BIT -> R.string.video_dynamic_range_hdr10_short
                        VideoDynamicRange.HDR10_PLUS_10_BIT -> R.string.video_dynamic_range_hdr10_plus_short
                        VideoDynamicRange.DOLBY_VISION_10_BIT -> R.string.video_dynamic_range_dolby_vision_10_short
                        VideoDynamicRange.DOLBY_VISION_8_BIT -> R.string.video_dynamic_range_dolby_vision_8_short
                    }
                )
            }
        }

        launch {
            viewModel.isVideoDynamicRangeButtonEnabled.collectLatest { isVideoDynamicRangeButtonEnabled ->
                videoDynamicRangeButton.isEnabled = isVideoDynamicRangeButtonEnabled
            }
        }

        launch {
            combine(
                viewModel.videoVendorHdrUiState,
                displayedCameraMode,
            ) { state, mode -> state to mode }.collectLatest { (state, mode) ->
                val visible = mode == CameraMode.VIDEO && state.visible
                videoVendorHdrButton.isVisible = visible
                videoVendorHdrButton.isEnabled = visible && state.enabled
                if (!visible) {
                    return@collectLatest
                }

                videoVendorHdrButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    if (state.selected) R.drawable.ic_hdr_on else R.drawable.ic_hdr_off,
                    0,
                    0,
                )
                videoVendorHdrButton.setText(
                    if (state.selected) {
                        R.string.video_vendor_hdr_on
                    } else {
                        R.string.video_vendor_hdr_off
                    }
                )
                videoVendorHdrButton.contentDescription = getString(
                    if (state.selected) {
                        R.string.video_vendor_hdr_on_description
                    } else {
                        R.string.video_vendor_hdr_off_description
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.videoStabilizationUiState,
                displayedCameraMode,
            ) { state, mode -> state to mode }.collectLatest { (state, mode) ->
                val visible = mode == CameraMode.VIDEO && state.visible
                videoStabilizationButton.isVisible = visible
                videoStabilizationButton.isEnabled = visible && state.enabled
                if (!visible) {
                    return@collectLatest
                }

                videoStabilizationButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    if (state.requested) {
                        R.drawable.ic_video_stabilization_on
                    } else {
                        R.drawable.ic_video_stabilization_off
                    },
                    0,
                    0,
                )
                videoStabilizationButton.setText(
                    if (state.requested) {
                        R.string.video_stabilization_on
                    } else {
                        R.string.video_stabilization_off
                    }
                )
                videoStabilizationButton.contentDescription = getString(
                    if (state.requested) {
                        R.string.video_stabilization_on_description
                    } else {
                        R.string.video_stabilization_off_description
                    }
                )
            }
        }

        launch {
            combine(
                viewModel.videoMicMode,
                displayedCameraMode,
            ) { micMode, mode ->
                mode != CameraMode.SLOW_MOTION && micMode
            }.collectLatest { videoMicMode ->
                micButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (videoMicMode) {
                        true -> R.drawable.ic_mic_on
                        false -> R.drawable.ic_mic_off
                    },
                    0,
                    0
                )
                micButton.setText(
                    when (videoMicMode) {
                        true -> R.string.mic_on
                        false -> R.string.mic_off
                    }
                )
            }
        }

        launch {
            viewModel.isVideoMicButtonEnabled.collectLatest { isVideoMicButtonEnabled ->
                micButton.isEnabled = isVideoMicButtonEnabled
            }
        }

        launch {
            viewModel.videoRecordingDuration.collectLatest { videoRecordingDuration ->
                cameraModeSelectorLayout.setVideoRecordingDuration(videoRecordingDuration)
            }
        }

        launch {
            viewModel.videoRecordEvent.collect { videoRecordEvent ->
                when (videoRecordEvent) {
                    is VideoRecordEvent.Start -> runOnUiThread {
                        startVideoRecordingStateAnimation(
                            VideoRecordingStateAnimation.Init
                        )
                    }

                    is VideoRecordEvent.Pause -> runOnUiThread {
                        startVideoRecordingStateAnimation(
                            VideoRecordingStateAnimation.ResumeToPause
                        )
                    }

                    is VideoRecordEvent.Resume -> runOnUiThread {
                        startVideoRecordingStateAnimation(
                            VideoRecordingStateAnimation.PauseToResume
                        )
                    }

                    is VideoRecordEvent.Status -> {
                        // Do nothing
                    }

                    is VideoRecordEvent.Finalize -> {
                        runOnUiThread {
                            startShutterAnimation(ShutterAnimation.VideoEnd)
                        }
                        if (videoRecordEvent.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA) {
                            if (!viewModel.inSingleCaptureMode.value) {
                                onCapturedMedia(videoRecordEvent.outputResults.outputUri)
                            } else {
                                openCapturePreview(
                                    videoRecordEvent.outputResults.outputUri,
                                    MediaType.VIDEO,
                                )
                            }
                        }
                    }
                }
            }
        }

        launch {
            viewModel.qrResult.collectLatest { qrResult ->
                qrBottomSheetDialog.setQrResult(qrResult)
            }
        }

        launch {
            combine(
                viewModel.canFlipCamera,
                displayedCameraMode,
            ) { canFlipCamera, cameraMode ->
                canFlipCamera && ModeChrome.FLIP_CAMERA_BUTTON in ModeChrome.visibleIn(cameraMode)
            }.collectLatest { showFlipCamera ->
                flipCameraButton.isVisible = showFlipCamera
            }
        }

        launch {
            viewModel.islandItems.collectLatest { islandItems ->
                islandView.setItems(islandItems)
            }
        }
    }

    private suspend fun queueSetupWithCameraPermissions() {
        var initialized = false

        permissionsManager.permissionStateFlow(Permission.CAMERA).collect { permissionState ->
            if (permissionState == PermissionState.GRANTED && !initialized) {
                // Attach CameraController to PreviewView
                viewFinder.controller = viewModel.cameraController

                // Attach CameraController to ScreenFlashView
                screenFlashView.setController(viewModel.cameraController)
                screenFlashView.setScreenFlashWindow(window)

                viewModel.setSlowMotionLaunchAllowed(isSlowMotionLaunchAllowed())
                val videoRecordingAvailable = viewModel.isVideoRecordingAvailable()
                if (viewModel.initialCameraMode == CameraMode.VIDEO && !videoRecordingAvailable) {
                    // If an app asked for a video we have to bail out
                    if (viewModel.inSingleCaptureMode.value) {
                        Toast.makeText(
                            this@CameraActivity,
                            R.string.camcorder_unsupported_toast,
                            Toast.LENGTH_LONG,
                        ).show()
                        finish()
                        return@collect
                    }
                    // Fallback to photo mode
                    viewModel.initialCameraMode = CameraMode.PHOTO
                }

                if (!viewModel.initializeCameraConfiguration()) {
                    noCamera()
                }

                initialized = true
            }
        }
    }

    /**
     * Cover the viewfinder with the blurred snapshot while the camera is binding.
     * This is a hard cut on purpose: the preview surface goes black as soon as the
     * controller unbinds, so the cover has to be opaque before that happens.
     */
    private fun showPreviewBlur() {
        cancelPreviewBlurAnimator()
        previewBlurView.freeze()
        previewBlurView.isVisible = true
        previewBlurView.alpha = 1f
    }

    /**
     * Fade the blurred snapshot out, revealing the freshly bound preview.
     */
    private fun revealPreview() {
        hidePreviewBlur()
        gridView.animate().cancel()
        gridView.animate()
            .alpha(1f)
            .setDuration(PREVIEW_REVEAL_DURATION_MS)
            .start()
        gridView.previewView = viewFinder
    }

    private fun hidePreviewBlur() {
        cancelPreviewBlurAnimator()
        if (!previewBlurView.isVisible) {
            return
        }

        val startAlpha = previewBlurView.alpha
        if (startAlpha <= 0f) {
            previewBlurView.isVisible = false
            return
        }

        val animator = ValueAnimator.ofFloat(startAlpha, 0f).apply {
            duration = (PREVIEW_REVEAL_DURATION_MS * startAlpha)
                .roundToLong()
                .coerceAtLeast(1L)
            interpolator = DecelerateInterpolator()
            addUpdateListener { previewBlurView.alpha = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (previewBlurAnimator !== animation) {
                        return
                    }
                    previewBlurAnimator = null
                    previewBlurView.alpha = 0f
                    previewBlurView.isVisible = false
                }
            })
        }

        previewBlurAnimator = animator
        animator.start()
    }

    private fun cancelPreviewBlurAnimator() {
        // Clear the field first so the cancelled animator's end callback is ignored.
        previewBlurAnimator?.let {
            previewBlurAnimator = null
            it.cancel()
        }
    }

    /**
     * Present the mode the user selected straight away, on the UI timeline, without waiting for
     * the camera to publish the new configuration or for the viewfinder to rebind.
     */
    private fun applyModeChromeSelection(selection: CameraViewModel.ModeSelection) {
        val requested = selection.requested
        if (requested != null) {
            pendingChromeMode = requested
            applyCameraModeChrome(requested)
            return
        }

        // The selection settled: fall back to the applied mode when the camera refused it.
        val pending = pendingChromeMode ?: return
        if (viewModel.cameraMode.value == pending) {
            return
        }
        pendingChromeMode = null
        applyCameraModeChrome(viewModel.cameraMode.value)
    }

    /**
     * Apply the UI owned by [cameraMode] straight away.
     */
    private fun applyCameraModeChrome(cameraMode: CameraMode) {
        // Hide secondary top bar and configure its mode-specific buttons
        if (proToolbarReveal.shouldConfigure(cameraMode)) {
            configureOptionsToolbar(cameraMode)
        }

        // Update secondary bottom bar buttons
        googleLensButton.isVisible = cameraMode == CameraMode.QR && isGoogleLensAvailable

        // Update primary bar buttons
        shutterButton.isInvisible = cameraMode == CameraMode.QR

        // Hand the incoming mode to the mode driven toolbars
        displayedCameraMode.value = cameraMode
        revealProToolbarIfReady()
    }

    private fun startShutterAnimation(shutterAnimation: ShutterAnimation) {
        // Get appropriate drawable
        val drawable = ContextCompat.getDrawable(
            this, shutterAnimation.resourceId
        ) as AnimatedVectorDrawable

        // Update current drawable
        shutterButton.setImageDrawable(drawable)

        // Start or reset animation
        when (shutterAnimation) {
            ShutterAnimation.InitPhoto,
            ShutterAnimation.InitVideo -> drawable.reset()

            else -> drawable.start()
        }
    }

    private fun startVideoRecordingStateAnimation(animation: VideoRecordingStateAnimation) {
        // Get appropriate drawable
        val drawable = ContextCompat.getDrawable(
            this, animation.resourceId
        ) as AnimatedVectorDrawable

        // Update current drawable
        videoRecordingStateButton.setImageDrawable(drawable)

        // Start or reset animation
        when (animation) {
            VideoRecordingStateAnimation.Init -> drawable.reset()
            else -> drawable.start()
        }
    }

    private suspend fun bindSlowMotionSession(
        configuration: CameraConfiguration,
        bindingRevision: Long,
    ) {
        val videoConfiguration = configuration as? CameraConfiguration.Video ?: run {
            viewModel.onSlowMotionUnavailable(bindingRevision)
            return
        }
        if (videoConfiguration.cameraMode != CameraMode.SLOW_MOTION) {
            return
        }

        val provider = try {
            viewModel.getCameraProvider()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(LOG_TAG, "Unable to obtain camera provider for slow motion", e)
            viewModel.onSlowMotionUnavailable(bindingRevision)
            return
        }

        val cameraInfo = try {
            provider.getCameraInfo(videoConfiguration.camera.cameraSelector)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(LOG_TAG, "Unable to resolve camera info for slow motion", e)
            viewModel.onSlowMotionUnavailable(bindingRevision)
            return
        }

        val targetRotation = viewFinder.display?.rotation ?: Surface.ROTATION_0
        val session = try {
            withContext(Dispatchers.IO) {
                SlowMotionSession.create(
                    cameraInfo,
                    videoConfiguration.camera.slowMotionProfiles,
                    targetRotation,
                    videoConfiguration.slowMotionProfile,
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(LOG_TAG, "Unable to create slow-motion session", e)
            viewModel.onSlowMotionUnavailable(bindingRevision)
            return
        } ?: run {
            viewModel.onSlowMotionUnavailable(bindingRevision)
            return
        }

        val currentState = viewModel.captureRequestState.value
        if (currentState == null ||
            !viewModel.isCurrentCaptureRequestState(bindingRevision, currentState, configuration)
        ) {
            return
        }

        if (viewModel.cameraController.flashMode == FlashMode.TORCH) {
            try {
                viewModel.cameraController.enableTorch(false).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to disable torch for slow motion", e)
                viewModel.onSlowMotionUnavailable(bindingRevision)
                return
            }
        }

        val stateAfterTorch = viewModel.captureRequestState.value
        if (stateAfterTorch == null ||
            !viewModel.isCurrentCaptureRequestState(
                bindingRevision,
                stateAfterTorch,
                configuration,
            )
        ) {
            return
        }

        try {
            viewModel.cameraController.camera2CameraControl
                ?.clearCaptureRequestOptions()
                ?.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to clear capture request options for slow motion", e)
            viewModel.onSlowMotionUnavailable(bindingRevision)
            return
        }

        val stateAfterClear = viewModel.captureRequestState.value
        if (stateAfterClear == null ||
            !viewModel.isCurrentCaptureRequestState(
                bindingRevision,
                stateAfterClear,
                configuration,
            )
        ) {
            return
        }

        screenFlashView.setController(null)
        viewFinder.controller = null
        viewModel.cameraController.unbind()

        val previousScaleType = viewFinder.scaleType
        var bound = false
        try {
            viewFinder.scaleType = PreviewView.ScaleType.FILL_CENTER
            session.attachPreview(viewFinder.surfaceProvider)
            val camera = try {
                session.bind(provider, this, videoConfiguration.camera.cameraSelector)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(LOG_TAG, "Unable to bind slow-motion session", e)
                viewModel.onSlowMotionUnavailable(bindingRevision)
                return
            }
            bound = true
            if (!viewModel.onSlowMotionSessionBound(session, bindingRevision)) {
                return
            }

            coroutineScope {
                launch {
                    camera.cameraInfo.cameraState.asFlow().collect { cameraState ->
                        cameraState.error?.let { error ->
                            Log.e(
                                LOG_TAG,
                                "Slow-motion camera error: code: ${error.code}, type: ${error.type}",
                                error.cause,
                            )
                            viewModel.onSlowMotionUnavailable(bindingRevision)
                        }
                    }
                }
                awaitCancellation()
            }
        } finally {
            try {
                session.unbind(provider)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(LOG_TAG, "Unable to unbind slow-motion session", e)
            } finally {
                if (bound) {
                    viewModel.onSlowMotionSessionReleased(session)
                }
                session.clearPreviewSurfaceProvider()
                viewFinder.scaleType = previousScaleType
                screenFlashView.setController(viewModel.cameraController)
                screenFlashView.setScreenFlashWindow(window)
                viewFinder.controller = viewModel.cameraController
            }
        }
    }

    private suspend fun acquireHdrPreviewSurface(
        width: Int,
        height: Int,
    ): Surface? {
        val view = hdrPreviewSurface
        view.holder.setFixedSize(width, height)
        view.visibility = View.VISIBLE
        val holder = view.holder
        holder.surface?.takeIf { it.isValid }?.let { return it }
        val surface = withTimeoutOrNull(HdrProcessingConfig.HDR_BURST_OPEN_TIMEOUT_MS) {
            suspendCancellableCoroutine<Surface?> { continuation ->
                lateinit var callback: SurfaceHolder.Callback
                callback = object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) {
                        val created = h.surface
                        if (created != null && created.isValid && continuation.isActive) {
                            h.removeCallback(callback)
                            continuation.resume(created)
                        }
                    }

                    override fun surfaceChanged(
                        h: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) = Unit

                    override fun surfaceDestroyed(h: SurfaceHolder) {
                        h.removeCallback(callback)
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    }
                }
                holder.addCallback(callback)
                continuation.invokeOnCancellation { holder.removeCallback(callback) }
                holder.surface?.takeIf { it.isValid }?.let { created ->
                    if (continuation.isActive) {
                        holder.removeCallback(callback)
                        continuation.resume(created)
                    }
                }
            }
        }
        if (surface == null) {
            view.visibility = View.GONE
        }
        return surface
    }

    private fun hideHdrPreviewSurface() {
        hdrPreviewSurface.visibility = View.GONE
    }

    private suspend fun executeHdrPhotoCapture(request: HdrPhotoRequest) {
        var provider: androidx.camera.lifecycle.ProcessCameraProvider? = null
        var session: HdrPhotoSession? = null
        var ownershipStarted = false
        var ordinaryDetached = false
        var callbackStarted = false
        var callbackFinished = false
        var camera2Session: HdrCamera2Session? = null
        var burstCollector: HdrBurstCollector? = null
        val hdrStartMs = SystemClock.elapsedRealtime()
        val hdrStartNs = System.nanoTime()
        val hdrTimings = LinkedHashMap<String, Any>()
        fun recordTiming(name: String) {
            hdrTimings[name] = SystemClock.elapsedRealtime() - hdrStartMs
        }

        fun forwardError(exception: ImageCaptureException) {
            if (!callbackFinished) {
                callbackFinished = true
                try {
                    request.callback.onError(exception)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "HDR photo error callback failed", e)
                }
            }
        }

        fun forwardSaved(output: ImageCapture.OutputFileResults) {
            if (!callbackFinished) {
                callbackFinished = true
                try {
                    request.callback.onImageSaved(output)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "HDR photo saved callback failed", e)
                }
            }
        }

        fun ensureStarted() {
            if (!callbackStarted) {
                callbackStarted = true
                try {
                    request.callback.onCaptureStarted()
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "HDR photo capture-start callback failed", e)
                }
            }
        }

        if (!viewModel.beginHdrPhotoOwnership(request)) {
            forwardError(
                ImageCaptureException(
                    ImageCapture.ERROR_CAPTURE_FAILED,
                    "HDR photo request is no longer current",
                    null,
                )
            )
            viewModel.abortUnstartedHdrPhotoCapture()
            return
        }
        ownershipStarted = true

        try {
            val resolvedProvider = withContext(Dispatchers.IO) {
                viewModel.getCameraProvider()
            }
            provider = resolvedProvider

            if (!viewModel.hasHdrPhotoOwnership(request.requestRevision)) {
                error("HDR photo ownership was lost")
            }

            val viewPort = viewFinder.viewPort ?: error("Viewfinder viewport is unavailable")
            val targetRotation = captureRotation(request.rotation)

            try {
                if (viewModel.cameraController.flashMode == FlashMode.TORCH) {
                    viewModel.cameraController.enableTorch(false).await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to disable torch for HDR photo", e)
            }

            if (!viewModel.hasHdrPhotoOwnership(request.requestRevision)) {
                error("HDR photo ownership was lost")
            }

            request.zoomRatio?.let {
                pendingOrdinaryZoom = PendingPhotoZoom(
                    request.configuration.camera.cameraId,
                    it,
                )
            }
            val conservativeBurstSelection = HdrBurstPolicy.select(
                request.configuration.camera.hdrBurstPolicyInputs(
                    request.configuration.photoAspectRatio,
                )
            )
            val camera2PreviewSurface = if (conservativeBurstSelection != null) {
                acquireHdrPreviewSurface(
                    conservativeBurstSelection.preview.width,
                    conservativeBurstSelection.preview.height,
                )
            } else {
                null
            }
            if (conservativeBurstSelection != null && camera2PreviewSurface == null) {
                Log.w(LOG_TAG, "HDR Camera2 preview surface unavailable, using CameraX")
            }
            hdrPreviewRestoration.coverForCapture(request.requestRevision)
            showPreviewBlur()
            gridView.animate().cancel()
            gridView.alpha = 0f
            viewFinderFocus.isVisible = false
            ordinaryDetached = true
            screenFlashView.setController(null)
            viewFinder.controller = null
            viewModel.cameraController.unbind()
            recordTiming("ordinary_detach")

            suspend fun ensureHdrOwned() {
                currentCoroutineContext().ensureActive()
                check(viewModel.hasHdrPhotoOwnership(request.requestRevision)) {
                    "HDR photo ownership was lost"
                }
            }

            suspend fun bindAndMeter(): HdrAcquisition {
                ensureHdrOwned()
                val candidate = HdrPhotoSession.create(
                    request.configuration,
                    targetRotation,
                )
                session = candidate
                candidate.attachPreview(viewFinder.surfaceProvider)
                val camera = candidate.bind(
                    resolvedProvider,
                    this,
                    request.configuration.camera.cameraSelector,
                    viewPort,
                )
                ensureHdrOwned()
                request.zoomRatio?.let { ratio ->
                    try {
                        camera.cameraControl.setZoomRatio(ratio).await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw IllegalStateException("Unable to restore zoom for HDR photo", e)
                    }
                }
                ensureHdrOwned()
                ensureStarted()
                captureHdrOutput(candidate, DiscardHdrOutput)
                ensureHdrOwned()
                candidate.applyOptions(candidate.whiteBalanceLockOptions())
                ensureHdrOwned()
                val lockedMeterBytes = captureHdrFrame(candidate)
                ensureHdrOwned()
                val exif = ExifInterface(lockedMeterBytes.inputStream())
                val orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
                val baseExposureTimeNs = parseExposureTimeNs(
                    exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                ) ?: error("Unable to read metering exposure time")
                val baseSensitivity = exif.getAttributeInt(
                    ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                    0,
                ).takeIf { it > 0 } ?: error("Missing metering sensitivity")
                val limits = request.configuration.camera.manualExposureLimits
                    ?: error("Manual exposure limits are unavailable")
                val bracket = HdrFusionPolicy.plan(
                    baseExposureTimeNs = baseExposureTimeNs,
                    baseSensitivity = baseSensitivity,
                    exposureRangeNs = limits.exposureTimeNs,
                    sensitivityRange = limits.sensitivity,
                    maxFrameDurationNs = limits.maxFrameDurationNs,
                ) ?: error("Unable to plan HDR exposure bracket")
                return HdrAcquisition(orientation, bracket)
            }

            val fusionJob = currentCoroutineContext()[Job]
            var acquisition: HdrAcquisition? = null
            var decodedFrames: List<DecodedHdrFrame>? = null
            var usedBurstBackend = false

            if (conservativeBurstSelection != null && camera2PreviewSurface != null) {
                val cameraManager = getSystemService(CameraManager::class.java)
                    ?: error("CameraManager is unavailable")
                val burst = HdrCamera2Session(
                    cameraManager,
                    request.configuration.camera.cameraId,
                    request.configuration.camera.availableCaptureRequestKeys,
                    camera2PreviewSurface,
                    conservativeBurstSelection,
                    request,
                )
                camera2Session = burst
                try {
                    ensureHdrOwned()
                    val burstStartMs = SystemClock.elapsedRealtime()
                    val metering = burst.openAndMeter()
                    burst.openedAtMs?.let { opened ->
                        hdrTimings["camera_open"] =
                            (opened - burstStartMs).coerceAtLeast(0L)
                    }
                    burst.meteredAtMs?.let { metered ->
                        hdrTimings["metering"] = (metered -
                            (burst.openedAtMs ?: burstStartMs)).coerceAtLeast(0L)
                    }
                    ensureHdrOwned()
                    val limits = request.configuration.camera.manualExposureLimits
                        ?: error("Manual exposure limits are unavailable")
                    val bracket = HdrFusionPolicy.plan(
                        baseExposureTimeNs = metering.exposureTimeNs,
                        baseSensitivity = metering.sensitivity,
                        exposureRangeNs = limits.exposureTimeNs,
                        sensitivityRange = limits.sensitivity,
                        maxFrameDurationNs = limits.maxFrameDurationNs,
                    ) ?: error("Unable to plan HDR exposure bracket")
                    val actualSelection = HdrBurstPolicy.select(
                        request.configuration.camera.hdrBurstPolicyInputs(
                            request.configuration.photoAspectRatio,
                            bracket.exposures,
                        )
                    )
                    if (actualSelection == null) {
                        val released = burst.closeAndAwait()
                        if (released) {
                            camera2Session = null
                        } else {
                            error("Unable to release HDR Camera2 session")
                        }
                        recordTiming("session_closed")
                    } else {
                        ensureHdrOwned()
                        ensureStarted()
                        val submitStartMs = SystemClock.elapsedRealtime()
                        val collector = burst.submit(bracket)
                        hdrTimings["burst_submit"] =
                            SystemClock.elapsedRealtime() - submitStartMs
                        burstCollector = collector
                        usedBurstBackend = true
                        acquisition = HdrAcquisition(metering.orientation, bracket)
                        var releaseAttempted = false
                        suspend fun releaseBurst(): Boolean {
                            if (camera2Session !== burst) {
                                return true
                            }
                            if (releaseAttempted) {
                                return false
                            }
                            releaseAttempted = true
                            val released = try {
                                burst.closeAndAwait()
                            } finally {
                                collector.close()
                                burstCollector = null
                            }
                            recordTiming("session_closed")
                            if (released) {
                                camera2Session = null
                            }
                            return released
                        }
                        val burstDeadlineNs = System.nanoTime() +
                            actualSelection.acquisitionTimeoutMs * 1_000_000L
                        val decodedBurst =
                            HdrBracketPipeline.collectBurst<DecodedHdrFrame>(
                                count = bracket.exposures.size,
                                awaitFrame = collector::awaitFrame,
                                awaitAcquisition = {
                                    val receivedAt =
                                        collector.awaitAcquisitionBefore(burstDeadlineNs)
                                    hdrTimings["last_jpeg_received"] =
                                        (receivedAt - hdrStartNs) / 1_000_000L
                                },
                                decode = { index, frame, first ->
                                    decodeHdrFrame(
                                        index,
                                        frame.jpeg,
                                        first,
                                        bracket.exposures[index],
                                        frame.result.exposureTimeNs,
                                        frame.result.sensitivity,
                                        frame.result.timestampNs,
                                    )
                                },
                                onAcquisitionComplete = {
                                    ensureHdrOwned()
                                    check(releaseBurst()) {
                                        "Unable to release HDR acquisition session"
                                    }
                                },
                                onAcquisitionAborted = {
                                    if (camera2Session === burst &&
                                        !releaseAttempted
                                    ) {
                                        try {
                                            if (!releaseBurst()) {
                                                Log.w(
                                                    LOG_TAG,
                                                    "HDR Camera2 release remains pending",
                                                )
                                            }
                                        } catch (e: Exception) {
                                            Log.w(
                                                LOG_TAG,
                                                "Unable to release aborted HDR burst",
                                                e,
                                            )
                                        }
                                    }
                                },
                            )
                        decodedFrames = decodedBurst
                        recordTiming("decode_complete")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!burst.hasSubmitted) {
                        Log.w(LOG_TAG, "HDR Camera2 burst unavailable, using CameraX", e)
                        val released = try {
                            burst.closeAndAwait()
                        } catch (releaseError: Exception) {
                            Log.w(LOG_TAG, "Unable to close HDR Camera2 session", releaseError)
                            false
                        }
                        if (!released) {
                            throw IllegalStateException(
                                "Unable to release HDR Camera2 session before fallback",
                                e,
                            )
                        }
                        camera2Session = null
                        recordTiming("session_closed")
                    } else {
                        throw e
                    }
                }
            }

            if (!usedBurstBackend) {
                hideHdrPreviewSurface()
                ensureHdrOwned()
                ensureStarted()
                val fallbackStartMs = SystemClock.elapsedRealtime()
                val fallbackAcquisition = bindAndMeter()
                hdrTimings["metering"] = SystemClock.elapsedRealtime() - fallbackStartMs
                acquisition = fallbackAcquisition
                val fallbackBracket = fallbackAcquisition.bracket
                val hdrSession = session ?: error("HDR session is unavailable")
                val serialDecoded = HdrBracketPipeline.collect<HdrFusionPolicy.Exposure, DecodedHdrFrame>(
                    exposures = fallbackBracket.exposures,
                    capture = { exposure ->
                        ensureHdrOwned()
                        hdrSession.applyOptions(hdrSession.exposureOptions(exposure))
                        ensureHdrOwned()
                        captureHdrFrame(hdrSession)
                    },
                    decode = { frameIndex, frameBytes, first ->
                        decodeHdrFrame(
                            frameIndex,
                            frameBytes,
                            first,
                            fallbackBracket.exposures[frameIndex],
                        )
                    },
                    onAcquisitionComplete = {
                        recordTiming("last_jpeg_received")
                        ensureHdrOwned()
                        val released = releaseHdrSession(resolvedProvider, hdrSession)
                        check(released) { "Unable to release HDR acquisition session" }
                        session = null
                        recordTiming("session_closed")
                    },
                )
                decodedFrames = serialDecoded
                recordTiming("decode_complete")
            }

            val resolvedAcquisition = acquisition ?: error("HDR acquisition is unavailable")
            val outputOrientation = resolvedAcquisition.orientation
            val bracket = resolvedAcquisition.bracket
            val decoded = decodedFrames ?: error("HDR frames are unavailable")
            val sensorTimestamps = decoded.mapNotNull { it.sensorTimestampNs }
            if (sensorTimestamps.isNotEmpty()) {
                hdrTimings["first_sensor_timestamp"] = sensorTimestamps.min()
                hdrTimings["last_sensor_timestamp"] = sensorTimestamps.max()
            }
            val referenceDecoded = decoded.getOrNull(bracket.referenceIndex)
                ?: error("HDR reference frame is missing")
            val referenceExposureTimeNs = referenceDecoded.exposureTimeNs
                ?.takeIf { value -> value > 0L }
                ?: error("HDR reference exposure metadata is missing")
            val referenceSensitivity = referenceDecoded.sensitivity
                .takeIf { value -> value > 0 }
                ?: error("HDR reference sensitivity metadata is missing")
            val usableIndices = decoded.indices.filter { index ->
                if (index == bracket.referenceIndex) return@filter true
                val frame = decoded[index]
                frame.exposureTimeNs?.let { it > 0L } == true &&
                    frame.sensitivity > 0
            }
            check(usableIndices.size >= 2) {
                "HDR bracket has fewer than two usable frames"
            }
            val referenceIndex = usableIndices.indexOf(bracket.referenceIndex)
            check(referenceIndex >= 0) {
                "HDR reference frame is not usable"
            }
            val appliedExposures = usableIndices.map { index ->
                HdrFusionPolicy.Exposure(
                    if (index == bracket.referenceIndex) {
                        referenceExposureTimeNs
                    } else {
                        decoded[index].exposureTimeNs!!
                    },
                    if (index == bracket.referenceIndex) {
                        referenceSensitivity
                    } else {
                        decoded[index].sensitivity
                    },
                )
            }
            val exposureRatios = HdrFusionPolicy.exposureRatios(
                appliedExposures,
                referenceIndex,
            ) ?: error("Unable to derive HDR exposure metadata")
            val frames = usableIndices.map { index -> decoded[index].pixels }
            val firstFrame = decoded[usableIndices.first()]
            val frameWidth = firstFrame.width
            val frameHeight = firstFrame.height
            val jpegBytes = withContext(Dispatchers.Default) {
                currentCoroutineContext().ensureActive()
                val fusionStartMs = SystemClock.elapsedRealtime()
                val fused = try {
                    HdrFusion.fuse(
                        frames,
                        frameWidth,
                        frameHeight,
                        referenceIndex,
                        exposureRatios,
                        isCancelled = { fusionJob?.isActive == false },
                    )
                } catch (e: InterruptedException) {
                    throw CancellationException("HDR fusion cancelled", e)
                }
                hdrTimings["native_fusion"] =
                    SystemClock.elapsedRealtime() - fusionStartMs
                currentCoroutineContext().ensureActive()
                val fusedBitmap = Bitmap.createBitmap(
                    fused,
                    frameWidth,
                    frameHeight,
                    Bitmap.Config.ARGB_8888,
                )
                val orientedBitmap = applyExifOrientation(fusedBitmap, outputOrientation)
                val jpegStream = ByteArrayOutputStream()
                val encodeStartMs = SystemClock.elapsedRealtime()
                try {
                    currentCoroutineContext().ensureActive()
                    if (!orientedBitmap.compress(
                            Bitmap.CompressFormat.JPEG,
                            HdrProcessingConfig.JPEG_QUALITY,
                            jpegStream,
                        )
                    ) {
                        error("Unable to encode fused HDR photo")
                    }
                } finally {
                    orientedBitmap.recycle()
                }
                hdrTimings["jpeg_encode"] =
                    SystemClock.elapsedRealtime() - encodeStartMs
                currentCoroutineContext().ensureActive()
                jpegStream.toByteArray()
            }
            currentCoroutineContext().ensureActive()
            check(viewModel.hasHdrPhotoOwnership(request.requestRevision)) {
                "HDR photo ownership was lost"
            }
            withContext(NonCancellable) {
                val storageStartMs = SystemClock.elapsedRealtime()
                val savedUri = withContext(Dispatchers.IO) {
                    StorageUtils.savePhotoJpeg(
                        applicationContext.contentResolver,
                        jpegBytes,
                        request.timestamp,
                        request.location,
                    )
                } ?: error("Unable to save fused HDR photo")
                hdrTimings["storage_complete"] =
                    SystemClock.elapsedRealtime() - storageStartMs
                forwardSaved(ImageCapture.OutputFileResults(savedUri))
            }
        } catch (e: CancellationException) {
            Log.w(LOG_TAG, "HDR photo capture interrupted", e)
            if (!callbackFinished) {
                forwardError(
                    ImageCaptureException(
                        ImageCapture.ERROR_CAMERA_CLOSED,
                        "HDR photo capture interrupted",
                        e,
                    )
                )
            }
            throw e
        } catch (e: OutOfMemoryError) {
            Log.w(LOG_TAG, "HDR photo capture ran out of memory", e)
            forwardError(
                ImageCaptureException(
                    ImageCapture.ERROR_CAPTURE_FAILED,
                    "HDR photo capture failed",
                    e,
                )
            )
        } catch (e: Exception) {
            Log.w(LOG_TAG, "HDR photo capture failed", e)
            forwardError(
                ImageCaptureException(
                    ImageCapture.ERROR_CAPTURE_FAILED,
                    "HDR photo capture failed",
                    e,
                )
            )
        } finally {
            burstCollector?.close()
            burstCollector = null
            var released = true
            try {
                val currentCamera2 = camera2Session
                val currentSession = session
                if (currentCamera2 != null) {
                    released = withContext(NonCancellable) {
                        currentCamera2.closeAndAwait()
                    }
                    recordTiming("session_closed")
                    if (released) {
                        camera2Session = null
                    }
                } else if (currentSession != null) {
                    val currentProvider = provider
                    if (currentProvider != null) {
                        released = releaseHdrSession(currentProvider, currentSession)
                        if (released) {
                            session = null
                            recordTiming("session_closed")
                        }
                    } else {
                        try {
                            currentSession.clearPreviewSurfaceProvider()
                        } catch (e: Exception) {
                            Log.w(LOG_TAG, "Unable to clear HDR preview provider", e)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to release HDR photo session", e)
                released = false
            } finally {
                try {
                    if (released) {
                        hideHdrPreviewSurface()
                    }
                    if (released && ordinaryDetached) {
                        restoreOrdinaryPhotoPreview()
                        recordTiming("ordinary_preview_restored")
                    }
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Unable to restore ordinary preview after HDR photo", e)
                } finally {
                    if (ordinaryDetached && Log.isLoggable(LOG_TAG, Log.DEBUG)) {
                        Log.d(
                            LOG_TAG,
                            "HDR timing " + hdrTimings.entries.joinToString(",") {
                                "${it.key}=${it.value}"
                            },
                        )
                    }
                    if (ownershipStarted) {
                        if (released) {
                            finishHdrPhotoRelease(request.requestRevision)
                        } else {
                            val currentCamera2 = camera2Session
                            val currentProvider = provider
                            val currentSession = session
                            if (currentCamera2 != null) {
                                hdrPhotoReleasePolicy.recordFailedRelease(
                                    request.requestRevision,
                                )
                                pendingHdrRelease = PendingHdrRelease(
                                    request.requestRevision,
                                ) {
                                    currentCamera2.closeAndAwait()
                                }
                            } else if (currentProvider != null && currentSession != null) {
                                hdrPhotoReleasePolicy.recordFailedRelease(
                                    request.requestRevision,
                                )
                                pendingHdrRelease = PendingHdrRelease(
                                    request.requestRevision,
                                ) {
                                    releaseHdrSession(currentProvider, currentSession)
                                }
                            }
                            viewModel.onHdrPhotoReleaseFailed(request.requestRevision)
                        }
                    } else if (released) {
                        bindingRestart.value++
                    }
                }
            }
        }
    }

    private suspend fun decodeHdrFrame(
        frameIndex: Int,
        jpegBytes: ByteArray,
        first: DecodedHdrFrame?,
        planned: HdrFusionPolicy.Exposure,
        authoritativeExposureTimeNs: Long? = null,
        authoritativeSensitivity: Int? = null,
        sensorTimestampNs: Long? = null,
    ): DecodedHdrFrame {
        val sampleSize = first?.sampleSize ?: calculateHdrSampleSize(jpegBytes)
        val frameExif = ExifInterface(jpegBytes.inputStream())
        val exifExposure = parseExposureTimeNs(
            frameExif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
        )
        val exifIso = frameExif.getAttributeInt(
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            0,
        )
        val appliedExposure = authoritativeExposureTimeNs
            ?.takeIf { it > 0L } ?: exifExposure
        val appliedIso = authoritativeSensitivity
            ?.takeIf { it > 0 } ?: exifIso
        Log.d(
            LOG_TAG,
            "HDR bracket frame $frameIndex: exposure=$appliedExposure iso=$appliedIso " +
                "planned=${planned.exposureTimeNs}/${planned.sensitivity}",
        )
        currentCoroutineContext().ensureActive()
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
        }
        val bitmap = BitmapFactory.decodeByteArray(
            jpegBytes, 0, jpegBytes.size, options,
        ) ?: error("Unable to decode HDR bracket frame")
        try {
            currentCoroutineContext().ensureActive()
            if (first != null &&
                (bitmap.width != first.width ||
                    bitmap.height != first.height ||
                    sampleSize != first.sampleSize)
            ) {
                error("HDR bracket frame dimensions changed")
            }
            val pixelCount = bitmap.width.toLong() * bitmap.height.toLong()
            require(pixelCount in 1L..HdrProcessingConfig.MAX_PROCESSING_PIXELS) {
                "HDR decoded frame exceeds the processing budget"
            }
            val pixels = IntArray(pixelCount.toInt())
            bitmap.getPixels(
                pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height,
            )
            currentCoroutineContext().ensureActive()
            return DecodedHdrFrame(
                pixels,
                bitmap.width,
                bitmap.height,
                sampleSize,
                appliedExposure,
                appliedIso,
                sensorTimestampNs?.takeIf { it > 0L },
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun calculateHdrSampleSize(jpegBytes: ByteArray): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) {
            error("Unable to read HDR frame dimensions")
        }
        var sampleSize = 1
        while (true) {
            val sampledWidth = (width.toLong() + sampleSize - 1) / sampleSize
            val sampledHeight = (height.toLong() + sampleSize - 1) / sampleSize
            if (sampledWidth * sampledHeight <= HdrProcessingConfig.MAX_PROCESSING_PIXELS) {
                return sampleSize
            }
            if (sampleSize > Int.MAX_VALUE / 2) {
                error("Unable to sample HDR frame within the processing budget")
            }
            sampleSize *= 2
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) {
            return bitmap
        }
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true,
        )
        if (rotated !== bitmap) {
            bitmap.recycle()
        }
        return rotated
    }

    private fun parseExposureTimeNs(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val parts = value.split('/')
        return if (parts.size == 2) {
            val numerator = parts[0].toDoubleOrNull() ?: return null
            val denominator = parts[1].toDoubleOrNull() ?: return null
            if (denominator == 0.0) return null
            (numerator / denominator * 1_000_000_000.0).toLong()
        } else {
            value.toDoubleOrNull()?.let { (it * 1_000_000_000.0).toLong() }
        }
    }

    private suspend fun captureHdrOutput(
        session: HdrPhotoSession,
        stream: OutputStream,
    ) = suspendCancellableCoroutine<Unit> { continuation ->
        val options = ImageCapture.OutputFileOptions.Builder(stream).build()
        session.takePicture(
            options,
            hdrCaptureExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onCaptureStarted() = Unit

                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    if (continuation.isActive) {
                        continuation.resume(Unit)
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.failure(exception))
                    }
                }
            },
        )
    }

    private suspend fun captureHdrFrame(session: HdrPhotoSession): ByteArray {
        val stream = ByteArrayOutputStream()
        captureHdrOutput(session, stream)
        return withContext(Dispatchers.Default) {
            ensureActive()
            stream.toByteArray()
        }
    }

    private suspend fun releaseHdrSession(
        provider: androidx.camera.lifecycle.ProcessCameraProvider,
        session: HdrPhotoSession,
    ): Boolean = withContext(NonCancellable) {
        try {
            session.clearPreviewSurfaceProvider()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to clear HDR preview provider", e)
        }
        try {
            session.unbind(provider)
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Unable to unbind HDR photo session", e)
            false
        }
    }

    private fun finishHdrPhotoRelease(revision: Long) {
        hideHdrPreviewSurface()
        if (viewModel.hasHdrPhotoOwnership(revision) &&
            viewModel.completeHdrPhotoCapture(revision) &&
            viewModel.endHdrPhotoOwnership(revision)
        ) {
            hdrPhotoReleasePolicy.clear()
            bindingRestart.value++
        }
    }

    private suspend fun retryHdrPhotoRelease() {
        val inheritedRevision = hdrPhotoReleasePolicy.consumeInheritedRevision(
            manualJobActive = hdrPhotoJob?.isActive == true,
            ownershipRevision = viewModel.hdrPhotoOwnershipRevision(),
        )
        val pending = pendingHdrRelease
        if (pending != null) {
            if (!hdrPhotoReleasePolicy.canRecover(
                    viewModel.hdrPhotoOwnershipRevision()
                )
            ) {
                pendingHdrRelease = null
                hideHdrPreviewSurface()
                return
            }
            val released = pending.release()
            if (!released) {
                viewModel.onHdrPhotoReleaseFailed(pending.revision)
                return
            }
            pendingHdrRelease = null
            hdrPhotoReleasePolicy.completeRecovery(pending.revision)
            finishHdrPhotoRelease(pending.revision)
            return
        }

        if (inheritedRevision != null) {
            finishHdrPhotoRelease(inheritedRevision)
        }
    }

    private suspend fun executeManualPhotoCapture(request: ManualPhotoRequest) {
        var provider: androidx.camera.lifecycle.ProcessCameraProvider? = null
        var session: ManualPhotoSession? = null
        var ownershipStarted = false
        var ordinaryDetached = false
        var captureDispatched = false
        val terminalForwarded = AtomicBoolean(false)

        fun forwardError(exception: ImageCaptureException) {
            if (terminalForwarded.compareAndSet(false, true)) {
                try {
                    request.callback.onError(exception)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Manual photo error callback failed", e)
                }
            }
        }

        fun forwardSaved(output: ImageCapture.OutputFileResults) {
            if (terminalForwarded.compareAndSet(false, true)) {
                try {
                    request.callback.onImageSaved(output)
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Manual photo saved callback failed", e)
                }
            }
        }

        if (!viewModel.beginManualPhotoOwnership(request)) {
            forwardError(
                ImageCaptureException(
                    ImageCapture.ERROR_CAPTURE_FAILED,
                    "Manual photo request is no longer current",
                    null,
                )
            )
            viewModel.abortUnstartedManualPhotoCapture()
            return
        }
        ownershipStarted = true

        try {
            val resolvedProvider = withContext(Dispatchers.IO) {
                viewModel.getCameraProvider()
            }
            provider = resolvedProvider

            if (!viewModel.hasManualPhotoOwnership(request.requestRevision)) {
                error("Manual photo ownership was lost")
            }

            val viewPort = viewFinder.viewPort ?: error("Viewfinder viewport is unavailable")
            val targetRotation = captureRotation(request.rotation)

            try {
                if (viewModel.cameraController.flashMode == FlashMode.TORCH) {
                    viewModel.cameraController.enableTorch(false).await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to disable torch for manual photo", e)
            }

            if (!viewModel.hasManualPhotoOwnership(request.requestRevision)) {
                error("Manual photo ownership was lost")
            }

            request.zoomRatio?.let {
                pendingOrdinaryZoom = PendingPhotoZoom(
                    request.configuration.camera.cameraId,
                    it,
                )
            }
            ordinaryDetached = true
            screenFlashView.setController(null)
            viewFinder.controller = null
            viewModel.cameraController.unbind()

            val manualSession = ManualPhotoSession.create(
                request.configuration,
                request.exposure,
                targetRotation,
            )
            session = manualSession
            manualSession.attachPreview(viewFinder.surfaceProvider)
            val camera = manualSession.bind(
                resolvedProvider,
                this,
                request.configuration.camera.cameraSelector,
                viewPort,
            )

            if (!viewModel.hasManualPhotoOwnership(request.requestRevision)) {
                error("Manual photo ownership was lost")
            }

            val control = Camera2CameraControl.from(camera.cameraControl)
            // The ordinary preview is detached for the whole session, so this
            // binding may carry the authoritative exposure. The sensor latches
            // exposure and frame length at SOF; a projected short exposure on
            // this repeating request would preempt the long still integration
            // (HAL applies the repeating request 30 ms after the still request).
            val options = buildCaptureRequestOptions(
                request.configuration,
                ManualExposurePolicy.manualSessionControls(
                    request.controls,
                    request.exposure,
                ),
                ManualExposurePolicy.RepeatingTarget.MANUAL_SESSION,
            )
            control.setCaptureRequestOptions(options).await()
            if (!viewModel.hasManualPhotoOwnership(request.requestRevision)) {
                error("Manual photo ownership was lost")
            }

            request.zoomRatio?.let { ratio ->
                try {
                    camera.cameraControl.setZoomRatio(ratio).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw IllegalStateException("Unable to restore zoom for manual photo", e)
                }
            }

            if (!viewModel.hasManualPhotoOwnership(request.requestRevision)) {
                error("Manual photo ownership was lost")
            }

            suspendCancellableCoroutine<Unit> { continuation ->
                captureDispatched = true
                manualSession.takePicture(
                    request.outputOptions,
                    ContextCompat.getMainExecutor(this),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onCaptureStarted() {
                            if (viewModel.hasManualPhotoOwnership(request.requestRevision)) {
                                request.callback.onCaptureStarted()
                            }
                        }

                        override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                            try {
                                forwardSaved(output)
                            } finally {
                                if (continuation.isActive) {
                                    continuation.resume(Unit)
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            try {
                                forwardError(exception)
                            } finally {
                                if (continuation.isActive) {
                                    continuation.resume(Unit)
                                }
                            }
                        }
                    },
                )
            }
        } catch (e: CancellationException) {
            Log.w(LOG_TAG, "Manual photo capture interrupted", e)
            if (!captureDispatched) {
                forwardError(
                    ImageCaptureException(
                        ImageCapture.ERROR_CAMERA_CLOSED,
                        "Manual photo capture interrupted",
                        e,
                    )
                )
            }
            throw e
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Manual photo capture failed", e)
            forwardError(
                ImageCaptureException(
                    ImageCapture.ERROR_CAPTURE_FAILED,
                    "Manual photo capture failed",
                    e,
                )
            )
        } finally {
            var released = true
            try {
                val currentProvider = provider
                val currentSession = session
                if (currentProvider != null && currentSession != null) {
                    try {
                        currentSession.clearPreviewSurfaceProvider()
                    } catch (e: Exception) {
                        Log.w(LOG_TAG, "Unable to clear manual preview provider", e)
                    }
                    released = currentSession.unbind(currentProvider)
                }
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to release manual photo session", e)
                released = false
            } finally {
                try {
                    if (released && ordinaryDetached) {
                        restoreOrdinaryPhotoPreview()
                    }
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Unable to restore ordinary preview after manual photo", e)
                } finally {
                    if (ownershipStarted) {
                        if (released) {
                            finishManualPhotoRelease(request.requestRevision)
                        } else {
                            Log.e(LOG_TAG, "Manual photo session remained bound")
                            val currentProvider = provider
                            val currentSession = session
                            if (currentProvider != null && currentSession != null) {
                                manualPhotoReleasePolicy.recordFailedRelease(
                                    request.requestRevision,
                                )
                                pendingManualRelease = PendingManualRelease(
                                    request.requestRevision,
                                    currentProvider,
                                    currentSession,
                                )
                            }
                            viewModel.onManualPhotoReleaseFailed(request.requestRevision)
                        }
                    } else if (released) {
                        bindingRestart.value++
                    }
                }
            }
        }
    }

    private fun finishManualPhotoRelease(revision: Long) {
        if (viewModel.hasManualPhotoOwnership(revision) &&
            viewModel.completeManualPhotoCapture(revision) &&
            viewModel.endManualPhotoOwnership(revision)
        ) {
            manualPhotoReleasePolicy.clear()
            bindingRestart.value++
        }
    }

    private suspend fun retryManualPhotoRelease() {
        val inheritedRevision = manualPhotoReleasePolicy.consumeInheritedRevision(
            manualJobActive = manualPhotoJob?.isActive == true,
            ownershipRevision = viewModel.manualPhotoOwnershipRevision(),
        )
        val pending = pendingManualRelease
        if (pending != null) {
            if (!manualPhotoReleasePolicy.canRecover(
                    viewModel.manualPhotoOwnershipRevision()
                )
            ) {
                pendingManualRelease = null
                return
            }
            val released = try {
                pending.session.unbind(pending.provider)
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Unable to retry manual photo session release", e)
                false
            }
            if (!released) {
                viewModel.onManualPhotoReleaseFailed(pending.revision)
                return
            }
            pendingManualRelease = null
            manualPhotoReleasePolicy.completeRecovery(pending.revision)
            finishManualPhotoRelease(pending.revision)
            return
        }

        if (inheritedRevision != null) {
            finishManualPhotoRelease(inheritedRevision)
        }
    }

    private fun captureRotation(rotation: Rotation): Int = when (rotation) {
        Rotation.ROTATION_0 -> Surface.ROTATION_0
        Rotation.ROTATION_90 -> Surface.ROTATION_270
        Rotation.ROTATION_180 -> Surface.ROTATION_180
        Rotation.ROTATION_270 -> Surface.ROTATION_90
    }

    private fun restoreOrdinaryPhotoPreview() {
        viewFinder.controller = viewModel.cameraController
        screenFlashView.setController(viewModel.cameraController)
        screenFlashView.setScreenFlashWindow(window)
    }

    /**
     * Rebind cameraProvider use cases
     */
    private fun bindCameraUseCases(cameraConfiguration: CameraConfiguration) {
        require(cameraConfiguration.cameraMode != CameraMode.SLOW_MOTION) {
            "Trying to bind ordinary use cases for slow-motion mode"
        }
        require(viewModel.cameraState.value == CameraState.IDLE) {
            "Trying to rebind camera while camera is not in IDLE state"
        }

        // Show blurred preview
        if (!hdrPreviewRestoration.hasCover) {
            showPreviewBlur()
        }

        // Unbind previous use cases
        viewModel.cameraController.unbind()

        // Hide grid until preview is ready
        gridView.animate().cancel()
        gridView.alpha = 0f

        // If the current camera doesn't support the selected camera mode, give up
        require(cameraConfiguration.camera.supportsCameraMode(cameraConfiguration.cameraMode)) {
            "Selected camera mode (${
                cameraConfiguration.cameraMode
            }) not supported by camera ${cameraConfiguration.camera.cameraId}"
        }

        // Make sure the extension mode is supported
        require(
            cameraConfiguration.camera.supportsExtensionMode(
                cameraConfiguration.extensionMode
            )
        ) {
            "Selected extension mode (${
                cameraConfiguration.extensionMode
            }) not supported by camera ${cameraConfiguration.camera.cameraId}"
        }

        // Frame the preview exactly like the configuration will be captured
        val previewAspectRatio = when (cameraConfiguration) {
            is CameraConfiguration.Photo -> cameraConfiguration.photoAspectRatio

            is CameraConfiguration.Video -> when (
                cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ]?.previewAspectRatio
            ) {
                PreviewAspectRatio.RATIO_4_3 -> AspectRatio.RATIO_4_3
                PreviewAspectRatio.RATIO_16_9, null -> AspectRatio.RATIO_16_9
            }

            is CameraConfiguration.Qr -> AspectRatio.RATIO_4_3
        }
        viewModel.cameraController.previewResolutionSelector =
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(
                    AspectRatioStrategy(
                        previewAspectRatio,
                        AspectRatioStrategy.FALLBACK_RULE_AUTO,
                    )
                )
                .build()

        // Initialize the use case we want and set its properties
        val cameraUseCases = when (cameraConfiguration) {
            is CameraConfiguration.Photo -> {
                require(
                    cameraConfiguration.photoCaptureMode != ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG
                            || cameraConfiguration.camera.supportsZsl
                ) {
                    "Requested ZSL capture mode when the camera doesn't support it"
                }

                require(
                    cameraConfiguration.camera.supportedPhotoOutputFormats.contains(
                        cameraConfiguration.photoOutputFormat
                    )
                ) {
                    "Selected photo output format (${
                        cameraConfiguration.photoOutputFormat
                    } not supported by camera ${cameraConfiguration.camera.cameraId})"
                }

                viewModel.cameraController.imageCaptureMode = cameraConfiguration.photoCaptureMode

                viewModel.cameraController.imageOutputFormat = when (
                    cameraConfiguration.photoOutputFormat
                ) {
                    PhotoOutputFormat.JPEG -> ImageCapture.OUTPUT_FORMAT_JPEG
                    PhotoOutputFormat.JPEG_ULTRA_HDR -> ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
                    PhotoOutputFormat.RAW -> ImageCapture.OUTPUT_FORMAT_RAW
                    PhotoOutputFormat.RAW_JPEG -> ImageCapture.OUTPUT_FORMAT_RAW_JPEG
                }

                viewModel.cameraController.imageCaptureResolutionSelector =
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(
                            AspectRatioStrategy(
                                cameraConfiguration.photoAspectRatio,
                                AspectRatioStrategy.FALLBACK_RULE_AUTO,
                            )
                        )
                        .setAllowedResolutionMode(
                            if (cameraConfiguration.enableHighResolution) {
                                ResolutionSelector.PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE
                            } else {
                                ResolutionSelector.PREFER_CAPTURE_RATE_OVER_HIGHER_RESOLUTION
                            }
                        )
                        .build()

                CameraController.IMAGE_CAPTURE
            }

            is CameraConfiguration.Video -> {
                // Check whether or not the video quality is supported
                val videoQualityInfo = cameraConfiguration.camera.supportedVideoQualities[
                    cameraConfiguration.videoQuality
                ] ?: error("Video quality not supported by the camera")

                require(
                    videoQualityInfo.supportedFrameRates.contains(
                        cameraConfiguration.videoFrameRate
                    )
                ) {
                    "Video frame rate not supported with the requested video quality"
                }

                require(
                    videoQualityInfo.supportedDynamicRanges.contains(
                        cameraConfiguration.videoDynamicRange
                    )
                ) {
                    "Video dynamic range not supported with the requested video quality"
                }

                // Set the quality
                viewModel.cameraController.videoCaptureQualitySelector =
                    QualitySelector.from(cameraConfiguration.videoQuality)

                // Set the dynamic range
                viewModel.cameraController.videoCaptureDynamicRange =
                    cameraConfiguration.videoDynamicRange.dynamicRange

                // Set video mirror mode
                viewModel.cameraController.videoCaptureMirrorMode =
                    when (cameraConfiguration.videoMirrorMode) {
                        VideoMirrorMode.OFF -> MirrorMode.MIRROR_MODE_OFF
                        VideoMirrorMode.ON -> MirrorMode.MIRROR_MODE_ON
                        VideoMirrorMode.ON_FFC_ONLY -> when (
                            cameraConfiguration.camera.cameraFacing
                        ) {
                            CameraFacing.FRONT -> MirrorMode.MIRROR_MODE_ON
                            else -> MirrorMode.MIRROR_MODE_OFF
                        }
                    }

                CameraController.VIDEO_CAPTURE
            }

            is CameraConfiguration.Qr -> {
                viewModel.cameraController.setImageAnalysisAnalyzer(
                    viewModel.cameraExecutor, viewModel.qrImageAnalyzer
                )

                CameraController.IMAGE_ANALYSIS
            }
        }

        // Get the camera selector
        val cameraSelector = viewModel.getExtensionEnabledCameraSelector(
            cameraConfiguration.camera, cameraConfiguration.extensionMode
        )

        // Workaround: We cannot set flash mode to screen with a non front facing camera.
        // VM will set the correct value later on
        if (cameraConfiguration.camera.cameraFacing != CameraFacing.FRONT
            && viewModel.cameraController.flashMode == FlashMode.SCREEN
        ) {
            viewModel.cameraController.flashMode = FlashMode.OFF
        }

        // Bind use cases to camera
        viewModel.cameraController.cameraSelector = cameraSelector
        viewModel.cameraController.setEnabledUseCases(cameraUseCases)

        // Bind camera controller to lifecycle
        viewModel.cameraController.bindToLifecycle(this)

        // Restore settings that can be set on the fly
        viewModel.setVideoMicrophoneEnabled(viewModel.videoMicMode.value)

        // Reset exposure level
        viewModel.setExposureCompensationLevel(0.5f)
    }

    private fun buildCaptureRequestOptions(
        configuration: CameraConfiguration,
        manualControls: ManualControls?,
        repeatingTarget: ManualExposurePolicy.RepeatingTarget,
    ): CaptureRequestOptions {
        check(
            manualControls == null ||
                (configuration is CameraConfiguration.Photo &&
                    configuration.cameraMode == CameraMode.PRO &&
                    configuration.extensionMode == ExtensionMode.NONE)
        )

        val options = configuration.camera2Options
        val video = configuration as? CameraConfiguration.Video
        val vendorHdrMode: Boolean? = video
            ?.takeIf {
                it.camera.supportsVendorVideoHdr && it.cameraMode == CameraMode.VIDEO
            }
            ?.vendorHdrEnabled
        val repeatingControls = repeatingManualControls(
            configuration,
            manualControls,
            repeatingTarget,
        )

        return CaptureRequestOptions.Builder()
            .setFrameRate(video?.videoFrameRate)
            .setVideoStabilizationMode(
                video?.let {
                    VideoStabilizationPolicy.resolve(
                        ordinaryVideo = it.cameraMode == CameraMode.VIDEO,
                        enabled = it.enableVideoStabilization,
                        supportedModes = it.camera.supportedVideoStabilizationModes,
                    )
                }
            )
            .setVideoHdrMode(vendorHdrMode)
            .setEdgeMode(options.edgeMode)
            .setNoiseReductionMode(options.noiseReductionMode)
            .setShadingMode(options.shadingMode)
            .setColorCorrectionAberrationMode(options.colorCorrectionAberrationMode)
            .setDistortionCorrectionMode(options.distortionCorrectionMode)
            .setHotPixelMode(options.hotPixelMode)
            .setManualControls(repeatingControls)
            .build()
    }

    private fun repeatingManualControls(
        configuration: CameraConfiguration,
        manualControls: ManualControls?,
        repeatingTarget: ManualExposurePolicy.RepeatingTarget,
    ): ManualControls? = if (
        configuration is CameraConfiguration.Photo &&
        configuration.cameraMode == CameraMode.PRO
    ) {
        ManualExposurePolicy.repeatingControls(
            manualControls,
            configuration.camera.previewExposureLimitNs,
            repeatingTarget,
        )
    } else {
        manualControls
    }

    private fun updateGalleryButton(uri: Uri?, fromCapture: Boolean) {
        runOnUiThread {
            val keyguardLocked = keyguardManager.isKeyguardLocked

            galleryButtonIconImageView.setImageResource(
                when (keyguardLocked) {
                    true -> R.drawable.ic_lock
                    false -> R.drawable.ic_image
                }
            )

            if (keyguardLocked && !fromCapture) {
                return@runOnUiThread
            }

            galleryButtonUri = uri

            // When keyguard is unlocked, we want media from MediaStore, else we only trust the
            // ones coming from the capture
            uri?.also {
                galleryButtonPreviewImageView.load(uri) {
                    decoderFactory(VideoFrameDecoder.Factory())
                    crossfade(true)
                    scale(Scale.FILL)
                    size(75.px)
                    error(R.drawable.ic_image)
                    fallback(R.drawable.ic_image)
                    listener(
                        onCancel = {
                            galleryButtonPreviewImageView.isVisible = false
                            galleryButtonIconImageView.isVisible = true
                        },
                        onError = { _, _ ->
                            galleryButtonPreviewImageView.isVisible = false
                            galleryButtonIconImageView.isVisible = true
                        },
                        onSuccess = { _, _ ->
                            galleryButtonPreviewImageView.isVisible = true
                            galleryButtonIconImageView.isVisible = false
                        }
                    )
                }
            } ?: run {
                galleryButtonIconImageView.isVisible = true
                galleryButtonPreviewImageView.isVisible = false
            }
        }
    }

    private fun dismissKeyguardAndRun(runnable: () -> Unit) {
        if (!keyguardManager.isKeyguardLocked) {
            runnable()
            return
        }

        keyguardManager.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    super.onDismissSucceeded()
                    runnable()
                }
            }
        )
    }

    private fun openGallery() {
        lifecycleScope.launch {
            // secureMediaUris will be cleared if keyguard is unlocked
            // or none of the items were found.
            withContext(Dispatchers.IO) {
                updateSecureMediaUris(keyguardManager.isKeyguardLocked)
            }

            if (keyguardManager.isKeyguardLocked) {
                // In this state the only thing we can do is launch a secure review intent
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && secureMediaUris.isNotEmpty()
                ) {
                    val intent = Intent(
                        MediaStore.ACTION_REVIEW_SECURE, secureMediaUris.first()
                    ).apply {
                        flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                        if (secureMediaUris.size > 1) {
                            clipData = ClipData.newUri(
                                contentResolver, null, secureMediaUris[1]
                            ).apply {
                                for (i in 2 until secureMediaUris.size) {
                                    addItem(contentResolver, ClipData.Item(secureMediaUris[i]))
                                }
                            }
                        }
                    }
                    runCatching {
                        startActivity(intent)
                        return@launch
                    }
                }
            }

            galleryButtonUri?.also { uri ->
                // Try to open the Uri in the non secure gallery
                dismissKeyguardAndRun {
                    mutableListOf<String>().apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            add(MediaStore.ACTION_REVIEW)
                        }
                        add(Intent.ACTION_VIEW)
                    }.forEach {
                        val intent = Intent(it, uri).apply {
                            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                        }
                        runCatching {
                            startActivity(intent)
                            return@dismissKeyguardAndRun
                        }
                    }
                }
            } ?: run {
                // If the Uri is null, attempt to launch non secure-gallery
                dismissKeyguardAndRun {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        type = "image/*"
                    }
                    runCatching {
                        startActivity(intent)
                    }
                }
            }
        }
    }

    private fun openCapturePreview(uri: Uri, mediaType: MediaType) {
        runOnUiThread {
            capturePreviewLayout.updateSource(uri, mediaType)
            capturePreviewLayout.isVisible = true
        }
    }

    private fun openCapturePreview(photoInputStream: InputStream) {
        runOnUiThread {
            capturePreviewLayout.updateSource(photoInputStream)
            capturePreviewLayout.isVisible = true
        }
    }

    /**
     * When the user took a photo or a video and confirmed it, its URI gets sent back to the
     * app that sent the intent and closes the camera.
     */
    private fun sendIntentResultAndExit(input: Any) {
        // The user confirmed the choice
        var outputUri: Uri? = null
        if (intent.extras?.containsKey(MediaStore.EXTRA_OUTPUT) == true) {
            outputUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.extras?.getParcelable(MediaStore.EXTRA_OUTPUT, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.extras?.get(MediaStore.EXTRA_OUTPUT) as Uri
            }
        }

        outputUri?.let {
            try {
                contentResolver.openOutputStream(it, "wt").use { outputStream ->
                    when (input) {
                        is InputStream -> input.use {
                            input.copyTo(outputStream!!)
                        }

                        is Uri -> contentResolver.openInputStream(input).use { inputStream ->
                            inputStream!!.copyTo(outputStream!!)
                        }

                        else -> throw IllegalStateException("Input is not Uri or InputStream")
                    }
                }

                setResult(RESULT_OK)
            } catch (exc: FileNotFoundException) {
                Log.e(LOG_TAG, "Failed to open URI")
                setResult(RESULT_CANCELED)
            }
        } ?: setResult(RESULT_OK, Intent().apply {
            when (input) {
                is InputStream -> {
                    // No output URI provided, so return the photo inline as a downscaled Bitmap.
                    action = "inline-data"
                    val transform = ExifUtils.getTransform(input)
                    val bitmap = input.use { BitmapFactory.decodeStream(input) }
                    val scaledAndRotatedBitmap = bitmap.scale(
                        SINGLE_CAPTURE_INLINE_MAX_SIDE_LEN_PIXELS
                    ).transform(transform)
                    putExtra("data", scaledAndRotatedBitmap)
                }

                is Uri -> {
                    // We saved the media (video), so return the URI that we saved.
                    data = input
                    flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    putExtra(MediaStore.EXTRA_OUTPUT, input)
                }

                else -> throw IllegalStateException("Input is not Uri or InputStream")
            }
        })

        finish()
    }

    private fun updateVideoQualityButton(quality: Quality) {
        videoQualityButton.setCompoundDrawablesWithIntrinsicBounds(
            0,
            when (quality) {
                Quality.SD -> R.drawable.ic_sd
                Quality.HD -> R.drawable.ic_hd
                Quality.FHD -> R.drawable.ic_full_hd
                Quality.QHD -> R.drawable.ic_qhd
                Quality.UHD -> R.drawable.ic_4k
                else -> throw Exception("Unknown video quality $quality")
            },
            0,
            0
        )
        videoQualityButton.setText(
            when (quality) {
                Quality.SD -> R.string.video_quality_sd
                Quality.HD -> R.string.video_quality_hd
                Quality.FHD -> R.string.video_quality_fhd
                Quality.QHD -> R.string.video_quality_qhd
                Quality.UHD -> R.string.video_quality_uhd
                else -> throw Exception("Unknown video quality $quality")
            }
        )
    }

    private fun configureOptionsToolbar(mode: CameraMode) {
        setOpenOptionsToolbar(null, animate = false)
        secondaryTopBarLayout.clearAnimation()
        secondaryTopBarLayout.isVisible = false

        val chrome = ModeChrome.visibleIn(mode)
        val pro = ModeChrome.PRO_TOOLBAR in chrome
        proToolbarReveal.onModeConfigured(mode)

        proButton.isVisible = ModeChrome.PRO_BUTTON in chrome
        proOptionsButton.isVisible = pro
        lensSelectorLayout.isVisible = ModeChrome.LENS_SELECTOR in chrome

        proDropdownContainer.visibility = if (pro) View.INVISIBLE else View.GONE
        proDropdownBackground.visibility = if (pro) View.INVISIBLE else View.GONE

        aspectRatioButton.isVisible = ModeChrome.ASPECT_RATIO_BUTTON in chrome
        videoDynamicRangeButton.isVisible =
            ModeChrome.VIDEO_DYNAMIC_RANGE_BUTTON in chrome
        videoVendorHdrButton.isVisible =
            ModeChrome.VIDEO_VENDOR_HDR_BUTTON in chrome
        micButton.isVisible = ModeChrome.MIC_BUTTON in chrome

        if (ModeChrome.PHOTO_ULTRA_HDR_BUTTON !in chrome) {
            photoUltraHdrButton.isVisible = false
        }
        if (ModeChrome.PHOTO_HDR_BUTTON !in chrome) {
            photoHdrButton.isVisible = false
        }
        if (ModeChrome.VIDEO_STABILIZATION_BUTTON !in chrome) {
            videoStabilizationButton.isVisible = false
        }
        if (ModeChrome.VIDEO_VENDOR_HDR_BUTTON !in chrome) {
            videoVendorHdrButton.isVisible = false
        }

        timerButton.isVisible = ModeChrome.TIMER_BUTTON in chrome
        gridButton.isVisible = ModeChrome.GRID_BUTTON in chrome
        settingsButton.isVisible = ModeChrome.SETTINGS_BUTTON in chrome

        if (!pro) {
            manualButtons.values.forEach {
                it.isVisible = false
                it.isEnabled = false
            }
        }
        renderProDropdown(0f)
        updateProDropdownPlacement()
        if (pro) {
            openOptionsToolbar = OptionsToolbar.PRO
            optionsToolbarBackCallback.isEnabled = true
            setProDropdownExpanded(false, animate = false)
            revealProToolbarIfReady()
        }
    }

    private fun revealProToolbarIfReady() {
        if (openOptionsToolbar != OptionsToolbar.PRO ||
            displayedCameraMode.value != CameraMode.PRO ||
            viewModel.cameraMode.value != CameraMode.PRO
        ) {
            return
        }
        if (proToolbarReveal.consumeReveal()) {
            setProDropdownExpanded(true, animate = true)
        }
    }

    private fun toggleOptionsToolbar(toolbar: OptionsToolbar) {
        val mode = viewModel.cameraMode.value
        if (mode == CameraMode.QR ||
            (toolbar == OptionsToolbar.PRO &&
                (mode != CameraMode.PRO || proToolbarReveal.isAwaitingPreview)) ||
            (viewModel.isSlowMotionOwned && mode != CameraMode.SLOW_MOTION) ||
            (mode == CameraMode.SLOW_MOTION &&
                viewModel.cameraState.value != CameraState.IDLE)
        ) {
            return
        }

        setOpenOptionsToolbar(
            if (openOptionsToolbar == toolbar) null else toolbar
        )
    }

    private fun setOpenOptionsToolbar(
        toolbar: OptionsToolbar?,
        animate: Boolean = true,
    ) {
        openOptionsToolbar = toolbar
        optionsToolbarBackCallback.isEnabled = toolbar != null
        if (toolbar != OptionsToolbar.PRO) {
            proToolbarReveal.onToolbarCancelled()
        }

        when (toolbar) {
            OptionsToolbar.PHOTO -> {
                setProDropdownExpanded(false, animate)
                if (!secondaryTopBarLayout.isVisible) {
                    secondaryTopBarLayout.clearAnimation()
                    secondaryTopBarLayout.slideUp()
                }
                secondaryTopBarLayout.doOnPreDraw {
                    if (openOptionsToolbar != OptionsToolbar.PHOTO) {
                        return@doOnPreDraw
                    }
                    it.scrollTo(0, 0)
                }
            }

            OptionsToolbar.PRO -> {
                if (secondaryTopBarLayout.isVisible) {
                    secondaryTopBarLayout.slideDown()
                } else {
                    secondaryTopBarLayout.clearAnimation()
                    secondaryTopBarLayout.isVisible = false
                }
                setProDropdownExpanded(true, animate)
            }

            null -> {
                if (secondaryTopBarLayout.isVisible) {
                    if (animate) {
                        secondaryTopBarLayout.slideDown()
                    } else {
                        secondaryTopBarLayout.clearAnimation()
                        secondaryTopBarLayout.isVisible = false
                    }
                }
                setProDropdownExpanded(false, animate)
            }
        }
    }

    private fun setProDropdownExpanded(
        expanded: Boolean,
        animate: Boolean,
    ) {
        proDropdownAnimator?.cancel()
        proDropdownAnimator = null
        val generation = ++proDropdownRequestGeneration
        pendingProToolbarScroll = expanded && !animate

        updateProChevron(expanded)

        val target = if (expanded) 1f else 0f

        if (!animate || !proOptionsButton.isVisible ||
            proDropdownProgress == target
        ) {
            renderProDropdown(target)
            if (pendingProToolbarScroll) {
                proTopBarLayout.doOnPreDraw {
                    if (generation == proDropdownRequestGeneration) {
                        applyPendingProToolbarScroll()
                    }
                }
            }
            return
        }

        if (expanded && proTopBarLayout.height == 0) {
            proTopBarLayout.doOnPreDraw {
                if (generation != proDropdownRequestGeneration ||
                    openOptionsToolbar != OptionsToolbar.PRO ||
                    !proOptionsButton.isVisible ||
                    proTopBarLayout.height == 0
                ) {
                    return@doOnPreDraw
                }
                scrollProToolbarToEnd()
                animateProDropdownTo(target)
            }
            return
        }

        if (expanded) {
            scrollProToolbarToEnd()
        }
        animateProDropdownTo(target)
    }

    private fun animateProDropdownTo(target: Float) {
        proDropdownAnimator?.cancel()

        val remaining = abs(target - proDropdownProgress)
        if (remaining <= 0f) {
            renderProDropdown(target)
            return
        }

        val duration = resources.getInteger(
            android.R.integer.config_shortAnimTime
        ).toLong()

        proDropdownAnimator = ValueAnimator.ofFloat(
            proDropdownProgress,
            target,
        ).apply {
            this.duration = (duration * remaining).roundToLong().coerceAtLeast(1L)
            addUpdateListener {
                renderProDropdown(it.animatedValue as Float)
            }
            start()
        }
    }

    private fun renderProDropdown(progress: Float) {
        proDropdownProgress = progress.coerceIn(0f, 1f)

        val geometry = ProDropdownGeometry.layout(
            progress = proDropdownProgress,
            safeTop = proOptionsButton.paddingTop,
            rowHeight = proTopBarLayout.height,
            gap = resources.getDimensionPixelSize(R.dimen.camera_pro_trigger_gap),
        )

        proOptionsButton.translationY = geometry.triggerTranslationY
        proChevron.rotation = geometry.chevronRotation
        proTopBarLayout.translationY = geometry.rowTranslationY

        if (!proOptionsButton.isVisible) {
            proDropdownContainer.visibility = View.GONE
            proDropdownBackground.visibility = View.GONE
            return
        }

        proDropdownClip.set(
            0,
            geometry.backgroundTop,
            proDropdownBackground.width,
            geometry.backgroundBottom.coerceIn(0, proDropdownBackground.height),
        )
        proDropdownBackground.clipBounds = proDropdownClip

        val visible = proDropdownProgress > 0f
        proDropdownContainer.visibility =
            if (visible) View.VISIBLE else View.INVISIBLE
        proDropdownBackground.visibility =
            if (visible) View.VISIBLE else View.INVISIBLE
    }

    private fun scrollProToolbarToEnd() {
        val content = proTopBarLayout.getChildAt(0) ?: return
        val viewport = (
            proTopBarLayout.width - proTopBarLayout.paddingLeft - proTopBarLayout.paddingRight
        ).coerceAtLeast(0)
        val maxScroll = (content.width - viewport).coerceAtLeast(0)
        val rtl = proTopBarLayout.layoutDirection == View.LAYOUT_DIRECTION_RTL
        proTopBarLayout.scrollTo(if (rtl) 0 else maxScroll, 0)
    }

    private fun applyPendingProToolbarScroll() {
        if (!pendingProToolbarScroll ||
            openOptionsToolbar != OptionsToolbar.PRO ||
            !proOptionsButton.isVisible ||
            proTopBarLayout.width == 0 ||
            manualButtons.values.none { it.isVisible }
        ) {
            return
        }

        scrollProToolbarToEnd()
        pendingProToolbarScroll = false
    }

    private fun updateProChevron(expanded: Boolean) {
        val description = getString(
            if (expanded) {
                R.string.pro_options_collapse
            } else {
                R.string.pro_options_expand
            }
        )

        proOptionsButton.contentDescription = description
        ViewCompat.setStateDescription(proOptionsButton, description)
    }

    private fun updateProDropdownPlacement() {
        if (!proOptionsButton.isVisible || viewFinder.width == 0) {
            return
        }

        val gap = resources.getDimensionPixelSize(
            R.dimen.camera_pro_dropdown_margin
        )
        val size = maxOf(
            resources.getDimensionPixelSize(R.dimen.camera_pro_trigger_width),
            resources.getDimensionPixelSize(R.dimen.camera_pro_trigger_height),
        )

        val finder = Rect()
        val islandRect = Rect()
        var island: ProDropdownGeometry.Bounds? = null

        if (viewFinder.getGlobalVisibleRect(finder) &&
            islandView.isShown &&
            islandView.getGlobalVisibleRect(islandRect)
        ) {
            island = ProDropdownGeometry.Bounds(
                left = islandRect.left - finder.left,
                top = islandRect.top - finder.top,
                right = islandRect.right - finder.left,
                bottom = islandRect.bottom - finder.top,
            )
        }

        val clearance = ProDropdownGeometry.clearance(
            safeInsetTop = safeInsetTop,
            gap = gap,
            finderWidth = viewFinder.width,
            safeInsetLeft = safeInsetLeft,
            safeInsetRight = safeInsetRight,
            triggerSize = size,
            rowHeight = proTopBarLayout.height,
            island = island,
        )

        if (proOptionsButton.paddingTop != clearance) {
            proOptionsButton.setPadding(0, clearance, 0, 0)
        }

        val params = proDropdownContainer.layoutParams
            as ViewGroup.MarginLayoutParams

        if (params.topMargin != clearance) {
            params.topMargin = clearance
            proDropdownContainer.layoutParams = params
        }

        renderProDropdown(proDropdownProgress)
    }

    private fun setupManualToolbar() {
        manualButtons.forEach { (parameter, button) ->
            button.setOnClickListener {
                if (viewModel.cameraMode.value != CameraMode.PRO ||
                    viewModel.isSlowMotionOwned ||
                    viewModel.inSingleCaptureMode.value
                ) {
                    return@setOnClickListener
                }
                val revision = manualToolbarRevision ?: return@setOnClickListener
                if (viewModel.cycleManualControl(parameter, revision)) {
                    manualToolbarRevision = null
                    manualButtons.values.forEach { it.isEnabled = false }
                }
            }
        }
    }

    private fun renderManualToolbar(
        mode: CameraMode,
        cameraState: CameraState,
        ready: Boolean,
        limits: ManualControls.Limits?,
        state: CaptureRequestSession.State<CameraConfiguration, ManualControls>?,
    ) {
        manualToolbarRevision = null

        val configuration = state?.configuration
        if (mode != CameraMode.PRO ||
            configuration?.cameraMode != CameraMode.PRO ||
            limits == null ||
            state == null
        ) {
            manualButtons.values.forEach {
                it.isVisible = false
                it.isEnabled = false
            }
            return
        }

        val presets = ManualControlPresets(limits)
        val controls = state.manualControls
        val liveState = viewModel.captureRequestState.value
        val canInteract = cameraState == CameraState.IDLE &&
                ready &&
                !viewModel.isSlowMotionOwned &&
                !viewModel.inSingleCaptureMode.value &&
                liveState != null &&
                liveState.revision == state.revision &&
                liveState.configuration === state.configuration
        if (canInteract) {
            manualToolbarRevision = state.revision
        }

        manualButtons.forEach { (parameter, button) ->
            val supported = presets.supports(parameter)
            button.isVisible = supported
            button.isEnabled = supported && canInteract
            if (!supported) {
                return@forEach
            }

            when (parameter) {
                ManualControlPresets.Parameter.ISO -> {
                    val sensitivity = controls?.exposure?.sensitivity
                    button.text = if (sensitivity == null) {
                        getString(R.string.manual_iso_auto)
                    } else {
                        resources.getString(R.string.manual_exposure_iso, sensitivity)
                    }
                    button.contentDescription = button.text
                }

                ManualControlPresets.Parameter.SHUTTER -> {
                    val exposureTimeNs = controls?.exposure?.exposureTimeNs
                    button.text = if (exposureTimeNs == null) {
                        getString(R.string.manual_shutter_auto)
                    } else {
                        resources.getString(
                            R.string.manual_shutter_value,
                            formatShutterSpeed(exposureTimeNs),
                        )
                    }
                    button.contentDescription = if (exposureTimeNs == null) {
                        getString(R.string.manual_shutter_auto)
                    } else {
                        resources.getString(
                            R.string.manual_exposure_shutter,
                            formatShutterSpeed(exposureTimeNs),
                        )
                    }
                }

                ManualControlPresets.Parameter.WHITE_BALANCE -> {
                    val whiteBalance = controls?.whiteBalance
                    button.text = if (whiteBalance == null) {
                        getString(R.string.manual_wb_auto)
                    } else {
                        resources.getString(
                            R.string.manual_wb_value,
                            whiteBalanceShortLabel(whiteBalance),
                        )
                    }
                    button.contentDescription = if (whiteBalance == null) {
                        getString(R.string.manual_wb_auto)
                    } else {
                        resources.getString(
                            R.string.manual_white_balance_content_description,
                            whiteBalanceLabel(whiteBalance),
                        )
                    }
                }

                ManualControlPresets.Parameter.FOCUS -> {
                    val distance = controls?.focusDistance
                    button.text = when {
                        distance == null -> getString(R.string.manual_focus_auto)
                        distance == 0f -> getString(R.string.manual_focus_inf)
                        else -> resources.getString(R.string.manual_focus_value, distance)
                    }
                    button.contentDescription = if (distance == null) {
                        getString(R.string.manual_focus_auto)
                    } else {
                        focusDistanceLabel(distance)
                    }
                }
            }
        }

        if (pendingProToolbarScroll) {
            val generation = proDropdownRequestGeneration
            proTopBarLayout.doOnPreDraw {
                if (generation == proDropdownRequestGeneration) {
                    applyPendingProToolbarScroll()
                }
            }
        }
    }

    private fun whiteBalanceShortLabel(whiteBalance: WhiteBalance?): String =
        getString(
            when (whiteBalance) {
                null -> R.string.manual_exposure_auto
                WhiteBalance.INCANDESCENT -> R.string.manual_wb_incandescent_short
                WhiteBalance.FLUORESCENT -> R.string.manual_wb_fluorescent_short
                WhiteBalance.WARM_FLUORESCENT -> R.string.manual_wb_warm_fluorescent_short
                WhiteBalance.DAYLIGHT -> R.string.manual_wb_daylight_short
                WhiteBalance.CLOUDY_DAYLIGHT -> R.string.manual_wb_cloudy_short
                WhiteBalance.TWILIGHT -> R.string.manual_wb_twilight_short
                WhiteBalance.SHADE -> R.string.manual_wb_shade_short
            }
        )

    private fun focusDistanceLabel(distance: Float): String {
        if (distance == 0f) {
            return resources.getString(R.string.manual_focus_infinity)
        }

        val label = resources.getString(R.string.manual_focus_diopters, distance)
        val zeroLabel = resources.getString(R.string.manual_focus_diopters, 0f)
        return if (label == zeroLabel) {
            // The resource formats two decimals; a smaller positive value would read 0.00 D.
            resources.getString(R.string.manual_focus_less_than, 0.01f)
        } else {
            label
        }
    }

    private fun whiteBalanceLabel(whiteBalance: WhiteBalance?): String =
        getString(
            when (whiteBalance) {
                null -> R.string.manual_exposure_auto
                WhiteBalance.INCANDESCENT -> R.string.white_balance_incandescent
                WhiteBalance.FLUORESCENT -> R.string.white_balance_fluorescent
                WhiteBalance.WARM_FLUORESCENT -> R.string.white_balance_warm_fluorescent
                WhiteBalance.DAYLIGHT -> R.string.white_balance_daylight
                WhiteBalance.CLOUDY_DAYLIGHT -> R.string.white_balance_cloudy_daylight
                WhiteBalance.TWILIGHT -> R.string.white_balance_twilight
                WhiteBalance.SHADE -> R.string.white_balance_shade
            }
        )

    private fun formatShutterSpeed(exposureTimeNs: Long): String {
        if (exposureTimeNs <= 0L) {
            return resources.getString(R.string.manual_exposure_nanoseconds, exposureTimeNs)
        }

        if (exposureTimeNs < NANOSECONDS_PER_SECOND) {
            val reciprocal = NANOSECONDS_PER_SECOND.toDouble() / exposureTimeNs
            val rounded = reciprocal.roundToLong()
            return if (abs(reciprocal - rounded) < 0.01) {
                resources.getString(R.string.manual_exposure_shutter_fraction, rounded)
            } else {
                String.format(
                    Locale.US,
                    resources.getString(R.string.manual_exposure_shutter_fraction_decimal),
                    reciprocal,
                )
            }
        }

        val seconds = exposureTimeNs / NANOSECONDS_PER_SECOND.toDouble()
        val rounded = seconds.roundToLong()
        return if (abs(seconds - rounded) < 0.001) {
            resources.getString(R.string.manual_exposure_seconds, rounded)
        } else {
            String.format(
                Locale.US,
                resources.getString(R.string.manual_exposure_seconds_decimal),
                seconds,
            )
        }
    }

    private fun openSettings() {
        val intent = Intent(this, SettingsActivity::class.java)
        startActivity(intent)
    }

    private fun isSlowMotionOrdinaryLaunch(): Boolean =
        this::class == CameraActivity::class && !viewModel.inSingleCaptureMode.value

    private fun isSlowMotionLaunchAllowed(): Boolean =
        isSlowMotionOrdinaryLaunch() && !keyguardManager.isKeyguardLocked

    private fun triggerSlowMotionRecordingAction() {
        if (viewModel.cameraMode.value != CameraMode.SLOW_MOTION ||
            !viewModel.isShutterButtonEnabled.value ||
            !shutterButton.isEnabled
        ) {
            return
        }
        when (viewModel.cameraState.value) {
            CameraState.IDLE -> {
                viewModel.setSlowMotionLaunchAllowed(isSlowMotionLaunchAllowed())
                if (!isSlowMotionLaunchAllowed()) {
                    return
                }
                shutterButton.isEnabled = false
                viewModel.captureVideo()
            }

            CameraState.RECORDING_VIDEO -> {
                shutterButton.isEnabled = false
                viewModel.captureVideo()
            }

            else -> Unit
        }
    }

    private fun startTimerAndRun(runnable: () -> Unit) {
        // Allow forcing timer if requested by the assistant
        val timerModeSeconds = if (viewModel.isSlowMotionOwned) {
            0
        } else {
            assistantIntent?.timerDurationSeconds ?: viewModel.timerMode.value.seconds
        }

        if (timerModeSeconds <= 0 || !viewModel.canRestartCamera()) {
            runnable()
            return
        }

        val previousCameraState = viewModel.cameraState.value
        viewModel.cameraState.value = CameraState.COUNTDOWN

        countDownView.onPreviewAreaChanged(Rect().apply {
            viewFinder.getGlobalVisibleRect(this)
        })
        countDownView.startCountDown(timerModeSeconds) {
            viewModel.cameraState.value = previousCameraState
            runnable()
        }
    }

    /**
     * Show a toast warning the user that no camera is available and close the activity.
     */
    private fun noCamera() {
        Toast.makeText(
            this, R.string.error_no_cameras_available, Toast.LENGTH_LONG
        ).show()
        finish()
    }

    /**
     * Method called when a new media have been successfully captured and saved.
     * Keep track of media items captured while in a secure lockscreen state so that they
     * can be passed to the gallery for viewing without unlocking the device. However, if the
     * keyguard is no longer locked, clear any existing URIs, and do not add this one.
     */
    private fun onCapturedMedia(item: Uri?) {
        updateGalleryButton(item, true)

        if (!keyguardManager.isKeyguardLocked) {
            secureMediaUris.clear()
        } else {
            item?.let {
                secureMediaUris.addFirst(it)
            }
        }
    }

    /**
     * If keyguard is not locked, remove any URIs that were stored while in the secure camera state.
     * Otherwise, remove any URIs that no longer exist.
     */
    private fun updateSecureMediaUris(keyguardLocked: Boolean) {
        if (!keyguardLocked) {
            secureMediaUris.clear()
        } else {
            secureMediaUris.removeIf { !viewModel.fileExists(it) }
        }
    }

    private fun handleHardwareKeyDown(
        keyCode: Int, event: KeyEvent?
    ) = HardwareKey.match(keyCode)?.let { (hardwareKey, tempIncrease) ->
        val increase = when (viewModel.getHardwareKeyInvert(hardwareKey)) {
            true -> !tempIncrease
            false -> tempIncrease
        }

        val gestureAction = viewModel.getHardwareKeyAction(hardwareKey)

        if (viewModel.isSlowMotionOwned) {
            if (gestureAction == GestureAction.SHUTTER && event?.repeatCount == 0) {
                triggerSlowMotionRecordingAction()
            }
            return@let true
        }

        if (gestureAction.isTwoWayAction && !hardwareKey.isTwoWayKey) {
            Log.wtf(
                LOG_TAG,
                "${gestureAction.name} requires two-way key but ${hardwareKey.name} is not"
            )
            return@let true
        }

        when (gestureAction) {
            GestureAction.SHUTTER -> {
                if (viewModel.cameraMode.value == CameraMode.VIDEO
                    && viewModel.isShutterButtonEnabled.value
                    && event?.repeatCount == 0
                ) {
                    shutterButton.performClick()
                }
                true
            }

            GestureAction.FOCUS -> {
                if (event?.repeatCount == 0 &&
                    viewModel.cameraController.isTapToFocusEnabled
                ) {
                    viewFinderTouchEvent = null
                    viewFinder.performClick()
                }
                true
            }

            GestureAction.MIC_MUTE -> {
                if (viewModel.cameraMode.value == CameraMode.VIDEO && micButton.isEnabled &&
                    event?.repeatCount == 0
                ) {
                    viewModel.toggleVideoMicrophoneEnabled()
                }
                true
            }

            GestureAction.ZOOM -> {
                when (increase) {
                    true -> viewModel.zoomIn()
                    false -> viewModel.zoomOut()
                }
                true
            }

            GestureAction.DEFAULT -> {
                if (hardwareKey.supportsDefault) {
                    super.onKeyDown(keyCode, event)
                } else {
                    Log.wtf(
                        LOG_TAG,
                        "Got GestureAction.DEFAULT for ${hardwareKey.name} which doesn't support it"
                    )
                    true
                }
            }

            GestureAction.NOTHING -> {
                // Do nothing
                true
            }
        }
    }

    private fun handleHardwareKeyUp(
        keyCode: Int, event: KeyEvent?
    ) = HardwareKey.match(keyCode)?.let { (hardwareKey, _) ->
        val gestureAction = viewModel.getHardwareKeyAction(hardwareKey)

        if (viewModel.isSlowMotionOwned) {
            return@let true
        }

        if (gestureAction.isTwoWayAction && !hardwareKey.isTwoWayKey) {
            Log.wtf(
                LOG_TAG,
                "${gestureAction.name} requires two-way key but ${hardwareKey.name} is not"
            )
            return@let true
        }

        when (gestureAction) {
            GestureAction.SHUTTER -> {
                if (viewModel.cameraMode.value != CameraMode.QR
                    && viewModel.isShutterButtonEnabled.value
                ) {
                    shutterButton.performClick()
                }
                true
            }

            GestureAction.FOCUS -> {
                true
            }

            GestureAction.MIC_MUTE -> {
                true
            }

            GestureAction.ZOOM -> {
                true
            }

            GestureAction.DEFAULT -> {
                if (hardwareKey.supportsDefault) {
                    super.onKeyDown(keyCode, event)
                } else {
                    Log.wtf(
                        LOG_TAG,
                        "Got GestureAction.DEFAULT for ${hardwareKey.name} which doesn't support it"
                    )
                    true
                }
            }

            GestureAction.NOTHING -> {
                // Do nothing
                true
            }
        }
    }

    companion object {
        private val LOG_TAG = CameraActivity::class.simpleName!!

        private const val MSG_HIDE_ZOOM_SLIDER = 0
        private const val MSG_HIDE_FOCUS_RING = 1
        private const val MSG_HIDE_EXPOSURE_SLIDER = 2
        private const val MSG_ON_PINCH_TO_ZOOM = 3

        // We need to return something small enough so as not to overwhelm Binder. 1MB is the
        // per-process limit across all transactions. Camera2 sets a max pixel count of 51200.
        // We set a max side length of 256, for a max pixel count of 65536. Even at 4 bytes per
        // pixel, this is only 256K, well within the limits. (Note: It's not clear if any modern
        // app expects a photo to be returned inline, rather than providing an output URI.)
        // https://developer.android.com/guide/components/activities/parcelables-and-bundles#sdbp
        private const val SINGLE_CAPTURE_INLINE_MAX_SIDE_LEN_PIXELS = 256

        private const val NANOSECONDS_PER_SECOND = 1_000_000_000L

        private const val PREVIEW_REVEAL_DURATION_MS = 200L

        private val EXPOSURE_LEVEL_FORMATTER = DecimalFormat("+#;-#")
    }
}
