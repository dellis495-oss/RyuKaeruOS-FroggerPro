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
        "8.8.8.8" to "https://8.8.8.8", "router.lan" to "http://router.lan", "abc.onion" to "https://abc.onion", "http://abc.onion" to "http://abc.onion",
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
    println("BrowserCoreTest OK")
}
