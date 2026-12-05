/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * The live LibWeb screen (stage 2, milestone 2a): a full-screen view of
 * a page rendered by the real Ladybird engine, driven through
 * [LibWebHost]. Deliberately minimal — a small bar with back, forward,
 * reload and the page title above the page itself. There is no address
 * bar yet; the page shown is the one the user opened from the main
 * screen, and links and taps work inside it.
 *
 * Input follows the stage-2 design: taps become touch events, drags
 * become wheel scrolls, two-finger pinches become pinch events.
 */
class LibWebViewActivity : AppCompatActivity(), LibWebHost.Listener {

    companion object {
        const val EXTRA_URL = "org.ladybird.android.extra.URL"

        fun intent(context: android.content.Context, url: String): Intent =
            Intent(context, LibWebViewActivity::class.java).putExtra(EXTRA_URL, url)
    }

    private lateinit var host: LibWebHost
    private lateinit var imageView: ImageView
    private lateinit var titleView: TextView
    private lateinit var backButton: Button
    private lateinit var forwardButton: Button

    private var canGoBack = false
    private var shownBitmap: Bitmap? = null
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        backButton = Button(this).apply {
            text = getString(R.string.libweb_back)
            setOnClickListener { host.goBack() }
        }
        forwardButton = Button(this).apply {
            text = getString(R.string.libweb_forward)
            setOnClickListener { host.goForward() }
        }
        val reloadButton = Button(this).apply {
            text = getString(R.string.libweb_reload)
            setOnClickListener { host.reload() }
        }
        val logButton = Button(this).apply {
            text = getString(R.string.libweb_share_log)
            setOnClickListener { shareLog() }
        }
        titleView = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            text = getString(R.string.libweb_connecting)
        }
        // The buttons ride in their own row, inside a horizontal
        // scroller, so they can never crowd the title off the screen
        // the way four buttons plus a long title did.
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(backButton)
            addView(forwardButton)
            addView(reloadButton)
            addView(logButton)
        }
        val barScroll = android.widget.HorizontalScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(bar)
        }

        imageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            scaleType = ImageView.ScaleType.FIT_XY
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(barScroll)
            addView(titleView)
            addView(imageView)
        }
        setContentView(root)
        // Keep the bar clear of the status bar. Without insets the
        // buttons draw underneath it, where the system eats the
        // touches — the Share log button looked present but was dead.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        installGestures()

        host = LibWebHost(this, this)
        val url = intent.getStringExtra(EXTRA_URL) ?: "https://duckduckgo.com/"
        val metrics = resources.displayMetrics
        host.start(url, metrics.widthPixels, metrics.heightPixels, metrics.density)
        started = true

        imageView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (imageView.width > 0 && imageView.height > 0) {
                host.resize(imageView.width, imageView.height, resources.displayMetrics.density)
            }
        }
    }

    private fun installGestures() {
        val scaleDetector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    host.pinch(
                        detector.focusX.toInt(), detector.focusY.toInt(),
                        detector.scaleFactor.toDouble(), continues = true
                    )
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    host.pinch(
                        detector.focusX.toInt(), detector.focusY.toInt(),
                        1.0, continues = false
                    )
                }
            }
        )
        val gestureDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    host.touch("down", e.x.toInt(), e.y.toInt())
                    host.touch("up", e.x.toInt(), e.y.toInt())
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    host.touch("down", e.x.toInt(), e.y.toInt())
                    host.touch("up", e.x.toInt(), e.y.toInt())
                }

                override fun onScroll(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    distanceX: Float,
                    distanceY: Float
                ): Boolean {
                    // GestureDetector's distances follow the finger; as
                    // wheel deltas they scroll the page the same way.
                    host.scroll(
                        e2.x.toInt(), e2.y.toInt(),
                        distanceX.toDouble(), distanceY.toDouble()
                    )
                    return true
                }
            }
        )
        imageView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    override fun onResume() {
        super.onResume()
        if (started) host.setVisible(true)
    }

    override fun onPause() {
        if (started) host.setVisible(false)
        super.onPause()
    }

    override fun onDestroy() {
        if (started) host.close()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (canGoBack) {
            host.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // --- LibWebHost.Listener (main thread) ------------------------------

    override fun onFrame(slot: Int) {
        val bitmap = host.readFrameBitmap(slot) ?: return
        if (bitmap !== shownBitmap) {
            shownBitmap = bitmap
            imageView.setImageBitmap(bitmap)
        } else {
            imageView.invalidate()
        }
    }

    override fun onState(
        url: String,
        title: String,
        loading: Boolean,
        canGoBack: Boolean,
        canGoForward: Boolean
    ) {
        this.canGoBack = canGoBack
        backButton.isEnabled = canGoBack
        forwardButton.isEnabled = canGoForward
        titleView.text = title.ifEmpty { url }
    }

    override fun onNewView(viewId: Long) {
        // The host made the new view the active one; its state and frames
        // follow on the same channel, so there is nothing to switch here.
    }

    override fun onOpenNewTab(url: String) {
        // This screen has one view; a page that asks for a new tab gets
        // the closest thing: the URL opens here.
        if (url.isNotEmpty()) host.load(url)
    }

    override fun onPageCrashed() {
        Toast.makeText(this, getString(R.string.libweb_page_crashed), Toast.LENGTH_LONG).show()
        // The engine's own words about the crash are in the host log;
        // offer them to the user right away so the failure can be sent
        // on without a debugger connection.
        shareLog()
    }

    override fun onViewClosed(viewId: Long) {
        finish()
    }

    override fun onHubDied() {
        Toast.makeText(this, getString(R.string.libweb_hub_died), Toast.LENGTH_LONG).show()
        shareLog()
    }

    /**
     * Hands the tail of the LibWeb host log to the system share sheet.
     * The log is the only place the engine explains itself on a phone,
     * and there is no debugger attached out in the world, so the test
     * builds carry this escape hatch.
     */
    private fun shareLog() {
        val text = try {
            val file = host.hostLogFile()
            val full = if (file.isFile) file.readText() else ""
            // Head and tail both matter: the head carries startup
            // (font setup, host launch), the tail the latest session.
            if (full.length > 32_000) {
                full.take(6_000) + "\n…[snip]…\n" + full.takeLast(25_000)
            } else {
                full
            }
        } catch (e: Exception) {
            ""
        }
        if (text.isBlank()) {
            Toast.makeText(this, getString(R.string.libweb_log_empty), Toast.LENGTH_SHORT).show()
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "LadyBird-KAI LibWeb log")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, getString(R.string.libweb_share_log)))
    }
}
