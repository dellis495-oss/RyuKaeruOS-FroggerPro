// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Selectable OSINT sources, providers, record profiles, platform catalogs, and dork engines.
package org.froggerpro.osint

import java.net.URLEncoder
import java.util.Locale

/** Selectable DNS-over-HTTPS JSON resolvers (all support GET application/dns-json). */
enum class DohProvider(
    val id: String,
    val label: String,
    val subtitle: String,
    val endpoint: String,
) {
    QUAD9(
        id = "quad9",
        label = "Quad9",
        subtitle = "Filtered · privacy-first",
        endpoint = "https://dns.quad9.net:5053/dns-query",
    ),
    QUAD9_UNFILTERED(
        id = "quad9_raw",
        label = "Quad9 Raw",
        subtitle = "Unfiltered (dns10) · resolves threat domains",
        endpoint = "https://dns10.quad9.net:5053/dns-query",
    ),
    CLOUDFLARE(
        id = "cloudflare",
        label = "Cloudflare",
        subtitle = "1.1.1.1 · unfiltered",
        endpoint = "https://cloudflare-dns.com/dns-query",
    ),
    CLOUDFLARE_SEC(
        id = "cloudflare_sec",
        label = "CF Security",
        subtitle = "1.1.1.2 · malware filter",
        endpoint = "https://security.cloudflare-dns.com/dns-query",
    ),
    GOOGLE(
        id = "google",
        label = "Google",
        subtitle = "8.8.8.8 · JSON resolve",
        endpoint = "https://dns.google/resolve",
    );

    fun queryUrl(name: String, type: String): String {
        val enc = URLEncoder.encode(name, "UTF-8")
        val encType = URLEncoder.encode(type, "UTF-8")
        return "$endpoint?name=$enc&type=$encType"
    }

    companion object {
        fun fromId(id: String?): DohProvider = values().firstOrNull { it.id == id } ?: QUAD9
    }
}

/** Selectable DNS query depth profiles. */
enum class DnsProfile(
    val id: String,
    val label: String,
    val recordTypes: List<String>,
    val includeMailExtras: Boolean,
    val includeDkimProbe: Boolean,
    val includeTlsa: Boolean,
) {
    STANDARD(
        id = "standard",
        label = "Standard",
        recordTypes = listOf("A", "AAAA", "MX", "NS", "TXT", "CNAME", "SOA", "CAA"),
        includeMailExtras = false,
        includeDkimProbe = false,
        includeTlsa = false,
    ),
    MAIL_AUTH(
        id = "mail",
        label = "Mail & Auth",
        recordTypes = listOf("A", "AAAA", "MX", "NS", "TXT", "CAA"),
        includeMailExtras = true,
        includeDkimProbe = true,
        includeTlsa = false,
    ),
    DNSSEC_TLS(
        id = "dnssec",
        label = "DNSSEC & TLS",
        recordTypes = listOf("A", "AAAA", "NS", "SOA", "CAA", "DS", "DNSKEY", "HTTPS", "SRV"),
        includeMailExtras = false,
        includeDkimProbe = false,
        includeTlsa = true,
    ),
    FULL(
        id = "full",
        label = "Deep Full",
        recordTypes = listOf("A", "AAAA", "MX", "NS", "TXT", "CNAME", "SOA", "CAA", "SRV", "DS", "DNSKEY", "HTTPS"),
        includeMailExtras = true,
        includeDkimProbe = true,
        includeTlsa = true,
    );

    companion object {
        val COMMON_DKIM_SELECTORS = listOf("google", "selector1", "selector2", "default", "k1", "s1", "mail", "dkim")
        fun fromId(id: String?): DnsProfile = values().firstOrNull { it.id == id } ?: STANDARD
    }
}

/** Selectable RDAP bootstrap / RIR endpoints. */
enum class RdapServer(val id: String, val label: String, val baseUrl: String) {
    AUTO("auto", "Auto (rdap.org)", "https://rdap.org"),
    ARIN("arin", "ARIN", "https://rdap.arin.net/registry"),
    RIPE("ripe", "RIPE NCC", "https://rdap.db.ripe.net"),
    APNIC("apnic", "APNIC", "https://rdap.apnic.net"),
    LACNIC("lacnic", "LACNIC", "https://rdap.lacnic.net/rdap"),
    AFRINIC("afrinic", "AFRINIC", "https://rdap.afrinic.net/rdap"),
    VERISIGN("verisign", "Verisign (.com/.net)", "https://rdap.verisign.com/com/v1");

