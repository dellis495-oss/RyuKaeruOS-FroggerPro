// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

import java.util.Base64

data class QrHistoryEntry(
    val id: String,
    val timestampMs: Long,
    val formatLabel: String,
    val kindName: String,
    val title: String,
    val raw: String,
)

/**
 * Pure Kotlin scan history codec (bounded at 40 items, Base64-safe fields) and
 * offline QR payload builders (Wi-Fi, vCard, Email, SMS, Geo).
 */
object QrHistoryCodec {
    const val MAX_ITEMS = 40

    fun encode(items: List<QrHistoryEntry>): String =
        items
            .filterNot { isExcludedFromHistory(it.raw, it.kindName) }
            .take(MAX_ITEMS)
            .joinToString("\n") { e ->
            listOf(
                e.id.replace('\t', ' '),
                e.timestampMs.toString(),
                b64(e.formatLabel),
                b64(e.kindName),
                b64(e.title),
                b64(e.raw),
            ).joinToString("\t")
        }

    fun decode(encoded: String?): List<QrHistoryEntry> {
        if (encoded.isNullOrBlank()) return emptyList()
        val out = mutableListOf<QrHistoryEntry>()
        for (line in encoded.lineSequence()) {
            val cols = line.split('\t')
            if (cols.size != 6) continue
            val ts = cols[1].toLongOrNull() ?: continue
            val fmt = unb64(cols[2]) ?: continue
            val kind = unb64(cols[3]) ?: continue
            val title = unb64(cols[4]) ?: continue
            val raw = unb64(cols[5]) ?: continue
            if (isExcludedFromHistory(raw, kind)) continue
            out += QrHistoryEntry(cols[0], ts, fmt, kind, title, raw)
            if (out.size >= MAX_ITEMS) break
        }
        return out
    }

    private fun isExcludedFromHistory(raw: String, kind: String): Boolean =
        RecoveryQrCard.isRecoveryUri(raw) ||
            kind.equals(QrPayloadKind.RECOVERY.label, ignoreCase = true) ||
            QrStreamCodec.isQrStreamFrame(raw) ||
            kind.equals(QrPayloadKind.AIRGAP.label, ignoreCase = true)

    private fun stripCrlf(v: String): String = v.replace("\r", "").replace("\n", "")

    fun escapeWifiField(v: String): String =
        stripCrlf(v).replace("\\", "\\\\").replace(";", "\\;").replace(":", "\\:").replace(",", "\\,")

    fun buildWifiQr(ssid: String, password: String, security: String, hidden: Boolean = false): String {
        val sec = when (security.uppercase()) {
            "WPA", "WPA2", "WPA3" -> "WPA"
            "WEP" -> "WEP"
            else -> "nopass"
        }
        val sb = StringBuilder("WIFI:T:$sec;S:${escapeWifiField(ssid.trim())};")
        if (sec != "nopass" && password.isNotEmpty()) {
            sb.append("P:${escapeWifiField(password)};")
        }
        if (hidden) sb.append("H:true;")
        sb.append(";")
        return sb.toString()
    }

    fun buildVCardQr(name: String, phone: String, email: String, org: String = ""): String = buildString {
        appendLine("BEGIN:VCARD")
        appendLine("VERSION:3.0")
        appendLine("FN:${stripCrlf(name).trim()}")
        if (org.isNotBlank()) appendLine("ORG:${stripCrlf(org).trim()}")
        if (phone.isNotBlank()) appendLine("TEL:${stripCrlf(phone).trim()}")
        if (email.isNotBlank()) appendLine("EMAIL:${stripCrlf(email).trim()}")
        append("END:VCARD")
    }

    fun buildEmailQr(to: String, subject: String = "", body: String = ""): String {
        val cleanTo = stripCrlf(to).substringBefore('?').substringBefore('&').substringBefore('#').trim()
        val params = buildList {
            if (subject.isNotBlank()) add("subject=${encodeParam(subject.trim())}")
            if (body.isNotBlank()) add("body=${encodeParam(body.trim())}")
        }
        return if (params.isEmpty()) "mailto:$cleanTo" else "mailto:$cleanTo?${params.joinToString("&")}"
    }

    fun buildSmsQr(phone: String, message: String = ""): String {
        val cleanPhone = stripCrlf(phone).replace(":", "").trim()
        return if (message.isBlank()) "SMSTO:$cleanPhone" else "SMSTO:$cleanPhone:${stripCrlf(message).trim()}"
    }

    fun buildGeoQr(lat: String, lon: String): String = "geo:${stripCrlf(lat).trim()},${stripCrlf(lon).trim()}"

    private fun encodeParam(s: String): String = buildString {
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if ((c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) || (c in '0'.code..'9'.code) || c == '-' .code || c == '_'.code || c == '.'.code) {
                append(c.toChar())
            } else {
                append("%%%02X".format(c))
            }
        }
    }

    private fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
    private fun unb64(s: String): String? = runCatching { String(Base64.getDecoder().decode(s), Charsets.UTF_8) }.getOrNull()
}
