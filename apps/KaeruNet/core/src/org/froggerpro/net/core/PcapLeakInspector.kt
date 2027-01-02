// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline pure-Kotlin PCAP / PCAPNG DNS & cleartext leak inspector (zero root, zero network).
package org.froggerpro.net.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

class PcapParseException(message: String) : IllegalArgumentException(message)

data class CleartextFinding(
    val protocol: String,
    val dstIp: String,
    val dstPort: Int,
    val detail: String,
)

data class PcapLeakReport(
    val format: String, // "pcap" | "pcapng"
    val packetCount: Int,
    val parsedIpPackets: Int,
    val score: Int,     // 0..100
    val level: String,  // LOW | MEDIUM | HIGH
    val dnsQueries: List<String>,
    val httpRequests: List<String>,
    val cleartextPorts: List<String>,
    val nonTorDestinations: List<String>,
    val findings: List<CleartextFinding>,
) {
    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    fun toJson(): String {
        val listJson = { items: List<String> -> items.joinToString(",") { "\"${esc(it)}\"" } }
        return buildString {
            append("{\n")
            append("  \"version\": 1,\n")
            append("  \"format\": \"${esc(format)}\",\n")
            append("  \"packet_count\": $packetCount,\n")
            append("  \"parsed_ip_packets\": $parsedIpPackets,\n")
            append("  \"score\": $score,\n")
            append("  \"level\": \"${esc(level)}\",\n")
            append("  \"dns_queries\": [${listJson(dnsQueries)}],\n")
            append("  \"http_requests\": [${listJson(httpRequests)}],\n")
            append("  \"cleartext_ports\": [${listJson(cleartextPorts)}],\n")
            append("  \"non_tor_destinations\": [${listJson(nonTorDestinations)}]\n")
            append("}\n")
        }
    }
}

object PcapLeakInspector {
    const val MAX_PCAP_BYTES = 16 * 1024 * 1024
    const val MAX_PCAP_PACKETS = 50_000

    private val CLEARTEXT_PORTS: Map<Int, String> = mapOf(
        21 to "FTP",
        23 to "Telnet",
        25 to "SMTP",
        80 to "HTTP",
        110 to "POP3",
        143 to "IMAP",
        587 to "SMTP-SUB",
    )

    private val HTTP_METHODS = listOf("GET ", "POST ", "PUT ", "HEAD ", "DELETE ", "OPTIONS ", "PATCH ")

    private fun u16(b: ByteArray, off: Int, le: Boolean): Int {
        val a = b[off].toInt() and 0xFF
        val c = b[off + 1].toInt() and 0xFF
        return if (le) a or (c shl 8) else (a shl 8) or c
    }

    private fun u32(b: ByteArray, off: Int, le: Boolean): Long {
        val v = ByteBuffer.wrap(b, off, 4).order(if (le) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN).int
        return v.toLong() and 0xFFFFFFFFL
    }

    private fun u16be(b: ByteArray, off: Int): Int = u16(b, off, false)

    private fun safeAscii(b: ByteArray, off: Int, len: Int): String = buildString(len) {
        for (i in off until off + len) {
            val v = b[i].toInt() and 0xFF
            append(if (v in 32..126) v.toChar() else '?')
        }
    }

    private fun formatIpv4(b: ByteArray, off: Int): String =
        "${b[off].toInt() and 0xFF}.${b[off + 1].toInt() and 0xFF}.${b[off + 2].toInt() and 0xFF}.${b[off + 3].toInt() and 0xFF}"

    private fun formatIpv6(b: ByteArray, off: Int): String =
        (0 until 8).joinToString(":") { i -> u16be(b, off + i * 2).toString(16) }