    fun endpointFor(target: String): String {
        val clean = target.trim()
        val asn = parseAsn(clean)
        if (asn != null) {
            return "$baseUrl/autnum/$asn"
        }
        val enc = URLEncoder.encode(clean, "UTF-8")
        return if (OsintEngine.isIpAddress(clean)) "$baseUrl/ip/$enc" else "$baseUrl/domain/$enc"
    }

    companion object {
        fun fromId(id: String?): RdapServer = values().firstOrNull { it.id == id } ?: AUTO
    }
}

/** Selectable passive subdomain / host discovery sources. */
enum class SubdomainSource(val id: String, val label: String, val description: String) {
    CRT_SH("crt_sh", "crt.sh CT", "Certificate Transparency logs"),
    HACKERTARGET("hackertarget", "HackerTarget", "Passive hostsearch DNS dataset"),
    WAYBACK_CDX("wayback", "Wayback CDX", "Archived historical hostnames"),
    URLSCAN("urlscan", "URLScan.io", "Indexed passive scan hosts");

    companion object {
        val DEFAULT_IDS = setOf(CRT_SH.id, HACKERTARGET.id, URLSCAN.id)
        fun fromIds(ids: Set<String>): Set<SubdomainSource> =
            values().filterTo(linkedSetOf()) { it.id in ids }.ifEmpty { linkedSetOf(CRT_SH) }
    }
}

/** Selectable IP / BGP / ASN enrichment sources. */
enum class IpIntelSource(val id: String, val label: String, val description: String) {
    INTERNETDB("internetdb", "Shodan InternetDB", "Open ports, CPEs, tags & CVEs (IPv4)"),
    RIPESTAT_NET("ripestat_net", "RIPEstat BGP", "Origin ASN, prefix & RPKI validity"),
    RIPESTAT_GEO("ripestat_geo", "RIPEstat Geo", "MaxMind GeoLite country & city"),
    RIPESTAT_ABUSE("ripestat_abuse", "RIPEstat Abuse", "Authoritative abuse contact"),
    PEERINGDB("peeringdb", "PeeringDB", "ASN org, traffic, policy & IRR as-set");

    companion object {
        val DEFAULT_IDS = setOf(INTERNETDB.id, RIPESTAT_NET.id, RIPESTAT_GEO.id, RIPESTAT_ABUSE.id)
        fun fromIds(ids: Set<String>): Set<IpIntelSource> =
            values().filterTo(linkedSetOf()) { it.id in ids }.ifEmpty { linkedSetOf(INTERNETDB, RIPESTAT_NET) }
    }
}

/** Selectable passive web surface probes (text-only, zero JS execution). */
enum class WebProbe(val id: String, val label: String, val path: String) {
    ROBOTS_TXT("robots", "robots.txt", "/robots.txt"),
    SECURITY_TXT("security_txt", "security.txt", "/.well-known/security.txt"),
    MTA_STS("mta_sts", "mta-sts.txt", "/.well-known/mta-sts.txt"),
    SITEMAP_XML("sitemap", "sitemap.xml", "/sitemap.xml"),
    PAGE_META("page_meta", "HTML Meta / Stack", "/");

    companion object {
        val DEFAULT_IDS = setOf(ROBOTS_TXT.id, SECURITY_TXT.id, PAGE_META.id)
        fun fromIds(ids: Set<String>): Set<WebProbe> =
            values().filterTo(linkedSetOf()) { it.id in ids }.ifEmpty { linkedSetOf(ROBOTS_TXT, SECURITY_TXT) }
    }
}

/** Selectable modules included when tapping "Full Passive" in Infra. */
enum class InfraPipelineModule(val id: String, val label: String) {
    DNS("dns", "DoH DNS"),
    RDAP("rdap", "RDAP / WHOIS"),
    IP_BGP("ip_bgp", "BGP / Ports"),
    SUBDOMAINS("subdomains", "Subdomains"),
    HTTP_TLS("http", "HTTP / TLS"),
    WEB_SURFACE("surface", "Web Surface"),
    WAYBACK("wayback", "Wayback");

