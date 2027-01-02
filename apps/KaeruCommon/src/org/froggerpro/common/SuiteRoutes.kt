// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What each Kaeru app can do with a piece of text. Free of Android imports so the host tests can
// run it; KaeruSuite and SuiteSendSheet turn a route into an intent.
package org.froggerpro.common

/** What a piece of text most likely is. */
enum class SuiteKind(val label: String) {
    EMPTY("Empty"),
    URL("Web address"),
    OTPAUTH("Authenticator URI"),
    EMAIL("Email"),
    CIDR("Network range"),
    IPV4("IPv4 address"),
    IPV6("IPv6 address"),
    MAC("MAC address"),
    HASH("Hash"),
    PACKAGE("App package"),
    DOMAIN("Domain"),
    TEXT("Text"),
}

/**
 * One app of the suite. [pkg] is the ROM package; the standalone build adds [SUFFIX].
 * [mark] picks the pixel icon drawn by KaeruMark.
 */
enum class SuiteApp(val label: String, val pkg: String, val mark: String) {
    ASSISTANT("Crybaby", "org.froggerpro.assistant", "assistant"),
    RYUHEART("RyuHeart", "org.froggerpro.ryuheart", "frog"),
    OSINT("OSINT", "org.froggerpro.osint", "osint"),
    RECON("Recon", "org.froggerpro.recon", "recon"),
    DOLPHY("Dolphy", "org.froggerpro.dolphy", "dolphy"),
    PRIVACY("Privacy", "org.froggerpro.privacyaudit", "privacyaudit"),
    FILES("Files", "org.froggerpro.files", "files"),
    GLYPH("Glyph", "org.froggerpro.glyph", "glyph"),
    CAMERA("Camera", "org.froggerpro.camera", "camera"),
    QR("QR", "org.froggerpro.qr", "qr"),
    KEYBOARD("Keyboard", "org.froggerpro.keyboard", "keyboard"),
    LAUNCHER("Launcher", "org.froggerpro.launcher", "launcher"),
    PASS("Pass", "org.froggerpro.pass", "pass"),
    NOTES("Notes", "org.froggerpro.notes", "notes"),
    NET("Net", "org.froggerpro.net", "net"),
    DROP("Drop", "org.froggerpro.drop", "drop"),
    VOICE("Voice", "org.froggerpro.voice", "voice"),
    SDR("SDR", "org.froggerpro.sdr", "sdr"),
    ;

    companion object {
        const val SUFFIX = ".standalone"

        fun fromPackage(pkg: String): SuiteApp? = entries.firstOrNull { it.pkg == pkg.removeSuffix(SUFFIX) }
    }
}

/**
 * Something [app] can do with the text; [payload] is exactly what it will receive. [tab] names the
 * screen to open when the app's usual one is not where the action happens.
 */
data class SuiteRoute(val app: SuiteApp, val action: String, val payload: String, val tab: String? = null)

object SuiteRoutes {
    /** Binder transactions stay far below their limit, and receivers cap at or above this. */
    const val MAX_TEXT = 8000

    /** KaeruGlyph keeps 32 characters of marquee text. */
    const val MAX_GLYPH = 32

    /** Beyond this a QR code gets too dense to scan from a phone screen. */
    const val MAX_QR = 1200

    /** RyuHeart's port scanner. It fills in the target; the scan still starts by hand. */
    const val TAB_PORTS = "PORTS"

    private const val OCTET = "(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)"
    private val IPV4 = Regex("^(?:$OCTET\\.){3}$OCTET$")
    private val CIDR = Regex("^(?:$OCTET\\.){3}$OCTET/(?:[0-9]|[12]\\d|3[0-2])$")
    private val IPV6 = Regex("^[0-9A-Fa-f:]*:[0-9A-Fa-f:]*:[0-9A-Fa-f:.]*(?:%[A-Za-z0-9_.-]+)?$")
    private val MAC = Regex("^[0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){5}$")
    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    private val HEX = Regex("^[0-9A-Fa-f]+$")
    private val URL = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
    private val OTPAUTH = Regex("^otpauth://\\S+$", RegexOption.IGNORE_CASE)
    private val DOMAIN =
        Regex("^(?=.{3,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z][A-Za-z0-9-]{1,62}\\.?$")

    // Reverse-DNS names also parse as domains. A real domain almost never starts with one of these.
    private val PACKAGE = Regex("^(?:com|org|net|io|dev|app|me|edu|gov|co|de|fr|uk|eu|android|androidx)(?:\\.[A-Za-z][A-Za-z0-9_]*){2,}$")
    private val HASH_LENGTHS = setOf(32, 40, 56, 64, 96, 128)

