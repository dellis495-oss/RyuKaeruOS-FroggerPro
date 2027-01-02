// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Real receiver over rtl_tcp: the RTL2832U driver app, rtl_tcp in a chroot, or another computer.
package org.froggerpro.sdr.core

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

data class RadioAddress(val host: String, val port: Int) {
    /** Loopback needs no local network permission. */
    val onThisPhone: Boolean
        get() = host.equals("localhost", ignoreCase = true) || LOOPBACK.matches(host)

    override fun toString(): String = "$host:$port"

    companion object {
        const val DEFAULT_PORT = 1234
        private val LOOPBACK = Regex("""127(\.\d{1,3}){3}""")

        /** Reads `host` or `host:port`; null when it is not an address. */
        fun parse(text: String): RadioAddress? {
            val parts = text.trim().split(':')
            val host = parts[0]
            if (parts.size > 2 || host.isEmpty() || host.any { it.isWhitespace() || it == '/' }) return null
            val port = if (parts.size == 1) DEFAULT_PORT else parts[1].toIntOrNull() ?: return null
            return if (port in 1..65535) RadioAddress(host, port) else null
        }
    }
}

/**
 * A connection to an rtl_tcp server. A thread reads all samples and keeps only the newest block,
 * so a slow screen never falls behind the radio. Connecting and tuning block: keep them off the
 * main thread.
 */
class RtlTcpSource private constructor(private val socket: Socket, val header: RtlTcpHeader) : Closeable {
    private val lock = Any()
    private val writeLock = Any()
    private var block: ByteArray? = null
    private var skipUntilNanos = 0L

    /** Why the connection ended, or empty while it works. */
    @Volatile
    var error: String = ""
        private set

    @Volatile
    private var closed = false

    @Throws(IOException::class)
    fun tune(centerHz: Long, sampleRateHz: Int) {
        require(centerHz in 1..Int.MAX_VALUE.toLong()) { "Frequency out of range" }
        require(sampleRateHz > 0) { "Sample rate must be positive" }
        val cmds = SdrPresets.buildRtlTcpCmd(CMD_RATE, sampleRateHz) + SdrPresets.buildRtlTcpCmd(CMD_FREQ, centerHz.toInt())
        synchronized(writeLock) {
            socket.getOutputStream().write(cmds)
        }
        synchronized(lock) {
            // What is still on its way was received on the old frequency.
            skipUntilNanos = System.nanoTime() + SETTLE_NANOS
            block = null
        }
    }

    /** The newest samples, or null when nothing new has arrived since the last call. */
    fun latest(): Pair<FloatArray, FloatArray>? {
        val raw = synchronized(lock) { block.also { block = null } } ?: return null
        return SdrDsp.parseU8Iq(raw)
    }

    override fun close() {
        closed = true
        runCatching { socket.close() }
    }

    private fun read(input: InputStream) {
        try {
            while (!closed) {
                val next = readFully(input, BLOCK_BYTES)
                synchronized(lock) {
                    if (System.nanoTime() - skipUntilNanos >= 0) block = next
                }
            }
        } catch (_: SocketTimeoutException) {
            if (!closed) error = "The radio stopped sending."
        } catch (e: IOException) {
            if (!closed) error = e.message ?: "The radio connection was lost."
        } finally {
            runCatching { socket.close() }
        }
    }

    companion object {
        /** 16 spectra of 512 samples, two bytes each. */
        const val BLOCK_BYTES = 512 * 16 * 2
        private const val CMD_FREQ = 0x01
        private const val CMD_RATE = 0x02
        private const val CMD_GAIN_MODE = 0x03
        private const val SETTLE_NANOS = 200_000_000L

        @Throws(IOException::class)
        fun connect(address: RadioAddress, centerHz: Long, sampleRateHz: Int, timeoutMs: Int = 5000): RtlTcpSource {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(InetAddress.getByName(address.host), address.port), timeoutMs)
                socket.soTimeout = timeoutMs
                val input = socket.getInputStream()
                val header = try {
                    SdrPresets.parseRtlTcpHeader(readFully(input, 12))
                } catch (_: IllegalArgumentException) {
                    throw IOException("$address answered, but it is not an rtl_tcp radio server.")
                } catch (_: SocketTimeoutException) {
                    throw IOException("$address does not answer like a radio server. Is another app using the radio?")
                }
                socket.getOutputStream().write(SdrPresets.buildRtlTcpCmd(CMD_GAIN_MODE, 0)) // automatic gain
                return RtlTcpSource(socket, header).also {
                    it.tune(centerHz, sampleRateHz)
                    Thread({ it.read(input) }, "rtl_tcp").apply { isDaemon = true }.start()
                }
            } catch (e: Throwable) {
                runCatching { socket.close() }
                throw e
            }
        }

        private fun readFully(input: InputStream, size: Int): ByteArray {
            val out = ByteArray(size)
            var got = 0
            while (got < size) {
                val n = input.read(out, got, size - got)
                if (n < 0) throw IOException("The radio server closed the connection. Is another app using the radio?")
                got += n
            }
            return out
        }
    }
}