    companion object {
        val DEFAULT_IDS = setOf(DNS.id, RDAP.id, IP_BGP.id, SUBDOMAINS.id, HTTP_TLS.id)
    }
}

/** Username platform categories for Identity tab source selection. */
enum class PlatformCategory(val id: String, val label: String) {
    MAINSTREAM_SOCIAL("mainstream", "Social Media"),
    SOCIAL("social", "Fediverse & Forums"),
    DEV("dev", "Code & Dev"),
    KNOWLEDGE_SEC("knowledge", "Wiki, Sec & Gaming");

    companion object {
        val DEFAULT_IDS = values().map { it.id }.toSet()
    }
}

/** Direct social media profile + search-engine dork pivot entry. */
data class SocialPivot(
    val name: String,
    val siteDomain: String,
    val profileUrlTemplate: String,
    val dorkTemplate: String,
) {
    fun profileUrl(rawHandle: String): String {
        val clean = rawHandle.trim().removePrefix("@")
        val enc = URLEncoder.encode(clean, "UTF-8")
        return profileUrlTemplate.replace("%s", enc)
    }

    fun dorkQuery(rawHandle: String): String {
        val clean = rawHandle.trim().removePrefix("@")
        return dorkTemplate.replace("%s", clean)
    }
}

/** Major social media networks for 1-tap direct profile inspection & search-engine dork verification. */
val SOCIAL_PIVOTS: List<SocialPivot> = listOf(
    SocialPivot("X (Twitter)", "x.com", "https://x.com/%s", "(site:x.com OR site:twitter.com) \"%s\""),
    SocialPivot("Instagram", "instagram.com", "https://www.instagram.com/%s/", "site:instagram.com \"%s\""),
    SocialPivot("TikTok", "tiktok.com", "https://www.tiktok.com/@%s", "site:tiktok.com \"@%s\" OR site:tiktok.com \"%s\""),
    SocialPivot("YouTube", "youtube.com", "https://www.youtube.com/@%s", "site:youtube.com \"@%s\" OR site:youtube.com \"%s\""),
    SocialPivot("Facebook", "facebook.com", "https://www.facebook.com/%s", "site:facebook.com \"%s\""),
    SocialPivot("LinkedIn", "linkedin.com", "https://www.linkedin.com/in/%s", "site:linkedin.com/in \"%s\""),
    SocialPivot("Threads", "threads.net", "https://www.threads.net/@%s", "site:threads.net \"@%s\""),
    SocialPivot("Snapchat", "snapchat.com", "https://www.snapchat.com/add/%s", "site:snapchat.com/add \"%s\""),
    SocialPivot("Telegram", "t.me", "https://t.me/%s", "site:t.me \"%s\""),
    SocialPivot("Twitch", "twitch.tv", "https://www.twitch.tv/%s", "site:twitch.tv \"%s\""),
    SocialPivot("Kick", "kick.com", "https://kick.com/%s", "site:kick.com \"%s\""),
    SocialPivot("Reddit", "reddit.com", "https://www.reddit.com/user/%s", "site:reddit.com/user \"%s\""),
    SocialPivot("Pinterest", "pinterest.com", "https://www.pinterest.com/%s/", "site:pinterest.com \"%s\""),
    SocialPivot("Tumblr", "tumblr.com", "https://www.tumblr.com/%s", "site:tumblr.com \"%s\""),
    SocialPivot("Medium", "medium.com", "https://medium.com/@%s", "site:medium.com \"@%s\""),
    SocialPivot("Substack", "substack.com", "https://substack.com/@%s", "site:substack.com \"%s\""),
    SocialPivot("Linktree", "linktr.ee", "https://linktr.ee/%s", "site:linktr.ee \"%s\""),
    SocialPivot("Patreon", "patreon.com", "https://www.patreon.com/%s", "site:patreon.com \"%s\""),
    SocialPivot("SoundCloud", "soundcloud.com", "https://soundcloud.com/%s", "site:soundcloud.com \"%s\""),
    SocialPivot("Vimeo", "vimeo.com", "https://vimeo.com/%s", "site:vimeo.com \"%s\""),
    SocialPivot("Rumble", "rumble.com", "https://rumble.com/user/%s", "site:rumble.com \"%s\""),
    SocialPivot("Bluesky", "bsky.app", "https://bsky.app/profile/%s", "site:bsky.app \"%s\""),
    SocialPivot("Steam", "steamcommunity.com", "https://steamcommunity.com/id/%s", "site:steamcommunity.com \"%s\""),
)

