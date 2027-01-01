// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Autofill without Android: which fields of a screen are a login, and which entries belong to it.
package org.froggerpro.pass.core

/** A text field as the screen describes it. [hints] are Android's autofill hints, [auto] is HTML's autocomplete. */
data class FormField(
    val index: Int,
    val hints: List<String> = emptyList(),
    val auto: String = "",
    val names: List<String> = emptyList(),
    val secret: Boolean = false,
    val email: Boolean = false,
    val domain: String? = null,
    val scheme: String? = null,
    val focused: Boolean = false,
)

data class LoginForm(val username: List<Int>, val password: List<Int>, val code: List<Int>, val domain: String?, val scheme: String?) {
    val all get() = username + password + code
}

object LoginForms {
    private enum class Kind { USER, MAYBE_USER, PASSWORD, CODE, OTHER }

    /** Null when the screen is not a login, so that ordinary text fields are left alone. */
    fun find(fields: List<FormField>): LoginForm? {
        val anchor = fields.firstOrNull { it.focused } ?: fields.firstOrNull { kind(it) == Kind.PASSWORD } ?: return null
        // A page can hold frames of other sites; those must not get this site's password.
        val near = fields.filter { it.domain == anchor.domain && it.scheme == anchor.scheme }
        val kinds = near.map { it to kind(it) }
        fun of(k: Kind) = kinds.filter { it.second == k }.map { it.first.index }
        val password = of(Kind.PASSWORD)
        val code = of(Kind.CODE)
        var user = of(Kind.USER)
        if (user.isEmpty() && password.isNotEmpty()) {
            val first = kinds.indexOfFirst { it.second == Kind.PASSWORD }
            val before = kinds.take(first)
            val pick = before.lastOrNull { it.second == Kind.MAYBE_USER } ?: before.lastOrNull { it.second == Kind.OTHER && it.first.auto.isEmpty() }
            user = listOfNotNull(pick?.first?.index)
        }
        if (user.isEmpty() && password.isEmpty() && code.isEmpty()) return null
        return LoginForm(user, password, code, anchor.domain, anchor.scheme).takeIf { anchor.index in it.all }
    }

    private fun kind(f: FormField): Kind {
        val hints = f.hints.map { it.lowercase() }
        val auto = f.auto.lowercase().split(' ').filter { it.isNotEmpty() }
        val names = f.names.map { it.lowercase() }
        fun named(vararg words: String) = names.any { n -> words.any { it in n } }
        return when {
            "new-password" in auto || "newpassword" in hints -> Kind.OTHER // for a new account the old password is wrong
            auto.any { it.startsWith("cc-") } || hints.any { it.startsWith("creditcard") } -> Kind.OTHER
            "one-time-code" in auto || hints.any { it == "2faappotpcode" || it == "smsotpcode" } || names.any { CODE.containsMatchIn(it) } -> Kind.CODE
            "current-password" in auto || "password" in hints || f.secret -> Kind.PASSWORD
            "username" in auto || "username" in hints -> Kind.USER
            named("search", "query") -> Kind.OTHER
            named("username", "user_name", "userid", "user_id", "login") -> Kind.USER
            f.email || "email" in auto || "emailaddress" in hints || named("user", "email", "e-mail", "account") -> Kind.MAYBE_USER
            else -> Kind.OTHER
        }
    }

    private val CODE = Regex("(^|[^a-z])(t?otp|2fa|mfa|one.?time.?code|auth.?code)([^a-z]|$)")
}

object EntryMatch {
    fun host(url: String): String {
        val rest = url.trim().substringAfter("://", url.trim())
        val host = rest.takeWhile { it !in "/?#" }.substringAfterLast('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
        return host.lowercase().trimEnd('.').removePrefix("www.")
    }

    /** Example.com also fits login.example.com, but never the other way round and never a name that only ends the same. */
    fun site(entry: PassEntry, domain: String): Boolean {
        val want = host(domain)
        if (want.isEmpty()) return false
        val saved = entry.tags.filter { it.startsWith("site:") }.map { host(it.substring(5)) } + host(entry.url)
        return saved.any { it == want || ('.' in it && !it.all { c -> c.isDigit() || c == '.' } && want.endsWith(".$it") && it !in SHARED) }
    }

    fun app(entry: PassEntry, pkg: String): Boolean = "app:$pkg" in entry.tags || entry.url.trim().trimEnd('/') == "androidapp://$pkg"

    /** Lets the entry be suggested next time. */
    fun remember(entry: PassEntry, pkg: String, domain: String?): PassEntry = when {
        domain == null -> if (app(entry, pkg)) entry else entry.copy(tags = entry.tags + "app:$pkg")
        site(entry, domain) -> entry
        entry.url.isBlank() -> entry.copy(url = "https://${host(domain)}")
        else -> entry.copy(tags = entry.tags + "site:${host(domain)}")
    }

    /** Anyone can get a name below these, so a saved one only fits itself. */
    private val SHARED = setOf(
        "co.uk", "org.uk", "ac.uk", "com.au", "net.au", "co.nz", "co.jp", "com.br", "com.mx", "co.in", "co.za", "com.tr", "com.cn", "com.sg",
        "github.io", "gitlab.io", "pages.dev", "workers.dev", "web.app", "firebaseapp.com", "netlify.app", "vercel.app", "herokuapp.com",
        "blogspot.com", "azurewebsites.net", "cloudfront.net", "amazonaws.com", "duckdns.org", "ngrok.io", "ngrok-free.app", "onrender.com",
        "myshopify.com", "wordpress.com", "weebly.com", "wixsite.com", "glitch.me", "repl.co", "fly.dev", "surge.sh",
    )
}
