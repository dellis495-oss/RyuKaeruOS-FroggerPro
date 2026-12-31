// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/** Runs root shell commands through su (KernelSU), always in init's mount namespace. */
object Root {
    data class Result(val code: Int, val out: String, val err: String) {
        val ok get() = code == 0
    }

    /** Single-quote a string for /system/bin/sh. */
    fun q(s: String): String = org.froggerpro.common.KaeruRoot.q(s)

    /**
     * su may give apps a private mount namespace; chroot mounts made or checked there would
     * be invisible to everything else, so every command runs inside init's namespace.
     */
    fun global(cmd: String): String = "nsenter -t 1 -m -- /system/bin/sh -c " + q(cmd)

    /**
     * Run [cmd] as root. [stdin], if given, is written to the command's standard input, so secrets
     * (PINs, passwords) never appear in the su command line, which /proc exposes.
     */
    suspend fun run(cmd: String, timeoutSec: Long = 900, stdin: String? = null): Result =
        runProcess(ProcessBuilder("su", "-c", global(cmd)), timeoutSec, stdin)

    internal suspend fun runProcess(builder: ProcessBuilder, timeoutSec: Long, stdin: String? = null): Result =
        withContext(Dispatchers.IO) {
            try {
                val process = builder.start()
                try {
                    if (stdin == null) {
                        process.outputStream.close()
                    } else {
                        // Feed input concurrently so the command can write output before reading input.
                        Thread {
                            runCatching { process.outputStream.use { it.write(stdin.toByteArray()) } }
                        }.apply { isDaemon = true; start() }
                    }

                    val stdout = ByteArrayOutputStream()
                    val stderr = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    val started = System.nanoTime()
                    val timeout = TimeUnit.SECONDS.toNanos(timeoutSec)
                    var exitCode: Int? = null
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (exitCode == null && !process.isAlive) exitCode = process.exitValue()
                        val outCount = drainAvailable(process.inputStream, stdout, buffer)
                        val errCount = drainAvailable(process.errorStream, stderr, buffer)
                        val drained = outCount + errCount
                        if (exitCode != null && drained == 0) break
                        if (System.nanoTime() - started >= timeout) break
                        if (drained == 0) delay(10)
                    }
                    val out = stdout.toString(Charsets.UTF_8.name())
                    val err = stderr.toString(Charsets.UTF_8.name())
                    if (exitCode == null) Result(124, out, err + "\n(timed out)")
                    else Result(exitCode, out, err)
                } finally {
                    if (process.isAlive) process.destroyForcibly()
                    runCatching { process.inputStream.close() }
                    runCatching { process.errorStream.close() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result(127, "", e.message ?: e.toString())
            }
        }

    private const val MAX_CAPTURE_BYTES = 2 * 1024 * 1024

    /** A child can inherit a pipe, so read only bytes already available; discard past cap to avoid OOM/deadlock. */
    private fun drainAvailable(input: InputStream, output: ByteArrayOutputStream, buffer: ByteArray): Int {
        val available = minOf(input.available(), buffer.size)
        if (available == 0) return 0
        val count = input.read(buffer, 0, available)
        if (count > 0) {
            val remaining = MAX_CAPTURE_BYTES - output.size()
            if (remaining > 0) output.write(buffer, 0, minOf(count, remaining))
        }
        return count.coerceAtLeast(0)
    }

    /**
     * Shell snippet that sets $[varName] to the path of the Kaeru tool [name], or exits 127.
     * The ROM ships tools in /system_ext/bin. /data/local/kaeru (root-only, 0700) is a fallback
     * for the standalone RyuHeart APK and dev pushes; release-hardened ROM builds
     * (ro.kaeru.release_hardened=1) never run anything from /data.
     */
    fun findTool(varName: String, name: String, localDirs: String = "/data/local/kaeru"): String =
        "$varName=''; _d='/system_ext/bin'; " +
            "[ \"$(getprop ro.kaeru.release_hardened)\" = 1 ] || _d=\"\$_d $localDirs\"; " +
            "for _p in \$_d; do [ -f \"\$_p/$name\" ] && { $varName=\"\$_p/$name\"; break; }; done; " +
            "[ -n \"\$$varName\" ] || { echo '$name not installed in /system_ext/bin'; exit 127; }; "

    @Volatile private var cachedAvailable: Boolean? = null

    /** True if su works and gives uid 0. Refreshes the cached availability flag. */
    suspend fun available(): Boolean =
        run("id -u", 20).let { it.ok && it.out.trim() == "0" }.also { cachedAvailable = it }

    /** Fast cached root check (false until [available] succeeds). */
    fun isRootCached(): Boolean = cachedAvailable == true

    /**
     * Run a privileged Android host shell command: uses root (`su`) when available, otherwise
     * Shizuku (`uid=2000` ADB shell) when connected & authorized.
     */
    suspend fun runHost(cmd: String, timeoutSec: Long = 60): Result {
        if (cachedAvailable == true) return run(cmd, timeoutSec)
        if (ShizukuBridge.currentBinder() != null) return ShizukuBridge.run(cmd, timeoutSec)
        if (cachedAvailable == null && available()) return run(cmd, timeoutSec)
        return Result(126, "", "Needs root, or App access under Home.")
    }

    /**
     * Run a read-only host command: prefers root, then Shizuku, then unprivileged local `/system/bin/sh`
     * (works for `getprop`, `getenforce`, `uname`, etc. on unrooted Android without Shizuku).
     */
    suspend fun runReadOnly(cmd: String, timeoutSec: Long = 30): Result {
        if (cachedAvailable == true) return run(cmd, timeoutSec)
        if (ShizukuBridge.currentBinder() != null) {
            val r = ShizukuBridge.run(cmd, timeoutSec)
            if (r.out.isNotBlank() || r.ok) return r
        }
        return ProotRuntime.runLocal(cmd, timeoutSec)
    }
}
