package org.ladybird.android

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.ladybird.android.databinding.ActivityMainBinding

/**
 * Android shell for Ladybird.
 *
 * Upstream Ladybird ships only a desktop Qt UI, so this activity is the
 * starting point of the Android port: it hosts the port status today and
 * will host the engine's rendering surface once LibWeb is linked.
 * It deliberately does not embed a WebView — Ladybird is an independent
 * engine, and faking it with the system WebView would be dishonest.
 */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // targetSdk 35 enforces edge-to-edge: keep the content below the
        // status bar and above the navigation bar.
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                view.paddingLeft + bars.left,
                bars.top,
                view.paddingRight + bars.right,
                bars.bottom
            )
            insets
        }

        binding.statusText.text = if (LadybirdEngine.isAvailable()) {
            "Engine: linked"
        } else {
            "Engine: not linked yet (port in progress)"
        }
    }
}
