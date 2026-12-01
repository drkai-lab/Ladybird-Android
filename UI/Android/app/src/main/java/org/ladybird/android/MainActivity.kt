package org.ladybird.android

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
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

        binding.statusText.text = if (LadybirdEngine.isAvailable()) {
            "Engine: linked"
        } else {
            "Engine: not linked yet (port in progress)"
        }
    }
}
