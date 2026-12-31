// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure-Kotlin Network OpSec profiles, WireGuard validator (never logs private keys),
// nftables/iptables killswitch rule generator, and rogue-AP / captive-portal risk scorer.
package org.froggerpro.net.core

import java.util.Base64

enum class OpSecProfileKey(
    val key: String,
    val label: String,
    val summary: String,
    val requiresKillswitch: Boolean,
    val macRandomization: Boolean,
    val dotRequired: Boolean,
    val radiosOff: Boolean,
    val modeHint: String,
) {
    NORMAL(
        key = "normal",
        label = "Normal",
        summary = "Standard routing with inbound drop baseline and advisory leak checks.",
        requiresKillswitch = false,
        macRandomization = false,
        dotRequired = false,
        radiosOff = false,
        modeHint = "ops",
    ),
    STEALTH(
        key = "stealth",
        label = "Stealth",
        summary = "MAC randomization, DNS-over-TLS (port 853), plaintext DNS drop, and leak audit.",
        requiresKillswitch = true,
        macRandomization = true,
        dotRequired = true,
        radiosOff = false,
        modeHint = "hardened",
    ),
    TOR_STRICT(
        key = "tor-strict",
        label = "Tor-Strict",
        summary = "Fail-closed killswitch dropping all non-Tor egress (IPv4 and IPv6).",
        requiresKillswitch = true,
        macRandomization = true,
        dotRequired = false,
        radiosOff = false,
        modeHint = "dark",
    ),
    AIRGAP_HARDENED(
        key = "airgap-hardened",
        label = "Airgap-Hardened",
        summary = "Radios off and loopback-only egress audit; drops all LAN/WAN traffic.",
        requiresKillswitch = true,
        macRandomization = true,
        dotRequired = false,
        radiosOff = true,
        modeHint = "lab",
    ),
    ;

    companion object {
        fun fromKey(key: String): OpSecProfileKey =
            entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) }
                ?: throw IllegalArgumentException("Unknown OpSec profile: $key")
    }
}

enum class OpSecRisk { SAFE, CAUTION, HIGH }
enum class KillswitchState { ACTIVE, PARTIAL, INACTIVE, NOT_REQUIRED }

data class KillswitchStatus(
    val profile: OpSecProfileKey,
    val state: KillswitchState,
    val summary: String,
)

data class WireGuardPeerReport(
    val hasPublicKey: Boolean,
    val publicKeyValid: Boolean,
    val hasPresharedKey: Boolean,
    val presharedKeyValid: Boolean,
    val allowedIps: List<String>,
    val endpoint: String,
    val endpointValid: Boolean,
    val fullTunnelV4: Boolean,
    val fullTunnelV6: Boolean,
    val issues: List<String>,
)

/** Validated WireGuard configuration summary. NEVER stores PrivateKey or PresharedKey values. */
data class WireGuardValidation(
    val valid: Boolean,
    val risk: OpSecRisk,
    val hasPrivateKey: Boolean,
    val privateKeyValid: Boolean,
    val addresses: List<String>,
    val dnsServers: List<String>,
    val hasKillswitchHook: Boolean,
    val fullTunnelV4: Boolean,
    val fullTunnelV6: Boolean,
    val peerCount: Int,
    val peers: List<WireGuardPeerReport>,
    val issues: List<String>,
)

data class ApRiskReport(
    val score: Int,
    val level: String, // LOW | MEDIUM | HIGH
    val signals: List<String>,
)

data class ProfileAuditReport(
    val profile: OpSecProfileKey,
    val status: String, // PASS | WARN | FAIL
    val score: Int,
    val findings: List<String>,
)

data class ResolverCatalogEntry(
    val provider: String,
    val logPolicy: String, // none | limited | logs | configurable
    val dnssecDefault: Boolean,
    val jurisdiction: String,
    val notes: String,
)

data class ResolverAuditReport(
    val target: String,
    val host: String,
    val transport: String, // doh | dot | dnscrypt | plain | unknown
    val score: Int,        // 0..100 (higher = more private)
    val level: String,     // LOW | MEDIUM | HIGH risk
    val provider: String,
    val logPolicy: String,
    val dnssec: Boolean,
    val plaintextFallback: Boolean,
    val verifyTls: Boolean,
    val findings: List<String>,
)

