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
 */
class TopQuarterSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SwipeRefreshLayout(context, attrs) {

    private var pullAllowed = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pullAllowed = event.y <= height / 4f
                if (!pullAllowed) return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pullAllowed = false
            }
        }
        if (!pullAllowed) return false
        return super.onInterceptTouchEvent(event)
    }
}
