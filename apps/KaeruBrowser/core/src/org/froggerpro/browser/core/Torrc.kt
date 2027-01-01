// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser.core

/** What our own Tor is told, and what it says back. */
object Torrc {
    private const val PRINT = "[0-9A-Fa-f]{40}"
    private val PLAIN = Regex("(\\S+)( $PRINT)?")
    private val OBFS4 = Regex("obfs4 (\\S+) $PRINT cert=[A-Za-z0-9+/]{70} iat-mode=[0-2]")

    /** Tor picks a free port itself and tells only us, so no other app can wait there in its place. */
    fun write(dir: String, bridges: List<String>, obfs4: String?): String {
        for (path in listOfNotNull(dir, obfs4)) require(path.none { it in "\"\\\r\n " }) { "unusable path" }
        return buildString {
            append("DataDirectory \"$dir/data\"\nControlSocket \"$dir/c\"\n")
            append("SocksPort auto IsolateClientAddr IsolateDestAddr\n")
            append("ClientOnly 1\nAvoidDiskWrites 1\nSafeLogging 1\nLog notice stdout\n")
            if (bridges.isNotEmpty()) {
                append("UseBridges 1\n")
                if (bridges.any { it.startsWith("obfs4 ") }) {
                    append("ClientTransportPlugin obfs4 exec ${requireNotNull(obfs4) { "obfs4 is missing" }}\n")
                }
                bridges.forEach { append("Bridge $it\n") }
            }
        }
    }

    /** One bridge per line, as the Tor Project hands them out. Null when a line is not a bridge we can use. */
    fun bridges(text: String): List<String>? = text.split('\n').map { it.trim().removePrefix("Bridge ").trim() }.filter { it.isNotEmpty() }.map { line ->
        val address = (OBFS4.matchEntire(line) ?: PLAIN.matchEntire(line))?.groupValues?.get(1)
        if (address == null || !isAddress(address)) return null
        line
    }

    private fun isAddress(text: String): Boolean {
        val port = text.substringAfterLast(':', "")
        if (port.length !in 1..5 || !port.all { it in '0'..'9' } || port.toInt() !in 1..65535) return false
        val host = text.substringBeforeLast(':')
        if (host.startsWith("[")) return Regex("\\[[0-9A-Fa-f:]{2,39}]").matches(host)
        return host.split('.').let { p -> p.size == 4 && p.all { n -> n.length in 1..3 && n.all { it in '0'..'9' } && n.toInt() <= 255 } }
    }

    fun progress(line: String): Int? = Regex("Bootstrapped (\\d{1,3})%").find(line)?.groupValues?.get(1)?.toInt()

    fun port(answer: String): Int? = Regex("net/listeners/socks=\"127\\.0\\.0\\.1:(\\d{1,5})\"").find(answer)?.groupValues?.get(1)?.toInt()

    /** Whether WebRTC's own list of ways to reach this phone tells more than random names. One way per line. */
    fun showsAddress(candidates: String) = candidates.lines().filter { it.isNotBlank() }.any { line ->
        val part = line.trim().split(' ')
        part.getOrNull(4)?.let { Regex("[0-9a-f-]{36}\\.local").matches(it) } != true || ("raddr" in part && part.getOrNull(part.indexOf("raddr") + 1) != "0.0.0.0")
    }
}
