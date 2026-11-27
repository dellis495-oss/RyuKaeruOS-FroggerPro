// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class CryptoOpsTest {
    private val pass = "correct horse battery".toCharArray()
    private val iters = 1_000 // keep tests fast; production uses 600k
    private val chunk = 64 * 1024

    private fun enc(data: ByteArray): ByteArray = ByteArrayOutputStream().also {
        CryptoOps.encryptStream(ByteArrayInputStream(data), it, pass.copyOf(), iters)
    }.toByteArray()

    private fun dec(data: ByteArray, p: CharArray = pass.copyOf()): ByteArray = ByteArrayOutputStream().also {
        CryptoOps.decryptStream(ByteArrayInputStream(data), it, p)
    }.toByteArray()

    private fun assertFails(block: () -> Unit) {
        try { block(); fail("expected failure") } catch (_: Exception) {}
    }

    @Test fun roundTripAtChunkBoundaries() {
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 3 * chunk, 3 * chunk + 17)) {
            val data = Random(size).nextBytes(size)
            assertArrayEquals("size $size", data, dec(enc(data)))
        }
    }

    @Test fun headerIsV3() {
        val out = enc(ByteArray(10))
        assertEquals("KAERUENC3", String(out, 0, 9, Charsets.US_ASCII))
    }

    @Test fun wrongPassphraseFails() {
        val ct = enc(Random(1).nextBytes(1000))
        assertFails { dec(ct, "wrong passphrase".toCharArray()) }
    }

    @Test fun bitFlipFails() {
        val ct = enc(Random(2).nextBytes(2 * chunk))
        ct[ct.size / 2] = (ct[ct.size / 2].toInt() xor 1).toByte()
        assertFails { dec(ct) }
    }

    @Test fun truncationAtChunkBoundaryFails() {
        val ct = enc(Random(3).nextBytes(3 * chunk))
        val headerLen = 9 + 4 + 4 + 16 + 7
        // Drop the final chunk: the remaining last chunk was not sealed as "last".
        val truncated = ct.copyOf(headerLen + 2 * (chunk + 16))
        assertFails { dec(truncated) }
    }

    @Test fun chunkReorderFails() {
        val ct = enc(Random(4).nextBytes(3 * chunk))
        val h = 9 + 4 + 4 + 16 + 7
        val b = chunk + 16
        val swapped = ct.copyOf()
        System.arraycopy(ct, h, swapped, h + b, b)
        System.arraycopy(ct, h + b, swapped, h, b)
        assertFails { dec(swapped) }
    }

    @Test fun uniqueFileNeverOverwrites() {
        val dir = Files.createTempDirectory("kf").toFile()
        val a = java.io.File(dir, "doc.txt").apply { writeText("x") }
        val u = CryptoOps.uniqueFile(dir, "doc.txt")
        assertFalse(u.exists())
        assertEquals("doc (1).txt", u.name)
        a.delete(); dir.delete()
    }

    private fun seg(marker: Int, body: ByteArray): ByteArray {
        val len = body.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len ushr 8).toByte(), len.toByte()) + body
    }

    @Test fun jpegStripDropsMetadataKeepsImage() {
        val soi = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        val app0 = seg(0xE0, "JFIF\u0000".toByteArray(Charsets.US_ASCII) + ByteArray(9))
        val exif = seg(0xE1, "Exif\u0000\u0000GPS-SECRET".toByteArray(Charsets.US_ASCII))
        val icc = seg(0xE2, "ICC_PROFILE\u0000".toByteArray(Charsets.US_ASCII) + ByteArray(8))
        val com = seg(0xFE, "owner: alice".toByteArray(Charsets.US_ASCII))
        val dqt = seg(0xDB, ByteArray(65))
        val sos = seg(0xDA, ByteArray(10))
        // Entropy data with a stuffed 0xFF00 and a restart marker, then EOI and a trailer.
        val scan = byteArrayOf(1, 2, 0xFF.toByte(), 0, 3, 0xFF.toByte(), 0xD0.toByte(), 4)
        val eoi = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val trailer = "TRAILING-VIDEO".toByteArray(Charsets.US_ASCII)
        val input = soi + app0 + exif + icc + com + dqt + sos + scan + eoi + trailer
        val out = ByteArrayOutputStream().also { CryptoOps.stripJpegSegments(ByteArrayInputStream(input), it) }.toByteArray()
        assertArrayEquals(soi + app0 + icc + dqt + sos + scan + eoi, out)
        val text = String(out, Charsets.ISO_8859_1)
        assertFalse(text.contains("GPS-SECRET"))
        assertFalse(text.contains("alice"))
        assertFalse(text.contains("TRAILING"))
        assertTrue(text.contains("ICC_PROFILE"))
    }

    @Test fun shellQuoting() {
        assertEquals("'it'\\''s'", CryptoOps.shq("it's"))
    }
}
