/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Stage-1 integration of the real Ladybird engine (LibWeb) into the
 * app. The engine ships inside the APK as native libraries
 * (libladybird-*.so, arm64) and is executed from the native library
 * directory — the one place Android lets an app exec its own files.
 *
 * For now the engine runs headless: ladybird-hub renders a URL to a
 * PNG, which the app displays. This proves the whole engine —
 * hub, renderer, network, GPU and media services — runs inside the
 * app package before the live SurfaceView presentation lands.
 *
 * Helper-process lookup: LibWebView looks for its services next to
 * the running executable and by plain name (ladybird-render, ...),
 * while the APK stores them as libladybird-render.so. A symlink
 * farm with the plain names plus PATH/cwd pointing at it covers
 * the name-based lookups.
 */
object EngineRunner {

    private const val TAG = "EngineRunner"

    private val SERVICES = listOf(
        "hub", "render", "net", "gpu", "image",
        "audio", "video", "media", "camera", "webrtc", "probe"
    )

    data class Result(val ok: Boolean, val png: File?, val log: String)

    // The engine processes are children of this app process, so they inherit
    // its resource limits. When a render fails, the address-space limit is the
    // first thing to check: the JS heap wants to reserve a very large cage.
    private fun appLimits(): String {
        return try {
            File("/proc/self/limits").readLines()
                .filter { it.startsWith("Max address space") || it.startsWith("Max open files") }
                .joinToString("\n")
                .ifEmpty { "(no limit lines)" }
        } catch (e: Exception) {
            "(limits unreadable: ${e.message})"
        }
    }

    fun isBundled(context: Context): Boolean =
        File(context.applicationInfo.nativeLibraryDir, "libladybird-hub.so").exists()

    /** Directory holding plain-name symlinks to the engine binaries. */
    internal fun linkFarm(context: Context): File {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val farm = File(context.filesDir, "engine-bin").apply { mkdirs() }
        for (name in SERVICES) {
            val target = File(nativeDir, "libladybird-$name.so")
            val link = File(farm, "ladybird-$name")
            if (target.exists() && !link.exists()) {
                try {
                    android.system.Os.symlink(target.absolutePath, link.absolutePath)
                } catch (e: Exception) {
                    Log.w(TAG, "symlink failed for $name", e)
                }
            }
        }
        return farm
    }

    internal fun ensureCaBundle(context: Context, dir: File): File {
        val ca = File(dir, "cacert.pem")
        if (!ca.exists()) {
            context.assets.open("cacert.pem").use { input ->
                ca.outputStream().use { input.copyTo(it) }
            }
        }
        return ca
    }

    /**
     * The engine's font setup. The engine itself ships only a Latin
     * font, so left alone it draws every other script as empty boxes.
     * The app carries Noto Sans JP and Noto Naskh Arabic (both under
     * the SIL Open Font License 1.1), unpacks them once, and writes a
     * fontconfig file pointing at them; the engine processes read it
     * through FONTCONFIG_FILE, which they inherit from the app.
     */
    internal fun ensureFontConfig(context: Context, home: File): File {
        val fontsDir = File(context.filesDir, "engine-fonts").apply { mkdirs() }
        for (name in context.assets.list("fonts") ?: emptyArray()) {
            val target = File(fontsDir, name)
            if (!target.exists()) {
                context.assets.open("fonts/$name").use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
        }
        val cacheDir = File(home, "cache/fontconfig").apply { mkdirs() }
        val config = File(home, "fonts.conf")
        config.writeText(
            """
            <?xml version="1.0"?>
            <!DOCTYPE fontconfig SYSTEM "fonts.dtd">
            <fontconfig>
              <dir>${fontsDir.absolutePath}</dir>
              <cachedir>${cacheDir.absolutePath}</cachedir>
            </fontconfig>
            """.trimIndent() + "\n"
        )
        return config
    }

    /**
     * Render [url] with the bundled LibWeb engine and return the
     * screenshot. Blocking (the hub takes several seconds); call
     * from a background thread.
     */
    fun render(context: Context, url: String): Result {
        if (!isBundled(context)) {
            return Result(false, null, context.getString(R.string.engine_not_bundled))
        }
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val farm = linkFarm(context)
        val home = File(context.filesDir, "engine-home")
        val cache = File(home, "cache").apply { mkdirs() }
        val config = File(home, "config").apply { mkdirs() }
        val data = File(home, "data").apply { mkdirs() }
        val runtime = File(home, "runtime").apply { mkdirs() }
        val tmp = File(home, "tmp").apply { mkdirs() }
        val ca = ensureCaBundle(context, farm)

        val png = File(context.cacheDir, "libweb-shot.png")
        png.delete()
        val logFile = File(context.cacheDir, "libweb-hub.log")
        logFile.delete()

        val hub = File(nativeDir, "libladybird-hub.so")
        val builder = ProcessBuilder(
            hub.absolutePath,
            "--headless",
            "--screenshot-path", png.absolutePath,
            "--screenshot-delay", "6",
            url
        )
        builder.directory(farm)
        builder.redirectErrorStream(true)
        builder.redirectOutput(logFile)
        val env = builder.environment()
        env["HOME"] = home.absolutePath
        env["XDG_CACHE_HOME"] = cache.absolutePath
        env["XDG_CONFIG_HOME"] = config.absolutePath
        env["XDG_DATA_HOME"] = data.absolutePath
        env["XDG_RUNTIME_DIR"] = runtime.absolutePath
        env["TMPDIR"] = tmp.absolutePath
        env["SSL_CERT_FILE"] = ca.absolutePath
        env["FONTCONFIG_FILE"] = ensureFontConfig(context, home).absolutePath
        env["PATH"] = farm.absolutePath + ":" + (env["PATH"] ?: "")
        env["RUST_BACKTRACE"] = "1"

        val started = SystemClock.elapsedRealtime()
        val process = try {
            builder.start()
        } catch (e: Exception) {
            return Result(false, null, context.getString(R.string.engine_start_failed, e.message ?: ""))
        }
        val finished = process.waitFor(120, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return Result(false, null, context.getString(R.string.engine_timeout, tail(logFile)))
        }
        val ok = png.exists() && png.length() > 0
        Log.i(TAG, "render $url -> ok=$ok in ${SystemClock.elapsedRealtime() - started}ms")
        val log = if (ok) tail(logFile) else tail(logFile) + "\n--- app limits ---\n" + appLimits()
        return Result(ok, if (ok) png else null, log)
    }

    private fun tail(file: File, maxChars: Int = 1500): String = try {
        val text = file.readText()
        if (text.length > maxChars) text.substring(text.length - maxChars) else text
    } catch (e: Exception) {
        ""
    }
}
