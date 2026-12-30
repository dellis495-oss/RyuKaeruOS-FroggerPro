// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-OS encrypted KPV1 vault for KaeruPass (100% wire-compatible with Python kaeru_pass_core.py).
package org.froggerpro.pass.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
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

data class PassEntry(
    val title: String,
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val totpUri: String = "",
    val sshKey: String = "",
    val notes: String = "",
    val group: String = "General",
    val tags: List<String> = emptyList(),
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val createdUtc: String = PassVaultCodec.utcNow(),
    val updatedUtc: String = PassVaultCodec.utcNow(),
)

data class PassVault(
    val name: String = "Field Vault",
    val entries: List<PassEntry> = emptyList(),
    val version: Int = PassVaultCodec.VERSION,
    val updatedUtc: String = PassVaultCodec.utcNow(),
) {
    fun upsert(entry: PassEntry): PassVault {
        val now = PassVaultCodec.utcNow()
        val stamped = entry.copy(updatedUtc = now)
        val idx = entries.indexOfFirst { it.id == entry.id }
        val next = if (idx >= 0) {
            entries.toMutableList().apply { set(idx, stamped) }
        } else {
            entries + stamped
        }
        return copy(entries = next, updatedUtc = now)
    }

    fun delete(id: String): PassVault = copy(
        entries = entries.filterNot { it.id == id },
        updatedUtc = PassVaultCodec.utcNow(),
    )

    fun groups(): List<String> = entries.map { it.group.ifBlank { "General" } }.distinct().sorted()

    fun search(query: String = "", group: String = ""): List<PassEntry> {
        val q = query.trim().lowercase()
        val g = group.trim().lowercase()
        return entries.filter { e ->
            val groupOk = g.isEmpty() || g == "all" || e.group.lowercase() == g
            if (!groupOk) return@filter false
            if (q.isEmpty()) return@filter true
            val hay = buildString {
                append(e.title).append(' ')
                append(e.username).append(' ')
                append(e.url).append(' ')
                append(e.group).append(' ')
                append(e.notes).append(' ')
                append(e.tags.joinToString(" "))
            }.lowercase()
            q in hay
        }
    }
}

object PassVaultCodec {
    val MAGIC: ByteArray = "KPV1".toByteArray(StandardCharsets.US_ASCII)
    const val VERSION = 1
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_ITERATIONS = 1_000
    const val SALT_LEN = 16
    const val NONCE_LEN = 12
    const val HEADER_LEN = 4 + 1 + 4 + SALT_LEN + NONCE_LEN // 37 bytes
    const val GCM_TAG_BITS = 128
    const val CLIPBOARD_CLEAR_SECONDS = 45
    const val SHARED_VAULT_REL = "ryu-shared/vaults/kaerupass.kpv"

    private val isoUtc = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
    private val rng = SecureRandom()

