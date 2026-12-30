// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cryptographic primitives, metadata scrubber, and LUKS2 vault bridge for KaeruFiles.
package org.froggerpro.files

import org.froggerpro.common.KaeruRoot
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object CryptoOps {
    // v1: MAGIC1 | salt | iv | ciphertext+tag, PBKDF2 120k (decrypt only).
    // v2: MAGIC2 | iterations (u32 BE) | salt | iv | ciphertext+tag; the whole header is GCM AAD.
    private val MAGIC1 = "KAERUENC1".toByteArray(Charsets.US_ASCII) // 9 bytes
    private val MAGIC2 = "KAERUENC2".toByteArray(Charsets.US_ASCII) // 9 bytes
    // v3: MAGIC3 | iterations (u32) | chunk size (u32) | salt | nonce prefix (7) | chunks, each
    //     AES-GCM(chunk) with nonce prefix||index||lastFlag and the header as AAD.
    private val MAGIC3 = "KAERUENC3".toByteArray(Charsets.US_ASCII) // 9 bytes
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val V1_ITERS = 120_000
    /** OWASP 2023 guidance for PBKDF2-HMAC-SHA256 (same as selinux-switch). */
    private const val PBKDF2_ITERS = 600_000
    private const val MAX_ITERS = 10_000_000
    const val MIN_PASSPHRASE = 8

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        var bytes: ByteArray? = null
        return try {
            bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
            bytes?.fill(0)
        }
    }

    /** v3 chunk size: plaintext bytes per AEAD chunk (64 KiB). */
    private const val CHUNK = 64 * 1024
    private const val NONCE_PREFIX_LEN = 7
    private const val TAG_LEN = TAG_BITS / 8

    private fun u32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    /** STREAM nonce: prefix(7) || chunk counter (u32 BE) || last-chunk flag (1). */
    private fun chunkNonce(prefix: ByteArray, index: Int, last: Boolean): ByteArray =
        prefix + u32(index) + byteArrayOf(if (last) 1 else 0)

    /** Returns a file in [dir] named [name] or "base (n).ext" that does not exist yet. */
    fun uniqueFile(dir: File?, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var n = 1
        while (f.exists()) { f = File(dir, "$base ($n)$ext"); n++ }
        return f
    }

    /** Reads up to [buf].size bytes; fewer only at end of stream. */
    private fun readBlock(input: java.io.InputStream, buf: ByteArray): Int {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n <= 0) break
            off += n
        }
        return off
    }

    /**
     * Encrypt [src] into [src].kaeru using KAERUENC3: AES-256-GCM in 64 KiB chunks (STREAM
     * construction, so memory use is constant and truncation/reordering is detected), key from
     * PBKDF2-HMAC-SHA256 600k, the whole header as AAD of every chunk.
     * The output is written to a temp file, decrypted once to verify it, then renamed; only then
     * is the original shredded (if asked).
     */
    suspend fun encryptFile(src: File, passphrase: String, shredOriginal: Boolean): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(src.isFile) { "Not a regular file: ${src.name}" }
                require(passphrase.length >= MIN_PASSPHRASE) { "Use a passphrase of at least $MIN_PASSPHRASE characters" }
                val dst = File(src.parentFile, src.name + ".kaeru")
                require(!dst.exists()) { "${dst.name} already exists; rename or remove it first" }
                val parent = src.parentFile ?: error("No parent directory")
                val tmp = File.createTempFile(".${dst.name}.", ".tmp", parent)
                val passChars = passphrase.toCharArray()
                try {
                    FileInputStream(src).use { input ->
                        FileOutputStream(tmp).use { out ->
                            encryptStream(input, out, passChars, PBKDF2_ITERS)
                            out.fd.sync()
                        }
                    }
                    // Verify before anything is destroyed: the file must decrypt to the same SHA-256.
                    val want = sha256(src)
                    val got = FileInputStream(tmp).use { decryptToDigest(it, passChars) }
                    check(want.contentEquals(got)) { "Verification failed; original kept" }
                    check(tmp.renameTo(dst)) { "Failed to write ${dst.name}" }
                } catch (e: Throwable) {
                    tmp.delete()
                    throw e
                } finally {
                    passChars.fill('\u0000')
                }
                if (shredOriginal) shredFile(src).getOrThrow()
                dst
            }
        }

    /** Writes a KAERUENC3 stream. Exposed for tests. */
    fun encryptStream(input: java.io.InputStream, out: java.io.OutputStream, password: CharArray, iterations: Int) {
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val prefix = ByteArray(NONCE_PREFIX_LEN).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt, iterations)
        val header = MAGIC3 + u32(iterations) + u32(CHUNK) + salt + prefix
        out.write(header)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        var cur = ByteArray(CHUNK)
        var next = ByteArray(CHUNK)
        var curLen = readBlock(input, cur)
        var index = 0
        while (true) {
            val nextLen = if (curLen == CHUNK) readBlock(input, next) else 0
            val last = nextLen == 0
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, chunkNonce(prefix, index, last)))
            cipher.updateAAD(header)
            out.write(cipher.doFinal(cur, 0, curLen))
            if (last) break
            check(index < Int.MAX_VALUE) { "File too large" }
            index++
            val t = cur; cur = next; next = t
            curLen = nextLen
        }
    }

    private class Header(val version: Int, val iterations: Int, val chunk: Int, val salt: ByteArray, val ivOrPrefix: ByteArray, val bytes: ByteArray)

    private fun readHeader(input: DataInputStream): Header {
        try {
            val magic = ByteArray(MAGIC1.size)
            input.readFully(magic)
            return when {
                magic.contentEquals(MAGIC3) -> {
                    val iters = input.readInt(); val chunk = input.readInt()
                    require(iters in 1..MAX_ITERS && chunk in 1..(16 shl 20)) { "Invalid KAERUENC3 header" }
                    val salt = ByteArray(SALT_LEN).also { input.readFully(it) }
                    val prefix = ByteArray(NONCE_PREFIX_LEN).also { input.readFully(it) }
                    Header(3, iters, chunk, salt, prefix, MAGIC3 + u32(iters) + u32(chunk) + salt + prefix)
                }
                magic.contentEquals(MAGIC2) -> {
                    val iters = input.readInt()
                    require(iters in 1..MAX_ITERS) { "Invalid KAERUENC2 header" }
                    val salt = ByteArray(SALT_LEN).also { input.readFully(it) }
                    val iv = ByteArray(IV_LEN).also { input.readFully(it) }
                    Header(2, iters, 0, salt, iv, MAGIC2 + u32(iters) + salt + iv)
                }
                magic.contentEquals(MAGIC1) -> {
                    val salt = ByteArray(SALT_LEN).also { input.readFully(it) }
                    val iv = ByteArray(IV_LEN).also { input.readFully(it) }
                    Header(1, V1_ITERS, 0, salt, iv, ByteArray(0))
                }
                else -> throw IllegalArgumentException("Not a KaeruFiles encrypted file")
            }
        } catch (e: java.io.EOFException) {
            throw IllegalArgumentException("Truncated header")
        }
    }

    /** Decrypts any KAERUENC1/2/3 stream into [out]. Throws on wrong passphrase, tampering or truncation. */
    fun decryptStream(raw: java.io.InputStream, out: java.io.OutputStream, password: CharArray) {
        val input = DataInputStream(raw)
        val h = readHeader(input)
        val key = deriveKey(password, h.salt, h.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (h.version < 3) {
            // Legacy single-shot GCM (whole file buffered by the provider).
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, h.ivOrPrefix))
            if (h.version == 2) cipher.updateAAD(h.bytes)
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                cipher.update(buf, 0, n)?.let { out.write(it) }
            }
            out.write(cipher.doFinal())
            return
        }
        val block = h.chunk + TAG_LEN
        var cur = ByteArray(block)
        var next = ByteArray(block)
        var curLen = readBlock(input, cur)
        var index = 0
        while (true) {
            val nextLen = if (curLen == block) readBlock(input, next) else 0
            val last = nextLen == 0
            require(curLen >= TAG_LEN) { "Truncated file" }
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, chunkNonce(h.ivOrPrefix, index, last)))
            cipher.updateAAD(h.bytes)
            out.write(cipher.doFinal(cur, 0, curLen))
            if (last) break
            check(index < Int.MAX_VALUE) { "File too large" }
            index++
            val t = cur; cur = next; next = t
            curLen = nextLen
        }
    }

    private fun decryptToDigest(input: java.io.InputStream, password: CharArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        decryptStream(input, java.security.DigestOutputStream(NullOut, md), password)
        return md.digest()
    }

    private object NullOut : java.io.OutputStream() {
        override fun write(b: Int) {}
        override fun write(b: ByteArray, off: Int, len: Int) {}
    }

    private fun sha256(f: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        }
        return md.digest()
    }

    /**
     * Decrypt a .kaeru file next to it. Never overwrites: if the target name exists, a
     * "name (n).ext" variant is used. Fails cleanly on wrong passphrase, tampering or truncation.
     */
    suspend fun decryptFile(src: File, passphrase: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(src.isFile) { "Not a regular file: ${src.name}" }
                val baseName = if (src.name.endsWith(".kaeru")) src.name.removeSuffix(".kaeru") else "${src.name}.dec"
                val dst = uniqueFile(src.parentFile, baseName)
                val parent = src.parentFile ?: error("No parent directory")
                val tmp = File.createTempFile(".${dst.name}.", ".tmp", parent)
                val passChars = passphrase.toCharArray()
                try {
                    FileInputStream(src).use { input ->
                        FileOutputStream(tmp).use { out ->
                            decryptStream(input, out, passChars)
                            out.fd.sync()
                        }
                    }
                    check(tmp.renameTo(dst)) { "Failed to write ${dst.name}" }
                } catch (e: IllegalArgumentException) {
                    runCatching { overwriteContents(tmp) }
                    tmp.delete()
                    throw e
                } catch (e: Exception) {
                    runCatching { overwriteContents(tmp) }
                    tmp.delete()
                    throw IllegalArgumentException("Decryption failed (wrong passphrase or corrupted file)")
                } finally {
                    passChars.fill('\u0000')
                }
                dst
            }
        }

    enum class ShredPolicy(val label: String, val passes: Int, val description: String) {
        ONE_PASS_RANDOM("1-Pass Random", 1, "Single CSPRNG overwrite + sync"),
        TWO_PASS_RANDOM_ZERO("2-Pass Random+Zero", 2, "CSPRNG overwrite, then zeros + sync"),
        THREE_PASS_DOD("3-Pass DoD", 3, "0x00, 0xFF, then CSPRNG overwrite + sync"),
    }

    /** Overwrite the file's contents according to [policy] and sync; does not unlink. */
    private fun overwriteContents(file: File, policy: ShredPolicy = ShredPolicy.TWO_PASS_RANDOM_ZERO) {
        val len = file.length()
        if (len <= 0) return
        val rng = SecureRandom()
        val buf = ByteArray(64 * 1024)
        RandomAccessFile(file, "rws").use { raf ->
            val modes = when (policy) {
                ShredPolicy.ONE_PASS_RANDOM -> intArrayOf(2)
                ShredPolicy.TWO_PASS_RANDOM_ZERO -> intArrayOf(2, 0)
                ShredPolicy.THREE_PASS_DOD -> intArrayOf(0, 1, 2)
            }
            for (mode in modes) {
                raf.seek(0)
                var rem = len
                if (mode == 0) buf.fill(0)
                else if (mode == 1) buf.fill(0xFF.toByte())
                while (rem > 0) {
                    val chunk = minOf(rem, buf.size.toLong()).toInt()
                    if (mode == 2) rng.nextBytes(buf)
                    raf.write(buf, 0, chunk)
                    rem -= chunk
                }
                raf.fd.sync()
            }
        }
    }

    /** Overwrite file with random bytes + zeros, sync to storage, then unlink. */
    suspend fun shredFile(file: File): Result<Unit> =
        shredFileWithPolicy(file, ShredPolicy.TWO_PASS_RANDOM_ZERO, obfuscateFilename = false)

    /** Overwrite file with selectable [policy], optional filename obfuscation rename, then unlink. */
    suspend fun shredFileWithPolicy(
        file: File,
        policy: ShredPolicy,
        obfuscateFilename: Boolean = false,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(java.nio.file.Files.isRegularFile(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                "Can only shred regular files"
            }
            overwriteContents(file, policy)
            var target = file
            if (obfuscateFilename && file.parentFile != null) {
                val rnd = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val hex = rnd.joinToString("") { "%02x".format(it) }
                val renamed = uniqueFile(file.parentFile, ".shred_$hex")
                if (file.renameTo(renamed)) {
                    target = renamed
                }
            }
            check(target.delete()) { "Could not unlink ${target.name}" }
        }
    }

    /** Archives [folder] into a temporary `.tar.gz`, encrypts it as `<folder>.tar.gz.kaeru`, and shreds the temp archive. */
    suspend fun encryptFolderAsTarGz(
        folder: File,
        passphrase: String,
        deleteOriginalFolder: Boolean = false,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(folder.isDirectory) { "Not a directory: ${folder.name}" }
            require(passphrase.length >= MIN_PASSPHRASE) { "Use a passphrase of at least $MIN_PASSPHRASE characters" }
            val parent = folder.parentFile ?: error("Folder has no parent directory")
            val finalDst = uniqueFile(parent, "${folder.name}.tar.gz.kaeru")
            val tmpTar = uniqueFile(parent, ".${folder.name}_enc_tmp.tar.gz")
            var createdTar: File? = null
            try {
                // Build tar.gz in temp sibling file
                createdTar = FileOps.createTarGzToFile(folder, tmpTar).getOrThrow()
                val encTmp = encryptFile(createdTar, passphrase, shredOriginal = true).getOrThrow()
                if (encTmp != finalDst) {
                    check(encTmp.renameTo(finalDst)) { "Encrypted to ${encTmp.name}; could not rename to ${finalDst.name}" }
                }
                if (deleteOriginalFolder) {
                    FileOps.deletePath(folder).getOrThrow()
                }
                finalDst
            } catch (t: Throwable) {
                createdTar?.takeIf { it.exists() }?.let { runCatching { shredFile(it) } }
                if (tmpTar.exists()) runCatching { shredFile(tmpTar) }
                throw t
            }
        }
    }

    suspend fun hashes(file: File): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val s256 = MessageDigest.getInstance("SHA-256")
            val s512 = MessageDigest.getInstance("SHA-512")
            FileInputStream(file).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    s256.update(buf, 0, n)
                    s512.update(buf, 0, n)
                }
            }
            fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
            hex(s256.digest()) to hex(s512.digest())
        }
    }

    // ---------------------------------------------------------------- EXIF inspect & strip

    data class ExifReport(val label: String, val gps: String?, val tags: List<Pair<String, String>>)

    private val EXIF_KEYS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_USER_COMMENT,
        "CameraOwnerName", "BodySerialNumber", "LensMake", "LensModel",
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP,
    )

    suspend fun readExif(file: File): Result<ExifReport> = withContext(Dispatchers.IO) {
        runCatching {
            val e = ExifInterface(file.absolutePath)
            val ll = FloatArray(2)
            val gps = if (@Suppress("DEPRECATION") e.getLatLong(ll)) "%.6f, %.6f".format(ll[0], ll[1]) else null
            val tags = EXIF_KEYS.mapNotNull { k -> e.getAttribute(k)?.takeIf { it.isNotBlank() }?.let { k to it } }
            ExifReport(file.name, gps, tags)
        }
    }

    suspend fun readExifUri(ctx: Context, uri: Uri): Result<ExifReport> = withContext(Dispatchers.IO) {
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { stream ->
                val e = ExifInterface(stream)
                val ll = FloatArray(2)
                val gps = if (@Suppress("DEPRECATION") e.getLatLong(ll)) "%.6f, %.6f".format(ll[0], ll[1]) else null
                val tags = EXIF_KEYS.mapNotNull { k -> e.getAttribute(k)?.takeIf { it.isNotBlank() }?.let { k to it } }
                ExifReport(uri.lastPathSegment?.substringAfterLast('/') ?: "image", gps, tags)
            } ?: error("Cannot open image")
        }
    }

    /**
     * Remove EXIF/GPS/XMP/IPTC/comment metadata.
     * JPEG: lossless. Metadata segments are dropped byte-for-byte (APP1 Exif/XMP, APP13 IPTC,
     * APP3-APP12/APP15, COM); JFIF (APP0), ICC profile (APP2) and Adobe (APP14) are kept so colours
     * stay right, and only the orientation tag is written back so the photo is not rotated.
     * Other formats: re-encoded (PNG / lossless WebP), which carries no metadata.
     * In-place mode writes the clean file first, overwrites the original's blocks, then atomically
     * renames the clean file over it.
     */
    suspend fun stripImageMetadata(src: File, overwrite: Boolean): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = src.extension.lowercase()
            val isJpeg = isJpegFile(src)
            val tmp = File(src.parentFile, ".clean_${src.name}.tmp")
            try {
                if (isJpeg) {
                    val orient = try {
                        ExifInterface(src.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                    } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
                    FileInputStream(src).buffered().use { input ->
                        FileOutputStream(tmp).use { fos ->
                            val out = fos.buffered()
                            stripJpegSegments(input, out)
                            out.flush()
                            fos.fd.sync()
                        }
                    }
                    if (orient != ExifInterface.ORIENTATION_NORMAL && orient != ExifInterface.ORIENTATION_UNDEFINED) {
                        ExifInterface(tmp.absolutePath).apply {
                            setAttribute(ExifInterface.TAG_ORIENTATION, orient.toString())
                            saveAttributes()
                        }
                    }
                } else {
                    val orient = try {
                        ExifInterface(src.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                    } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
                    val raw = BitmapFactory.decodeFile(src.absolutePath) ?: error("Not a decodable image")
                    val bmp = rotateForOrientation(raw, orient)
                    val fmt = if (ext == "webp" && Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS
                    else Bitmap.CompressFormat.PNG
                    FileOutputStream(tmp).use { out ->
                        check(bmp.compress(fmt, 100, out)) { "Image re-encode failed" }
                        out.fd.sync()
                    }
                    if (bmp !== raw) bmp.recycle()
                    raw.recycle()
                }
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
            if (overwrite) {
                val reencodedExt = !isJpeg && !(ext == "webp" && Build.VERSION.SDK_INT >= 30) && ext != "png"
                val target = if (reencodedExt) uniqueFile(src.parentFile, "${src.nameWithoutExtension}.png") else src
                if (target == src) {
                    overwriteContents(src)
                    if (!tmp.renameTo(target)) error("Rename failed; clean copy kept as ${tmp.name}")
                } else {
                    if (!tmp.renameTo(target)) { tmp.delete(); error("Could not write ${target.name}") }
                    overwriteContents(src)
                    check(src.delete()) { "Clean copy saved as ${target.name}; could not remove the original" }
                }
                target
            } else {
                val outExt = if (isJpeg) "jpg" else if (ext == "webp" && Build.VERSION.SDK_INT >= 30) "webp" else "png"
                val dst = uniqueFile(src.parentFile, "${src.nameWithoutExtension}_clean.$outExt")
                if (!tmp.renameTo(dst)) { tmp.delete(); error("Could not write ${dst.name}") }
                dst
            }
        }
    }

    private fun isJpegFile(f: File): Boolean = runCatching {
        FileInputStream(f).use { it.read() == 0xFF && it.read() == 0xD8 }
    }.getOrDefault(false)

    /**
     * Copies a JPEG, dropping metadata segments (including between scans of progressive/multi-scan
     * JPEGs) and any trailing data appended after EOI. Exposed for tests.
     */
    fun stripJpegSegments(input: java.io.InputStream, out: java.io.OutputStream) {
        val d = DataInputStream(input)
        require(d.readUnsignedByte() == 0xFF && d.readUnsignedByte() == 0xD8) { "Not a JPEG" }
        out.write(0xFF); out.write(0xD8)
        var pendingMarker = -1
        while (true) {
            var marker: Int
            if (pendingMarker >= 0) {
                marker = pendingMarker
                pendingMarker = -1
            } else {
                val b = d.readUnsignedByte()
                require(b == 0xFF) { "Corrupt JPEG marker" }
                marker = d.readUnsignedByte()
                while (marker == 0xFF) marker = d.readUnsignedByte() // fill bytes
            }
            if (marker == 0xD9) { out.write(0xFF); out.write(0xD9); return }
            if (marker in 0xD0..0xD7 || marker == 0x01) { out.write(0xFF); out.write(marker); continue }
            val len = d.readUnsignedShort()
            require(len >= 2) { "Corrupt JPEG segment" }
            val body = ByteArray(len - 2).also { d.readFully(it) }
            val keep = when (marker) {
                0xE0 -> true // APP0 JFIF/JFXX
                0xE2 -> body.size >= 11 && String(body, 0, 11, Charsets.US_ASCII) == "ICC_PROFILE" // keep colour profile only
                0xEE -> true // APP14 Adobe (colour transform)
                in 0xE1..0xEF -> false // APP1 Exif/XMP, APP3-13, APP15
                0xFE -> false // COM
                else -> true // DQT, DHT, SOFn, DRI, SOS, ...
            }
            if (keep) {
                out.write(0xFF); out.write(marker)
                out.write(len ushr 8); out.write(len and 0xFF)
                out.write(body)
            }
            if (marker == 0xDA) {
                // SOS: copy entropy-coded scan data until the next real marker.
                // Byte-stuffed 0xFF 0x00 and restart markers (0xFF 0xD0..0xD7) remain inside the
                // scan; any other 0xFF <marker> ends the scan so segment parsing resumes properly
                // for progressive/multi-scan JPEGs, inter-scan APPn/COM stripping, and EOI.
                while (true) {
                    val c = d.read()
                    if (c < 0) return
                    if (c != 0xFF) {
                        out.write(c)
                        continue
                    }
                    var next = d.read()
                    while (next == 0xFF) next = d.read() // fill bytes before marker
                    if (next < 0) return
                    if (next == 0x00 || next in 0xD0..0xD7) {
                        out.write(0xFF)
                        out.write(next)
                    } else {
                        pendingMarker = next
                        break
                    }
                }
            }
        }
    }

    private fun rotateForOrientation(bmp: Bitmap, orient: Int): Bitmap {
        val m = Matrix()
        when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    // ---------------------------------------------------------------- LUKS2 vault bridge

    // ---------------------------------------------------------------- LUKS2 vaults (kaeru-vault)

    data class Vault(val name: String, val size: String, val state: State, val mountPoint: String?) {
        enum class State { LOCKED, OPEN, MAPPED }
    }

    private val VAULT_NAME = Regex("^[A-Za-z0-9_-]{1,32}$")
    const val VAULT_MIN_MB = 32
    const val VAULT_MIN_PASSPHRASE = 8

    fun validVaultName(name: String) = VAULT_NAME.matches(name)

    /** Parses `kaeru-vault list`: "name  size  LOCKED|OPEN (/path)|MAPPED (unmounted)". Pure, for tests. */
    fun parseVaultList(out: String): List<Vault> = out.lines().mapNotNull { line ->
        val l = line.trim()
        if (l.isEmpty() || l.startsWith("[kaeru-vault]") || l.startsWith("No encrypted")) return@mapNotNull null
        val parts = l.split(Regex("\\s+"), limit = 3)
        if (parts.size < 3 || !validVaultName(parts[0])) return@mapNotNull null
        val rest = parts[2]
        when {
            rest.startsWith("OPEN") ->
                Vault(parts[0], parts[1], Vault.State.OPEN, Regex("\\((/[^)]+)\\)").find(rest)?.groupValues?.get(1))
            rest.startsWith("MAPPED") -> Vault(parts[0], parts[1], Vault.State.MAPPED, null)
            rest.startsWith("LOCKED") -> Vault(parts[0], parts[1], Vault.State.LOCKED, null)
            else -> null
        }
    }

    private const val KAERU_VAULT = "sh /system_ext/bin/kaeru-vault"

    suspend fun listVaults(): Pair<List<Vault>, String> {
        val (_, out) = runRoot("$KAERU_VAULT list")
        return parseVaultList(out) to out
    }

    suspend fun hasRoot(): Boolean = runRoot("id -u", 10).let { (rc, out) -> rc == 0 && out.trim() == "0" }

    /** Creates a LUKS2 vault; the passphrase goes over stdin (`kaeru-vault --stdin`), never argv. */
    suspend fun createVault(name: String, sizeMb: Int, passphrase: String): Pair<Int, String> {
        require(validVaultName(name)) { "Use 1-32 letters, digits, - or _" }
        require(sizeMb >= VAULT_MIN_MB) { "Minimum size is $VAULT_MIN_MB MB" }
        require(passphrase.length >= VAULT_MIN_PASSPHRASE) { "Use at least $VAULT_MIN_PASSPHRASE characters" }
        require(passphrase.none { it == '\n' || it == '\r' }) { "Passphrase cannot contain newlines" }
        return runRootStdin("$KAERU_VAULT --stdin create $name $sizeMb", passphrase, timeoutSec = 300)
    }

    suspend fun openVault(name: String, passphrase: String): Pair<Int, String> {
        require(validVaultName(name))
        require(passphrase.none { it == '\n' || it == '\r' }) { "Passphrase cannot contain newlines" }
        return runRootStdin("$KAERU_VAULT --stdin open $name", passphrase, timeoutSec = 120)
    }

    suspend fun closeVault(name: String): Pair<Int, String> {
        require(validVaultName(name))
        return runRoot("$KAERU_VAULT close $name", 60)
    }

    suspend fun shredVault(name: String): Pair<Int, String> {
        require(validVaultName(name))
        return runRoot("$KAERU_VAULT shred $name", 120)
    }

    /** True when a cryptsetup is reachable (ROM-bundled, or a chroot's). */
    suspend fun hasCryptsetup(): Boolean = runRoot(
        "PATH=/system_ext/bin:/system/bin:/vendor/bin:\$PATH; " +
            "command -v cryptsetup >/dev/null 2>&1 || [ -x /data/local/nhsystem/kali-arm64/usr/sbin/cryptsetup ] || " +
            "[ -x /data/local/chroots/blackarch/usr/bin/cryptsetup ] || [ -x /data/local/chroots/blackarch/usr/sbin/cryptsetup ]",
        15,
    ).first == 0

    /** Single-quote a string for /system/bin/sh. */
    fun shq(s: String): String = KaeruRoot.q(s)

    /**
     * Like [runRoot], but writes [input] plus a newline to the command's stdin and closes it:
     * for secrets (vault passphrases) that must not appear in argv, /proc/<pid>/cmdline or logs.
     */
    suspend fun runRootStdin(cmd: String, input: String, timeoutSec: Long = 60): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            KaeruRoot.exec(cmd, timeoutSec, stdin = input, initNamespace = true).let { it.code to it.text }
        }

    /** Runs [cmd] as root in init's mount namespace; output is drained concurrently and bounded. */
    suspend fun runRoot(cmd: String, timeoutSec: Long = 20): Pair<Int, String> = withContext(Dispatchers.IO) {
        KaeruRoot.exec(cmd, timeoutSec, initNamespace = true).let { it.code to it.text }
    }
}
