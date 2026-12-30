// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant.core

fun main() {
    // 1. Parse valid & reject invalid/disallowed tool calls
    val call = OfflineTools.parseToolCall("""{"tool":"net_explain","args":{"topic":"443"}}""")
    check(call != null && call.tool == "net_explain" && call.args["topic"] == "443") { "parse valid" }
    check(OfflineTools.parseToolCall("""{"tool":"shell","args":{"cmd":"id"}}""") == null) { "reject unknown tool" }
    check(OfflineTools.parseToolCall("not json") == null) { "reject malformed" }

    // 2. ryu_health with warning detection
    val healthRes = OfflineTools.dispatch(
        OfflineToolCall("ryu_health", emptyMap()),
        healthSnapshotProvider = { "Battery 42.0 °C\nThermal pressure  Severe\nRAM available  4 GB / 12 GB" },
    )
    check(healthRes.ok && "Thermal pressure  Severe" in healthRes.output && "Warnings" in healthRes.output) { "ryu_health" }

    // 3. recon_diff
    val diffRes = OfflineTools.dispatch(
        OfflineToolCall(
            "recon_diff",
            mapOf("baseline" to "ap1\nap2\n", "current" to "ap2\nap3\n"),
        ),
    )
    check(diffRes.ok && "+ ap3" in diffRes.output && "- ap1" in diffRes.output) { "recon_diff: ${diffRes.output}" }

    // 4. net_explain (port, proto, CIDR)
    val portRes = OfflineTools.dispatch(OfflineToolCall("net_explain", mapOf("topic" to "9050")))
    check("Tor SOCKS5" in portRes.output) { "port explain" }
    val protoRes = OfflineTools.dispatch(OfflineToolCall("net_explain", mapOf("topic" to "wireguard")))
    check("ChaCha20" in protoRes.output) { "proto explain" }
    val cidrRes = OfflineTools.dispatch(OfflineToolCall("net_explain", mapOf("topic" to "192.168.1.0/24")))
    check("256 addresses (254 usable" in cidrRes.output) { "cidr explain: ${cidrRes.output}" }

    // 5. voice_to_notes extracts action items
    val notesRes = OfflineTools.dispatch(
        OfflineToolCall("voice_to_notes", mapOf("transcript" to "Met with team. Need to rotate the SSH key. Checked port 443.")),
    )
    check(notesRes.ok && "## Action Items" in notesRes.output && "rotate the SSH key" in notesRes.output) { "voice_to_notes" }

    // 6. ir_runbook covers all 5 incident playbooks offline
    for (key in OfflineTools.IR_RUNBOOK_KEYS) {
        val rb = OfflineTools.dispatch(OfflineToolCall("ir_runbook", mapOf("incident" to key)))
        check(rb.ok && "### Contain" in rb.output && "### Preserve" in rb.output && "### Recover" in rb.output) { "ir_runbook $key" }
    }
    val unknownRb = OfflineTools.dispatch(OfflineToolCall("ir_runbook", mapOf("incident" to "nope")))
    check(unknownRb.ok && "Valid runbooks:" in unknownRb.output) { "unknown ir_runbook" }

    println("OfflineToolsTest PASS")
}
