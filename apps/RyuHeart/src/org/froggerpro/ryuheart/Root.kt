// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Runs root shell commands through su (KernelSU), always in init's mount namespace. */
object Root {
    data class Result(val code: Int, val out: String, val err: String) {
        val ok get() = code == 0
    }

    /** Single-quote a string for /system/bin/sh. */
    fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * su may give apps a private mount namespace; chroot mounts made or checked there would
     * be invisible to everything else, so every command runs inside init's namespace.
     */
    fun global(cmd: String): String = "nsenter -t 1 -m -- /system/bin/sh -c " + q(cmd)

    suspend fun run(cmd: String, timeoutSec: Long = 900): Result = withContext(Dispatchers.IO) {
        try {
            val p = ProcessBuilder("su", "-c", global(cmd)).start()
            p.outputStream.close()
            coroutineScope {
                val out = async { p.inputStream.bufferedReader().readText() }
                val err = async { p.errorStream.bufferedReader().readText() }
                if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    Result(124, out.await(), err.await() + "\n(timed out)")
                } else {
                    Result(p.exitValue(), out.await(), err.await())
                }
            }
        } catch (e: Exception) {
            Result(127, "", e.message ?: e.toString())
        }
    }

    /**
     * Shell snippet that sets $[varName] to the path of the Kaeru tool [name], or exits 127.
     * The ROM ships tools in /system_ext/bin. /data/local/kaeru (root-only, 0700) is a fallback
     * for the standalone RyuHeart APK and dev pushes; release-hardened ROM builds
     * (ro.kaeru.release_hardened=1) never run anything from /data.
     */
    fun findTool(varName: String, name: String): String =
        "$varName=''; _d='/system_ext/bin'; " +
            "[ \"$(getprop ro.kaeru.release_hardened)\" = 1 ] || _d=\"\$_d /data/local/kaeru\"; " +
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
        return Result(126, "", "Requires Shizuku (authorize on Chroots tab) or root.")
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
