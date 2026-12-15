// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// 100% Offline File Forensics, Magic-Byte Spoofing Detector, Shannon Entropy, Strings Extractor,
// Checksum Studio, Storage & Duplicate Analyzer, Content Grep, and Lossless PNG/PDF Metadata Engine.
package org.froggerpro.files

import android.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream
import kotlin.math.ln

object FileForensics {

    private val PNG_SIG = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
    private val PNG_METADATA_CHUNKS = setOf("tEXt", "iTXt", "zTXt", "eXIf", "tIME")

    private val KNOWN_BINARY_EXTS = setOf(
        "jpg", "jpeg", "jpe", "png", "webp", "gif", "bmp", "pdf",
        "zip", "apk", "jar", "gz", "tgz", "tar", "7z", "xz",
        "elf", "so", "dex", "sqlite", "sqlite3", "db", "db3",
        "kaeru", "luks", "mp3", "mp4", "m4a", "mov", "ogg", "opus", "wav", "flac",
    )

    private val GREP_TEXT_EXTS = setOf(
        "txt", "md", "log", "json", "xml", "yaml", "yml", "ini", "conf", "cfg",
        "properties", "prop", "sh", "bash", "zsh", "py", "kt", "kts", "java",
        "c", "cpp", "cc", "h", "hpp", "rs", "go", "js", "ts", "jsx", "tsx",
        "html", "htm", "css", "scss", "csv", "tsv", "sql", "rc", "bp", "mk",
        "gradle", "toml", "env", "service", "rules", "list", "sha256", "sha256sums",
    )

    // ---------------------------------------------------------------- Magic-Byte & Spoofing

    data class MagicMatch(
        val id: String,
        val label: String,
        val category: String,
        val expectedExts: Set<String>,
        val extensionMismatch: Boolean,
        val headerHex: String,
    )