/** Builds a platform-scoped search dork query for a given platform name & handle. */
fun socialDorkQueryFor(platformName: String, rawHandle: String): String? {
    val clean = rawHandle.trim().removePrefix("@")
    if (clean.isBlank()) return null
    val match = SOCIAL_PIVOTS.firstOrNull { it.name.equals(platformName, ignoreCase = true) }
    if (match != null) return match.dorkQuery(clean)
    val pf = OsintEngine.PLATFORMS.firstOrNull { it.name.equals(platformName, ignoreCase = true) } ?: return null
    val host = OsintEngine.extractHost(pf.profileUrl.format(clean)).removePrefix("www.")
    return if (host.isNotBlank()) "site:$host \"$clean\"" else null
}

/** Selectable Email OSINT sources. */
enum class EmailSource(val id: String, val label: String, val description: String) {
    DNS_AUTH("dns_auth", "DNS Auth", "MX, SPF, DMARC, MTA-STS, BIMI & DKIM"),
    GRAVATAR("gravatar", "Gravatar Profile", "Avatar + public JSON profile & links"),
    OPENPGP("openpgp", "OpenPGP Keys", "keys.openpgp.org public key presence"),
    UBUNTU_PGP("ubuntu_pgp", "Ubuntu Keyserver", "PGP fingerprints, UIDs & alt emails"),
    GITHUB("github_email", "GitHub Email", "Public GitHub user search by email"),
    EMAILREP("emailrep", "EmailRep.io", "Reputation, profiles & breach signals");

    companion object {
        val DEFAULT_IDS = setOf(DNS_AUTH.id, GRAVATAR.id, OPENPGP.id, UBUNTU_PGP.id, GITHUB.id)
        fun fromIds(ids: Set<String>): Set<EmailSource> =
            values().filterTo(linkedSetOf()) { it.id in ids }.ifEmpty { linkedSetOf(DNS_AUTH) }
    }
}

/** Selectable opt-in online IOC enrichment sources. */
enum class IocOnlineSource(val id: String, val label: String, val description: String) {
    CVE_CIRCL("cve_circl", "CIRCL CVE", "CVSS, summary & references for CVE IDs"),
    OSV_DEV("osv", "OSV.dev", "Open Source Vulnerability advisories"),
    INTERNETDB("internetdb", "InternetDB", "Ports, CPEs & CVEs for IPv4 IOCs"),
    RIPESTAT("ripestat", "RIPEstat", "ASN, prefix & abuse contact for IP/ASN"),
    MEMPOOL("mempool", "Mempool.space", "Bitcoin address tx & balance stats"),
    MACVENDORS("macvendors", "MACVendors", "Online OUI vendor fallback");

    companion object {
        val DEFAULT_IDS = setOf(CVE_CIRCL.id, OSV_DEV.id, INTERNETDB.id, RIPESTAT.id, MEMPOOL.id)
        fun fromIds(ids: Set<String>): Set<IocOnlineSource> =
            values().filterTo(linkedSetOf()) { it.id in ids }
    }
}

/** Selectable external search engines for OSINT dorks. */
enum class SearchEngine(val id: String, val label: String, val queryPrefix: String) {
    DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q="),
    STARTPAGE("startpage", "Startpage", "https://www.startpage.com/sp/search?query="),
    BRAVE("brave", "Brave", "https://search.brave.com/search?q="),
    GOOGLE("google", "Google", "https://www.google.com/search?q="),
    BING("bing", "Bing", "https://www.bing.com/search?q="),
    YANDEX("yandex", "Yandex", "https://yandex.com/search/?text="),
    GITHUB_CODE("github_code", "GitHub Code", "https://github.com/search?type=code&q=");

    fun searchUrl(query: String): String = queryPrefix + URLEncoder.encode(query, "UTF-8")

    companion object {
        fun fromId(id: String?): SearchEngine = values().firstOrNull { it.id == id } ?: DUCKDUCKGO
    }
}

