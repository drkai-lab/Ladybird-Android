package org.ladybird.android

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
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import java.net.URLEncoder

/**
 * Ladybird for Android — browser UI.
 *
 * Interim engine: GeckoView (Mozilla Gecko), a real embeddable browser
 * engine, until Ladybird's own LibWeb can be cross-compiled for Android
 * (see Documentation/AndroidPort.md). The system WebView is deliberately
 * not used. Antike (YouTube ad fast-forward) ships as a built-in
 * WebExtension under assets/extensions/antike and is installed into the
 * runtime at startup.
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
        private var antikeInstallStarted = false

        @Synchronized
        fun runtimeFor(activity: MainActivity): GeckoRuntime {
            val existing = runtime
            if (existing != null) return existing
            val created = GeckoRuntime.create(activity.applicationContext)
            runtime = created
            if (!antikeInstallStarted) {
                antikeInstallStarted = true
                created.webExtensionController
                    .installBuiltIn("resource://android/assets/extensions/antike/")
                    .accept(
                        { ext -> Log.i(TAG, "Antike extension installed: ${ext?.id}") },
                        { err -> Log.e(TAG, "Antike extension install failed", err) }
                    )
            }
            return created
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
