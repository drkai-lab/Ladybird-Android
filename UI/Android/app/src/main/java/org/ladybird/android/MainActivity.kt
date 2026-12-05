/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.ladybird.android.databinding.ActivityMainBinding
import org.ladybird.android.databinding.QueueCellBinding
import org.ladybird.android.databinding.TabCellBinding
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Ladybird for Android — browser UI.
 *
 * Interim engine: GeckoView (Mozilla Gecko), a real embeddable browser
 * engine, until Ladybird's own LibWeb can be cross-compiled for Android
 * (see Documentation/AndroidPort.md). The system WebView is deliberately
 * not used. Antike (YouTube ad fast-forward) and uBlock Origin (ad and
 * tracker blocking; its regional lists auto-select, which covers the
 * Japanese lists on a ja locale) ship as built-in WebExtensions under
 * assets/extensions/ and are installed into the runtime at startup.
 * Saved logins use GeckoView's Autocomplete API with app-side storage
 * encrypted by the Android Keystore (see LoginStore). Background media
 * playback (e.g. YouTube audio with the app backgrounded) uses
 * GeckoView's MediaSession API plus a mediaPlayback foreground service
 * (see MediaPlaybackService).
 *
 * Chrome layout: no top buttons. The URL bar sits in a bottom bar next
 * to a Brave-style tab button (shows the tab count, opens a tab grid)
 * and a menu button. Back is a swipe from the left screen edge, forward
 * a swipe from the right edge. The bottom bar rides the IME insets, so
 * it stays visible above the keyboard.
 *
 * Test hook: launch with an extra named "url" (or an ACTION_VIEW intent)
 * to open that page instead of the start page, e.g.
 *   adb shell am start -n org.ladybird.android/.MainActivity --es url https://example.org
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var mediaPlaying = false

    /** True while a YouTube video is presented in app fullscreen. */
    private var inFullscreen = false

    /** One browser tab: a GeckoSession plus the chrome state we show. */
    class Tab(val session: GeckoSession) {
        var url: String = ""
        var title: String = ""
        var canGoBack: Boolean = false

        /** Last captured page preview, shown in the tab switcher. */
        var thumbnail: Bitmap? = null

        // Session history as reported by HistoryDelegate, plus the
        // back-trap guard state (see goBackWithGuard).
        var historyUrls: List<String> = emptyList()
        var historyIndex: Int = -1
        var guardTargetUrl: String? = null
        var guardUntilMs: Long = 0
        var guardRetries: Int = 0

        // Login autofill: the page URL and origin whose login
        // prompt was already settled (filled, or declined in the
        // picker) on this tab. Until the page changes, later
        // prompts for the same form are dismissed silently, so
        // clearing the filled fields — or declining the picker —
        // is respected instead of being undone by a refill.
        var loginSettledUrl: String = ""
        var loginSettledOrigin: String = ""
    }

    /** One entry of the video play queue. */
    data class QueueItem(val url: String, val title: String)

    companion object {
        private const val TAG = "LadybirdAndroid"
        private const val START_URL = "https://duckduckgo.com/"

        // Shown at the homepage's top-left corner: the Google News
        // "For you" feed — the web counterpart of the Discover feed
        // on a Pixel's leftmost home screen. It goes through
        // Google's account chooser, so it can be opened with a
        // different Google account than the one signed in here.
        private const val NEWS_FEED_URL =
            "https://accounts.google.com/AccountChooser?continue=" +
                "https%3A%2F%2Fnews.google.com%2Fforyou"
        private var runtime: GeckoRuntime? = null
        private var extensionsInstallStarted = false
        private var loginStore: LoginStore? = null

        val tabs = mutableListOf<Tab>()
        var activeTabIndex: Int = -1
        var ui: MainActivity? = null

        /** Video play queue, shared across tabs. Guarded by itself. */
        val playQueue = mutableListOf<QueueItem>()
        const val QUEUE_SCHEME = "ladybird-queue://"

        const val MENU_NEW_TAB = 2
        const val MENU_QUEUE_FRONT = 3
        const val MENU_QUEUE_END = 4
        const val MENU_QUEUE_OPEN = 5
        const val MENU_SAVE_MUSIC = 6
        const val MENU_PLAYLISTS = 7
        const val MENU_YTDLP_UPDATE = 8
        const val MENU_DOWNLOADS = 9
        const val MENU_CHECK_UPDATE = 10
        const val MENU_SHARE_MARK = 11
        const val MENU_LIBWEB = 12
        const val MENU_LIBWEB_LOG = 13

        // --- Extension ports (bookmark/timestamp sharing) ---

        /** Native ports from the Play Queue extension, one per session. */
        val extensionPorts = mutableMapOf<GeckoSession, WebExtension.Port>()

        /** One-shot callbacks waiting for a playback-position reply. */
        val pendingTimestamp =
            mutableMapOf<GeckoSession, (Double, String, String) -> Unit>()

        val mainHandler = Handler(Looper.getMainLooper())

        val shareMessageDelegate = object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                val session = port.sender.session ?: return
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {
                        val json = message as? JSONObject ?: return
                        if (json.optString("type") != "timestamp") return
                        val callback = synchronized(pendingTimestamp) {
                            pendingTimestamp.remove(session)
                        } ?: return
                        callback(
                            json.optDouble("seconds", -1.0),
                            json.optString("videoId"),
                            json.optString("title")
                        )
                    }

                    override fun onDisconnect(port: WebExtension.Port) {
                        synchronized(extensionPorts) { extensionPorts.remove(session) }
                        synchronized(pendingTimestamp) { pendingTimestamp.remove(session) }
                    }
                })
                synchronized(extensionPorts) { extensionPorts[session] = port }
            }
        }
        const val GUARD_WINDOW_MS = 3000L

        val activeTab: Tab?
            get() = tabs.getOrNull(activeTabIndex)

        @Synchronized
        fun runtimeFor(activity: MainActivity): GeckoRuntime {
            val existing = runtime
            if (existing != null) return existing
            // Ad blocking layer 1 (engine level): GeckoView's own content
            // blocking at its strictest, on top of uBlock Origin. The
            // STRICT anti-tracking set includes the AD category from
            // Mozilla's blocklists, in normal as well as private browsing;
            // ETP strict adds tracker cookie protections. Cookie behavior
            // itself stays at the default so saved logins keep working.
            val contentBlocking = ContentBlocking.Settings.Builder()
                .antiTracking(ContentBlocking.AntiTracking.STRICT)
                .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
                .strictSocialTrackingProtection(true)
                .cookieBannerHandlingMode(ContentBlocking.CookieBannerMode.COOKIE_BANNER_MODE_REJECT)
                .cookieBannerHandlingModePrivateBrowsing(ContentBlocking.CookieBannerMode.COOKIE_BANNER_MODE_REJECT)
                .queryParameterStrippingEnabled(true)
                .queryParameterStrippingPrivateBrowsingEnabled(true)
                .build()
            val runtimeSettings = GeckoRuntimeSettings.Builder()
                .contentBlocking(contentBlocking)
                .globalPrivacyControlEnabled(true)
                .extensionsProcessEnabled(true)
                .build()
            val created = GeckoRuntime.create(activity.applicationContext, runtimeSettings)
            runtime = created

            val store = LoginStore(activity.applicationContext)
            loginStore = store
            created.autocompleteStorageDelegate = object : Autocomplete.StorageDelegate {
                override fun onLoginFetch(domain: String): GeckoResult<Array<Autocomplete.LoginEntry>> =
                    GeckoResult.fromValue(store.fetch(domain))

                override fun onLoginFetch(): GeckoResult<Array<Autocomplete.LoginEntry>> =
                    GeckoResult.fromValue(store.fetchAll())

                override fun onLoginSave(entry: Autocomplete.LoginEntry) {
                    store.save(entry)
                    Log.i(TAG, "Saved login for ${entry.origin} (${entry.username})")
                }
            }


            if (!extensionsInstallStarted) {
                extensionsInstallStarted = true
                created.webExtensionController.enableExtensionProcessSpawning()
                for ((name, path) in listOf(
                    "Antike" to "resource://android/assets/extensions/antike/",
                    // Ship uBO as its original signed .xpi, not an extracted
                    // folder: APK asset packaging silently drops directories
                    // whose name starts with an underscore, which removed
                    // _locales/ and made every install fail (the manifest
                    // declares a default_locale). Verified on the emulator:
                    // the folder form never installed at all.
                    "uBlock Origin" to "resource://android/assets/extensions/ublock-origin.xpi",
                    "Play Queue" to "resource://android/assets/extensions/playqueue/",
                    "Ad Closer" to "resource://android/assets/extensions/adcloser/",
                    "Force Mute" to "resource://android/assets/extensions/forcemute/",
                    "No Fullscreen" to "resource://android/assets/extensions/nofullscreen/",
                    "Cookie Hider" to "resource://android/assets/extensions/cookiehide/"
                )) {
                    created.webExtensionController
                        .installBuiltIn(path)
                        .accept(
                            { ext ->
                                Log.i(TAG, "$name extension installed: ${ext?.id}")
                                if (ext != null) {
                                    // Do not rely on the install default:
                                    // enable every built-in explicitly, so
                                    // uBlock Origin is guaranteed active.
                                    created.webExtensionController
                                        .enable(ext, WebExtensionController.EnableSource.APP)
                                }
                                if (name == "Play Queue" && ext != null) {
                                    // The queue extension's content
                                    // scripts connect a native port per
                                    // session; that port is how the app
                                    // asks a YouTube page for its
                                    // playback position (bookmark share).
                                    ext.setMessageDelegate(shareMessageDelegate, "browser")
                                }
                            },
                            { err -> Log.e(TAG, "$name extension install failed", err) }
                        )
                }
            }
            return created
        }
    }

    // --- Tab / session management ---

    private fun createTab(runtime: GeckoRuntime): Tab {
        val session = GeckoSession()
        val tab = Tab(session)

        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
                    (request.uri.startsWith("http://") || request.uri.startsWith("https://"))
                ) {
                    // Google News exception (the user's choice): links
                    // out of the News feed — the articles themselves —
                    // stay in the current tab instead of spawning one.
                    // tab.url still holds the opener page here, because
                    // this branch returns before it is updated.
                    if (android.net.Uri.parse(tab.url).host == "news.google.com") {
                        session.loadUri(request.uri)
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    // window.open / target=_blank: GeckoView leaves new
                    // windows to the app. Open a tab for it — this is
                    // also what popup-style sign-in flows (e.g. Google
                    // sign-in) need in order to work at all.
                    openNewTab(request.uri)
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                if (request.uri.startsWith(QUEUE_SCHEME)) {
                    // The play-queue extension reports end-of-playback
                    // with this navigation: pop the queue head and play
                    // it here instead.
                    val next = synchronized(playQueue) {
                        if (playQueue.isEmpty()) null else playQueue.removeAt(0)
                    }
                    if (next != null) tab.session.loadUri(next.url)
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                // Back-trap guard: shortly after a Back traversal, a
                // site may try to fling the user to a different page
                // (popstate redirect). Deny script-initiated top-level
                // navigations to anywhere but the intended target.
                val guardTarget = tab.guardTargetUrl
                if (guardTarget != null &&
                    request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT
                ) {
                    if (System.currentTimeMillis() > tab.guardUntilMs) {
                        tab.guardTargetUrl = null
                    } else if (request.hasUserGesture) {
                        tab.guardTargetUrl = null // the user took over
                    } else if (request.uri == guardTarget) {
                        tab.guardTargetUrl = null // landed as intended
                    } else if (request.isRedirect &&
                        android.net.Uri.parse(request.uri).host ==
                        android.net.Uri.parse(guardTarget).host
                    ) {
                        tab.guardTargetUrl = request.uri // the target's own redirect chain
                    } else if (!request.isRedirect) {
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                }
                tab.url = request.uri
                if (tab === activeTab) refreshUrlBar()
                return null
            }

            override fun onCanGoBack(session: GeckoSession, value: Boolean) {
                tab.canGoBack = value
            }

            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                tab.url = url ?: ""
                if (tab === activeTab) refreshUrlBar()
            }
        }
        session.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onHistoryStateChange(
                session: GeckoSession,
                history: GeckoSession.HistoryDelegate.HistoryList
            ) {
                tab.historyUrls = history.map { it.uri }
                tab.historyIndex = history.currentIndex
                // Back-trap guard, same-document case: if a site pushed
                // a fresh entry instead of letting us land on the back
                // target (popstate trap), step back again — bounded.
                val target = tab.guardTargetUrl ?: return
                if (System.currentTimeMillis() > tab.guardUntilMs) {
                    tab.guardTargetUrl = null
                    return
                }
                val currentUrl = tab.historyUrls.getOrNull(tab.historyIndex)
                if (currentUrl == target) {
                    tab.guardTargetUrl = null
                } else if (tab.guardRetries < 2) {
                    tab.guardRetries++
                    session.goBack()
                }
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.url = url
                // A fresh page load re-arms login autofill for the
                // forms on it (see Tab.loginSettledUrl).
                tab.loginSettledUrl = ""
                tab.loginSettledOrigin = ""
                if (tab === activeTab) {
                    binding.progressBar.visibility = View.VISIBLE
                    binding.progressBar.progress = 0
                    refreshUrlBar()
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (tab === activeTab) binding.progressBar.progress = progress
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (tab === activeTab) {
                    binding.progressBar.visibility = View.GONE
                    binding.swipeRefresh.isRefreshing = false
                    if (success) captureThumbnail(tab)
                }
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title ?: ""
            }

            override fun onExternalResponse(
                session: GeckoSession,
                response: org.mozilla.geckoview.WebResponse
            ) {
                // A response the engine cannot display (a file
                // download): save it via the platform download
                // plumbing (see FileDownloader).
                FileDownloader.download(this@MainActivity, response)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                // Fullscreen is honored on YouTube only (the user's
                // choice): the player's fullscreen button is a
                // deliberate tap, so the video gets a true fullscreen
                // presentation — portrait, following the sensor even
                // upside down, with the app chrome and the system
                // bars hidden — and the player's exit button (or
                // Back) restores everything. On every other site the
                // old rule stands: no page may take over the screen,
                // so the request is refused here as well as on the
                // page side (the No Fullscreen extension).
                if (fullScreen) {
                    if (isYouTubeUrl(tab.url)) {
                        setFullscreenUi(true)
                    } else {
                        session.exitFullScreen()
                    }
                } else {
                    setFullscreenUi(false)
                }
            }
        }
        // Background playback: GeckoView's MediaSession events drive the
        // foreground MediaPlaybackService, which keeps the process (and
        // therefore the audio) alive while the app is in the background
        // and mirrors play/pause/stop into a media notification.
        session.mediaSessionDelegate = object : MediaSession.Delegate {
            override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
                // Deliberately no muting here. An earlier version
                // muted every media session on activation, which
                // silenced YouTube videos at the engine level even
                // after the Force Mute extension learned to exempt
                // YouTube — the page has no way to undo a session
                // mute. Element-level muting is the Force Mute
                // extension's job, and Antike mutes YouTube's ads.
            }

            override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
                MediaPlaybackService.currentGeckoSession = mediaSession
                updateMediaService(playing = true, metadata = null)
            }

            override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
                MediaPlaybackService.currentGeckoSession = mediaSession
                updateMediaService(playing = false, metadata = null)
            }

            override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
                stopMediaService()
            }

            override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
                stopMediaService()
            }

            override fun onMetadata(
                session: GeckoSession,
                mediaSession: MediaSession,
                metadata: MediaSession.Metadata
            ) {
                MediaPlaybackService.currentGeckoSession = mediaSession
                updateMediaService(playing = null, metadata = metadata)
            }
        }
        session.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onLoginSave(
                session: GeckoSession,
                request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSaveOption>
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val option = request.options.firstOrNull()
                val activity = ui
                if (option == null || activity == null) {
                    result.complete(request.dismiss())
                    return result
                }
                val entry = option.value
                AlertDialog.Builder(activity)
                    .setTitle(activity.getString(R.string.login_save_title))
                    .setMessage(activity.getString(R.string.login_save_message, entry.origin, entry.username))
                    .setPositiveButton(activity.getString(R.string.save)) { _, _ -> result.complete(request.confirm(option)) }
                    .setNegativeButton(activity.getString(R.string.cancel)) { _, _ -> result.complete(request.dismiss()) }
                    .setOnCancelListener { result.complete(request.dismiss()) }
                    .show()
                return result
            }

            override fun onLoginSelect(
                session: GeckoSession,
                request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val options = request.options
                val origin = options.firstOrNull()?.value?.origin ?: ""
                // Respect what the user just did: once this form's
                // prompt was settled — filled, or declined in the
                // picker — do not fill or ask again until the page
                // changes. Without this, clearing the filled ID and
                // password was undone by an immediate refill, and
                // declining the picker (which also costs the user
                // their keyboard, see restorePageKeyboard) kept
                // re-asking on every tap.
                if (origin.isNotEmpty() && tab.loginSettledOrigin == origin &&
                    tab.loginSettledUrl == tab.url
                ) {
                    return GeckoResult.fromValue(request.dismiss())
                }
                if (options.size == 1) {
                    // A single saved login for this origin: fill it in directly.
                    tab.loginSettledOrigin = origin
                    tab.loginSettledUrl = tab.url
                    return GeckoResult.fromValue(request.confirm(options[0]))
                }
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val activity = ui
                if (options.isEmpty() || activity == null) {
                    result.complete(request.dismiss())
                    return result
                }
                val labels = options.map { it.value.username }.toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle(activity.getString(R.string.login_saved_title))
                    .setItems(labels) { _, which ->
                        tab.loginSettledOrigin = origin
                        tab.loginSettledUrl = tab.url
                        result.complete(request.confirm(options[which]))
                    }
                    .setNegativeButton(activity.getString(R.string.cancel)) { _, _ ->
                        tab.loginSettledOrigin = origin
                        tab.loginSettledUrl = tab.url
                        result.complete(request.dismiss())
                        restorePageKeyboard()
                    }
                    .setOnCancelListener {
                        tab.loginSettledOrigin = origin
                        tab.loginSettledUrl = tab.url
                        result.complete(request.dismiss())
                        restorePageKeyboard()
                    }
                    .show()
                return result
            }
        }

        session.open(runtime)
        return tab
    }

    /**
     * Give the page its keyboard back after a dialog closes. The
     * login picker dialog takes the window focus, and the soft
     * keyboard goes away with it; a user who declined the saved
     * login wants to type by hand, so refocus the GeckoView and
     * ask the IME to return for the field still focused in the
     * page.
     */
    private fun restorePageKeyboard() {
        if (!::binding.isInitialized) return
        binding.geckoView.postDelayed({
            binding.geckoView.requestFocus()
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(binding.geckoView, InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    /**
     * Back, with protection against history traps: sites that stuff
     * the history with duplicate entries for the current URL
     * (pushState spam) or redirect elsewhere on popstate.
     *
     * We compute the nearest previous entry with a different URL from
     * the HistoryDelegate's list, traverse straight to it (skipping
     * the duplicates), and arm a short guard window during which
     * script-initiated navigations to anywhere else are denied (see
     * onLoadRequest) and fresh history pushes are stepped over (see
     * onHistoryStateChange).
     */
    private fun goBackWithGuard(tab: Tab) {
        val index = tab.historyIndex
        val urls = tab.historyUrls
        var steps = 1
        var target: String? = null
        if (index > 0 && urls.isNotEmpty()) {
            val currentUrl = urls.getOrNull(index) ?: tab.url
            var j = index - 1
            while (j >= 0 && urls[j] == currentUrl) j--
            if (j >= 0) {
                steps = index - j
                target = urls[j]
            }
        }
        if (target != null) {
            tab.guardTargetUrl = target
            tab.guardUntilMs = System.currentTimeMillis() + GUARD_WINDOW_MS
            tab.guardRetries = 0
        } else {
            tab.guardTargetUrl = null
        }
        repeat(steps.coerceIn(1, 10)) { tab.session.goBack() }
    }

    private fun openNewTab(url: String) {
        val tab = createTab(runtimeFor(this))
        tabs.add(tab)
        activeTabIndex = tabs.lastIndex
        attachActiveTab()
        tab.session.loadUri(url)
    }

    private fun attachActiveTab() {
        val tab = activeTab ?: return
        binding.geckoView.setSession(tab.session)
        refreshChrome()
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        if (index != activeTabIndex) activeTab?.let { captureThumbnail(it) }
        activeTabIndex = index
        attachActiveTab()
    }

    /**
     * Snapshot the tab's page for the tab switcher. Only the tab on
     * screen can be captured (GeckoSession.display is package-private
     * in GeckoView 138, so this goes through PixelCopy on the
     * GeckoView's SurfaceView instead). Called when a page finishes
     * loading, when the user switches away from a tab, and when the
     * switcher opens.
     */
    private fun captureThumbnail(tab: Tab, onDone: (() -> Unit)? = null) {
        if (tab !== activeTab) {
            onDone?.invoke()
            return
        }
        val surface = findSurfaceView(binding.geckoView)
        if (surface == null || surface.width <= 0 || surface.height <= 0) {
            onDone?.invoke()
            return
        }
        val targetWidth = 360
        val scale = targetWidth.toFloat() / surface.width
        val bitmap = Bitmap.createBitmap(
            targetWidth,
            (surface.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        try {
            PixelCopy.request(
                surface, null, bitmap,
                { result ->
                    if (result == PixelCopy.SUCCESS) tab.thumbnail = bitmap
                    onDone?.invoke()
                },
                Handler(Looper.getMainLooper())
            )
        } catch (e: Exception) {
            onDone?.invoke()
        }
    }

    private fun findSurfaceView(view: View): SurfaceView? {
        if (view is SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findSurfaceView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val wasActive = index == activeTabIndex
        tabs[index].session.close()
        tabs.removeAt(index)
        if (tabs.isEmpty()) {
            activeTabIndex = -1
            openNewTab(START_URL)
            return
        }
        if (activeTabIndex > index) activeTabIndex--
        if (wasActive) {
            activeTabIndex = activeTabIndex.coerceIn(0, tabs.lastIndex)
            attachActiveTab()
        } else {
            refreshChrome()
        }
    }

    private fun refreshChrome() {
        refreshUrlBar()
        binding.tabsButton.text = tabs.size.toString()
    }

    private fun refreshUrlBar() {
        if (!binding.urlBar.hasFocus()) {
            binding.urlBar.setText(activeTab?.url ?: "")
        }
        updateNewsFeedButton()
    }

    /** The homepage is the DuckDuckGo start page (not a results page). */
    private fun isHomePage(url: String): Boolean =
        url.startsWith("https://duckduckgo.com") &&
            !url.contains("?q=") && !url.contains("&q=")

    /** The news-feed link only lives on the homepage, top-left. */
    private fun updateNewsFeedButton() {
        val tab = activeTab
        binding.newsFeedButton.visibility =
            if (tab != null && isHomePage(tab.url)) View.VISIBLE else View.GONE
    }

    // --- Tab switcher (Brave-style grid) ---

    private fun showTabSwitcher() {
        val grid = GridView(this).apply {
            numColumns = 2
            setPadding(16, 16, 16, 16)
            horizontalSpacing = 12
            verticalSpacing = 12
        }
        lateinit var dialog: AlertDialog
        val adapter = object : BaseAdapter() {
            override fun getCount() = tabs.size
            override fun getItem(position: Int) = tabs[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val cellBinding = if (convertView == null) {
                    TabCellBinding.inflate(layoutInflater, parent, false)
                } else {
                    TabCellBinding.bind(convertView)
                }
                val tab = tabs[position]
                cellBinding.tabTitle.text =
                    tab.title.ifEmpty { tab.url.ifEmpty { getString(R.string.menu_new_tab) } }
                cellBinding.root.setBackgroundResource(
                    if (position == activeTabIndex) {
                        R.drawable.tab_card_bg_active
                    } else {
                        R.drawable.tab_card_bg
                    }
                )
                val thumb = tab.thumbnail
                if (thumb != null) {
                    cellBinding.tabPreview.setImageBitmap(thumb)
                    cellBinding.tabPreview.visibility = View.VISIBLE
                    cellBinding.tabPlaceholder.visibility = View.GONE
                } else {
                    cellBinding.tabPreview.setImageBitmap(null)
                    cellBinding.tabPreview.visibility = View.GONE
                    cellBinding.tabPlaceholder.visibility = View.VISIBLE
                    cellBinding.tabPlaceholder.text =
                        (tab.title.ifEmpty { tab.url })
                            .trimStart().firstOrNull()?.uppercase() ?: "?"
                }
                cellBinding.tabClose.setOnClickListener {
                    closeTab(position)
                    notifyDataSetChanged()
                }
                // Switch on a tap anywhere in the cell, handled here
                // rather than only through the GridView's item click:
                // the close Button is a focusable child, and taps on
                // the title text were not reaching the item click.
                cellBinding.root.setOnClickListener {
                    switchToTab(position)
                    dialog.dismiss()
                }
                return cellBinding.root
            }
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ ->
            switchToTab(position)
            dialog.dismiss()
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.tabs_title, tabs.size))
            .setView(grid)
            .setPositiveButton(getString(R.string.tabs_new)) { _, _ -> openNewTab(START_URL) }
            .setNegativeButton(getString(R.string.close), null)
            .create()
        dialog.show()
        // Refresh the current tab's preview now that it is on screen.
        activeTab?.let { captureThumbnail(it) { adapter.notifyDataSetChanged() } }
    }

    // --- Activity ---

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The media-playback foreground service needs its notification
        // visible; on API 33+ that is a runtime permission.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ui = this

        // Warm up yt-dlp in the background (first init extracts its
        // bundled Python/yt-dlp; downloads would block on it otherwise).
        MusicDownloader.initAsync(applicationContext)

        // Once a day, check GitHub for a newer release of this app;
        // if one exists, a notification offers the release page.
        UpdateChecker.check(this)

        // targetSdk 35 enforces edge-to-edge: keep content clear of the
        // status and navigation bars. The bottom padding also follows
        // the IME, so the bottom URL bar stays visible above the
        // keyboard while typing.
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(
                bars.left, bars.top, bars.right,
                maxOf(bars.bottom, ime.bottom)
            )
            insets
        }

        val runtime = runtimeFor(this)
        // The app itself keeps its hot-updatable components current:
        // re-apply any cached hot update over the built-ins, then
        // check the components manifest (throttled to once a day).
        ComponentUpdater.reapplyHotUpdates(this, runtime)
        ComponentUpdater.checkAndUpdate(this, runtime, manual = false) { updated ->
            Toast.makeText(
                this, getString(R.string.components_updated, updated.joinToString()),
                Toast.LENGTH_LONG
            ).show()
        }
        if (tabs.isEmpty()) {
            val startUrl = intent?.getStringExtra("url")
                ?: intent?.let { externalUrlFrom(it) }
                ?: START_URL
            val tab = createTab(runtime)
            tabs.add(tab)
            activeTabIndex = 0
            attachActiveTab()
            tab.session.loadUri(startUrl)
        } else {
            attachActiveTab()
        }

        binding.tabsButton.setOnClickListener { showTabSwitcher() }
        // Google News opens in the current tab, not a new one (the
        // user's choice). The account chooser on the way in still
        // allows picking a different Google account.
        binding.newsFeedButton.setOnClickListener {
            activeTab?.session?.loadUri(NEWS_FEED_URL)
        }
        // Reload happens only by pulling down from the top of the page
        // (or by pressing Enter on the current URL, see navigate()).
        // Reloads always bypass the cache.
        binding.swipeRefresh.setOnRefreshListener { reloadBypassingCache() }
        binding.menuButton.setOnClickListener { view -> showMenu(view) }
        binding.urlBar.setOnEditorActionListener { _, actionId, event ->
            val isGo = actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isGo) {
                navigate(binding.urlBar.text.toString())
                true
            } else {
                false
            }
        }

        installEdgeSwipes()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val tab = activeTab
                if (inFullscreen && tab != null) {
                    // Back leaves fullscreen first; the player's own
                    // exit button reaches the same place through
                    // onFullScreen. setFullscreenUi is called directly
                    // too, in case the page state ever desyncs.
                    tab.session.exitFullScreen()
                    setFullscreenUi(false)
                    return
                }
                if (tab != null && tab.canGoBack) {
                    goBackWithGuard(tab)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onDestroy() {
        if (ui === this) ui = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A link opened or shared from another app gets its own tab;
        // the app's own intents (extra "url") reuse the active tab.
        val external = externalUrlFrom(intent)
        if (external != null) {
            openNewTab(external)
            return
        }
        val url = intent.getStringExtra("url")
        if (url != null) {
            activeTab?.session?.loadUri(url)
        }
    }

    /**
     * The web link an incoming intent from another app carries, if
     * any: a VIEW intent's data, or the first URL inside a SEND
     * intent's shared text.
     */
    private fun externalUrlFrom(intent: Intent): String? {
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val data = intent.dataString
                if (data != null &&
                    (data.startsWith("http://") || data.startsWith("https://"))
                ) {
                    return data
                }
            }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
                val match = Regex("""https?://[^\s]+""").find(text) ?: return null
                return match.value.trimEnd(')', ']', '}', '、', '。', '"', '\'')
            }
        }
        return null
    }

    private fun showMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, MENU_NEW_TAB, 0, getString(R.string.menu_new_tab))
        menu.menu.add(0, MENU_QUEUE_FRONT, 1, getString(R.string.menu_queue_front))
        menu.menu.add(0, MENU_QUEUE_END, 2, getString(R.string.menu_queue_end))
        menu.menu.add(0, MENU_QUEUE_OPEN, 3, getString(R.string.menu_queue_open))
        menu.menu.add(0, MENU_SAVE_MUSIC, 4, getString(R.string.menu_save_music))
        menu.menu.add(0, MENU_PLAYLISTS, 5, getString(R.string.menu_playlists))
        menu.menu.add(0, MENU_YTDLP_UPDATE, 6, getString(R.string.menu_ytdlp_update))
        menu.menu.add(0, MENU_DOWNLOADS, 7, getString(R.string.menu_downloads))
        menu.menu.add(0, MENU_CHECK_UPDATE, 8, getString(R.string.menu_check_update))
        menu.menu.add(0, MENU_SHARE_MARK, 9, getString(R.string.menu_share_mark))
        menu.menu.add(0, MENU_LIBWEB, 10, getString(R.string.menu_libweb))
        menu.menu.add(0, MENU_LIBWEB_LOG, 11, getString(R.string.menu_libweb_log))
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_NEW_TAB -> openNewTab(START_URL)
                MENU_QUEUE_FRONT -> addToQueue(front = true)
                MENU_QUEUE_END -> addToQueue(front = false)
                MENU_QUEUE_OPEN -> showQueueDialog()
                MENU_SAVE_MUSIC -> saveCurrentAsMusic()
                MENU_PLAYLISTS -> startActivity(Intent(this, PlaylistActivity::class.java))
                MENU_YTDLP_UPDATE -> {
                    Toast.makeText(this, getString(R.string.ytdlp_updating), Toast.LENGTH_SHORT).show()
                    MusicDownloader.updateAsync(this) { message ->
                        runOnUiThread {
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                MENU_DOWNLOADS -> {
                    // The system's own download manager UI — no
                    // in-app file manager to reinvent.
                    try {
                        startActivity(
                            Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
                        )
                    } catch (e: Exception) {
                        Toast.makeText(
                            this, getString(R.string.downloads_open_failed),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                MENU_CHECK_UPDATE -> {
                    Toast.makeText(this, getString(R.string.update_checking), Toast.LENGTH_SHORT).show()
                    UpdateChecker.check(this, force = true) { result ->
                        runOnUiThread {
                            when (result) {
                                UpdateChecker.Result.UP_TO_DATE ->
                                    Toast.makeText(
                                        this, getString(R.string.update_latest),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                UpdateChecker.Result.FAILED ->
                                    Toast.makeText(
                                        this, getString(R.string.update_check_failed),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                UpdateChecker.Result.UPDATE_FOUND -> Unit
                            }
                        }
                    }
                    ComponentUpdater.checkAndUpdate(this, runtimeFor(this), manual = true) { updated ->
                        Toast.makeText(
                            this, getString(R.string.components_updated, updated.joinToString()),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                MENU_SHARE_MARK -> shareTimestampLink()
                MENU_LIBWEB -> openWithLibWeb()
                MENU_LIBWEB_LOG -> shareLibWebLog()
            }
            true
        }
        menu.show()
    }

    // --- LibWeb engine (stage 2: live view; stage 1 preview as fallback) ---

    /**
     * Open the current page with the bundled Ladybird engine (LibWeb)
     * instead of GeckoView. When the live-view host is bundled, that
     * is the live screen; on builds without it, this falls back to
     * the stage-1 headless screenshot preview.
     */
    private fun openWithLibWeb() {
        val url = activeTab?.url?.takeIf { it.startsWith("http") } ?: START_URL
        if (LibWebHost.isBundled(this)) {
            startActivity(LibWebViewActivity.intent(this, url))
        } else {
            openWithLibWebScreenshot(url)
        }
    }

    /**
     * Share the LibWeb host log from here as well as from the LibWeb
     * screen itself: when that screen is the thing being debugged,
     * its own button may be the thing that is broken.
     */
    private fun shareLibWebLog() {
        // Attach the file itself, not pasted text: long text shares
        // get truncated by receiving apps, which kept cutting off
        // exactly the lines the diagnosis needed.
        val file = java.io.File(cacheDir, "libweb-host.log")
        if (!file.isFile || file.length() == 0L) {
            Toast.makeText(this, getString(R.string.libweb_log_empty), Toast.LENGTH_SHORT).show()
            return
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(
            this, "${packageName}.fileprovider", file
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "LadyBird-KAI LibWeb log")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, getString(R.string.menu_libweb_log)))
    }

    /**
     * Render the current page with the bundled Ladybird engine
     * (LibWeb) instead of GeckoView and show the result. Slow —
     * the engine takes several seconds — and view-only; it exists
     * to prove the engine runs inside the app while the live
     * presentation is built.
     */
    private fun openWithLibWebScreenshot(url: String) {
        Toast.makeText(
            this, getString(R.string.libweb_rendering),
            Toast.LENGTH_LONG
        ).show()
        Thread {
            val result = EngineRunner.render(this, url)
            runOnUiThread {
                val bitmap = result.png?.let { BitmapFactory.decodeFile(it.absolutePath) }
                if (result.ok && bitmap != null) {
                    val image = ImageView(this)
                    image.setImageBitmap(bitmap)
                    image.adjustViewBounds = true
                    AlertDialog.Builder(this)
                        .setTitle(getString(R.string.libweb_preview_title))
                        .setView(image)
                        .setPositiveButton(getString(R.string.close), null)
                        .show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle(getString(R.string.libweb_failed_title))
                        .setMessage(result.log.ifEmpty { getString(R.string.no_log) })
                        .setPositiveButton(getString(R.string.close), null)
                        .show()
                }
            }
        }.start()
    }

    // --- Bookmark (timestamp) sharing ---

    /**
     * YouTube's share-at-current-time, applied to this browser: ask
     * the page (through the extension port) where the video is now,
     * build a youtu.be?t= link, and hand it to the system share
     * sheet so the user can send it to any SNS app. Falls back to
     * the plain video link when the page doesn't answer in time.
     */
    private fun shareTimestampLink() {
        val tab = activeTab ?: return
        val url = tab.url
        val isYouTube = url.contains("youtube.com/watch") ||
            url.contains("music.youtube.com/watch") ||
            url.startsWith("https://youtu.be/")
        if (!isYouTube) {
            Toast.makeText(this, getString(R.string.share_mark_youtube_only), Toast.LENGTH_SHORT).show()
            return
        }
        val session = tab.session
        val port = synchronized(extensionPorts) { extensionPorts[session] }
        if (port == null) {
            shareText(tab.title.ifEmpty { url }, url)
            return
        }
        synchronized(pendingTimestamp) {
            pendingTimestamp[session] = { seconds, videoId, title ->
                runOnUiThread {
                    val link = buildTimestampLink(url, seconds, videoId)
                    shareText(title.ifEmpty { tab.title.ifEmpty { link } }, link)
                }
            }
        }
        mainHandler.postDelayed({
            val leftover = synchronized(pendingTimestamp) {
                pendingTimestamp.remove(session)
            }
            if (leftover != null) shareText(tab.title.ifEmpty { url }, url)
        }, 2500)
        try {
            port.postMessage(JSONObject().put("type", "getTimestamp"))
        } catch (e: Exception) {
            val leftover = synchronized(pendingTimestamp) {
                pendingTimestamp.remove(session)
            }
            if (leftover != null) shareText(tab.title.ifEmpty { url }, url)
        }
    }

    private fun buildTimestampLink(url: String, seconds: Double, videoId: String): String {
        val id = videoId.ifEmpty {
            Regex("""[?&]v=([A-Za-z0-9_-]{6,})""").find(url)?.groupValues?.get(1) ?: ""
        }
        val t = seconds.toInt()
        if (id.isEmpty() || t <= 0) return url
        return "https://youtu.be/$id?t=$t"
    }

    private fun shareText(subject: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(intent, getString(R.string.share_bookmark)))
    }

    // --- Play queue ---

    private fun addToQueue(front: Boolean) {
        val tab = activeTab ?: return
        if (!tab.url.startsWith("http")) {
            Toast.makeText(this, getString(R.string.queue_no_page), Toast.LENGTH_SHORT).show()
            return
        }
        val item = QueueItem(tab.url, tab.title.ifEmpty { tab.url })
        synchronized(playQueue) {
            if (front) playQueue.add(0, item) else playQueue.add(item)
        }
        Toast.makeText(
            this,
            if (front) getString(R.string.queue_added_front) else getString(R.string.queue_added_end),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showQueueDialog() {
        val listView = ListView(this)
        lateinit var dialog: AlertDialog
        val adapter = object : BaseAdapter() {
            override fun getCount() = playQueue.size
            override fun getItem(position: Int) = playQueue[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val cellBinding = if (convertView == null) {
                    QueueCellBinding.inflate(layoutInflater, parent, false)
                } else {
                    QueueCellBinding.bind(convertView)
                }
                val item = playQueue[position]
                cellBinding.queueTitle.text = item.title
                cellBinding.queueUrl.text = item.url
                cellBinding.queueRemove.setOnClickListener {
                    synchronized(playQueue) { playQueue.removeAt(position) }
                    notifyDataSetChanged()
                }
                return cellBinding.root
            }
        }
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            val chosen = synchronized(playQueue) {
                val item = playQueue[position]
                playQueue.subList(0, position + 1).clear()
                item
            }
            activeTab?.session?.loadUri(chosen.url)
            dialog.dismiss()
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.queue_title, playQueue.size))
            .setView(listView)
            .setNeutralButton(getString(R.string.queue_clear_all)) { _, _ ->
                synchronized(playQueue) { playQueue.clear() }
            }
            .setNegativeButton(getString(R.string.close), null)
            .create()
        dialog.show()
    }

    // --- Offline music ---

    private fun saveCurrentAsMusic() {
        val tab = activeTab ?: return
        if (!tab.url.startsWith("http")) {
            Toast.makeText(this, getString(R.string.save_no_page), Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(
            this,
            getString(R.string.save_music_started, tab.title.ifEmpty { tab.url }),
            Toast.LENGTH_SHORT
        ).show()
        MusicDownloader.downloadAsync(
            this, MusicLibrary(this), tab.url, tab.title.ifEmpty { tab.url }
        ) { message ->
            runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
        }
    }

    /** Reload the current page without using the cache. */
    private fun reloadBypassingCache() {
        activeTab?.session?.reload(GeckoSession.LOAD_FLAGS_BYPASS_CACHE)
    }

    /**
     * Back/forward by edge swipe: a swipe starting within the left
     * screen edge and moving right goes back; from the right edge
     * moving left goes forward. The listener only observes (never
     * consumes), so page touches, scrolling and in-page gestures are
     * unaffected.
     */
    private fun installEdgeSwipes() {
        val density = resources.displayMetrics.density
        val edgeWidthPx = 28 * density
        val thresholdPx = 72 * density
        var downX = 0f
        var downY = 0f
        var edge = 0 // -1 = left edge, +1 = right edge, 0 = not an edge touch
        binding.geckoView.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    edge = when {
                        event.x < edgeWidthPx -> -1
                        event.x > view.width - edgeWidthPx -> 1
                        else -> 0
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (edge != 0) {
                        val dx = event.x - downX
                        val dy = abs(event.y - downY)
                        val tab = activeTab
                        if (tab != null) {
                            if (edge == -1 && dx > thresholdPx && dy < dx * 0.75f) {
                                goBackWithGuard(tab)
                            } else if (edge == 1 && dx < -thresholdPx && dy < -dx * 0.75f) {
                                tab.session.goForward()
                            }
                        }
                    }
                    edge = 0
                }
                MotionEvent.ACTION_CANCEL -> edge = 0
            }
            false
        }
    }

    private fun navigate(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        val url = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") ||
                trimmed.startsWith("about:") -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') ->
                "https://" + trimmed
            else -> "https://duckduckgo.com/?q=" +
                URLEncoder.encode(trimmed, "UTF-8")
        }
        binding.urlBar.setText(url)
        if (url == activeTab?.url) {
            // Enter on the current URL is a reload, not a fresh load.
            reloadBypassingCache()
        } else {
            activeTab?.session?.loadUri(url)
        }
        binding.geckoView.requestFocus()
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(binding.urlBar.windowToken, 0)
        binding.urlBar.clearFocus()
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val host = android.net.Uri.parse(url).host ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    /**
     * Enter or leave the app's fullscreen presentation. Entering
     * hides every piece of app chrome and the system bars, and lets
     * the window follow the orientation sensor in portrait —
     * including upside down, so flipping the phone flips the video.
     * Leaving restores the chrome, the bars and free orientation.
     */
    private fun setFullscreenUi(enter: Boolean) {
        if (enter == inFullscreen) return
        inFullscreen = enter
        val controller = WindowInsetsControllerCompat(window, binding.root)
        if (enter) {
            binding.bottomBar.visibility = View.GONE
            binding.progressBar.visibility = View.GONE
            binding.newsFeedButton.visibility = View.GONE
            binding.swipeRefresh.isEnabled = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            binding.bottomBar.visibility = View.VISIBLE
            binding.swipeRefresh.isEnabled = true
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            controller.show(WindowInsetsCompat.Type.systemBars())
            refreshChrome()
        }
    }

    /** Push the current playback state into MediaPlaybackService. */
    private fun updateMediaService(playing: Boolean?, metadata: MediaSession.Metadata?) {
        if (playing != null) mediaPlaying = playing
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_UPDATE
            putExtra(MediaPlaybackService.EXTRA_PLAYING, mediaPlaying)
            if (metadata != null) {
                putExtra(MediaPlaybackService.EXTRA_TITLE, metadata.title)
                putExtra(MediaPlaybackService.EXTRA_ARTIST, metadata.artist)
            }
        }
        androidx.core.content.ContextCompat.startForegroundService(this, intent)
    }

    private fun stopMediaService() {
        MediaPlaybackService.currentGeckoSession = null
        mediaPlaying = false
        // Offline playback shares the service; a web-media stop event
        // must not kill it.
        if (!MediaPlaybackService.localPlaybackActive) {
            stopService(Intent(this, MediaPlaybackService::class.java))
        }
    }

}
