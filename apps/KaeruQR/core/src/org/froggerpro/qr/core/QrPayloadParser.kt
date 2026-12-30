// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.qr.core

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

enum class QrPayloadKind(val label: String) {
    URL("Web Link"),
    WIFI("Wi-Fi Network"),
    OTP("2FA Authenticator"),
    CONTACT("Contact Card"),
    CRYPTO("Crypto Address"),
    RECOVERY("LUKS2 Recovery"),
    AIRGAP("Air-Gap Stream"),
    EMAIL("Email"),
    PHONE("Phone Number"),
    SMS("SMS Message"),
    GEO("Location"),
    EVENT("Calendar Event"),
    PRODUCT("Product Barcode"),
    TEXT("Plain Text"),
}

enum class QrRiskLevel(val label: String) {
    SAFE("CLEAN"),
    CAUTION("CAUTION"),
    HIGH("WARNING"),
}

data class QrField(
    val label: String,
    val value: String,
    val sensitive: Boolean = false,
)

data class ParsedQrPayload(
    val raw: String,
    val formatLabel: String,
    val kind: QrPayloadKind,
    val title: String,
    val summary: String,
    val cleanUrl: String? = null,
    val strippedTrackers: List<String> = emptyList(),
    val fields: List<QrField> = emptyList(),
    val warnings: List<String> = emptyList(),
    val risk: QrRiskLevel = QrRiskLevel.SAFE,
    val osintTarget: String? = null,
    val wifiSsid: String? = null,
    val wifiPassword: String? = null,
    val wifiSecurity: String? = null,
    val wifiHidden: Boolean = false,
)

/**
 * Pure Kotlin offline QR/barcode payload classifier, URL tracker stripper, and phishing/risk analyzer.
 * Zero Android dependencies so it runs in fast host tests.
 */
