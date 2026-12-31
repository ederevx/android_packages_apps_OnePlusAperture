/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.google.android.material.button.MaterialButton
import org.lineageos.aperture.R
import org.lineageos.aperture.models.CameraMode
import org.lineageos.aperture.models.CameraState
import org.lineageos.aperture.utils.TimeUtils
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.reflect.cast

class CameraModeSelectorLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    // Views
    private val cameraModeScrollView by lazy {
        findViewById<CameraModeScrollView>(R.id.cameraModeScrollView)
    }
    private val cameraModeStrip by lazy { findViewById<FrameLayout>(R.id.cameraModeStrip) }
    private val cameraModeButtonsLinearLayout by lazy { findViewById<LinearLayout>(R.id.cameraModeButtonsLinearLayout) }
    private val cameraModeHighlightButton by lazy { findViewById<MaterialButton>(R.id.cameraModeHighlightButton) }
    private val videoDurationButton by lazy { findViewById<MaterialButton>(R.id.videoDurationButton) }

    // System services
    private val layoutInflater by lazy { context.getSystemService(LayoutInflater::class.java) }

    private val cameraToButton = mutableMapOf<CameraMode, MaterialButton>()

    private val modeTextColors by lazy {
        requireNotNull(
            AppCompatResources.getColorStateList(
                context,
                R.color.camera_mode_selector_text,
            )
        )
    }
    private val inactiveTextColor by lazy { modeTextColors.defaultColor }
    private val centeredTextColor by lazy {
        modeTextColors.getColorForState(
            intArrayOf(android.R.attr.state_selected),
            inactiveTextColor,
        )
    }

    private data class ModeGeometry(
        val mode: CameraMode,
        val button: MaterialButton,
        val centerX: Float,
    )

    private var availableModes: Set<CameraMode> = emptySet()
    private var currentCameraMode: CameraMode? = null
    private var requestedCameraMode: CameraMode? = null
    private var userScrolling = false
    private var inSingleCaptureMode = false
    private var cameraState = CameraState.IDLE
    private var lastCenteredMode: CameraMode? = null
    private var selectionGeneration = -1L
    private var modeAnimator: ValueAnimator? = null
    private var animatedTargetScroll: Int? = null
    private var geometryUpdateRunnable: Runnable? = null

    var onModeSelectedCallback: (cameraMode: CameraMode) -> Unit = {}

    init {
        inflate(context, R.layout.camera_mode_selector_layout, this)

        cameraModeScrollView.onPointerDown = {
            modeAnimator?.cancel()
            cancelGeometryUpdate()
        }
        cameraModeScrollView.onAccessibilityStep = { forward ->
            stepAccessibilityMode(forward)
        }
        cameraModeScrollView.onUserScrollStarted = {
            userScrolling = true
            lastCenteredMode = null
            modeAnimator?.cancel()
            cancelGeometryUpdate()
            selectNearestMode()
        }
        cameraModeScrollView.onUserScrollFinished = {
            finishUserScroll()
        }
        cameraModeScrollView.onUserScrollCancelled = {
            finishUserScroll(cancelled = true)
        }
        cameraModeScrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            updateModeTextColors()

            if (userScrolling) {
                selectNearestMode()
            }
        }

        for (cameraMode in CameraMode.entries) {
            cameraToButton[cameraMode] = MaterialButton::class.cast(
                layoutInflater.inflate(
                    R.layout.camera_mode_button, cameraModeButtonsLinearLayout, false
                )
            ).apply {
                setText(
                    when (cameraMode) {
                        CameraMode.PRO -> R.string.camera_mode_pro
                        CameraMode.PHOTO -> R.string.camera_mode_photo
                        CameraMode.VIDEO -> R.string.camera_mode_video
                        CameraMode.SLOW_MOTION -> R.string.camera_mode_slow_motion
                        CameraMode.QR -> R.string.camera_mode_qr
                    }
                )
                setTextColor(inactiveTextColor)
                setOnClickListener {
                    if (canSelectMode() && cameraMode in availableModes) {
                        if (cameraMode == (requestedCameraMode ?: currentCameraMode)) {
                            scheduleGeometryUpdate(true)
                        } else {
                            requestMode(cameraMode)
                        }
                    }
                }
            }.also {
                cameraModeButtonsLinearLayout.addView(it)
            }
        }

        updateButtonVisibility()

        cameraModeScrollView.addOnLayoutChangeListener {
                _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                scheduleGeometryUpdate(false)
            }
        }
        cameraModeButtonsLinearLayout.addOnLayoutChangeListener {
                _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                scheduleGeometryUpdate(false)
            }
        }

        cameraModeScrollView.doOnLayout {
            positionCurrentMode(false)
        }
    }

    override fun onDetachedFromWindow() {
        modeAnimator?.cancel()
        animatedTargetScroll = null
        cancelGeometryUpdate()
        if (userScrolling) {
            userScrolling = false
            cameraModeScrollView.cancelUserScroll()
        }
        super.onDetachedFromWindow()
    }

    fun setCurrentCameraMode(cameraMode: CameraMode) {
        currentCameraMode = cameraMode
        updateButtonSelection()

        if (requestedCameraMode == null) {
            scheduleGeometryUpdate(true)
        } else if (!userScrolling) {
            positionCurrentMode(false, centerViewport = false)
        }
    }

    fun applyModeSelection(
        generation: Long,
        requested: CameraMode?,
    ) {
        if (generation < selectionGeneration) {
            return
        }

        val previousRequested = requestedCameraMode
        selectionGeneration = generation
        requestedCameraMode = requested

        val changed = previousRequested != requested
        updateButtonSelection()

        if (!changed) {
            return
        }

        if (userScrolling) {
            positionCurrentMode(false, centerViewport = false)
        } else {
            scheduleGeometryUpdate(true)
        }
    }

    fun setAvailableCameraModes(modes: List<CameraMode>) {
        val newModes = modes.toSet()
        if (newModes == availableModes) {
            return
        }
        if (newModes != availableModes) {
            if (requestedCameraMode != null && requestedCameraMode !in newModes) {
                requestedCameraMode = null
            }
            if (userScrolling) {
                userScrolling = false
                cameraModeScrollView.cancelUserScroll()
                cancelGeometryUpdate()
            }
        }
        availableModes = newModes
        updateButtonVisibility()
        updateButtonSelection()
        scheduleGeometryUpdate(false)
    }

    fun setInSingleCaptureMode(inSingleCaptureMode: Boolean) {
        if (this.inSingleCaptureMode == inSingleCaptureMode) {
            return
        }
        this.inSingleCaptureMode = inSingleCaptureMode
        if (inSingleCaptureMode) {
            cancelUserInteraction()
        }
        updateButtons()
    }

    fun setCameraState(cameraState: CameraState) {
        if (this.cameraState == cameraState) {
            return
        }
        this.cameraState = cameraState
        if (cameraState != CameraState.IDLE) {
            cancelUserInteraction()
        }
        updateButtons()
    }

    fun setVideoRecordingDuration(duration: Long) {
        videoDurationButton.text = TimeUtils.convertNanosToString(duration)
    }

    private fun cancelUserInteraction() {
        if (userScrolling) {
            userScrolling = false
            cameraModeScrollView.cancelUserScroll()
        }
        requestedCameraMode = null
        lastCenteredMode = null
        modeAnimator?.cancel()
        animatedTargetScroll = null
        cancelGeometryUpdate()
    }

    private fun updateButtonVisibility() {
        cameraToButton.forEach { (mode, button) ->
            button.visibility = if (mode in availableModes) View.VISIBLE else View.GONE
        }
    }

    private fun updateButtons() {
        val hideModes = cameraState.isRecordingVideo || inSingleCaptureMode

        cameraModeScrollView.isInvisible = hideModes
        cameraModeHighlightButton.isInvisible = hideModes
        cameraToButton.forEach { (mode, button) ->
            if (mode in availableModes) {
                button.isInvisible = hideModes
            } else {
                button.visibility = View.GONE
            }
        }
        videoDurationButton.isVisible = cameraState.isRecordingVideo
        updateButtonSelection()

        if (!hideModes) {
            scheduleGeometryUpdate(false)
        }
    }

    private fun updateButtonSelection() {
        val selected = requestedCameraMode ?: currentCameraMode
        cameraToButton.forEach { (mode, button) ->
            button.isSelected = mode == selected
            button.isEnabled = canSelectMode()
        }
    }

    private fun canSelectMode(): Boolean =
        !inSingleCaptureMode &&
            cameraState == CameraState.IDLE &&
            cameraModeScrollView.isVisible

    private fun updateModeTextColors() {
        val scrollView = cameraModeScrollView
        val row = cameraModeButtonsLinearLayout

        if (scrollView.width <= 0 || !scrollView.isVisible) {
            return
        }

        val geometries = cameraToButton.entries
            .filter { (mode, button) ->
                mode in availableModes &&
                    button.visibility == View.VISIBLE &&
                    button.width > 0
            }
            .map { (mode, button) ->
                ModeGeometry(
                    mode = mode,
                    button = button,
                    centerX = row.left + button.left + button.width / 2f,
                )
            }
            .sortedBy { it.centerX }

        if (geometries.isEmpty()) {
            return
        }

        val center = scrollView.scrollX + scrollView.width / 2f

        geometries.forEachIndexed { index, geometry ->
            val distance = abs(geometry.centerX - center)
            val neighbor = if (geometry.centerX < center) {
                geometries.getOrNull(index + 1)
            } else {
                geometries.getOrNull(index - 1)
            }
            val radius = neighbor?.let {
                abs(it.centerX - geometry.centerX)
            }?.coerceAtLeast(1f) ?: geometry.button.width.toFloat().coerceAtLeast(1f)
            val proximity = (1f - distance / radius).coerceIn(0f, 1f)
            val weight = if (abs(geometry.centerX - center) <= 0.5f) {
                1f
            } else {
                proximity * proximity * (3f - 2f * proximity)
            }
            val color = ColorUtils.blendARGB(
                inactiveTextColor,
                centeredTextColor,
                weight,
            )
            if (geometry.button.currentTextColor != color) {
                geometry.button.setTextColor(color)
            }
        }
    }

    private fun updateHighlightSize(
        visibleButtons: List<MaterialButton>,
        viewport: Int,
    ) {
        val targetWidth = visibleButtons
            .maxOfOrNull { it.width }
            ?.coerceAtMost(viewport)
            ?: return

        if (targetWidth <= 0) {
            return
        }

        if (cameraModeHighlightButton.layoutParams.width != targetWidth) {
            cameraModeHighlightButton.updateLayoutParams<ViewGroup.LayoutParams> {
                width = targetWidth
            }
        }
    }

    private fun nearestVisibleMode(): CameraMode? {
        val scrollView = cameraModeScrollView
        val row = cameraModeButtonsLinearLayout

        if (scrollView.width <= 0 || row.isLayoutRequested) {
            return null
        }

        val center = scrollView.scrollX + scrollView.width / 2f
        val previous = requestedCameraMode ?: currentCameraMode

        return cameraToButton.entries
            .filter { (mode, button) ->
                mode in availableModes &&
                    button.visibility == View.VISIBLE &&
                    button.width > 0
            }
            .minWithOrNull(
                compareBy<Map.Entry<CameraMode, MaterialButton>> {
                    val button = it.value
                    abs(row.left + button.left + button.width / 2f - center)
                }.thenBy {
                    if (it.key == previous) 0 else 1
                }
            )?.key
    }

    private fun selectNearestMode() {
        if (!userScrolling || !canSelectMode()) {
            return
        }
        val mode = nearestVisibleMode() ?: return
        if (mode == lastCenteredMode) {
            return
        }
        lastCenteredMode = mode

        val selected = requestedCameraMode ?: currentCameraMode
        if (mode == selected) {
            return
        }

        requestMode(mode)
    }

    private fun stepAccessibilityMode(forward: Boolean): Boolean {
        if (!canSelectMode()) {
            return false
        }

        val modes = CameraMode.entries.filter { it in availableModes }
        if (modes.isEmpty()) {
            return false
        }

        val selected = requestedCameraMode ?: currentCameraMode ?: return false
        val index = modes.indexOf(selected)
        if (index < 0) {
            return false
        }

        val rtl = cameraModeScrollView.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val nextIndex = index + if (forward != rtl) 1 else -1
        val target = modes.getOrNull(nextIndex) ?: return false

        requestMode(target)
        return true
    }

    private fun requestMode(mode: CameraMode) {
        if (!canSelectMode() || mode !in availableModes) {
            return
        }
        val selected = requestedCameraMode ?: currentCameraMode
        if (mode == selected) {
            return
        }

        requestedCameraMode = mode
        updateButtonSelection()

        if (userScrolling) {
            positionCurrentMode(false, centerViewport = false)
        } else {
            scheduleGeometryUpdate(true)
        }

        onModeSelectedCallback(mode)
    }

    private fun finishUserScroll(cancelled: Boolean = false) {
        if (!userScrolling) {
            return
        }

        if (!cancelled) {
            selectNearestMode()
        }
        userScrolling = false
        lastCenteredMode = null

        if (cancelled && requestedCameraMode != null &&
            requestedCameraMode != currentCameraMode &&
            requestedCameraMode !in availableModes
        ) {
            requestedCameraMode = null
        }

        scheduleGeometryUpdate(true)
    }

    private fun cancelGeometryUpdate() {
        geometryUpdateRunnable?.let { removeCallbacks(it) }
        geometryUpdateRunnable = null
    }

    private fun scheduleGeometryUpdate(animate: Boolean) {
        if (!animate && modeAnimator?.isRunning == true) {
            return
        }
        cancelGeometryUpdate()
        val runnable = Runnable {
            geometryUpdateRunnable = null
            if (canPositionNow() && !userScrolling) {
                positionCurrentMode(animate)
            }
        }
        geometryUpdateRunnable = runnable
        post(runnable)
    }

    private fun canPositionNow(): Boolean =
        isAttachedToWindow &&
            !inSingleCaptureMode &&
            !cameraState.isRecordingVideo

    private fun animateScrollTo(targetScroll: Int) {
        val scrollView = cameraModeScrollView

        if (modeAnimator?.isRunning == true &&
            animatedTargetScroll == targetScroll
        ) {
            return
        }

        modeAnimator?.cancel()
        animatedTargetScroll = targetScroll

        val startScroll = scrollView.scrollX
        if (startScroll == targetScroll) {
            animatedTargetScroll = null
            updateModeTextColors()
            return
        }

        val animator = ValueAnimator.ofInt(startScroll, targetScroll).apply {
            duration = resources.getInteger(
                android.R.integer.config_mediumAnimTime
            ).toLong()
            interpolator = AccelerateDecelerateInterpolator()

            addUpdateListener { valueAnimator ->
                if (!canPositionNow() || userScrolling) {
                    valueAnimator.cancel()
                    return@addUpdateListener
                }

                scrollView.scrollTo(valueAnimator.animatedValue as Int, 0)
                updateModeTextColors()
            }

            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (modeAnimator === animation) {
                        modeAnimator = null
                        animatedTargetScroll = null
                        updateModeTextColors()
                    }
                }
            })
        }

        modeAnimator = animator
        animator.start()
    }

    private fun positionCurrentMode(
        animate: Boolean,
        centerViewport: Boolean = !userScrolling,
    ) {
        val cameraMode = requestedCameraMode ?: currentCameraMode ?: return
        val currentCameraModeButton = cameraToButton[cameraMode] ?: return
        if (currentCameraModeButton.visibility != View.VISIBLE) {
            return
        }

        val viewport = cameraModeScrollView.width
        if (viewport <= 0) {
            return
        }

        val visibleButtons = cameraToButton.values.filter {
            it.visibility == View.VISIBLE
        }
        if (visibleButtons.isEmpty()) {
            return
        }
        updateHighlightSize(visibleButtons, viewport)

        val firstButton = visibleButtons.minByOrNull { it.left } ?: return
        val lastButton = visibleButtons.maxByOrNull { it.right } ?: return

        val leftPadding = ((viewport - firstButton.width) / 2).coerceAtLeast(0)
        val rightPadding = ((viewport - lastButton.width) / 2).coerceAtLeast(0)
        val row = cameraModeButtonsLinearLayout
        if (row.paddingLeft != leftPadding || row.paddingRight != rightPadding) {
            row.setPadding(
                leftPadding,
                row.paddingTop,
                rightPadding,
                row.paddingBottom,
            )
            row.doOnNextLayout {
                scheduleGeometryUpdate(false)
            }
            return
        }

        val targetLeft = row.left + currentCameraModeButton.left
        val targetWidth = currentCameraModeButton.width
        val maxScroll = (cameraModeStrip.width - viewport).coerceAtLeast(0)
        val targetScroll = (
            targetLeft + targetWidth / 2 - viewport / 2
        ).coerceIn(0, maxScroll)

        if (!centerViewport) {
            updateModeTextColors()
            return
        }

        if (!animate) {
            modeAnimator?.cancel()
            animatedTargetScroll = null
            cameraModeScrollView.scrollTo(targetScroll, 0)
            updateModeTextColors()
            return
        }

        animateScrollTo(targetScroll)
    }
}
