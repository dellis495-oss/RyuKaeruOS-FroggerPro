// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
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
        // Discovery & Recon
        Blue.Tool("Host discovery", "nmap ping sweep of \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sn \"\${TARGET:?set TARGET}\""),
        Blue.Tool("ARP / fast sweep", "nmap ICMP + common TCP probe sweep of \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sn -PE -PS22,80,443,445,3389 -T4 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("NetBIOS / SMB sweep", "Discover SMB hosts, OS and signing on \$TARGET", "nxc", "netexec", "netexec",
            "nxc smb \"\${TARGET:?set TARGET}\""),
        Blue.Tool("HTTP probe (httpx)", "Find live HTTP/HTTPS services on \$TARGET into live.txt", "httpx", "httpx-toolkit", "httpx",
            "echo \"\${TARGET:?set TARGET}\" | httpx -silent | tee -a \"\${WORKSPACE:-/root}/live.txt\""),
        Blue.Tool("Reverse DNS (dig -x)", "PTR lookup for \$TARGET", "dig", "bind9-dnsutils", "bind",
            "dig -x \"\${TARGET:?set TARGET}\" +noall +answer"),
        Blue.Tool("Traceroute", "Numeric network path to \$TARGET", "traceroute", "traceroute", "traceroute",
            "traceroute -n \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Robots & security.txt", "Fetch robots.txt, sitemap.xml and security.txt from \$URL", "curl", "curl", "curl",
            "u=\"\${URL:?set URL}\"; u=\"\${u%/}\"; for p in /robots.txt /sitemap.xml /.well-known/security.txt; do echo \"=== \$u\$p ===\"; curl -skL --max-time 15 \"\$u\$p\" | head -n 40; done"),
        // Scanning (nmap entries must stay single nmap commands so RedCommand can append -oX)
        Blue.Tool("Top ports", "nmap top 1000 ports + versions on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sV -T4 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Fast top 100", "nmap top 100 ports + versions (open only) on \$TARGET", "nmap", "nmap", "nmap",
            "nmap --top-ports 100 -sV -T4 --open \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Full TCP ports", "All 65535 TCP ports on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -p- -T4 --min-rate 1000 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("UDP top 100", "nmap top 100 UDP ports on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sU --top-ports 100 -T4 \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Vuln scripts (nmap)", "nmap version scan + NSE vuln scripts on \$TARGET", "nmap", "nmap", "nmap",
            "nmap -sV --script vuln -T4 \"\${TARGET:?set TARGET}\""),
        // Service / Access enumeration
        Blue.Tool("SMB shares (netexec)", "Enumerate null-session SMB shares on \$TARGET", "nxc", "netexec", "netexec",
            "nxc smb \"\${TARGET:?set TARGET}\" --shares -u '' -p ''"),
        Blue.Tool("SMB / RPC enum (enum4linux)", "Enumerate users, shares and policies on \$TARGET", "enum4linux", "enum4linux", "enum4linux",
            "enum4linux -a \"\${TARGET:?set TARGET}\""),
        Blue.Tool("SNMP walk (onesixtyone)", "Probe common SNMP community strings on \$TARGET", "onesixtyone", "onesixtyone", "onesixtyone",
            "onesixtyone \"\${TARGET:?set TARGET}\""),
        Blue.Tool("Nuclei network scan", "Run network, CVE and misconfig templates against \$TARGET", "nuclei", "nuclei", "nuclei",
            "nuclei -u \"\${TARGET:?set TARGET}\" -tags network,cve,misconfig"),
        Blue.Tool("SSH audit", "Audit SSH algorithms, kex and ciphers on \$TARGET", "ssh-audit", "ssh-audit", "ssh-audit",
            "ssh-audit \"\${TARGET:?set TARGET}\""),
        // Web & Access
        Blue.Tool("Content discovery (rockyou)", "Directories and files under \$URL with the rockyou wordlist", "ffuf", "ffuf", "ffuf",
            "ffuf -u \"\${URL:?set URL}/FUZZ\" -w \"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\" -mc 200,204,301,302,307,401,403"),
        Blue.Tool("Recursive dir scan (feroxbuster)", "Recursive directory/file scan under \$URL", "feroxbuster", "feroxbuster", "feroxbuster",
            "w=\"\${WORDLIST:-/usr/share/wordlists/dirb/common.txt}\"; [ -f \"\$w\" ] || w=/usr/share/wordlists/dirb/big.txt; feroxbuster -u \"\${URL:?set URL}\" -w \"\$w\" --no-state"),
        Blue.Tool("Nuclei web vulns", "Run low-to-critical nuclei templates against \$URL", "nuclei", "nuclei", "nuclei",
            "nuclei -u \"\${URL:?set URL}\" -severity low,medium,high,critical"),
        Blue.Tool("SQLi probe (sqlmap)", "Crawl and test \$URL for SQL injection (batch, smart)", "sqlmap", "sqlmap", "sqlmap",
            "sqlmap -u \"\${URL:?set URL}\" --batch --crawl=2 --smart"),
        Blue.Tool("CMS / WordPress scan (wpscan)", "Enumerate WordPress version, themes and plugins at \$URL", "wpscan", "wpscan", "wpscan",
            "wpscan --url \"\${URL:?set URL}\" --no-update"),
        // Cracking / Auth
        Blue.Tool("Identify hash", "Guess the hash type of the first line of \$WORKSPACE/hashes.txt", "hashid", "hashid", "hashid",
            "head -n1 \"\${HASHFILE:-\${WORKSPACE:-/root}/hashes.txt}\" | hashid -m"),
        Blue.Tool("Crack hashes (john)", "Crack \$WORKSPACE/hashes.txt with the rockyou wordlist", "john", "john", "john",
            "f=\"\${HASHFILE:-\${WORKSPACE:-/root}/hashes.txt}\"; john --wordlist=\"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\" \"\$f\"; john --show \"\$f\""),
        Blue.Tool("Crack hashes (hashcat)", "GPU/CPU crack of \$WORKSPACE/hashes.txt with the rockyou wordlist", "hashcat", "hashcat", "hashcat",
            "hashcat -w1 \"\${HASHFILE:-\${WORKSPACE:-/root}/hashes.txt}\" \"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\""),
        Blue.Tool("SSH auth check (hydra)", "Test SSH credentials against \$TARGET (defaults: root + rockyou)", "hydra", "hydra", "hydra",
            "hydra -l \"\${USERNAME:-root}\" -P \"\${WORDLIST:-/usr/share/wordlists/rockyou.txt}\" -t 4 \"ssh://\${TARGET:?set TARGET}\""),
    )

    private fun role(r: Role, title: String): Blue.Tool? = r.tools.firstOrNull { it.title == title }

    private fun extra(title: String): Blue.Tool? = EXTRA.firstOrNull { it.title == title }

    fun steps(type: TargetType): List<Step> = when (type) {
        TargetType.IP -> listOf(Step.RECON, Step.SCAN, Step.ACCESS, Step.CRACK)
        TargetType.CIDR -> listOf(Step.DISCOVER, Step.SCAN)
        TargetType.URL -> listOf(Step.RECON, Step.WEB, Step.ACCESS)
        TargetType.DOMAIN -> listOf(Step.RECON)
    }

    /** Human-readable phase label for UI chips and progress bars (pure Kotlin, JVM-testable). */
    fun stepLabel(step: Step): String = when (step) {
        Step.RECON -> "Recon"
        Step.DISCOVER -> "Discover"
        Step.SCAN -> "Port Scan"
        Step.WEB -> "Web Enum"
        Step.ACCESS -> "Access"
        Step.CRACK -> "Auth / Crack"
    }

    /** Short description shown on the active step header card. */
    fun stepSummary(step: Step): String = when (step) {
        Step.RECON -> "Passive & active metadata, DNS, TLS certs and fingerprinting."
        Step.DISCOVER -> "Identify live hosts, SMB peers and reachable HTTP surfaces."
        Step.SCAN -> "Enumerate TCP/UDP ports, service banners and NSE vulnerability scripts."
        Step.WEB -> "Fingerprint apps, fuzz directories and run template vulnerability scans."
        Step.ACCESS -> "Test exposed services, parameters, shares and CMS endpoints."
        Step.CRACK -> "Identify hashes, run wordlist attacks and verify weak credentials."
    }

    fun targetTypeLabel(type: TargetType): String = when (type) {
        TargetType.IP -> "HOST"
        TargetType.CIDR -> "SUBNET"
        TargetType.URL -> "WEB"
        TargetType.DOMAIN -> "DOMAIN"
    }

    fun tools(type: TargetType, step: Step): List<Blue.Tool> = when (type to step) {
        TargetType.IP to Step.RECON -> listOfNotNull(
            role(Role.OSINT, "whois"),
            extra("Reverse DNS (dig -x)"),
            role(Role.OSINT, "TLS cert & SANs"),
            role(Role.OSINT, "Web fingerprint"),
            extra("Traceroute"),
        )
        TargetType.IP to Step.SCAN -> listOfNotNull(
            extra("Top ports"),
            role(Role.NETWORK, "Service scan"),
            extra("Full TCP ports"),
            extra("UDP top 100"),
            extra("Vuln scripts (nmap)"),
        )
        TargetType.IP to Step.ACCESS -> listOfNotNull(
            extra("SMB shares (netexec)"),
            extra("SMB / RPC enum (enum4linux)"),
            extra("SNMP walk (onesixtyone)"),
            extra("Nuclei network scan"),
            extra("SSH audit"),
        )
        TargetType.IP to Step.CRACK -> listOfNotNull(
            extra("Identify hash"),
            extra("Crack hashes (john)"),
            extra("Crack hashes (hashcat)"),
            extra("SSH auth check (hydra)"),
        )
        TargetType.CIDR to Step.DISCOVER -> listOfNotNull(
            extra("Host discovery"),
            extra("ARP / fast sweep"),
            extra("NetBIOS / SMB sweep"),
            extra("HTTP probe (httpx)"),
        )
        TargetType.CIDR to Step.SCAN -> listOfNotNull(
            extra("Top ports"),
            role(Role.NETWORK, "Service scan"),
            extra("Fast top 100"),
            extra("UDP top 100"),
        )
        TargetType.URL to Step.RECON -> listOfNotNull(
            role(Role.OSINT, "Web fingerprint"),
            role(Role.OSINT, "TLS cert & SANs"),
            role(Role.CLOUD_API, "API headers & CORS"),
            extra("Robots & security.txt"),
        )
        TargetType.URL to Step.WEB -> listOfNotNull(
            role(Role.WEB, "Fingerprint"),
            role(Role.WEB, "Server scan"),
            extra("Content discovery (rockyou)"),
            extra("Recursive dir scan (feroxbuster)"),
            role(Role.CLOUD_API, "Nuclei API templates"),
            extra("Nuclei web vulns"),
        )
        TargetType.URL to Step.ACCESS -> listOfNotNull(
            role(Role.CLOUD_API, "Parameter discovery (arjun)"),
            extra("SQLi probe (sqlmap)"),
            extra("CMS / WordPress scan (wpscan)"),
            role(Role.WEB, "Burp Suite"),
            role(Role.WEB, "ZAP"),
        )
        TargetType.DOMAIN to Step.RECON -> listOfNotNull(
            role(Role.BUGBOUNTY, "Subdomains"),
            role(Role.BUGBOUNTY, "Live hosts"),
            role(Role.BUGBOUNTY, "Nuclei"),
            role(Role.OSINT, "Cert transparency (crt.sh)"),
            role(Role.OSINT, "theHarvester"),
            role(Role.OSINT, "Amass (passive)"),
            role(Role.OSINT, "DNS records (dig)"),
            role(Role.OSINT, "DNS recon"),
            role(Role.OSINT, "whois"),
        )
        else -> emptyList()
    }
}
