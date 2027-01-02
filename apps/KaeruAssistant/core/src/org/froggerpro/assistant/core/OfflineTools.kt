// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Sandboxed read-only offline tool handlers for local GGUF models in KaeruAssistant (Crybaby).
// Zero shell, zero network, zero filesystem writes; all outputs are redacted via ReportRedactor.
package org.froggerpro.assistant.core

/** Parsed local-LLM tool invocation. */
data class OfflineToolCall(
    val tool: String,
    val args: Map<String, String>,
)

/** Result returned to the local model or user panel. */
data class OfflineToolResult(
    val tool: String,
    val ok: Boolean,
    val output: String,
)

object OfflineTools {
    const val MAX_INPUT_CHARS = 16_000
    const val MAX_OUTPUT_CHARS = 8_000

    val ALLOWED_TOOLS: Set<String> = setOf(
        "ryu_health",
        "recon_diff",
        "net_explain",
        "voice_to_notes",
        "ir_runbook",
    )

    val IR_RUNBOOK_KEYS: List<String> = listOf(
        "evil_twin",
        "ble_tracker",
        "duress_recovery",
        "usb_rogue",
        "killswitch_trip",
    )

    private data class IrRunbook(
        val title: String,
        val contain: List<String>,
        val preserve: List<String>,
        val recover: List<String>,
    )

    private val IR_RUNBOOKS: Map<String, IrRunbook> = mapOf(
        "evil_twin" to IrRunbook(
            title = "Evil Twin / Rogue AP Response",
            contain = listOf(
                "Disconnect Wi-Fi immediately and disable auto-join for the affected SSID.",
                "Switch to cellular/Tor-strict profile or airplane mode until clear.",
                "Do not enter credentials, MFA codes, or captive-portal prompts.",
            ),
            preserve = listOf(
                "Export the KaeruRecon anomaly report as an encrypted .kcase bundle.",
                "Record BSSID, channel, security mode downgrade, and UTC timestamp.",
            ),
            recover = listOf(
                "Rotate any passwords or session tokens used on the network during the window.",
                "Verify the legitimate AP BSSID and WPA3/WPA2 settings before reconnecting.",
            ),
        ),
        "ble_tracker" to IrRunbook(
            title = "Persistent BLE Tracker Response",
            contain = listOf(
                "Note the tracker fingerprint/name and window count without approaching unfamiliar vehicles/locations.",
                "Move to a public, well-lit location before stopping if you suspect physical tracking.",
                "Disable unnecessary Bluetooth advertising / switch to stealth posture.",
            ),
            preserve = listOf(
                "Export KaeruRecon windowed sightings into an encrypted .kcase bundle.",
                "Keep screenshots/receipts offline without posting live location details.",
            ),
            recover = listOf(
                "Check personal bags, vehicle, and outer pockets for unauthorized tags.",
                "If an unknown tag is found, follow local safety guidance before resetting or discarding it.",
            ),
        ),
        "duress_recovery" to IrRunbook(
            title = "Duress / Decoy Session Recovery",
            contain = listOf(
                "Confirm you are in a physically safe environment before touching primary credentials.",
                "Do not re-enter the primary passphrase while observed or on an untrusted device.",
                "Verify whether covert panic wiped caches, clipboard, or active tokens.",
            ),
            preserve = listOf(
                "Check vault integrity and last known verified backup snapshot hash.",
                "Inspect KaeruNotes/KaeruPass only after restoring a clean trusted session.",
            ),
            recover = listOf(
                "Rotate compromised primary passphrases, recovery codes, and hardware keys.",
                "Re-enroll YubiKey/Shamir recovery shares and build a fresh decoy vault if exposed.",
            ),
        ),
        "usb_rogue" to IrRunbook(
            title = "Rogue USB / BadUSB Response",
            contain = listOf(
                "Unplug the untrusted USB device immediately and lock the screen.",
                "Disable USB debugging (ADB) and restrict USB gadget/data modes in RyuHeart.",
                "Switch to charge-only or USB lock mode while moving away.",
            ),
            preserve = listOf(
                "Capture device/kernel logs (kaeru-doctor / dmesg) locally without connecting to untrusted networks.",
                "Record timestamp and physical source of the cable or dongle.",
            ),
            recover = listOf(
                "Audit recently created users, SSH keys, autorun scripts, and clipboard contents.",
                "Reboot into a verified boot state and run kaeru-doctor integrity audit.",
            ),
        ),
        "killswitch_trip" to IrRunbook(
            title = "Network Killswitch Trip Response",
            contain = listOf(
                "Leave the killswitch engaged — do not disable firewall drop rules blindly.",
                "Verify why egress was dropped (VPN tunnel down, Tor circuit stall, or DNS leak attempt).",
                "Pause sensitive transfers until tunnel/Tor health is re-established.",
            ),
            preserve = listOf(
                "Inspect KaeruNet flows and PCAP leak report for plaintext DNS/HTTP attempts.",
                "Export incident timeline/evidence to encrypted .kcase if unexpected egress occurred.",
            ),
            recover = listOf(
                "Validate WireGuard config (AllowedIPs, DNS, PostUp/PostDown) or restart Tor cleanly.",
                "Confirm zero non-tunnel leaks before resuming normal operations.",
            ),
        ),
    )

