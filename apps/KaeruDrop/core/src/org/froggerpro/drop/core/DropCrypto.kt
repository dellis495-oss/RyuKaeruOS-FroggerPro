// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Wire-compatible KDRP1 crypto primitives: pure-Kotlin RFC 7748 X25519, HKDF-SHA256,
// AES-256-GCM per-chunk AEAD, and kaerudrop:// QR URI codec.
package org.froggerpro.drop.core

import java.math.BigInteger
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class DropException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class SessionKeys(
    val encKey: ByteArray,      // 32 bytes AES-256
    val noncePrefix: ByteArray, // 4 bytes
    val sasCode: String,        // 6 digits
)

data class DropUri(
    val host: String,
    val port: Int,
    val pubRaw: ByteArray,
    val sessionId: String,
    val name: String = "",
    val size: Long = 0L,
)

/** RFC 7748 X25519 scalar multiplication in pure Kotlin (works identically on API 26+ and JVM). */
object X25519 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val P_MINUS_2: BigInteger = P.subtract(BigInteger.valueOf(2)) // BigInteger.TWO needs API 33
    private val A24: BigInteger = BigInteger.valueOf(121665)
    private val BASE_POINT: ByteArray = ByteArray(32).apply { this[0] = 9 }
    private val rng = SecureRandom()

    private fun clamp(k: ByteArray): ByteArray {
        val out = k.copyOf(32)
        out[0] = (out[0].toInt() and 248).toByte()
        out[31] = ((out[31].toInt() and 127) or 64).toByte()
        return out
    }

    private fun decodeU(bytes: ByteArray): BigInteger {
        val copy = bytes.copyOf(32)
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        // Little-endian bytes -> positive BigInteger
        val be = ByteArray(32) { i -> copy[31 - i] }
        return BigInteger(1, be)
    }

    private fun decodeScalar(k: ByteArray): BigInteger {
        val clamped = clamp(k)
        val be = ByteArray(32) { i -> clamped[31 - i] }
        return BigInteger(1, be)
    }

    private fun encodeU(u: BigInteger): ByteArray {
        val mod = u.mod(P)
        val be = mod.toByteArray()
        val out = ByteArray(32)
        var dst = 0
        for (i in be.lastIndex downTo 0) {
            if (dst >= 32) break
            out[dst++] = be[i]
        }
        return out
    }

    private fun modP(x: BigInteger): BigInteger {
        var r = x.mod(P)
        if (r.signum() < 0) r = r.add(P)
        return r
    }

    fun scalarMult(k: ByteArray, uBytes: ByteArray): ByteArray {
        if (k.size != 32 || uBytes.size != 32) throw DropException("X25519 keys must be 32 bytes")
        val scalar = decodeScalar(k)
        val x1 = modP(decodeU(uBytes))
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = if (scalar.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap != 0) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt

            val a = modP(x2.add(z2))
            val aa = modP(a.multiply(a))
            val b = modP(x2.subtract(z2))
            val bb = modP(b.multiply(b))
            val e = modP(aa.subtract(bb))
            val c = modP(x3.add(z3))
            val d = modP(x3.subtract(z3))
            val da = modP(d.multiply(a))
            val cb = modP(c.multiply(b))
            val daPlusCb = modP(da.add(cb))
            val daMinusCb = modP(da.subtract(cb))
            x3 = modP(daPlusCb.multiply(daPlusCb))
            z3 = modP(x1.multiply(modP(daMinusCb.multiply(daMinusCb))))
            x2 = modP(aa.multiply(bb))
            z2 = modP(e.multiply(modP(aa.add(modP(A24.multiply(e))))))
        }

        if (swap != 0) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }
        val res = modP(x2.multiply(z2.modPow(P_MINUS_2, P)))
        return encodeU(res)
    }

    fun generateKeypair(): Pair<ByteArray, ByteArray> {
        val priv = ByteArray(32)
        rng.nextBytes(priv)
        val pub = publicFromPrivate(priv)
        return priv to pub
    }

    fun publicFromPrivate(priv: ByteArray): ByteArray = scalarMult(priv, BASE_POINT)

    fun sharedSecret(priv: ByteArray, peerPub: ByteArray): ByteArray {
        val ss = scalarMult(priv, peerPub)
        if (ss.all { it == 0.toByte() }) throw DropException("Rejected low-order X25519 peer public key")
        return ss
    }
}

