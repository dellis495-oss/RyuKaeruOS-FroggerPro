// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// OpenSSH public key metadata and SHA-256 fingerprint inspector.
package org.froggerpro.pass.core

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64

data class SshKeyInfo(
    val keyType: String,
    val bits: Int,
    val fingerprintSha256: String,
    val comment: String = "",
    val isPrivate: Boolean = false,
    val warning: String = "",
)

object SshInspector {
    private fun readSshString(buf: ByteArray, offset: Int): Pair<ByteArray, Int> {
        require(offset + 4 <= buf.size) { "Truncated SSH key blob" }
        val len = ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.BIG_ENDIAN).int
        val start = offset + 4
        val end = start + len
        require(len >= 0 && end <= buf.size) { "Truncated SSH key field" }
        return buf.copyOfRange(start, end) to end
    }

    fun inspect(text: String): SshKeyInfo {
        val raw = text.trim()
        require(raw.isNotEmpty()) { "Paste an OpenSSH public key" }
        if ("PRIVATE KEY-----" in raw) {
            return SshKeyInfo(
                keyType = "private-key",
                bits = 0,
                fingerprintSha256 = "redacted",
                isPrivate = true,
                warning = "Private key detected. Store only if encrypted; never share.",
            )
        }
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: error("Invalid OpenSSH public key line")
        val parts = line.split(Regex("\\s+"), limit = 3)
        require(parts.size >= 2) { "Invalid OpenSSH public key line" }
        val keyType = parts[0]
        val blob = try {
            Base64.getDecoder().decode(parts[1])
        } catch (exc: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid base64 key blob", exc)
        }
        val comment = if (parts.size == 3) parts[2].trim() else ""
        val digest = MessageDigest.getInstance("SHA-256").digest(blob)
        val fp = Base64.getEncoder().withoutPadding().encodeToString(digest)
        val (typeBytes, pos0) = readSshString(blob, 0)
        val wireName = String(typeBytes, Charsets.US_ASCII)
        val bits = when {
            wireName == "ssh-ed25519" || wireName == "sk-ssh-ed25519@openssh.com" -> 256
            wireName == "ssh-rsa" -> {
                val (_, pos1) = readSshString(blob, pos0)
                val (n, _) = readSshString(blob, pos1)
                BigInteger(1, n).bitLength()
            }
            "nistp256" in wireName -> 256
            "nistp384" in wireName -> 384
            "nistp521" in wireName -> 521
            wireName == "ssh-dss" -> {
                val (p, _) = readSshString(blob, pos0)
                BigInteger(1, p).bitLength()
            }
            else -> 0
        }
        val warning = when {
            wireName == "ssh-dss" -> "DSA keys are deprecated and weak."
            wireName == "ssh-rsa" && bits < 2048 -> "RSA key is only $bits bits; use >= 3072 bits or ed25519."
            else -> ""
        }
        return SshKeyInfo(
            keyType = wireName.ifEmpty { keyType },
            bits = bits,
            fingerprintSha256 = "SHA256:$fp",
            comment = comment,
            warning = warning,
        )
    }
}
