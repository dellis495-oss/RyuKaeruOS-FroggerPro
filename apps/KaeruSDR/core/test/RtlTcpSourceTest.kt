// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.sdr.core

import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RtlTcpSourceTest {
    private val hello = "RTL0".toByteArray() + byteArrayOf(0, 0, 0, 5, 0, 0, 0, 29)

    /** Behaves like rtl_tcp: header, 5-byte commands, then a carrier at [carrierHz] as unsigned bytes. */
    private inner class FakeRadio(val carrierHz: Long, val greeting: ByteArray = hello) : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val address = RadioAddress("127.0.0.1", server.localPort)
        val commands = LinkedBlockingQueue<Pair<Int, Int>>()
        @Volatile var freq = 0L
        @Volatile var rate = 0
        @Volatile var client: Socket? = null

        init {
            thread(isDaemon = true) {
                runCatching {
                    val c = server.accept().also { client = it }
                    c.getOutputStream().write(greeting)
                    if (greeting.size < 12) { c.close(); return@runCatching }
                    thread(isDaemon = true) {
                        runCatching {
                            val input = DataInputStream(c.getInputStream())
                            while (true) {
                                val cmd = input.readUnsignedByte()
                                val value = input.readInt()
                                if (cmd == 1) freq = value.toLong()
                                if (cmd == 2) rate = value
                                commands.put(cmd to value)
                            }
                        }
                    }
                    var n = 0L
                    while (true) {
                        if (rate == 0 || freq == 0L) { Thread.sleep(2); continue }
                        val step = 2 * PI * (carrierHz - freq) / rate
                        val out = ByteArray(8192)
                        for (i in 0 until out.size / 2) {
                            out[2 * i] = (127.5 + 60 * cos(step * n)).toInt().toByte()
                            out[2 * i + 1] = (127.5 + 60 * sin(step * n)).toInt().toByte()
                            n++
                        }
                        c.getOutputStream().write(out)
                        Thread.sleep(1)
                    }
                }
            }
        }

        override fun close() { runCatching { client?.close() }; server.close() }
    }

    private fun <T : Any> await(what: String, get: () -> T?): T {
        val end = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < end) { get()?.let { return it }; Thread.sleep(5) }
        throw AssertionError("nothing arrived: $what")
    }

    private fun peakHz(src: RtlTcpSource, center: Long, rate: Int): Double {
        val (re, im) = await("samples") { src.latest() }
        assertEquals(RtlTcpSource.BLOCK_BYTES / 2, re.size)
        return SdrDsp.detectPeaks(SdrDsp.averagePsdDb(re, im), center.toDouble(), rate.toDouble(), 10f).first().freqHz
    }

    @Test
    fun receivesARealSignalAndFollowsTuning() {
        FakeRadio(434_300_000L).use { radio ->
            RtlTcpSource.connect(radio.address, 433_920_000L, 2_048_000).use { src ->
                assertEquals(5, src.header.tunerType)
                assertEquals(0x03 to 0, radio.commands.poll(5, TimeUnit.SECONDS))
                assertEquals(0x02 to 2_048_000, radio.commands.poll(5, TimeUnit.SECONDS))
                assertEquals(0x01 to 433_920_000, radio.commands.poll(5, TimeUnit.SECONDS))
                assertEquals(434_300_000.0, peakHz(src, 433_920_000L, 2_048_000), 8_000.0)

                src.tune(434_000_000L, 1_024_000)
                assertNull(src.latest()) // nothing from the old frequency
                assertEquals(434_300_000.0, peakHz(src, 434_000_000L, 1_024_000), 8_000.0)
                assertEquals("", src.error)
            }
        }
    }

    @Test
    fun tellsWhenTheRadioGoesAway() {
        FakeRadio(100_000_000L).use { radio ->
            val src = RtlTcpSource.connect(radio.address, 100_000_000L, 2_048_000)
            await("samples") { src.latest() }
            radio.client!!.close()
            assertTrue(await("error") { src.error.ifEmpty { null } }.isNotBlank())
            src.close()
        }
    }

    @Test
    fun tellsWhenTheRadioFallsSilent() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) { runCatching { server.accept().getOutputStream().write(hello); Thread.sleep(9000) } }
            val src = RtlTcpSource.connect(RadioAddress("127.0.0.1", server.localPort), 1_000_000L, 1_024_000, timeoutMs = 300)
            assertEquals("The radio stopped sending.", await("error") { src.error.ifEmpty { null } })
            src.close()
        }
    }

    @Test
    fun closingIsNotAnError() {
        FakeRadio(100_000_000L).use { radio ->
            val src = RtlTcpSource.connect(radio.address, 100_000_000L, 2_048_000)
            await("samples") { src.latest() }
            src.close()
            Thread.sleep(100)
            assertEquals("", src.error)
        }
    }

    @Test
    fun refusesOtherServersAndBusyRadios() {
        for (greeting in listOf("SSH-2.0-OpenSSH".toByteArray(), ByteArray(0))) {
            FakeRadio(1L, greeting).use { radio ->
                try {
                    RtlTcpSource.connect(radio.address, 1_000_000L, 1_024_000, timeoutMs = 1000).close()
                    fail("must refuse")
                } catch (e: IOException) {
                    assertTrue(e.message!!, "radio" in e.message!!)
                }
            }
        }
    }

    @Test
    fun readsAddresses() {
        assertEquals(RadioAddress("127.0.0.1", 1234), RadioAddress.parse(" 127.0.0.1 "))
        assertEquals(RadioAddress("pc.lan", 5000), RadioAddress.parse("pc.lan:5000"))
        for (bad in listOf("", ":1234", "a:b", "a:0", "a:70000", "a:1:2", "http://a", "a b", "a:")) assertNull(bad, RadioAddress.parse(bad))
        assertTrue(RadioAddress("127.0.0.1", 1).onThisPhone && RadioAddress("localhost", 1).onThisPhone)
        assertTrue(!RadioAddress("192.168.1.5", 1).onThisPhone && !RadioAddress("127.evil.example", 1).onThisPhone)
        assertNotNull(RadioAddress.parse(RadioAddress("10.0.0.2", 99).toString()))
    }

    @Test
    fun averagingSteadiesTheNoise() {
        val (re, im) = SdrDsp.generateSyntheticIq(512 * 16, 2_048_000.0, 0, 7)
        val avg = SdrDsp.averagePsdDb(re, im)
        assertEquals(512, avg.size)
        assertTrue(avg.all { it in -120f..0f })
        fun jitter(p: FloatArray) = (1 until p.size).sumOf { abs(p[it] - p[it - 1]).toDouble() }
        assertTrue(jitter(avg) < jitter(SdrDsp.computePsdDb(re, im)))
    }
}
