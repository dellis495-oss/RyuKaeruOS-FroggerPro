// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin socket parser, endpoint classifier, iptables rule builder & JSON/PCAP exporter.
package org.froggerpro.net.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant

enum class EndpointClass(val label: String) {
    LOCAL("LOCAL"),
    LAN("LAN"),
    TOR("TOR"),
    TRACKER("TRACKER"),
    WAN("WAN"),
}

data class NetFlow(
    val proto: String,
    val localIp: String,
    val localPort: Int,
    val remoteIp: String,
    val remotePort: Int,
    val state: String,
    val uid: Int,
    val inode: Long,
    val process: String = "",
    val classification: EndpointClass = EndpointClass.WAN,
    val reason: String = "",
    val rxQueue: Int = 0,
    val txQueue: Int = 0,
) {
    val remoteDisplay: String
        get() = if (':' in remoteIp) "[$remoteIp]:$remotePort" else "$remoteIp:$remotePort"
}

data class CidrRule(val network: ByteArray, val prefixLen: Int, val label: String)

object NetFlowParser {
    private val TCP_STATES = mapOf(
        "01" to "ESTABLISHED",
        "02" to "SYN_SENT",
        "03" to "SYN_RECV",
        "04" to "FIN_WAIT1",
        "05" to "FIN_WAIT2",
        "06" to "TIME_WAIT",
        "07" to "CLOSE",
        "08" to "CLOSE_WAIT",
        "09" to "LAST_ACK",
        "0A" to "LISTEN",
        "0B" to "CLOSING",
        "0C" to "NEW_SYN_RECV",
    )

    val TOR_PORTS: Set<Int> = setOf(9001, 9030, 9040, 9050, 9051, 9053, 9150)

    private val TRACKER_V4: List<CidrRule> = listOf(
        cidr4("172.217.0.0", 16, "Google/DoubleClick"),
        cidr4("142.250.0.0", 15, "Google/Ads"),
        cidr4("216.58.192.0", 19, "Google/Analytics"),
        cidr4("31.13.24.0", 21, "Meta/SDK"),
        cidr4("31.13.64.0", 18, "Meta/SDK"),
        cidr4("157.240.0.0", 16, "Meta/SDK"),
        cidr4("185.60.216.0", 22, "Meta/Telemetry"),
        cidr4("199.59.148.0", 22, "X/Analytics"),
        cidr4("104.244.40.0", 21, "X/Telemetry"),
        cidr4("52.94.224.0", 19, "Amazon/Ads"),
        cidr4("54.239.16.0", 20, "Amazon/Analytics"),
        cidr4("13.107.42.0", 24, "Microsoft/Telemetry"),
        cidr4("40.76.0.0", 14, "Microsoft/Azure-Telemetry"),
        cidr4("23.200.0.0", 13, "Akamai/Tracking"),
        cidr4("198.41.128.0", 17, "Cloudflare/Telemetry"),
        cidr4("17.248.128.0", 18, "Apple/Telemetry"),
    )

    private val TRACKER_PROCESS_HINTS: List<String> = listOf(
        "adservice", "doubleclick", "analytics", "telemetry", "crashlytics",
        "facebook", "meta.", "tiktok", "bytedance", "appsflyer", "adjust",
        "branch", "mixpanel", "amplitude", "sentry",
    )

    private fun cidr4(ip: String, prefix: Int, label: String): CidrRule {
        val parts = ip.split('.').map { it.toInt().toByte() }.toByteArray()
        return CidrRule(parts, prefix, label)
    }

    private fun matchesCidr4(addr: ByteArray, rule: CidrRule): Boolean {
        if (addr.size != 4 || rule.network.size != 4) return false
        var remaining = rule.prefixLen
        for (i in 0 until 4) {
            if (remaining <= 0) return true
            val bits = remaining.coerceAtMost(8)
            val mask = (0xFF shl (8 - bits)) and 0xFF
            if ((addr[i].toInt() and mask) != (rule.network[i].toInt() and mask)) return false
            remaining -= bits
        }
        return true
    }

    private fun parseIpv4(ip: String): ByteArray? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    fun decodeIpv4Hex(hex: String): String {
        require(hex.length == 8) { "invalid IPv4 hex: $hex" }
        val b = ByteArray(4) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        // Linux /proc/net/tcp prints IPv4 in little-endian byte order.
        return "${b[3].toUByte()}.${b[2].toUByte()}.${b[1].toUByte()}.${b[0].toUByte()}"
    }

