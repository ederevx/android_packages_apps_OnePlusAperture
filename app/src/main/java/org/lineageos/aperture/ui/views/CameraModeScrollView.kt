/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.aperture.ui.views

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.HorizontalScrollView
import android.widget.OverScroller
import kotlin.math.abs

class CameraModeScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : HorizontalScrollView(context, attrs) {
    var onUserScrollStarted: () -> Unit = {}
    var onUserScrollFinished: () -> Unit = {}
    var onUserScrollCancelled: () -> Unit = {}
    var onPointerDown: () -> Unit = {}
    var onAccessibilityStep: (forward: Boolean) -> Boolean = { false }

    private val flingScroller = OverScroller(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var dragging = false
    private var flinging = false
    private var flingStartedThisGesture = false
    private var interruptedFling = false
    private var downX = 0f
    private var downY = 0f

    fun cancelUserScroll() {
        flingScroller.forceFinished(true)
        dragging = false
        flinging = false
        flingStartedThisGesture = false
        interruptedFling = false
    }

    override fun performAccessibilityAction(
        action: Int,
        arguments: Bundle?,
    ): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ->
            onAccessibilityStep(true)

        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD ->
            onAccessibilityStep(false)

        else -> super.performAccessibilityAction(action, arguments)
    }

    private fun beginUserScroll() {
        if (dragging) {
            return
        }
        dragging = true
        onUserScrollStarted()
    }

    override fun fling(velocityX: Int) {
        val child = getChildAt(0) ?: return
        val viewport = width - paddingLeft - paddingRight
        val maxScroll = (child.width - viewport).coerceAtLeast(0)

        flinging = true
        flingStartedThisGesture = true
        flingScroller.fling(
            scrollX, 0,
            velocityX, 0,
            0, maxScroll,
            0, 0,
        )
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (!flinging) {
            super.computeScroll()
            return
        }

        if (flingScroller.computeScrollOffset()) {
            scrollTo(flingScroller.currX, 0)
            postInvalidateOnAnimation()
        }

        if (flingScroller.isFinished) {
            flinging = false
            flingStartedThisGesture = false
            dragging = false
            onUserScrollFinished()
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.x
            downY = ev.y
        } else if (ev.actionMasked == MotionEvent.ACTION_MOVE &&
            !dragging && !flinging
        ) {
            val dx = abs(ev.x - downX)
            val dy = abs(ev.y - downY)
            if (dx > touchSlop && dx > dy) {
                beginUserScroll()
            }
        }

        val intercepted = super.onInterceptTouchEvent(ev)
        if (intercepted && !dragging) {
            beginUserScroll()
        }
        return intercepted
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (flinging) {
                    flingScroller.forceFinished(true)
                    flinging = false
                    interruptedFling = true
                }
                flingStartedThisGesture = false
                onPointerDown()
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging && !flinging) {
                    val dx = abs(ev.x - downX)
                    val dy = abs(ev.y - downY)
                    if (dx > touchSlop && dx > dy) {
                        beginUserScroll()
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                val handled = super.dispatchTouchEvent(ev)
                if (dragging && !flingStartedThisGesture) {
                    dragging = false
                    onUserScrollFinished()
                } else if (!flingStartedThisGesture) {
                    dragging = false
                    if (interruptedFling) {
                        interruptedFling = false
                        onUserScrollFinished()
                    }
                }
                return handled
            }

            MotionEvent.ACTION_CANCEL -> {
                val handled = super.dispatchTouchEvent(ev)
                if (dragging || flinging) {
                    cancelUserScroll()
                    onUserScrollCancelled()
                }
                return handled
            }
        }

        return super.dispatchTouchEvent(ev)
    }
}