object NetOpSec {
    private val IFACE_RE = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,14}$")
    private val B64_KEY_RE = Regex("^[A-Za-z0-9+/]{43}=$")
    private val LURE_SSID_HINTS = listOf("free", "airport", "guest", "public", "starbucks", "xfinity", "wifi", "hotspot", "hotel")
    private val PUBLIC_DNS = setOf("8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9", "208.67.222.222", "208.67.220.220")

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }

    private fun isPrivateOrLoopback(ip: String): Boolean {
        val s = ip.trim().lowercase()
        if (s == "::1" || s.startsWith("127.")) return true
        if (s.startsWith("fc") || s.startsWith("fd") || s.startsWith("fe80:")) return true
        if (!isValidIpv4(s)) return false
        val oct = s.split('.').map { it.toInt() }
        return oct[0] == 10 || (oct[0] == 172 && oct[1] in 16..31) || (oct[0] == 192 && oct[1] == 168) || (oct[0] == 169 && oct[1] == 254)
    }

    private fun isValidIpv6(ip: String): Boolean {
        val addr = ip.trim()
        if (addr.isEmpty() || addr.count { it == ':' } < 2) return false
        if (!addr.all { it in "0123456789abcdefABCDEF:." }) return false
        val halves = addr.split("::")
        if (halves.size > 2) return false
        fun countGroups(part: String): Int? {
            if (part.isEmpty()) return 0
            val tokens = part.split(':')
            var count = 0
            for (i in tokens.indices) {
                val tok = tokens[i]
                if ('.' in tok) {
                    if (i != tokens.lastIndex || !isValidIpv4(tok)) return null
                    count += 2
                } else {
                    if (tok.isEmpty() || tok.length > 4 || tok.toIntOrNull(16) == null) return null
                    count += 1
                }
            }
            return count
        }
        val left = countGroups(halves[0]) ?: return false
        if (halves.size == 1) return left == 8
        val right = countGroups(halves[1]) ?: return false
        return left + right < 8
    }

    private fun isValidIp(ip: String): Boolean =
        if (':' in ip) isValidIpv6(ip) else isValidIpv4(ip)

    private fun isValidCidrOrIp(token: String, requirePrefix: Boolean = false): Boolean {
        val clean = token.trim()
        if ('/' !in clean) return !requirePrefix && isValidIp(clean)
        val parts = clean.split('/', limit = 2)
        val ip = parts[0]
        val pfx = parts[1].toIntOrNull() ?: return false
        return if (':' in ip) isValidIpv6(ip) && pfx in 0..128 else isValidIpv4(ip) && pfx in 0..32
    }

    private fun isValidWgKey(value: String): Boolean {
        val v = value.trim()
        if (!B64_KEY_RE.matches(v)) return false
        val raw = runCatching { Base64.getDecoder().decode(v) }.getOrNull() ?: return false
        return raw.size == 32 && raw.any { it != 0.toByte() }
    }

    private fun isValidEndpoint(ep: String): Boolean {
        val trimmed = ep.trim()
        if (trimmed.isEmpty()) return false
        val host: String
        val portStr: String
        if (trimmed.startsWith('[')) {
            val end = trimmed.indexOf("]:")
            if (end < 0) return false
            host = trimmed.substring(1, end)
            if (!isValidIpv6(host)) return false
            portStr = trimmed.substring(end + 2)
        } else {
            if (trimmed.count { it == ':' } != 1) return false
            host = trimmed.substringBefore(':')
            portStr = trimmed.substringAfter(':')
            if (host.isEmpty() || host.any { it.isWhitespace() } || '/' in host || ';' in host) return false
        }
        val port = portStr.toIntOrNull() ?: return false
        return port in 1..65535
    }

    private fun hasKillswitchHook(commands: List<String>): Boolean =
        commands.any { cmd ->
            val low = cmd.lowercase()
            val hasFw = "iptables" in low || "ip6tables" in low || "nft" in low
            val hasDrop = "drop" in low || "reject" in low
            val hasIface = "%i" in low || "wg" in low || "fwmark" in low
            hasFw && hasDrop && hasIface
        }

    fun validateWireGuardConfig(configText: String): WireGuardValidation {
        if (configText.isBlank()) {
            return WireGuardValidation(
                valid = false,
                risk = OpSecRisk.HIGH,
                hasPrivateKey = false,
                privateKeyValid = false,
                addresses = emptyList(),
                dnsServers = emptyList(),
                hasKillswitchHook = false,
                fullTunnelV4 = false,
                fullTunnelV6 = false,
                peerCount = 0,
                peers = emptyList(),
                issues = listOf("Empty WireGuard configuration."),
            )
        }

        var section = ""
        val iface = LinkedHashMap<String, MutableList<String>>()
        val rawPeers = mutableListOf<LinkedHashMap<String, MutableList<String>>>()
        var curPeer: LinkedHashMap<String, MutableList<String>>? = null
        val issues = mutableListOf<String>()

        for (rawLine in configText.lineSequence()) {
            val line = rawLine.substringBefore('#').substringBefore(';').trim()
            if (line.isEmpty()) continue
            if (line.startsWith('[') && line.endsWith(']')) {
                val sec = line.substring(1, line.lastIndex).trim().lowercase()
                section = sec
                if (sec == "peer") {
                    curPeer = LinkedHashMap()
                    rawPeers.add(curPeer)
                } else if (sec != "interface") {
                    issues.add("Unknown section ignored: [$sec]")
                }
                continue
            }
            val eq = line.indexOf('=')
            if (eq < 0) {
                issues.add("Malformed config line (expected key = value).")
                continue
            }
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when {
                section == "interface" -> iface.getOrPut(key) { mutableListOf() }.add(value)
                section == "peer" && curPeer != null -> curPeer.getOrPut(key) { mutableListOf() }.add(value)
                else -> issues.add("Key/value entry found outside [Interface] or [Peer].")
            }
        }

        // Never copy PrivateKey or PresharedKey values into logs, summaries, or exceptions.
        val privVals = iface["privatekey"].orEmpty()
        val hasPriv = privVals.isNotEmpty() && privVals[0].isNotEmpty()
        val privValid = hasPriv && isValidWgKey(privVals[0])
        if (!hasPriv) issues.add("Missing [Interface] PrivateKey.")
        else if (!privValid) issues.add("[Interface] PrivateKey has invalid WireGuard key format (redacted).")

        val addresses = mutableListOf<String>()
        for (rawAddr in iface["address"].orEmpty()) {
            for (tok in rawAddr.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                if (isValidCidrOrIp(tok)) addresses.add(tok)
                else issues.add("Invalid interface Address CIDR: $tok")
            }
        }
        if (addresses.isEmpty()) issues.add("Missing [Interface] Address.")

        val dnsServers = mutableListOf<String>()
        for (rawDns in iface["dns"].orEmpty()) {
            for (tok in rawDns.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                if (isValidIp(tok)) dnsServers.add(tok)
                else issues.add("Invalid DNS server address: $tok")
            }
        }
        if (dnsServers.isEmpty()) {
            issues.add("DNS not set — high DNS leak risk outside tunnel.")
        } else {
            val pub = dnsServers.filter { it in PUBLIC_DNS }
            if (pub.isNotEmpty()) {
                issues.add("DNS uses public resolver(s) (${pub.joinToString(", ")}) — verify queries stay inside tunnel.")
            }
        }

        val hasKs = hasKillswitchHook(iface["postup"].orEmpty())
        val peerReports = mutableListOf<WireGuardPeerReport>()
        var anyFullV4 = false
        var anyFullV6 = false
        if (rawPeers.isEmpty()) issues.add("Missing [Peer] section.")

        rawPeers.forEachIndexed { idx, p ->
            val pNum = idx + 1
            val pIssues = mutableListOf<String>()
            val pubVals = p["publickey"].orEmpty()
            val hasPub = pubVals.isNotEmpty() && pubVals[0].isNotEmpty()
            val pubValid = hasPub && isValidWgKey(pubVals[0])
            if (!hasPub) pIssues.add("Peer $pNum: missing PublicKey.")
            else if (!pubValid) pIssues.add("Peer $pNum: invalid PublicKey format.")

            val pskVals = p["presharedkey"].orEmpty()
            val hasPsk = pskVals.isNotEmpty() && pskVals[0].isNotEmpty()
            val pskValid = !hasPsk || isValidWgKey(pskVals[0])
            if (hasPsk && !pskValid) pIssues.add("Peer $pNum: invalid PresharedKey format (redacted).")

            val allowed = mutableListOf<String>()
            var fullV4 = false
            var fullV6 = false
            for (rawA in p["allowedips"].orEmpty()) {
                for (tok in rawA.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                    if (isValidCidrOrIp(tok, requirePrefix = true)) {
                        allowed.add(tok)
                        if (tok == "0.0.0.0/0") fullV4 = true
                        if (tok == "::/0") fullV6 = true
                    } else {
                        pIssues.add("Peer $pNum: invalid AllowedIPs entry '$tok'.")
                    }
                }
            }
            if (allowed.isEmpty()) pIssues.add("Peer $pNum: missing AllowedIPs.")
            else if (fullV4 && !fullV6) pIssues.add("Peer $pNum: AllowedIPs covers 0.0.0.0/0 without ::/0 — IPv6 leak risk.")
            anyFullV4 = anyFullV4 || fullV4
            anyFullV6 = anyFullV6 || fullV6

            val endpoint = p["endpoint"].orEmpty().firstOrNull()?.trim().orEmpty()
            val epValid = if (endpoint.isEmpty()) true else isValidEndpoint(endpoint)
            if (endpoint.isEmpty()) pIssues.add("Peer $pNum: no Endpoint configured (passive/inbound peer only).")
            else if (!epValid) pIssues.add("Peer $pNum: invalid Endpoint '$endpoint'.")

            issues.addAll(pIssues)
            peerReports.add(
                WireGuardPeerReport(
                    hasPublicKey = hasPub,
                    publicKeyValid = pubValid,
                    hasPresharedKey = hasPsk,
                    presharedKeyValid = pskValid,
                    allowedIps = allowed,
                    endpoint = endpoint,
                    endpointValid = epValid,
                    fullTunnelV4 = fullV4,
                    fullTunnelV6 = fullV6,
                    issues = pIssues,
                ),
            )
        }

        if ((anyFullV4 || anyFullV6) && !hasKs) {
            issues.add("FAIL-CLOSED WARNING: Full-tunnel config has no PostUp nftables/iptables killswitch rule.")
        }

        val structuralOk = privValid && addresses.isNotEmpty() && peerReports.isNotEmpty() &&
            peerReports.all { it.publicKeyValid && it.presharedKeyValid && it.allowedIps.isNotEmpty() && it.endpointValid }
        val risk = when {
            !structuralOk -> OpSecRisk.HIGH
            (anyFullV4 || anyFullV6) && !hasKs -> OpSecRisk.HIGH
            dnsServers.isEmpty() || (anyFullV4 && !anyFullV6) -> OpSecRisk.HIGH
            issues.isNotEmpty() -> OpSecRisk.CAUTION
            else -> OpSecRisk.SAFE
        }

        return WireGuardValidation(
            valid = structuralOk,
            risk = risk,
            hasPrivateKey = hasPriv,
            privateKeyValid = privValid,
            addresses = addresses,
            dnsServers = dnsServers,
            hasKillswitchHook = hasKs,
            fullTunnelV4 = anyFullV4,
            fullTunnelV6 = anyFullV6,
            peerCount = peerReports.size,
            peers = peerReports,
            issues = issues,
        )
    }

    fun generateKillswitchRules(
        profile: OpSecProfileKey,
        backend: String = "iptables",
        wgInterface: String? = null,
        torUid: Int? = null,
        allowLan: Boolean = false,
    ): String {
        val be = backend.trim().lowercase()
        require(be == "nftables" || be == "iptables") { "Unsupported backend: $backend" }
        val iface = wgInterface?.trim()?.takeIf { it.isNotEmpty() }
        if (iface != null) require(IFACE_RE.matches(iface)) { "Invalid interface name: $iface" }
        if (torUid != null) require(torUid in 0..65535) { "torUid must be in 0..65535" }
        return if (be == "nftables") genNft(profile, iface, torUid, allowLan) else genIptables(profile, iface, torUid, allowLan)
    }

    private val KS_LAN = listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")

    // Android marks sockets that may bypass the VPN with this bit; WireGuard's own encrypted packets carry it.
    private const val VPN_BYPASS_MARK = "0x20000"

    private fun torNote(uid: Int) =
        "# Tor must run as uid $uid. Change that number if yours is different, or nothing gets out."

    private fun genNft(profile: OpSecProfileKey, wgIface: String?, torUid: Int?, allowLan: Boolean): String {
        val airgap = profile == OpSecProfileKey.AIRGAP_HARDENED
        val lan = "{ ${KS_LAN.joinToString(", ")} }"
        val nd = "icmpv6 type { nd-router-solicit, nd-router-advert, nd-neighbor-solicit, nd-neighbor-advert } accept"
        val uid = torUid ?: 9001
        return buildList {
            add("# KaeruNet OpSec killswitch (${profile.key}) — generated offline")
            if (profile == OpSecProfileKey.TOR_STRICT) add(torNote(uid))
            add("# Undo: nft delete table inet kaeru_killswitch")
            add("add table inet kaeru_killswitch")
            add("delete table inet kaeru_killswitch")
            add("table inet kaeru_killswitch {")
            add("    chain input {")
            add("        type filter hook input priority 0; policy drop;")
            add("        iifname \"lo\" accept")
            if (!airgap) {
                add("        ct state established,related accept")
                if (profile != OpSecProfileKey.TOR_STRICT) add("        $nd")
                if (allowLan) add("        ip saddr $lan accept")
            }
            add("        counter drop")
            add("    }")
            add("    chain forward {")
            add("        type filter hook forward priority 0; policy drop;")
            add("        counter drop")
            add("    }")
            add("    chain output {")
            add("        type filter hook output priority 0; policy ${if (profile == OpSecProfileKey.NORMAL) "accept" else "drop"};")
            add("        oifname \"lo\" accept")
            when (profile) {
                OpSecProfileKey.NORMAL -> if (wgIface != null) add("        # Advisory WireGuard interface: $wgIface")
                OpSecProfileKey.STEALTH -> {
                    if (wgIface != null) {
                        add("        oifname \"$wgIface\" accept comment \"allow WireGuard tunnel\"")
                        add("        meta l4proto udp meta mark & $VPN_BYPASS_MARK == $VPN_BYPASS_MARK accept comment \"WireGuard's own packets\"")
                    }
                    add("        udp dport 53 counter reject comment \"block plaintext DNS leak\"")
                    add("        tcp dport 53 counter reject comment \"block plaintext DNS leak\"")
                    if (wgIface == null) {
                        add("        tcp dport 853 accept comment \"allow DNS-over-TLS\"")
                        add("        tcp dport 443 accept comment \"allow HTTPS\"")
                    }
                    add("        $nd")
                    if (allowLan) add("        ip daddr $lan accept")
                    add("        counter drop")
                }
                OpSecProfileKey.TOR_STRICT -> {
                    add("        meta skuid $uid accept comment \"allow Tor daemon egress\"")
                    if (allowLan) add("        ip daddr $lan accept")
                    add("        counter reject comment \"drop all non-Tor egress\"")
                }
                OpSecProfileKey.AIRGAP_HARDENED -> add("        counter drop comment \"airgap loopback only\"")
            }
            add("    }")
            add("}")
        }.joinToString("\n") + "\n"
    }

    /**
     * Rules live in chains of their own, so Android's per-app firewall stays in place and undo is simple.
     * Allowed packets RETURN to the rules that were there before; everything else is dropped here.
     */
    private fun genIptables(profile: OpSecProfileKey, wgIface: String?, torUid: Int?, allowLan: Boolean): String {
        val airgap = profile == OpSecProfileKey.AIRGAP_HARDENED
        val tor = profile == OpSecProfileKey.TOR_STRICT
        val normal = profile == OpSecProfileKey.NORMAL
        val uid = torUid ?: 9001
        val chains = listOf("INPUT" to "KAERU_KS_IN", "FORWARD" to "KAERU_KS_FWD") +
            if (normal) emptyList() else listOf("OUTPUT" to "KAERU_KS_OUT")
        val lines = mutableListOf("# KaeruNet OpSec killswitch (${profile.key}) — iptables/ip6tables")
        if (tor) lines.add(torNote(uid))
        for ((hook, chain) in chains) {
            lines.add("# Undo: iptables -w -D $hook -j $chain; ip6tables -w -D $hook -j $chain")
        }
        for (tool in listOf("iptables", "ip6tables")) {
            val v4 = tool == "iptables"
            val nd = if (v4) emptyList() else listOf(133, 134, 135, 136).map { "-p icmpv6 --icmpv6-type $it -j RETURN" }
            val lan = if (v4 && allowLan) KS_LAN else emptyList()
            val inbound = buildList {
                add("-i lo -j RETURN")
                if (!airgap) {
                    add("-m conntrack --ctstate ESTABLISHED,RELATED -j RETURN")
                    if (!tor) addAll(nd)
                    lan.forEach { add("-s $it -j RETURN") }
                }
                add("-j DROP")
            }
            val outbound = buildList {
                add("-o lo -j RETURN")
                if (profile == OpSecProfileKey.STEALTH) {
                    if (wgIface != null) {
                        add("-o $wgIface -j RETURN")
                        add("-p udp -m mark --mark $VPN_BYPASS_MARK/$VPN_BYPASS_MARK -j RETURN")
                    }
                    add("-p udp --dport 53 -j REJECT")
                    add("-p tcp --dport 53 -j REJECT")
                    if (wgIface == null) {
                        add("-p tcp --dport 853 -j RETURN")
                        add("-p tcp --dport 443 -j RETURN")
                    }
                    addAll(nd)
                }
                if (tor) add("-m owner --uid-owner $uid -j RETURN")
                if (!airgap) lan.forEach { add("-d $it -j RETURN") }
                add(if (tor) "-j REJECT" else "-j DROP")
            }
            for ((hook, chain) in chains) {
                val rules = when (hook) {
                    "INPUT" -> inbound
                    "OUTPUT" -> outbound
                    else -> listOf("-j DROP")
                }
                lines.add("$tool -w -N $chain 2>/dev/null || $tool -w -F $chain")
                rules.forEach { lines.add("$tool -w -A $chain $it") }
                lines.add("$tool -w -C $hook -j $chain 2>/dev/null || $tool -w -I $hook 1 -j $chain")
            }
            if (normal) lines.add("$tool -w -D OUTPUT -j KAERU_KS_OUT 2>/dev/null || true")
        }
        return lines.joinToString("\n") + "\n"
    }

    fun evaluateKillswitchStatus(
        profile: OpSecProfileKey,
        outputDrop: Boolean,
        inputDrop: Boolean,
    ): KillswitchStatus {
        if (!profile.requiresKillswitch) {
            return KillswitchStatus(profile, KillswitchState.NOT_REQUIRED, "Normal profile does not require a strict egress killswitch.")
        }
        return when {
            outputDrop && inputDrop -> KillswitchStatus(profile, KillswitchState.ACTIVE, "Output and input default-drop killswitch active for ${profile.label}.")
            outputDrop || inputDrop -> KillswitchStatus(profile, KillswitchState.PARTIAL, "Only one direction has default-drop policy; leak risk remains.")
            else -> KillswitchStatus(profile, KillswitchState.INACTIVE, "No default-drop killswitch detected for ${profile.label}.")
        }
    }

    fun scoreApRisk(
        ssid: String,
        bssid: String = "",
        encryption: String = "WPA2",
        isHidden: Boolean = false,
        knownBssids: List<String> = emptyList(),
        knownEncryption: String? = null,
        captiveHttpStatus: Int? = null,
        dnsAnswers: List<String> = emptyList(),
        gatewayIp: String = "",
    ): ApRiskReport {
        var score = 0
        val signals = mutableListOf<String>()
        val enc = encryption.trim().uppercase()
        val normBssid = bssid.trim().lowercase()
        val knownSet = knownBssids.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

        if (enc.isEmpty() || enc == "OPEN" || enc == "NONE" || enc == "NOPASS") {
            score += 35
            signals.add("Open/unencrypted Wi-Fi network.")
        } else if (enc == "WEP") {
            score += 30
            signals.add("Weak legacy WEP encryption.")
        }

        if (knownSet.isNotEmpty() && normBssid.isNotEmpty() && normBssid !in knownSet) {
            score += 40
            signals.add("Evil-twin indicator: BSSID does not match pinned AP list for this SSID.")
        }

        if (knownEncryption != null) {
            val rank = mapOf("OPEN" to 0, "NONE" to 0, "NOPASS" to 0, "WEP" to 1, "WPA" to 2, "WPA2" to 3, "WPA3" to 4)
            val kRank = rank[knownEncryption.trim().uppercase()] ?: 0
            val cRank = rank[enc] ?: 0
            if (cRank < kRank) {
                score += 45
                signals.add("Security downgrade detected (${knownEncryption.uppercase()} -> ${enc.ifEmpty { "OPEN" }}).")
            }
        }

        if (captiveHttpStatus != null && captiveHttpStatus in setOf(200, 301, 302, 303, 307, 308)) {
            score += 25
            signals.add("Captive-portal hijack indicator (HTTP $captiveHttpStatus on probe).")
        }

        for (ans in dnsAnswers) {
            val clean = ans.trim()
            if (isPrivateOrLoopback(clean) || (gatewayIp.isNotBlank() && clean == gatewayIp.trim())) {
                score += 25
                signals.add("Suspicious DNS hijack answer ($clean) pointing to local/gateway address.")
                break
            }
        }

        val lowSsid = ssid.trim().lowercase()
        if (LURE_SSID_HINTS.any { it in lowSsid }) {
            score += 10
            signals.add("SSID matches common public/lure hotspot pattern.")
        }

        if (isHidden) {
            score += 10
            signals.add("Hidden SSID broadcast.")
        }

        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 60 -> "HIGH"
            clamped >= 25 -> "MEDIUM"
            else -> "LOW"
        }
        return ApRiskReport(clamped, level, signals)
    }

    fun auditProfile(
        profile: OpSecProfileKey,
        flows: List<NetFlow>,
        outputDrop: Boolean = false,
        inputDrop: Boolean = false,
        macRandomized: Boolean = false,
        dotEnabled: Boolean = false,
        radiosActive: List<String> = emptyList(),
        wgValidation: WireGuardValidation? = null,
    ): ProfileAuditReport {
        var score = 100
        val findings = mutableListOf<String>()
        val counts = NetFlowParser.summarizeCounts(flows)
        val ks = evaluateKillswitchStatus(profile, outputDrop, inputDrop)
        if (profile.requiresKillswitch && ks.state != KillswitchState.ACTIVE) {
            score -= if (ks.state == KillswitchState.INACTIVE) 35 else 15
            findings.add("Killswitch ${ks.state}: ${ks.summary}")
        }
        if (profile.macRandomization && !macRandomized) {
            score -= 15
            findings.add("MAC randomization is not enabled.")
        }
        if (profile.dotRequired && !dotEnabled) {
            score -= 20
            findings.add("DNS-over-TLS (DoT) is not enabled.")
        }
        if (profile.radiosOff && radiosActive.isNotEmpty()) {
            score -= 35
            findings.add("Active radio(s) during Airgap-Hardened profile: ${radiosActive.joinToString(", ")}")
        }
        val trackers = counts[EndpointClass.TRACKER] ?: 0
        if (trackers > 0) {
            score -= minOf(25, trackers * 5)
            findings.add("$trackers active tracker endpoint(s) detected.")
        }
        if (profile == OpSecProfileKey.TOR_STRICT) {
            val wan = counts[EndpointClass.WAN] ?: 0
            if (wan > 0) {
                score -= 30
                findings.add("$wan non-Tor WAN socket(s) active under Tor-Strict.")
            }
        }
        if (profile == OpSecProfileKey.AIRGAP_HARDENED) {
            val egress = (counts[EndpointClass.WAN] ?: 0) + (counts[EndpointClass.LAN] ?: 0) + trackers
            if (egress > 0) {
                score -= 40
                findings.add("$egress non-loopback socket(s) active under Airgap-Hardened.")
            }
        }
        if (wgValidation != null && wgValidation.risk == OpSecRisk.HIGH) {
            score -= 25
            findings.add("WireGuard configuration has HIGH risk findings.")
        }
        val finalScore = score.coerceIn(0, 100)
        val status = when {
            finalScore >= 80 -> "PASS"
            finalScore >= 50 -> "WARN"
            else -> "FAIL"
        }
        return ProfileAuditReport(profile, status, finalScore, findings)
    }

    private val RESOLVER_CATALOG: Map<String, ResolverCatalogEntry> = mapOf(
        "9.9.9.9" to ResolverCatalogEntry("Quad9", "none", true, "CH", "No-log, DNSSEC, malware-blocking."),
        "149.112.112.112" to ResolverCatalogEntry("Quad9", "none", true, "CH", "No-log, DNSSEC, malware-blocking."),
        "2620:fe::fe" to ResolverCatalogEntry("Quad9", "none", true, "CH", "No-log, DNSSEC, malware-blocking."),
        "2620:fe::9" to ResolverCatalogEntry("Quad9", "none", true, "CH", "No-log, DNSSEC, malware-blocking."),
        "dns.quad9.net" to ResolverCatalogEntry("Quad9", "none", true, "CH", "No-log, DNSSEC, malware-blocking."),
        "194.242.2.2" to ResolverCatalogEntry("Mullvad DNS", "none", true, "SE", "No-log, DNSSEC, Swedish jurisdiction."),
        "194.242.2.3" to ResolverCatalogEntry("Mullvad DNS", "none", true, "SE", "No-log, DNSSEC, ad-blocking."),
        "194.242.2.4" to ResolverCatalogEntry("Mullvad DNS", "none", true, "SE", "No-log, DNSSEC, base."),
        "dns.mullvad.net" to ResolverCatalogEntry("Mullvad DNS", "none", true, "SE", "No-log, DNSSEC, Swedish jurisdiction."),
        "adblock.dns.mullvad.net" to ResolverCatalogEntry("Mullvad DNS", "none", true, "SE", "No-log, DNSSEC, ad-blocking."),
        "base.dns.mullvad.net" to ResolverCatalogEntry("Mullvad DNS", "none", true, "SE", "No-log, DNSSEC, base."),
        "94.140.14.14" to ResolverCatalogEntry("AdGuard DNS", "none", true, "CY", "No-log, DNSSEC."),
        "94.140.15.15" to ResolverCatalogEntry("AdGuard DNS", "none", true, "CY", "No-log, DNSSEC."),
        "dns.adguard-dns.com" to ResolverCatalogEntry("AdGuard DNS", "none", true, "CY", "No-log, DNSSEC."),
        "76.76.2.0" to ResolverCatalogEntry("Control D", "none", true, "CA", "No-log, DNSSEC."),
        "76.76.10.0" to ResolverCatalogEntry("Control D", "none", true, "CA", "No-log, DNSSEC."),
        "freedns.controld.com" to ResolverCatalogEntry("Control D", "none", true, "CA", "No-log, DNSSEC."),
        "1.1.1.1" to ResolverCatalogEntry("Cloudflare", "limited", true, "US", "Limited/aggregated logs (24h), DNSSEC."),
        "1.0.0.1" to ResolverCatalogEntry("Cloudflare", "limited", true, "US", "Limited/aggregated logs (24h), DNSSEC."),
        "2606:4700:4700::1111" to ResolverCatalogEntry("Cloudflare", "limited", true, "US", "Limited/aggregated logs (24h), DNSSEC."),
        "2606:4700:4700::1001" to ResolverCatalogEntry("Cloudflare", "limited", true, "US", "Limited/aggregated logs (24h), DNSSEC."),
        "cloudflare-dns.com" to ResolverCatalogEntry("Cloudflare", "limited", true, "US", "Limited/aggregated logs (24h), DNSSEC."),
        "one.one.one.one" to ResolverCatalogEntry("Cloudflare", "limited", true, "US", "Limited/aggregated logs (24h), DNSSEC."),
        "dns.nextdns.io" to ResolverCatalogEntry("NextDNS", "configurable", true, "US", "Logging depends on profile settings."),
        "8.8.8.8" to ResolverCatalogEntry("Google Public DNS", "logs", true, "US", "Retains temporary/telemetry logs."),
        "8.8.4.4" to ResolverCatalogEntry("Google Public DNS", "logs", true, "US", "Retains temporary/telemetry logs."),
        "2001:4860:4860::8888" to ResolverCatalogEntry("Google Public DNS", "logs", true, "US", "Retains temporary/telemetry logs."),
        "dns.google" to ResolverCatalogEntry("Google Public DNS", "logs", true, "US", "Retains temporary/telemetry logs."),
        "208.67.222.222" to ResolverCatalogEntry("OpenDNS", "logs", false, "US", "Cisco Umbrella / retains query logs."),
        "208.67.220.220" to ResolverCatalogEntry("OpenDNS", "logs", false, "US", "Cisco Umbrella / retains query logs."),
        "doh.opendns.com" to ResolverCatalogEntry("OpenDNS", "logs", true, "US", "Cisco Umbrella / retains query logs."),
        "127.0.0.1" to ResolverCatalogEntry("Local Stub", "none", true, "LOCAL", "Loopback resolver; audit its upstream."),
        "::1" to ResolverCatalogEntry("Local Stub", "none", true, "LOCAL", "Loopback resolver; audit its upstream."),
        "localhost" to ResolverCatalogEntry("Local Stub", "none", true, "LOCAL", "Loopback resolver; audit its upstream."),
    )

    private fun parseResolverTarget(target: String, explicitProtocol: String): Pair<String, String> {
        val raw = target.trim()
        val low = raw.lowercase()
        val proto = explicitProtocol.trim().lowercase()
        var inferred = ""
        var hostPart = raw
        var port: Int? = null

        when {
            low.startsWith("https://") -> {
                inferred = "doh"
                hostPart = raw.substring(8).substringBefore('/').substringBefore('?')
            }
            low.startsWith("http://") -> {
                inferred = "plain"
                hostPart = raw.substring(7).substringBefore('/').substringBefore('?')
            }
            low.startsWith("tls://") -> {
                inferred = "dot"
                hostPart = raw.substring(6).substringBefore('/')
            }
            low.startsWith("sdns://") -> {
                inferred = "dnscrypt"
                hostPart = raw.substring(7).substringBefore('/')
            }
            low.startsWith("udp://") || low.startsWith("tcp://") -> {
                inferred = "plain"
                hostPart = raw.substring(6).substringBefore('/')
            }
        }

        // "https://dns.quad9.net:x@other.example/" goes to other.example.
        hostPart = hostPart.substringBefore('#').substringAfterLast('@')

        val host: String
        if (hostPart.startsWith('[') && ']' in hostPart) {
            val close = hostPart.indexOf(']')
            host = hostPart.substring(1, close).trim().lowercase()
            val rest = hostPart.substring(close + 1)
            if (rest.startsWith(':')) port = rest.substring(1).toIntOrNull()
        } else if (hostPart.count { it == ':' } == 1) {
            host = hostPart.substringBefore(':').trim().lowercase()
            port = hostPart.substringAfter(':').toIntOrNull()
        } else {
            host = hostPart.trim().lowercase().trimEnd('.')
        }

        if (inferred.isEmpty()) {
            inferred = when (port) {
                853 -> "dot"
                443 -> "doh"
                53 -> "plain"
                else -> ""
            }
        }
        // The scheme in the address decides what is really used, whatever protocol was picked.
        val transport = when {
            "://" in raw && inferred.isNotEmpty() -> inferred
            proto in setOf("doh", "dot", "dnscrypt", "plain") -> proto
            else -> inferred.ifEmpty { "unknown" }
        }
        return host to transport
    }

    fun auditDnsResolver(
        target: String,
        protocol: String = "auto",
        dnssec: Boolean = true,
        plaintextFallback: Boolean = false,
        noLog: Boolean? = null,
        qnameMinimization: Boolean = true,
        ecsEnabled: Boolean = false,
        verifyTls: Boolean = true,
    ): ResolverAuditReport {
        val cleaned = target.trim()
        require(cleaned.isNotEmpty()) { "Resolver target cannot be empty" }
        val (host, transport) = parseResolverTarget(cleaned, protocol)
        require(host.isNotEmpty()) { "Resolver host cannot be empty" }

        val entry = RESOLVER_CATALOG[host]
        val provider = entry?.provider ?: "Unknown"
        val logPolicy = when {
            noLog == true -> "none"
            noLog == false -> "logs"
            entry != null -> entry.logPolicy
            else -> "unknown"
        }

        var score = 100
        val findings = mutableListOf<String>()

        when (transport) {
            "plain" -> {
                score -= 45
                findings.add("Plaintext DNS (port 53/HTTP) exposes all queries on-path.")
            }
            "unknown" -> {
                score -= 20
                findings.add("Encrypted transport (DoH/DoT/DNSCrypt) not explicitly configured.")
            }
        }
        if (plaintextFallback) {
            score -= 25
            findings.add("Plaintext DNS fallback enabled — vulnerable to downgrade/leak.")
        }
        if (!dnssec) {
            score -= 15
            findings.add("DNSSEC validation disabled.")
        } else if (entry != null && !entry.dnssecDefault) {
            score -= 10
            findings.add("${entry.provider} endpoint lacks default DNSSEC validation.")
        }
        when (logPolicy) {
            "logs" -> {
                score -= 20
                findings.add("Resolver retains query logs or telemetry.")
            }
            "limited" -> {
                score -= 10
                findings.add("Resolver uses limited/aggregated query logging.")
            }
            "configurable" -> {
                score -= 5
                findings.add("Resolver logging is configurable — confirm logs are disabled.")
            }
            "unknown" -> {
                score -= 10
                findings.add("Unknown resolver: privacy/no-log policy cannot be verified offline.")
            }
        }
        if (transport in setOf("doh", "dot") && !verifyTls) {
            score -= 30
            findings.add("TLS certificate/hostname verification disabled — MITM risk.")
        }
        if (ecsEnabled) {
            score -= 10
            findings.add("EDNS Client Subnet (ECS) leaks client subnet prefix to authoritative servers.")
        }
        if (!qnameMinimization) {
            score -= 5
            findings.add("QNAME minimization disabled.")
        }
        if (entry != null && entry.jurisdiction == "LOCAL") {
            findings.add("Local loopback stub: verify its upstream uses encrypted no-log transport.")
        }

        val clamped = score.coerceIn(0, 100)
        val level = when {
            clamped >= 80 -> "LOW"
            clamped >= 50 -> "MEDIUM"
            else -> "HIGH"
        }
        return ResolverAuditReport(
            target = cleaned,
            host = host,
            transport = transport,
            score = clamped,
            level = level,
            provider = provider,
            logPolicy = logPolicy,
            dnssec = dnssec,
            plaintextFallback = plaintextFallback,
            verifyTls = verifyTls,
            findings = findings,
        )
    }
}