    private val PORT_EXPLANATIONS = mapOf(
        22 to "SSH (encrypted remote shell, SFTP/SCP). Restrict access with keys only.",
        23 to "Telnet (cleartext remote shell). Replace with SSH.",
        53 to "DNS name resolution (UDP/TCP). Consider DNS-over-TLS (853) or encrypted resolver.",
        80 to "HTTP (cleartext web). Prefer HTTPS (443) or Tor.",
        443 to "HTTPS / TLS web traffic (HTTP/3 over UDP).",
        445 to "SMB file sharing. Never expose to untrusted networks.",
        853 to "DNS-over-TLS (Android Private DNS).",
        1194 to "OpenVPN encrypted tunnel.",
        3389 to "RDP remote desktop. Keep behind VPN/SSH tunnel.",
        5555 to "ADB over TCP (unencrypted debugging). Close after use.",
        6379 to "Redis datastore. Requires auth/TLS; keep localhost-only.",
        8080 to "HTTP proxy / alternate web server.",
        9050 to "Tor SOCKS5 local proxy.",
        9051 to "Tor control port (keep authenticated & localhost-only).",
        51820 to "WireGuard encrypted UDP VPN tunnel.",
    )

    private val PROTO_EXPLANATIONS = mapOf(
        "dns" to "DNS resolves hostnames to IP addresses. Watch for plaintext UDP/53 leaks on untrusted Wi-Fi.",
        "tls" to "TLS encrypts transport traffic and verifies server identity via X.509 certificates.",
        "ssh" to "SSH provides encrypted remote shell and port forwarding using host-key pinning.",
        "wireguard" to "WireGuard is a minimal modern UDP VPN tunnel using ChaCha20-Poly1305 and Curve25519.",
        "tor" to "Tor onion-routes TCP traffic through multiple relays to hide client IP from destinations.",
        "arp" to "ARP maps local IPv4 addresses to MAC addresses on LAN; vulnerable to spoofing on open Wi-Fi.",
        "icmp" to "ICMP carries diagnostics like ping and MTU discovery; often rate-limited or blocked.",
        "mqtt" to "MQTT is a lightweight pub/sub IoT protocol; port 1883 is cleartext, 8883 uses TLS.",
    )

    private val ACTION_RE = Regex("""(?i)\b(todo|follow[- ]?up|check|verify|rotate|disable|enable|block|investigate|need to|should|must|remember)\b""")
    private val IOC_RE = Regex("""(?i)(?:\b\d{1,3}(?:\.\d{1,3}){3}\b|https?://[^\s<>"']+)""")

