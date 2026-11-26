// SPDX-License-Identifier: GPL-3.0-only
// Cryptographic primitives, metadata scrubber, and LUKS2 vault bridge for KaeruFiles.
package org.froggerpro.files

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
import java.util.concurrent.TimeUnit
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
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val V1_ITERS = 120_000
    /** OWASP 2023 guidance for PBKDF2-HMAC-SHA256 (same as selinux-switch). */
    private const val PBKDF2_ITERS = 600_000
    private const val MAX_ITERS = 10_000_000
    private const val MIN_PASSPHRASE = 8

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    /** Encrypt [src] into [src].kaeru (KAERUENC2: AES-256-GCM, PBKDF2-HMAC-SHA256 600k, header as AAD). */
    suspend fun encryptFile(src: File, passphrase: String, shredOriginal: Boolean): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(src.isFile) { "Not a regular file: ${src.name}" }
                require(passphrase.length >= MIN_PASSPHRASE) { "Use a passphrase of at least $MIN_PASSPHRASE characters" }
                val dst = File(src.parentFile, src.name + ".kaeru")
                require(!dst.exists()) { "${dst.name} already exists; rename or remove it first" }
                val rng = SecureRandom()
                val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
                val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
                val key = deriveKey(passphrase.toCharArray(), salt, PBKDF2_ITERS)
                val header = MAGIC2 + byteArrayOf(
                    (PBKDF2_ITERS ushr 24).toByte(), (PBKDF2_ITERS ushr 16).toByte(),
                    (PBKDF2_ITERS ushr 8).toByte(), PBKDF2_ITERS.toByte(),
                ) + salt + iv

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                cipher.updateAAD(header)

                FileInputStream(src).use { input ->
                    FileOutputStream(dst).use { out ->
                        out.write(header)
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            cipher.update(buf, 0, n)?.let { out.write(it) }
                        }
                        out.write(cipher.doFinal())
                        out.fd.sync()
                    }
                }
                if (shredOriginal) shredFile(src).getOrThrow()
                dst
            }
        }

    /** Decrypt a .kaeru AES-256-GCM file; fails cleanly on wrong passphrase or tampering. */
    suspend fun decryptFile(src: File, passphrase: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(src.isFile) { "Not a regular file: ${src.name}" }
                val baseName = if (src.name.endsWith(".kaeru")) src.name.removeSuffix(".kaeru") else "${src.name}.dec"
                val dst = File(src.parentFile, baseName)
                FileInputStream(src).use { raw ->
                    val input = DataInputStream(raw)
                    val magic = ByteArray(MAGIC1.size)
                    val salt = ByteArray(SALT_LEN)
                    val iv = ByteArray(IV_LEN)
                    val iterations: Int
                    val aad: ByteArray?
                    try {
                        input.readFully(magic)
                        when {
                            magic.contentEquals(MAGIC2) -> {
                                iterations = input.readInt()
                                require(iterations in 1..MAX_ITERS) { "Invalid KAERUENC2 header" }
                                input.readFully(salt); input.readFully(iv)
                                aad = MAGIC2 + byteArrayOf(
                                    (iterations ushr 24).toByte(), (iterations ushr 16).toByte(),
                                    (iterations ushr 8).toByte(), iterations.toByte(),
                                ) + salt + iv
                            }
                            magic.contentEquals(MAGIC1) -> {
                                iterations = V1_ITERS
                                input.readFully(salt); input.readFully(iv)
                                aad = null
                            }
                            else -> throw IllegalArgumentException("Not a KaeruFiles encrypted file")
                        }
                    } catch (e: java.io.EOFException) {
                        throw IllegalArgumentException("Truncated header")
                    }
                    val key = deriveKey(passphrase.toCharArray(), salt, iterations)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                    aad?.let { cipher.updateAAD(it) }

                    val tmp = File(src.parentFile, ".${dst.name}.tmp")
                    try {
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                cipher.update(buf, 0, n)?.let { out.write(it) }
                            }
                            out.write(cipher.doFinal())
                            out.fd.sync()
                        }
                        if (dst.exists()) dst.delete()
                        check(tmp.renameTo(dst)) { "Failed to write ${dst.name}" }
                    } catch (e: Exception) {
                        tmp.delete()
                        throw IllegalArgumentException("Decryption failed (wrong passphrase or corrupted file)")
                    }
                }
                dst
            }
        }

    /** Overwrite file with random bytes + zeros, sync to storage, then unlink. */
    suspend fun shredFile(file: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(file.isFile) { "Can only shred regular files" }
            val len = file.length()
            if (len > 0) {
                val rng = SecureRandom()
                val buf = ByteArray(64 * 1024)
                RandomAccessFile(file, "rws").use { raf ->
                    for (pass in 0..1) {
                        raf.seek(0)
                        var rem = len
                        while (rem > 0) {
                            val chunk = minOf(rem, buf.size.toLong()).toInt()
                            if (pass == 0) rng.nextBytes(buf) else buf.fill(0)
                            raf.write(buf, 0, chunk)
                            rem -= chunk
                        }
                        raf.fd.sync()
                    }
                }
            }
            check(file.delete()) { "Could not unlink ${file.name}" }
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

    /** Re-encode an image cleanly with zero EXIF/GPS/device metadata while preserving orientation. */
    suspend fun stripImageMetadata(src: File, overwrite: Boolean): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val orient = try {
                ExifInterface(src.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
            val raw = BitmapFactory.decodeFile(src.absolutePath) ?: error("Not a decodable image")
            val bmp = rotateForOrientation(raw, orient)
            val ext = src.extension.lowercase()
            val fmt = when (ext) {
                "png" -> Bitmap.CompressFormat.PNG
                "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.PNG
                else -> Bitmap.CompressFormat.JPEG
            }
            val dst = if (overwrite) File(src.parentFile, ".clean_${src.name}")
            else File(src.parentFile, "${src.nameWithoutExtension}_clean.${if (ext in listOf("png", "webp")) ext else "jpg"}")
            FileOutputStream(dst).use { out ->
                check(bmp.compress(fmt, 95, out)) { "Image re-encode failed" }
                out.fd.sync()
            }
            if (bmp !== raw) bmp.recycle()
            raw.recycle()
            if (overwrite) {
                shredFile(src)
                check(dst.renameTo(src)) { "Rename failed" }
                src
            } else dst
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
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    // ---------------------------------------------------------------- LUKS2 vault bridge

    suspend fun runRoot(cmd: String, timeoutSec: Long = 20): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            val p = ProcessBuilder("su", "-c", "nsenter -t 1 -m -- /system/bin/sh -c '$cmd'").start()
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            val err = p.errorStream.bufferedReader().readText()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroy()
                124 to "Timed out"
            } else {
                p.exitValue() to (out + "\n" + err).trim()
            }
        } catch (e: Exception) {
            127 to (e.message ?: "no root")
        }
    }
}
