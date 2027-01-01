// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil.core

private fun same(want: Any?, got: Any?) = check(want == got) { "wanted $want, got $got" }

fun main() {
    same("""{"cmd":"mode","mode":"tor"}""", Command.mode(Mode.TOR, "secret", mapOf("a" to "b")))
    same("""{"cmd":"mode","mode":"both","wg":"[Interface]\u000aX=\"\\","resolved":{"h:1":"1.2.3.4:1"}}""",
        Command.mode(Mode.BOTH, "[Interface]\nX=\"\\", mapOf("h:1" to "1.2.3.4:1")))
    check('\n' !in Command.quote("a\nb\r\u2028"))

    val home = Server(listOf("10.77.0.2/32", "fd77::2/128"), listOf("10.77.0.1", "fd77::1"), listOf("h:1"), true, true)
    same(null, home.problem)
    same(Tunnel(listOf("10.77.0.2" to 32, "fd77::2" to 128), listOf("10.77.0.1", "fd77::1"), true), Tunnel.of(home))
    // A server that does not carry IPv6: Android has to block it, so nothing of it may be in the tunnel.
    same(Tunnel(listOf("10.77.0.2" to 32), listOf("10.77.0.1"), false), Tunnel.of(home.copy(allV6 = false)))
    same(false, Tunnel.of(null).v6)
    check(home.copy(allV4 = false).problem != null)
    check(home.copy(dns = emptyList()).problem != null)
    check(home.copy(addresses = listOf("fd77::2/128")).problem != null)

    same("home.example" to 51820, Endpoint.split("home.example:51820"))
    same("2001:db8::1" to 5, Endpoint.split("[2001:db8::1]:5"))
    same("home.example", Endpoint.hostOf("home.example:51820"))
    same("bad-endpoint", Endpoint.hostOf("bad-endpoint"))
    check(runCatching { Endpoint.split("home.example") }.isFailure)
    check(runCatching { Endpoint.split("home.example:0") }.isFailure)
    check(runCatching { Endpoint.split("home.example:70000") }.isFailure)
    for (h in listOf("192.168.1.102", "10.0.0.1", "172.31.1.1", "169.254.1.1", "100.64.0.1", "fe80::1%wlan0", "fd77::1", "server.local", "Pi.LAN."))
        check(Endpoint.isHome(h)) { h }
    for (h in listOf("8.8.8.8", "172.32.1.1", "192.169.1.1", "100.128.0.1", "2001:db8::1", "home.example", "fd.example", "local"))
        check(!Endpoint.isHome(h)) { h }
    same("[fe80::1]:5", Endpoint.join("fe80::1%wlan0", 5))
    same("1.2.3.4:5", Endpoint.join("1.2.3.4", 5))

    same("Connecting to Tor, 45%", Status(Mode.BOTH, Stage.CONNECTING, 45).headline)
    same(true, Status(Mode.TOR, Stage.RETRYING).blocking)
    same(false, Status(Mode.TOR, Stage.ON).blocking)
    same(false, Status().blocking)
    same(false, Status(Mode.TOR, Stage.EXPOSED).blocking)
    same("Not protected", Status(Mode.TOR, Stage.EXPOSED).headline)
    same(null, Mode.of("x")); same(Mode.BOTH, Mode.of("both"))
    same("999 B", amount(999)); same("1.5 MB", amount(1_500_000))
    println("VeilCoreTest OK")
}