    fun decodeIpv6Hex(hex: String): String {
        require(hex.length == 32) { "invalid IPv6 hex: $hex" }
        val be = ByteArray(16)
        for (group in 0 until 4) {
            val off = group * 8
            val w0 = hex.substring(off, off + 2).toInt(16).toByte()
            val w1 = hex.substring(off + 2, off + 4).toInt(16).toByte()
            val w2 = hex.substring(off + 4, off + 6).toInt(16).toByte()
            val w3 = hex.substring(off + 6, off + 8).toInt(16).toByte()
            val dst = group * 4
            be[dst] = w3; be[dst + 1] = w2; be[dst + 2] = w1; be[dst + 3] = w0
        }
        // Check IPv4-mapped ::ffff:a.b.c.d
        val isMapped = (0 until 10).all { be[it] == 0.toByte() } &&
            be[10] == 0xFF.toByte() && be[11] == 0xFF.toByte()
        if (isMapped) {
            return "${be[12].toUByte()}.${be[13].toUByte()}.${be[14].toUByte()}.${be[15].toUByte()}"
        }
        val isLoopback = (0 until 15).all { be[it] == 0.toByte() } && be[15] == 1.toByte()
        if (isLoopback) return "::1"
        val isZero = be.all { it == 0.toByte() }
        if (isZero) return "::"
        return (0 until 8).joinToString(":") { i ->
            val v = ((be[i * 2].toInt() and 0xFF) shl 8) or (be[i * 2 + 1].toInt() and 0xFF)
            v.toString(16)
        }
    }

    fun classify(
        remoteIp: String,
        remotePort: Int,
        process: String = "",
        localPort: Int = 0,
    ): Pair<EndpointClass, String> {
        if (remotePort in TOR_PORTS || localPort in TOR_PORTS) {
            val p = if (remotePort in TOR_PORTS) remotePort else localPort
            return EndpointClass.TOR to "Tor port $p"
        }
        val procL = process.lowercase()
        if (procL == "tor" || procL.endsWith(".tor") || procL.endsWith("/tor")) {
            return EndpointClass.TOR to "process: tor"
        }
        val clean = remoteIp.trim().substringBefore('%')
        if (clean == "::1" || clean == "::" || clean == "0.0.0.0" || clean.startsWith("127.")) {
            return EndpointClass.LOCAL to "loopback/wildcard"
        }
        val v4 = parseIpv4(clean)
        if (v4 != null) {
            val a = v4[0].toUByte().toInt()
            val b = v4[1].toUByte().toInt()
            if (a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || a in 224..239) {
                return EndpointClass.LAN to "RFC1918/link-local"
            }
        } else {
            val l = clean.lowercase()
            if (l.startsWith("fc") || l.startsWith("fd") || l.startsWith("fe80:") || l.startsWith("ff")) {
                return EndpointClass.LAN to "IPv6 local/ULA"
            }
            if (l.startsWith("2607:f8b0:") || l.startsWith("2a03:2880:")) {
                return EndpointClass.TRACKER to "offline tracker IPv6 prefix"
            }
        }
        for (hint in TRACKER_PROCESS_HINTS) {
            if (hint in procL) return EndpointClass.TRACKER to "process match: $hint"
        }
        if (v4 != null) {
            for (rule in TRACKER_V4) {
                if (matchesCidr4(v4, rule)) return EndpointClass.TRACKER to "address range of ${rule.label}"
            }
        }
        return EndpointClass.WAN to "external public endpoint"
    }

    fun parseProcNet(
        text: String,
        proto: String,
        uidResolver: (Int) -> String = { uid -> if (uid == 0) "root" else "uid:$uid" },
    ): List<NetFlow> {
        val p = proto.lowercase()
        val isV6 = p.endsWith("6")
        val isUdp = p.startsWith("udp")
        val out = mutableListOf<NetFlow>()
        val lines = text.lineSequence().drop(1)
        for (raw in lines) {
            val parts = raw.trim().split(Regex("\\s+"))
            if (parts.size < 10) continue
            try {
                val (lHex, lpHex) = parts[1].split(':', limit = 2)
                val (rHex, rpHex) = parts[2].split(':', limit = 2)
                val localIp = if (isV6) decodeIpv6Hex(lHex) else decodeIpv4Hex(lHex)
                val remoteIp = if (isV6) decodeIpv6Hex(rHex) else decodeIpv4Hex(rHex)
                val localPort = lpHex.toInt(16)
                val remotePort = rpHex.toInt(16)
                val stHex = parts[3].uppercase()
                val state = TCP_STATES[stHex]?.let { if (isUdp && it == "CLOSE") "UNCONN" else it } ?: stHex
                val (txHex, rxHex) = parts[4].split(':', limit = 2)
                val txQ = txHex.toInt(16)
                val rxQ = rxHex.toInt(16)
                val uid = parts[7].toInt()
                val inode = parts[9].toLong()
                val proc = uidResolver(uid)
                val (cls, reason) = classify(remoteIp, remotePort, proc, localPort)
                out.add(
                    NetFlow(
                        proto = p,
                        localIp = localIp,
                        localPort = localPort,
                        remoteIp = remoteIp,
                        remotePort = remotePort,
                        state = state,
                        uid = uid,
                        inode = inode,
                        process = proc,
                        classification = cls,
                        reason = reason,
                        rxQueue = rxQ,
                        txQueue = txQ,
                    ),
                )
            } catch (_: Exception) {
                continue
            }
        }
        return out
    }

