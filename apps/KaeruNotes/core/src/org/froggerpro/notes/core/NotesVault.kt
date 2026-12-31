// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-OS encrypted KNV1 Markdown field notebook & Burn Notes (100% compatible with kaeru_notes_core.py).
package org.froggerpro.notes.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class NoteAttachment(
    val name: String,
    val kind: String = "file",
    val sha256: String = "",
    val bytes: Long = 0L,
    val preview: String = "",
)

data class NoteTemplate(
    val key: String,
    val label: String,
    val body: String,
    val tags: List<String>,
)

data class NoteEntry(
    val title: String,
    val body: String = "",
    val template: String = "quick",
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val burnAtEpoch: Long = 0L,
    val attachments: List<NoteAttachment> = emptyList(),
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val createdUtc: String = NotesVaultCodec.utcNow(),
    val updatedUtc: String = NotesVaultCodec.utcNow(),
) {
    fun isExpired(nowEpoch: Long = System.currentTimeMillis() / 1000L): Boolean =
        burnAtEpoch > 0L && nowEpoch >= burnAtEpoch

    fun remainingSeconds(nowEpoch: Long = System.currentTimeMillis() / 1000L): Long =
        if (burnAtEpoch <= 0L) -1L else (burnAtEpoch - nowEpoch).coerceAtLeast(0L)
}

data class BurnSweepResult(
    val vault: NotesVault,
    val sweptCount: Int,
    val burnedIds: List<String>,
    val remainingCount: Int,
    val checkedEpoch: Long,
)

data class NotesVault(
    val name: String = "Field Notebook",
    val notes: List<NoteEntry> = emptyList(),
    val version: Int = NotesVaultCodec.VERSION,
    val updatedUtc: String = NotesVaultCodec.utcNow(),
) {
    fun upsert(note: NoteEntry): NotesVault {
        val now = NotesVaultCodec.utcNow()
        val stamped = note.copy(updatedUtc = now)
        val idx = notes.indexOfFirst { it.id == note.id }
        val next = if (idx >= 0) {
            notes.toMutableList().apply { set(idx, stamped) }
        } else {
            notes + stamped
        }
        return copy(notes = next, updatedUtc = now)
    }

    fun delete(id: String): NotesVault = copy(
        notes = notes.filterNot { it.id == id },
        updatedUtc = NotesVaultCodec.utcNow(),
    )

    fun pruneExpired(nowEpoch: Long = System.currentTimeMillis() / 1000L): Pair<NotesVault, List<String>> {
        val burned = notes.filter { it.isExpired(nowEpoch) }.map { it.id }
        if (burned.isEmpty()) return this to emptyList()
        val kept = notes.filterNot { it.isExpired(nowEpoch) }
        return copy(notes = kept, updatedUtc = NotesVaultCodec.utcNow()) to burned
    }

    /**
     * Deterministically purge all expired burn notes and return a sanitized summary.
     * Never exposes purged note titles or bodies.
     */
    fun sweepExpiredBurnNotes(nowEpoch: Long = System.currentTimeMillis() / 1000L): BurnSweepResult {
        val (pruned, burnedIds) = pruneExpired(nowEpoch)
        return BurnSweepResult(
            vault = pruned,
            sweptCount = burnedIds.size,
            burnedIds = burnedIds,
            remainingCount = pruned.notes.size,
            checkedEpoch = nowEpoch,
        )
    }

    fun tags(): List<String> = notes
        .flatMap { it.tags }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }

    fun search(
        query: String = "",
        tag: String = "",
        includeExpired: Boolean = false,
        nowEpoch: Long = System.currentTimeMillis() / 1000L,
    ): List<NoteEntry> {
        val q = query.trim().lowercase()
        val t = tag.trim().lowercase()
        return notes.filter { n ->
            if (!includeExpired && n.isExpired(nowEpoch)) return@filter false
            if (t.isNotEmpty() && t != "all" && n.tags.none { it.equals(t, ignoreCase = true) }) return@filter false
            if (q.isEmpty()) return@filter true
            val hay = buildString {
                append(n.title).append(' ')
                append(n.body).append(' ')
                append(n.template).append(' ')
                append(n.tags.joinToString(" ")).append(' ')
                append(n.attachments.joinToString(" ") { it.name })
            }.lowercase()
            q in hay
        }.sortedWith(compareByDescending<NoteEntry> { it.pinned }.thenByDescending { it.updatedUtc })
    }
}