object QrPayloadParser {
    private val TRACKING_EXACT = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "twclid",
        "yclid", "mc_cid", "mc_eid", "igshid", "si", "s", "spm", "ref",
        "ref_src", "ref_url", "feature", "mkt_tok", "vero_id", "_hsenc",
        "_hsmi", "oly_anon_id", "oly_enc_id", "rb_clickid", "wickedid",
    )

    private val URL_SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "ow.ly", "is.gd", "buff.ly",
        "cutt.ly", "rb.gy", "shorturl.at", "tiny.cc", "rebrand.ly", "lnkd.in",
        "qrco.de", "qrfy.io", "qr.ae",
    )

    private val SUSPICIOUS_TLDS = setOf(
        "zip", "mov", "top", "xyz", "gq", "tk", "ml", "cf", "ga", "click", "loan", "work",
    )

    private val IPV4_RE = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val PRODUCT_FORMATS = setOf("EAN_8", "EAN_13", "UPC_A", "UPC_E", "DATA_BAR", "ITF")

    fun parse(raw: String, formatLabel: String = "QR_CODE"): ParsedQrPayload {
        val text = raw.trim()
        if (text.isEmpty()) {
            return ParsedQrPayload(
                raw = raw,
                formatLabel = formatLabel,
                kind = QrPayloadKind.TEXT,
                title = "Empty payload",
                summary = "(no text content)",
            )
        }
        val upper = text.uppercase()
        return when {
            upper.startsWith("WIFI:") -> parseWifi(text, formatLabel)
            upper.startsWith("OTPAUTH://") -> parseOtp(text, formatLabel)
            upper.startsWith("RYU-LUKS-RECOVERY://") -> parseRecovery(text, formatLabel)
            QrStreamCodec.isQrStreamFrame(text) -> parseAirGapFrame(text, formatLabel)
            upper.startsWith("BEGIN:VCARD") -> parseVCard(text, formatLabel)
            upper.startsWith("MECARD:") -> parseMeCard(text, formatLabel)
            upper.startsWith("BEGIN:VEVENT") -> parseEvent(text, formatLabel)
            upper.startsWith("HTTP://") || upper.startsWith("HTTPS://") -> parseUrl(text, formatLabel)
            upper.startsWith("MAILTO:") || upper.startsWith("MATMSG:") -> parseEmail(text, formatLabel)
            upper.startsWith("TEL:") -> parsePhone(text, formatLabel)
            upper.startsWith("SMSTO:") || upper.startsWith("SMS:") -> parseSms(text, formatLabel)
            upper.startsWith("GEO:") -> parseGeo(text, formatLabel)
            upper.startsWith("BITCOIN:") || upper.startsWith("ETHEREUM:") ||
                upper.startsWith("MONERO:") || upper.startsWith("LIGHTNING:") -> parseCrypto(text, formatLabel)
            formatLabel.uppercase() in PRODUCT_FORMATS && text.all { it.isDigit() } -> ParsedQrPayload(
                raw = text,
                formatLabel = formatLabel,
                kind = QrPayloadKind.PRODUCT,
                title = "Barcode $text",
                summary = "$formatLabel product identifier",
                fields = listOf(QrField("Code", text), QrField("Symbology", formatLabel)),
            )
            else -> ParsedQrPayload(
                raw = text,
                formatLabel = formatLabel,
                kind = QrPayloadKind.TEXT,
                title = text.lineSequence().firstOrNull()?.take(48) ?: "Text",
                summary = "${text.length} chars · $formatLabel",
                fields = listOf(QrField("Text", text)),
                osintTarget = detectEmbeddedOsintTarget(text),
            )
        }
    }

    private fun parseUrl(raw: String, formatLabel: String): ParsedQrPayload {
        val warnings = mutableListOf<String>()
        val uri = runCatching { URI(raw) }.getOrNull()
        val scheme = uri?.scheme?.lowercase() ?: if (raw.lowercase().startsWith("http://")) "http" else "https"
        val host = uri?.host?.lowercase().orEmpty()
        val port = uri?.port ?: -1
        val userInfo = uri?.rawUserInfo

        val rawAuthority = raw.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
        val hasBackslashInAuthority = '\\' in rawAuthority
        if (hasBackslashInAuthority) {
            warnings += "URL authority contains backslash (\\) — common browser-normalization phishing trick."
        }
        if (scheme == "http") warnings += "Unencrypted HTTP link (cleartext traffic)."
        if (!userInfo.isNullOrBlank()) warnings += "URL contains embedded credentials/user-info (@) — common phishing trick."
        val isLiteralIp = host.isNotEmpty() && (IPV4_RE.matches(host) || host.startsWith("["))
        if (host.isNotEmpty()) {
            if (host.startsWith("xn--") || host.contains(".xn--")) {
                warnings += "Punycode / internationalized domain (IDN) — inspect carefully for lookalike characters."
            }
            if (isLiteralIp) {
                warnings += "Direct IP-address URL instead of a domain name."
            }
            if (host in URL_SHORTENERS || URL_SHORTENERS.any { host.endsWith(".$it") }) {
                warnings += "URL shortener hides final destination — inspect in KaeruOSINT before opening."
            }
            val tld = host.substringAfterLast('.', "")
            if (tld in SUSPICIOUS_TLDS) {
                warnings += "High-abuse TLD (.$tld) — verify before trusting."
            }
            if (port > 0 && port !in setOf(80, 443)) {
                warnings += "Non-standard port ($port)."
            }
        } else {
            warnings += "Malformed URL host."
        }

        val (cleanUrl, stripped) = stripTrackingParams(raw)
        val risk = when {
            hasBackslashInAuthority || uri == null || host.isEmpty() ||
                !userInfo.isNullOrBlank() || host.contains("xn--") || isLiteralIp -> QrRiskLevel.HIGH
            warnings.isNotEmpty() -> QrRiskLevel.CAUTION
            else -> QrRiskLevel.SAFE
        }
        val fields = buildList {
            add(QrField("Host", host.ifBlank { "(unknown)" }))
            add(QrField("Scheme", scheme.uppercase()))
            if (port > 0) add(QrField("Port", port.toString()))
            if (stripped.isNotEmpty()) add(QrField("Trackers removed", stripped.joinToString(", ")))
            add(QrField("Clean URL", cleanUrl))
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.URL,
            title = host.ifBlank { raw.take(48) },
            summary = if (stripped.isNotEmpty()) "${stripped.size} tracker param(s) stripped" else cleanUrl.take(96),
            cleanUrl = cleanUrl,
            strippedTrackers = stripped,
            fields = fields,
            warnings = warnings,
            risk = risk,
            osintTarget = host.ifBlank { cleanUrl },
        )
    }

    /** Strips common analytics/ad-tracking query parameters while preserving functional query params. */
    fun stripTrackingParams(url: String): Pair<String, List<String>> {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return url to emptyList()
        val hashIdx = url.indexOf('#', qIdx)
        val base = url.substring(0, qIdx)
        val query = if (hashIdx >= 0) url.substring(qIdx + 1, hashIdx) else url.substring(qIdx + 1)
        val frag = if (hashIdx >= 0) url.substring(hashIdx) else ""
        if (query.isEmpty()) return url to emptyList()

        val kept = mutableListOf<String>()
        val stripped = mutableListOf<String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val key = part.substringBefore('=').lowercase()
            if (key.startsWith("utm_") || key in TRACKING_EXACT) {
                stripped += key
            } else {
                kept += part
            }
        }
        if (stripped.isEmpty()) return url to emptyList()
        val rebuilt = if (kept.isEmpty()) base + frag else "$base?${kept.joinToString("&")}$frag"
        return rebuilt to stripped
    }

    private fun parseWifi(raw: String, formatLabel: String): ParsedQrPayload {
        val body = raw.substring(5)
        val parts = splitEscaped(body, ';')
        var ssid = ""
        var pass = ""
        var sec = "nopass"
        var hidden = false
        for (p in parts) {
            val idx = p.indexOf(':')
            if (idx <= 0) continue
            val k = p.substring(0, idx).uppercase()
            val v = unescapeQr(p.substring(idx + 1))
            when (k) {
                "S" -> ssid = v
                "P" -> pass = v
                "T" -> sec = v.ifBlank { "nopass" }
                "H" -> hidden = v.equals("true", ignoreCase = true) || v == "1"
            }
        }
        val warnings = mutableListOf<String>()
        val secUpper = sec.uppercase()
        if (secUpper == "NOPASS" || secUpper == "OPEN") warnings += "Open Wi-Fi network (unencrypted wireless link)."
        if (secUpper == "WEP") warnings += "Legacy WEP encryption is trivially crackable."
        val risk = if (warnings.isNotEmpty()) QrRiskLevel.CAUTION else QrRiskLevel.SAFE
        val fields = buildList {
            add(QrField("SSID", ssid.ifBlank { "(hidden/empty)" }))
            add(QrField("Security", sec))
            if (pass.isNotEmpty()) add(QrField("Password", pass, sensitive = true))
            if (hidden) add(QrField("Hidden SSID", "Yes"))
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.WIFI,
            title = ssid.ifBlank { "Wi-Fi Network" },
            summary = "Security: $sec" + if (hidden) " · Hidden" else "",
            fields = fields,
            warnings = warnings,
            risk = risk,
            wifiSsid = ssid,
            wifiPassword = pass,
            wifiSecurity = sec,
            wifiHidden = hidden,
        )
    }

    private fun parseAirGapFrame(raw: String, formatLabel: String): ParsedQrPayload {
        val frame = runCatching { QrStreamCodec.parseFrame(raw) }.getOrElse { err ->
            return ParsedQrPayload(
                raw = raw,
                formatLabel = formatLabel,
                kind = QrPayloadKind.AIRGAP,
                title = "Invalid Air-Gap Frame",
                summary = err.message ?: "CRC or KQR1 format error",
                fields = listOf(QrField("Frame", raw, sensitive = true)),
                warnings = listOf(
                    "KQR1 air-gap frame failed validation (${err.message ?: "invalid"}).",
                    "Excluded from persistent history.",
                ),
                risk = QrRiskLevel.HIGH,
            )
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.AIRGAP,
            title = "Air-Gap Chunk ${frame.index}/${frame.total}",
            summary = "Transfer ${frame.transferId.take(8)}… · CRC ${frame.crc32Hex} (no history)",
            fields = listOf(
                QrField("Transfer ID", frame.transferId),
                QrField("Chunk", "${frame.index} / ${frame.total}"),
                QrField("CRC-32", frame.crc32Hex),
                QrField("SHA-256 Prefix", frame.sha256Prefix),
                QrField("Chunk Data", "${frame.data.size} bytes", sensitive = true),
            ),
            warnings = listOf("Air-gapped KQR1 stream frame — excluded from persistent history."),
            risk = QrRiskLevel.SAFE,
        )
    }

    private fun parseRecovery(raw: String, formatLabel: String): ParsedQrPayload {
        val parsed = runCatching { RecoveryQrCard.parse(raw) }.getOrElse { err ->
            return ParsedQrPayload(
                raw = raw,
                formatLabel = formatLabel,
                kind = QrPayloadKind.RECOVERY,
                title = "Invalid Recovery QR",
                summary = err.message ?: "CRC or format error",
                fields = listOf(QrField("Payload", raw, sensitive = true)),
                warnings = listOf(
                    "LUKS2 recovery QR failed validation (${err.message ?: "invalid"}).",
                    "Never save recovery keys to plaintext history or screenshots.",
                ),
                risk = QrRiskLevel.HIGH,
            )
        }
        val b32 = RecoveryQrCard.base32EncodeNoPad(parsed.keyBytes)
        parsed.zeroize()
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.RECOVERY,
            title = "Recovery Key · ${parsed.target} (slot ${parsed.slot})",
            summary = "Offline LUKS2 recovery key · CRC ${parsed.crcHex} (excluded from history)",
            fields = listOf(
                QrField("Target", parsed.target),
                QrField("Slot", parsed.slot.toString()),
                QrField("CRC-32 (SHA-256)", parsed.crcHex),
                QrField("Recovery Key", b32, sensitive = true),
            ),
            warnings = listOf("Contains an offline LUKS2 recovery key — keep offline and never save to history."),
            risk = QrRiskLevel.CAUTION,
        )
    }

    private fun parseOtp(raw: String, formatLabel: String): ParsedQrPayload {
        val uri = runCatching { URI(raw) }.getOrNull()
        val type = uri?.host?.uppercase() ?: "TOTP"
        val label = urlDecode(uri?.rawPath?.trimStart('/').orEmpty())
        val params = parseQuery(uri?.rawQuery.orEmpty())
        val issuer = params["issuer"] ?: label.substringBefore(':', "")
        val secret = params["secret"].orEmpty()
        val algo = params["algorithm"] ?: "SHA1"
        val digits = params["digits"] ?: "6"
        val period = params["period"] ?: "30"
        val fields = buildList {
            add(QrField("Type", type))
            if (issuer.isNotBlank()) add(QrField("Issuer", issuer))
            if (label.isNotBlank()) add(QrField("Account", label))
            if (secret.isNotBlank()) add(QrField("Secret", secret, sensitive = true))
            add(QrField("Parameters", "$algo · $digits digits · ${period}s"))
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.OTP,
            title = issuer.ifBlank { label.ifBlank { "2FA Seed" } },
            summary = "$type authenticator secret (masked for privacy)",
            fields = fields,
            warnings = listOf("Contains a 2FA private seed — keep off screenshots and untrusted clipboards."),
            risk = QrRiskLevel.CAUTION,
        )
    }

    private fun parseVCard(raw: String, formatLabel: String): ParsedQrPayload {
        val fields = mutableListOf<QrField>()
        var fullName = ""
        for (line in raw.lines()) {
            val l = line.trim()
            val idx = l.indexOf(':')
            if (idx <= 0) continue
            val key = l.substring(0, idx).substringBefore(';').uppercase()
            val value = l.substring(idx + 1).trim()
            if (value.isEmpty()) continue
            when (key) {
                "FN" -> { fullName = value; fields += QrField("Name", value) }
                "ORG" -> fields += QrField("Organization", value)
                "TEL" -> fields += QrField("Phone", value)
                "EMAIL" -> fields += QrField("Email", value)
                "URL" -> fields += QrField("URL", value)
                "TITLE" -> fields += QrField("Title", value)
            }
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.CONTACT,
            title = fullName.ifBlank { "vCard Contact" },
            summary = "${fields.size} contact field(s)",
            fields = fields,
        )
    }

    private fun parseMeCard(raw: String, formatLabel: String): ParsedQrPayload {
        val fields = mutableListOf<QrField>()
        var name = ""
        for (p in splitEscaped(raw.substring(7), ';')) {
            val idx = p.indexOf(':')
            if (idx <= 0) continue
            val k = p.substring(0, idx).uppercase()
            val v = unescapeQr(p.substring(idx + 1))
            if (v.isEmpty()) continue
            when (k) {
                "N" -> { name = v; fields += QrField("Name", v) }
                "TEL" -> fields += QrField("Phone", v)
                "EMAIL" -> fields += QrField("Email", v)
                "URL" -> fields += QrField("URL", v)
                "ORG" -> fields += QrField("Organization", v)
            }
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.CONTACT,
            title = name.ifBlank { "MeCard Contact" },
            summary = "${fields.size} contact field(s)",
            fields = fields,
        )
    }

    private fun parseEvent(raw: String, formatLabel: String): ParsedQrPayload {
        val fields = mutableListOf<QrField>()
        var title = ""
        for (line in raw.lines()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val k = line.substring(0, idx).substringBefore(';').uppercase()
            val v = line.substring(idx + 1).trim()
            when (k) {
                "SUMMARY" -> { title = v; fields += QrField("Event", v) }
                "DTSTART" -> fields += QrField("Starts", v)
                "DTEND" -> fields += QrField("Ends", v)
                "LOCATION" -> fields += QrField("Location", v)
            }
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.EVENT,
            title = title.ifBlank { "Calendar Event" },
            summary = "${fields.size} event field(s)",
            fields = fields,
        )
    }

    private fun parseEmail(raw: String, formatLabel: String): ParsedQrPayload {
        return if (raw.uppercase().startsWith("MATMSG:")) {
            val map = splitEscaped(raw.substring(7), ';').mapNotNull { p ->
                val i = p.indexOf(':')
                if (i <= 0) null else p.substring(0, i).uppercase() to unescapeQr(p.substring(i + 1))
            }.toMap()
            val to = map["TO"].orEmpty()
            val sub = map["SUB"].orEmpty()
            val body = map["BODY"].orEmpty()
            ParsedQrPayload(
                raw = raw,
                formatLabel = formatLabel,
                kind = QrPayloadKind.EMAIL,
                title = to.ifBlank { "Email" },
                summary = sub.ifBlank { "Email address" },
                fields = listOfNotNull(
                    to.takeIf { it.isNotBlank() }?.let { QrField("To", it) },
                    sub.takeIf { it.isNotBlank() }?.let { QrField("Subject", it) },
                    body.takeIf { it.isNotBlank() }?.let { QrField("Body", it) },
                ),
                osintTarget = to.ifBlank { null },
            )
        } else {
            val after = raw.substring(7)
            val addr = after.substringBefore('?').trim()
            val params = parseQuery(after.substringAfter('?', ""))
            ParsedQrPayload(
                raw = raw,
                formatLabel = formatLabel,
                kind = QrPayloadKind.EMAIL,
                title = addr.ifBlank { "Email" },
                summary = params["subject"].orEmpty().ifBlank { "Email link" },
                fields = listOfNotNull(
                    addr.takeIf { it.isNotBlank() }?.let { QrField("To", it) },
                    params["subject"]?.let { QrField("Subject", it) },
                    params["body"]?.let { QrField("Body", it) },
                ),
                osintTarget = addr.ifBlank { null },
            )
        }
    }

    private fun parsePhone(raw: String, formatLabel: String): ParsedQrPayload {
        val number = raw.substring(4).trim()
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.PHONE,
            title = number.ifBlank { "Phone" },
            summary = "Telephone URI",
            fields = listOf(QrField("Phone", number)),
        )
    }

    private fun parseSms(raw: String, formatLabel: String): ParsedQrPayload {
        val body = raw.substringAfter(':')
        val to = body.substringBefore(':')
        val msg = body.substringAfter(':', "")
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.SMS,
            title = to.ifBlank { "SMS" },
            summary = msg.take(80).ifBlank { "SMS message" },
            fields = listOfNotNull(
                to.takeIf { it.isNotBlank() }?.let { QrField("Recipient", it) },
                msg.takeIf { it.isNotBlank() }?.let { QrField("Message", it) },
            ),
        )
    }

    private fun parseGeo(raw: String, formatLabel: String): ParsedQrPayload {
        val coords = raw.substring(4).substringBefore('?')
        val query = raw.substringAfter('?', "")
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.GEO,
            title = coords.ifBlank { "Coordinates" },
            summary = "Geographic location",
            fields = listOfNotNull(
                QrField("Coordinates", coords),
                query.takeIf { it.isNotBlank() }?.let { QrField("Query", urlDecode(it)) },
            ),
        )
    }

    private fun parseCrypto(raw: String, formatLabel: String): ParsedQrPayload {
        val scheme = raw.substringBefore(':').lowercase()
        val after = raw.substringAfter(':')
        val addr = after.substringBefore('?')
        val params = parseQuery(after.substringAfter('?', ""))
        val fields = buildList {
            add(QrField("Asset", scheme.replaceFirstChar { it.uppercase() }))
            add(QrField("Address", addr))
            params["amount"]?.let { add(QrField("Amount", it)) }
            params["label"]?.let { add(QrField("Label", it)) }
        }
        return ParsedQrPayload(
            raw = raw,
            formatLabel = formatLabel,
            kind = QrPayloadKind.CRYPTO,
            title = "${scheme.uppercase()} payment",
            summary = addr.take(42),
            fields = fields,
            warnings = listOf("Verify recipient address character-by-character before sending funds."),
            risk = QrRiskLevel.CAUTION,
            osintTarget = addr.ifBlank { null },
        )
    }

    private fun detectEmbeddedOsintTarget(text: String): String? {
        val urlMatch = Regex("""https?://\S+""").find(text)?.value
        if (urlMatch != null) return urlMatch
        val ipMatch = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""").find(text)?.value
        if (ipMatch != null) return ipMatch
        val emailMatch = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""").find(text)?.value
        return emailMatch
    }

    private fun parseQuery(q: String): Map<String, String> {
        if (q.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in q.split('&')) {
            if (part.isEmpty()) continue
            val k = urlDecode(part.substringBefore('='))
            val v = urlDecode(part.substringAfter('=', ""))
            if (k.isNotEmpty()) out[k] = v
        }
        return out
    }

    private fun urlDecode(s: String): String =
        runCatching { URLDecoder.decode(s, StandardCharsets.UTF_8.name()) }.getOrDefault(s)

    private fun splitEscaped(input: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var escaped = false
        for (ch in input) {
            if (escaped) {
                cur.append('\\').append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == delimiter) {
                if (cur.isNotEmpty()) out += cur.toString()
                cur.setLength(0)
            } else {
                cur.append(ch)
            }
        }
        if (escaped) cur.append('\\')
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    private fun unescapeQr(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                out.append(s[i + 1])
                i += 2
            } else {
                out.append(s[i])
                i++
            }
        }
        return out.toString()
    }
}
