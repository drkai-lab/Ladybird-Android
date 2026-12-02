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
 * Two gesture shapes must never be stolen, because on a tall
 * phone the YouTube seek bar sits right around the quarter line:
 *
 * - A gesture that moves horizontally first (seek scrubbing,
 *   carousels, edge swipes): hands off for the whole gesture.
 * - A tap, even one with a few dp of downward finger drift.
 *   SwipeRefreshLayout's own touch slop is small enough that a
 *   slightly drifting tap on the seek bar got intercepted
 *   mid-gesture — the page saw the press (the bar lit up) but the
 *   release was cancelled, so the seek never happened. Events are
 *   therefore only handed to SwipeRefreshLayout once the gesture
 *   is unmistakably a downward pull: more than 24dp down and
 *   clearly vertical-dominant. Its DOWN bookkeeping still runs
 *   from the real start of the gesture, so when a genuine pull
 *   does engage, the spinner geometry is unchanged.
 */
class TopQuarterSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SwipeRefreshLayout(context, attrs) {

    private var pullAllowed = false
    private var pullEngaged = false
    private var downX = 0f
    private var downY = 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        val density = resources.displayMetrics.density
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pullAllowed = event.y <= height / 4f
                pullEngaged = false
                // Always let SwipeRefreshLayout record the gesture
                // start; it never intercepts on DOWN itself.
                super.onInterceptTouchEvent(event)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pullAllowed) return false
                if (pullEngaged) return super.onInterceptTouchEvent(event)
                val dx = kotlin.math.abs(event.x - downX)
                val dy = event.y - downY
                if (dx > kotlin.math.abs(dy) && dx > 8 * density) {
                    // Horizontal-first gesture: hands off entirely.
                    pullAllowed = false
                    return false
                }
                if (dy > 24 * density && dy > 1.5f * dx) {
                    // Unmistakably a downward pull: hand the gesture
                    // over to SwipeRefreshLayout from here on.
                    pullEngaged = true
                    return super.onInterceptTouchEvent(event)
                }
                // Still ambiguous (tap, small scroll, drift): the
                // page keeps the gesture for now.
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pullAllowed = false
                pullEngaged = false
            }
        }
        if (!pullAllowed) return false
        return super.onInterceptTouchEvent(event)
    }
}
