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
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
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
 * Two defences against the way these downloads usually break:
 *
 * - The bundled yt-dlp goes stale as sites change their players.
 *   initAsync refreshes it in the background when the last
 *   successful self-update is more than a day old (the manual
 *   "yt-dlpを更新" menu entry does the same on demand).
 * - YouTube increasingly refuses some player clients ("sign in to
 *   confirm you're not a bot" and friends). A failed attempt is
 *   retried with the next player client — default, then android,
 *   tv, and web_safari — which clears most of those refusals.
 */
object MusicDownloader {

    private const val TAG = "LadybirdMusic"
    private const val CHANNEL_ID = "downloads"
    private const val PREFS = "ytdlp"
    private const val KEY_LAST_UPDATE = "last_update_ms"
    private const val UPDATE_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /** Player clients to try, in order; null = yt-dlp's default. */
    private val PLAYER_CLIENTS = listOf(null, "android", "tv", "web_safari")

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var initialized = false

    fun initAsync(context: Context) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                YoutubeDL.init(appContext)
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
                done("yt-dlp更新: $status (版: ${YoutubeDL.version(appContext)})")
            } catch (e: Exception) {
                Log.e(TAG, "yt-dlp update failed", e)
                done("yt-dlp更新に失敗: ${e.message}")
            }
        }
    }

    /** Download the audio of [url] into the offline music library. */
    fun downloadAsync(
        context: Context,
        library: MusicLibrary,
        url: String,
        done: (String) -> Unit
    ) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                ensureInit(appContext)
                var lastError: String? = null
                for (client in PLAYER_CLIENTS) {
                    try {
                        val title = downloadOnce(appContext, library, url, client)
                        notifyDownloaded(appContext, title)
                        done("保存しました: $title")
                        return@execute
                    } catch (e: Exception) {
                        Log.w(TAG, "download attempt failed (client=$client) for $url", e)
                        lastError = e.message ?: lastError
                    }
                }
                done("ダウンロード失敗: ${lastError ?: "不明なエラー"}")
            } catch (e: Exception) {
                Log.e(TAG, "download failed for $url", e)
                done("ダウンロード失敗: ${e.message}")
            }
        }
    }

    /**
     * One download attempt, optionally pinned to a YouTube player
     * client. Returns the saved track's title. Metadata comes from
     * the info JSON yt-dlp writes next to the file (--write-info-json),
     * so no separate getInfo round trip is needed; the file itself is
     * found by diffing the library directory across the attempt.
     */
    private fun downloadOnce(
        appContext: Context,
        library: MusicLibrary,
        url: String,
        playerClient: String?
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
        val response = YoutubeDL.execute(request)
        if (response.exitCode != 0) {
            val tail = response.err?.lines()?.lastOrNull { it.isNotBlank() } ?: "不明なエラー"
            throw IllegalStateException(tail)
        }
        val newFiles = (library.dir.listFiles()?.toList() ?: emptyList())
            .filter { it.name !in before }
        val file = newFiles.firstOrNull {
            it.extension.lowercase() in AUDIO_EXTENSIONS
        } ?: throw IllegalStateException("保存ファイルが見つかりません")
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
                CHANNEL_ID, "ダウンロード", NotificationManager.IMPORTANCE_DEFAULT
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
            .setContentTitle("ダウンロードが完了しました")
            .setContentText(title)
            .setContentIntent(openLibrary)
            .setAutoCancel(true)
            .build()
        manager.notify(title.hashCode(), notification)
    }

    private fun ensureInit(appContext: Context) {
        if (!initialized) {
            YoutubeDL.init(appContext)
            initialized = true
        }
    }

    private val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "opus", "ogg", "webm", "aac", "flac", "wav")
}
