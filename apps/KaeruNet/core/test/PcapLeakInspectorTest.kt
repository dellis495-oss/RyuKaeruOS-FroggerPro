// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.net.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun assertTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

private fun ip4Bytes(ip: String): ByteArray = ip.split('.').map { it.toInt().toByte() }.toByteArray()

private fun dnsQuery(domain: String): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
    for (part in domain.split('.')) {
        val b = part.toByteArray(Charsets.US_ASCII)
        out.write(b.size)
        out.write(b)
    }
    out.write(byteArrayOf(0x00, 0x00, 0x01, 0x00, 0x01))
    return out.toByteArray()
}

private fun ipv4Udp(src: String, dst: String, sport: Int, dport: Int, payload: ByteArray): ByteArray {
    val udpLen = 8 + payload.size
    val totalLen = 20 + udpLen
    return ByteBuffer.allocate(totalLen).order(ByteOrder.BIG_ENDIAN)
        .put(0x45.toByte()).put(0).putShort(totalLen.toShort())
        .putShort(0).putShort(0).put(64.toByte()).put(17.toByte()).putShort(0)
        .put(ip4Bytes(src)).put(ip4Bytes(dst))
        .putShort(sport.toShort()).putShort(dport.toShort()).putShort(udpLen.toShort()).putShort(0)
        .put(payload)
        .array()
}

private fun ipv4Tcp(src: String, dst: String, sport: Int, dport: Int, payload: ByteArray): ByteArray {
    val tcpLen = 20 + payload.size
    val totalLen = 20 + tcpLen
    return ByteBuffer.allocate(totalLen).order(ByteOrder.BIG_ENDIAN)
        .put(0x45.toByte()).put(0).putShort(totalLen.toShort())
        .putShort(0).putShort(0).put(64.toByte()).put(6.toByte()).putShort(0)
        .put(ip4Bytes(src)).put(ip4Bytes(dst))
        .putShort(sport.toShort()).putShort(dport.toShort()).putInt(1).putInt(1)
        .put(0x50.toByte()).put(0x18.toByte()).putShort(4096).putShort(0).putShort(0)
        .put(payload)
        .array()
}

private fun packPcap(pkts: List<ByteArray>, le: Boolean, linkType: Int = 101): ByteArray {
    val out = ByteArrayOutputStream()
    val order = if (le) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    out.write(if (le) byteArrayOf(0xD4.toByte(), 0xC3.toByte(), 0xB2.toByte(), 0xA1.toByte())
              else byteArrayOf(0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte(), 0xD4.toByte()))
    out.write(ByteBuffer.allocate(20).order(order).putShort(2).putShort(4).putInt(0).putInt(0).putInt(65535).putInt(linkType).array())
    for (p in pkts) {
        out.write(ByteBuffer.allocate(16).order(order).putInt(1700000000).putInt(0).putInt(p.size).putInt(p.size).array())
        out.write(p)
    }
    return out.toByteArray()
}

private fun packPcapNg(pkts: List<ByteArray>, linkType: Int = 1): ByteArray {
    val out = ByteArrayOutputStream()
    val shbLen = 28
    out.write(
        ByteBuffer.allocate(shbLen).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0x0A0D0D0A).putInt(shbLen)
            .putInt(0x1A2B3C4D).putShort(1).putShort(0).putLong(-1L)
            .putInt(shbLen).array(),
    )
    val idbLen = 20
    out.write(
        ByteBuffer.allocate(idbLen).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1).putInt(idbLen)
            .putShort(linkType.toShort()).putShort(0).putInt(65535)
            .putInt(idbLen).array(),
    )
    for (p in pkts) {
        val pad = (4 - (p.size % 4)) % 4
        val totalLen = 32 + p.size + pad
        val bb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(6).putInt(totalLen)
            .putInt(0).putInt(0).putInt(0).putInt(p.size).putInt(p.size)
            .put(p)
        repeat(pad) { bb.put(0) }
        bb.putInt(totalLen)
        out.write(bb.array())
    }
    return out.toByteArray()
}

fun main() {
    val dnsPkt = ipv4Udp("192.168.1.5", "8.8.8.8", 50000, 53, dnsQuery("tracker.example.org"))
    val httpPkt = ipv4Tcp(
        "192.168.1.5", "93.184.216.34", 50001, 80,
        "GET /beacon HTTP/1.1\r\nHost: example.org\r\nAuthorization: Bearer SECRET123\r\n\r\n".toByteArray(Charsets.US_ASCII),
    )
    val ftpPkt = ipv4Tcp("192.168.1.5", "198.51.100.10", 50002, 21, "USER test\r\n".toByteArray(Charsets.US_ASCII))
    val torPkt = ipv4Tcp("127.0.0.1", "127.0.0.1", 50003, 9050, byteArrayOf(0x05, 0x01, 0x00))

    for (le in listOf(true, false)) {
        val rep = PcapLeakInspector.inspect(packPcap(listOf(dnsPkt, httpPkt, ftpPkt, torPkt), le))
        assertTrue(rep.format == "pcap" && rep.packetCount == 4 && rep.parsedIpPackets == 4, "pcap counts le=$le")
        assertTrue("tracker.example.org" in rep.dnsQueries, "dns leak missing le=$le")
        assertTrue(rep.httpRequests.any { "example.org GET /beacon" in it }, "http leak missing le=$le")
        assertTrue("SECRET123" !in rep.toJson(), "must never leak Authorization header")
        assertTrue("FTP" in rep.cleartextPorts && "HTTP" in rep.cleartextPorts, "cleartext ports missing")
        assertTrue(rep.level == "HIGH" && rep.score >= 60, "expected HIGH risk, got ${rep.score}")
    }

    val ethDns = ByteArray(14).apply { this[12] = 0x08; this[13] = 0x00 } + dnsPkt
    val ngRep = PcapLeakInspector.inspect(packPcapNg(listOf(ethDns), linkType = 1))
    assertTrue(ngRep.format == "pcapng", "pcapng format")
    assertTrue("tracker.example.org" in ngRep.dnsQueries, "pcapng dns leak")
    assertTrue(ngRep.score >= 25, "pcapng score >= 25")

    val cleanTls = ipv4Tcp("192.168.1.5", "198.51.100.5", 50010, 443, byteArrayOf(0x16, 0x03, 0x01))
    val cleanRep = PcapLeakInspector.inspect(packPcap(listOf(cleanTls), true), allowlistIps = setOf("198.51.100.5"))
    assertTrue(cleanRep.score == 0 && cleanRep.level == "LOW", "expected clean LOW, got ${cleanRep.score}")

    assertTrue(runCatching { PcapLeakInspector.inspect(ByteArray(0)) }.isFailure, "empty rejected")
    assertTrue(runCatching { PcapLeakInspector.inspect("NOTPCAP12345678901234567890".toByteArray()) }.isFailure, "corrupt rejected")
    val trunc = packPcap(listOf(dnsPkt), true).let { it.copyOf(it.size - 5) }
    assertTrue(runCatching { PcapLeakInspector.inspect(trunc) }.isFailure, "truncated rejected")

    println("PcapLeakInspectorTest: all checks passed")
}
