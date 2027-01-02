// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.net.core

private fun assertTrue(cond: Boolean, msg: String) {
    if (!cond) throw AssertionError(msg)
}

fun main() {
    val privKey = "cO+4q2d4X9p2sL5nK8mJ1hG4fD7sA0zX3cV6bN9mQ2E="
    val pubKey = "aB+4q2d4X9p2sL5nK8mJ1hG4fD7sA0zX3cV6bN9mQ2E="
    val pskKey = "dE+4q2d4X9p2sL5nK8mJ1hG4fD7sA0zX3cV6bN9mQ2E="

    // 1. WireGuard validator: fail-closed warning + zero secret leakage
    val cfgNoKs = """
        [Interface]
        PrivateKey = $privKey
        Address = 10.66.66.2/32, fd42:42:42::2/128
        DNS = 10.66.66.1

        [Peer]
        PublicKey = $pubKey
        PresharedKey = $pskKey
        AllowedIPs = 0.0.0.0/0
        Endpoint = vpn.example:51820
    """.trimIndent()
    val res1 = NetOpSec.validateWireGuardConfig(cfgNoKs)
    assertTrue(res1.valid && res1.hasPrivateKey && res1.privateKeyValid, "valid structure")
    assertTrue(res1.peers[0].hasPresharedKey && res1.peers[0].presharedKeyValid, "psk flags")
    assertTrue(!res1.hasKillswitchHook && res1.risk == OpSecRisk.HIGH, "missing killswitch must be HIGH risk")
    assertTrue(res1.issues.any { "IPv6 leak" in it }, "IPv6 leak warning")
    assertTrue(res1.issues.any { "FAIL-CLOSED WARNING" in it }, "fail-closed warning")
    assertTrue(privKey !in res1.toString() && pskKey !in res1.toString(), "must NEVER leak keys in result")

    val cfgHardened = """
        [Interface]
        PrivateKey = $privKey
        Address = 10.66.66.2/32
        DNS = 10.66.66.1
        PostUp = iptables -I OUTPUT ! -o %i -j REJECT

        [Peer]
        PublicKey = $pubKey
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = [2001:db8::1]:51820
    """.trimIndent()
    val res2 = NetOpSec.validateWireGuardConfig(cfgHardened)
    assertTrue(res2.valid && res2.hasKillswitchHook && res2.risk == OpSecRisk.SAFE, "hardened config should be SAFE: ${res2.issues}")
    assertTrue(privKey !in res2.toString(), "must NEVER leak private key")

    val badCfg = "[Interface]\nPrivateKey = SUPER-SECRET-BAD\n[Peer]\nPublicKey = BAD\nAllowedIPs = 999.0.0.0/1"
    val res3 = NetOpSec.validateWireGuardConfig(badCfg)
    assertTrue(!res3.valid && res3.risk == OpSecRisk.HIGH, "bad config must fail")
    assertTrue("SUPER-SECRET-BAD" !in res3.toString(), "bad secret must be redacted")

    // 2. Killswitch rules generator (both backends, all 4 profiles)
    for (p in OpSecProfileKey.entries) {
        val nft = NetOpSec.generateKillswitchRules(p, backend = "nftables", wgInterface = "wg0", torUid = 110)
        assertTrue("table inet kaeru_killswitch" in nft, "nft header for $p")
        val ipt = NetOpSec.generateKillswitchRules(p, backend = "iptables", wgInterface = "wg0", torUid = 110)
        assertTrue("iptables -w" in ipt, "iptables header for $p")
    }
    assertTrue("meta skuid 110 accept" in NetOpSec.generateKillswitchRules(OpSecProfileKey.TOR_STRICT, "nftables", torUid = 110), "tor uid rule")
    assertTrue("airgap loopback only" in NetOpSec.generateKillswitchRules(OpSecProfileKey.AIRGAP_HARDENED, "nftables"), "airgap rule")
    assertTrue(runCatching { NetOpSec.generateKillswitchRules(OpSecProfileKey.STEALTH, wgInterface = "wg0;reboot") }.isFailure, "reject shell injection")
    assertTrue(runCatching { NetOpSec.generateKillswitchRules(OpSecProfileKey.STEALTH, wgInterface = "-j") }.isFailure, "reject leading dash flag")

    val stealthNft = NetOpSec.generateKillswitchRules(OpSecProfileKey.STEALTH, "nftables", wgInterface = "wg0").substringAfter("chain output")
    assertTrue(stealthNft.indexOf("oifname \"wg0\" accept") in 0 until stealthNft.indexOf("udp dport 53"), "DNS inside the tunnel must work")
    assertTrue("meta mark & 0x20000 == 0x20000 accept" in stealthNft, "WireGuard's own packets must get out")
    assertTrue("established" !in stealthNft, "old connections must not keep leaking")
    val stealthIpt = NetOpSec.generateKillswitchRules(OpSecProfileKey.STEALTH, "iptables", wgInterface = "wg0")
    assertTrue("iptables -w -A KAERU_KS_IN -m conntrack --ctstate ESTABLISHED,RELATED -j RETURN" in stealthIpt, "replies must come in")
    assertTrue("-F OUTPUT" !in stealthIpt && "-P " !in stealthIpt, "Android's own firewall rules must stay")
    System.getenv("KS_DUMP")?.let { dir ->
        for (p in OpSecProfileKey.entries) for (b in listOf("nftables", "iptables")) for (wg in listOf(null, "wg0")) {
            java.io.File(dir, "kt-${p.key}-$b-${wg ?: "none"}").writeText(NetOpSec.generateKillswitchRules(p, b, wgInterface = wg, torUid = 0))
        }
    }

    // 3. Killswitch status
    assertTrue(NetOpSec.evaluateKillswitchStatus(OpSecProfileKey.NORMAL, false, false).state == KillswitchState.NOT_REQUIRED, "normal ks")
    assertTrue(NetOpSec.evaluateKillswitchStatus(OpSecProfileKey.TOR_STRICT, false, false).state == KillswitchState.INACTIVE, "inactive ks")
    assertTrue(NetOpSec.evaluateKillswitchStatus(OpSecProfileKey.TOR_STRICT, true, false).state == KillswitchState.PARTIAL, "partial ks")
    assertTrue(NetOpSec.evaluateKillswitchStatus(OpSecProfileKey.TOR_STRICT, true, true).state == KillswitchState.ACTIVE, "active ks")

    // 4. Rogue-AP / captive-portal scorer & profile audit
    val cleanAp = NetOpSec.scoreApRisk("HomeLab", "aa:bb:cc:dd:ee:01", "WPA3", knownBssids = listOf("aa:bb:cc:dd:ee:01"))
    assertTrue(cleanAp.level == "LOW" && cleanAp.score == 0, "clean AP")
    val evilAp = NetOpSec.scoreApRisk(
        ssid = "Free Airport WiFi",
        bssid = "de:ad:be:ef:00:01",
        encryption = "OPEN",
        knownBssids = listOf("aa:bb:cc:dd:ee:01"),
        knownEncryption = "WPA2",
        captiveHttpStatus = 302,
        dnsAnswers = listOf("192.168.1.1"),
        gatewayIp = "192.168.1.1",
    )
    assertTrue(evilAp.level == "HIGH" && evilAp.score == 100, "evil AP score=${evilAp.score}")

    val sampleFlows = listOf(
        NetFlow("tcp", "192.168.1.2", 40000, "1.1.1.1", 443, "ESTABLISHED", 1000, 1L, "app", EndpointClass.WAN, "public"),
    )
    val audit = NetOpSec.auditProfile(OpSecProfileKey.AIRGAP_HARDENED, sampleFlows, outputDrop = false, inputDrop = false, radiosActive = listOf("wifi"))
    assertTrue(audit.status == "FAIL" && audit.score < 50, "airgap audit fail expected")

    // 5. Offline DoH/DoT Resolver Privacy Auditor (parity with Python kaeru_net_core.audit_dns_resolver)
    val quad9 = NetOpSec.auditDnsResolver("https://dns.quad9.net/dns-query")
    assertTrue(quad9.transport == "doh" && quad9.provider == "Quad9" && quad9.score == 100 && quad9.level == "LOW", "quad9 DoH=${quad9.score}")

    val mullvad = NetOpSec.auditDnsResolver("tls://dns.mullvad.net:853")
    assertTrue(mullvad.transport == "dot" && mullvad.provider == "Mullvad DNS" && mullvad.score == 100 && mullvad.level == "LOW", "mullvad DoT")

    val cf = NetOpSec.auditDnsResolver("1.1.1.1:853")
    assertTrue(cf.transport == "dot" && cf.provider == "Cloudflare" && cf.score == 90 && cf.level == "LOW", "cf DoT=${cf.score}")

    val badGoogle = NetOpSec.auditDnsResolver("8.8.8.8:53", dnssec = false, plaintextFallback = true)
    assertTrue(badGoogle.transport == "plain" && badGoogle.score == 0 && badGoogle.level == "HIGH", "bad google=${badGoogle.score}")

    val noTlsVerify = NetOpSec.auditDnsResolver("https://dns.quad9.net/dns-query", verifyTls = false, ecsEnabled = true, qnameMinimization = false)
    assertTrue(noTlsVerify.score == 55 && noTlsVerify.level == "MEDIUM", "noTlsVerify=${noTlsVerify.score}")

    assertTrue(runCatching { NetOpSec.auditDnsResolver("   ") }.isFailure, "empty resolver must fail")

    println("NetOpSecTest: all checks passed")
}