/** Categorized OSINT dorks & external pivot sources. */
enum class DorkCategory(val id: String, val label: String) {
    SOCIAL_MEDIA("social_media", "Social Media"),
    INFRA_INTEL("infra", "Infra & Threat"),
    ARCHIVES("archives", "Archives"),
    SEARCH_DORKS("dorks", "Search Dorks"),
    LEAKS_CLOUD("leaks", "Cloud & Leaks"),
    PEOPLE_CODE("people", "People & Code");

    companion object {
        val DEFAULT_IDS = values().map { it.id }.toSet()
    }
}

/** Parses an ASN string like "AS13335" or "as 13335" into its numeric value, or null. */
fun parseAsn(raw: String): Long? {
    val t = raw.trim().uppercase(Locale.US)
    val m = Regex("""^AS\s*(\d{1,10})$""").matchEntire(t) ?: return null
    val num = m.groupValues[1].toLongOrNull() ?: return null
    return if (num in 1L..4294967295L) num else null
}

/** Converts an IPv4 or IPv6 address into its reverse-DNS ARPA domain name (for PTR lookups). */
fun toReverseDnsName(ip: String): String? {
    val clean = ip.trim()
    val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(clean)
    if (ipv4 != null) {
        val parts = (1..4).map { ipv4.groupValues[it].toIntOrNull() ?: return null }
        if (parts.any { it !in 0..255 }) return null
        return "${parts[3]}.${parts[2]}.${parts[1]}.${parts[0]}.in-addr.arpa"
    }
    if (clean.contains(':')) {
        val expanded = expandIpv6(clean) ?: return null
        val hex = expanded.replace(":", "").lowercase(Locale.US)
        if (hex.length != 32) return null
        return hex.reversed().toCharArray().joinToString(".") + ".ip6.arpa"
    }
    return null
}

/** Expands a compressed IPv6 address into 8 colon-separated 4-hex-digit groups. */
fun expandIpv6(raw: String): String? {
    val clean = raw.trim().substringBefore('%')
    if (!clean.contains(':') || clean.count { it == ':' } > 7) return null
    val halves = clean.split("::")
    if (halves.size > 2) return null
    val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
    val right = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()
    val missing = if (halves.size == 2) 8 - (left.size + right.size) else 0
    if (missing < 0 || (halves.size == 1 && left.size != 8)) return null
    val full = left + List(missing) { "0" } + right
    if (full.size != 8) return null
    val padded = full.map { g ->
        if (g.isEmpty() || g.length > 4 || !g.all { it in "0123456789abcdefABCDEF" }) return null
        g.lowercase(Locale.US).padStart(4, '0')
    }
    return padded.joinToString(":")
}

