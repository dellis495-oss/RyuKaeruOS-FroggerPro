// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.net.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun check(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

fun main() {
    val sampleTcp = """
          sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
           0: 0100007F:235A 00000000:0000 0A 00000000:00000000 00:00000000 00000000   110        0 12345 1 0 100 0 0 10 0
           1: 0A01A8C0:C123 0410D9AC:01BB 01 00000000:00000000 02:00000100 00000000  1000        0 23456 2 0 20 4 30 10 -1
           2: 0A01A8C0:C124 0101A8C0:0035 01 00000000:00000000 00:00000000 00000000  1000        0 34567 1 0 20 4 30 10 -1
           3: 0A01A8C0:C125 01010101:01BB 01 00000000:00000000 00:00000000 00000000  1000        0 45678 1 0 20 4 30 10 -1
    """.trimIndent()

    val flows = NetFlowParser.parseProcNet(sampleTcp, "tcp") { uid ->
        if (uid == 110) "tor" else "com.example.app"
    }
    check(flows.size == 4, "expected 4 tcp flows, got ${flows.size}")
    check(flows[0].localIp == "127.0.0.1" && flows[0].localPort == 9050, "tor endpoint decode mismatch")
    check(flows[0].state == "LISTEN", "state mismatch")
    check(flows[0].classification == EndpointClass.TOR, "expected TOR")
    check(flows[1].remoteIp == "172.217.16.4" && flows[1].remotePort == 443, "tracker ip decode mismatch")
    check(flows[1].classification == EndpointClass.TRACKER, "expected TRACKER")
    check(flows[2].remoteIp == "192.168.1.1", "lan ip decode mismatch")
    check(flows[2].classification == EndpointClass.LAN, "expected LAN")
    check(flows[3].remoteIp == "1.1.1.1", "wan ip decode mismatch")
    check(flows[3].classification == EndpointClass.WAN, "expected WAN")

    val sampleTcp6 = """
          sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
           0: 00000000000000000000000001000000:235A 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000 110 0 99999 1 0 100 0 0 10 0
           1: 0000000000000000FFFF00000A01A8C0:D000 0000000000000000FFFF00000100F09D:01BB 01 00000000:00000000 00:00000000 00000000 1000 0 88888 1 0 100 0 0 10 0
    """.trimIndent()
    val flows6 = NetFlowParser.parseProcNet(sampleTcp6, "tcp6")
    check(flows6.size == 2, "expected 2 tcp6 flows")
    check(flows6[0].localIp == "::1", "expected ::1, got ${flows6[0].localIp}")
    check(flows6[1].remoteIp == "157.240.0.1", "expected mapped IPv4 157.240.0.1, got ${flows6[1].remoteIp}")
    check(flows6[1].classification == EndpointClass.TRACKER, "expected mapped TRACKER")

    val rule = NetFlowParser.generateBlockRule("172.217.16.4", 443, "tcp")
    check(rule == "iptables -w -I OUTPUT 1 -d 172.217.16.4 -p tcp --dport 443 -j REJECT", "bad rule: $rule")
    check(NetFlowParser.generateBlockRule("2a03:2880::1").startsWith("ip6tables "), "v6 needs ip6tables")
    check(" -d 10.0.0.0/8 " in NetFlowParser.generateBlockRule("10.0.0.0/8"), "networks are accepted")
    for (bad in listOf("not-an-ip", "10.0.0.0/33", "1.2.3.4; reboot", "::1$(id)", "1.2.3.4/", ":::", "1::2::3", "1:2:3:4:5:6:7:8:9", "fe80::999.1.1.1")) {
        check(runCatching { NetFlowParser.generateBlockRule(bad) }.isFailure, "must refuse: $bad")
    }
    check(NetFlowParser.generateBlockRule("::ffff:192.0.2.1").startsWith("ip6tables "), "v4-mapped v6 valid")
    check(NetFlowParser.MODES.map { it.command } == listOf("ops", "hardened", "dark", "lab", "rf").map { "kaeru-mode set $it" }, "mode commands")

    val dump = "== tcp\n$sampleTcp\n== tcp6\n$sampleTcp6\n== packages\norg.example.app 1000\n"
    val rooted = NetFlowParser.parseRootDump(dump)
    check(rooted.size == flows.size + 2, "root dump: ${rooted.size}")
    check(rooted.any { it.uid == 1000 && it.process == "org.example.app" }, "app names from the package list")

    val json = NetFlowParser.toJson(flows, "2026-12-29T22:00:00Z")
    check(json.contains("\"TRACKER\": 1") && json.contains("\"TOR\": 1"), "bad summary json: $json")
    val ctrlJson = NetFlowParser.toJson(listOf(flows[0].copy(process = "bad\u0000\u0008\u000cproc")), "2026-12-29T22:00:00Z")
    check(ctrlJson.contains("\\u0000") && ctrlJson.contains("\\b") && ctrlJson.contains("\\f"), "control chars must be escaped: $ctrlJson")

    val pcap = NetFlowParser.buildPcapSnapshot(flows, 1700000000L)
    val bb = ByteBuffer.wrap(pcap, 0, 24).order(ByteOrder.LITTLE_ENDIAN)
    check(bb.int == 0xA1B2C3D4.toInt(), "bad pcap magic")
    check(bb.short.toInt() == 2 && bb.short.toInt() == 4, "bad pcap version")
    check(pcap.size > 24, "expected packet records")

    println("NetFlowParserTest: 5 checks passed")
}
