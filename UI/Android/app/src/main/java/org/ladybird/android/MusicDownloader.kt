/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Context
import android.util.Log
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.concurrent.Executors

/**
 * Audio downloads via yt-dlp, through the youtubedl-android library
 * (junkfood02 fork — the OSS wrapper used by Seal and others; nothing
 * about downloading is reimplemented here). The library bundles a
 * yt-dlp copy that can update itself at runtime
 * (updateYoutubeDL), so extractor fixes ship without an app update.
 * All work runs on a single background thread.
 */
object MusicDownloader {

    private const val TAG = "LadybirdMusic"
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
            } catch (e: Exception) {
                Log.e(TAG, "yt-dlp init failed", e)
            }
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
                val info = YoutubeDL.getInfo(url)
                val id = info.id ?: throw IllegalStateException("動画IDが取得できませんでした")
                val request = YoutubeDLRequest(url).apply {
                    addOption("--no-playlist")
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "0")
                    addOption("-o", File(library.dir, "%(id)s.%(ext)s").absolutePath)
                }
                val response = YoutubeDL.execute(request)
                if (response.exitCode != 0) {
                    val tail = response.err?.lines()?.lastOrNull { it.isNotBlank() } ?: "不明なエラー"
                    throw IllegalStateException(tail)
                }
                val file = library.dir.listFiles()?.firstOrNull {
                    it.name.startsWith("$id.") &&
                        it.extension.lowercase() in AUDIO_EXTENSIONS
                } ?: throw IllegalStateException("保存ファイルが見つかりません")
                val title = info.title?.takeIf { it.isNotBlank() }
                    ?: file.nameWithoutExtension
                library.addTrack(
                    MusicLibrary.Track(
                        id = id,
                        title = title,
                        uploader = info.uploader ?: "",
                        sourceUrl = url,
                        fileName = file.name,
                        durationSec = info.duration
                    )
                )
                done("保存しました: $title")
            } catch (e: Exception) {
                Log.e(TAG, "download failed for $url", e)
                done("ダウンロード失敗: ${e.message}")
            }
        }
    }

    private fun ensureInit(appContext: Context) {
        if (!initialized) {
            YoutubeDL.init(appContext)
            initialized = true
        }
    }

    private val AUDIO_EXTENSIONS = setOf("m4a", "mp3", "opus", "ogg", "webm", "aac", "flac", "wav")
}
