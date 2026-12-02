/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/**
 * Pull-to-refresh that only arms when the pull starts within the
 * top quarter of the view. A pull beginning lower on the screen is
 * an ordinary scroll and must never refresh the page.
 *
 * A gesture that moves horizontally first is never intercepted:
 * on a tall phone the YouTube seek bar sits right around the
 * quarter line, and stealing a horizontal drag there made the
 * bar impossible to scrub.
 */
class TopQuarterSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SwipeRefreshLayout(context, attrs) {

    private var pullAllowed = false
    private var downX = 0f
    private var downY = 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pullAllowed = event.y <= height / 4f
                if (!pullAllowed) return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (pullAllowed) {
                    val dx = kotlin.math.abs(event.x - downX)
                    val dy = kotlin.math.abs(event.y - downY)
                    if (dx > dy && dx > 8 * resources.displayMetrics.density) {
                        // Horizontal-first gesture (seek bar, carousel,
                        // edge swipe): hands off for the whole gesture.
                        pullAllowed = false
                        return false
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pullAllowed = false
            }
        }
        if (!pullAllowed) return false
        return super.onInterceptTouchEvent(event)
    }
}
