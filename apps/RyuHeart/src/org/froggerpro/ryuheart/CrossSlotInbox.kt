// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-Slot Inbox (`ryu_shared/inbox/{from-linux,from-android}`): structured handoff manifests
// with SHA-256 verification and compact Home status card.
package org.froggerpro.ryuheart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

object CrossSlotInbox {
    const val SCHEMA_VERSION = 1
    const val DIR_FROM_LINUX = "ryu_shared/inbox/from-linux"
    const val DIR_FROM_ANDROID = "ryu_shared/inbox/from-android"

    data class HandoffEnvelope(
        val version: Int,
        val id: String,
        val createdUtc: String,
        val sourceSlot: String,
        val kind: String,
        val title: String,
        val filename: String,
        val sha256: String,
        val bytes: Long,
        val verified: Boolean? = null,
    )

    fun safeFilename(raw: String?): String = LinuxInbox.safeName(raw).replace(" ", "_")

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return buildString(digest.size * 2) {
            for (b in digest) append("%02x".format(b))
        }
    }

    fun utcNowIso(nowMs: Long = System.currentTimeMillis()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(nowMs))
    }

    fun newEnvelope(
        sourceSlot: String,
        kind: String,
        title: String,
        filename: String,
        payload: ByteArray,
        id: String = UUID.randomUUID().toString().replace("-", "").take(16),
        createdUtc: String = utcNowIso(),
    ): HandoffEnvelope = HandoffEnvelope(
        version = SCHEMA_VERSION,
        id = id,
        createdUtc = createdUtc,
        sourceSlot = sourceSlot,
        kind = kind,
        title = title.take(120),
        filename = safeFilename(filename),
        sha256 = sha256Hex(payload),
        bytes = payload.size.toLong(),
        verified = true,
    )

    private fun escJson(s: String): String = buildString(s.length + 4) {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    private fun parseFlatObject(raw: String): Map<String, Any?> {
        var i = 0
        fun ws() { while (i < raw.length && raw[i].isWhitespace()) i++ }
        fun parseStr(): String {
            require(raw[i++] == '"')
            val sb = StringBuilder()
            while (i < raw.length) {
                val c = raw[i++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    val e = raw[i++]
                    sb.append(when (e) {
                        '"', '\\', '/' -> e; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'
                        'u' -> { val hex = raw.substring(i, i + 4); i += 4; hex.toInt(16).toChar() }
                        else -> e
                    })
                } else sb.append(c)
            }
            error("unclosed string")
        }
        fun parseNum(): Long {
            val st = i
            while (i < raw.length && (raw[i].isDigit() || raw[i] == '-')) i++
            return raw.substring(st, i).toLong()
        }
        val out = LinkedHashMap<String, Any?>()
        ws(); require(raw[i++] == '{'); ws()
        if (raw.getOrNull(i) == '}') return out
        while (i < raw.length) {
            ws(); val k = parseStr(); ws(); require(raw[i++] == ':'); ws()
            out[k] = if (raw[i] == '"') parseStr() else parseNum()
            ws()
            when (raw[i++]) {
                '}' -> return out
                ',' -> continue
                else -> error("expected , or }")
            }
        }
        error("unclosed object")
    }

    fun toManifestJson(env: HandoffEnvelope): String = buildString {
        append("{\n")
        append("  \"version\": ").append(env.version).append(",\n")
        append("  \"id\": \"").append(escJson(env.id)).append("\",\n")
        append("  \"created_utc\": \"").append(escJson(env.createdUtc)).append("\",\n")
        append("  \"source_slot\": \"").append(escJson(env.sourceSlot)).append("\",\n")
        append("  \"kind\": \"").append(escJson(env.kind)).append("\",\n")
        append("  \"title\": \"").append(escJson(env.title)).append("\",\n")
        append("  \"filename\": \"").append(escJson(env.filename)).append("\",\n")
        append("  \"sha256\": \"").append(escJson(env.sha256.lowercase(Locale.US))).append("\",\n")
        append("  \"bytes\": ").append(env.bytes).append("\n")
        append('}')
    }

    fun parseManifest(raw: String?): HandoffEnvelope? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val o = parseFlatObject(raw)
            val version = (o["version"] as Long).toInt()
            val id = (o["id"] as String).trim()
            val created = (o["created_utc"] as String).trim()
            val slot = (o["source_slot"] as String).trim()
            val kind = (o["kind"] as String).trim()
            val title = (o["title"] as String).trim()
            val filename = (o["filename"] as String).trim()
            val sha = (o["sha256"] as String).trim().lowercase(Locale.US)
            val bytes = o["bytes"] as Long
            if (version < 1 || id.isEmpty() || filename.isEmpty() || filename.contains('/') || filename.contains("..") || sha.length != 64 || bytes < 0L) {
                return null
            }
            HandoffEnvelope(version, id, created, slot, kind, title, filename, sha, bytes)
        }.getOrNull()
    }

    fun verifyEnvelope(env: HandoffEnvelope, payload: ByteArray): HandoffEnvelope {
        val ok = payload.size.toLong() == env.bytes && sha256Hex(payload).equals(env.sha256, ignoreCase = true)
        return env.copy(verified = ok)
    }

    fun parseManifestStream(out: String): List<HandoffEnvelope> =
        out.split("\n---KAERU-MANIFEST---\n")
            .mapNotNull(::parseManifest)
            .sortedByDescending { it.createdUtc }

    suspend fun listFromLinux(): List<HandoffEnvelope> = withContext(Dispatchers.IO) {
        val cmd = "d=/mnt/ryu_shared/inbox/from-linux; [ -d \"\$d\" ] || exit 0; for f in \"\$d\"/*.json; do [ -f \"\$f\" ] || continue; cat \"\$f\"; printf '\\n---KAERU-MANIFEST---\\n'; done"
        val r = Root.run(cmd, 15)
        if (!r.ok) return@withContext emptyList()
        parseManifestStream(r.out)
    }
}

@Composable
internal fun CrossSlotInboxCard(model: AppModel) {
    var envelopes by remember { mutableStateOf<List<CrossSlotInbox.HandoffEnvelope>>(emptyList()) }
    var nonce by remember { mutableIntStateOf(0) }
    val isRoot = model.rootOk.value == true

    LaunchedEffect(isRoot, nonce) {
        if (!isRoot) {
            envelopes = emptyList()
            return@LaunchedEffect
        }
        envelopes = CrossSlotInbox.listFromLinux()
    }

    if (!isRoot || envelopes.isEmpty()) return

    val shape = remember { RoundedCornerShape(14.dp) }
    val dotAccent = KaeruTokens.EmeraldGlow
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaeruTokens.CardSheenBrush)
            .border(1.dp, KaeruTokens.specularBorderBrush(KaeruTokens.Emerald.copy(alpha = 0.45f)), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotAccent),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Waiting from Linux",
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            StatusPill("${envelopes.size} READY", KaeruTokens.Emerald)
        }
        envelopes.take(3).forEach { env ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    env.title.ifBlank { env.filename },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${env.kind.uppercase()} · ${env.sha256.take(8)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = { model.open(Tab.LINUX) }, label = { Text("Open Inbox", fontSize = 12.sp) })
            AssistChip(onClick = { nonce++ }, label = { Text("Refresh", fontSize = 12.sp) })
        }
    }
}