object NotesVaultCodec {
    val MAGIC: ByteArray = "KNV1".toByteArray(StandardCharsets.US_ASCII)
    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 1_000
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val HEADER_LEN = 4 + 1 + 4 + SALT_LEN + NONCE_LEN // 37 bytes
    const val GCM_TAG_BITS = 128
    const val SHARED_NOTES_REL = "ryu-shared/notes/kaerunotes.knv"

    val TEMPLATES: List<NoteTemplate> = listOf(
        NoteTemplate(
            key = "pentest",
            label = "Pentest Engagement",
            body = "# Pentest Engagement\n\n## Scope & Authorization\n- Client / Exercise:\n- Window (UTC):\n- In-scope targets:\n- Out-of-scope:\n\n## Enumeration\n- Open ports / services:\n- Credentials / tokens:\n\n## Findings\n### [Severity] Finding Title\n- Impact:\n- Evidence:\n- Remediation:\n",
            tags = listOf("pentest", "ops"),
        ),
        NoteTemplate(
            key = "wifi",
            label = "Wi-Fi Site Survey",
            body = "# Wi-Fi Site Survey\n\n## Site Metadata\n- Location:\n- Date (UTC):\n- Operator:\n\n## AP Observations\n| BSSID | SSID | Ch | Auth | RSSI | Notes |\n|---|---|---|---|---|---|\n| | | | | | |\n\n## Rogue AP / Downgrades\n- \n\n## BLE Trackers Observed\n- \n",
            tags = listOf("wifi", "recon"),
        ),
        NoteTemplate(
            key = "incident",
            label = "Incident Timeline",
            body = "# Incident Timeline\n\n## Summary\n- Severity:\n- Status:\n- Affected assets:\n\n## Timeline (UTC)\n- `00:00Z` Initial detection\n- `00:00Z` Containment step\n\n## Indicators of Compromise\n- IPs / Domains:\n- SHA-256 Hashes:\n\n## Next Actions\n- [ ] Preserve evidence\n- [ ] Rotate credentials\n",
            tags = listOf("incident", "dfir"),
        ),
        NoteTemplate(
            key = "quick",
            label = "Quick Field Note",
            body = "# Field Note\n\n- Context:\n- Key observation:\n\n## Details\n\n## Next Steps\n- [ ] \n",
            tags = listOf("field"),
        ),
    )

    val BURN_PRESETS: List<Pair<String, Long>> = listOf(
        "Never" to 0L,
        "15 min" to 900L,
        "1 hour" to 3600L,
        "24 hours" to 86_400L,
        "7 days" to 604_800L,
    )

    private val isoUtc = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
    private val rng = SecureRandom()

    fun utcNow(): String = isoUtc.format(Instant.now())

    fun newFromTemplate(
        templateKey: String,
        title: String = "",
        burnSeconds: Long = 0L,
        nowEpoch: Long = System.currentTimeMillis() / 1000L,
    ): NoteEntry {
        val tpl = TEMPLATES.firstOrNull { it.key == templateKey } ?: TEMPLATES.last()
        val burnAt = if (burnSeconds > 0L) nowEpoch + burnSeconds else 0L
        return NoteEntry(
            title = title.trim().ifEmpty { tpl.label },
            body = tpl.body,
            template = tpl.key,
            tags = tpl.tags,
            burnAtEpoch = burnAt,
        )
    }

    fun buildTranscriptNote(
        title: String,
        transcript: String,
        source: String = "KaeruVoice",
        burnSeconds: Long = 0L,
        nowEpoch: Long = System.currentTimeMillis() / 1000L,
    ): NoteEntry {
        val raw = transcript.toByteArray(StandardCharsets.UTF_8)
        val digest = sha256Hex(raw)
        val att = NoteAttachment(
            name = "${source.lowercase()}-transcript.txt",
            kind = "transcript",
            sha256 = digest,
            bytes = raw.size.toLong(),
            preview = transcript.take(240),
        )
        val body = "# $title\n\n> Imported from $source (`sha256:${digest.take(12)}`)\n\n${transcript.trim()}\n"
        val burnAt = if (burnSeconds > 0L) nowEpoch + burnSeconds else 0L
        return NoteEntry(
            title = title,
            body = body,
            template = "quick",
            tags = listOf("transcript", source.lowercase()),
            burnAtEpoch = burnAt,
            attachments = listOf(att),
        )
    }

