// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser.core

fun main() {
    fun open(i: String) = Address.fromInput(i, Search.DUCKDUCKGO)
    val s = "https://duckduckgo.com/?q="
    val cases = mapOf(
        "example.com" to "https://example.com", " example.com/a?b=c " to "https://example.com/a?b=c",
        "http://example.com/x" to "https://example.com/x", "http://example.com:80/x" to "https://example.com/x",
        "http://example.com:8080/x" to "http://example.com:8080/x", "HTTPS://Example.com" to "HTTPS://Example.com",
        "192.168.0.1" to "http://192.168.0.1", "192.168.0.1:8443/a" to "http://192.168.0.1:8443/a", "localhost:8080" to "http://localhost:8080",
        "8.8.8.8" to "https://8.8.8.8", "router.lan" to "http://router.lan", "abc.onion" to "http://abc.onion", "https://abc.onion" to "https://abc.onion", "abc.onion.evil.com" to "https://abc.onion.evil.com", "http://abc.onion" to "http://abc.onion",
        "two words" to s + "two+words", "word" to s + "word", "1.5" to s + "1.5", "what is 3.14?" to s + "what+is+3.14%3F",
        "javascript:alert(1)" to s + "javascript%3Aalert%281%29", "file:///data/x" to s + "file%3A%2F%2F%2Fdata%2Fx", "c++" to s + "c%2B%2B", "" to null,
    )
    for ((i, want) in cases) check(open(i) == want) { "'$i': ${open(i)}" }
    check(Address.host("https://user:pw@Evil.com:444/x@good.com") == "evil.com")
    check(Address.host("https://[::1]:80/") == "[::1]" && Address.host("about:blank") == null)
    check(Address.host("https://[::1/a") == null)
    for (h in listOf(
        "10.0.0.1", "172.16.0.1", "172.31.9.9", "169.254.1.1", "nas.local",
        "0.0.0.0", "[::]", "[0:0:0:0:0:0:0:1]", "[::ffff:127.0.0.1]", "[::ffff:7f00:1]",
        "[::ffff:192.168.1.1]", "[fe90::1]", "[fd12::1]", "[fc00::1]",
    )) check(Address.isLocal(h)) { h }
    for (h in listOf("172.32.0.1", "11.0.0.1", "10.0.0.1.evil.com", "locals.com", "[::ffff:8.8.8.8]", "[fec0::1]")) {
        check(!Address.isLocal(h)) { h }
    }
    for (h in listOf("localhost", "a.localhost", "127.0.0.1", "127.9.9.9", "[::1]")) check(Address.isThisPhone(h)) { h }
    for (h in listOf("192.168.0.1", "127.0.0.1.evil.com", "nas.local")) check(!Address.isThisPhone(h)) { h }
    check(Address.upgrade("http://example.com/item:80/view") == "https://example.com/item:80/view")
    check(Address.upgrade("http://user:80@example.com/a") == "https://user:80@example.com/a")
    check(Address.safeDownloadName("../a/b\u0000.pdf") == "_a_b_.pdf")
    check(Address.safeDownloadName("  ../../  ") == "download")
    check(Address.withoutTracking("https://a.b/?utm_source=x&id=5&fbclid=z#top") == "https://a.b/?id=5#top")
    check(Address.withoutTracking("https://a.b/?fbclid=z") == "https://a.b/")
    check(Address.withoutTracking("https://a.b/#x?utm_a=1") == "https://a.b/#x?utm_a=1".let { Address.withoutTracking(it) })
    val same = "https://a.b/?q=%20x&y"
    check(Address.withoutTracking(same) === same)

    fun data(u: String) = DataUrl.bytes(u)?.toString(Charsets.UTF_8)
    check(data("data:text/plain;base64,aGVsbG8=") == "hello" && data("DATA:;BASE64,aGVsbG8") == "hello")
    check(data("data:text/csv;charset=utf-8,a%2Cb%0A1,2") == "a,b\n1,2" && data("data:,h\u00e9\uD83D\uDE00#x") == "h\u00e9\uD83D\uDE00")
    check(data("data:text/plain;base64,aGVs%0A bG8%3D") == "hello" && data("data:,") == "")
    check(DataUrl.bytes("data:;base64,%FF%00") == null && DataUrl.bytes("data:;base64,a\u00e9==") == null)
    check(DataUrl.bytes("data:text/plain") == null && DataUrl.bytes("data:,%4") == null && DataUrl.bytes("https://a.b/,x") == null)

    val b = Blocker(sequenceOf("# note", "tracker.com", "", "ads.site.com # x"))
    check(b.size == 2 && b.blocks("a.tracker.com", "news.com") && b.blocks("tracker.com", null))
    check(b.blocks("TRACKER.COM.", "NEWS.COM"))
    check(!b.blocks("tracker.com", "www.tracker.com") && !b.blocks("site.com", "news.com") && b.blocks("ads.site.com", "site.com"))
    check(!b.blocks("nottracker.com", "news.com"))
    val fp = "A".repeat(40)
    val cert = "b".repeat(70)
    val o4 = "obfs4 192.0.2.7:443 $fp cert=$cert iat-mode=0"
    check(Torrc.bridges("") == emptyList<String>() && Torrc.bridges(" \n\n") == emptyList<String>())
    check(Torrc.bridges("  Bridge $o4 \r\n\n192.0.2.8:9001 $fp\n[2001:db8::1]:443") == listOf(o4, "192.0.2.8:9001 $fp", "[2001:db8::1]:443"))
    for (bad in listOf("hello", "snowflake 192.0.2.3:80 $fp", "192.0.2.8", "192.0.2.8:99999", "300.1.1.1:443", "$o4\nhello", "obfs4 192.0.2.7:443 $fp",
        "$o4\u000bControlPort 9051", "$o4 \"", "$o4 #x", "obfs4 192.0.2.7:443 $fp cert=$cert iat-mode=9"))
        check(Torrc.bridges(bad) == null) { bad }
    val plain = Torrc.write("/data/x/e", emptyList(), null)
    check("SocksPort auto IsolateClientAddr IsolateDestAddr\n" in plain && "ControlSocket \"/data/x/e/c\"\n" in plain && "ClientOnly 1\n" in plain)
    check("Bridge" !in plain && "ControlPort" !in plain && "9050" !in plain)
    val bridged = Torrc.write("/data/x/e", listOf(o4), "/lib/libobfs4.so")
    check("UseBridges 1\n" in bridged && "Bridge $o4\n" in bridged && "ClientTransportPlugin obfs4 exec /lib/libobfs4.so\n" in bridged)
    check(runCatching { Torrc.write("/data/\"x", emptyList(), null) }.isFailure && runCatching { Torrc.write("/d", listOf(o4), null) }.isFailure)
    check(Torrc.progress("Jan 01 12:00:00.000 [notice] Bootstrapped 45% (requesting_descriptors): Asking") == 45 && Torrc.progress("Bootstrapped x%") == null)
    check(Torrc.port("250-net/listeners/socks=\"127.0.0.1:41235\"") == 41235 && Torrc.port("250-net/listeners/socks=\"\"") == null)
    check(Torrc.port("250-net/listeners/socks=\"10.0.0.1:41235\"") == null && Torrc.port("250 OK") == null)
    val hidden = "candidate:1 1 tcp 1518280447 1b9d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed.local 9 typ host tcptype active generation 0"
    check(!Torrc.showsAddress("") && !Torrc.showsAddress("$hidden\n$hidden\n"))
    for (c in listOf("candidate:1 1 udp 2122260223 192.168.1.7 50000 typ host", "$hidden\ncandidate:1 1 udp 1 203.0.113.9 50000 typ srflx raddr 0.0.0.0 rport 0",
        "candidate:1 1 tcp 1 2001:db8::1 9 typ host", "candidate:1 1 udp 1 a.local 1 typ relay raddr 192.168.1.7 rport 1", "candidate:garbage"))
        check(Torrc.showsAddress(c)) { c }
    println("BrowserCoreTest OK")
}