    private fun isPublicIp(ip: String): Boolean {
        if ('.' in ip) {
            val p = ip.split('.')
            if (p.size != 4) return false
            val a = p[0].toIntOrNull() ?: return false
            val b = p[1].toIntOrNull() ?: return false
            if (a == 0 || a == 10 || a == 127 || a in 224..255) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 169 && b == 254) return false
            return true
        }
        val low = ip.lowercase()
        if (low == "::1" || low == "::" || low == "0:0:0:0:0:0:0:1" || low == "0:0:0:0:0:0:0:0") return false
        if (low.startsWith("fe80:") || low.startsWith("fc") || low.startsWith("fd") || low.startsWith("ff")) return false
        return true
    }

    private fun parseDnsQname(dns: ByteArray, off: Int, len: Int): String? {
        if (len < 12) return null
        val flags = u16be(dns, off + 2)
        val qdCount = u16be(dns, off + 4)
        if ((flags and 0x8000) != 0 || qdCount < 1) return null
        var pos = 12
        val labels = mutableListOf<String>()
        var jumps = 0
        while (pos < len && labels.size < 32) {
            val l = dns[off + pos].toInt() and 0xFF
            if (l == 0) break
            if ((l and 0xC0) == 0xC0) {
                if (pos + 1 >= len || jumps >= 4) return null
                val ptr = ((l and 0x3F) shl 8) or (dns[off + pos + 1].toInt() and 0xFF)
                if (ptr >= len) return null
                pos = ptr
                jumps++
                continue
            }
            if (l > 63 || pos + 1 + l > len) return null
            labels.add(safeAscii(dns, off + pos + 1, l))
            pos += 1 + l
        }
        if (labels.isEmpty()) return null
        val name = labels.joinToString(".").trim('.')
        return if (name.isNotEmpty() && name.length <= 253) name else null
    }

    private fun extractHttpSummary(payload: ByteArray, off: Int, len: Int): String? {
        if (len < 4) return null
        val take = minOf(len, 512)
        val rawText = buildString(take) {
            for (i in off until off + take) {
                val v = payload[i].toInt() and 0xFF
                append(if (v in 32..126 || v == 10 || v == 13) v.toChar() else '?')
            }
        }
        if (HTTP_METHODS.none { rawText.startsWith(it) }) return null
        val lines = rawText.split("\r\n")
        if (lines.isEmpty()) return null
        val reqLine = lines[0].replace("\r", "").replace("\n", "").take(120)
        var host = ""
        for (i in 1 until minOf(lines.size, 12)) {
            val line = lines[i].replace("\r", "").replace("\n", "")
            if (line.lowercase().startsWith("host:")) {
                host = line.substring(5).trim().take(80)
                break
            }
        }
        return if (host.isNotEmpty()) "$host $reqLine" else reqLine
    }

    private fun extractIpOffset(pkt: ByteArray, linkType: Int): Int? = when (linkType) {
        101 -> if (pkt.isNotEmpty()) 0 else null
        1 -> {
            if (pkt.size < 14) null
            else {
                val et = u16be(pkt, 12)
                if (et == 0x8100) {
                    if (pkt.size >= 18 && u16be(pkt, 16) in setOf(0x0800, 0x86DD)) 18 else null
                } else if (et in setOf(0x0800, 0x86DD)) 14 else null
            }
        }
        113 -> if (pkt.size >= 16 && u16be(pkt, 14) in setOf(0x0800, 0x86DD)) 16 else null
        276 -> if (pkt.size >= 20 && u16be(pkt, 0) in setOf(0x0800, 0x86DD)) 20 else null
        else -> null
    }

    private data class L4Info(val dstIp: String, val proto: Int, val dstPort: Int, val srcPort: Int, val payOff: Int, val payLen: Int)

    private fun decodeIpL4(pkt: ByteArray, ipOff: Int): L4Info? {
        if (ipOff >= pkt.size) return null
        val ver = (pkt[ipOff].toInt() ushr 4) and 0x0F
        val dstIp: String
        var proto: Int
        var l4Off: Int
        if (ver == 4) {
            if (pkt.size - ipOff < 20) return null
            val ihl = (pkt[ipOff].toInt() and 0x0F) * 4
            if (ihl < 20 || pkt.size - ipOff < ihl) return null
            proto = pkt[ipOff + 9].toInt() and 0xFF
            dstIp = formatIpv4(pkt, ipOff + 16)
            l4Off = ipOff + ihl
        } else if (ver == 6) {
            if (pkt.size - ipOff < 40) return null
            proto = pkt[ipOff + 6].toInt() and 0xFF
            dstIp = formatIpv6(pkt, ipOff + 24)
            l4Off = ipOff + 40
            for (hop in 0 until 4) {
                if (proto in setOf(0, 43, 60)) {
                    if (pkt.size - l4Off < 2) return null
                    val extLen = ((pkt[l4Off + 1].toInt() and 0xFF) + 1) * 8
                    proto = pkt[l4Off].toInt() and 0xFF
                    l4Off += extLen
                    if (l4Off > pkt.size) return null
                } else if (proto == 44) {
                    if (pkt.size - l4Off < 8) return null
                    proto = pkt[l4Off].toInt() and 0xFF
                    l4Off += 8
                } else break
            }
        } else return null

        val rem = pkt.size - l4Off
        return when (proto) {
            17 -> {
                if (rem < 8) return null
                val srcPort = u16be(pkt, l4Off)
                val dstPort = u16be(pkt, l4Off + 2)
                val udpLen = u16be(pkt, l4Off + 4)
                val end = if (udpLen >= 8) minOf(rem, udpLen) else rem
                L4Info(dstIp, 17, dstPort, srcPort, l4Off + 8, maxOf(0, end - 8))
            }
            6 -> {
                if (rem < 20) return null
                val srcPort = u16be(pkt, l4Off)
                val dstPort = u16be(pkt, l4Off + 2)
                val dataOff = ((pkt[l4Off + 12].toInt() ushr 4) and 0x0F) * 4
                if (dataOff < 20 || dataOff > rem) return null
                L4Info(dstIp, 6, dstPort, srcPort, l4Off + dataOff, rem - dataOff)
            }
            else -> null
        }
    }

    private fun parseClassicPcap(data: ByteArray): Pair<String, List<Pair<Int, ByteArray>>> {
        if (data.size < 24) throw PcapParseException("Truncated PCAP global header")
        val m0 = data[0].toInt() and 0xFF
        val m1 = data[1].toInt() and 0xFF
        val m2 = data[2].toInt() and 0xFF
        val m3 = data[3].toInt() and 0xFF
        val le = when {
            (m0 == 0xD4 && m1 == 0xC3 && m2 == 0xB2 && m3 == 0xA1) -> true
            (m0 == 0x4D && m1 == 0x3C && m2 == 0xB2 && m3 == 0xA1) -> true
            (m0 == 0xA1 && m1 == 0xB2 && m2 == 0xC3 && m3 == 0xD4) -> false
            (m0 == 0xA1 && m1 == 0xB2 && m2 == 0x3C && m3 == 0x4D) -> false
            else -> throw PcapParseException("Unrecognized PCAP magic bytes")
        }
        val snapLen = u32(data, 16, le)
        val linkType = u32(data, 20, le).toInt()
        if (snapLen == 0L || snapLen > MAX_PCAP_BYTES.toLong()) {
            throw PcapParseException("Invalid PCAP snaplen")
        }
        var pos = 24
        val packets = mutableListOf<Pair<Int, ByteArray>>()
        while (pos < data.size) {
            if (pos + 16 > data.size) throw PcapParseException("Truncated PCAP packet header")
            val inclLen = u32(data, pos + 8, le)
            pos += 16
            if (inclLen > snapLen || pos.toLong() + inclLen > data.size.toLong()) {
                throw PcapParseException("Truncated or oversized PCAP packet data")
            }
            val n = inclLen.toInt()
            packets.add(linkType to data.copyOfRange(pos, pos + n))
            pos += n
            if (packets.size > MAX_PCAP_PACKETS) {
                throw PcapParseException("Capture exceeds maximum $MAX_PCAP_PACKETS packets")
            }
        }
        return "pcap" to packets
    }

    private fun parsePcapNg(data: ByteArray): Pair<String, List<Pair<Int, ByteArray>>> {
        if (data.size < 28) throw PcapParseException("Truncated PCAPNG section header")
        val le = when {
            data[8] == 0x4D.toByte() && data[9] == 0x3C.toByte() && data[10] == 0x2B.toByte() && data[11] == 0x1A.toByte() -> true
            data[8] == 0x1A.toByte() && data[9] == 0x2B.toByte() && data[10] == 0x3C.toByte() && data[11] == 0x4D.toByte() -> false
            else -> throw PcapParseException("Invalid PCAPNG byte-order magic")
        }
        var pos = 0
        val ifLinkTypes = mutableListOf<Int>()
        val packets = mutableListOf<Pair<Int, ByteArray>>()
        while (pos < data.size) {
            if (pos + 12 > data.size) throw PcapParseException("Truncated PCAPNG block header")
            val bType = u32(data, pos, le)
            val totalLen = u32(data, pos + 4, le)
            if (totalLen < 12L || (totalLen % 4L) != 0L || pos.toLong() + totalLen > data.size.toLong()) {
                throw PcapParseException("Malformed PCAPNG block length")
            }
            val tLen = totalLen.toInt()
            val trailerLen = u32(data, pos + tLen - 4, le)
            if (trailerLen != totalLen) throw PcapParseException("PCAPNG block trailer length mismatch")
            val bodyOff = pos + 8
            val bodyLen = tLen - 12
            when (bType) {
                0x0A0D0D0AL -> {
                    if (bodyLen < 16) throw PcapParseException("Truncated PCAPNG SHB body")
                    ifLinkTypes.clear()
                }
                0x00000001L -> {
                    if (bodyLen < 8) throw PcapParseException("Truncated PCAPNG IDB body")
                    ifLinkTypes.add(u16(data, bodyOff, le))
                }
                0x00000006L -> {
                    if (bodyLen < 20) throw PcapParseException("Truncated PCAPNG EPB body")
                    val ifId = u32(data, bodyOff, le)
                    val capLen = u32(data, bodyOff + 12, le)
                    if (20L + capLen > bodyLen.toLong()) throw PcapParseException("Truncated PCAPNG EPB packet data")
                    if (ifId >= ifLinkTypes.size.toLong()) throw PcapParseException("PCAPNG EPB references unknown interface ID")
                    val n = capLen.toInt()
                    packets.add(ifLinkTypes[ifId.toInt()] to data.copyOfRange(bodyOff + 20, bodyOff + 20 + n))
                    if (packets.size > MAX_PCAP_PACKETS) {
                        throw PcapParseException("Capture exceeds maximum $MAX_PCAP_PACKETS packets")
                    }
                }
            }
            pos += tLen
        }
        return "pcapng" to packets
    }

    fun inspect(data: ByteArray, allowlistIps: Set<String> = emptySet()): PcapLeakReport {
        if (data.isEmpty()) throw PcapParseException("Capture data is empty")
        if (data.size > MAX_PCAP_BYTES) throw PcapParseException("Capture exceeds maximum $MAX_PCAP_BYTES bytes")

        val isNg = data.size >= 4 &&
            data[0] == 0x0A.toByte() && data[1] == 0x0D.toByte() && data[2] == 0x0D.toByte() && data[3] == 0x0A.toByte()
        val (fmt, packets) = if (isNg) parsePcapNg(data) else parseClassicPcap(data)

        var parsedIp = 0
        val dnsList = mutableListOf<String>()
        val dnsSeen = HashSet<String>()
        val httpList = mutableListOf<String>()
        val httpSeen = HashSet<String>()
        val clearSvc = mutableListOf<String>()
        val clearSeen = HashSet<String>()
        val nonTor = mutableListOf<String>()
        val nonTorSeen = HashSet<String>()
        val findings = mutableListOf<CleartextFinding>()

        for ((linkType, pkt) in packets) {
            val ipOff = extractIpOffset(pkt, linkType) ?: continue
            val l4 = decodeIpL4(pkt, ipOff) ?: continue
            parsedIp++

            if (l4.dstPort == 53 && l4.payLen > 0) {
                val dOff = if (l4.proto == 6 && l4.payLen > 2) l4.payOff + 2 else l4.payOff
                val dLen = if (l4.proto == 6 && l4.payLen > 2) l4.payLen - 2 else l4.payLen
                val qname = parseDnsQname(pkt, dOff, dLen)
                if (qname != null && dnsSeen.add(qname)) {
                    if (dnsList.size < 100) dnsList.add(qname)
                    findings.add(CleartextFinding("DNS", l4.dstIp, l4.dstPort, "Plaintext query: $qname"))
                }
            }

            if (l4.proto == 6 && l4.payLen > 0) {
                val httpSum = extractHttpSummary(pkt, l4.payOff, l4.payLen)
                if (httpSum != null && httpSeen.add(httpSum)) {
                    if (httpList.size < 50) httpList.add(httpSum)
                    findings.add(CleartextFinding("HTTP", l4.dstIp, l4.dstPort, httpSum))
                }
            }

            val svc = CLEARTEXT_PORTS[l4.dstPort]
            if (svc != null) {
                if (clearSeen.add(svc)) clearSvc.add(svc)
                if (svc != "HTTP") {
                    findings.add(CleartextFinding(svc, l4.dstIp, l4.dstPort, "Cleartext $svc port ${l4.dstPort}"))
                }
            }

            if (l4.dstPort !in NetFlowParser.TOR_PORTS && l4.srcPort !in NetFlowParser.TOR_PORTS &&
                l4.dstIp !in allowlistIps && isPublicIp(l4.dstIp) && nonTorSeen.add(l4.dstIp)
            ) {
                if (nonTor.size < 100) nonTor.add(l4.dstIp)
            }
        }

        var score = 0
        if (dnsSeen.isNotEmpty()) score += minOf(45, 25 + 5 * dnsSeen.size)
        if (httpList.isNotEmpty()) score += minOf(45, 30 + 5 * httpList.size)
        val otherClear = clearSvc.count { it != "HTTP" }
        if (otherClear > 0) score += minOf(40, 20 * otherClear)
        if (nonTor.isNotEmpty()) score += minOf(25, 5 * nonTor.size)
        score = score.coerceIn(0, 100)
        val level = when {
            score >= 60 -> "HIGH"
            score >= 25 -> "MEDIUM"
            else -> "LOW"
        }

        return PcapLeakReport(
            format = fmt,
            packetCount = packets.size,
            parsedIpPackets = parsedIp,
            score = score,
            level = level,
            dnsQueries = dnsList,
            httpRequests = httpList,
            cleartextPorts = clearSvc,
            nonTorDestinations = nonTor,
            findings = findings.take(100),
        )
    }
}
