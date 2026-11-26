// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.chroots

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
                    p.destroy()
                    Result(124, out.await(), err.await() + "\n(timed out)")
                } else {
                    Result(p.exitValue(), out.await(), err.await())
                }
            }
        } catch (e: Exception) {
            Result(127, "", e.message ?: e.toString())
        }
    }

    /** True if su works and gives uid 0. */
    suspend fun available(): Boolean = run("id -u", 20).let { it.ok && it.out.trim() == "0" }
}
