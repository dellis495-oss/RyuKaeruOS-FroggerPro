// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.echo

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.LocalServerSocket
import android.os.Process.myPid
import android.system.Os
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.froggerpro.echo.core.Base32

/**
 * Our own Tor with our secret address. Everything between it and us goes through sockets in a private folder,
 * so no other app can listen in or take its place.
 */
internal class Tor(private val ctx: Context, private val onState: () -> Unit, private val onCall: (LocalSocket) -> Unit) {
    /** 0 to 100. */
    @Volatile var percent = 0; private set
    @Volatile var problem: String? = null; private set
    /** Our address without ".onion". Tor makes it on the first start. */
    @Volatile var host: String? = null; private set

    private val dir = File(ctx.noBackupFilesDir, "e")
    private val doors = File(dir, "h/authorized_clients")
    private val lock = Object()
    private var process: Process? = null
    private var server: LocalSocket? = null
    private var round = 0
    @Volatile private var doorsOfOthers: () -> Map<String, ByteArray> = { emptyMap() }

    private fun place(name: String) = LocalSocketAddress(File(dir, name).path, LocalSocketAddress.Namespace.FILESYSTEM)
    private fun current(mine: Int) = synchronized(lock) { round == mine }

    fun prepare() {
        for (d in listOf(dir, File(dir, "h"), doors)) { d.mkdirs(); Os.chmod(d.path, 448 /* only we */) }
        host = runCatching { File(dir, "h/hostname").readText().trim().removeSuffix(".onion") }.getOrNull()?.takeIf { it.length == 56 }
        // Without a single entry Tor would show our address to everyone who knows it, so there is always one that fits nobody.
        if (!File(doors, "nobody.auth").exists()) allow("nobody", newDoor().second)
    }

    /** [opened] gives the doors of the others: address to key. */
    fun start(opened: () -> Map<String, ByteArray>) {
        doorsOfOthers = opened
        val mine = synchronized(lock) { stopLocked(); round }
        show(mine, 0, null)
        thread(name = "tor") {
            var wait = 1_000L
            while (current(mine)) {
                val began = System.nanoTime()
                val error = runCatching { run(mine, opened) }.exceptionOrNull()
                if (!current(mine)) break
                val failedFast = System.nanoTime() - began < 20_000_000_000L
                wait = if (failedFast) (wait * 2).coerceAtMost(60_000) else 1_000
                show(mine, 0, if (wait > 4_000) "Tor does not start: ${error?.message ?: "no reason given"}" else null)
                synchronized(lock) { if (round == mine) lock.wait(wait) }
            }
        }
    }

    fun stop() { val mine = synchronized(lock) { stopLocked(); round }; show(mine, 0, null) }

    private fun stopLocked() {
        round++
        process?.destroy(); process = null
        server?.let { s -> runCatching { Os.shutdown(s.fileDescriptor, android.system.OsConstants.SHUT_RDWR) }; runCatching { s.close() } }; server = null
        lock.notifyAll()
    }

    private fun show(mine: Int, percent: Int, problem: String?) {
        if (!current(mine)) return
        this.percent = percent; this.problem = problem
        onState()
    }

    private fun run(mine: Int, opened: () -> Map<String, ByteArray>) {
        prepare()
        listOf("l", "s", "c").forEach { File(dir, it).delete() }
        // We have to listen before Tor can send us anyone.
        val s = LocalSocket().apply { bind(place("l")) }
        val listener = LocalServerSocket(s.fileDescriptor)
        synchronized(lock) { if (round == mine) server = s else { s.close(); return } }
        thread(name = "calls") { runCatching { while (current(mine)) onCall(listener.accept()) } }
        val rc = File(dir, "rc")
        rc.writeText("DataDirectory \"$dir/data\"\nControlSocket \"$dir/c\"\nSocksPort unix:\"$dir/s\"\nHiddenServiceDir \"$dir/h\"\n" +
            "HiddenServicePort 1 unix:\"$dir/l\"\nHiddenServiceMaxStreams 8\nHiddenServiceMaxStreamsCloseCircuit 1\n" +
            "ClientOnly 1\nSocksTimeout 45\nAvoidDiskWrites 1\nSafeLogging 1\nLog notice stdout\n__OwningControllerProcess ${myPid()}\n")
        val none = File(dir, "none").apply { writeText("") }
        val p = ProcessBuilder(program(), "--defaults-torrc", none.path, "-f", rc.path).directory(dir).redirectErrorStream(true).apply {
            environment().run { clear(); put("HOME", dir.path); put("TMPDIR", dir.path) }
        }.start()
        synchronized(lock) { if (round == mine) process = p else p.destroy() }
        var last: String? = null
        try {
            p.outputStream.close()
            p.inputStream.bufferedReader().forEachLine { line ->
                if ("[err]" in line) last = line.substringAfter("[err] ")
                Regex("Bootstrapped (\\d{1,3})%").find(line)?.groupValues?.get(1)?.toInt()?.let { done ->
                    // Trouble with our own storage is no reason to stop Tor.
                    val trouble = if (done < 100) null else runCatching { prepare(); opened().forEach { (h, k) -> open(h, k) } }.exceptionOrNull()
                    show(mine, done, trouble?.let { "Your contacts can't be opened: ${it.message}" })
                }
            }
        } finally {
            show(mine, 0, null)
            p.destroy()
            if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
            synchronized(lock) { if (server === s) server = null }
            runCatching { Os.shutdown(s.fileDescriptor, android.system.OsConstants.SHUT_RDWR) }; runCatching { s.close() }
        }
        throw IOException(last ?: "it stopped")
    }

