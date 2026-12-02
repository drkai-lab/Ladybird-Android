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
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.util.Log
import org.mozilla.geckoview.MediaSession as GeckoMediaSession

/**
 * Foreground service that keeps media playing while the browser is in
 * the background. Two sources share it:
 *
 * - Web media (e.g. YouTube): GeckoView reports playback through its
 *   MediaSession API; while this service runs as a mediaPlayback
 *   foreground service, Android neither kills the process nor lets
 *   Gecko suspend audio.
 * - Offline music: files downloaded with yt-dlp (see MusicDownloader)
 *   are played with the platform MediaPlayer, advancing through the
 *   playlist the user picked in the playlist manager.
 *
 * The notification mirrors playback state and its play/pause/stop (and
 * previous/next for local files) actions drive whichever source is
 * active. Everything here is platform API — no custom media machinery.
 */
class MediaPlaybackService : Service() {

    private lateinit var platformSession: MediaSession
    private var playing = false
    private var title: String? = null
    private var artist: String? = null

    // Local (offline file) playback state.
    private var localMode = false
    private var localPlayer: MediaPlayer? = null
    private var localPaths: List<String> = emptyList()
    private var localTitles: List<String> = emptyList()
    private var localArtists: List<String> = emptyList()
    private var localIndex = 0

    override fun onCreate() {
        super.onCreate()
        platformSession = MediaSession(this, "LadybirdMediaPlayback")
        val channel = NotificationChannel(
            CHANNEL_ID, "メディア再生", NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_LOCAL -> {
                localPaths = intent.getStringArrayExtra(EXTRA_PATHS)?.toList() ?: emptyList()
                localTitles = intent.getStringArrayExtra(EXTRA_TITLES)?.toList() ?: emptyList()
                localArtists = intent.getStringArrayExtra(EXTRA_ARTISTS)?.toList() ?: emptyList()
                localMode = localPaths.isNotEmpty()
                if (localMode) {
                    playLocal(intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(localPaths.indices))
                }
            }
            ACTION_PLAY -> {
                if (localMode) {
                    localPlayer?.start()
                    playing = true
                    showNotification()
                } else {
                    currentGeckoSession?.play()
                }
            }
            ACTION_PAUSE -> {
                if (localMode) {
                    localPlayer?.pause()
                    playing = false
                    showNotification()
                } else {
                    currentGeckoSession?.pause()
                }
            }
            ACTION_STOP -> {
                if (localMode) {
                    stopLocal()
                    stopSelf()
                } else {
                    currentGeckoSession?.stop()
                }
            }
            ACTION_NEXT -> if (localMode) advance(1)
            ACTION_PREVIOUS -> if (localMode) advance(-1)
            ACTION_UPDATE -> {
                // Web playback takes over from local playback.
                if (localMode) stopLocal()
                playing = intent.getBooleanExtra(EXTRA_PLAYING, playing)
                title = intent.getStringExtra(EXTRA_TITLE) ?: title
                artist = intent.getStringExtra(EXTRA_ARTIST) ?: artist
                showNotification()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopLocal()
        platformSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // --- Local file playback ---

    private fun playLocal(index: Int) {
        localIndex = index
        localPlayer?.release()
        val player = MediaPlayer()
        localPlayer = player
        try {
            player.setDataSource(localPaths[index])
            player.setOnCompletionListener { advance(1, stopAtEnd = true) }
            player.setOnErrorListener { _, _, _ ->
                advance(1, stopAtEnd = true)
                true
            }
            player.prepare()
            player.start()
        } catch (e: Exception) {
            Log.e(TAG, "Could not play ${localPaths[index]}", e)
            advance(1, stopAtEnd = true)
            return
        }
        title = localTitles.getOrNull(index) ?: "Ladybird"
        artist = localArtists.getOrNull(index) ?: ""
        playing = true
        localPlaybackActive = true
        showNotification()
    }

    private fun advance(delta: Int, stopAtEnd: Boolean = false) {
        val next = localIndex + delta
        if (next in localPaths.indices) {
            playLocal(next)
        } else if (stopAtEnd) {
            stopLocal()
            stopSelf()
        }
    }

    private fun stopLocal() {
        localMode = false
        localPlaybackActive = false
        try {
            localPlayer?.stop()
        } catch (e: Exception) {
            // Already stopped/released; nothing to do.
        }
        localPlayer?.release()
        localPlayer = null
        playing = false
    }

    // --- Notification ---

    private fun serviceIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, MediaPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun showNotification() {
        platformSession.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title ?: "Ladybird")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist ?: "")
                .build()
        )
        platformSession.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f
                )
                .build()
        )
        platformSession.isActive = true

        val contentIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .setContentTitle(title ?: "Ladybird")
            .setContentText(artist ?: "")
            .setContentIntent(contentIntent)
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "一時停止" else "再生",
                serviceIntent(if (playing) ACTION_PAUSE else ACTION_PLAY, 1)
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel, "停止",
                serviceIntent(ACTION_STOP, 2)
            )
            .setStyle(Notification.MediaStyle().setMediaSession(platformSession.sessionToken))
            .setOngoing(playing)

        if (localMode) {
            builder.addAction(
                android.R.drawable.ic_media_previous, "前へ",
                serviceIntent(ACTION_PREVIOUS, 3)
            )
            builder.addAction(
                android.R.drawable.ic_media_next, "次へ",
                serviceIntent(ACTION_NEXT, 4)
            )
        }

        val notification = builder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "LadybirdMediaService"
        private const val CHANNEL_ID = "media-playback"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_UPDATE = "org.ladybird.android.media.UPDATE"
        const val ACTION_PLAY = "org.ladybird.android.media.PLAY"
        const val ACTION_PAUSE = "org.ladybird.android.media.PAUSE"
        const val ACTION_STOP = "org.ladybird.android.media.STOP"
        const val ACTION_PLAY_LOCAL = "org.ladybird.android.media.PLAY_LOCAL"
        const val ACTION_NEXT = "org.ladybird.android.media.NEXT"
        const val ACTION_PREVIOUS = "org.ladybird.android.media.PREVIOUS"
        const val EXTRA_PLAYING = "playing"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_PATHS = "paths"
        const val EXTRA_TITLES = "titles"
        const val EXTRA_ARTISTS = "artists"
        const val EXTRA_INDEX = "index"

        /** The GeckoView media session currently producing audio, if any. */
        @Volatile
        var currentGeckoSession: GeckoMediaSession? = null

        /** True while offline files are playing (MainActivity must not
         * stop the service for web-media events in that case). */
        @Volatile
        var localPlaybackActive: Boolean = false
    }
}