    private fun fileExt(fileName: String): String {
        val base = fileName.substringAfterLast('/')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.lastIndex) return ""
        return base.substring(dot + 1).lowercase(Locale.US)
    }

    private fun bytesStartWith(data: ByteArray, prefix: ByteArray, offset: Int = 0): Boolean {
        if (data.size < offset + prefix.size) return false
        for (i in prefix.indices) {
            if (data[offset + i] != prefix[i]) return false
        }
        return true
    }

    private fun asciiStartWith(data: ByteArray, text: String, offset: Int = 0): Boolean =
        bytesStartWith(data, text.toByteArray(StandardCharsets.US_ASCII), offset)

    fun formatHexPreview(bytes: ByteArray, maxLen: Int = 16): String {
        val n = minOf(bytes.size, maxLen)
        if (n <= 0) return "(empty)"
        val sb = StringBuilder(n * 3)
        for (i in 0 until n) {
            if (i > 0) sb.append(' ')
            sb.append(String.format(Locale.US, "%02X", bytes[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    /** Identifies real file type from header bytes and flags extension spoofing/mismatch. */
    fun detectMagic(headerBytes: ByteArray, fileName: String = ""): MagicMatch {
        val hex = formatHexPreview(headerBytes, 16)
        val ext = fileExt(fileName)
        if (headerBytes.isEmpty()) {
            return MagicMatch("EMPTY", "Empty File (0 bytes)", "Empty", emptySet(), false, hex)
        }

        fun make(id: String, label: String, category: String, expected: Set<String>): MagicMatch {
            val mismatch = ext.isNotEmpty() && ext !in expected
            return MagicMatch(id, label, category, expected, mismatch, hex)
        }

        // KaeruFiles AES-256-GCM encrypted container
        if (asciiStartWith(headerBytes, "KAERUENC1") ||
            asciiStartWith(headerBytes, "KAERUENC2") ||
            asciiStartWith(headerBytes, "KAERUENC3")
        ) {
            return make("KAERU", "Kaeru Encrypted Container (${String(headerBytes, 0, 9, StandardCharsets.US_ASCII)})", "Crypto", setOf("kaeru"))
        }

        // LUKS / LUKS2 volume
        if (bytesStartWith(headerBytes, byteArrayOf(0x4C, 0x55, 0x4B, 0x53, 0xBA.toByte(), 0xBE.toByte()))) {
            return make("LUKS", "LUKS Encrypted Volume", "Crypto", setOf("luks", "img", "vault", "bin", "raw"))
        }

        // ELF executable / shared object
        if (bytesStartWith(headerBytes, byteArrayOf(0x7F, 0x45, 0x4C, 0x46))) {
            return make("ELF", "ELF Executable / Library", "Executable", setOf("elf", "so", "bin", "out", "o", "axf"))
        }

        // Dalvik Executable (DEX)
        if (bytesStartWith(headerBytes, byteArrayOf(0x64, 0x65, 0x78, 0x0A))) {
            return make("DEX", "Android Dalvik Executable (DEX)", "Executable", setOf("dex"))
        }

        // PDF Document
        if (asciiStartWith(headerBytes, "%PDF-")) {
            return make("PDF", "PDF Document", "Document", setOf("pdf"))
        }

        // PNG Image
        if (bytesStartWith(headerBytes, PNG_SIG)) {
            return make("PNG", "PNG Image", "Image", setOf("png"))
        }

        // JPEG Image
        if (bytesStartWith(headerBytes, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))) {
            return make("JPEG", "JPEG Image", "Image", setOf("jpg", "jpeg", "jpe", "jfif"))
        }

        // GIF Image
        if (asciiStartWith(headerBytes, "GIF87a") || asciiStartWith(headerBytes, "GIF89a")) {
            return make("GIF", "GIF Image", "Image", setOf("gif"))
        }

        // RIFF containers: WebP / WAV / AVI
        if (headerBytes.size >= 12 && asciiStartWith(headerBytes, "RIFF")) {
            if (asciiStartWith(headerBytes, "WEBP", 8)) {
                return make("WEBP", "WebP Image", "Image", setOf("webp"))
            }
            if (asciiStartWith(headerBytes, "WAVE", 8)) {
                return make("WAV", "WAV Audio", "Media", setOf("wav", "wave"))
            }
            if (asciiStartWith(headerBytes, "AVI ", 8)) {
                return make("AVI", "AVI Video", "Media", setOf("avi"))
            }
        }

        // ISO Base Media (MP4 / M4A / MOV / HEIC / AVIF)
        if (headerBytes.size >= 12 && asciiStartWith(headerBytes, "ftyp", 4)) {
            return make(
                "MP4",
                "ISO Media (MP4 / MOV / M4A / HEIC)",
                "Media",
                setOf("mp4", "m4a", "m4v", "mov", "3gp", "3g2", "heic", "heif", "avif"),
            )
        }

        // OGG / Opus
        if (asciiStartWith(headerBytes, "OggS")) {
            return make("OGG", "Ogg / Opus Media", "Media", setOf("ogg", "oga", "ogv", "opus"))
        }

        // FLAC Audio
        if (asciiStartWith(headerBytes, "fLaC")) {
            return make("FLAC", "FLAC Lossless Audio", "Media", setOf("flac"))
        }

        // MP3 Audio (ID3 tag or MPEG frame sync)
        if (asciiStartWith(headerBytes, "ID3") ||
            (headerBytes.size >= 2 && headerBytes[0] == 0xFF.toByte() &&
                (headerBytes[1] == 0xFB.toByte() || headerBytes[1] == 0xF3.toByte() || headerBytes[1] == 0xF2.toByte()))
        ) {
            return make("MP3", "MP3 Audio", "Media", setOf("mp3"))
        }

        // SQLite 3 Database
        if (asciiStartWith(headerBytes, "SQLite format 3\u0000")) {
            return make("SQLITE", "SQLite 3 Database", "Database", setOf("db", "sqlite", "sqlite3", "db3", "s3db"))
        }

        // ZIP / APK / JAR / Office Open XML
        if (bytesStartWith(headerBytes, byteArrayOf(0x50, 0x4B, 0x03, 0x04)) ||
            bytesStartWith(headerBytes, byteArrayOf(0x50, 0x4B, 0x05, 0x06)) ||
            bytesStartWith(headerBytes, byteArrayOf(0x50, 0x4B, 0x07, 0x08))
        ) {
            return make(
                "ZIP",
                "ZIP / APK / JAR Archive",
                "Archive",
                setOf("zip", "apk", "jar", "aar", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "xapk", "apks"),
            )
        }

        // GZIP
        if (bytesStartWith(headerBytes, byteArrayOf(0x1F, 0x8B.toByte()))) {
            return make("GZIP", "GZIP Compressed Stream", "Archive", setOf("gz", "tgz", "gzip"))
        }

        // 7-Zip
        if (bytesStartWith(headerBytes, byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C))) {
            return make("7Z", "7-Zip Archive", "Archive", setOf("7z"))
        }

        // XZ
        if (bytesStartWith(headerBytes, byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00))) {
            return make("XZ", "XZ Compressed Stream", "Archive", setOf("xz", "txz"))
        }

        // POSIX TAR ("ustar" at offset 257)
        if (headerBytes.size >= 262 && asciiStartWith(headerBytes, "ustar", 257)) {
            return make("TAR", "POSIX TAR Archive", "Archive", setOf("tar"))
        }

        // OpenPGP (ASCII armored or common RFC 4880 packet headers)
        if (asciiStartWith(headerBytes, "-----BEGIN PGP ") ||
            (headerBytes.size >= 4 && headerBytes[0] == 0x85.toByte() && headerBytes[3] == 0x03.toByte()) ||
            (headerBytes.size >= 3 && headerBytes[0] == 0x8C.toByte() && headerBytes[2] == 0x04.toByte()) ||
            (headerBytes.size >= 4 && headerBytes[0] == 0x99.toByte() && headerBytes[3] == 0x04.toByte())
        ) {
            return make("PGP", "OpenPGP Message / Key", "Crypto", setOf("pgp", "gpg", "asc", "sig"))
        }

        // Plaintext heuristic
        val sampleLen = minOf(headerBytes.size, 512)
        var hasNul = false
        var printable = 0
        for (i in 0 until sampleLen) {
            val b = headerBytes[i].toInt() and 0xFF
            if (b == 0) {
                hasNul = true
                break
            }
            if (b in 0x20..0x7E || b == 0x09 || b == 0x0A || b == 0x0D || b >= 0xC2) {
                printable++
            }
        }
        if (!hasNul && printable * 100 >= sampleLen * 85) {
            val mismatch = ext in KNOWN_BINARY_EXTS
            return MagicMatch("TEXT", "Plaintext / UTF-8 Text", "Text", emptySet(), mismatch, hex)
        }

        return MagicMatch("UNKNOWN", "Unknown Binary Data", "Binary", emptySet(), false, hex)
    }

    fun detectMagic(file: File): MagicMatch {
        if (!file.isFile) return MagicMatch("DIR", "Directory / Special", "Other", emptySet(), false, "")
        val buf = ByteArray(512)
        val n = runCatching { FileInputStream(file).use { it.read(buf) } }.getOrDefault(0).coerceAtLeast(0)
        return detectMagic(buf.copyOf(n), file.name)
    }

    // ---------------------------------------------------------------- Shannon Entropy

    enum class EntropyClass(val label: String) {
        EMPTY("Empty"),
        PLAINTEXT("Plaintext"),
        STRUCTURED("Structured"),
        COMPRESSED("Compressed"),
        ENCRYPTED("Encrypted / Packed"),
    }

    data class EntropyResult(
        val bitsPerByte: Double,
        val classification: EntropyClass,
        val bytesSampled: Long,
    )

    private fun classifyEntropy(bits: Double, bytes: Long): EntropyClass = when {
        bytes <= 0L -> EntropyClass.EMPTY
        bits < 4.8 -> EntropyClass.PLAINTEXT
        bits < 6.5 -> EntropyClass.STRUCTURED
        bits < 7.6 -> EntropyClass.COMPRESSED
        else -> EntropyClass.ENCRYPTED
    }

    fun computeEntropy(data: ByteArray, len: Int = data.size): EntropyResult {
        val n = len.coerceIn(0, data.size)
        if (n == 0) return EntropyResult(0.0, EntropyClass.EMPTY, 0L)
        val counts = LongArray(256)
        for (i in 0 until n) counts[data[i].toInt() and 0xFF]++
        return entropyFromHistogram(counts, n.toLong())
    }

    private fun entropyFromHistogram(counts: LongArray, total: Long): EntropyResult {
        if (total <= 0L) return EntropyResult(0.0, EntropyClass.EMPTY, 0L)
        val totalD = total.toDouble()
        val ln2 = ln(2.0)
        var h = 0.0
        for (c in counts) {
            if (c > 0L) {
                val p = c.toDouble() / totalD
                h -= p * (ln(p) / ln2)
            }
        }
        val clamped = h.coerceIn(0.0, 8.0)
        return EntropyResult(clamped, classifyEntropy(clamped, total), total)
    }

    fun analyzeEntropy(file: File, maxBytes: Long = 2L * 1024L * 1024L): EntropyResult {
        if (!file.isFile) return EntropyResult(0.0, EntropyClass.EMPTY, 0L)
        val counts = LongArray(256)
        var total = 0L
        FileInputStream(file).use { ins ->
            val buf = ByteArray(64 * 1024)
            while (total < maxBytes) {
                val want = minOf(buf.size.toLong(), maxBytes - total).toInt()
                val n = ins.read(buf, 0, want)
                if (n <= 0) break
                for (i in 0 until n) counts[buf[i].toInt() and 0xFF]++
                total += n
            }
        }
        return entropyFromHistogram(counts, total)
    }

    // ---------------------------------------------------------------- Printable Strings

    data class ExtractedString(val offset: Long, val value: String)

    fun extractStrings(
        bytes: ByteArray,
        minLen: Int = 4,
        maxStrings: Int = 500,
        baseOffset: Long = 0L,
    ): List<ExtractedString> {
        val threshold = minLen.coerceAtLeast(2)
        val out = ArrayList<ExtractedString>()
        val cur = StringBuilder()
        var startOff = -1L

        fun flush() {
            if (cur.length >= threshold && out.size < maxStrings) {
                out.add(ExtractedString(startOff, cur.toString()))
            }
            cur.setLength(0)
            startOff = -1L
        }

        for (i in bytes.indices) {
            if (out.size >= maxStrings) break
            val b = bytes[i].toInt() and 0xFF
            if (b in 0x20..0x7E) {
                if (startOff < 0L) startOff = baseOffset + i
                if (cur.length < 512) {
                    cur.append(b.toChar())
                } else {
                    flush()
                    startOff = baseOffset + i
                    cur.append(b.toChar())
                }
            } else {
                flush()
            }
        }
        flush()
        return out
    }

    fun extractStrings(
        file: File,
        minLen: Int = 4,
        maxStrings: Int = 500,
        maxScanBytes: Long = 1024L * 1024L,
    ): List<ExtractedString> {
        if (!file.isFile) return emptyList()
        val threshold = minLen.coerceAtLeast(2)
        val out = ArrayList<ExtractedString>()
        val cur = StringBuilder()
        var startOff = -1L
        var pos = 0L

        fun flush() {
            if (cur.length >= threshold && out.size < maxStrings) {
                out.add(ExtractedString(startOff, cur.toString()))
            }
            cur.setLength(0)
            startOff = -1L
        }

        FileInputStream(file).use { ins ->
            val buf = ByteArray(64 * 1024)
            while (pos < maxScanBytes && out.size < maxStrings) {
                val want = minOf(buf.size.toLong(), maxScanBytes - pos).toInt()
                val n = ins.read(buf, 0, want)
                if (n <= 0) break
                for (i in 0 until n) {
                    if (out.size >= maxStrings) break
                    val b = buf[i].toInt() and 0xFF
                    if (b in 0x20..0x7E) {
                        if (startOff < 0L) startOff = pos + i
                        if (cur.length < 512) {
                            cur.append(b.toChar())
                        } else {
                            flush()
                            startOff = pos + i
                            cur.append(b.toChar())
                        }
                    } else {
                        flush()
                    }
                }
                pos += n
            }
        }
        flush()
        return out
    }

    // ---------------------------------------------------------------- .kaeru Header Inspector

    data class KaeruHeaderInfo(
        val magic: String,
        val version: Int,
        val iterations: Int,
        val chunkSize: Int?,
        val saltLen: Int,
        val nonceOrIvLen: Int,
        val headerBytes: Int,
        val saltHex: String,
        val valid: Boolean,
        val summary: String,
    )

    private fun readBeInt(bytes: ByteArray, off: Int): Int =
        ((bytes[off].toInt() and 0xFF) shl 24) or
            ((bytes[off + 1].toInt() and 0xFF) shl 16) or
            ((bytes[off + 2].toInt() and 0xFF) shl 8) or
            (bytes[off + 3].toInt() and 0xFF)

    /** Inspects KAERUENC1/2/3 container header metadata without decrypting. */
    fun inspectKaeruHeader(bytes: ByteArray): KaeruHeaderInfo? {
        if (bytes.size < 9) return null
        val magic = String(bytes, 0, 9, StandardCharsets.US_ASCII)
        return when (magic) {
            "KAERUENC3" -> {
                val need = 9 + 4 + 4 + 16 + 7 // 40 bytes
                if (bytes.size < need) {
                    return KaeruHeaderInfo(magic, 3, 0, null, 16, 7, bytes.size, "", false, "Truncated KAERUENC3 header (${bytes.size}/$need bytes)")
                }
                val iters = readBeInt(bytes, 9)
                val chunk = readBeInt(bytes, 13)
                val saltHex = formatHexPreview(bytes.copyOfRange(17, 33), 16)
                val ok = iters in 1..10_000_000 && chunk in 1..(16 shl 20)
                KaeruHeaderInfo(
                    magic = magic,
                    version = 3,
                    iterations = iters,
                    chunkSize = chunk,
                    saltLen = 16,
                    nonceOrIvLen = 7,
                    headerBytes = need,
                    saltHex = saltHex,
                    valid = ok,
                    summary = "v3 STREAM AES-256-GCM · PBKDF2-SHA256 $iters iters · ${chunk / 1024} KiB chunks · 16B salt",
                )
            }
            "KAERUENC2" -> {
                val need = 9 + 4 + 16 + 12 // 41 bytes
                if (bytes.size < need) {
                    return KaeruHeaderInfo(magic, 2, 0, null, 16, 12, bytes.size, "", false, "Truncated KAERUENC2 header (${bytes.size}/$need bytes)")
                }
                val iters = readBeInt(bytes, 9)
                val saltHex = formatHexPreview(bytes.copyOfRange(13, 29), 16)
                val ok = iters in 1..10_000_000
                KaeruHeaderInfo(
                    magic = magic,
                    version = 2,
                    iterations = iters,
                    chunkSize = null,
                    saltLen = 16,
                    nonceOrIvLen = 12,
                    headerBytes = need,
                    saltHex = saltHex,
                    valid = ok,
                    summary = "v2 Legacy AES-256-GCM (AAD) · PBKDF2-SHA256 $iters iters · 16B salt · 12B IV",
                )
            }
            "KAERUENC1" -> {
                val need = 9 + 16 + 12 // 37 bytes
                if (bytes.size < need) {
                    return KaeruHeaderInfo(magic, 1, 120_000, null, 16, 12, bytes.size, "", false, "Truncated KAERUENC1 header (${bytes.size}/$need bytes)")
                }
                val saltHex = formatHexPreview(bytes.copyOfRange(9, 25), 16)
                KaeruHeaderInfo(
                    magic = magic,
                    version = 1,
                    iterations = 120_000,
                    chunkSize = null,
                    saltLen = 16,
                    nonceOrIvLen = 12,
                    headerBytes = need,
                    saltHex = saltHex,
                    valid = true,
                    summary = "v1 Legacy AES-256-GCM · PBKDF2-SHA256 120000 iters · 16B salt · 12B IV",
                )
            }
            else -> null
        }
    }

    fun inspectKaeruHeader(file: File): KaeruHeaderInfo? {
        if (!file.isFile) return null
        val buf = ByteArray(64)
        val n = runCatching { FileInputStream(file).use { it.read(buf) } }.getOrDefault(0).coerceAtLeast(0)
        return inspectKaeruHeader(buf.copyOf(n))
    }

    // ---------------------------------------------------------------- Hex Byte-Pattern Search

    /** Parses hex bytes like "50 4B 03 04", "7f454c46", or quoted ASCII "\"KAERU\"". */
    fun parseHexPattern(input: String): ByteArray? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            val inner = trimmed.substring(1, trimmed.length - 1)
            return if (inner.isEmpty()) null else inner.toByteArray(StandardCharsets.UTF_8)
        }
        val clean = trimmed
            .replace("0x", "", ignoreCase = true)
            .replace(Regex("[\\s:_-]+"), "")
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    /** Streaming bounded search for [pattern] across [file], returning exact byte offsets. */
    fun findPatternOffsets(
        file: File,
        pattern: ByteArray,
        maxMatches: Int = 100,
        maxScanBytes: Long = 16L * 1024L * 1024L,
    ): List<Long> {
        if (!file.isFile || pattern.isEmpty()) return emptyList()
        val results = ArrayList<Long>()
        val overlap = pattern.size - 1
        val chunkSize = maxOf(64 * 1024, pattern.size * 4)
        val buf = ByteArray(chunkSize + overlap)
        var carry = 0
        var filePos = 0L

        FileInputStream(file).use { ins ->
            while (filePos < maxScanBytes && results.size < maxMatches) {
                val want = minOf(chunkSize.toLong(), maxScanBytes - filePos).toInt()
                val n = ins.read(buf, carry, want)
                if (n <= 0) break
                val total = carry + n
                val limit = total - pattern.size
                val baseOff = filePos - carry
                var i = 0
                while (i <= limit && results.size < maxMatches) {
                    var matched = true
                    for (j in pattern.indices) {
                        if (buf[i + j] != pattern[j]) {
                            matched = false
                            break
                        }
                    }
                    if (matched) {
                        results.add(baseOff + i)
                        i += pattern.size
                    } else {
                        i++
                    }
                }
                filePos += n
                if (overlap > 0 && total >= overlap) {
                    System.arraycopy(buf, total - overlap, buf, 0, overlap)
                    carry = overlap
                } else {
                    carry = 0
                }
            }
        }
        return results
    }

    // ---------------------------------------------------------------- Full Forensics Report

    data class ForensicsReport(
        val file: File,
        val sizeBytes: Long,
        val magic: MagicMatch,
        val entropy: EntropyResult,
        val kaeruHeader: KaeruHeaderInfo?,
        val pngMetadata: PngMetadataReport?,
        val pdfMetadata: PdfMetadataReport?,
        val sampleStrings: List<ExtractedString>,
    )

    suspend fun inspectFile(file: File, minStringLen: Int = 6): Result<ForensicsReport> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(file.isFile) { "Not a regular file: ${file.name}" }
                val magic = detectMagic(file)
                val entropy = analyzeEntropy(file)
                val kaeru = if (magic.id == "KAERU" || file.name.endsWith(".kaeru")) inspectKaeruHeader(file) else null
                val png = if (magic.id == "PNG") runCatching { FileInputStream(file).buffered().use { inspectPngChunks(it) } }.getOrNull() else null
                val pdf = if (magic.id == "PDF") inspectPdfMetadata(file) else null
                val strings = extractStrings(file, minLen = minStringLen, maxStrings = 200)
                ForensicsReport(
                    file = file,
                    sizeBytes = file.length(),
                    magic = magic,
                    entropy = entropy,
                    kaeruHeader = kaeru,
                    pngMetadata = png,
                    pdfMetadata = pdf,
                    sampleStrings = strings,
                )
            }
        }

    // ---------------------------------------------------------------- Checksum Studio & Manifest

    enum class HashAlgo(val label: String, val jcaName: String, val hexLen: Int) {
        MD5("MD5", "MD5", 32),
        SHA1("SHA-1", "SHA-1", 40),
        SHA256("SHA-256", "SHA-256", 64),
        SHA512("SHA-512", "SHA-512", 128),
        CRC32("CRC32", "CRC32", 8),
    }

    data class HashVerification(
        val algorithm: HashAlgo,
        val expected: String,
        val actual: String,
        val matches: Boolean,
    )

    private fun toLowerHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(Character.forDigit(v ushr 4, 16))
            sb.append(Character.forDigit(v and 0x0F, 16))
        }
        return sb.toString()
    }

    fun computeHash(bytes: ByteArray, algo: HashAlgo): String = when (algo) {
        HashAlgo.CRC32 -> {
            val crc = CRC32()
            crc.update(bytes)
            String.format(Locale.US, "%08x", crc.value)
        }
        else -> toLowerHex(MessageDigest.getInstance(algo.jcaName).digest(bytes))
    }

    suspend fun computeHash(file: File, algo: HashAlgo): Result<String> =
        computeHashes(file, setOf(algo)).map { it.getValue(algo) }

    suspend fun computeHashes(file: File, algos: Set<HashAlgo>): Result<Map<HashAlgo, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(file.isFile) { "Not a regular file: ${file.name}" }
                val target = if (algos.isEmpty()) setOf(HashAlgo.SHA256) else algos
                val digests = LinkedHashMap<HashAlgo, MessageDigest>()
                var crc: CRC32? = null
                for (a in target) {
                    if (a == HashAlgo.CRC32) crc = CRC32()
                    else digests[a] = MessageDigest.getInstance(a.jcaName)
                }
                FileInputStream(file).use { ins ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = ins.read(buf)
                        if (n <= 0) break
                        crc?.update(buf, 0, n)
                        for (md in digests.values) md.update(buf, 0, n)
                    }
                }
                val out = LinkedHashMap<HashAlgo, String>()
                for (a in HashAlgo.values()) {
                    if (a !in target) continue
                    out[a] = if (a == HashAlgo.CRC32) {
                        String.format(Locale.US, "%08x", crc!!.value)
                    } else {
                        toLowerHex(digests.getValue(a).digest())
                    }
                }
                out
            }
        }

    /**
     * Parses raw hex hash, GNU `sha256sum` line (`<hex>  filename`), or BSD `SHA256 (file) = <hex>`.
     * Returns `(normalizedLowerHex, inferredAlgoOrNull)`.
     */
    fun parseExpectedHash(input: String): Pair<String, HashAlgo?> {
        val line = input.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (line.isEmpty()) return "" to null
        val candidate = when {
            line.contains(" = ") -> line.substringAfterLast(" = ").trim()
            else -> line.split(Regex("\\s+")).firstOrNull().orEmpty()
        }.lowercase(Locale.US)
        val clean = if (candidate.matches(Regex("^[0-9a-f]+$"))) candidate else candidate.filter { it in '0'..'9' || it in 'a'..'f' }
        val inferred = HashAlgo.values().firstOrNull { it.hexLen == clean.length }
        return clean to inferred
    }

    fun verifyHashString(actualHex: String, expectedInput: String, algo: HashAlgo): HashVerification {
        val (expected, _) = parseExpectedHash(expectedInput)
        val normActual = actualHex.trim().lowercase(Locale.US)
        return HashVerification(
            algorithm = algo,
            expected = expected,
            actual = normActual,
            matches = expected.isNotEmpty() && expected == normActual,
        )
    }

    /** Generates a standard `sha256sum` manifest for [files] relative to [baseDir], optionally saving to [outputFile]. */
    suspend fun generateSha256Manifest(
        files: List<File>,
        baseDir: File,
        outputFile: File? = null,
    ): Result<Pair<String, File?>> = withContext(Dispatchers.IO) {
        runCatching {
            val baseCanon = baseDir.canonicalPath.trimEnd(File.separatorChar)
            val targets = files.filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
                .sortedBy { it.absolutePath.lowercase(Locale.US) }
            val lines = ArrayList<String>(targets.size)
            for (f in targets) {
                currentCoroutineContext().ensureActive()
                val hash = computeHashes(f, setOf(HashAlgo.SHA256)).getOrThrow().getValue(HashAlgo.SHA256)
                val fCanon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                val rel = if (fCanon.startsWith(baseCanon + File.separatorChar)) {
                    fCanon.removePrefix(baseCanon + File.separatorChar)
                } else {
                    f.name
                }
                lines.add("$hash  $rel")
            }
            val manifest = lines.joinToString("\n") + if (lines.isNotEmpty()) "\n" else ""
            if (outputFile != null) {
                outputFile.parentFile?.mkdirs()
                FileOutputStream(outputFile).use { fos ->
                    fos.write(manifest.toByteArray(StandardCharsets.UTF_8))
                    fos.fd.sync()
                }
            }
            manifest to outputFile
        }
    }

    // ---------------------------------------------------------------- Storage Analyzer

    data class DirSizeEntry(
        val file: File,
        val relPath: String,
        val totalBytes: Long,
        val fileCount: Int,
    )

    data class StorageAnalysis(
        val root: File,
        val totalBytes: Long,
        val totalFiles: Int,
        val totalDirs: Int,
        val topFolders: List<DirSizeEntry>,
        val topFiles: List<DirSizeEntry>,
    )

    suspend fun analyzeStorage(
        root: File,
        includeHidden: Boolean = false,
        topN: Int = 15,
        maxFiles: Int = 50_000,
    ): Result<StorageAnalysis> = withContext(Dispatchers.IO) {
        runCatching {
            require(root.isDirectory) { "Not a directory: ${root.name}" }
            val rootCanon = root.canonicalPath.trimEnd(File.separatorChar)
            val visited = HashSet<String>()
            val topFiles = ArrayList<DirSizeEntry>()
            val topFolders = ArrayList<DirSizeEntry>()
            var totalBytes = 0L
            var totalFiles = 0
            var totalDirs = 0

            suspend fun walk(dir: File): Pair<Long, Int> {
                currentCoroutineContext().ensureActive()
                val canon = runCatching { dir.canonicalPath }.getOrNull() ?: return 0L to 0
                if (!visited.add(canon)) return 0L to 0
                val children = dir.listFiles() ?: return 0L to 0
                var dirBytes = 0L
                var dirFileCount = 0
                for (child in children) {
                    if (totalFiles >= maxFiles) break
                    if (!includeHidden && child.name.startsWith(".")) continue
                    if (Files.isSymbolicLink(child.toPath())) continue
                    if (child.isDirectory) {
                        totalDirs++
                        val (subBytes, subCount) = walk(child)
                        dirBytes += subBytes
                        dirFileCount += subCount
                        val rel = child.absolutePath.removePrefix(rootCanon).trimStart(File.separatorChar).ifBlank { child.name }
                        topFolders.add(DirSizeEntry(child, rel, subBytes, subCount))
                    } else if (child.isFile) {
                        val len = child.length().coerceAtLeast(0L)
                        totalFiles++
                        totalBytes += len
                        dirBytes += len
                        dirFileCount++
                        val rel = child.absolutePath.removePrefix(rootCanon).trimStart(File.separatorChar).ifBlank { child.name }
                        topFiles.add(DirSizeEntry(child, rel, len, 1))
                    }
                }
                return dirBytes to dirFileCount
            }

            walk(root)
            StorageAnalysis(
                root = root,
                totalBytes = totalBytes,
                totalFiles = totalFiles,
                totalDirs = totalDirs,
                topFolders = topFolders.sortedByDescending { it.totalBytes }.take(topN),
                topFiles = topFiles.sortedByDescending { it.totalBytes }.take(topN),
            )
        }
    }

    // ---------------------------------------------------------------- Duplicate File Finder

    data class DuplicateGroup(
        val sha256: String,
        val sizeBytes: Long,
        val files: List<File>,
    ) {
        val wastedBytes: Long get() = sizeBytes * (files.size - 1).coerceAtLeast(0)
    }

    data class DuplicateScanResult(
        val scannedFiles: Int,
        val groups: List<DuplicateGroup>,
    ) {
        val totalWastedBytes: Long get() = groups.sumOf { it.wastedBytes }
    }

    private fun partialSha256(file: File, maxBytes: Int = 4096): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(maxBytes)
        FileInputStream(file).use { ins ->
            val n = ins.read(buf)
            if (n > 0) md.update(buf, 0, n)
        }
        return toLowerHex(md.digest())
    }

    private fun fullSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { ins ->
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return toLowerHex(md.digest())
    }

    /** 3-stage duplicate finder: exact size bucket -> 4 KiB partial hash -> full SHA-256 verification. */
    suspend fun findDuplicates(
        root: File,
        includeHidden: Boolean = false,
        minSizeBytes: Long = 1L,
        maxFiles: Int = 25_000,
    ): Result<DuplicateScanResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(root.isDirectory) { "Not a directory: ${root.name}" }
            val bySize = HashMap<Long, MutableList<File>>()
            val visited = HashSet<String>()
            val queue = ArrayDeque<File>()
            queue.add(root)
            var scanned = 0

            while (queue.isNotEmpty() && scanned < maxFiles) {
                currentCoroutineContext().ensureActive()
                val dir = queue.removeFirst()
                val canon = runCatching { dir.canonicalPath }.getOrNull() ?: continue
                if (!visited.add(canon)) continue
                val children = dir.listFiles() ?: continue
                for (f in children) {
                    if (scanned >= maxFiles) break
                    if (!includeHidden && f.name.startsWith(".")) continue
                    if (Files.isSymbolicLink(f.toPath())) continue
                    if (f.isDirectory) {
                        queue.addLast(f)
                    } else if (f.isFile) {
                        scanned++
                        val len = f.length()
                        if (len >= minSizeBytes) {
                            bySize.getOrPut(len) { ArrayList() }.add(f)
                        }
                    }
                }
            }

            val groups = ArrayList<DuplicateGroup>()
            for ((size, candidates) in bySize) {
                if (candidates.size < 2) continue
                currentCoroutineContext().ensureActive()
                // Stage 2: 4 KiB partial hash
                val byPartial = HashMap<String, MutableList<File>>()
                for (f in candidates) {
                    val ph = runCatching { partialSha256(f, 4096) }.getOrNull() ?: continue
                    byPartial.getOrPut(ph) { ArrayList() }.add(f)
                }
                // Stage 3: Full SHA-256 verification
                for (partialBucket in byPartial.values) {
                    if (partialBucket.size < 2) continue
                    val byFull = HashMap<String, MutableList<File>>()
                    for (f in partialBucket) {
                        currentCoroutineContext().ensureActive()
                        val fh = runCatching { fullSha256(f) }.getOrNull() ?: continue
                        byFull.getOrPut(fh) { ArrayList() }.add(f)
                    }
                    for ((sha, dupes) in byFull) {
                        if (dupes.size >= 2) {
                            groups.add(DuplicateGroup(sha, size, dupes.sortedBy { it.absolutePath }))
                        }
                    }
                }
            }
            DuplicateScanResult(
                scannedFiles = scanned,
                groups = groups.sortedByDescending { it.wastedBytes },
            )
        }
    }

    // ---------------------------------------------------------------- Extended Search & Content Grep

    enum class DeepSearchMode(val label: String) {
        FILENAME("Filename"),
        CONTENT("Content Grep"),
        LARGE("Large >10MB"),
        RECENT("Recent 24h"),
        ENCRYPTED("Encrypted .kaeru"),
    }

    data class DeepSearchHit(
        val file: File,
        val relPath: String,
        val isDir: Boolean,
        val sizeBytes: Long,
        val lineNumber: Int? = null,
        val snippet: String? = null,
        val lastModified: Long = 0L,
    )

    fun isGrepableTextFile(file: File): Boolean {
        val ext = file.extension.lowercase(Locale.US)
        if (ext in GREP_TEXT_EXTS) return true
        val lower = file.name.lowercase(Locale.US)
        return lower in setOf("makefile", "dockerfile", "readme", "license", "hosts", "fstab")
    }

    /** Pure case-insensitive substring grep returning 1-based `(lineNumber, trimmedSnippet)`. */
    fun grepText(text: String, query: String, maxMatches: Int = 1): List<Pair<Int, String>> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Int, String>>()
        val lines = text.lineSequence()
        var lineNo = 0
        for (line in lines) {
            lineNo++
            val idx = line.indexOf(needle, ignoreCase = true)
            if (idx >= 0) {
                val start = (idx - 35).coerceAtLeast(0)
                val end = (idx + needle.length + 75).coerceAtMost(line.length)
                val raw = line.substring(start, end).trim()
                val snippet = (if (start > 0) "…" else "") + raw + (if (end < line.length) "…" else "")
                out.add(lineNo to snippet)
                if (out.size >= maxMatches) break
            }
        }
        return out
    }

    suspend fun searchAdvanced(
        root: File,
        mode: DeepSearchMode,
        query: String,
        includeHidden: Boolean,
        maxResults: Int = 250,
        largeThresholdBytes: Long = 10L * 1024L * 1024L,
        recentWindowMs: Long = 24L * 3_600_000L,
        maxGrepFileBytes: Long = 2L * 1024L * 1024L,
    ): List<DeepSearchHit> = withContext(Dispatchers.IO) {
        val needle = query.trim().lowercase(Locale.US)
        if ((mode == DeepSearchMode.FILENAME || mode == DeepSearchMode.CONTENT) && needle.isEmpty()) {
            return@withContext emptyList()
        }
        val now = System.currentTimeMillis()
        val cutoffMs = now - recentWindowMs
        val results = ArrayList<DeepSearchHit>()
        val rootPath = root.absolutePath.trimEnd('/')
        val visited = HashSet<String>()
        val queue = ArrayDeque<File>()
        queue.add(root)

        while (queue.isNotEmpty() && results.size < maxResults) {
            currentCoroutineContext().ensureActive()
            val dir = queue.removeFirst()
            val canon = runCatching { dir.canonicalPath }.getOrNull() ?: continue
            if (!visited.add(canon)) continue
            val children = dir.listFiles() ?: continue
            for (f in children) {
                if (results.size >= maxResults) break
                val name = f.name
                if (!includeHidden && name.startsWith(".")) continue
                if (Files.isSymbolicLink(f.toPath())) continue
                val isDir = f.isDirectory
                val rel = f.absolutePath.removePrefix(rootPath).trimStart('/')

                when (mode) {
                    DeepSearchMode.FILENAME -> {
                        if (name.lowercase(Locale.US).contains(needle)) {
                            results += DeepSearchHit(f, rel, isDir, if (isDir) 0L else f.length(), lastModified = f.lastModified())
                        }
                    }
                    DeepSearchMode.CONTENT -> {
                        if (!isDir && f.isFile && isGrepableTextFile(f)) {
                            val len = f.length()
                            if (len in 1L..maxGrepFileBytes) {
                                val text = runCatching {
                                    FileInputStream(f).use { it.readBytes().toString(StandardCharsets.UTF_8) }
                                }.getOrNull()
                                if (text != null) {
                                    val hit = grepText(text, query, maxMatches = 1).firstOrNull()
                                    if (hit != null) {
                                        results += DeepSearchHit(
                                            file = f,
                                            relPath = rel,
                                            isDir = false,
                                            sizeBytes = len,
                                            lineNumber = hit.first,
                                            snippet = hit.second,
                                            lastModified = f.lastModified(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    DeepSearchMode.LARGE -> {
                        if (!isDir && f.isFile) {
                            val len = f.length()
                            if (len >= largeThresholdBytes && (needle.isEmpty() || name.lowercase(Locale.US).contains(needle))) {
                                results += DeepSearchHit(f, rel, false, len, lastModified = f.lastModified())
                            }
                        }
                    }
                    DeepSearchMode.RECENT -> {
                        if (!isDir && f.isFile) {
                            val mtime = f.lastModified()
                            if (mtime >= cutoffMs && (needle.isEmpty() || name.lowercase(Locale.US).contains(needle))) {
                                results += DeepSearchHit(f, rel, false, f.length(), lastModified = mtime)
                            }
                        }
                    }
                    DeepSearchMode.ENCRYPTED -> {
                        if (!isDir && f.isFile && name.lowercase(Locale.US).endsWith(".kaeru")) {
                            if (needle.isEmpty() || name.lowercase(Locale.US).contains(needle)) {
                                results += DeepSearchHit(f, rel, false, f.length(), lastModified = f.lastModified())
                            }
                        }
                    }
                }
                if (isDir) queue.addLast(f)
            }
        }

        when (mode) {
            DeepSearchMode.LARGE -> results.sortedByDescending { it.sizeBytes }
            DeepSearchMode.RECENT -> results.sortedByDescending { it.lastModified }
            else -> results.sortedWith(compareBy({ !it.isDir }, { it.relPath.lowercase(Locale.US) }))
        }
    }

    // ---------------------------------------------------------------- Lossless PNG Chunk Inspector & Stripper

    data class PngChunkInfo(
        val type: String,
        val length: Int,
        val isMetadata: Boolean,
        val preview: String,
    )

    data class PngMetadataReport(
        val chunks: List<PngChunkInfo>,
        val metadataEntries: List<Pair<String, String>>,
    ) {
        val metadataChunkCount: Int get() = chunks.count { it.isMetadata }
    }

    private fun readFullyChecked(dis: DataInputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        dis.readFully(buf)
        return buf
    }

    private fun decodeZlibBounded(data: ByteArray, offset: Int, maxOut: Int = 16 * 1024): String = runCatching {
        if (offset >= data.size) return ""
        InflaterInputStream(ByteArrayInputStream(data, offset, data.size - offset)).use { inf ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (out.size() < maxOut) {
                val n = inf.read(buf, 0, minOf(buf.size, maxOut - out.size()))
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toString(StandardCharsets.UTF_8.name())
        }
    }.getOrDefault("(compressed payload)")

    private fun parsePngMetadataChunk(type: String, data: ByteArray): Pair<String, String> = when (type) {
        "tEXt" -> {
            val nul = data.indexOf(0.toByte())
            if (nul in 1 until data.size) {
                val key = String(data, 0, nul, StandardCharsets.ISO_8859_1)
                val value = String(data, nul + 1, data.size - nul - 1, StandardCharsets.ISO_8859_1)
                "tEXt:$key" to value.take(200)
            } else {
                "tEXt" to String(data, StandardCharsets.ISO_8859_1).take(200)
            }
        }
        "zTXt" -> {
            val nul = data.indexOf(0.toByte())
            if (nul in 1 until data.size - 1) {
                val key = String(data, 0, nul, StandardCharsets.ISO_8859_1)
                val value = decodeZlibBounded(data, nul + 2)
                "zTXt:$key" to value.take(200)
            } else {
                "zTXt" to "(${data.size} bytes)"
            }
        }
        "iTXt" -> {
            val nul1 = data.indexOf(0.toByte())
            if (nul1 in 1 until data.size - 3) {
                val key = String(data, 0, nul1, StandardCharsets.ISO_8859_1)
                val compFlag = data[nul1 + 1].toInt() and 0xFF
                // skip compFlag (1) + compMethod (1), then langTag\0, translatedKey\0
                var pos = nul1 + 3
                while (pos < data.size && data[pos] != 0.toByte()) pos++
                pos++ // past langTag NUL
                while (pos < data.size && data[pos] != 0.toByte()) pos++
                pos++ // past translatedKey NUL
                val value = if (pos < data.size) {
                    if (compFlag == 1) decodeZlibBounded(data, pos)
                    else String(data, pos, data.size - pos, StandardCharsets.UTF_8)
                } else ""
                "iTXt:$key" to value.take(200)
            } else {
                "iTXt" to "(${data.size} bytes)"
            }
        }
        "eXIf" -> "eXIf" to "Embedded EXIF payload (${data.size} bytes)"
        "tIME" -> {
            if (data.size >= 7) {
                val year = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                val month = data[2].toInt() and 0xFF
                val day = data[3].toInt() and 0xFF
                val hour = data[4].toInt() and 0xFF
                val min = data[5].toInt() and 0xFF
                val sec = data[6].toInt() and 0xFF
                "tIME" to String.format(Locale.US, "%04d-%02d-%02d %02d:%02d:%02d UTC", year, month, day, hour, min, sec)
            } else {
                "tIME" to "(${data.size} bytes)"
            }
        }
        else -> type to "(${data.size} bytes)"
    }

    /** Parses PNG chunks and extracts all `tEXt`, `iTXt`, `zTXt`, `eXIf`, and `tIME` metadata. */
    fun inspectPngChunks(input: InputStream): PngMetadataReport {
        val dis = DataInputStream(input)
        val sig = readFullyChecked(dis, 8)
        require(sig.contentEquals(PNG_SIG)) { "Not a PNG image" }
        val chunks = ArrayList<PngChunkInfo>()
        val entries = ArrayList<Pair<String, String>>()
        while (true) {
            val len = try { dis.readInt() } catch (_: EOFException) { break }
            require(len >= 0 && len <= 64 * 1024 * 1024) { "Invalid PNG chunk length: $len" }
            val typeBytes = readFullyChecked(dis, 4)
            val type = String(typeBytes, StandardCharsets.US_ASCII)
            val isMeta = type in PNG_METADATA_CHUNKS
            if (isMeta && len <= 2 * 1024 * 1024) {
                val data = readFullyChecked(dis, len)
                dis.readInt() // CRC
                val pair = parsePngMetadataChunk(type, data)
                entries.add(pair)
                chunks.add(PngChunkInfo(type, len, true, "${pair.first} = ${pair.second}"))
            } else {
                // Skip payload + 4-byte CRC cleanly without allocating giant IDAT buffers
                var rem = len.toLong() + 4L
                val skipBuf = ByteArray(8192)
                while (rem > 0L) {
                    val n = dis.read(skipBuf, 0, minOf(rem, skipBuf.size.toLong()).toInt())
                    if (n < 0) throw EOFException("Truncated PNG chunk $type")
                    rem -= n
                }
                chunks.add(PngChunkInfo(type, len, isMeta, "$type ($len B)"))
                if (isMeta) entries.add(type to "($len bytes)")
            }
            if (type == "IEND") break
        }
        return PngMetadataReport(chunks, entries)
    }

    /**
     * Lossless PNG metadata stripper: copies signature and all image/color chunks byte-for-byte
     * while dropping `tEXt`, `iTXt`, `zTXt`, `eXIf`, and `tIME` chunks (and any post-IEND trailer).
     * Returns the number of metadata chunks removed.
     */
    fun stripPngMetadataChunks(input: InputStream, out: OutputStream): Int {
        val dis = DataInputStream(input)
        val sig = readFullyChecked(dis, 8)
        require(sig.contentEquals(PNG_SIG)) { "Not a PNG image" }
        out.write(sig)
        var removed = 0
        val copyBuf = ByteArray(64 * 1024)
        while (true) {
            val len = try { dis.readInt() } catch (_: EOFException) { break }
            require(len >= 0 && len <= 128 * 1024 * 1024) { "Invalid PNG chunk length: $len" }
            val typeBytes = readFullyChecked(dis, 4)
            val type = String(typeBytes, StandardCharsets.US_ASCII)
            val drop = type in PNG_METADATA_CHUNKS
            if (drop) {
                removed++
                var rem = len.toLong() + 4L
                while (rem > 0L) {
                    val n = dis.read(copyBuf, 0, minOf(rem, copyBuf.size.toLong()).toInt())
                    if (n < 0) throw EOFException("Truncated PNG chunk $type")
                    rem -= n
                }
            } else {
                out.write((len ushr 24) and 0xFF)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
                out.write(typeBytes)
                var rem = len.toLong() + 4L // data + original CRC
                while (rem > 0L) {
                    val n = dis.read(copyBuf, 0, minOf(rem, copyBuf.size.toLong()).toInt())
                    if (n < 0) throw EOFException("Truncated PNG chunk $type")
                    out.write(copyBuf, 0, n)
                    rem -= n
                }
            }
            if (type == "IEND") break
        }
        out.flush()
        return removed
    }

    /** Losslessly strips PNG metadata chunks to a clean copy or atomically in-place. */
    suspend fun stripPngFileLossless(src: File, overwrite: Boolean): Result<Pair<File, Int>> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(src.isFile) { "Not a regular file: ${src.name}" }
                val tmp = File(src.parentFile, ".clean_png_${src.name}.tmp")
                val removed: Int
                try {
                    BufferedInputStream(FileInputStream(src)).use { ins ->
                        FileOutputStream(tmp).use { fos ->
                            val bos = BufferedOutputStream(fos)
                            removed = stripPngMetadataChunks(ins, bos)
                            bos.flush()
                            fos.fd.sync()
                        }
                    }
                } catch (t: Throwable) {
                    tmp.delete()
                    throw t
                }
                val dst = if (overwrite) {
                    if (!tmp.renameTo(src)) {
                        tmp.delete()
                        error("Could not replace ${src.name}")
                    }
                    src
                } else {
                    val target = CryptoOps.uniqueFile(src.parentFile, "${src.nameWithoutExtension}_clean.png")
                    if (!tmp.renameTo(target)) {
                        tmp.delete()
                        error("Could not write ${target.name}")
                    }
                    target
                }
                dst to removed
            }
        }

    // ---------------------------------------------------------------- PDF /Info Metadata Inspector

    data class PdfMetadataReport(
        val version: String?,
        val entries: List<Pair<String, String>>,
        val hasXmp: Boolean,
    )

    private val PDF_INFO_KEYS = listOf(
        "Title", "Author", "Subject", "Keywords", "Creator", "Producer", "CreationDate", "ModDate",
    )

    private fun decodePdfHexString(hex: String): String {
        val clean = hex.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val padded = if (clean.length % 2 == 1) clean + "0" else clean
        val bytes = ByteArray(padded.length / 2)
        for (i in bytes.indices) {
            val hi = Character.digit(padded[i * 2], 16)
            val lo = Character.digit(padded[i * 2 + 1], 16)
            bytes[i] = ((hi shl 4) or lo).toByte()
        }
        return if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        } else {
            String(bytes, StandardCharsets.ISO_8859_1)
        }
    }

    private fun unescapePdfLiteral(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                val next = raw[i + 1]
                when (next) {
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    '(', ')', '\\' -> sb.append(next)
                    else -> sb.append(next)
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    fun inspectPdfMetadata(bytes: ByteArray): PdfMetadataReport? {
        if (!asciiStartWith(bytes, "%PDF-")) return null
        val text = String(bytes, StandardCharsets.ISO_8859_1)
        val version = Regex("^%PDF-([0-9]+\\.[0-9]+)").find(text)?.groupValues?.get(1)
        val entries = ArrayList<Pair<String, String>>()
        for (key in PDF_INFO_KEYS) {
            // Match either /Key (literal string) or /Key <hex string>
            val litRegex = Regex("/$key\\s*\\(([^\\\\)]*(?:\\\\.[^\\\\)]*)*)\\)")
            val litMatch = litRegex.find(text)
            if (litMatch != null) {
                val v = unescapePdfLiteral(litMatch.groupValues[1]).trim()
                if (v.isNotEmpty()) {
                    entries.add("/$key" to v.take(240))
                    continue
                }
            }
            val hexRegex = Regex("/$key\\s*<([0-9A-Fa-f\\s]+)>")
            val hexMatch = hexRegex.find(text)
            if (hexMatch != null) {
                val v = decodePdfHexString(hexMatch.groupValues[1]).trim()
                if (v.isNotEmpty()) {
                    entries.add("/$key" to v.take(240))
                }
            }
        }
        val hasXmp = text.contains("<x:xmpmeta", ignoreCase = true) || text.contains("/Metadata")
        return PdfMetadataReport(version, entries, hasXmp)
    }

    fun inspectPdfMetadata(file: File): PdfMetadataReport? {
        if (!file.isFile) return null
        val len = file.length()
        if (len < 8L) return null
        val window = 256 * 1024
        val bytes = runCatching {
            if (len <= window * 2L) {
                FileInputStream(file).use { it.readBytes() }
            } else {
                val out = ByteArray(window * 2)
                RandomAccessFile(file, "r").use { raf ->
                    raf.readFully(out, 0, window)
                    raf.seek(len - window)
                    raf.readFully(out, window, window)
                }
                out
            }
        }.getOrNull() ?: return null
        return inspectPdfMetadata(bytes)
    }

    // ---------------------------------------------------------------- Batch Folder Metadata Scanner & Scrubber

    data class MetadataScanItem(
        val file: File,
        val relPath: String,
        val format: String,
        val gps: String?,
        val tagCount: Int,
        val summary: String,
    )

    data class BatchMetadataScan(
        val root: File,
        val totalImages: Int,
        val leakingItems: List<MetadataScanItem>,
        val gpsCount: Int,
    )

    private val BATCH_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp")

    private val SCAN_EXIF_KEYS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_USER_COMMENT,
        "CameraOwnerName", "BodySerialNumber", "LensMake", "LensModel",
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE,
    )

    suspend fun scanFolderMetadata(
        root: File,
        includeHidden: Boolean = false,
        maxImages: Int = 500,
    ): Result<BatchMetadataScan> = withContext(Dispatchers.IO) {
        runCatching {
            require(root.isDirectory) { "Not a directory: ${root.name}" }
            val rootPath = root.absolutePath.trimEnd('/')
            val visited = HashSet<String>()
            val queue = ArrayDeque<File>()
            queue.add(root)
            val leaking = ArrayList<MetadataScanItem>()
            var totalImages = 0
            var gpsCount = 0

            while (queue.isNotEmpty() && totalImages < maxImages) {
                currentCoroutineContext().ensureActive()
                val dir = queue.removeFirst()
                val canon = runCatching { dir.canonicalPath }.getOrNull() ?: continue
                if (!visited.add(canon)) continue
                val children = dir.listFiles() ?: continue
                for (f in children) {
                    if (totalImages >= maxImages) break
                    if (!includeHidden && f.name.startsWith(".")) continue
                    if (Files.isSymbolicLink(f.toPath())) continue
                    if (f.isDirectory) {
                        queue.addLast(f)
                    } else if (f.isFile && f.extension.lowercase(Locale.US) in BATCH_IMAGE_EXTS) {
                        totalImages++
                        val rel = f.absolutePath.removePrefix(rootPath).trimStart('/')
                        val ext = f.extension.lowercase(Locale.US)
                        var gps: String? = null
                        var tagCount = 0
                        val highlights = ArrayList<String>()

                        runCatching {
                            val e = ExifInterface(f.absolutePath)
                            val ll = FloatArray(2)
                            if (@Suppress("DEPRECATION") e.getLatLong(ll)) {
                                gps = String.format(Locale.US, "%.5f, %.5f", ll[0], ll[1])
                                highlights.add("GPS")
                            }
                            for (k in SCAN_EXIF_KEYS) {
                                val v = e.getAttribute(k)
                                if (!v.isNullOrBlank()) {
                                    tagCount++
                                    if ((k == ExifInterface.TAG_MAKE || k == ExifInterface.TAG_MODEL) && highlights.size < 3) {
                                        highlights.add(v.trim())
                                    }
                                }
                            }
                        }

                        if (ext == "png") {
                            val pngRep = runCatching { FileInputStream(f).buffered().use { inspectPngChunks(it) } }.getOrNull()
                            if (pngRep != null && pngRep.metadataEntries.isNotEmpty()) {
                                tagCount += pngRep.metadataEntries.size
                                highlights.add("${pngRep.metadataEntries.size} PNG chunks")
                            }
                        }

                        if (gps != null || tagCount > 0) {
                            if (gps != null) gpsCount++
                            val summary = highlights.distinct().joinToString(" · ").ifBlank { "$tagCount tags" }
                            leaking.add(MetadataScanItem(f, rel, ext.uppercase(Locale.US), gps, tagCount, summary))
                        }
                    }
                }
            }
            BatchMetadataScan(
                root = root,
                totalImages = totalImages,
                leakingItems = leaking.sortedWith(compareBy({ it.gps == null }, { -it.tagCount }, { it.relPath })),
                gpsCount = gpsCount,
            )
        }
    }

    /**
     * Scrubs [files]. Defaults to creating `_clean` copies (`overwriteOriginals = false`) so originals
     * are never silently destroyed. PNG files use lossless chunk stripping; JPEGs/WebPs use CryptoOps.
     */
    suspend fun batchScrubImages(
        files: List<File>,
        overwriteOriginals: Boolean = false,
    ): Result<Pair<Int, List<String>>> = withContext(Dispatchers.IO) {
        runCatching {
            var ok = 0
            val errors = ArrayList<String>()
            for (f in files) {
                currentCoroutineContext().ensureActive()
                val res = if (detectMagic(f).id == "PNG") {
                    stripPngFileLossless(f, overwrite = overwriteOriginals).map { it.first }
                } else {
                    CryptoOps.stripImageMetadata(f, overwrite = overwriteOriginals)
                }
                if (res.isSuccess) ok++
                else errors.add("${f.name}: ${res.exceptionOrNull()?.message ?: "failed"}")
            }
            ok to errors
        }
    }
}