    fun readLiveProcFlows(
        procNetDir: File = File("/proc/net"),
        uidResolver: (Int) -> String = { uid -> if (uid == 0) "root" else "uid:$uid" },
    ): List<NetFlow> {
        val flows = mutableListOf<NetFlow>()
        for (name in listOf("tcp", "tcp6", "udp", "udp6")) {
            val file = File(procNetDir, name)
            val text = try {
                if (file.canRead()) file.readText() else continue
            } catch (_: Exception) {
                continue
            }
            flows.addAll(parseProcNet(text, name, uidResolver))
        }
        return flows
    }

    fun summarizeCounts(flows: List<NetFlow>): Map<EndpointClass, Int> {
        val map = EndpointClass.entries.associateWith { 0 }.toMutableMap()
        for (f in flows) map[f.classification] = (map[f.classification] ?: 0) + 1
        return map
    }

    /** Every socket table of this phone, for a root shell: Android hides them from normal apps. */
    const val ROOT_READ_COMMAND =
        "for t in tcp tcp6 udp udp6; do echo \"== $" + "t\"; cat /proc/net/$" + "t; done; echo '== packages'; " +
        // Root reads the file; with ADB rights only the package manager answers.
        "cut -d' ' -f1,2 /data/system/packages.list 2>/dev/null || pm list packages -U | sed 's/^package://;s/ uid:/ /;s/,.*//'"

    /** Reads what [ROOT_READ_COMMAND] printed. */
    fun parseRootDump(text: String): List<NetFlow> {
        val sections = LinkedHashMap<String, StringBuilder>()
        var current: StringBuilder? = null
        for (line in text.lineSequence()) {
            if (line.startsWith("== ")) current = sections.getOrPut(line.removePrefix("== ").trim()) { StringBuilder() }
            else current?.append(line)?.append('\n')
        }
        val names = HashMap<Int, String>()
        sections["packages"]?.lineSequence()?.forEach { line ->
            val (pkg, uid) = line.trim().split(' ').takeIf { it.size == 2 } ?: return@forEach
            uid.toIntOrNull()?.let { names.putIfAbsent(it, pkg) }
        }
        return listOf("tcp", "tcp6", "udp", "udp6").flatMap { table ->
            parseProcNet(sections[table]?.toString().orEmpty(), table) { uid ->
                names[uid] ?: if (uid == 0) "root" else "uid:$uid"
            }
        }
    }

    /**
     * A command that blocks outgoing traffic to an address or network until the next restart.
     * Android's own firewall uses iptables, so this does too.
     */
    private fun isValidIpv6Literal(addr: String): Boolean {
        if (addr.isEmpty() || addr.count { it == ':' } < 2) return false
        if (!addr.all { it in "0123456789abcdefABCDEF:." }) return false
        val halves = addr.split("::")
        if (halves.size > 2) return false
        fun checkGroups(part: String): Int? {
            if (part.isEmpty()) return 0
            val tokens = part.split(':')
            var count = 0
            for (i in tokens.indices) {
                val tok = tokens[i]
                if ('.' in tok) {
                    if (i != tokens.lastIndex || parseIpv4(tok) == null) return null
                    count += 2
                } else {
                    if (tok.isEmpty() || tok.length > 4 || tok.toIntOrNull(16) == null) return null
                    count += 1
                }
            }
            return count
        }
        val left = checkGroups(halves[0]) ?: return false
        if (halves.size == 1) return left == 8
        val right = checkGroups(halves[1]) ?: return false
        return left + right < 8
    }

