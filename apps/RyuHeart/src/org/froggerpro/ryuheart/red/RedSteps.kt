// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import org.froggerpro.ryuheart.Blue
import org.froggerpro.ryuheart.Role

/** Which steps apply to each target type, and which role tools run them. Tools are picked from [Role] lists by reference. */
object RedSteps {
    /**
     * Tools no role list offers, or role tools re-shaped to run with only the vars RedCommand
     * exports (TARGET, URL, DOMAIN, WORKSPACE) — a role tool reading `${HASHFILE:?}` /
     * `${WORDLIST:?}` would abort on a red-team step since those are never set here.
     */
    val EXTRA: List<Blue.Tool> = listOf(
        Blue.Tool("Host discovery", "nmap ping sweep of \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sn \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Top ports", "nmap top 1000 ports + versions on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sV -T4 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Identify hash", "Guess the hash type of the first line of \$WORKSPACE/hashes.txt", "hashid", "hashid", "hashid",
            "head -n1 \"\${HASHFILE:-\${WORKSPACE:-/root}/hashes.txt}\" | hashid -m"),
        Blue.Tool("Crack hashes (john)", "Crack \$WORKSPACE/hashes.txt with the rockyou wordlist", "john", "john", "john",
            "f=\"\${HASHFILE:-\${WORKSPACE:-/root}/hashes.txt}\"; john --wordlist=\"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\" \"\$f\"; john --show \"\$f\""),
        Blue.Tool("Crack hashes (hashcat)", "GPU/CPU crack of \$WORKSPACE/hashes.txt with the rockyou wordlist", "hashcat", "hashcat", "hashcat",
            "hashcat -w1 \"\${HASHFILE:-\${WORKSPACE:-/root}/hashes.txt}\" \"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\""),
        Blue.Tool("Content discovery (rockyou)", "Directories and files under \$URL with the rockyou wordlist", "ffuf", "ffuf", "ffuf",
            "ffuf -u \"\${URL:?set URL}/FUZZ\" -w \"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\" -mc 200,204,301,302,307,401,403"),
    )

    private fun role(r: Role, title: String): Blue.Tool? = r.tools.firstOrNull { it.title == title }

    private fun extra(title: String): Blue.Tool? = EXTRA.firstOrNull { it.title == title }

    fun steps(type: TargetType): List<Step> = when (type) {
        TargetType.IP -> listOf(Step.RECON, Step.SCAN, Step.ACCESS, Step.CRACK)
        TargetType.CIDR -> listOf(Step.DISCOVER, Step.SCAN)
        TargetType.URL -> listOf(Step.RECON, Step.WEB, Step.ACCESS)
        TargetType.DOMAIN -> listOf(Step.RECON)
    }

    fun tools(type: TargetType, step: Step): List<Blue.Tool> = when (type to step) {
        TargetType.IP to Step.RECON -> listOfNotNull(role(Role.OSINT, "whois"))
        TargetType.IP to Step.SCAN -> listOfNotNull(extra("Top ports"), role(Role.NETWORK, "Service scan"))
        TargetType.IP to Step.ACCESS -> listOfNotNull(role(Role.NETWORK, "Service scan"))
        TargetType.IP to Step.CRACK -> listOfNotNull(
            extra("Identify hash"), extra("Crack hashes (john)"), extra("Crack hashes (hashcat)"))
        TargetType.CIDR to Step.DISCOVER -> listOfNotNull(extra("Host discovery"))
        TargetType.CIDR to Step.SCAN -> listOfNotNull(extra("Top ports"), role(Role.NETWORK, "Service scan"))
        TargetType.URL to Step.RECON -> listOfNotNull(role(Role.OSINT, "Web fingerprint"), role(Role.OSINT, "TLS cert & SANs"))
        TargetType.URL to Step.WEB -> listOfNotNull(
            role(Role.WEB, "Fingerprint"), role(Role.WEB, "Server scan"), extra("Content discovery (rockyou)"))
        TargetType.URL to Step.ACCESS -> listOfNotNull(role(Role.WEB, "Burp Suite"), role(Role.WEB, "ZAP"))
        TargetType.DOMAIN to Step.RECON -> listOfNotNull(
            role(Role.OSINT, "Subdomains (subfinder)"), role(Role.OSINT, "DNS records (dig)"),
            role(Role.OSINT, "whois"), role(Role.OSINT, "DNS recon"))
        else -> emptyList()
    }
}