    fun buildAttachmentFromFile(file: File, kind: String = "attachment", previewChars: Int = 240): NoteAttachment {
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val lower = file.name.lowercase()
        val isText = kind in setOf("transcript", "markdown", "text") ||
            listOf(".txt", ".md", ".json", ".log", ".csv").any { lower.endsWith(it) }
        val maxPreviewBytes = (previewChars * 4).coerceAtLeast(0)
        val previewBuf = if (isText && maxPreviewBytes > 0) java.io.ByteArrayOutputStream() else null
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
                total += n
                if (previewBuf != null && previewBuf.size() < maxPreviewBytes) {
                    val take = minOf(n, maxPreviewBytes - previewBuf.size())
                    previewBuf.write(buf, 0, take)
                }
            }
        }
        val digest = md.digest().joinToString("") { "%02x".format(it) }
        val preview = previewBuf?.toString(StandardCharsets.UTF_8.name())?.take(previewChars).orEmpty()
        return NoteAttachment(name = file.name, kind = kind, sha256 = digest, bytes = total, preview = preview)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun shredFile(file: File): Boolean {
        if (!file.isFile) return false
        val len = file.length()
        if (len > 0L) {
            RandomAccessFile(file, "rws").use { raf ->
                val buf = ByteArray(65536)
                var rem = len
                while (rem > 0L) {
                    val n = minOf(buf.size.toLong(), rem).toInt()
                    rng.nextBytes(buf)
                    raf.write(buf, 0, n)
                    rem -= n
                }
                raf.seek(0L)
                buf.fill(0)
                rem = len
                while (rem > 0L) {
                    val n = minOf(buf.size.toLong(), rem).toInt()
                    raf.write(buf, 0, n)
                    rem -= n
                }
                raf.fd.sync()
            }
        }
        return file.delete()
    }

    fun formatRemaining(seconds: Long): String = when {
        seconds < 0L -> "Persistent"
        seconds == 0L -> "Expired"
        seconds < 60L -> "${seconds}s"
        seconds < 3600L -> "${seconds / 60L}m"
        seconds < 86_400L -> "${seconds / 3600L}h"
        else -> "${seconds / 86_400L}d"
    }

    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= MIN_ITERATIONS) { "PBKDF2 iterations must be >= $MIN_ITERATIONS" }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    internal fun encryptPayloadBytes(vault: NotesVault): ByteArray =
        MiniJson.stringify(toMap(vault)).toByteArray(StandardCharsets.UTF_8)

    @Suppress("UNCHECKED_CAST")
    internal fun decryptPayloadBytes(plaintext: ByteArray): NotesVault {
        val map = MiniJson.parse(String(plaintext, StandardCharsets.UTF_8)) as? Map<String, Any?>
            ?: error("Malformed notes vault payload")
        return fromMap(map)
    }

    fun encrypt(
        vault: NotesVault,
        passphrase: String,
        iterations: Int = DEFAULT_ITERATIONS,
        salt: ByteArray? = null,
        nonce: ByteArray? = null,
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= MIN_ITERATIONS) { "PBKDF2 iterations must be >= $MIN_ITERATIONS" }
        val useSalt = salt ?: ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val useNonce = nonce ?: ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        require(useSalt.size == SALT_LEN && useNonce.size == NONCE_LEN) { "Invalid salt or nonce length" }

        val header = ByteBuffer.allocate(HEADER_LEN).order(ByteOrder.BIG_ENDIAN).apply {
            put(MAGIC)
            put(VERSION.toByte())
            putInt(iterations)
            put(useSalt)
            put(useNonce)
        }.array()

        val key = deriveKey(passphrase, useSalt, iterations)
        val ct = try {
            val plaintext = encryptPayloadBytes(vault)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, useNonce))
            cipher.updateAAD(header)
            cipher.doFinal(plaintext)
        } finally {
            key.fill(0)
        }
        return header + ct
    }

    fun decrypt(blob: ByteArray, passphrase: String): NotesVault {
        require(blob.size >= HEADER_LEN + 16) { "Notes vault is too short or truncated" }
        for (i in 0 until 4) {
            require(blob[i] == MAGIC[i]) { "Not a KNV1 KaeruNotes vault" }
        }
        val buf = ByteBuffer.wrap(blob, 4, 5).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get().toInt() and 0xFF
        val iterations = buf.int
        require(version == VERSION) { "Unsupported KNV1 version: $version" }
        require(iterations in MIN_ITERATIONS..10_000_000) { "Unsafe PBKDF2 iteration count: $iterations" }

        val header = blob.copyOfRange(0, HEADER_LEN)
        val salt = blob.copyOfRange(9, 9 + SALT_LEN)
        val nonce = blob.copyOfRange(9 + SALT_LEN, HEADER_LEN)
        val ct = blob.copyOfRange(HEADER_LEN, blob.size)
        val key = deriveKey(passphrase, salt, iterations)
        val plaintext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.updateAAD(header)
            cipher.doFinal(ct)
        } catch (exc: AEADBadTagException) {
            throw IllegalArgumentException("Wrong passphrase or tampered notes vault", exc)
        } finally {
            key.fill(0)
        }
        return decryptPayloadBytes(plaintext)
    }

    private fun toMap(vault: NotesVault): Map<String, Any?> = linkedMapOf(
        "version" to vault.version,
        "name" to vault.name,
        "updated_utc" to vault.updatedUtc,
        "notes" to vault.notes.map { n ->
            linkedMapOf(
                "id" to n.id,
                "title" to n.title,
                "body" to n.body,
                "template" to n.template.ifBlank { "quick" },
                "tags" to n.tags.map { it.trim() }.filter { it.isNotEmpty() },
                "pinned" to n.pinned,
                "burn_at_epoch" to n.burnAtEpoch,
                "attachments" to n.attachments.map { a ->
                    linkedMapOf(
                        "name" to a.name,
                        "kind" to a.kind,
                        "sha256" to a.sha256,
                        "bytes" to a.bytes,
                        "preview" to a.preview,
                    )
                },
                "created_utc" to n.createdUtc,
                "updated_utc" to n.updatedUtc,
            )
        },
    )

    @Suppress("UNCHECKED_CAST")
    private fun fromMap(map: Map<String, Any?>): NotesVault {
        val rawNotes = map["notes"] as? List<*> ?: emptyList<Any?>()
        val notes = rawNotes.mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val rawTags = m["tags"]
            val tags = when (rawTags) {
                is List<*> -> rawTags.mapNotNull { it?.toString()?.trim() }.filter { it.isNotEmpty() }
                is String -> rawTags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                else -> emptyList()
            }
            val rawAtt = m["attachments"] as? List<*> ?: emptyList<Any?>()
            val attachments = rawAtt.mapNotNull { a ->
                val am = a as? Map<String, Any?> ?: return@mapNotNull null
                NoteAttachment(
                    name = (am["name"] as? String)?.takeIf { it.isNotEmpty() } ?: "attachment",
                    kind = (am["kind"] as? String)?.takeIf { it.isNotEmpty() } ?: "file",
                    sha256 = am["sha256"] as? String ?: "",
                    bytes = (am["bytes"] as? Number)?.toLong() ?: 0L,
                    preview = am["preview"] as? String ?: "",
                )
            }
            NoteEntry(
                id = (m["id"] as? String)?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString().replace("-", ""),
                title = (m["title"] as? String)?.takeIf { it.isNotEmpty() } ?: "Untitled Note",
                body = m["body"] as? String ?: "",
                template = (m["template"] as? String)?.takeIf { it.isNotEmpty() } ?: "quick",
                tags = tags,
                pinned = m["pinned"] as? Boolean ?: false,
                burnAtEpoch = (m["burn_at_epoch"] as? Number)?.toLong() ?: 0L,
                attachments = attachments,
                createdUtc = (m["created_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: utcNow(),
                updatedUtc = (m["updated_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: utcNow(),
            )
        }
        return NotesVault(
            name = (map["name"] as? String)?.takeIf { it.isNotEmpty() } ?: "Field Notebook",
            notes = notes,
            version = (map["version"] as? Number)?.toInt() ?: VERSION,
            updatedUtc = (map["updated_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: utcNow(),
        )
    }
}
