// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class FileForensicsTest {

    private inline fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("kf_forensics").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun detectsMagicBytesAndFlagsExtensionSpoofing() {
        val elf = byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 0x02, 0x01, 0x01, 0x00)
        val elfAsJpg = FileForensics.detectMagic(elf, "vacation.jpg")
        assertEquals("ELF", elfAsJpg.id)
        assertTrue("ELF disguised as .jpg must flag spoofing", elfAsJpg.extensionMismatch)

        val elfNative = FileForensics.detectMagic(elf, "busybox")
        assertEquals("ELF", elfNative.id)
        assertFalse("Extensionless ELF should not flag mismatch", elfNative.extensionMismatch)

        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        assertTrue(FileForensics.detectMagic(zip, "invoice.pdf").extensionMismatch)
        assertFalse(FileForensics.detectMagic(zip, "app.apk").extensionMismatch)

        val pdf = "%PDF-1.7\n1 0 obj".toByteArray(StandardCharsets.US_ASCII)
        assertEquals("PDF", FileForensics.detectMagic(pdf, "doc.pdf").id)
        assertFalse(FileForensics.detectMagic(pdf, "doc.pdf").extensionMismatch)

        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals("PNG", FileForensics.detectMagic(png, "icon.png").id)

        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("JPEG", FileForensics.detectMagic(jpeg, "photo.jpeg").id)

        val webp = "RIFF1234WEBP".toByteArray(StandardCharsets.US_ASCII)
        assertEquals("WEBP", FileForensics.detectMagic(webp, "img.webp").id)

        val wav = "RIFF1234WAVE".toByteArray(StandardCharsets.US_ASCII)
        assertEquals("WAV", FileForensics.detectMagic(wav, "clip.wav").id)

        val gzip = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00)
        val tarGz = FileForensics.detectMagic(gzip, "backup.tar.gz")
        assertEquals("GZIP", tarGz.id)
        assertFalse(".tar.gz should match GZIP", tarGz.extensionMismatch)

        val tar = ByteArray(300)
        "ustar".toByteArray(StandardCharsets.US_ASCII).copyInto(tar, 257)
        assertEquals("TAR", FileForensics.detectMagic(tar, "archive.tar").id)

        val sevenZ = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        assertEquals("7Z", FileForensics.detectMagic(sevenZ, "pack.7z").id)

        val xz = byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)
        assertEquals("XZ", FileForensics.detectMagic(xz, "kernel.xz").id)

        val sqlite = "SQLite format 3\u0000".toByteArray(StandardCharsets.US_ASCII)
        assertEquals("SQLITE", FileForensics.detectMagic(sqlite, "notes.db").id)

        val luks = byteArrayOf(0x4C, 0x55, 0x4B, 0x53, 0xBA.toByte(), 0xBE.toByte())
        assertEquals("LUKS", FileForensics.detectMagic(luks, "vault.img").id)

        val pgp = "-----BEGIN PGP MESSAGE-----\n".toByteArray(StandardCharsets.US_ASCII)
        assertEquals("PGP", FileForensics.detectMagic(pgp, "secret.asc").id)

        val dex = byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00)
        assertEquals("DEX", FileForensics.detectMagic(dex, "classes.dex").id)

        val kaeru = "KAERUENC3".toByteArray(StandardCharsets.US_ASCII) + ByteArray(31)
        assertEquals("KAERU", FileForensics.detectMagic(kaeru, "vault.kaeru").id)
    }

    @Test
    fun shannonEntropyMathAndClassification() {
        val empty = FileForensics.computeEntropy(ByteArray(0))
        assertEquals(0.0, empty.bitsPerByte, 1e-6)
        assertEquals(FileForensics.EntropyClass.EMPTY, empty.classification)

        val zeros = FileForensics.computeEntropy(ByteArray(1024))
        assertEquals(0.0, zeros.bitsPerByte, 1e-6)
        assertEquals(FileForensics.EntropyClass.PLAINTEXT, zeros.classification)

        val twoValues = ByteArray(1024) { if (it % 2 == 0) 0x41 else 0x42 }
        val oneBit = FileForensics.computeEntropy(twoValues)
        assertEquals(1.0, oneBit.bitsPerByte, 1e-6)

        val uniformAll256 = ByteArray(256 * 16) { (it and 0xFF).toByte() }
        val maxEnt = FileForensics.computeEntropy(uniformAll256)
        assertEquals(8.0, maxEnt.bitsPerByte, 1e-6)
        assertEquals(FileForensics.EntropyClass.ENCRYPTED, maxEnt.classification)

        val pseudoRandom = Random(42).nextBytes(16 * 1024)
        val rndEnt = FileForensics.computeEntropy(pseudoRandom)
        assertTrue("Random bytes entropy should exceed 7.9, was ${rndEnt.bitsPerByte}", rndEnt.bitsPerByte > 7.9)
        assertEquals(FileForensics.EntropyClass.ENCRYPTED, rndEnt.classification)
    }

    @Test
    fun extractsPrintableStringsWithOffsetsAndMinLength() {
        val payload = byteArrayOf(0x00, 0x01, 0x02) +
            "hi".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x00, 0xFF.toByte()) +
            "KaeruOS_Secret".toByteArray(StandardCharsets.US_ASCII) +
            byteArrayOf(0x00, 0x00) +
            "ABCD".toByteArray(StandardCharsets.US_ASCII)

        val min4 = FileForensics.extractStrings(payload, minLen = 4)
        assertEquals(listOf("KaeruOS_Secret", "ABCD"), min4.map { it.value })
        assertEquals(7L, min4[0].offset)

        val min8 = FileForensics.extractStrings(payload, minLen = 8)
        assertEquals(listOf("KaeruOS_Secret"), min8.map { it.value })
    }

    @Test
    fun inspectsKaeruEncryptedHeaderWithoutDecrypting() {
        val out = ByteArrayOutputStream()
        CryptoOps.encryptStream(
            ByteArrayInputStream("sensitive payload".toByteArray()),
            out,
            "correct horse battery".toCharArray(),
            1_000,
        )
        val info = FileForensics.inspectKaeruHeader(out.toByteArray())
        assertNotNull(info)
        assertEquals("KAERUENC3", info!!.magic)
        assertEquals(3, info.version)
        assertEquals(1_000, info.iterations)
        assertEquals(64 * 1024, info.chunkSize)
        assertEquals(16, info.saltLen)
        assertEquals(7, info.nonceOrIvLen)
        assertTrue(info.valid)
    }

    @Test
    fun duplicateFinderGroupsIdenticalFilesAcrossFolders() = runBlocking {
        withTempDir { dir ->
            val sub = File(dir, "sub").apply { mkdirs() }
            val a = File(dir, "a.bin").apply { writeBytes("identical-payload-12345".toByteArray()) }
            val b = File(sub, "b.bin").apply { writeBytes("identical-payload-12345".toByteArray()) }
            // Same length, different content
            File(dir, "c.bin").apply { writeBytes("different-payload-99999".toByteArray()) }
            // Different length
            File(dir, "d.bin").apply { writeBytes("short".toByteArray()) }

            val scan = FileForensics.findDuplicates(dir).getOrThrow()
            assertEquals(4, scan.scannedFiles)
            assertEquals(1, scan.groups.size)
            val grp = scan.groups.single()
            assertEquals(setOf(a.absolutePath, b.absolutePath), grp.files.map { it.absolutePath }.toSet())
            assertEquals("identical-payload-12345".length.toLong(), grp.wastedBytes)
            assertEquals(grp.wastedBytes, scan.totalWastedBytes)
        }
    }

    @Test
    fun checksumVerificationAndSha256ManifestGeneration() = runBlocking {
        // Known NIST / standard digests for "abc"
        val abc = "abc".toByteArray(StandardCharsets.US_ASCII)
        val md5 = FileForensics.computeHash(abc, FileForensics.HashAlgo.MD5)
        val sha1 = FileForensics.computeHash(abc, FileForensics.HashAlgo.SHA1)
        val sha256 = FileForensics.computeHash(abc, FileForensics.HashAlgo.SHA256)
        val crc32 = FileForensics.computeHash(abc, FileForensics.HashAlgo.CRC32)

        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256)
        assertEquals("352441c2", crc32)

        // Verify GNU sha256sum line format
        val gnuLine = "$sha256  test.txt"
        val (parsed, inferred) = FileForensics.parseExpectedHash(gnuLine)
        assertEquals(sha256, parsed)
        assertEquals(FileForensics.HashAlgo.SHA256, inferred)
        assertTrue(FileForensics.verifyHashString(sha256, gnuLine, FileForensics.HashAlgo.SHA256).matches)
        assertFalse(FileForensics.verifyHashString(sha256, "0".repeat(64), FileForensics.HashAlgo.SHA256).matches)

        withTempDir { dir ->
            val f1 = File(dir, "one.txt").apply { writeText("abc") }
            val f2 = File(dir, "two.txt").apply { writeText("def") }
            val manifestFile = File(dir, "out.sha256sums")
            val (manifest, saved) = FileForensics.generateSha256Manifest(listOf(f1, f2), dir, manifestFile).getOrThrow()
            assertEquals(manifestFile, saved)
            assertTrue(manifestFile.exists())
            assertTrue(manifest.contains("$sha256  one.txt"))
            assertEquals(2, manifest.trim().lines().size)
        }
    }

    @Test
    fun contentGrepAndAdvancedSearchModes() = runBlocking {
        val sample = "line one\nalpha beta\nTarget_Token=42 here\nlast line"
        val hits = FileForensics.grepText(sample, "target_token")
        assertEquals(1, hits.size)
        assertEquals(3, hits[0].first)
        assertTrue(hits[0].second.contains("Target_Token=42"))

        withTempDir { dir ->
            val log = File(dir, "audit.log").apply { writeText("ok\nERROR: leak_detected\ndone\n") }
            File(dir, "secret.kaeru").apply { writeBytes("KAERUENC3".toByteArray() + ByteArray(40)) }

            val contentHits = FileForensics.searchAdvanced(
                root = dir,
                mode = FileForensics.DeepSearchMode.CONTENT,
                query = "leak_detected",
                includeHidden = false,
            )
            assertEquals(1, contentHits.size)
            assertEquals(log.name, contentHits[0].file.name)
            assertEquals(2, contentHits[0].lineNumber)
            assertTrue(contentHits[0].snippet!!.contains("leak_detected"))

            val encHits = FileForensics.searchAdvanced(
                root = dir,
                mode = FileForensics.DeepSearchMode.ENCRYPTED,
                query = "",
                includeHidden = false,
            )
            assertEquals(listOf("secret.kaeru"), encHits.map { it.file.name })
        }
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value.toInt()
        val out = ByteArrayOutputStream(12 + data.size)
        fun writeInt(v: Int) {
            out.write((v ushr 24) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }
        writeInt(data.size)
        out.write(typeBytes)
        out.write(data)
        writeInt(crc)
        return out.toByteArray()
    }

    @Test
    fun losslessPngMetadataInspectionAndStripping() {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val ihdr = pngChunk("IHDR", ByteArray(13))
        val textMeta = pngChunk("tEXt", "Author\u0000Alice Photographer".toByteArray(StandardCharsets.ISO_8859_1))
        val zOut = ByteArrayOutputStream().also { raw ->
            DeflaterOutputStream(raw).use { it.write("Hidden Comment".toByteArray(StandardCharsets.UTF_8)) }
        }.toByteArray()
        val ztxtMeta = pngChunk("zTXt", "Comment\u0000\u0000".toByteArray(StandardCharsets.ISO_8859_1) + zOut)
        val itxtMeta = pngChunk("iTXt", "Software\u0000\u0000\u0000\u0000\u0000KaeruCam".toByteArray(StandardCharsets.UTF_8))
        val exifMeta = pngChunk("eXIf", "MM\u0000*GPS-PAYLOAD".toByteArray(StandardCharsets.ISO_8859_1))
        val idat = pngChunk("IDAT", byteArrayOf(1, 2, 3, 4, 5, 6))
        val iend = pngChunk("IEND", ByteArray(0))
        val trailer = "TRAILING-JUNK".toByteArray(StandardCharsets.US_ASCII)

        val fullPng = sig + ihdr + textMeta + ztxtMeta + itxtMeta + exifMeta + idat + iend + trailer
        val report = FileForensics.inspectPngChunks(ByteArrayInputStream(fullPng))
        assertEquals(4, report.metadataChunkCount)
        assertTrue(report.metadataEntries.any { it.first == "tEXt:Author" && it.second.contains("Alice") })
        assertTrue(report.metadataEntries.any { it.first == "zTXt:Comment" && it.second.contains("Hidden Comment") })
        assertTrue(report.metadataEntries.any { it.first == "iTXt:Software" && it.second.contains("KaeruCam") })
        assertTrue(report.metadataEntries.any { it.first == "eXIf" })

        val stripped = ByteArrayOutputStream()
        val removed = FileForensics.stripPngMetadataChunks(ByteArrayInputStream(fullPng), stripped)
        assertEquals(4, removed)
        val cleanBytes = stripped.toByteArray()
        assertArrayEquals(sig + ihdr + idat + iend, cleanBytes)

        val after = FileForensics.inspectPngChunks(ByteArrayInputStream(cleanBytes))
        assertEquals(0, after.metadataChunkCount)
        assertTrue(after.metadataEntries.isEmpty())
    }

    @Test
    fun inspectsPdfInfoMetadataAndHexPatternSearch() {
        val pdfBytes = (
            "%PDF-1.7\n1 0 obj\n<< /Title (Quarterly Report) /Author (Reaper) /Creator (LibreOffice) >>\n" +
                "<x:xmpmeta></x:xmpmeta>\n%%EOF"
            ).toByteArray(StandardCharsets.ISO_8859_1)

        val pdf = FileForensics.inspectPdfMetadata(pdfBytes)
        assertNotNull(pdf)
        assertEquals("1.7", pdf!!.version)
        assertTrue(pdf.hasXmp)
        assertTrue(pdf.entries.any { it.first == "/Title" && it.second == "Quarterly Report" })
        assertTrue(pdf.entries.any { it.first == "/Author" && it.second == "Reaper" })

        val pat = FileForensics.parseHexPattern("50 4B 03 04")
        assertNotNull(pat)
        assertArrayEquals(byteArrayOf(0x50, 0x4B, 0x03, 0x04), pat)

        withTempDir { dir ->
            val bin = File(dir, "blob.bin")
            val content = ByteArray(100)
            pat!!.copyInto(content, 42)
            bin.writeBytes(content)
            val offsets = FileForensics.findPatternOffsets(bin, pat)
            assertEquals(listOf(42L), offsets)
        }
    }

    @Test
    fun shredPolicyAndFilenameObfuscationRemovesFile() = runBlocking {
        withTempDir { dir ->
            val secret = File(dir, "top_secret.txt").apply { writeText("burn after reading") }
            val res = CryptoOps.shredFileWithPolicy(
                secret,
                CryptoOps.ShredPolicy.THREE_PASS_DOD,
                obfuscateFilename = true,
            )
            assertTrue(res.isSuccess)
            assertFalse(secret.exists())
            assertEquals(0, dir.listFiles().orEmpty().size)
        }
    }
}
