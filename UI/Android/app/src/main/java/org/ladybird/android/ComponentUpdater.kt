/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import org.mozilla.geckoview.GeckoRuntime
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Hot updates for the parts of the browser that can change without
 * an app update — "update the engine and modules in place", as far
 * as Android allows:
 *
 * - The fork's own WebExtensions (Antike, Ad Closer, Force Mute,
 *   No Fullscreen, Play Queue) are versioned in a components.json
 *   manifest on this repo's rolling "components" release. When the
 *   manifest offers a newer version than the copy bundled in the
 *   APK (or than the last hot update), the app downloads the .xpi
 *   and installs it over the built-in one with GeckoView's runtime
 *   extension installer. Installs persist in the profile; at the
 *   next start the cached .xpi is re-applied if the built-in
 *   install would otherwise shadow it.
 * - yt-dlp updates itself through youtubedl-android
 *   (MusicDownloader.updateAsync), as before.
 * - uBlock Origin refreshes its filter lists on its own.
 *
 * The engine itself (GeckoView today, LibWeb later) ships inside
 * the APK, and Android does not let an app swap its own native
 * code in place — engine updates arrive as app updates, which
 * UpdateChecker already surfaces. Everything that *can* hot-update
 * does, and the app itself does the checking: once a day in the
 * background, and on demand from the update menu entry.
 */
object ComponentUpdater {

    private const val TAG = "ComponentUpdater"
    private const val MANIFEST_URL =
        "https://github.com/drkai-lab/Ladybird-Android/releases/download/components/components.json"
    private const val PREFS = "components"
    private const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val PLAYQUEUE_ID = "playqueue@ladybird-android.local"

    private val EXTENSION_NAMES =
        listOf("antike", "adcloser", "forcemute", "nofullscreen", "playqueue", "cookiehide")

    private data class ExtensionInfo(
        val id: String, val name: String, val version: String, val url: String
    )

    /** (id, version) of an extension as bundled in the APK, or null. */
    private fun bundledInfo(context: Context, name: String): Pair<String, String>? {
        return try {
            val text = context.assets.open("extensions/$name/manifest.json")
                .bufferedReader().use { it.readText() }
            val manifest = JSONObject(text)
            val id = manifest.getJSONObject("browser_specific_settings")
                .getJSONObject("gecko").getString("id")
            id to manifest.optString("version", "0")
        } catch (e: Exception) {
            null
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun hotVersion(context: Context, id: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("hot_$id", "0") ?: "0"

    private fun setHotVersion(context: Context, id: String, version: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("hot_$id", version).apply()
    }

    private fun cacheFile(context: Context, name: String): File {
        val dir = File(context.cacheDir, "components").apply { mkdirs() }
        return File(dir, "$name.xpi")
    }

    private fun installFromFile(
        activity: Activity, runtime: GeckoRuntime,
        info: ExtensionInfo, file: File, done: (Boolean) -> Unit
    ) {
        activity.runOnUiThread {
            runtime.webExtensionController.install("file://${file.absolutePath}")
                .accept(
                    { ext ->
                        if (ext != null) {
                            setHotVersion(activity, info.id, info.version)
                            if (info.id == PLAYQUEUE_ID) {
                                ext.setMessageDelegate(
                                    MainActivity.shareMessageDelegate, "browser"
                                )
                            }
                            Log.i(TAG, "Hot-updated ${info.name} to ${info.version}")
                            done(true)
                        } else {
                            done(false)
                        }
                    },
                    { err ->
                        Log.e(TAG, "Hot update failed for ${info.name}", err)
                        done(false)
                    }
                )
        }
    }

    /**
     * Re-apply cached hot updates that beat the bundled copies.
     * Runs shortly after startup: the built-in install happens
     * first, then a hot update (if any) is layered back on top.
     */
    fun reapplyHotUpdates(activity: Activity, runtime: GeckoRuntime) {
        Handler(Looper.getMainLooper()).postDelayed({
            for (name in EXTENSION_NAMES) {
                val (id, bundled) = bundledInfo(activity, name) ?: continue
                val hot = hotVersion(activity, id)
                if (compareVersions(hot, bundled) <= 0) continue
                val file = cacheFile(activity, name)
                if (!file.exists()) continue
                installFromFile(
                    activity, runtime,
                    ExtensionInfo(id, name, hot, ""), file
                ) {}
            }
        }, 3000)
    }

    /**
     * Check the components manifest and hot-update whatever is
     * newer. Throttled to once a day unless [manual]. [onUpdated]
     * runs on the UI thread with the names of the components that
     * actually changed.
     */
    fun checkAndUpdate(
        activity: Activity, runtime: GeckoRuntime,
        manual: Boolean, onUpdated: (List<String>) -> Unit = {}
    ) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong("last_check_ms", 0) < CHECK_INTERVAL_MS) return
        prefs.edit().putLong("last_check_ms", now).apply()
        thread {
            val updated = mutableListOf<String>()
            try {
                val manifestText = fetchText(MANIFEST_URL)
                val extensions = manifestText?.let { JSONObject(it).optJSONArray("extensions") }
                if (extensions != null) {
                    for (i in 0 until extensions.length()) {
                        val item = extensions.getJSONObject(i)
                        val info = ExtensionInfo(
                            item.getString("id"), item.getString("name"),
                            item.getString("version"), item.getString("url")
                        )
                        val bundled = bundledInfo(activity, info.name)?.second ?: "0"
                        val hot = hotVersion(activity, info.id)
                        val effective = if (compareVersions(hot, bundled) > 0) hot else bundled
                        if (compareVersions(info.version, effective) <= 0) continue
                        val file = cacheFile(activity, info.name)
                        if (!download(info.url, file)) continue
                        val latch = CountDownLatch(1)
                        var ok = false
                        installFromFile(activity, runtime, info, file) {
                            ok = it
                            latch.countDown()
                        }
                        latch.await(30, TimeUnit.SECONDS)
                        if (ok) updated.add(info.name)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Component check failed", e)
            }
            // yt-dlp keeps itself current through its own updater.
            MusicDownloader.updateAsync(activity) { Log.i(TAG, it) }
            if (updated.isNotEmpty()) {
                activity.runOnUiThread { onUpdated(updated) }
            }
        }
    }

    private fun fetchText(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 10_000
        conn.setRequestProperty("User-Agent", "Ladybird-Android")
        return try {
            if (conn.responseCode != 200) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(url: String, dest: File): Boolean {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "Ladybird-Android")
        return try {
            if (conn.responseCode != 200) return false
            conn.inputStream.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
            dest.length() > 0
        } catch (e: Exception) {
            Log.w(TAG, "Download failed: $url", e)
            false
        } finally {
            conn.disconnect()
        }
    }
}