/** Identifies SaaS / cloud / mail providers from DNS TXT verification tokens and MX/NS hostnames. */
fun fingerprintDnsServices(records: Map<String, List<OsintEngine.DnsRecord>>): List<String> {
    val found = linkedSetOf<String>()
    val allTxt = records["TXT"].orEmpty().map { it.data.lowercase(Locale.US) }
    val allMx = records["MX"].orEmpty().map { it.data.lowercase(Locale.US) }
    val allNs = records["NS"].orEmpty().map { it.data.lowercase(Locale.US) }
    val allCname = records["CNAME"].orEmpty().map { it.data.lowercase(Locale.US) }

    fun anyMatch(list: List<String>, needle: String) = list.any { it.contains(needle) }

    if (anyMatch(allTxt, "google-site-verification=") || anyMatch(allMx, "google.com") || anyMatch(allMx, "googlemail.com")) found += "Google Workspace / Verification"
    if (anyMatch(allTxt, "ms=ms") || anyMatch(allMx, "mail.protection.outlook.com")) found += "Microsoft 365"
    if (anyMatch(allMx, "protonmail.ch") || anyMatch(allTxt, "protonmail-verification=")) found += "Proton Mail"
    if (anyMatch(allMx, "messagingengine.com")) found += "Fastmail"
    if (anyMatch(allMx, "tutanota.de") || anyMatch(allMx, "tuta.com")) found += "Tuta Mail"
    if (anyMatch(allMx, "pphosted.com")) found += "Proofpoint"
    if (anyMatch(allMx, "mimecast.com")) found += "Mimecast"
    if (anyMatch(allMx, "zoho.com") || anyMatch(allMx, "zoho.eu")) found += "Zoho Mail"
    if (anyMatch(allMx, "icloud.com")) found += "Apple iCloud Mail"
    if (anyMatch(allMx, "cloudflare.net") || anyMatch(allNs, "cloudflare.com")) found += "Cloudflare"
    if (anyMatch(allNs, "awsdns-") || anyMatch(allTxt, "amazonses.com") || anyMatch(allMx, "amazonaws.com")) found += "AWS (Route53 / SES)"
    if (anyMatch(allNs, "azure-dns.")) found += "Microsoft Azure DNS"
    if (anyMatch(allNs, "googledomains.com") || anyMatch(allNs, "ns-cloud-")) found += "Google Cloud DNS"
    if (anyMatch(allTxt, "apple-domain-verification=")) found += "Apple Domain Verified"
    if (anyMatch(allTxt, "facebook-domain-verification=")) found += "Meta / Facebook Verified"
    if (anyMatch(allTxt, "stripe-verification=")) found += "Stripe"
    if (anyMatch(allTxt, "atlassian-domain-verification=")) found += "Atlassian"
    if (anyMatch(allTxt, "github-domain-verification") || anyMatch(allTxt, "github-challenge")) found += "GitHub Org Verified"
    if (anyMatch(allTxt, "slack-domain-verification=")) found += "Slack"
    if (anyMatch(allTxt, "docusign=")) found += "DocuSign"
    if (anyMatch(allTxt, "hubspot") || anyMatch(allCname, "hubspot")) found += "HubSpot"
    if (anyMatch(allTxt, "sendgrid.net") || anyMatch(allCname, "sendgrid")) found += "SendGrid"
    if (anyMatch(allTxt, "mailgun.org")) found += "Mailgun"
    if (anyMatch(allTxt, "spf.mandrillapp.com")) found += "Mailchimp / Mandrill"
    if (anyMatch(allTxt, "openai-domain-verification=")) found += "OpenAI Verified"
    if (anyMatch(allTxt, "anthropic-domain-verification=")) found += "Anthropic Verified"
    if (anyMatch(allTxt, "keybase-site-verification=")) found += "Keybase Verified"
    if (anyMatch(allTxt, "have-i-been-pwned-verification=")) found += "HIBP Verified"
    if (anyMatch(allTxt, "brave-ledger-verification=")) found += "Brave Creators"
    if (anyMatch(allCname, "fastly.net")) found += "Fastly CDN"
    if (anyMatch(allCname, "cloudfront.net")) found += "AWS CloudFront"
    if (anyMatch(allCname, "akamai") || anyMatch(allCname, "edgekey.net")) found += "Akamai CDN"
    if (anyMatch(allCname, "vercel-dns.com") || anyMatch(allCname, "vercel.app")) found += "Vercel"
    if (anyMatch(allCname, "netlify.app")) found += "Netlify"
    if (anyMatch(allCname, "shopify.com")) found += "Shopify"
    return found.toList()
}

/** Composes an OSINT search query from a target and optional operator fields. */
fun composeCustomDork(
    target: String,
    useSite: Boolean,
    filetype: String,
    inurl: String,
    intitle: String,
    intext: String,
    exclude: String,
    extra: String,
): String {
    val parts = mutableListOf<String>()
    val cleanTarget = target.trim()
    if (cleanTarget.isNotEmpty()) {
        if (useSite) {
            val host = OsintEngine.extractHost(cleanTarget)
            if (host.isNotEmpty()) parts += "site:$host"
        } else {
            parts += if (' ' in cleanTarget) "\"$cleanTarget\"" else cleanTarget
        }
    }
    filetype.trim().removePrefix(".").takeIf { it.isNotEmpty() }?.let { parts += "filetype:$it" }
    inurl.trim().takeIf { it.isNotEmpty() }?.let { parts += "inurl:$it" }
    intitle.trim().takeIf { it.isNotEmpty() }?.let {
        parts += if (' ' in it) "intitle:\"$it\"" else "intitle:$it"
    }
    intext.trim().takeIf { it.isNotEmpty() }?.let {
        parts += if (' ' in it) "intext:\"$it\"" else "intext:$it"
    }
    exclude.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { term ->
        parts += "-${term.removePrefix("-")}"
    }
    extra.trim().takeIf { it.isNotEmpty() }?.let { parts += it }
    return parts.joinToString(" ")
}
