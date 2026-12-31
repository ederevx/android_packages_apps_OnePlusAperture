/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.ClipData
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.ColorDrawable
import android.icu.text.DecimalFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.MediaStore
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.ExperimentalZeroShutterLag
import androidx.camera.core.ImageCapture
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
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.children
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.asFlow
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import coil3.load
import coil3.request.crossfade
import coil3.request.error
import coil3.request.fallback
import coil3.size.Scale
import coil3.video.VideoFrameDecoder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.slider.Slider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import org.lineageos.aperture.ext.setVideoStabilizationMode
import org.lineageos.aperture.ext.slide
import org.lineageos.aperture.ext.slideDown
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
import org.lineageos.aperture.models.ManualControls
import org.lineageos.aperture.models.MediaType
import org.lineageos.aperture.models.Permission
import org.lineageos.aperture.models.PermissionState
import org.lineageos.aperture.models.PhotoOutputFormat
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ThermalStatus
import org.lineageos.aperture.models.TimerMode
import org.lineageos.aperture.models.VideoDynamicRange
import org.lineageos.aperture.models.VideoMirrorMode
import org.lineageos.aperture.models.VideoStabilizationMode
import org.lineageos.aperture.models.WhiteBalance
import org.lineageos.aperture.ui.dialogs.LocationPermissionsDialog
import org.lineageos.aperture.ui.dialogs.QrBottomSheetDialog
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
import org.lineageos.aperture.utils.PermissionsManager
import org.lineageos.aperture.utils.ShortcutsUtils
import org.lineageos.aperture.utils.SlowMotionSession
import org.lineageos.aperture.utils.TimeUtils
import org.lineageos.aperture.viewmodels.CameraViewModel
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale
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
    private val manualExposureButton by lazy { findViewById<Button>(R.id.manualExposureButton) }
    private val micButton by lazy { findViewById<Button>(R.id.micButton) }
    private val previewBlurView by lazy { findViewById<PreviewBlurView>(R.id.previewBlurView) }
    private val proButton by lazy { findViewById<ImageButton>(R.id.proButton) }
    private val screenFlashView by lazy { findViewById<ScreenFlashView>(R.id.screenFlashView) }
    private val secondaryBottomBarLayout by lazy { findViewById<ConstraintLayout>(R.id.secondaryBottomBarLayout) }
    private val secondaryTopBarLayout by lazy { findViewById<HorizontalScrollView>(R.id.secondaryTopBarLayout) }
    private val settingsButton by lazy { findViewById<Button>(R.id.settingsButton) }
    private val shutterButton by lazy { findViewById<ImageButton>(R.id.shutterButton) }
    private val slowMotionButton by lazy { findViewById<Button>(R.id.slowMotionButton) }
    private val slowMotionControls by lazy { findViewById<LinearLayout>(R.id.slowMotionControls) }
    private val slowMotionDurationText by lazy { findViewById<TextView>(R.id.slowMotionDurationText) }
    private val slowMotionProfileText by lazy { findViewById<TextView>(R.id.slowMotionProfileText) }
    private val slowMotionRecordButton by lazy { findViewById<Button>(R.id.slowMotionRecordButton) }
    private val slowMotionReturnButton by lazy { findViewById<Button>(R.id.slowMotionReturnButton) }
    private val timerButton by lazy { findViewById<Button>(R.id.timerButton) }
    private val videoFrameRateButton by lazy { findViewById<Button>(R.id.videoFrameRateButton) }
    private val videoQualityButton by lazy { findViewById<Button>(R.id.videoQualityButton) }
    private val videoRecordingStateButton by lazy { findViewById<ImageButton>(R.id.videoRecordingStateButton) }
    private val videoDynamicRangeButton by lazy { findViewById<Button>(R.id.videoDynamicRangeButton) }
    private val viewFinder by lazy { findViewById<PreviewView>(R.id.viewFinder) }
    private val viewFinderFocus by lazy { findViewById<ImageView>(R.id.viewFinderFocus) }
    private val zoomLevel by lazy { findViewById<HorizontalSlider>(R.id.zoomLevel) }

    // System services
    private val keyguardManager by lazy { getSystemService(KeyguardManager::class.java) }

    /**
     * The currently shown URI.
     */
    private var galleryButtonUri: Uri? = null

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
                viewFinderTouchEvent = e
                return false
            }

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
            ): Boolean {
                return e1?.let {
                    if (!handler.hasMessages(MSG_ON_PINCH_TO_ZOOM) &&
                        abs(it.x - e2.x) > 75 * resources.displayMetrics.density
                    ) {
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
            if (viewModel.slowMotionEnabled.value) {
                slowMotionRecordButton.isEnabled = false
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

        onBackPressedDispatcher.addCallback(this, slowMotionBackCallback)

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

            windowInsets
        }

        // Set secondary top bar button callbacks
        aspectRatioButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cyclePhotoAspectRatio()
        }
        videoQualityButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleVideoQuality()
        }
        videoFrameRateButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleVideoFrameRate()
        }
        slowMotionButton.setOnClickListener { requestEnterSlowMotion() }
        videoDynamicRangeButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleVideoDynamicRange()
        }
        effectButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleExtensionMode()
        }
        manualExposureButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) showManualControlsDialog()
        }
        gridButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleGridMode()
        }
        timerButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.toggleTimerMode()
        }
        micButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.toggleVideoMicrophoneEnabled()
        }
        settingsButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) openSettings()
        }

        // Set secondary bottom bar button callbacks
        proButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) secondaryTopBarLayout.slide()
        }
        googleLensButton.setOnClickListener {
            dismissKeyguardAndRun {
                GoogleLensUtils.launchGoogleLens(this)
            }
        }
        flashButton.setOnClickListener {
            if (!viewModel.isSlowMotionOwned) viewModel.cycleFlashMode(false)
        }
        flashButton.setOnLongClickListener {
            if (viewModel.isSlowMotionOwned) {
                true
            } else {
                viewModel.cycleFlashMode(true)
            }
        }

        // Observe manual focus
        viewFinder.setOnTouchListener { _, event ->
            if (viewModel.isSlowMotionOwned) {
                viewFinderTouchEvent = null
                return@setOnTouchListener true
            }
            if (zoomGestureDetector.onTouchEvent(event) && zoomGestureDetectorIsInProgress) {
                return@setOnTouchListener true
            }
            return@setOnTouchListener gestureDetector.onTouchEvent(event)
        }
        viewFinder.setOnClickListener {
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

            secondaryTopBarLayout.slideDown()
        }

        // Observe preview stream state
        viewFinder.previewStreamState.observe(this) {
            when (it) {
                PreviewView.StreamState.STREAMING -> {
                    // Show grid
                    gridView.alpha = 1f
                    gridView.previewView = viewFinder

                    // Hide preview blur
                    previewBlurView.isVisible = false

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

        slowMotionRecordButton.setOnClickListener {
            triggerSlowMotionRecordingAction()
        }
        slowMotionReturnButton.setOnClickListener {
            slowMotionRecordButton.isEnabled = false
            viewModel.requestSlowMotionExit()
        }

        shutterButton.setOnClickListener {
            if (viewModel.isSlowMotionOwned) {
                if (viewModel.slowMotionEnabled.value) {
                    triggerSlowMotionRecordingAction()
                }
                return@setOnClickListener
            }
            // Shutter animation
            when (viewModel.cameraMode.value) {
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

                else -> {}
            }

            startTimerAndRun {
                when (viewModel.cameraMode.value) {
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
        cameraModeSelectorLayout.onModeSelectedCallback = {
            if (!viewModel.isSlowMotionOwned) viewModel.setCameraMode(it)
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
        if (viewModel.isSlowMotionOwned) {
            viewModel.interruptSlowMotion()
        }
        slowMotionBackCallback.isEnabled = false
        super.onStop()
    }

    override fun onDestroy() {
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
            combine(
                viewModel.cameraConfiguration,
                viewModel.slowMotionEnabled,
            ) { configuration, slowMotionEnabled ->
                configuration to slowMotionEnabled
            }.collectLatest { (configuration, slowMotionEnabled) ->
                val bindingRevision = viewModel.beginCameraBinding(configuration)
                    ?: return@collectLatest

                try {
                    if (slowMotionEnabled) {
                        bindSlowMotionSession(configuration, bindingRevision)
                        return@collectLatest
                    }

                    viewModel.cameraState.first { it == CameraState.IDLE }
                    val binding = viewModel.runCameraBinding(bindingRevision) {
                        bindCameraUseCases(configuration)
                        viewModel.cameraController.initializationFuture.await()
                        viewModel.cameraController.camera2CameraControl
                    }

                    val control = when (binding) {
                        is CaptureRequestSession.BindingResult.Failure ->
                            return@collectLatest

                        is CaptureRequestSession.BindingResult.Success ->
                            binding.value
                    }

                    if (control == null) {
                        Log.wtf(
                            LOG_TAG,
                            "Camera2CameraControl not available even with camera ready?",
                        )
                        viewModel.onCameraBindingFailed(bindingRevision)
                        return@collectLatest
                    }

                    var wasManualFocusActive = false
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

                            val options = buildCaptureRequestOptions(
                                configuration,
                                currentState.manualControls,
                            )
                            control.setCaptureRequestOptions(options).await()

                            viewModel.onCaptureRequestApplied(currentState.revision)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            viewModel.onCaptureRequestFailed(currentState.revision)
                        }
                    }
                } finally {
                    viewModel.endCameraBinding(bindingRevision)
                }
            }
        }

        launch {
            combine(
                viewModel.cameraMode,
                viewModel.isSlowMotionActive,
            ) { cameraMode, isSlowMotionActive ->
                cameraMode to isSlowMotionActive
            }.collectLatest { (cameraMode, isSlowMotionActive) ->
                // Hide secondary top bar
                secondaryTopBarLayout.isVisible = false

                // Update secondary top bar buttons
                aspectRatioButton.isVisible = cameraMode != CameraMode.VIDEO
                val showVideoSettings = cameraMode == CameraMode.VIDEO && !isSlowMotionActive
                videoQualityButton.isVisible = showVideoSettings
                videoFrameRateButton.isVisible = showVideoSettings
                videoDynamicRangeButton.isVisible = showVideoSettings
                micButton.isVisible = showVideoSettings

                // Update secondary bottom bar buttons
                proButton.isVisible = cameraMode != CameraMode.QR && !isSlowMotionActive
                googleLensButton.isVisible = cameraMode == CameraMode.QR && isGoogleLensAvailable

                // Update primary bar buttons
                shutterButton.isInvisible = cameraMode == CameraMode.QR || isSlowMotionActive

                // Update camera mode selector
                cameraModeSelectorLayout.setCurrentCameraMode(cameraMode)
                cameraModeSelectorLayout.isVisible = !isSlowMotionActive
            }
        }

        launch {
            viewModel.cameraModeTransition.collectLatest { (oldCameraMode, newCameraMode) ->
                when (oldCameraMode) {
                    CameraMode.PHOTO -> when (newCameraMode) {
                        CameraMode.VIDEO -> startShutterAnimation(ShutterAnimation.PhotoToVideo)
                        else -> startShutterAnimation(ShutterAnimation.InitPhoto)
                    }

                    CameraMode.VIDEO -> when (newCameraMode) {
                        CameraMode.PHOTO -> startShutterAnimation(ShutterAnimation.VideoToPhoto)
                        else -> startShutterAnimation(ShutterAnimation.InitVideo)
                    }

                    CameraMode.QR, null -> when (newCameraMode) {
                        CameraMode.PHOTO -> startShutterAnimation(ShutterAnimation.InitPhoto)

                        CameraMode.VIDEO -> startShutterAnimation(ShutterAnimation.InitVideo)

                        CameraMode.QR -> {}
                    }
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
                viewModel.cameraState,
                viewModel.isSlowMotionActive,
            ) { cameraState, isSlowMotionActive ->
                cameraState to isSlowMotionActive
            }.collectLatest { (cameraState, isSlowMotionActive) ->
                // Update secondary bar buttons
                timerButton.isEnabled = !isSlowMotionActive && cameraState == CameraState.IDLE
                aspectRatioButton.isEnabled = !isSlowMotionActive && cameraState == CameraState.IDLE
                settingsButton.isEnabled = !isSlowMotionActive && cameraState == CameraState.IDLE

                lensSelectorLayout.setCameraState(cameraState)

                // Update primary bar buttons
                galleryButtonCardView.isEnabled = cameraState == CameraState.IDLE
                // Shutter button must stay enabled
                flipCameraButton.isEnabled = cameraState == CameraState.IDLE
                videoRecordingStateButton.isVisible =
                    cameraState.isRecordingVideo && !isSlowMotionActive

                // Update camera mode selector
                cameraModeSelectorLayout.setCameraState(cameraState)
            }
        }

        launch {
            combine(
                viewModel.cameraConfiguration,
                viewModel.isSlowMotionActive,
                viewModel.cameraState,
                viewModel.captureRequestReady,
            ) { configuration, isSlowMotionActive, cameraState, captureRequestReady ->
                val videoConfiguration = configuration as? CameraConfiguration.Video
                val eligible = isSlowMotionOrdinaryLaunch() &&
                        videoConfiguration?.camera?.slowMotionProfiles?.isNotEmpty() == true
                val visible = eligible && !isSlowMotionActive
                visible to (visible &&
                        cameraState == CameraState.IDLE &&
                        captureRequestReady)
            }.collectLatest { (visible, enabled) ->
                slowMotionButton.isVisible = visible
                slowMotionButton.isEnabled = enabled
            }
        }

        launch {
            combine(
                viewModel.slowMotionEnabled,
                viewModel.cameraState,
                viewModel.slowMotionProfile,
            ) { slowMotionEnabled, cameraState, slowMotionProfile ->
                Triple(slowMotionEnabled, cameraState, slowMotionProfile)
            }.collectLatest { (slowMotionEnabled, cameraState, slowMotionProfile) ->
                slowMotionControls.isVisible = slowMotionEnabled
                slowMotionBackCallback.isEnabled = slowMotionEnabled
                if (slowMotionEnabled) {
                    secondaryTopBarLayout.isVisible = false
                    handler.removeMessages(MSG_HIDE_ZOOM_SLIDER)
                    handler.removeMessages(MSG_HIDE_FOCUS_RING)
                    handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
                    zoomLevel.isVisible = false
                    viewFinderFocus.isVisible = false
                    exposureLevel.isVisible = false
                }
                slowMotionProfileText.text = slowMotionProfile?.let { profile ->
                    val qualityString = when (profile.quality) {
                        Quality.FHD -> R.string.video_quality_fhd
                        Quality.HD -> R.string.video_quality_hd
                        else -> null
                    }
                    if (qualityString == null) {
                        ""
                    } else {
                        resources.getString(
                            R.string.slow_motion_profile,
                            resources.getString(qualityString),
                            profile.frameRateRange.lower,
                        )
                    }
                } ?: ""
                slowMotionRecordButton.setText(
                    when (cameraState) {
                        CameraState.RECORDING_VIDEO,
                        CameraState.RECORDING_VIDEO_PAUSED -> R.string.slow_motion_stop
                        else -> R.string.slow_motion_record
                    }
                )
                slowMotionRecordButton.isEnabled = when (cameraState) {
                    CameraState.IDLE -> slowMotionProfile != null
                    CameraState.RECORDING_VIDEO -> true
                    else -> false
                }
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

                // Rotate secondary top bar buttons
                val secondaryTopBarLayoutChild =
                    secondaryTopBarLayout.getChildAt(0) as? ViewGroup
                secondaryTopBarLayoutChild?.children?.forEach { child ->
                    if (child is Button) {
                        child.smoothRotate(compensationValue)
                    }
                }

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
            ) { supportedFlashModes, isSlowMotionActive ->
                supportedFlashModes to isSlowMotionActive
            }.collectLatest { (supportedFlashModes, isSlowMotionActive) ->
                // Hide the button if the only available mode is off,
                // we want the user to know if any other mode is being used
                flashButton.isVisible = !isSlowMotionActive &&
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
            viewModel.timerMode.collectLatest { timerMode ->
                // Update secondary bar buttons
                timerButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (timerMode) {
                        TimerMode.OFF -> R.drawable.ic_timer_off
                        TimerMode.ON_3S -> R.drawable.ic_timer_3_alt_1
                        TimerMode.ON_10S -> R.drawable.ic_timer_10_alt_1
                    },
                    0,
                    0
                )
                timerButton.setText(
                    when (timerMode) {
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
                zoomState?.takeIf { it.minZoomRatio != it.maxZoomRatio }?.let {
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
            viewModel.photoEffect.collectLatest { photoEffect ->
                // Update secondary bar buttons
                effectButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (photoEffect) {
                        ExtensionMode.NONE -> R.drawable.ic_blur_off
                        ExtensionMode.BOKEH -> R.drawable.ic_effect_bokeh
                        ExtensionMode.HDR -> R.drawable.ic_hdr_on
                        ExtensionMode.NIGHT -> R.drawable.ic_clear_night
                        ExtensionMode.FACE_RETOUCH -> R.drawable.ic_face_retouching_natural
                        ExtensionMode.AUTO -> R.drawable.ic_hdr_auto
                        else -> R.drawable.ic_blur_off
                    },
                    0,
                    0
                )
                effectButton.setText(
                    when (photoEffect) {
                        ExtensionMode.NONE -> R.string.effect_none
                        ExtensionMode.BOKEH -> R.string.effect_bokeh
                        ExtensionMode.HDR -> R.string.effect_hdr
                        ExtensionMode.NIGHT -> R.string.effect_night
                        ExtensionMode.FACE_RETOUCH -> R.string.effect_face_retouch
                        ExtensionMode.AUTO -> R.string.effect_auto
                        else -> R.string.effect_none
                    }
                )
            }
        }

        launch {
            viewModel.isPhotoEffectButtonVisible.collectLatest { isPhotoEffectButtonVisible ->
                effectButton.isVisible = isPhotoEffectButtonVisible
            }
        }

        launch {
            viewModel.isPhotoEffectButtonEnabled.collectLatest { isPhotoEffectButtonEnabled ->
                effectButton.isEnabled = isPhotoEffectButtonEnabled
            }
        }

        launch {
            viewModel.manualControlLimits.collectLatest { manualControlLimits ->
                manualExposureButton.isVisible = manualControlLimits != null
                updateManualControlsButton()
            }
        }

        launch {
            viewModel.manualControls.collectLatest { manualControls ->
                if (manualControls?.focusDistance != null) {
                    handler.removeMessages(MSG_HIDE_FOCUS_RING)
                    viewFinderFocus.isVisible = false
                }

                if (manualControls != null) {
                    exposureLevel.isVisible = false
                    handler.removeMessages(MSG_HIDE_EXPOSURE_SLIDER)
                }

                updateManualControlsButton()
            }
        }

        launch {
            viewModel.isManualControlsButtonEnabled.collectLatest { isManualControlsButtonEnabled ->
                manualExposureButton.isEnabled = isManualControlsButtonEnabled
            }
        }

        launch {
            viewModel.videoQuality.collectLatest { videoQuality ->
                // Update secondary bar buttons
                videoQualityButton.setCompoundDrawablesWithIntrinsicBounds(
                    0,
                    when (videoQuality) {
                        Quality.SD -> R.drawable.ic_sd
                        Quality.HD -> R.drawable.ic_hd
                        Quality.FHD -> R.drawable.ic_full_hd
                        Quality.QHD -> R.drawable.ic_qhd
                        Quality.UHD -> R.drawable.ic_4k
                        else -> throw Exception("Unknown video quality $videoQuality")
                    },
                    0,
                    0
                )
                videoQualityButton.setText(
                    when (videoQuality) {
                        Quality.SD -> R.string.video_quality_sd
                        Quality.HD -> R.string.video_quality_hd
                        Quality.FHD -> R.string.video_quality_fhd
                        Quality.QHD -> R.string.video_quality_qhd
                        Quality.UHD -> R.string.video_quality_uhd
                        else -> throw Exception("Unknown video quality $videoQuality")
                    }
                )
            }
        }

        launch {
            viewModel.isVideoQualityButtonEnabled.collectLatest { isVideoQualityButtonEnabled ->
                videoQualityButton.isEnabled = isVideoQualityButtonEnabled
            }
        }

        launch {
            viewModel.videoFrameRate.collectLatest { videoFrameRate ->
                // Update secondary bar buttons
                videoFrameRateButton.text = videoFrameRate?.let {
                    resources.getString(R.string.video_framerate_value, it.value)
                } ?: resources.getString(R.string.video_framerate_auto)
            }
        }

        launch {
            viewModel.isVideoFrameRateButtonEnabled.collectLatest { isVideoFrameRateButtonEnabled ->
                videoFrameRateButton.isEnabled = isVideoFrameRateButtonEnabled
            }
        }

        launch {
            viewModel.videoDynamicRange.collectLatest { videoDynamicRange ->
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
                        VideoDynamicRange.HLG_10_BIT -> R.string.video_dynamic_range_hlg_10_bit
                        VideoDynamicRange.HDR10_10_BIT -> R.string.video_dynamic_range_hdr10_10_bit
                        VideoDynamicRange.HDR10_PLUS_10_BIT -> R.string.video_dynamic_range_hdr10_plus_10_bit
                        VideoDynamicRange.DOLBY_VISION_10_BIT -> R.string.video_dynamic_range_dolby_vision_10_bit
                        VideoDynamicRange.DOLBY_VISION_8_BIT -> R.string.video_dynamic_range_dolby_vision_8_bit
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
            viewModel.videoMicMode.collectLatest { videoMicMode ->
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
                slowMotionDurationText.text = TimeUtils.convertNanosToString(videoRecordingDuration)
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
            viewModel.canFlipCamera.collectLatest { canFlipCamera ->
                flipCameraButton.isInvisible = !canFlipCamera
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
            viewModel.onSlowMotionUnavailable()
            return
        }

        val provider = try {
            viewModel.getCameraProvider()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(LOG_TAG, "Unable to obtain camera provider for slow motion", e)
            viewModel.onSlowMotionUnavailable()
            return
        }

        val cameraInfo = try {
            provider.getCameraInfo(videoConfiguration.camera.cameraSelector)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(LOG_TAG, "Unable to resolve camera info for slow motion", e)
            viewModel.onSlowMotionUnavailable()
            return
        }

        val targetRotation = viewFinder.display?.rotation ?: Surface.ROTATION_0
        val session = try {
            withContext(Dispatchers.IO) {
                SlowMotionSession.create(
                    cameraInfo,
                    videoConfiguration.camera.slowMotionProfiles,
                    targetRotation,
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(LOG_TAG, "Unable to create slow-motion session", e)
            viewModel.onSlowMotionUnavailable()
            return
        } ?: run {
            viewModel.onSlowMotionUnavailable()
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
                viewModel.onSlowMotionUnavailable()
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
            viewModel.onSlowMotionUnavailable()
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

        var bound = false
        try {
            session.attachPreview(viewFinder.surfaceProvider)
            val camera = try {
                session.bind(provider, this, videoConfiguration.camera.cameraSelector)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(LOG_TAG, "Unable to bind slow-motion session", e)
                viewModel.onSlowMotionUnavailable()
                return
            }
            bound = true
            if (!viewModel.onSlowMotionSessionBound(session)) {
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
                            viewModel.onSlowMotionUnavailable()
                        }
                    }
                }
                awaitCancellation()
            }
        } finally {
            viewModel.endCameraBinding(bindingRevision)
            if (bound) {
                viewModel.onSlowMotionSessionReleased(session)
            }
            try {
                session.unbind(provider)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(LOG_TAG, "Unable to unbind slow-motion session", e)
            } finally {
                session.clearPreviewSurfaceProvider()
                screenFlashView.setController(viewModel.cameraController)
                screenFlashView.setScreenFlashWindow(window)
                viewFinder.controller = viewModel.cameraController
            }
        }
    }

    /**
     * Rebind cameraProvider use cases
     */
    private fun bindCameraUseCases(cameraConfiguration: CameraConfiguration) {
        require(viewModel.cameraState.value == CameraState.IDLE) {
            "Trying to rebind camera while camera is not in IDLE state"
        }

        // Show blurred preview
        previewBlurView.freeze()
        previewBlurView.isVisible = true

        // Unbind previous use cases
        viewModel.cameraController.unbind()

        // Hide grid until preview is ready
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
    ): CaptureRequestOptions {
        check(
            manualControls == null ||
                (configuration is CameraConfiguration.Photo &&
                    configuration.extensionMode == ExtensionMode.NONE)
        )

        val options = configuration.camera2Options
        val video = configuration as? CameraConfiguration.Video

        return CaptureRequestOptions.Builder()
            .setFrameRate(video?.videoFrameRate)
            .setVideoStabilizationMode(
                if (video?.enableVideoStabilization == true) {
                    VideoStabilizationMode.getMode(video.camera)
                        ?: VideoStabilizationMode.OFF
                } else {
                    VideoStabilizationMode.OFF
                }
            )
            .setEdgeMode(options.edgeMode)
            .setNoiseReductionMode(options.noiseReductionMode)
            .setShadingMode(options.shadingMode)
            .setColorCorrectionAberrationMode(options.colorCorrectionAberrationMode)
            .setDistortionCorrectionMode(options.distortionCorrectionMode)
            .setHotPixelMode(options.hotPixelMode)
            .setManualControls(manualControls)
            .build()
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

    private fun showManualControlsDialog() {
        val limits = viewModel.manualControlLimits.value ?: return
        val openingState = viewModel.captureRequestState.value ?: return
        val openingRevision = openingState.revision
        val openingConfiguration = openingState.configuration
        val current = viewModel.manualControls.value
        val hasExposure = limits.exposure != null
        val hasWhiteBalance = limits.whiteBalances.isNotEmpty()
        val hasFocus = limits.focus != null

        val content = layoutInflater.inflate(R.layout.dialog_manual_exposure, null, false)
        val manualExposureGroup =
            content.findViewById<LinearLayout>(R.id.manualExposureGroup)
        val manualExposureEnabled =
            content.findViewById<MaterialSwitch>(R.id.manualExposureEnabled)
        val manualIsoLabel = content.findViewById<TextView>(R.id.manualIsoLabel)
        val manualIso = content.findViewById<Slider>(R.id.manualIso)
        val manualShutterLabel = content.findViewById<TextView>(R.id.manualShutterLabel)
        val manualShutter = content.findViewById<Slider>(R.id.manualShutter)
        val manualWhiteBalanceGroup =
            content.findViewById<LinearLayout>(R.id.manualWhiteBalanceGroup)
        val manualWhiteBalance = content.findViewById<Spinner>(R.id.manualWhiteBalance)
        val manualFocusGroup =
            content.findViewById<LinearLayout>(R.id.manualFocusGroup)
        val manualFocusEnabled =
            content.findViewById<MaterialSwitch>(R.id.manualFocusEnabled)
        val manualFocusLabel = content.findViewById<TextView>(R.id.manualFocusLabel)
        val manualFocus = content.findViewById<Slider>(R.id.manualFocus)

        manualExposureGroup.isVisible = hasExposure
        manualWhiteBalanceGroup.isVisible = hasWhiteBalance
        manualFocusGroup.isVisible = hasFocus
        manualFocusEnabled.isChecked = current?.focusDistance != null

        val combinedCapabilities =
            hasExposure && (hasWhiteBalance || hasFocus)
        manualExposureEnabled.isVisible = combinedCapabilities
        manualExposureEnabled.isChecked = hasExposure &&
                (!combinedCapabilities || current?.exposure != null)

        var draftExposure: ManualControls.Exposure? = null
        val exposureLimits = limits.exposure
        if (exposureLimits != null) {
            val sensitivityRange = exposureLimits.sensitivity.first.toLong()..
                    exposureLimits.sensitivity.last.toLong()
            val exposureRange = exposureLimits.exposureTimeNs
            var sensitivity = current?.exposure?.sensitivity ?: ManualControls.midpointOf(
                sensitivityRange
            ).toInt().coerceIn(exposureLimits.sensitivity)
            var exposureTimeNs = current?.exposure?.exposureTimeNs ?: ManualControls.midpointOf(
                exposureRange
            )
            draftExposure = ManualControls.Exposure(sensitivity, exposureTimeNs)

            fun refreshLabels() {
                val shutterSpeed = formatShutterSpeed(exposureTimeNs)
                manualIsoLabel.text = resources.getString(
                    R.string.manual_exposure_iso,
                    sensitivity,
                )
                manualShutterLabel.text = resources.getString(
                    R.string.manual_exposure_shutter,
                    shutterSpeed,
                )
                manualIso.contentDescription = resources.getString(
                    R.string.manual_exposure_iso,
                    sensitivity,
                )
                manualShutter.contentDescription = resources.getString(
                    R.string.manual_exposure_shutter,
                    shutterSpeed,
                )
            }

            fun refreshExposureEnabled() {
                val enabled = manualExposureEnabled.isChecked
                manualIso.isEnabled = enabled
                manualShutter.isEnabled = enabled
                manualIsoLabel.isEnabled = enabled
                manualShutterLabel.isEnabled = enabled
            }

            manualIso.value = ManualControls.positionOf(
                sensitivity.toLong(),
                sensitivityRange,
            )
            manualShutter.value = ManualControls.positionOf(
                exposureTimeNs,
                exposureRange,
            )

            manualIso.addOnChangeListener { _, value, _ ->
                sensitivity = ManualControls.valueAt(
                    value,
                    sensitivityRange,
                ).toInt().coerceIn(exposureLimits.sensitivity)
                draftExposure = ManualControls.Exposure(sensitivity, exposureTimeNs)
                refreshLabels()
            }
            manualShutter.addOnChangeListener { _, value, _ ->
                exposureTimeNs = ManualControls.valueAt(value, exposureRange)
                draftExposure = ManualControls.Exposure(sensitivity, exposureTimeNs)
                refreshLabels()
            }
            manualExposureEnabled.setOnCheckedChangeListener { _, _ ->
                refreshExposureEnabled()
            }

            refreshLabels()
            refreshExposureEnabled()
        }

        var draftFocusDistance: Float? = null

        limits.focus?.let { focusLimits ->
            var distance = current?.focusDistance ?: 0f
            draftFocusDistance = distance

            fun updateFocusLabel() {
                val label = focusDistanceLabel(distance)
                manualFocusLabel.text = label
                manualFocus.contentDescription = label
            }

            fun updateFocusEnabled() {
                val enabled = manualFocusEnabled.isChecked
                manualFocus.isEnabled = enabled
                manualFocusLabel.isEnabled = enabled
            }

            manualFocus.value = focusLimits.positionOf(distance)

            manualFocus.addOnChangeListener { _, value, _ ->
                distance = focusLimits.valueAt(value)
                draftFocusDistance = distance
                updateFocusLabel()
            }

            manualFocusEnabled.setOnCheckedChangeListener { _, _ ->
                updateFocusEnabled()
            }

            updateFocusLabel()
            updateFocusEnabled()
        }

        val choices = listOf<WhiteBalance?>(null) + limits.whiteBalances
        if (hasWhiteBalance) {
            val adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_item,
                choices.map(::whiteBalanceLabel),
            ).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            manualWhiteBalance.adapter = adapter
            manualWhiteBalance.setSelection(
                choices.indexOf(current?.whiteBalance).coerceAtLeast(0)
            )
        }

        fun isStillCurrent(): Boolean {
            val liveState = viewModel.captureRequestState.value ?: return false
            return viewModel.cameraState.value == CameraState.IDLE &&
                    viewModel.captureRequestReady.value &&
                    liveState.revision == openingRevision &&
                    liveState.configuration === openingConfiguration &&
                    viewModel.manualControlLimits.value == limits &&
                    viewModel.manualControls.value == current
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.manual_controls_title)
            .setView(content)
            .setNeutralButton(R.string.manual_exposure_auto) { _, _ ->
                if (isStillCurrent()) {
                    viewModel.setManualControls(null)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.manual_exposure_apply) { _, _ ->
                if (isStillCurrent()) {
                    val exposure = if (hasExposure &&
                        (!combinedCapabilities || manualExposureEnabled.isChecked)
                    ) {
                        draftExposure
                    } else {
                        null
                    }

                    val whiteBalance = if (limits.whiteBalances.isEmpty()) {
                        null
                    } else {
                        choices[manualWhiteBalance.selectedItemPosition]
                    }

                    val focusDistance = draftFocusDistance?.takeIf {
                        manualFocusEnabled.isChecked
                    }

                    viewModel.setManualControls(
                        ManualControls.create(
                            exposure = exposure,
                            whiteBalance = whiteBalance,
                            focusDistance = focusDistance,
                        )
                    )
                }
            }
            .show()
    }

    private fun updateManualControlsButton() {
        val limits = viewModel.manualControlLimits.value
        val manualControls = viewModel.manualControls.value
        val exposure = manualControls?.exposure
        val whiteBalance = manualControls?.whiteBalance
        val focusDistance = manualControls?.focusDistance

        var text: String
        var contentDescription: String
        when {
            exposure != null && whiteBalance != null -> {
                val shutterSpeed = formatShutterSpeed(exposure.exposureTimeNs)
                text = resources.getString(
                    R.string.manual_combined_summary,
                    exposure.sensitivity,
                )
                contentDescription = resources.getString(
                    R.string.manual_combined_content_description,
                    exposure.sensitivity,
                    shutterSpeed,
                    whiteBalanceLabel(whiteBalance),
                )
            }

            exposure != null -> {
                val shutterSpeed = formatShutterSpeed(exposure.exposureTimeNs)
                text = resources.getString(
                    R.string.manual_exposure_summary,
                    exposure.sensitivity,
                    shutterSpeed,
                )
                contentDescription = resources.getString(
                    R.string.manual_exposure_content_description,
                    exposure.sensitivity,
                    shutterSpeed,
                )
            }

            whiteBalance != null -> {
                text = resources.getString(R.string.manual_white_balance_summary)
                contentDescription = resources.getString(
                    R.string.manual_white_balance_content_description,
                    whiteBalanceLabel(whiteBalance),
                )
            }

            else -> {
                text = resources.getString(R.string.manual_exposure)
                val base = when {
                    limits?.exposure != null && limits.whiteBalances.isNotEmpty() ->
                        R.string.manual_controls_combined_content_description

                    limits?.whiteBalances?.isNotEmpty() == true ->
                        R.string.manual_controls_white_balance_content_description

                    limits?.exposure != null ->
                        R.string.manual_controls_exposure_content_description

                    else -> null
                }

                contentDescription = when {
                    base == null && limits?.focus != null ->
                        resources.getString(
                            R.string.manual_controls_focus_content_description
                        )

                    base != null && limits?.focus != null ->
                        resources.getString(
                            R.string.manual_controls_with_focus_content_description,
                            resources.getString(base),
                            resources.getString(R.string.manual_focus_title),
                        )

                    else -> resources.getString(
                        base ?: R.string.manual_controls_exposure_content_description
                    )
                }
            }
        }

        if (focusDistance != null) {
            val focusDescription = resources.getString(
                R.string.manual_focus_content_description,
                focusDistanceLabel(focusDistance),
            )
            if (exposure != null || whiteBalance != null) {
                text = resources.getString(R.string.manual_focus_combined_summary)
                contentDescription = resources.getString(
                    R.string.manual_controls_with_focus_content_description,
                    contentDescription,
                    focusDescription,
                )
            } else {
                text = resources.getString(R.string.manual_focus_summary)
                contentDescription = focusDescription
            }
        }

        manualExposureButton.text = text
        manualExposureButton.contentDescription = contentDescription
    }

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

    private fun requestEnterSlowMotion() {
        if (!viewModel.enterSlowMotion(isSlowMotionLaunchAllowed())) {
            Toast.makeText(this, R.string.slow_motion_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun triggerSlowMotionRecordingAction() {
        if (!viewModel.slowMotionEnabled.value) {
            return
        }
        when (viewModel.cameraState.value) {
            CameraState.IDLE,
            CameraState.RECORDING_VIDEO -> {
                if (!slowMotionRecordButton.isEnabled) {
                    return
                }
                slowMotionRecordButton.isEnabled = false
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

        private val EXPOSURE_LEVEL_FORMATTER = DecimalFormat("+#;-#")
    }
}
