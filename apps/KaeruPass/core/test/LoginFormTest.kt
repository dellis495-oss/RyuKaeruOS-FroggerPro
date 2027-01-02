// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.pass.core

fun main() {
    fun f(i: Int, name: String = "", auto: String = "", secret: Boolean = false, focused: Boolean = false, domain: String? = null, email: Boolean = false, hints: List<String> = emptyList()) =
        FormField(i, hints, auto, listOf(name), secret, email, domain, if (domain == null) null else "https", focused)

    val plain = LoginForms.find(listOf(f(0, "search"), f(1, "field1", focused = true), f(2, "pw", secret = true)))!!
    check(plain.username == listOf(1) && plain.password == listOf(2)) { plain.toString() }
    check(LoginForms.find(listOf(f(0, "message", focused = true))) == null) { "ordinary text field" }
    check(LoginForms.find(listOf(f(0, "newsletter_email", email = true, focused = true))) == null) { "newsletter" }
    check(LoginForms.find(listOf(f(0, auto = "username", focused = true)))!!.username == listOf(0)) { "name on its own page" }
    check(LoginForms.find(listOf(f(0, "q", focused = true), f(1, "user"), f(2, secret = true))) == null) { "search box beside a login" }
    check(LoginForms.find(listOf(f(0, auto = "new-password", secret = true, focused = true))) == null) { "new account" }
    check(LoginForms.find(listOf(f(0, auto = "cc-csc", secret = true, focused = true))) == null) { "card number" }
    check(LoginForms.find(listOf(f(0, "totp_code", focused = true)))!!.code == listOf(0)) { "code" }
    check(LoginForms.find(listOf(f(0, "hotpink", focused = true))) == null) { "only looks like a code" }
    check(LoginForms.find(listOf(f(0, hints = listOf("password"), focused = true)))!!.password == listOf(0))
    val frames = LoginForms.find(listOf(f(0, "user", focused = true, domain = "shop.com", auto = "username"), f(1, secret = true, domain = "evil.com")))!!
    check(frames.password.isEmpty() && frames.domain == "shop.com") { "frame of another site: $frames" }

    fun e(url: String, vararg tags: String) = PassEntry(title = "t", url = url, tags = tags.toList())
    val m = EntryMatch
    check(m.site(e("https://www.example.com/login?x=1"), "example.com"))
    check(m.site(e("example.com"), "login.example.com"))
    check(!m.site(e("https://login.example.com"), "example.com"))
    check(!m.site(e("example.com"), "notexample.com"))
    check(!m.site(e("example.com"), "example.com.evil.net"))
    check(!m.site(e("https://example.com@evil.net/"), "example.com")) { "name in front of @" }
    check(!m.site(e("github.io"), "evil.github.io"))
    check(!m.site(e("com"), "example.com") && !m.site(e(""), "example.com"))
    check(m.site(e("http://192.168.1.1:8080/"), "192.168.1.1") && !m.site(e("1.1"), "192.168.1.1"))
    check(m.app(e("androidapp://com.bank"), "com.bank") && !m.app(e("androidapp://com.bank"), "com.bank.fake"))
    check(m.app(m.remember(e("https://bank.com"), "com.bank", null), "com.bank"))
    val two = m.remember(e("https://a.com"), "x", "www.b.com")
    check(m.site(two, "a.com") && m.site(two, "b.com") && m.remember(two, "x", "b.com") == two)
    check(m.remember(e(""), "x", "b.com").url == "https://b.com")
    println("login forms: ok")
}