    private fun ask(question: String): String = LocalSocket().use { s ->
        s.connect(place("c"))
        s.soTimeout = 5_000
        val answers = s.inputStream.bufferedReader()
        fun say(line: String): String {
            s.outputStream.run { write("$line\r\n".toByteArray()); flush() }
            return answers.readLine()?.takeIf { it.startsWith("25") } ?: throw IOException("Tor did not answer")
        }
        say("AUTHENTICATE"); say(question)
    }

    // ---- who may see us, and whom we can see ----

    private fun allow(name: String, door: String) = File(doors, "$name.auth").writeText("descriptor:x25519:$door\n")
    /** Lets the owner of this key find our phone. */
    fun letIn(name: String, door: String) { allow(name, door); reload() }
    fun shutOut(name: String) { File(doors, "$name.auth").delete(); reload() }
    private fun reload() { if (percent > 0) runCatching { ask("SIGNAL RELOAD") } }
    fun open(host: String, door: ByteArray) { runCatching { ask("ONION_CLIENT_AUTH_ADD $host x25519:${Base64.getEncoder().encodeToString(door)}") } }
    /** Forgets where the others were. After a restart of theirs Tor would stay with the old places for up to 15 minutes. */
    fun lookAgain() {
        runCatching { ask("SIGNAL NEWNYM") }
        // Tor forgets their keys with it.
        runCatching { doorsOfOthers().forEach { (h, k) -> open(h, k) } }
    }
    fun forget(host: String) { runCatching { ask("ONION_CLIENT_AUTH_REMOVE $host") } }

    /** A new key for one person: theirs to keep, and the part that Tor needs here. */
    fun newDoor(): Pair<ByteArray, String> {
        val pair = KeyPairGenerator.getInstance("XDH").generateKeyPair()
        // Both forms end with the 32 bytes of the key itself.
        return pair.private.encoded.takeLast(32).toByteArray() to Base32.encode(pair.public.encoded.takeLast(32).toByteArray()).uppercase()
    }

    /** A line to another phone. Takes a while and often fails, because the other one may be off. */
    fun call(host: String, dialing: (LocalSocket) -> Unit): LocalSocket {
        val s = LocalSocket()
        try {
            s.connect(place("s"))
            dialing(s)
            s.soTimeout = 120_000
            val d = DataInputStream(s.inputStream)
            s.outputStream.write(byteArrayOf(5, 1, 0))
            if (d.readUnsignedByte() != 5 || d.readUnsignedByte() != 0) throw IOException("Tor refused")
            val name = "$host.onion".toByteArray()
            s.outputStream.write(byteArrayOf(5, 1, 0, 3, name.size.toByte()) + name + byteArrayOf(0, 1))
            d.readUnsignedByte()
            val code = d.readUnsignedByte()
            if (code != 0) throw IOException("not reachable ($code)")
            d.readUnsignedByte()
            d.readFully(ByteArray(2 + when (d.readUnsignedByte()) { 1 -> 4; 4 -> 16; 3 -> d.readUnsignedByte(); else -> throw IOException("Tor refused") }))
            return s
        } catch (e: Exception) { s.close(); throw e }
    }

    fun erase() { stop(); dir.deleteRecursively(); host = null }

    private fun program() = File(ctx.applicationInfo.nativeLibraryDir, "libtor.so").takeIf { it.exists() }?.path ?: "/system_ext/bin/kaeru-veil/tor"
}
