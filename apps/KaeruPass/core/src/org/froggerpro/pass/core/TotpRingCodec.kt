// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-OS encrypted TOTP Ring codec (KOTP1) wire-compatible with Python kaeru_pass_core.py.
// Header (38 bytes, used as AES-256-GCM AAD):
//   magic(6)="KOTP1\x00" | iterations(4, BE u32) | salt(16) | nonce(12) | aes_256_gcm(sorted_json)
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object TotpRingCodec {
    val MAGIC: ByteArray = byteArrayOf('K'.code.toByte(), 'O'.code.toByte(), 'T'.code.toByte(), 'P'.code.toByte(), '1'.code.toByte(), 0)
    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 210_000
    const val MIN_ITERATIONS = 1_000
    const val MAX_ITERATIONS = 10_000_000
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val HEADER_LEN = 6 + 4 + SALT_LEN + NONCE_LEN // 38 bytes
    const val MAX_FILE_BYTES = 1_048_576
    private const val GCM_TAG_BITS = 128

    private val rng = SecureRandom()

    fun exportVault(
        vault: PassVault,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
    ): ByteArray {
        val uris = vault.entries.mapNotNull { it.totpUri.trim().takeIf { u -> u.isNotEmpty() } }
        return exportUris(uris, passphrase, iterations = iterations, salt = salt, nonce = nonce)
    }

    fun exportUris(
        uris: List<String>,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
    ): ByteArray {
        val specs = uris.map { Totp.parseOtpAuth(it) }
        return exportSpecs(specs, passphrase, iterations = iterations, salt = salt, nonce = nonce)
    }

    fun exportSpecs(
        rawSpecs: List<TotpSpec>,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe PBKDF2 iteration count: $iterations" }
        val specs = rawSpecs
            .map { Totp.parseOtpAuth(it.toUri()) }
            .sortedWith(compareBy<TotpSpec> { it.issuer.lowercase() }.thenBy { it.account.lowercase() }.thenBy { it.secret })
        require(specs.isNotEmpty()) { "No valid TOTP entries to export" }

        val useSalt = salt ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val useNonce = nonce ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        require(useSalt.size == SALT_LEN && useNonce.size == NONCE_LEN) { "Invalid salt or nonce length" }

        val header = ByteBuffer.allocate(HEADER_LEN).order(ByteOrder.BIG_ENDIAN).apply {
            put(MAGIC)
            putInt(iterations)
            put(useSalt)
            put(useNonce)
        }.array()

        // Keys sorted alphabetically to match Python json.dumps(..., sort_keys=True, separators=(",", ":")).
        val itemsList = specs.map { s ->
            linkedMapOf<String, Any?>(
                "account" to s.account,
                "algorithm" to s.algorithm.uppercase(),
                "digits" to s.digits,
                "issuer" to s.issuer,
                "period" to s.period,
                "secret" to s.secret.uppercase().replace(" ", "").trimEnd('='),
                "uri" to s.toUri(),
            )
        }
        val payloadMap = linkedMapOf<String, Any?>(
            "format" to "KOTP1",
            "items" to itemsList,
            "version" to VERSION,
        )

        val plaintext = MiniJson.stringify(payloadMap).toByteArray(StandardCharsets.UTF_8)
        val key = PassVaultCodec.deriveKey(passphrase, useSalt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, useNonce))
            cipher.updateAAD(header)
            val ct = cipher.doFinal(plaintext)
            header + ct
        } finally {
            key.fill(0)
            plaintext.fill(0)
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun importSpecs(blob: ByteArray, passphrase: String): List<TotpSpec> {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(blob.size >= HEADER_LEN + 16) { "KOTP1 container is too short or truncated" }
        require(blob.size <= MAX_FILE_BYTES) { "KOTP1 container exceeds maximum allowed size" }
        for (i in MAGIC.indices) {
            require(blob[i] == MAGIC[i]) { "Not a KOTP1 TOTP ring container" }
        }
        val iterations = ByteBuffer.wrap(blob, 6, 4).order(ByteOrder.BIG_ENDIAN).int
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Unsafe PBKDF2 iteration count: $iterations" }

        val header = blob.copyOfRange(0, HEADER_LEN)
        val salt = blob.copyOfRange(10, 10 + SALT_LEN)
        val nonce = blob.copyOfRange(10 + SALT_LEN, HEADER_LEN)
        val ct = blob.copyOfRange(HEADER_LEN, blob.size)

        val key = PassVaultCodec.deriveKey(passphrase, salt, iterations)
        var plaintext = ByteArray(0)
        val parsed: Any? = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(header)
            plaintext = cipher.doFinal(ct)
            MiniJson.parse(String(plaintext, StandardCharsets.UTF_8))
        } catch (exc: AEADBadTagException) {
            throw IllegalArgumentException("Wrong passphrase or tampered KOTP1 container", exc)
        } finally {
            key.fill(0)
            plaintext.fill(0)
        }

        val map = parsed as? Map<String, Any?> ?: throw IllegalArgumentException("Malformed KOTP1 payload")
        require(map["format"] == "KOTP1" && (map["version"] as? Number)?.toInt() == VERSION) {
            "Unsupported KOTP1 payload schema"
        }
        val rawItems = map["items"] as? List<*> ?: throw IllegalArgumentException("Malformed KOTP1 items list")
        return rawItems.map { item ->
            val im = item as? Map<String, Any?> ?: throw IllegalArgumentException("Malformed KOTP1 item")
            val uri = (im["uri"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("KOTP1 item missing otpauth URI")
            Totp.parseOtpAuth(uri)
        }
    }

    /** The [specs] that [vault] does not hold yet. One code can be written as several URIs, so they are compared parsed. */
    fun missingSpecs(vault: PassVault, specs: List<TotpSpec>): List<TotpSpec> {
        val seen = vault.entries.filter { it.totpUri.isNotBlank() }.mapTo(HashSet()) { e ->
            runCatching { Totp.parseOtpAuth(e.totpUri).toUri() }.getOrDefault(e.totpUri.trim())
        }
        return specs.filter { seen.add(it.toUri()) }
    }

    fun addSpecs(vault: PassVault, specs: List<TotpSpec>): PassVault =
        missingSpecs(vault, specs).fold(vault) { all, spec ->
            val title = listOf(spec.issuer, spec.account).filter { it.isNotBlank() }.joinToString(": ").ifBlank { "Imported 2FA" }
            all.upsert(PassEntry(title = title, totpUri = spec.toUri(), group = "2FA"))
        }
}