    fun classify(raw: String): SuiteKind {
        val t = raw.trim()
        return when {
            t.isEmpty() -> SuiteKind.EMPTY
            OTPAUTH.matches(t) -> SuiteKind.OTPAUTH
            URL.matches(t) -> SuiteKind.URL
            MAC.matches(t) -> SuiteKind.MAC
            CIDR.matches(t) -> SuiteKind.CIDR
            IPV4.matches(t) -> SuiteKind.IPV4
            IPV6.matches(t) -> SuiteKind.IPV6
            EMAIL.matches(t) -> SuiteKind.EMAIL
            HEX.matches(t) && t.length in HASH_LENGTHS -> SuiteKind.HASH
            PACKAGE.matches(t) -> SuiteKind.PACKAGE
            DOMAIN.matches(t) -> SuiteKind.DOMAIN
            else -> SuiteKind.TEXT
        }
    }

    /** The host a network tool can work with, or null when [raw] does not name one. */
    fun hostOf(raw: String): String? {
        val t = raw.trim()
        return when (classify(t)) {
            SuiteKind.IPV4, SuiteKind.IPV6 -> t
            SuiteKind.DOMAIN -> t.trimEnd('.')
            SuiteKind.URL -> {
                val authority = t.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' && it != '\\' }
                val hostPort = authority.substringAfterLast('@')
                val host = if (hostPort.startsWith("[")) {
                    hostPort.substring(1).substringBefore(']')
                } else {
                    hostPort.substringBefore(':')
                }
                host.takeIf { classify(it) in setOf(SuiteKind.IPV4, SuiteKind.IPV6, SuiteKind.DOMAIN) }?.trimEnd('.')
            }
            else -> null
        }
    }

    /** Text the 3x5 matrix font can show: short, single line, printable ASCII. */
    fun fitsGlyph(raw: String): Boolean {
        val t = raw.trim()
        return t.length in 1..MAX_GLYPH && t.all { it in ' '..'~' }
    }

    /**
     * Everything the suite can do with [raw], most specific first. [self] is left out so an app
     * never offers to send to itself. Whether each app is installed is the caller's check, except
     * [hasRecon]: the ROM has no separate Recon app, so RyuHeart's own scanner takes the port check.
     */
    fun routesFor(raw: String, self: SuiteApp? = null, hasRecon: Boolean = true): List<SuiteRoute> {
        val text = raw.trim().take(MAX_TEXT)
        val kind = classify(text)
        if (kind == SuiteKind.EMPTY) return emptyList()
        val host = hostOf(text)
        val routes = buildList {
            if (kind == SuiteKind.OTPAUTH) {
                add(SuiteRoute(SuiteApp.PASS, "Add TOTP secret", text))
                add(SuiteRoute(SuiteApp.FILES, "Save encrypted (.kaeru)", text))
                if (text.length <= MAX_QR) add(SuiteRoute(SuiteApp.QR, "Make a QR code", text))
                return@buildList
            }
            when (kind) {
                SuiteKind.PACKAGE -> add(SuiteRoute(SuiteApp.PRIVACY, "Audit this app", text))
                SuiteKind.URL -> add(SuiteRoute(SuiteApp.PRIVACY, "Strip trackers offline", text))
                SuiteKind.TEXT -> add(SuiteRoute(SuiteApp.PRIVACY, "Check for hidden characters", text))
                else -> Unit
            }
            add(SuiteRoute(SuiteApp.OSINT, if (kind == SuiteKind.TEXT) "Open as target text" else "Look up", text))
            if (kind == SuiteKind.IPV4 || kind == SuiteKind.IPV6 || kind == SuiteKind.CIDR) {
                add(SuiteRoute(SuiteApp.NET, "Inspect firewall rule", text))
            }
            if (host != null) {
                val ports = "Check ports and banners"
                add(if (hasRecon) SuiteRoute(SuiteApp.RECON, ports, host) else SuiteRoute(SuiteApp.RYUHEART, ports, host, TAB_PORTS))
                add(SuiteRoute(SuiteApp.DOLPHY, "Open in network tools", host))
            } else if (kind == SuiteKind.TEXT) {
                add(SuiteRoute(SuiteApp.DOLPHY, "Prepare as NFC tag text", text))
            }
            if (host != null || kind == SuiteKind.CIDR || kind == SuiteKind.MAC || kind == SuiteKind.PACKAGE) {
                add(SuiteRoute(SuiteApp.RYUHEART, "Use as target", if (kind == SuiteKind.URL) text else host ?: text))
            }
            add(SuiteRoute(SuiteApp.ASSISTANT, "Draft an offline question", text))
            add(SuiteRoute(SuiteApp.NOTES, "Save as field note", text))
            add(SuiteRoute(SuiteApp.DROP, "Send via KaeruDrop", text))
            add(SuiteRoute(SuiteApp.FILES, "Save encrypted (.kaeru)", text))
            if (text.length <= MAX_QR) add(SuiteRoute(SuiteApp.QR, "Make a QR code", text))
            if (fitsGlyph(text)) add(SuiteRoute(SuiteApp.GLYPH, "Scroll on the Glyph Matrix", text))
        }
        return routes.filter { it.app != self }
    }
}
