/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * Audio downloads via yt-dlp, through the youtubedl-android library
 * (junkfood02 fork — the OSS wrapper used by Seal and others; nothing
 * about downloading is reimplemented here). The library bundles a
 * yt-dlp copy that can update itself at runtime
 * (updateYoutubeDL), so extractor fixes ship without an app update.
 * All work runs on a single background thread.
 *
 * Hard-won lessons baked in here:
 *
 * - ffmpeg has its OWN init in this library (FFmpeg.init) and
 *   YoutubeDL.init does not call it. Without it the download itself
 *   succeeds but the audio-extraction post-processing dies with
 *   "ffprobe and ffmpeg not found". Both are initialized together.
 * - The bundled yt-dlp goes stale as sites change their players,
 *   so initAsync refreshes it in the background when the last
 *   successful self-update is more than a day old (the manual
 *   "yt-dlpを更新" menu entry does the same on demand).
 * - YouTube increasingly refuses some player clients ("sign in to
 *   confirm you're not a bot" and friends). A failed attempt is
 *   retried with the next player client — default, then android,
 *   tv, and web_safari — which clears most of those refusals.
 * - A download that produces no progress for a long while is
 *   stuck, not slow: a watchdog destroys the yt-dlp process so
 *   the failure surfaces instead of hanging silently forever.
 *
 * Live progress is published as [DownloadState]s; the playlist
 * screen renders them (progress bar + speed), and a failure stays
 * visible there until dismissed — a download's outcome is never
 * carried by a transient Toast alone.
 */
object MusicDownloader {

    private const val TAG = "LadybirdMusic"
    private const val CHANNEL_ID = "downloads"
    private const val PREFS = "ytdlp"
    private const val KEY_LAST_UPDATE = "last_update_ms"
    private const val UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1000L
    private const val STALL_LIMIT_MS = 120_000L

    /** Player clients to try, in order; null = yt-dlp's default. */
    private val PLAYER_CLIENTS = listOf(null, "android", "tv", "web_safari")

    private val SPEED_PATTERN = Regex("""at\s+([0-9.]+\s*[KMG]iB/s)""")

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var initialized = false

    // --- Observable download state (playlist screen) ---

    /** One download's live state. [error] non-null = finished, failed. */
    data class DownloadState(
        val id: String,
        val label: String,
        val percent: Float?,
        val speedText: String?,
        val etaSeconds: Long?,
        val error: String?
    )

    private val stateLock = Any()
    private val states = LinkedHashMap<String, DownloadState>()
    private val listeners = CopyOnWriteArrayList<(List<DownloadState>) -> Unit>()

    fun downloadStates(): List<DownloadState> =
        synchronized(stateLock) { states.values.toList() }

    /** Register a state listener; it fires immediately with the
     *  current states and then on every change. */
    fun addProgressListener(listener: (List<DownloadState>) -> Unit) {
        listeners.add(listener)
        listener(downloadStates())
    }

    fun removeProgressListener(listener: (List<DownloadState>) -> Unit) {
        listeners.remove(listener)
    }

    /** Dismiss a finished (failed) download's row. */
    fun dismissDownloadState(id: String) {
        val changed = synchronized(stateLock) {
            val current = states[id]
            if (current != null && current.error != null) {
                states.remove(id)
                true
            } else {
                false
            }
        }
        if (changed) notifyListeners()
    }

    private fun putState(state: DownloadState) {
        synchronized(stateLock) { states[state.id] = state }
        notifyListeners()
    }

    private fun removeState(id: String) {
        synchronized(stateLock) { states.remove(id) }
        notifyListeners()
    }

    private fun notifyListeners() {
        val snapshot = downloadStates()
        for (listener in listeners) {
            try {
                listener(snapshot)
            } catch (e: Exception) {
                Log.w(TAG, "progress listener failed", e)
            }
        }
    }

    // --- Library lifecycle ---

    fun initAsync(context: Context) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                YoutubeDL.init(appContext)
                FFmpeg.init(appContext)
                initialized = true
                Log.i(TAG, "yt-dlp ready: ${YoutubeDL.version(appContext)}")
                maybeAutoUpdate(appContext)
            } catch (e: Exception) {
                Log.e(TAG, "yt-dlp init failed", e)
            }
        }
    }

    /** Refresh yt-dlp in the background if it has not been
     *  successfully updated within the last day. */
    private fun maybeAutoUpdate(appContext: Context) {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_UPDATE, 0)
        if (System.currentTimeMillis() - last < UPDATE_INTERVAL_MS) return
        try {
            val status = YoutubeDL.updateYoutubeDL(
                appContext, YoutubeDL.UpdateChannel.STABLE
            )
            prefs.edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
            Log.i(TAG, "yt-dlp auto-update: $status (版: ${YoutubeDL.version(appContext)})")
        } catch (e: Exception) {
            // A failed refresh must not break downloads; the
            // bundled copy may still work, and the next app start
            // tries again.
            Log.w(TAG, "yt-dlp auto-update failed", e)
        }
    }

    /** Update the bundled yt-dlp itself (not the app). */
    fun updateAsync(context: Context, done: (String) -> Unit) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                ensureInit(appContext)
                val status = YoutubeDL.updateYoutubeDL(
                    appContext, YoutubeDL.UpdateChannel.STABLE
                )
                appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply()
                done(appContext.getString(R.string.ytdlp_updated, status.toString(), YoutubeDL.version(appContext)))
            } catch (e: Exception) {
                Log.e(TAG, "yt-dlp update failed", e)
                done(appContext.getString(R.string.ytdlp_update_failed, e.message ?: ""))
            }
        }
    }

    // --- Downloads ---

    /** Download the audio of [url] into the offline music library. */
    fun downloadAsync(
        context: Context,
        library: MusicLibrary,
        url: String,
        label: String,
        done: (String) -> Unit
    ) {
        val appContext = context.applicationContext
        val id = "dl-" + url.hashCode()
        executor.execute {
            putState(DownloadState(id, label, null, null, null, null))
            try {
                ensureInit(appContext)
                var lastError: String? = null
                for (client in PLAYER_CLIENTS) {
                    try {
                        val title = downloadOnce(appContext, library, url, client, id)
                        removeState(id)
                        notifyDownloaded(appContext, title)
                        done(appContext.getString(R.string.saved_toast, title))
                        return@execute
                    } catch (e: Exception) {
                        Log.w(TAG, "download attempt failed (client=$client) for $url", e)
                        lastError = e.message ?: lastError
                        // The next attempt starts from zero again.
                        putState(DownloadState(id, label, null, null, null, null))
                    }
                }
                val message = lastError ?: appContext.getString(R.string.unknown_error)
                // Keep the failure on the playlist screen until the
                // user dismisses it — never Toast-only.
                putState(DownloadState(id, label, null, null, null, message))
                done(appContext.getString(R.string.download_failed, message))
            } catch (e: Exception) {
                Log.e(TAG, "download failed for $url", e)
                putState(DownloadState(id, label, null, null, null, e.message ?: appContext.getString(R.string.unknown_error)))
                done(appContext.getString(R.string.download_failed, e.message ?: ""))
            }
        }
    }

    /**
     * One download attempt, optionally pinned to a YouTube player
     * client. Returns the saved track's title. Metadata comes from
     * the info JSON yt-dlp writes next to the file (--write-info-json),
     * so no separate getInfo round trip is needed; the file itself is
     * found by diffing the library directory across the attempt.
     * Progress is published into the shared [DownloadState] for [id].
     */
    private fun downloadOnce(
        appContext: Context,
        library: MusicLibrary,
        url: String,
        playerClient: String?,
        stateId: String
    ): String {
        val before = library.dir.list()?.toSet() ?: emptySet()
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("-x")
            addOption("--audio-format", "m4a")
            addOption("--audio-quality", "0")
            addOption("--write-info-json")
            if (playerClient != null) {
                addOption("--extractor-args", "youtube:player_client=$playerClient")
            }
            addOption("-o", File(library.dir, "%(id)s.%(ext)s").absolutePath)
        }
        val processId = "$stateId-${playerClient ?: "default"}"
        val lastProgressAt =
            java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        var lastNotifiedAt = 0L
        var lastPercent = -1f
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        // Stall watchdog: no progress for STALL_LIMIT_MS means the
        // process is stuck; destroy it so execute() returns and the
        // failure (or the next client attempt) can proceed.
        val watchdog = Thread {
            while (!finished.get()) {
                try {
                    Thread.sleep(10_000)
                } catch (e: InterruptedException) {
                    break
                }
                if (!finished.get() &&
                    System.currentTimeMillis() - lastProgressAt.get() > STALL_LIMIT_MS
                ) {
                    Log.w(TAG, "download stalled; destroying process $processId")
                    YoutubeDL.destroyProcessById(processId)
                    break
                }
            }
        }
        watchdog.isDaemon = true
        watchdog.start()
        val response = try {
            YoutubeDL.execute(request, processId) { progress, eta, line ->
                lastProgressAt.set(System.currentTimeMillis())
                val speed = SPEED_PATTERN.find(line)?.groupValues?.get(1)
                val now = System.currentTimeMillis()
                val percent = if (progress >= 0f) progress else null
                if ((percent != null && kotlin.math.abs(percent - lastPercent) >= 1f) ||
                    now - lastNotifiedAt >= 500
                ) {
                    lastPercent = percent ?: lastPercent
                    lastNotifiedAt = now
                    val current = synchronized(stateLock) { states[stateId] }
                    if (current != null && current.error == null) {
                        putState(
                            current.copy(
                                percent = percent ?: current.percent,
                                speedText = speed ?: current.speedText,
                                etaSeconds = if (eta >= 0) eta else current.etaSeconds
                            )
                        )
                    }
                }
            }
        } finally {
            finished.set(true)
        }
        if (response.exitCode != 0) {
            val tail = response.err?.lines()?.lastOrNull { it.isNotBlank() } ?: appContext.getString(R.string.unknown_error)
            throw IllegalStateException(tail)
        }
        val newFiles = (library.dir.listFiles()?.toList() ?: emptyList())
            .filter { it.name !in before }
        val file = newFiles.firstOrNull {
            it.extension.lowercase() in AUDIO_EXTENSIONS
        } ?: throw IllegalStateException(appContext.getString(R.string.saved_file_missing))
        val infoFile = newFiles.firstOrNull { it.name.endsWith(".info.json") }
        var id = file.nameWithoutExtension
        var title = file.nameWithoutExtension
        var uploader = ""
        var durationSec = 0
        if (infoFile != null) {
            try {
                val info = JSONObject(infoFile.readText())
                id = info.optString("id").ifBlank { id }
                title = info.optString("title").ifBlank { title }
                uploader = info.optString("uploader")
                durationSec = info.optInt("duration", 0)
            } catch (e: Exception) {
                Log.w(TAG, "info json unreadable; using file name", e)
            }
            infoFile.delete()
        }
        library.addTrack(
            MusicLibrary.Track(
                id = id,
                title = title,
                uploader = uploader,
                sourceUrl = url,
                fileName = file.name,
                durationSec = durationSec
            )
        )
        return title
    }

    /**
     * Post a "download complete" notification (the user's request):
     * the completion Toast is easy to miss once the user has moved
     * on to another app. Tapping the notification opens the
     * playlist/library screen where the track now lives.
     */
    private fun notifyDownloaded(context: Context, title: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, context.getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        val openLibrary = PendingIntent.getActivity(
            context,
            title.hashCode(),
            Intent(context, PlaylistActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.download_complete))
            .setContentText(title)
            .setContentIntent(openLibrary)
            .setAutoCancel(true)
            .build()
        manager.notify(title.hashCode(), notification)
    }

    private fun ensureInit(appContext: Context) {
        if (!initialized) {
            YoutubeDL.init(appContext)
            FFmpeg.init(appContext)
            initialized = true
        }
    }

    private val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "opus", "ogg", "webm", "aac", "flac", "wav")
}
