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
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Update notifications, the platform way: once a day (and on demand
 * from the menu) the app asks the GitHub API for this repository's
 * latest release. If its tag is newer than the installed version, a
 * notification is posted; tapping it opens the release page in the
 * browser, where the user downloads the new APK themselves.
 *
 * No third-party libraries: HttpURLConnection + org.json are both
 * platform built-ins.
 */
object UpdateChecker {
    enum class Result { UPDATE_FOUND, UP_TO_DATE, FAILED }

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/drkai-lab/Ladybird-Android/releases/latest"
    private const val RELEASES_PAGE =
        "https://github.com/drkai-lab/Ladybird-Android/releases"
    private const val CHANNEL_ID = "updates"
    private const val NOTIFICATION_ID = 1001
    private const val CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

    fun check(
        context: Context,
        force: Boolean = false,
        onResult: ((Result) -> Unit)? = null
    ) {
        val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("last_check_ms", 0) < CHECK_INTERVAL_MS) {
            return
        }
        prefs.edit().putLong("last_check_ms", now).apply()
        val appContext = context.applicationContext
        thread(name = "update-check") {
            try {
                val connection = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "Ladybird-Android")
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name")
                val page = json.optString("html_url", RELEASES_PAGE)
                val current = appContext.packageManager
                    .getPackageInfo(appContext.packageName, 0).versionName ?: "0"
                if (tag.isNotEmpty() && isNewer(tag.removePrefix("v"), current)) {
                    notifyUpdate(appContext, tag, page)
                    onResult?.invoke(Result.UPDATE_FOUND)
                } else {
                    onResult?.invoke(Result.UP_TO_DATE)
                }
            } catch (e: Exception) {
                onResult?.invoke(Result.FAILED)
            }
        }
    }

    /** Dotted-numeric version comparison ("0.10.0" > "0.9.9"). */
    private fun isNewer(latest: String, current: String): Boolean {
        val latestParts = latest.split(".").map { it.toIntOrNull() ?: 0 }
        val currentParts = current.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(latestParts.size, currentParts.size)) {
            val l = latestParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun notifyUpdate(context: Context, tag: String, page: String) {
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
                CHANNEL_ID, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        val openPage = PendingIntent.getActivity(
            context,
            0,
            Intent(Intent.ACTION_VIEW, Uri.parse(page)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.update_available))
            .setContentText(context.getString(R.string.update_released, tag))
            .setContentIntent(openPage)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
