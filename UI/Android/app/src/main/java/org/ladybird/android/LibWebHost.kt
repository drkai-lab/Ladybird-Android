/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Handler
import android.os.LocaleList
import android.os.Looper
import android.system.Os
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.concurrent.thread

/**
 * The app side of the live LibWeb view (stage 2).
 *
 * Starts ladybird-viewhost — the native host process that sits between
 * this app and the Ladybird Hub — and speaks its control channel:
 * newline-delimited JSON over an abstract-namespace local socket. The
 * host creates one shared memory buffer with three frame slots and
 * passes its file descriptor over the channel; every presented frame
 * then arrives as a small message saying which slot holds it, and the
 * pixels are read straight out of the shared buffer. No JNI anywhere
 * in the frame path.
 *
 * The host process is spawned exactly like the stage-1 engine runs:
 * from the native library directory, with the same home directories
 * and environment (see EngineRunner).
 *
 * Listener callbacks arrive on the main thread.
 */
class LibWebHost(private val context: Context, private val listener: Listener) {

    interface Listener {
        /** A new frame waits in [slot]; read it with [readFrameBitmap]. */
        fun onFrame(slot: Int)
        fun onState(url: String, title: String, loading: Boolean, canGoBack: Boolean, canGoForward: Boolean)
        fun onNewView(viewId: Long)
        fun onOpenNewTab(url: String)
        fun onPageCrashed()
        fun onViewClosed(viewId: Long)
        fun onHubDied()
    }

