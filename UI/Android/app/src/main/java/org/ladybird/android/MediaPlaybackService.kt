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
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import org.mozilla.geckoview.MediaSession as GeckoMediaSession

/**
 * Foreground service that keeps media (e.g. YouTube) playing while the
 * browser is in the background.
 *
 * GeckoView reports playback through its MediaSession API; this service
 * is the Android half of that contract: while it runs as a mediaPlayback
 * foreground service, Android neither kills the process nor lets Gecko
 * suspend audio, and the notification mirrors playback state with
 * play/pause/stop controls wired back into GeckoView's MediaSession.
 * Everything here is platform API — no custom media machinery.
 */
class MediaPlaybackService : Service() {

    private lateinit var platformSession: MediaSession
    private var playing = false
    private var title: String? = null
    private var artist: String? = null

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
            ACTION_PLAY -> currentGeckoSession?.play()
            ACTION_PAUSE -> currentGeckoSession?.pause()
            ACTION_STOP -> currentGeckoSession?.stop()
            ACTION_UPDATE -> {
                playing = intent.getBooleanExtra(EXTRA_PLAYING, playing)
                title = intent.getStringExtra(EXTRA_TITLE) ?: title
                artist = intent.getStringExtra(EXTRA_ARTIST) ?: artist
                showNotification()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        platformSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
                        PlaybackState.ACTION_STOP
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
        val toggleIntent = PendingIntent.getService(
            this, 1,
            Intent(this, MediaPlaybackService::class.java)
                .setAction(if (playing) ACTION_PAUSE else ACTION_PLAY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, MediaPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .setContentTitle(title ?: "Ladybird")
            .setContentText(artist ?: "")
            .setContentIntent(contentIntent)
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "一時停止" else "再生",
                toggleIntent
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", stopIntent)
            .setStyle(Notification.MediaStyle().setMediaSession(platformSession.sessionToken))
            .setOngoing(playing)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "media-playback"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_UPDATE = "org.ladybird.android.media.UPDATE"
        const val ACTION_PLAY = "org.ladybird.android.media.PLAY"
        const val ACTION_PAUSE = "org.ladybird.android.media.PAUSE"
        const val ACTION_STOP = "org.ladybird.android.media.STOP"
        const val EXTRA_PLAYING = "playing"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"

        /** The GeckoView media session currently producing audio, if any. */
        @Volatile
        var currentGeckoSession: GeckoMediaSession? = null
    }
}
