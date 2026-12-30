// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

/**
 * Strips potentially identifying tokens, paths, addresses and credentials from
 * diagnostic or crash reports before local export.
 */
object ReportRedactor {
    private val secretTokens = Regex(
        """\b(?:sk-ant-[A-Za-z0-9_-]{8,}|sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{16,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})\b""",
    )
    private val bearer = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]{8,}""")
    private const val SECRET_KEYS =
        """(?:[a-z0-9_-]*(?:password|passwd|passphrase|secret|api[_-]?key|private[_-]?key|token)|psk|ssid|site)"""
    // JSON and other quoted values, with spaces and escaped quotes inside
    private val quotedSecret = Regex("""(?i)(\b$SECRET_KEYS["']?\s*[:=]\s*)("(?:\\.|[^"\\])*"?|'(?:\\.|[^'\\])*'?)""")
    // A network name may hold spaces, so everything up to the next separator goes.
    private val plainSsid = Regex("""(?i)\b(ssid\s*[:=]\s*)[^\s"'<][^,;|\n]*?(?=\s+[a-z_]+=|[,;|\n]|$)""", RegexOption.MULTILINE)
    private val kvSecret = Regex("""(?i)\b($SECRET_KEYS)\s*([:=])\s*[^\s,;'"}\]<]+""")
    private val email = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val mac = Regex("""\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b""")
    private val ipv4 = Regex("""\b(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)\b""")
    private val ipv6 = Regex("""\b(?:[0-9A-Fa-f]{1,4}:){3,7}[0-9A-Fa-f]{1,4}\b""")
    private val shortIpv6 = Regex("""(?<![0-9A-Za-z:])(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4}){0,6})?::(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4}){0,6})(?![0-9A-Za-z:])""")
    private val userPath = Regex("""(/(?:sdcard|storage/emulated/\d+|data/media/\d+)/)[^\s'"\])},]+""")
    private val longId = Regex("""\b\d{14,16}\b""")

    fun redact(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        out = secretTokens.replace(out, "<redacted-token>")
        out = bearer.replace(out) { "${it.groupValues[1]} <redacted-token>" }
        out = quotedSecret.replace(out) { "${it.groupValues[1]}${it.groupValues[2][0]}<redacted>${it.groupValues[2][0]}" }
        out = plainSsid.replace(out) { "${it.groupValues[1]}<redacted>" }
        out = kvSecret.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}<redacted>" }
        out = email.replace(out, "<redacted-email>")
        out = mac.replace(out, "<redacted-mac>")
        out = ipv4.replace(out) { m ->
            if (m.value == "127.0.0.1" || m.value == "0.0.0.0") m.value else "<redacted-ip>"
        }
        out = shortIpv6.replace(out) { if (it.value == "::1" || it.value == "::") it.value else "<redacted-ipv6>" }
        out = ipv6.replace(out, "<redacted-ipv6>")
        out = userPath.replace(out) { "${it.groupValues[1]}<redacted-path>" }
        out = longId.replace(out, "<redacted-id>")
        return out
    }
}