    fun utcNow(): String = isoUtc.format(Instant.now())

    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        require(iterations >= MIN_ITERATIONS) { "PBKDF2 iterations must be >= $MIN_ITERATIONS" }
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    fun encrypt(
        vault: PassVault,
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
        val plaintext = MiniJson.stringify(toMap(vault)).toByteArray(StandardCharsets.UTF_8)
        val ct = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, useNonce))
            cipher.updateAAD(header)
            cipher.doFinal(plaintext)
        } finally {
            plaintext.fill(0)
            key.fill(0)
        }
        return header + ct
    }

    fun decrypt(blob: ByteArray, passphrase: String): PassVault {
        require(blob.size >= HEADER_LEN + 16) { "Vault file is too short or truncated" }
        for (i in 0 until 4) {
            require(blob[i] == MAGIC[i]) { "Not a KPV1 KaeruPass vault" }
        }
        val buf = ByteBuffer.wrap(blob, 4, 5).order(ByteOrder.BIG_ENDIAN)
        val version = buf.get().toInt() and 0xFF
        val iterations = buf.int
        require(version == VERSION) { "Unsupported KPV1 version: $version" }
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
            throw IllegalArgumentException("Wrong passphrase or tampered vault", exc)
        } finally {
            key.fill(0)
        }
        return try {
            @Suppress("UNCHECKED_CAST")
            val map = MiniJson.parse(String(plaintext, StandardCharsets.UTF_8)) as? Map<String, Any?>
                ?: error("Malformed vault payload")
            fromMap(map)
        } finally {
            plaintext.fill(0)
        }
    }

    private fun toMap(vault: PassVault): Map<String, Any?> = linkedMapOf(
        "version" to vault.version,
        "name" to vault.name,
        "updated_utc" to vault.updatedUtc,
        "entries" to vault.entries.map { e ->
            linkedMapOf(
                "id" to e.id,
                "title" to e.title,
                "username" to e.username,
                "password" to e.password,
                "url" to e.url,
                "totp_uri" to e.totpUri,
                "ssh_key" to e.sshKey,
                "notes" to e.notes,
                "group" to e.group.ifBlank { "General" },
                "tags" to e.tags.map { it.trim() }.filter { it.isNotEmpty() },
                "created_utc" to e.createdUtc,
                "updated_utc" to e.updatedUtc,
            )
        },
    )

    @Suppress("UNCHECKED_CAST")
    private fun fromMap(map: Map<String, Any?>): PassVault {
        val rawEntries = map["entries"] as? List<*> ?: emptyList<Any?>()
        val entries = rawEntries.mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val rawTags = m["tags"]
            val tags = when (rawTags) {
                is List<*> -> rawTags.mapNotNull { it?.toString()?.trim() }.filter { it.isNotEmpty() }
                is String -> rawTags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                else -> emptyList()
            }
            PassEntry(
                id = (m["id"] as? String)?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString().replace("-", ""),
                title = (m["title"] as? String)?.takeIf { it.isNotEmpty() } ?: "Untitled",
                username = m["username"] as? String ?: "",
                password = m["password"] as? String ?: "",
                url = m["url"] as? String ?: "",
                totpUri = m["totp_uri"] as? String ?: "",
                sshKey = m["ssh_key"] as? String ?: "",
                notes = m["notes"] as? String ?: "",
                group = (m["group"] as? String)?.takeIf { it.isNotEmpty() } ?: "General",
                tags = tags,
                createdUtc = (m["created_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: utcNow(),
                updatedUtc = (m["updated_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: utcNow(),
            )
        }
        return PassVault(
            name = (map["name"] as? String)?.takeIf { it.isNotEmpty() } ?: "Field Vault",
            entries = entries,
            version = (map["version"] as? Number)?.toInt() ?: VERSION,
            updatedUtc = (map["updated_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: utcNow(),
        )
    }

    // ------------------------------------------------------------ CSV import/export

    private val csvHeader = listOf("group", "title", "username", "password", "url", "totp_uri", "ssh_key", "notes", "tags")

    fun exportCsv(vault: PassVault): String = buildString {
        append(csvHeader.joinToString(",")).append("\r\n")
        for (e in vault.entries) {
            val cols = listOf(e.group, e.title, e.username, e.password, e.url, e.totpUri, e.sshKey, e.notes, e.tags.joinToString(","))
            append(cols.joinToString(",") { quoteCsv(it) }).append("\r\n")
        }
    }

    private fun quoteCsv(field: String): String =
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + field.replace("\"", "\"\"") + "\""
        } else {
            field
        }

    fun importCsv(text: String): List<PassEntry> {
        val rows = parseCsvRows(text)
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.trim().lowercase() }
        return rows.drop(1).mapNotNull { row ->
            val m = LinkedHashMap<String, String>()
            header.forEachIndexed { idx, col ->
                if (idx < row.size) m[col] = row[idx]
            }
            val title = m["title"] ?: m["name"] ?: ""
            val user = m["username"] ?: m["user"] ?: ""
            val pass = m["password"] ?: m["pass"] ?: ""
            if (title.isEmpty() && user.isEmpty() && pass.isEmpty()) return@mapNotNull null
            PassEntry(
                title = title.ifEmpty { "Untitled" },
                username = user,
                password = pass,
                url = m["url"] ?: m["website"] ?: "",
                totpUri = m["totp_uri"] ?: m["otpauth"] ?: m["totp"] ?: "",
                sshKey = m["ssh_key"] ?: "",
                notes = m["notes"] ?: "",
                group = (m["group"] ?: "").ifEmpty { "General" },
                tags = (m["tags"] ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() },
            )
        }
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        row.add(field.toString())
                        field.setLength(0)
                        if (row.any { it.isNotEmpty() }) rows.add(row)
                        row = ArrayList()
                    }
                    '\n' -> {
                        row.add(field.toString())
                        field.setLength(0)
                        if (row.any { it.isNotEmpty() }) rows.add(row)
                        row = ArrayList()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            if (row.any { it.isNotEmpty() }) rows.add(row)
        }
        return rows
    }

    // ------------------------------------------------------------ KeePass 2.x XML export/import

    private fun xmlEscape(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                '\t', '\n', '\r' -> append(ch)
                else -> if (ch.code >= 0x20) append(ch)
            }
        }
    }

    fun exportKeePassXml(vault: PassVault): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<KeePassFile>\n  <Meta><Generator>KaeruPass</Generator><DatabaseName>")
        append(xmlEscape(vault.name))
        append("</DatabaseName></Meta>\n  <Root>\n    <Group>\n      <Name>")
        append(xmlEscape(vault.name))
        append("</Name>\n")
        val grouped = vault.entries.groupBy { it.group.ifBlank { "General" } }.toSortedMap()
        for ((gname, list) in grouped) {
            append("      <Group>\n        <Name>").append(xmlEscape(gname)).append("</Name>\n")
            for (e in list) {
                append("        <Entry>\n          <Tags>").append(xmlEscape(e.tags.joinToString(";"))).append("</Tags>\n")
                fun put(k: String, v: String, prot: Boolean = false) {
                    val attr = if (prot) " ProtectInMemory=\"True\"" else ""
                    append("          <String><Key>").append(k).append("</Key><Value").append(attr).append(">")
                    append(xmlEscape(v)).append("</Value></String>\n")
                }
                put("Title", e.title)
                put("UserName", e.username)
                put("Password", e.password, prot = true)
                put("URL", e.url)
                put("Notes", e.notes)
                if (e.totpUri.isNotEmpty()) put("otp", e.totpUri, prot = true)
                if (e.sshKey.isNotEmpty()) put("SSHKey", e.sshKey)
                append("        </Entry>\n")
            }
            append("      </Group>\n")
        }
        append("    </Group>\n  </Root>\n</KeePassFile>\n")
    }

    fun importKeePassXml(xml: String): List<PassEntry> {
        // KeePass never writes a DOCTYPE; one could pull in other files. Android's parser does not
        // know the features below and throws, so the text check has to be the real guard.
        require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) {
            "This XML file is not a KeePass export"
        }
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            for ((feature, on) in listOf(
                "http://apache.org/xml/features/disallow-doctype-decl" to true,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            )) runCatching { setFeature(feature, on) }
            runCatching { isXIncludeAware = false }
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(xml)))
        val entries = ArrayList<PassEntry>()

        fun directText(el: org.w3c.dom.Element, tag: String): String {
            val nl = el.childNodes
            for (i in 0 until nl.length) {
                val n = nl.item(i)
                if (n is org.w3c.dom.Element && n.tagName == tag) return n.textContent ?: ""
            }
            return ""
        }

        fun walkGroup(gEl: org.w3c.dom.Element, parentName: String, isTop: Boolean) {
            val gname = directText(gEl, "Name").trim().ifEmpty { parentName }
            val nl = gEl.childNodes
            for (i in 0 until nl.length) {
                val node = nl.item(i) as? org.w3c.dom.Element ?: continue
                when (node.tagName) {
                    "Entry" -> {
                        val fields = LinkedHashMap<String, String>()
                        val elChildren = node.childNodes
                        for (j in 0 until elChildren.length) {
                            val s = elChildren.item(j) as? org.w3c.dom.Element ?: continue
                            if (s.tagName == "String") {
                                val k = directText(s, "Key")
                                if (k.isNotEmpty()) fields[k] = directText(s, "Value")
                            }
                        }
                        val tagsRaw = directText(node, "Tags")
                        val tags = tagsRaw.replace(',', ';').split(';').map { it.trim() }.filter { it.isNotEmpty() }
                        entries.add(
                            PassEntry(
                                title = (fields["Title"] ?: "").ifEmpty { "Untitled" },
                                username = fields["UserName"] ?: fields["Username"] ?: "",
                                password = fields["Password"] ?: "",
                                url = fields["URL"] ?: "",
                                totpUri = fields["otp"] ?: fields["TOTP"] ?: "",
                                sshKey = fields["SSHKey"] ?: "",
                                notes = fields["Notes"] ?: "",
                                group = if (isTop) gname.ifEmpty { "General" } else gname.ifEmpty { "General" },
                                tags = tags,
                            ),
                        )
                    }
                    "Group" -> walkGroup(node, if (isTop) "General" else gname, false)
                }
            }
        }

        val roots = doc.getElementsByTagName("Root")
        if (roots.length > 0) {
            val rootEl = roots.item(0) as org.w3c.dom.Element
            val nl = rootEl.childNodes
            for (i in 0 until nl.length) {
                val n = nl.item(i) as? org.w3c.dom.Element ?: continue
                if (n.tagName == "Group") walkGroup(n, "General", true)
            }
        }
        return entries
    }
}
