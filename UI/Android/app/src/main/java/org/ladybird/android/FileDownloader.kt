/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * File downloads without reinventing a download manager.
 *
 * GeckoView hands responses it cannot display to the app as a stream
 * (ContentDelegate.onExternalResponse), so the only code here is the
 * unavoidable glue: copy that stream into the public Downloads
 * folder (via MediaStore on API 29+, the app-specific downloads dir
 * below that). Everything else is the platform's own machinery:
 * the finished file is registered with
 * [DownloadManager.addCompletedDownload], which lists it in the
 * system Downloads UI and posts the system's completion
 * notification. The app's menu opens that same system UI
 * (DownloadManager.ACTION_VIEW_DOWNLOADS) instead of shipping a
 * home-grown file manager.
 */
object FileDownloader {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun download(context: Context, response: WebResponse) {
        val appContext = context.applicationContext
        val filename = resolveFilename(response)
        val mime = header(response, "Content-Type")
            ?.substringBefore(";")?.trim()?.takeIf { it.isNotEmpty() }
            ?: MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(filename.substringAfterLast('.', ""))
            ?: "application/octet-stream"
        val body = response.body
        if (body == null) {
            toast(appContext, appContext.getString(R.string.download_cannot))
            return
        }
        toast(appContext, appContext.getString(R.string.download_started, filename))
        executor.execute {
            try {
                val (path, length) = save(appContext, body, filename, mime)
                val manager =
                    appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.addCompletedDownload(
                    filename, "LadyBird−KAI", true, mime, path, length, true
                )
                toast(appContext, appContext.getString(R.string.download_done, filename))
            } catch (e: Exception) {
                toast(appContext, appContext.getString(R.string.download_failed_plain))
            } finally {
                try {
                    body.close()
                } catch (e: Exception) {
                    // Already closed by the copy loop.
                }
            }
        }
    }

    /** Streams [body] into Downloads; returns (absolute path, bytes). */
    private fun save(
        context: Context,
        body: InputStream,
        filename: String,
        mime: String
    ): Pair<String, Long> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore insert failed")
            var total = 0L
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = body.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }
                } ?: throw IllegalStateException("MediaStore open failed")
                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            val path = File(
                Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                ),
                filename
            ).absolutePath
            return path to total
        }
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: context.filesDir
        val file = File(dir, filename)
        var total = 0L
        file.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = body.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                total += read
            }
        }
        return file.absolutePath to total
    }

    private fun header(response: WebResponse, name: String): String? =
        response.headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun resolveFilename(response: WebResponse): String {
        val disposition = header(response, "Content-Disposition")
        if (disposition != null) {
            // RFC 5987 form first: filename*=UTF-8''name%20here
            val star = Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""")
                .find(disposition)?.groupValues?.get(1)
            if (star != null) {
                return sanitize(urlDecode(star.trim().trim('"')))
            }
            val plain = Regex("""filename\s*=\s*"?([^";]+)"?""")
                .find(disposition)?.groupValues?.get(1)
            if (plain != null) {
                return sanitize(urlDecode(plain.trim()))
            }
        }
        val fromUrl = Uri.parse(response.uri).lastPathSegment
        if (!fromUrl.isNullOrBlank()) {
            return sanitize(urlDecode(fromUrl))
        }
        return "download.bin"
    }

    private fun urlDecode(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (e: Exception) {
        value
    }

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim()
        return cleaned.ifEmpty { "download.bin" }
    }

    private fun toast(context: Context, message: String) {
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
}
