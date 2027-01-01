// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil.core

enum class Mode(val id: String, val title: String, val about: String) {
    OFF("off", "Off", "Your internet provider can see which sites you visit."),
    VPN("vpn", "VPN", "Everything goes through your own server at home. Fast, and safe on strange Wi-Fi."),
    TOR("tor", "Tor", "Sites cannot see where you are. Slower. Calls and some games will not work."),
    BOTH("both", "VPN + Tor", "First your own server, then Tor. Your provider cannot see that you use Tor. Slowest.");

    val needsServer get() = this == VPN || this == BOTH
    val usesTor get() = this == TOR || this == BOTH

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id }
    }
}

enum class Stage(val id: String) {
    OFF("off"), WAITING("waiting"), CONNECTING("connecting"), ON("on"), RETRYING("retrying"),
    /** There is no tunnel at all, so apps use the normal connection. */
    EXPOSED("exposed");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id }
    }
}

data class Status(val mode: Mode = Mode.OFF, val stage: Stage = Stage.OFF, val progress: Int = 0) {
    /** What the owner reads. Anything but ON and EXPOSED also means: nothing gets out. */
    val headline: String
        get() = when (stage) {
            Stage.OFF -> "Veil is off"
            Stage.WAITING -> "Waiting for the internet"
            Stage.CONNECTING ->
                if (mode.usesTor && progress > 0) "Connecting to Tor, $progress%"
                else if (mode == Mode.VPN) "Connecting to your server" else "Connecting"
            Stage.ON -> when (mode) {
                Mode.VPN -> "Protected by your server"
                Mode.TOR -> "Protected by Tor"
                Mode.BOTH -> "Protected by your server and Tor"
                Mode.OFF -> "Veil is off"
            }
            Stage.RETRYING -> "Connection lost, trying again"
            Stage.EXPOSED -> "Not protected"
        }
    val blocking get() = mode != Mode.OFF && stage != Stage.ON && stage != Stage.EXPOSED
}

/** The part of a server file that Android needs to know. */
data class Server(val addresses: List<String>, val dns: List<String>, val endpoints: List<String>, val allV4: Boolean, val allV6: Boolean) {
    /** Why this file cannot be used, or null when it is fine. */
    val problem: String?
        get() = when {
            !allV4 -> "This file only covers part of the internet, so the rest would not work. AllowedIPs must hold 0.0.0.0/0."
            dns.isEmpty() -> "This file has no DNS line, so names of sites could not be looked up."
            addresses.none { ':' !in it } -> "This file has no IPv4 address."
            else -> null
        }
}

/** How the phone's tunnel is set up. It stays the same while modes change, so nothing slips out in between. */
data class Tunnel(val addresses: List<Pair<String, Int>>, val dns: List<String>, val v6: Boolean) {
    companion object {
        const val MTU = 1280
        private val PLAIN = Tunnel(listOf("10.111.111.2" to 32), listOf("10.111.111.1"), false)

        /** Without IPv6 in the tunnel, Android itself blocks IPv6 for all apps. */
        fun of(server: Server?): Tunnel {
            server ?: return PLAIN
            val v6 = server.allV6 && server.addresses.any { ':' in it }
            val usable = { a: String -> v6 || ':' !in a }
            return Tunnel(server.addresses.filter(usable).map {
                it.substringBefore('/') to it.substringAfter('/').toInt()
            }, server.dns.filter(usable).ifEmpty { PLAIN.dns }, v6)
        }
    }
}

object Endpoint {
    /** "home.example:51820" to name and port, "[2001:db8::1]:51820" too. */
    fun split(text: String): Pair<String, Int> {
        require(':' in text) { "Endpoint missing port" }
        val host = text.substringBeforeLast(':').removeSurrounding("[", "]")
        val port = text.substringAfterLast(':').toIntOrNull()
        require(host.isNotEmpty() && port != null && port in 1..65535) { "Invalid endpoint" }
        return host to port
    }

    fun hostOf(text: String): String = runCatching { split(text).first }.getOrDefault(text)

    /** Whether an address or name is inside the home network, where Android 17 asks for a permission of its own. */
    fun isHome(host: String): Boolean {
        val h = host.lowercase().trimEnd('.').substringBefore('%')
        if (':' in h) return Regex("fe[89ab][0-9a-f]:.*|f[cd][0-9a-f]{2}:.*").matches(h)
        val n = h.split('.').map { it.toIntOrNull() ?: return listOf(".local", ".lan", ".home.arpa").any(h::endsWith) }
        if (n.size != 4) return false
        return n[0] == 10 || n[0] == 192 && n[1] == 168 || n[0] == 172 && n[1] in 16..31 ||
            n[0] == 169 && n[1] == 254 || n[0] == 100 && n[1] in 64..127
    }

    fun join(ip: String, port: Int) = if (':' in ip) "[${ip.substringBefore('%')}]:$port" else "$ip:$port"
}

/** One JSON line per command for the engine. */
object Command {
    fun mode(mode: Mode, profile: String?, resolved: Map<String, String>): String {
        if (!mode.needsServer) return """{"cmd":"mode","mode":"${mode.id}"}"""
        val names = resolved.entries.joinToString(",") { quote(it.key) + ":" + quote(it.value) }
        return """{"cmd":"mode","mode":"${mode.id}","wg":${quote(profile.orEmpty())},"resolved":{$names}}"""
    }
    const val NETWORK = """{"cmd":"network"}"""
    const val NEW_IDENTITY = """{"cmd":"newid"}"""
    const val STATS = """{"cmd":"stats"}"""

    fun quote(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c < ' ' || c in '\u007f'..'\u009f' || c == '\u2028' || c == '\u2029' || c.isSurrogate() -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}

fun amount(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} kB"
    bytes < 1_000_000_000 -> "%.1f MB".format(java.util.Locale.ROOT, bytes / 1e6)
    else -> "%.2f GB".format(java.util.Locale.ROOT, bytes / 1e9)
}
