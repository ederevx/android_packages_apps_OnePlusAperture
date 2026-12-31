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
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.LinearLayout
import org.lineageos.aperture.R
import org.lineageos.aperture.ext.smoothRotate
import org.lineageos.aperture.models.Rotation
import org.lineageos.aperture.models.ToolbarGeometry
import kotlin.math.ceil

class AdaptiveToolbarRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {
    private val baselineWidths = mutableMapOf<Int, Int>()
    private val baselineMargins = mutableMapOf<Int, Pair<Int, Int>>()
    private var currentRotation = 0f
    private var targetRotation = 0f
    private var rotationAnimator: ValueAnimator? = null
    private var rotationGeneration = 0

    fun setCompensationRotation(rotation: Float) {
        if (rotation == targetRotation) {
            return
        }
        targetRotation = rotation
        rotationAnimator?.cancel()
        rotationAnimator = null
        val generation = ++rotationGeneration

        var animated = false
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child is Button && child.visibility == View.VISIBLE) {
                child.smoothRotate(rotation)
                animated = true
            }
        }
        if (!animated) {
            currentRotation = targetRotation
            requestLayout()
            return
        }

        val delta = Rotation.getDifference(currentRotation, targetRotation)
        rotationAnimator = ValueAnimator.ofFloat(
            currentRotation,
            currentRotation + delta,
        ).apply {
            duration = ROTATION_DURATION_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                if (generation == rotationGeneration) {
                    currentRotation = animator.animatedValue as Float
                    requestLayout()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (generation == rotationGeneration) {
                        currentRotation = targetRotation
                        rotationAnimator = null
                        requestLayout()
                    }
                }
            })
        }
        rotationAnimator?.start()
        requestLayout()
    }

    override fun onDetachedFromWindow() {
        rotationGeneration++
        rotationAnimator?.cancel()
        rotationAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultWidth = resources.getDimensionPixelSize(
            R.dimen.secondary_toolbar_button_width
        )
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child is Button) {
                val params = child.layoutParams as? MarginLayoutParams ?: continue
                val baselineWidth = baselineWidths.getOrPut(child.id) {
                    if (params.width > 0) params.width else defaultWidth
                }
                val margins = baselineMargins.getOrPut(child.id) {
                    params.leftMargin to params.rightMargin
                }
                if (params.width != baselineWidth) {
                    params.width = baselineWidth
                }
                if (params.leftMargin != margins.first ||
                    params.rightMargin != margins.second
                ) {
                    params.leftMargin = margins.first
                    params.rightMargin = margins.second
                }
            }
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec)

        var expanded = false
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !is Button || child.visibility != View.VISIBLE) {
                continue
            }
            if (!hasClippedText(child)) {
                continue
            }
            val desired = maxOf(
                baselineWidths[child.id] ?: defaultWidth,
                desiredWidth(child),
            )
            val params = child.layoutParams as? MarginLayoutParams ?: continue
            if (desired > child.measuredWidth && params.width != desired) {
                params.width = desired
                expanded = true
            }
        }
        if (expanded) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        var marginsChanged = false
        var contentHeight = 0
        val settledRotation = ((currentRotation % 360f) + 360f) % 360f
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !is Button || child.visibility != View.VISIBLE) {
                continue
            }
            // Buttons that become visible after a rotation still need its orientation.
            if (rotationAnimator == null && child.rotation != settledRotation) {
                child.rotation = settledRotation
            }
            val width = child.measuredWidth
            val height = child.measuredHeight
            val extent = ToolbarGeometry.rotatedExtentAt(
                width,
                height,
                currentRotation,
            )
            val occupiedWidth = maxOf(width, extent.width)
            val occupiedHeight = maxOf(height, extent.height)
            val extraWidth = (occupiedWidth - width).coerceAtLeast(0)
            val leftExtra = extraWidth / 2
            val rightExtra = extraWidth - leftExtra
            val params = child.layoutParams as? MarginLayoutParams ?: continue
            val baseline = baselineMargins[child.id] ?: (0 to 0)
            val targetLeft = baseline.first + leftExtra
            val targetRight = baseline.second + rightExtra
            if (params.leftMargin != targetLeft || params.rightMargin != targetRight) {
                params.leftMargin = targetLeft
                params.rightMargin = targetRight
                marginsChanged = true
            }
            contentHeight = maxOf(contentHeight, occupiedHeight)
        }

        val desiredMinHeight = contentHeight + paddingTop + paddingBottom
        val heightChanged = minimumHeight != desiredMinHeight
        if (heightChanged) {
            minimumHeight = desiredMinHeight
        }
        if (marginsChanged || heightChanged || expanded) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun hasClippedText(button: Button): Boolean {
        val layout = button.layout ?: return false
        val text = layout.text
        if (text.isEmpty()) {
            return false
        }
        val availableWidth = button.measuredWidth -
            button.compoundPaddingLeft -
            button.compoundPaddingRight
        val availableHeight = button.measuredHeight -
            button.compoundPaddingTop -
            button.compoundPaddingBottom
        if (layout.lineCount == 0) {
            return false
        }
        if (layout.height > availableHeight) {
            return true
        }
        val lastLine = layout.lineCount - 1
        if (layout.getLineEnd(lastLine) < text.length) {
            return true
        }
        return (0..lastLine).any { line ->
            layout.getEllipsisCount(line) > 0 ||
                layout.getLineWidth(line) > availableWidth + 0.5f
        }
    }

    private fun desiredWidth(button: Button): Int {
        val text = button.text?.toString().orEmpty()
        if (text.isEmpty()) {
            return 0
        }
        val transformed = button.transformationMethod
            ?.getTransformation(text, button)
            ?.toString()
            ?: text
        var maxLineWidth = 0f
        for (line in transformed.split('\n')) {
            maxLineWidth = maxOf(maxLineWidth, button.paint.measureText(line))
        }
        val topDrawableWidth = button.compoundDrawables
            .getOrNull(1)
            ?.intrinsicWidth
            ?: 0
        val horizontalPadding = button.compoundPaddingLeft + button.compoundPaddingRight
        val contentWidth = maxOf(maxLineWidth, topDrawableWidth.toFloat())
        return ceil(contentWidth + horizontalPadding).toInt() + 2
    }

    private companion object {
        // Matches the default duration of the ViewPropertyAnimator used by smoothRotate.
        const val ROTATION_DURATION_MS = 300L
    }
}