object DropCrypto {
    val PROTOCOL_MAGIC: ByteArray = "KDRP1".toByteArray(Charsets.US_ASCII)
    const val DEFAULT_PORT: Int = 47821
    const val DEFAULT_CHUNK_SIZE: Int = 65536
    const val META_NONCE_INDEX: Long = -1L       // 0xFFFFFFFFFFFFFFFF unsigned
    const val ACK_NONCE_INDEX: Long = -2L        // 0xFFFFFFFFFFFFFFFE unsigned

    private val INFO_ENC_KEY = "KDRP1-ENC-KEY".toByteArray(Charsets.US_ASCII)
    private val INFO_NONCE_PFX = "KDRP1-NONCE-PFX".toByteArray(Charsets.US_ASCII)
    private val INFO_SAS = "KDRP1-SAS".toByteArray(Charsets.US_ASCII)
    private val SALT_PREFIX = "KDRP1-SALT".toByteArray(Charsets.US_ASCII)

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun hkdfSha256(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        val prk = hmacSha256(salt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            val input = ByteArray(t.size + info.size + 1)
            System.arraycopy(t, 0, input, 0, t.size)
            System.arraycopy(info, 0, input, t.size, info.size)
            input[input.lastIndex] = counter.toByte()
            t = hmacSha256(prk, input)
            val take = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, take)
            pos += take
            counter++
        }
        return out
    }

    const val SAS_NONCE_SIZE = 16

    /**
     * The sender fixes its key with this hash before it sees anything from the receiver, and the
     * receiver answers with a fresh nonce. Without both, someone in the middle could try keys until
     * the two 6-digit codes match, which takes seconds.
     */
    fun commitment(senderPub: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").apply { update("KDRP1-COMMIT".toByteArray()) }.digest(senderPub)

    fun deriveSessionKeys(
        sharedSecret: ByteArray,
        senderPub: ByteArray,
        receiverPub: ByteArray,
        sasNonce: ByteArray = ByteArray(0),
    ): SessionKeys {
        if (sharedSecret.size != 32 || senderPub.size != 32 || receiverPub.size != 32) {
            throw DropException("Invalid key derivation input lengths")
        }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(SALT_PREFIX)
        md.update(senderPub)
        md.update(receiverPub)
        val salt = md.digest()
        val encKey = hkdfSha256(salt, sharedSecret, INFO_ENC_KEY, 32)
        val noncePrefix = hkdfSha256(salt, sharedSecret, INFO_NONCE_PFX, 4)
        val sasBytes = hkdfSha256(salt, sharedSecret, INFO_SAS + sasNonce, 4)
        val u32 = ByteBuffer.wrap(sasBytes).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        val sas = String.format("%06d", u32 % 1_000_000L)
        return SessionKeys(encKey, noncePrefix, sas)
    }

    fun chunkNonce(noncePrefix: ByteArray, index: Long): ByteArray {
        if (noncePrefix.size != 4) throw DropException("noncePrefix must be 4 bytes")
        return ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            .put(noncePrefix)
            .putLong(index)
            .array()
    }

    fun chunkAad(index: Long, isFinal: Boolean): ByteArray {
        return ByteBuffer.allocate(PROTOCOL_MAGIC.size + 9).order(ByteOrder.BIG_ENDIAN)
            .put(PROTOCOL_MAGIC)
            .putLong(index)
            .put(if (isFinal) 1.toByte() else 0.toByte())
            .array()
    }

    fun encryptChunk(keys: SessionKeys, index: Long, isFinal: Boolean, plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(128, chunkNonce(keys.noncePrefix, index))
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keys.encKey, "AES"), spec)
        cipher.updateAAD(chunkAad(index, isFinal))
        return cipher.doFinal(plaintext)
    }

    fun decryptChunk(keys: SessionKeys, index: Long, isFinal: Boolean, ciphertext: ByteArray): ByteArray {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(128, chunkNonce(keys.noncePrefix, index))
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keys.encKey, "AES"), spec)
            cipher.updateAAD(chunkAad(index, isFinal))
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw DropException("AES-GCM verification failed on chunk $index", e)
        }
    }

    fun sanitizeFilename(name: String): String {
        val base = name.replace('\\', '/').substringAfterLast('/')
            .filterNot { it.isISOControl() || it in "\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069" }
            .trim().trimStart('.').trim()
        if (base.isEmpty()) return "kaerudrop.bin"
        if (base.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) return base
        // File systems count bytes, not characters. Keep the extension.
        val ext = base.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 16 && it.all { c -> c.code < 128 } }
        val tail = if (ext != null) ".$ext" else ""
        var stem = base.removeSuffix(tail)
        while (stem.isNotEmpty() && (stem + tail).toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) {
            stem = stem.dropLast(if (stem.length > 1 && stem.last().isLowSurrogate()) 2 else 1)
        }
        return stem + tail
    }

    private const val MAX_NAME_BYTES = 200

    /** Private, link-local, loopback, IPv6 ULA and shared (100.64.0.0/10, overlay VPN) addresses. */
    fun isLocalPeer(address: java.net.InetAddress): Boolean {
        if (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress) return true
        val b = address.address
        val first = b[0].toInt() and 0xFF
        return if (b.size == 4) first == 100 && (b[1].toInt() and 0xC0) == 0x40 else (first and 0xFE) == 0xFC
    }

    /** The IPv4 address to put in a pairing link: Wi-Fi, hotspot, USB or cable first; mobile data never. */
    fun pickLanAddress(addresses: List<Pair<String, String>>): String? {
        val wanted = listOf("wlan", "swlan", "ap", "eth", "usb", "rndis", "ncm", "en", "wl")
        val mobile = listOf("rmnet", "ccmni", "v4-", "clat", "dummy", "wwan")
        return addresses
            .filter { (name, _) -> mobile.none { name.startsWith(it) } }
            .minByOrNull { (name, _) -> if (wanted.any { name.startsWith(it) }) 0 else 1 }
            ?.second
    }

    fun b64UrlEncode(data: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    fun b64UrlDecode(text: String): ByteArray = try {
        Base64.getUrlDecoder().decode(text)
    } catch (e: Exception) {
        throw DropException("Invalid base64url field", e)
    }

    fun formatDropUri(
        host: String,
        port: Int,
        pubRaw: ByteArray,
        sessionId: String,
        name: String = "",
        size: Long = 0L,
    ): String {
        if (pubRaw.size != 32) throw DropException("pubRaw must be 32 bytes")
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        val parts = mutableListOf(
            "host=${enc(host)}",
            "port=$port",
            "pub=${enc(b64UrlEncode(pubRaw))}",
            "id=${enc(sessionId)}",
        )
        if (name.isNotEmpty()) parts.add("name=${enc(name)}")
        if (size > 0L) parts.add("size=$size")
        return "kaerudrop://v1?${parts.joinToString("&")}"
    }

    fun parseDropUri(uri: String): DropUri {
        val trimmed = uri.trim()
        if (!trimmed.startsWith("kaerudrop://v1?", ignoreCase = true)) {
            throw DropException("Expected kaerudrop://v1?... URI")
        }
        val query = trimmed.substringAfter('?')
        val params = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq)
            val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
            params[k] = v
        }
        val host = params["host"].orEmpty().trim()
        val port = params["port"]?.toIntOrNull() ?: throw DropException("Invalid port in kaerudrop:// URI")
        if (port !in 1..65535) throw DropException("Port out of range")
        val pubS = params["pub"].orEmpty().trim()
        val sid = params["id"].orEmpty().trim()
        if (host.isEmpty() || pubS.isEmpty() || sid.isEmpty()) {
            throw DropException("Missing required fields in kaerudrop:// URI")
        }
        val pub = b64UrlDecode(pubS)
        if (pub.size != 32) throw DropException("Public key must be 32 bytes")
        val size = params["size"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        return DropUri(host, port, pub, sid, params["name"].orEmpty(), size)
    }

    fun sha256Hex(data: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(data).joinToString("") { "%02x".format(it) }
    }
}