    companion object {
        private const val TAG = "LibWebHost"

        fun isBundled(context: Context): Boolean =
            File(context.applicationInfo.nativeLibraryDir, "libladybird-viewhost.so").exists()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sendLock = Any()
    private val frameLock = Any()

    @Volatile private var process: Process? = null
    @Volatile private var serverSocket: LocalServerSocket? = null
    @Volatile private var socket: LocalSocket? = null
    @Volatile private var closed = false

    // The shared frame buffer, adopted from the host's "frames" message.
    private var frameFd: FileDescriptor? = null
    private var frameSlots = 0
    private var frameWidth = 0
    private var frameHeight = 0
    private var frameStride = 0
    private var frameBuffer: ByteArray? = null
    private var frameBitmap: Bitmap? = null

    private val pendingFds = ArrayDeque<FileDescriptor>()

    fun start(url: String, width: Int, height: Int, density: Float) {
        if (process != null) return
        // The name is ours alone: the host connects to exactly this.
        val socketName = "ladybird-viewhost-" + UUID.randomUUID().toString()
        val server = LocalServerSocket(socketName)
        serverSocket = server
        thread(name = "LibWebHost-accept") {
            try {
                val accepted = server.accept()
                socket = accepted
                readLoop(accepted.inputStream)
            } catch (e: IOException) {
                if (!closed) Log.w(TAG, "control channel failed", e)
            }
        }

        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val farm = EngineRunner.linkFarm(context)
        val home = File(context.filesDir, "engine-home")
        val cache = File(home, "cache").apply { mkdirs() }
        val config = File(home, "config").apply { mkdirs() }
        val data = File(home, "data").apply { mkdirs() }
        val runtime = File(home, "runtime").apply { mkdirs() }
        val tmp = File(home, "tmp").apply { mkdirs() }
        val ca = EngineRunner.ensureCaBundle(context, farm)
        val logFile = File(context.cacheDir, "libweb-host.log")

        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val builder = ProcessBuilder(
            File(nativeDir, "libladybird-viewhost.so").absolutePath,
            "--control-socket=$socketName",
            "--url=$url",
            "--width=$width",
            "--height=$height",
            "--dpr=$density",
            "--languages=${preferredLanguages()}",
            "--color-scheme=${if (night == Configuration.UI_MODE_NIGHT_YES) "dark" else "light"}"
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
        env["FONTCONFIG_FILE"] = EngineRunner.ensureFontConfig(context, home).absolutePath
        // The engine processes' stderr is not reaching the log file on
        // Android, so diagnostic markers are appended to it directly
        // by the engine, through this path.
        env["LADYBIRD_INPUT_DEBUG_LOG"] = logFile.absolutePath
        env["PATH"] = farm.absolutePath + ":" + (env["PATH"] ?: "")
        env["RUST_BACKTRACE"] = "1"
        process = builder.start()
    }

    /** Where the view host's output (and the engine processes' output,
     *  which inherits it) is written. Shared with the user from the
     *  LibWeb screen when a page crashes, so the failure can be reported
     *  without a debugger connection. */
    fun hostLogFile(): File = File(context.cacheDir, "libweb-host.log")

    fun close() {
        closed = true
        send(JSONObject().put("cmd", "quit"))
        try { socket?.close() } catch (_: IOException) {}
        try { serverSocket?.close() } catch (_: IOException) {}
        process?.destroy()
        process = null
        synchronized(frameLock) {
            frameFd?.let { try { Os.close(it) } catch (_: Exception) {} }
            frameFd = null
        }
    }

    // --- Commands -----------------------------------------------------

    fun load(url: String) = send(JSONObject().put("cmd", "load").put("url", url))
    fun goBack() = send(JSONObject().put("cmd", "back"))
    fun goForward() = send(JSONObject().put("cmd", "forward"))
    fun reload() = send(JSONObject().put("cmd", "reload"))
    fun stop() = send(JSONObject().put("cmd", "stop"))
    fun newView(url: String) = send(JSONObject().put("cmd", "new_view").put("url", url))

    fun resize(width: Int, height: Int, density: Float) = send(
        JSONObject().put("cmd", "resize").put("w", width).put("h", height).put("dpr", density.toDouble())
    )

    fun setVisible(visible: Boolean) = send(JSONObject().put("cmd", "set_visible").put("visible", visible))

    fun touch(action: String, x: Int, y: Int) = send(
        JSONObject().put("cmd", "touch").put("action", action).put("x", x).put("y", y)
    )

    /** A scroll gesture: deltas are wheel deltas, positive y scrolls down. */
    fun scroll(x: Int, y: Int, deltaX: Double, deltaY: Double) = send(
        JSONObject().put("cmd", "scroll").put("x", x).put("y", y).put("dx", deltaX).put("dy", deltaY)
    )

    fun pinch(x: Int, y: Int, scaleDelta: Double, continues: Boolean) = send(
        JSONObject().put("cmd", "pinch").put("x", x).put("y", y)
            .put("scale_delta", scaleDelta).put("continues", continues)
    )

    fun commitText(text: String) = send(JSONObject().put("cmd", "commit_text").put("text", text))

    private fun send(message: JSONObject) {
        // Diagnostic mirror (kept while input on the live view is being
        // brought up): every command is also appended to the host log,
        // so a log the user shares shows whether a command left the app
        // at all, and with what in it.
        try {
            hostLogFile().appendText("app: $message\n")
        } catch (_: Exception) {
        }
        val target = socket ?: return
        val bytes = (message.toString() + "\n").toByteArray(Charsets.UTF_8)
        synchronized(sendLock) {
            try {
                target.outputStream.write(bytes)
                target.outputStream.flush()
            } catch (e: IOException) {
                Log.w(TAG, "could not send command", e)
            }
        }
    }

    // --- Frames ---------------------------------------------------------

    /**
     * Copies slot [slot] of the shared buffer into the frame bitmap and
     * returns it. The same bitmap is reused for every frame, so callers
     * should display it and invalidate, not hold onto it.
     */
    fun readFrameBitmap(slot: Int): Bitmap? {
        synchronized(frameLock) {
            val fd = frameFd ?: return null
            val buffer = frameBuffer ?: return null
            val bitmap = frameBitmap ?: return null
            if (slot < 0 || slot >= frameSlots) return null
            val byteCount = frameStride * frameHeight
            var read = 0
            val offset = slot.toLong() * byteCount
            try {
                while (read < byteCount) {
                    val count = Os.pread(fd, buffer, read, byteCount - read, offset + read)
                    if (count <= 0) return null
                    read += count
                }
            } catch (e: Exception) {
                Log.w(TAG, "could not read frame slot", e)
                return null
            }
            bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(buffer))
            return bitmap
        }
    }

    // --- Control channel ------------------------------------------------

    private fun readLoop(input: InputStream) {
        val chunk = ByteArray(16384)
        var buffered = ByteArray(0)
        while (!closed) {
            val count = try {
                input.read(chunk)
            } catch (e: IOException) {
                -1
            }
            if (count < 0) break
            // File descriptors sent with the data wait here; the "frames"
            // message that belongs to one is in the bytes just read.
            socket?.ancillaryFileDescriptors?.let { descriptors ->
                synchronized(pendingFds) { descriptors.forEach { pendingFds.addLast(it) } }
            }
            buffered += chunk.copyOf(count)
            while (true) {
                val newline = buffered.indexOf('\n'.code.toByte())
                if (newline < 0) break
                val line = String(buffered, 0, newline, Charsets.UTF_8)
                buffered = buffered.copyOfRange(newline + 1, buffered.size)
                if (line.isNotEmpty()) handleMessage(line)
            }
        }
    }

    private fun handleMessage(line: String) {
        val message = try {
            JSONObject(line)
        } catch (e: Exception) {
            Log.w(TAG, "ignoring malformed host message: $line")
            return
        }
        when (message.optString("event")) {
            "frames" -> adoptFrameBuffer(message)
            "frame" -> {
                val slot = message.optInt("slot", -1)
                mainHandler.post { listener.onFrame(slot) }
            }
            "state" -> mainHandler.post {
                listener.onState(
                    message.optString("url"),
                    message.optString("title"),
                    message.optBoolean("loading"),
                    message.optBoolean("back"),
                    message.optBoolean("forward")
                )
            }
            "new_view" -> mainHandler.post { listener.onNewView(message.optLong("view")) }
            "open_tab" -> mainHandler.post { listener.onOpenNewTab(message.optString("url")) }
            "crashed" -> mainHandler.post { listener.onPageCrashed() }
            "view_closed" -> mainHandler.post { listener.onViewClosed(message.optLong("view")) }
            "hub_died" -> mainHandler.post { listener.onHubDied() }
        }
    }

    private fun adoptFrameBuffer(message: JSONObject) {
        val fd = synchronized(pendingFds) {
            if (pendingFds.isEmpty()) null else pendingFds.removeFirst()
        }
        if (fd == null) {
            Log.w(TAG, "frames message arrived without its file descriptor")
            return
        }
        synchronized(frameLock) {
            frameFd?.let { try { Os.close(it) } catch (_: Exception) {} }
            frameFd = fd
            frameSlots = message.optInt("slots", 0)
            frameWidth = message.optInt("w", 0)
            frameHeight = message.optInt("h", 0)
            frameStride = message.optInt("stride", 0)
            frameBuffer = ByteArray(frameStride * frameHeight)
            if (frameWidth > 0 && frameHeight > 0) {
                // Not recycled: the previous bitmap may still be on screen
                // until the next frame replaces it.
                frameBitmap = Bitmap.createBitmap(frameWidth, frameHeight, Bitmap.Config.ARGB_8888)
            }
        }
    }

    private fun preferredLanguages(): String {
        val tags = mutableListOf<String>()
        val locales = LocaleList.getDefault()
        for (i in 0 until locales.size()) {
            tags += locales.get(i).toLanguageTag()
        }
        return tags.joinToString(",")
    }
}
