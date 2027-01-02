// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.Looper
import android.os.Process.myPid
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.froggerpro.browser.core.Torrc

/** Our own Tor. It runs as long as the app does and is started again when it stops by itself. */
internal class TorProcess private constructor(private val ctx: Context) {
    /** Start progress of Tor, 0 to 100. */
    var percent by mutableIntStateOf(0)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    /** Gets the port once Tor is connected, and null the moment it is not usable any more. Called on the main thread. */
    var onPort: (Int?) -> Unit = {}
        set(value) { field = value; value(port) }
    private var port: Int? = null

    private val main = Handler(Looper.getMainLooper())
    private val lock = Object()
    private var round = 0
    private var process: Process? = null
    // Socket paths have to be short, so the folder sits right in the app's data.
    private val dir = File(ctx.noBackupFilesDir, "e")

    fun start(bridges: List<String>) {
        val mine = synchronized(lock) { stopLocked(); round }
        show(mine, 0, null, null)
        thread(name = "tor", isDaemon = true) {
            var wait = 1_000L
            while (current(mine)) {
                val began = System.nanoTime()
                val error = runCatching { run(mine, bridges) }.exceptionOrNull()
                if (!current(mine)) break
                // The folder may still belong to a Tor that is just ending, so the first failures say nothing.
                val failedFast = System.nanoTime() - began < 20_000_000_000L
                wait = if (failedFast) (wait * 2).coerceAtMost(30_000) else 1_000
                show(mine, 0, null, if (wait > 4_000) "Tor does not start: ${error?.message ?: "no reason given"}" else null)
                synchronized(lock) { if (round == mine) lock.wait(wait) }
            }
        }
    }

    fun stop() {
        val mine = synchronized(lock) { stopLocked(); round }
        show(mine, 0, null, null)
    }

    private fun stopLocked() {
        round++
        process?.destroy()
        process = null
        lock.notifyAll()
    }

    /** New paths through Tor for everything opened from now on. */
    fun newIdentity() { thread { runCatching { ask("SIGNAL NEWNYM") } } }

    private fun current(mine: Int) = synchronized(lock) { round == mine }

    private fun show(mine: Int, percent: Int, port: Int?, problem: String?) {
        main.post {
            if (!current(mine)) return@post
            this.percent = percent
            this.problem = problem
            if (port != this.port) { this.port = port; onPort(port) }
        }
    }

    private fun run(mine: Int, bridges: List<String>) {
        File(dir, "data").mkdirs()
        val rc = Torrc.write(dir.path, bridges, if (bridges.isEmpty()) null else program("obfs4")) + "__OwningControllerProcess ${myPid()}\n"
        val none = File(dir, "none").apply { writeText("") }
        val p = ProcessBuilder(program("tor"), "--defaults-torrc", none.path, "-f", "-").directory(dir).redirectErrorStream(true).apply {
            environment().run { clear(); put("HOME", dir.path); put("TMPDIR", dir.path) }
        }.start()
        synchronized(lock) { if (round == mine) process = p else p.destroy() }
        var last: String? = null
        try {
            p.outputStream.use { it.write(rc.toByteArray()) }
            p.inputStream.bufferedReader().forEachLine { line ->
                if ("[err]" in line) last = line.substringAfter("[err] ")
                Torrc.progress(line)?.let { done ->
                    if (done < 100) show(mine, done, null, null)
                    else show(mine, 100, Torrc.port(ask("GETINFO net/listeners/socks")) ?: throw IOException("no port"), null)
                }
            }
        } finally {
            // Its port is free for any other app from now on.
            show(mine, 0, null, null)
            p.destroy()
            if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
        }
        throw IOException(last ?: "it stopped")
    }

    /** One question to Tor over its private socket; returns the first line of the answer. */
    private fun ask(question: String): String = LocalSocket().use { s ->
        s.connect(LocalSocketAddress(File(dir, "c").path, LocalSocketAddress.Namespace.FILESYSTEM))
        s.soTimeout = 5_000
        val answers = s.inputStream.bufferedReader()
        fun say(line: String): String {
            s.outputStream.run { write("$line\r\n".toByteArray()); flush() }
            return answers.readLine()?.takeIf { it.startsWith("250") } ?: throw IOException("Tor did not answer")
        }
        say("AUTHENTICATE")
        say(question)
    }

    /** On other phones the programs come unpacked from the APK, on our system they are part of it. */
    private fun program(name: String): String =
        File(ctx.applicationInfo.nativeLibraryDir, "lib$name.so").takeIf { it.exists() }?.path ?: "/system_ext/bin/kaeru-veil/$name"

    companion object {
        private var one: TorProcess? = null
        /** One per app, because two would fight over the same folder. */
        fun of(ctx: Context) = one ?: TorProcess(ctx.applicationContext).also { one = it }
    }
}
