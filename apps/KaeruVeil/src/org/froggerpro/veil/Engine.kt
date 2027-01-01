// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONObject

/** Runs the engine and hands it the tunnel. onEvent and onExit are called from the engine's own thread. */
class Engine private constructor(private val process: Process) {
    @Volatile private var stopped = false
    val alive get() = process.isAlive

    @Synchronized
    fun send(line: String) {
        try {
            process.outputStream.write((line + "\n").toByteArray())
            process.outputStream.flush()
        } catch (_: IOException) {
            // It has just ended; onExit takes care of that.
        }
    }

    /** Closing its input tells the engine to stop Tor and then itself. */
    fun stop() {
        stopped = true
        runCatching { process.outputStream.close() }
        if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    companion object {
        /** On other phones the programs come unpacked from the APK, on our system they are part of it. */
        fun program(ctx: Context, name: String): String =
            File(ctx.applicationInfo.nativeLibraryDir, "lib$name.so").takeIf { it.exists() }?.path
                ?: "/system_ext/bin/kaeru-veil/$name"

        /** Blocks until the engine has the tunnel. */
        fun start(ctx: Context, tunnel: ParcelFileDescriptor, onEvent: (JSONObject) -> Unit, onExit: () -> Unit): Engine {
            // Socket paths have to be short, so the folder sits right in the app's data.
            val dir = File(ctx.noBackupFilesDir, "e").apply { mkdirs() }
            val process = ProcessBuilder(program(ctx, "veil"), "run", dir.path, program(ctx, "tor"))
                .redirectError(File("/dev/null")).start()
            val engine = Engine(process)
            // The service waits for this, so an engine that hangs must not hang Off as well.
            val started = CountDownLatch(1)
            thread(name = "veil-start", isDaemon = true) { if (!started.await(10, TimeUnit.SECONDS)) process.destroyForcibly() }
            val out = process.inputStream.bufferedReader()
            try {
                val first = JSONObject(out.readLine() ?: throw IOException("The engine did not start."))
                if (first.optString("event") != "ready") throw IOException(first.optString("message"))
                LocalSocket().use { s ->
                    s.connect(LocalSocketAddress(File(dir, "t").path, LocalSocketAddress.Namespace.FILESYSTEM))
                    s.setFileDescriptorsForSend(arrayOf(tunnel.fileDescriptor))
                    s.outputStream.write(1)
                    s.outputStream.flush()
                }
            } catch (e: Exception) {
                process.destroyForcibly()
                throw IOException(e)
            } finally {
                started.countDown()
            }
            thread(name = "veil-events", isDaemon = true) {
                runCatching { out.forEachLine { line -> runCatching { JSONObject(line) }.getOrNull()?.let(onEvent) } }
                process.waitFor()
                if (!engine.stopped) onExit()
            }
            return engine
        }
    }
}