    /** Concise prompt schema describing the 5 read-only offline tools for local models. */
    fun toolPromptSchema(): String = """
        You have 5 read-only offline tools. Respond with JSON {"tool":"<name>","args":{...}} only when calling one:
        - ryu_health {}: summarize local device battery, thermal, RAM, storage, and display status.
        - recon_diff {"baseline":"...","current":"..."}: diff two recon snapshots for added/removed items.
        - net_explain {"topic":"<port|protocol|cidr|status>"}: offline explanation of a port, protocol, or CIDR.
        - voice_to_notes {"transcript":"..."}: convert a transcript into structured Markdown notes & action items.
        - ir_runbook {"incident":"<evil_twin|ble_tracker|duress_recovery|usb_rogue|killswitch_trip>"}: offline IR containment/preservation playbook.
    """.trimIndent()

    /** Parses a local-LLM JSON tool call strictly against [ALLOWED_TOOLS]. */
    @Suppress("UNCHECKED_CAST")
    fun parseToolCall(rawJson: String): OfflineToolCall? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_INPUT_CHARS * 2) return null
        val obj = Json.parseOrNull(trimmed) as? Map<String, Any?> ?: return null
        val tool = (obj["tool"] as? String)?.trim()?.lowercase() ?: return null
        if (tool !in ALLOWED_TOOLS) return null
        val rawArgs = obj["args"] as? Map<String, Any?> ?: emptyMap()
        val args = LinkedHashMap<String, String>()
        for ((k, v) in rawArgs) {
            if (k.length <= 32 && v != null) {
                args[k.lowercase()] = v.toString().take(MAX_INPUT_CHARS)
            }
        }
        return OfflineToolCall(tool, args)
    }

    /** Executes one allowlisted read-only offline tool call with redacted output. */
    fun dispatch(call: OfflineToolCall, healthSnapshotProvider: () -> String = { "" }): OfflineToolResult {
        if (call.tool !in ALLOWED_TOOLS) {
            return OfflineToolResult(call.tool, false, "Tool '${call.tool}' is not allowed.")
        }
        val raw = when (call.tool) {
            "ryu_health" -> runRyuHealth(healthSnapshotProvider())
            "recon_diff" -> runReconDiff(call.args["baseline"].orEmpty(), call.args["current"].orEmpty())
            "net_explain" -> runNetExplain(call.args["topic"].orEmpty())
            "voice_to_notes" -> runVoiceToNotes(call.args["transcript"].orEmpty())
            "ir_runbook" -> runIrRunbook(call.args["incident"].orEmpty().ifBlank { call.args["topic"].orEmpty() })
            else -> return OfflineToolResult(call.tool, false, "Unsupported tool.")
        }
        val safe = ReportRedactor.redact(raw).let {
            if (it.length > MAX_OUTPUT_CHARS) it.take(MAX_OUTPUT_CHARS) + "\n…[truncated]" else it
        }
        return OfflineToolResult(call.tool, true, safe)
    }

    private fun runRyuHealth(snapshot: String): String {
        val clean = snapshot.trim().take(MAX_INPUT_CHARS)
        if (clean.isEmpty()) return "No local health snapshot provided."
        val lines = clean.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val flags = ArrayList<String>()
        for (l in lines) {
            val lower = l.lowercase()
            if ("overheat" in lower || "severe" in lower || "critical" in lower || "emergency" in lower) {
                flags += "Elevated thermal/battery warning: $l"
            }
            if ("service needed" in lower || "overvoltage" in lower) {
                flags += "Battery health warning: $l"
            }
        }
        return buildString {
            appendLine("## Local Device Health")
            lines.take(20).forEach { appendLine("- $it") }
            if (flags.isNotEmpty()) {
                appendLine()
                appendLine("## Warnings")
                flags.forEach { appendLine("- $it") }
            }
        }.trim()
    }

    private fun runReconDiff(baseline: String, current: String): String {
        fun normalizeSet(text: String): Set<String> =
            text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .take(2000)
                .toCollection(LinkedHashSet())
        val base = normalizeSet(baseline.take(MAX_INPUT_CHARS))
        val cur = normalizeSet(current.take(MAX_INPUT_CHARS))
        val added = (cur - base).sorted()
        val removed = (base - cur).sorted()
        return buildString {
            appendLine("## Recon Diff Summary")
            appendLine("- Baseline items: ${base.size}")
            appendLine("- Current items: ${cur.size}")
            appendLine("- Added: ${added.size}")
            appendLine("- Removed: ${removed.size}")
            if (added.isNotEmpty()) {
                appendLine()
                appendLine("### Added")
                added.take(40).forEach { appendLine("+ $it") }
            }
            if (removed.isNotEmpty()) {
                appendLine()
                appendLine("### Removed")
                removed.take(40).forEach { appendLine("- $it") }
            }
            if (added.isEmpty() && removed.isEmpty()) {
                appendLine()
                appendLine("No differences detected.")
            }
        }.trim()
    }

    private fun runNetExplain(topic: String): String {
        val clean = topic.trim().take(128)
        if (clean.isEmpty()) return "Provide a port number, protocol name, or IPv4 CIDR (e.g. 443, ssh, 10.0.0.0/8)."
        clean.toIntOrNull()?.let { port ->
            if (port in 1..65535) {
                val desc = PORT_EXPLANATIONS[port]
                    ?: if (port >= 49152) "Ephemeral/dynamic port used by outgoing client connections."
                    else "Port $port has no built-in summary in the offline reference."
                return "Port $port: $desc"
            }
        }
        val cidrMatch = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})/(\d{1,2})$""").matchEntire(clean)
        if (cidrMatch != null) {
            val octets = (1..4).map { cidrMatch.groupValues[it].toInt() }
            val prefix = cidrMatch.groupValues[5].toInt()
            if (octets.all { it in 0..255 } && prefix in 0..32) {
                val total = 1L shl (32 - prefix)
                val usable = if (prefix >= 31) total else (total - 2).coerceAtLeast(0)
                return "IPv4 CIDR $clean: /$prefix holds $total addresses ($usable usable host addresses)."
            }
        }
        val lower = clean.lowercase()
        PROTO_EXPLANATIONS[lower]?.let { return "${clean.uppercase()}: $it" }
        return "No offline reference entry for '$clean'. Try a port (22, 443, 9050), protocol (dns, tls, ssh, tor, wireguard), or IPv4 CIDR."
    }

    private fun runIrRunbook(incident: String): String {
        val key = incident.trim().lowercase()
        val rb = IR_RUNBOOKS[key]
            ?: return "Unknown incident runbook '$key'. Valid runbooks: ${IR_RUNBOOK_KEYS.joinToString(", ")}."
        return buildString {
            appendLine("## ${rb.title}")
            appendLine()
            appendLine("### Contain")
            rb.contain.forEach { appendLine("- $it") }
            appendLine()
            appendLine("### Preserve")
            rb.preserve.forEach { appendLine("- $it") }
            appendLine()
            appendLine("### Recover")
            rb.recover.forEach { appendLine("- $it") }
        }.trim()
    }

    private fun runVoiceToNotes(transcript: String): String {
        val clean = transcript.trim().take(MAX_INPUT_CHARS)
        if (clean.isEmpty()) return "Transcript is empty."
        val sentences = clean.split(Regex("""(?<=[.!?])\s+|\n+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(50)
        val actions = sentences.filter { ACTION_RE.containsMatchIn(it) }
        val refs = IOC_RE.findAll(clean).map { it.value }.distinct().take(20).toList()
        return buildString {
            appendLine("## Voice Note Summary")
            sentences.take(8).forEach { appendLine("- $it") }
            if (actions.isNotEmpty()) {
                appendLine()
                appendLine("## Action Items")
                actions.take(12).forEach { appendLine("- [ ] $it") }
            }
            if (refs.isNotEmpty()) {
                appendLine()
                appendLine("## References (Redacted)")
                refs.forEach { appendLine("- `$it`") }
            }
        }.trim()
    }
}
