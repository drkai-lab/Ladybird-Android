/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.ladybird.android.databinding.ActivityMainBinding
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.Autocomplete
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.MediaSession
import java.net.URLEncoder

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
 * Test hook: launch with an extra named "url" (or an ACTION_VIEW intent)
 * to open that page instead of the start page, e.g.
 *   adb shell am start -n org.ladybird.android/.MainActivity --es url https://example.org
 */
class MainActivity : AppCompatActivity() {

    private lateinit var session: GeckoSession
    private var canGoBack = false
    private var canGoForward = false

    companion object {
        private const val TAG = "LadybirdAndroid"
        private const val START_URL = "https://ladybird.org/"
        private var runtime: GeckoRuntime? = null
        private var extensionsInstallStarted = false
        private var loginStore: LoginStore? = null

        @Synchronized
        fun runtimeFor(activity: MainActivity): GeckoRuntime {
            val existing = runtime
            if (existing != null) return existing
            val created = GeckoRuntime.create(activity.applicationContext)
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
                for ((name, path) in listOf(
                    "Antike" to "resource://android/assets/extensions/antike/",
                    "uBlock Origin" to "resource://android/assets/extensions/ublock/"
                )) {
                    created.webExtensionController
                        .installBuiltIn(path)
                        .accept(
                            { ext -> Log.i(TAG, "$name extension installed: ${ext?.id}") },
                            { err -> Log.e(TAG, "$name extension install failed", err) }
                        )
                }
            }
            return created
        }
    }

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
        val binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // targetSdk 35 enforces edge-to-edge: keep content clear of the
        // status and navigation bars.
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val runtime = runtimeFor(this)
        session = GeckoSession()
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                if (!binding.urlBar.hasFocus()) {
                    binding.urlBar.setText(request.uri)
                }
                return null
            }

            override fun onCanGoBack(session: GeckoSession, value: Boolean) {
                canGoBack = value
                binding.backButton.isEnabled = value
            }

            override fun onCanGoForward(session: GeckoSession, value: Boolean) {
                canGoForward = value
                binding.forwardButton.isEnabled = value
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                binding.progressBar.visibility = View.VISIBLE
                binding.progressBar.progress = 0
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                binding.progressBar.progress = progress
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                binding.progressBar.visibility = View.GONE
            }
        }
        // Background playback: GeckoView's MediaSession events drive the
        // foreground MediaPlaybackService, which keeps the process (and
        // therefore the audio) alive while the app is in the background
        // and mirrors play/pause/stop into a media notification.
        session.mediaSessionDelegate = object : MediaSession.Delegate {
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
                if (option == null) {
                    result.complete(request.dismiss())
                    return result
                }
                val entry = option.value
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("ログイン情報を保存")
                    .setMessage("${entry.origin}\nユーザー名: ${entry.username}\n\nこのログイン情報を保存しますか？")
                    .setPositiveButton("保存") { _, _ -> result.complete(request.confirm(option)) }
                    .setNegativeButton("キャンセル") { _, _ -> result.complete(request.dismiss()) }
                    .setOnCancelListener { result.complete(request.dismiss()) }
                    .show()
                return result
            }

            override fun onLoginSelect(
                session: GeckoSession,
                request: GeckoSession.PromptDelegate.AutocompleteRequest<Autocomplete.LoginSelectOption>
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val options = request.options
                if (options.size == 1) {
                    // A single saved login for this origin: fill it in directly.
                    return GeckoResult.fromValue(request.confirm(options[0]))
                }
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                if (options.isEmpty()) {
                    result.complete(request.dismiss())
                    return result
                }
                val labels = options.map { it.value.username }.toTypedArray()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("保存済みのログイン情報")
                    .setItems(labels) { _, which -> result.complete(request.confirm(options[which])) }
                    .setNegativeButton("キャンセル") { _, _ -> result.complete(request.dismiss()) }
                    .setOnCancelListener { result.complete(request.dismiss()) }
                    .show()
                return result
            }
        }
        session.open(runtime)
        binding.geckoView.setSession(session)

        binding.backButton.setOnClickListener { if (canGoBack) session.goBack() }
        binding.forwardButton.setOnClickListener { if (canGoForward) session.goForward() }
        binding.reloadButton.setOnClickListener { session.reload() }
        binding.goButton.setOnClickListener { navigate(binding, binding.urlBar.text.toString()) }
        binding.urlBar.setOnEditorActionListener { _, actionId, event ->
            val isGo = actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isGo) {
                navigate(binding, binding.urlBar.text.toString())
                true
            } else {
                false
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (canGoBack) {
                    session.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        val startUrl = intent?.getStringExtra("url")
            ?: intent?.dataString
            ?: START_URL
        session.loadUri(startUrl)
    }

    private var mediaPlaying = false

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
        stopService(Intent(this, MediaPlaybackService::class.java))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.getStringExtra("url") ?: intent.dataString
        if (url != null && ::session.isInitialized) {
            session.loadUri(url)
        }
    }

    private fun navigate(binding: ActivityMainBinding, input: String) {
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
        session.loadUri(url)
        binding.geckoView.requestFocus()
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.hideSoftInputFromWindow(binding.urlBar.windowToken, 0)
        binding.urlBar.clearFocus()
    }

    @Suppress("unused")
    private fun unusedUriImport(): Uri? = null
}