    fun generateBlockRule(target: String, port: Int? = null, proto: String = "tcp"): String {
        val clean = target.trim().substringBefore('%')
        val address = clean.substringBefore('/')
        val prefix = clean.substringAfter('/', "")
        val isV6 = ':' in address
        val valid = if (isV6) isValidIpv6Literal(address) else parseIpv4(address) != null
        require(valid) { "Not an IP address: $target" }
        require('/' !in clean || (prefix.toIntOrNull() ?: -1) in 1..(if (isV6) 128 else 32)) { "Bad network size: /$prefix" }
        require(port == null || port in 1..65535) { "Port must be 1-65535" }
        val tool = if (isV6) "ip6tables" else "iptables"
        val p = if (proto.lowercase().startsWith("udp")) "udp" else "tcp"
        return "$tool -w -I OUTPUT 1 -d $clean" + (if (port != null) " -p $p --dport $port" else "") + " -j REJECT"
    }

    data class Mode(val key: String, val effect: String) {
        val command: String get() = "kaeru-mode set $key"
    }

    val MODES: List<Mode> = listOf(
        Mode("ops", "Normal use. Clears the mode firewalls and brings radios and scanning back."),
        Mode("hardened", "Blocks incoming connections, turns ADB off, enforces SELinux and stops background scanning."),
        Mode("dark", "Blocks everything that does not go through Tor or a VPN. ADB, Bluetooth, NFC and location go off."),
        Mode("lab", "Normal network rules, with a separate work folder for tests."),
        Mode("rf", "Airplane mode with Bluetooth, NFC and location off. USB radios keep working."),
    )

    private fun jsonEsc(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    fun toJson(flows: List<NetFlow>, generatedUtc: String = Instant.now().toString()): String {
        val counts = summarizeCounts(flows)
        return buildString {
            append("{\n")
            append("  \"version\": 1,\n")
            append("  \"generated_utc\": \"${jsonEsc(generatedUtc)}\",\n")
            append("  \"total\": ${flows.size},\n")
            append("  \"counts\": {")
            append(EndpointClass.entries.joinToString(", ") { "\"${it.label}\": ${counts[it] ?: 0}" })
            append("},\n")
            append("  \"flows\": [\n")
            flows.forEachIndexed { idx, f ->
                append("    {\"proto\":\"${jsonEsc(f.proto)}\",\"local_ip\":\"${jsonEsc(f.localIp)}\",\"local_port\":${f.localPort},")
                append("\"remote_ip\":\"${jsonEsc(f.remoteIp)}\",\"remote_port\":${f.remotePort},\"state\":\"${jsonEsc(f.state)}\",")
                append("\"uid\":${f.uid},\"process\":\"${jsonEsc(f.process)}\",\"classification\":\"${f.classification.label}\",\"reason\":\"${jsonEsc(f.reason)}\"}")
                if (idx < flows.lastIndex) append(",")
                append("\n")
            }
            append("  ]\n}\n")
        }
    }

    /** Valid 24-byte libpcap global header (little-endian, LINKTYPE_RAW = 101). */
    fun buildPcapHeader(linkType: Int = 101, snapLen: Int = 65535): ByteArray {
        val bb = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(0xA1B2C3D4.toInt())
        bb.putShort(2)
        bb.putShort(4)
        bb.putInt(0)
        bb.putInt(0)
        bb.putInt(snapLen)
        bb.putInt(linkType)
        return bb.array()
    }

    /** Packets rebuilt from the socket list, so Wireshark can show it. This is not captured traffic. */
    fun buildPcapSnapshot(flows: List<NetFlow>, epochSec: Long = System.currentTimeMillis() / 1000L): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(buildPcapHeader(linkType = 101))
        for (f in flows) {
            val src = parseIpv4(f.localIp) ?: continue
            val dst = parseIpv4(f.remoteIp) ?: continue
            val isUdp = f.proto.startsWith("udp")
            val l4 = if (isUdp) {
                ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
                    .putShort(f.localPort.toShort()).putShort(f.remotePort.toShort())
                    .putShort(8).putShort(0).array()
            } else {
                ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN)
                    .putShort(f.localPort.toShort()).putShort(f.remotePort.toShort())
                    .putInt(0).putInt(0).put(0x50.toByte()).put(0x02.toByte())
                    .putShort(4096).putShort(0).putShort(0).array()
            }
            val totalLen = 20 + l4.size
            val ip = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN)
                .put(0x45.toByte()).put(0).putShort(totalLen.toShort())
                .putShort(0).putShort(0).put(64.toByte())
                .put((if (isUdp) 17 else 6).toByte()).putShort(0)
                .put(src).put(dst).array()
            val pktLen = ip.size + l4.size
            val rec = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(epochSec.toInt()).putInt(0).putInt(pktLen).putInt(pktLen).array()
            out.write(rec)
            out.write(ip)
            out.write(l4)
        }
        return out.toByteArray()
    }
}
