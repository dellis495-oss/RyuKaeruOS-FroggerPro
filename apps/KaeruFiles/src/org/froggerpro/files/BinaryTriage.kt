// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin offline Binary Triage, Stego/Polyglot Inspector, ELF Hardening Checker,
// and Verifiable Secure-Wipe Receipt generator. Byte-for-byte parity with Linux kaeru_files_core.py.
package org.froggerpro.files

import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ln

object BinaryTriage {
    const val TRIAGE_MAX_BYTES: Int = 16 * 1024 * 1024
    const val ENTROPY_WINDOW_BYTES: Int = 4096
    const val WIPE_RECEIPT_FORMAT: String = "ryu-wipe-receipt-v1"

    private data class Sig(
        val id: String,
        val magic: ByteArray,
        val offset: Int,
        val label: String,
        val expectedExts: Set<String>,
    )

    private val SIGNATURES = listOf(
        Sig("ELF", byteArrayOf(0x7F, 0x45, 0x4C, 0x46), 0, "ELF Executable / Library", setOf("elf", "so", "bin", "out", "o", "axf", "ko")),
        Sig("PE", byteArrayOf(0x4D, 0x5A), 0, "PE / Windows Executable", setOf("exe", "dll", "sys", "scr", "ocx")),
        Sig("MACHO", byteArrayOf(0xFE.toByte(), 0xED.toByte(), 0xFA.toByte(), 0xCE.toByte()), 0, "Mach-O 32-bit Binary", setOf("macho", "dylib", "o", "bin")),
        Sig("MACHO", byteArrayOf(0xCE.toByte(), 0xFA.toByte(), 0xED.toByte(), 0xFE.toByte()), 0, "Mach-O 32-bit Binary (LE)", setOf("macho", "dylib", "o", "bin")),
        Sig("MACHO", byteArrayOf(0xFE.toByte(), 0xED.toByte(), 0xFA.toByte(), 0xCF.toByte()), 0, "Mach-O 64-bit Binary", setOf("macho", "dylib", "o", "bin")),
        Sig("MACHO", byteArrayOf(0xCF.toByte(), 0xFA.toByte(), 0xED.toByte(), 0xFE.toByte()), 0, "Mach-O 64-bit Binary (LE)", setOf("macho", "dylib", "o", "bin")),
        Sig("MACHO", byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte()), 0, "Mach-O Universal / Java Class", setOf("macho", "dylib", "class", "bin")),
        Sig("ZIP", byteArrayOf(0x50, 0x4B, 0x03, 0x04), 0, "ZIP / APK / JAR Archive", setOf("zip", "apk", "jar", "aar", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "xapk", "apks", "whl")),
        Sig("ZIP", byteArrayOf(0x50, 0x4B, 0x05, 0x06), 0, "ZIP / APK / JAR Archive", setOf("zip", "apk", "jar", "aar")),
        Sig("ZIP", byteArrayOf(0x50, 0x4B, 0x07, 0x08), 0, "ZIP / APK / JAR Archive", setOf("zip", "apk", "jar", "aar")),
        Sig("PNG", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), 0, "PNG Image", setOf("png")),
        Sig("JPEG", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), 0, "JPEG Image", setOf("jpg", "jpeg", "jpe", "jfif")),
        Sig("PDF", byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D), 0, "PDF Document", setOf("pdf")),
        Sig("SQLITE", "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII), 0, "SQLite 3 Database", setOf("db", "sqlite", "sqlite3", "db3", "s3db")),
        Sig("GZIP", byteArrayOf(0x1F, 0x8B.toByte()), 0, "GZIP Compressed Stream", setOf("gz", "tgz", "gzip")),
        Sig("TAR", "ustar".toByteArray(Charsets.US_ASCII), 257, "POSIX TAR Archive", setOf("tar")),
        Sig("SCRIPT", byteArrayOf(0x23, 0x21), 0, "Script (Shebang)", setOf("sh", "bash", "zsh", "py", "pl", "rb", "lua", "awk", "js", "php")),
    )

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val PDF_SIG = byteArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D)
    private val PDF_EOF = "%%EOF".toByteArray(Charsets.US_ASCII)
    private val SAFE_NAME_RE = Regex("[^A-Za-z0-9._-]+")
    private val SHA256_RE = Regex("^[0-9a-f]{64}$")
    private val UTC_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    data class TriageMagic(
        val id: String,
        val label: String,
        val expectedExts: List<String>,
        val extensionMismatch: Boolean,
    )

    data class EntropyProfile(
        val whole: Double,
        val peakWindow: Double,
        val minWindow: Double,
        val windowCount: Int,
        val windowBytes: Int,
    )

    data class TrailingPayloadReport(
        val containerType: String,
        val markerOffset: Int?,
        val trailingBytes: Int,
        val trailingEntropy: Double,
        val trailingMagic: String?,
        val polyglotWarning: Boolean,
        val truncated: Boolean,
    )

    data class ElfHardeningReport(
        val valid: Boolean,
        val elfClass: Int = 0,
        val endian: String = "",
        val elfType: String = "",
        val isPie: Boolean = false,
        val hasGnuStack: Boolean = false,
        val nxEnabled: Boolean = false,
        val hasRelro: Boolean = false,
        val hasSections: Boolean = false,
        val stripped: Boolean = false,
        val error: String = "",
    ) {
        /** Object files, kernel modules and core dumps are never started, so they carry none of these protections. */
        val hardeningApplies: Boolean get() = valid && (elfType == "ET_EXEC" || elfType == "ET_DYN")
    }

    data class TriageReport(
        val name: String,
        val size: Int,
        val sha256: String,
        val magic: TriageMagic,
        val entropy: EntropyProfile,
        val trailing: TrailingPayloadReport,
        val elf: ElfHardeningReport?,
        val warnings: List<String>,
    )

    data class WipeReceipt(
        val format: String,
        val originalBytes: Long,
        val passes: Int,
        val preWipeSha256: String,
        val sanitizedName: String,
        val timestampUtc: String,
        val verified: Boolean,
    ) {
        fun toCanonicalJson(): String =
            "{" +
                "\"format\":\"${escapeJson(format)}\"," +
                "\"original_bytes\":$originalBytes," +
                "\"passes\":$passes," +
                "\"pre_wipe_sha256\":\"${escapeJson(preWipeSha256)}\"," +
                "\"sanitized_name\":\"${escapeJson(sanitizedName)}\"," +
                "\"timestamp_utc\":\"${escapeJson(timestampUtc)}\"," +
                "\"verified\":$verified" +
                "}"
    }

    private fun escapeJson(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun matchesAt(data: ByteArray, prefix: ByteArray, offset: Int): Boolean {
        if (offset < 0 || data.size < offset + prefix.size) return false
        for (i in prefix.indices) {
            if (data[offset + i] != prefix[i]) return false
        }
        return true
    }

    private fun extOf(filename: String): String {
        val base = filename.replace('\\', '/').substringAfterLast('/')
        val trimmed = base.trimStart('.')
        val dot = trimmed.lastIndexOf('.')
        if (dot < 0 || dot == trimmed.lastIndex) return ""
        return trimmed.substring(dot + 1).lowercase(Locale.US)
    }

    private fun round4(v: Double): Double = kotlin.math.round(v * 10000.0) / 10000.0

    fun sha256Hex(data: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-256").digest(data)
        return d.joinToString("") { "%02x".format(it) }
    }

    fun shannonEntropy(data: ByteArray, start: Int = 0, end: Int = data.size): Double {
        val n = (end - start).coerceAtLeast(0)
        if (n == 0) return 0.0
        val counts = IntArray(256)
        for (i in start until end) counts[data[i].toInt() and 0xFF]++
        var h = 0.0
        for (c in counts) {
            if (c > 0) {
                val p = c.toDouble() / n.toDouble()
                h -= p * (ln(p) / ln(2.0))
            }
        }
        return if (h < 0.0) 0.0 else h
    }

    fun detectMagic(data: ByteArray, filename: String = ""): TriageMagic {
        val ext = extOf(filename)
        if (data.isEmpty()) return TriageMagic("EMPTY", "Empty File", emptyList(), false)
        for (sig in SIGNATURES) {
            if (matchesAt(data, sig.magic, sig.offset)) {
                val mismatch = ext.isNotEmpty() && ext !in sig.expectedExts
                return TriageMagic(sig.id, sig.label, sig.expectedExts.toList(), mismatch)
            }
        }
        return TriageMagic("UNKNOWN", "Unknown / Raw Data", emptyList(), false)
    }

    fun entropyProfile(data: ByteArray, windowBytes: Int = ENTROPY_WINDOW_BYTES): EntropyProfile {
        require(windowBytes > 0) { "Entropy window size must be positive" }
        if (data.isEmpty()) return EntropyProfile(0.0, 0.0, 0.0, 0, windowBytes)
        val whole = round4(shannonEntropy(data))
        var peak = Double.MIN_VALUE
        var min = Double.MAX_VALUE
        var count = 0
        var off = 0
        while (off < data.size) {
            val end = minOf(off + windowBytes, data.size)
            val w = shannonEntropy(data, off, end)
            if (w > peak) peak = w
            if (w < min) min = w
            count++
            off = end
        }
        return EntropyProfile(whole, round4(peak), round4(min), count, windowBytes)
    }

    private fun u16(data: ByteArray, off: Int, le: Boolean): Int {
        val b0 = data[off].toInt() and 0xFF
        val b1 = data[off + 1].toInt() and 0xFF
        return if (le) b0 or (b1 shl 8) else (b0 shl 8) or b1
    }

    private fun u32(data: ByteArray, off: Int, le: Boolean): Long {
        val b0 = (data[off].toLong() and 0xFFL)
        val b1 = (data[off + 1].toLong() and 0xFFL)
        val b2 = (data[off + 2].toLong() and 0xFFL)
        val b3 = (data[off + 3].toLong() and 0xFFL)
        return if (le) b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        else (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
    }

    private fun u64(data: ByteArray, off: Int, le: Boolean): Long {
        val lo = u32(data, off, le)
        val hi = u32(data, off + 4, le)
        return if (le) (hi shl 32) or lo else (lo shl 32) or hi
    }

    private fun findJpegEnd(data: ByteArray): Int? {
        if (data.size < 4 || (data[0].toInt() and 0xFF) != 0xFF || (data[1].toInt() and 0xFF) != 0xD8) return null
        var i = 2
        val n = data.size
        var inScan = false
        while (i < n) {
            if (inScan) {
                if ((data[i].toInt() and 0xFF) != 0xFF) {
                    i++
                    continue
                }
                while (i < n && (data[i].toInt() and 0xFF) == 0xFF) i++
                if (i >= n) return null
                val marker = data[i].toInt() and 0xFF
                i++
                if (marker == 0x00 || marker in 0xD0..0xD7) continue
                if (marker == 0xD9) return i
                inScan = false
                if (i + 2 > n) return null
                val segLen = u16(data, i, false)
                if (segLen < 2 || i + segLen > n) return null
                i += segLen
                continue
            }
            if ((data[i].toInt() and 0xFF) != 0xFF) return null
            while (i < n && (data[i].toInt() and 0xFF) == 0xFF) i++
            if (i >= n) return null
            val marker = data[i].toInt() and 0xFF
            i++
            if (marker == 0xD9) return i
            if (marker == 0x01 || marker in 0xD0..0xD7) continue
            if (i + 2 > n) return null
            val segLen = u16(data, i, false)
            if (segLen < 2 || i + segLen > n) return null
            i += segLen
            if (marker == 0xDA) inScan = true
        }
        return null
    }

    private fun findPngEnd(data: ByteArray): Int? {
        if (data.size < 20 || !matchesAt(data, PNG_SIG, 0)) return null
        var i = 8
        val n = data.size
        while (i + 12 <= n) {
            val length = u32(data, i, false)
            if (length < 0 || i + 12L + length > n.toLong()) return null
            val isIend = data[i + 4] == 'I'.code.toByte() &&
                data[i + 5] == 'E'.code.toByte() &&
                data[i + 6] == 'N'.code.toByte() &&
                data[i + 7] == 'D'.code.toByte()
            val end = i + 12 + length.toInt()
            if (isIend) return end
            i = end
        }
        return null
    }

    private fun findPdfEnd(data: ByteArray): Int? {
        if (!matchesAt(data, PDF_SIG, 0)) return null
        var pos = -1
        for (i in (data.size - PDF_EOF.size) downTo 0) {
            if (matchesAt(data, PDF_EOF, i)) {
                pos = i
                break
            }
        }
        if (pos < 0) return null
        var end = pos + PDF_EOF.size
        while (end < data.size) {
            val b = data[end].toInt() and 0xFF
            if (b == 0x0D || b == 0x0A || b == 0x20 || b == 0x09) end++ else break
        }
        return end
    }

    fun detectTrailingPayload(data: ByteArray): TrailingPayloadReport {
        val ctype: String
        val endOff: Int?
        when {
            data.size >= 2 && (data[0].toInt() and 0xFF) == 0xFF && (data[1].toInt() and 0xFF) == 0xD8 -> {
                ctype = "JPEG"
                endOff = findJpegEnd(data)
            }
            matchesAt(data, PNG_SIG, 0) -> {
                ctype = "PNG"
                endOff = findPngEnd(data)
            }
            matchesAt(data, PDF_SIG, 0) -> {
                ctype = "PDF"
                endOff = findPdfEnd(data)
            }
            else -> return TrailingPayloadReport("NONE", null, 0, 0.0, null, false, false)
        }
        if (endOff == null) {
            return TrailingPayloadReport(ctype, null, 0, 0.0, null, false, true)
        }
        val tailLen = data.size - endOff
        val tailEnt = if (tailLen > 0) round4(shannonEntropy(data, endOff, data.size)) else 0.0
        val tailMagic = if (tailLen > 0) {
            val tail = data.copyOfRange(endOff, data.size)
            val m = detectMagic(tail)
            if (m.id != "UNKNOWN") m.id else null
        } else null
        return TrailingPayloadReport(ctype, endOff, tailLen, tailEnt, tailMagic, tailLen > 0, false)
    }

    fun inspectElfHardening(data: ByteArray): ElfHardeningReport? {
        if (data.size < 52 || !matchesAt(data, byteArrayOf(0x7F, 0x45, 0x4C, 0x46), 0)) return null
        val eiClass = data[4].toInt() and 0xFF
        val eiData = data[5].toInt() and 0xFF
        if ((eiClass != 1 && eiClass != 2) || (eiData != 1 && eiData != 2)) {
            return ElfHardeningReport(valid = false, error = "Unsupported ELF class or endianness")
        }
        val le = eiData == 1
        val is64 = eiClass == 2
        if (is64 && data.size < 64) {
            return ElfHardeningReport(valid = false, error = "Truncated ELF64 header")
        }

        val eType: Int
        val ePhoff: Long
        val eShoff: Long
        val ePhentsize: Int
        val ePhnum: Int
        val eShentsize: Int
        val eShnum: Int
        val minPh: Int
        val minSh: Int

        if (is64) {
            eType = u16(data, 16, le)
            ePhoff = u64(data, 32, le)
            eShoff = u64(data, 40, le)
            ePhentsize = u16(data, 54, le)
            ePhnum = u16(data, 56, le)
            eShentsize = u16(data, 58, le)
            eShnum = u16(data, 60, le)
            minPh = 56
            minSh = 64
        } else {
            eType = u16(data, 16, le)
            ePhoff = u32(data, 28, le)
            eShoff = u32(data, 32, le)
            ePhentsize = u16(data, 42, le)
            ePhnum = u16(data, 44, le)
            eShentsize = u16(data, 46, le)
            eShnum = u16(data, 48, le)
            minPh = 32
            minSh = 40
        }

        val elfType = when (eType) {
            1 -> "ET_REL"
            2 -> "ET_EXEC"
            3 -> "ET_DYN"
            4 -> "ET_CORE"
            else -> "0x%04x".format(Locale.US, eType)
        }
        val isPie = eType == 3

        var hasGnuStack = false
        var stackExec = false
        var hasRelro = false
        if (ePhnum in 1..1024 && ePhentsize >= minPh && ePhoff >= 0 &&
            ePhoff + ePhnum.toLong() * ePhentsize.toLong() <= data.size.toLong()
        ) {
            for (idx in 0 until ePhnum) {
                val off = (ePhoff + idx.toLong() * ePhentsize.toLong()).toInt()
                val pType = u32(data, off, le)
                val pFlags = if (is64) u32(data, off + 4, le) else u32(data, off + 24, le)
                if (pType == 0x6474E551L) { // PT_GNU_STACK
                    hasGnuStack = true
                    stackExec = (pFlags and 0x1L) != 0L
                } else if (pType == 0x6474E552L) { // PT_GNU_RELRO
                    hasRelro = true
                }
            }
        }

        var hasSections = false
        var hasSymtab = false
        if (eShnum in 1..4096 && eShentsize >= minSh && eShoff >= 0 &&
            eShoff + eShnum.toLong() * eShentsize.toLong() <= data.size.toLong()
        ) {
            hasSections = true
            for (idx in 0 until eShnum) {
                val off = (eShoff + idx.toLong() * eShentsize.toLong()).toInt()
                val shType = u32(data, off + 4, le)
                if (shType == 2L) { // SHT_SYMTAB
                    hasSymtab = true
                    break
                }
            }
        }

        return ElfHardeningReport(
            valid = true,
            elfClass = if (is64) 64 else 32,
            endian = if (le) "le" else "be",
            elfType = elfType,
            isPie = isPie,
            hasGnuStack = hasGnuStack,
            nxEnabled = hasGnuStack && !stackExec,
            hasRelro = hasRelro,
            hasSections = hasSections,
            stripped = !hasSymtab,
        )
    }

    fun triageBytes(data: ByteArray, filename: String = ""): TriageReport {
        require(data.size <= TRIAGE_MAX_BYTES) { "File exceeds ${TRIAGE_MAX_BYTES / (1024 * 1024)} MiB triage limit" }
        val magic = detectMagic(data, filename)
        val ent = entropyProfile(data)
        val trailing = detectTrailingPayload(data)
        val elf = inspectElfHardening(data)
        val warnings = mutableListOf<String>()
        if (magic.extensionMismatch) {
            warnings += "Extension mismatch: contents look like ${magic.id} (${magic.label})"
        }
        if (trailing.polyglotWarning) {
            val suffix = if (trailing.trailingMagic != null) " (trailing magic: ${trailing.trailingMagic})" else ""
            warnings += "Polyglot/trailing payload: ${trailing.trailingBytes} bytes after ${trailing.containerType} end$suffix"
        }
        if (trailing.truncated) {
            warnings += "Truncated ${trailing.containerType} container (end marker missing)"
        }
        if (elf != null && elf.hardeningApplies) {
            if (!elf.isPie) warnings += "ELF is not PIE (ET_DYN)"
            if (!elf.nxEnabled) warnings += "ELF stack is executable or missing PT_GNU_STACK"
            if (!elf.hasRelro) warnings += "ELF is missing PT_GNU_RELRO"
        }
        return TriageReport(
            name = filename,
            size = data.size,
            sha256 = sha256Hex(data),
            magic = magic,
            entropy = ent,
            trailing = trailing,
            elf = elf,
            warnings = warnings,
        )
    }

    fun triageFile(file: File): TriageReport {
        val path = file.toPath()
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            "Refusing symlink or non-regular file"
        }
        val size = Files.size(path)
        require(size <= TRIAGE_MAX_BYTES.toLong()) {
            "File exceeds ${TRIAGE_MAX_BYTES / (1024 * 1024)} MiB triage limit"
        }
        val data = FileInputStream(file).use { input ->
            val buf = ByteArray(size.toInt())
            var off = 0
            while (off < buf.size) {
                val n = input.read(buf, off, buf.size - off)
                if (n <= 0) break
                off += n
            }
            if (off == buf.size) buf else buf.copyOf(off)
        }
        return triageBytes(data, file.name)
    }

    fun sanitizeReceiptName(name: String): String {
        val base = name.replace('\\', '/').substringAfterLast('/').trim()
        val cleaned = SAFE_NAME_RE.replace(base, "_").trim('.', '_')
        return (if (cleaned.isEmpty()) "file" else cleaned).take(128)
    }

    fun buildWipeReceipt(
        filename: String,
        originalBytes: Long,
        preWipeSha256: String,
        passes: Int,
        verified: Boolean,
        timestampUtc: String? = null,
    ): WipeReceipt {
        require(originalBytes >= 0L) { "originalBytes must be non-negative" }
        require(passes in 1..35) { "passes must be between 1 and 35" }
        val digest = preWipeSha256.trim().lowercase(Locale.US)
        require(SHA256_RE.matches(digest)) { "preWipeSha256 must be 64 lowercase hex characters" }
        val ts = timestampUtc ?: UTC_FMT.format(Instant.now())
        return WipeReceipt(
            format = WIPE_RECEIPT_FORMAT,
            originalBytes = originalBytes,
            passes = passes,
            preWipeSha256 = digest,
            sanitizedName = sanitizeReceiptName(filename),
            timestampUtc = ts,
            verified = verified,
        )
    }
}
