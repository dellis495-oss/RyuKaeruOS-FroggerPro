// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import java.util.concurrent.TimeUnit

/**
 * One root-shell helper for every Kaeru app: quoting, bounded output, timeouts and stdin for
 * secrets. Blocking: call it from Dispatchers.IO.
 */
object KaeruRoot {
    const val EXIT_TIMEOUT = 124
    const val EXIT_NO_ROOT = 127

    data class Out(val code: Int, val text: String) {
        val ok: Boolean get() = code == 0
    }

    /** Single-quotes [s] for /system/bin/sh. */
    fun q(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Runs [cmd] with `su -c`. [initNamespace] runs it in init's mount namespace (sees every
     * mount, not just the app's view). [stdin] is written then closed, so secrets never appear
     * in argv or /proc/<pid>/cmdline. Output (stdout and stderr merged) is capped at [maxOut]
     * characters. Returns [EXIT_TIMEOUT] on timeout and [EXIT_NO_ROOT] when su cannot start.
     */
    fun exec(
        cmd: String,
        timeoutSec: Long = 20,
        stdin: String? = null,
        initNamespace: Boolean = false,
        maxOut: Int = 1 shl 20,
        // Reader thread callback. Never forward output beyond the same cap as Out.text.
        onChunk: ((String) -> Unit)? = null,
    ): Out {
        val script = if (initNamespace) "nsenter -t 1 -m -- /system/bin/sh -c " + q(cmd) else cmd
        val p = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (e: Exception) {
            return Out(EXIT_NO_ROOT, e.message ?: "no root")
        }
        if (stdin == null) {
            runCatching { p.outputStream.close() }
        } else {
            Thread {
                runCatching {
                    p.outputStream.use { it.write((stdin + "\n").toByteArray(Charsets.UTF_8)) }
                }
            }.apply { isDaemon = true; start() }
        }
        val buf = StringBuilder()
        val reader = Thread {
            runCatching {
                p.inputStream.bufferedReader().use { r ->
                    val chunk = CharArray(4096)
                    while (true) {
                        val n = r.read(chunk)
                        if (n <= 0) break
                        val accepted = synchronized(buf) {
                            val count = minOf(n, (maxOut - buf.length).coerceAtLeast(0))
                            buf.append(chunk, 0, count)
                            count
                        }
                        if (accepted > 0 && onChunk != null) {
                            runCatching { onChunk(String(chunk, 0, accepted)) }
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val finished = try {
            p.waitFor(timeoutSec, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            p.destroyForcibly(); Thread.currentThread().interrupt(); false
        }
        if (!finished) {
            p.destroyForcibly()
            reader.join(500)
            val text = synchronized(buf) { buf.toString() }.trim()
            return Out(EXIT_TIMEOUT, (text + "\nTimed out").trim())
        }
        reader.join(1000)
        return Out(p.exitValue(), synchronized(buf) { buf.toString() }.trim())
    }
}
