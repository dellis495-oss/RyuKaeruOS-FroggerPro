// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.core

/** What a TCP or UDP port is normally used for. Works offline; the real service can always be something else. */
object PortBook {
    private val USES = mapOf(
        20 to "FTP file data", 21 to "FTP file transfer, not encrypted", 22 to "SSH remote shell, SFTP and SCP",
        23 to "Telnet remote shell, not encrypted", 25 to "SMTP mail between servers", 43 to "WHOIS",
        49 to "TACACS+ login", 53 to "DNS names", 67 to "DHCP server", 68 to "DHCP client", 69 to "TFTP file transfer, no login",
        79 to "Finger", 80 to "HTTP web pages, not encrypted", 88 to "Kerberos login", 110 to "POP3 mail, not encrypted",
        111 to "RPC port mapper (NFS)", 119 to "NNTP news", 123 to "NTP clock time", 135 to "Windows RPC",
        137 to "NetBIOS names", 138 to "NetBIOS messages", 139 to "NetBIOS file sharing", 143 to "IMAP mail",
        161 to "SNMP device status", 162 to "SNMP alerts", 179 to "BGP internet routing", 194 to "IRC chat",
        389 to "LDAP directory", 443 to "HTTPS encrypted web pages, also HTTP/3 over UDP", 445 to "SMB Windows file sharing",
        464 to "Kerberos password change", 465 to "SMTP mail sending, encrypted", 500 to "IKE for IPsec VPN",
        502 to "Modbus industrial control", 514 to "Syslog (UDP) or rsh (TCP)", 515 to "LPD printing", 548 to "AFP Apple file sharing",
        554 to "RTSP camera video", 587 to "SMTP mail sending", 623 to "IPMI server management", 631 to "IPP printing (CUPS)",
        636 to "LDAP directory, encrypted", 853 to "DNS over TLS, Android Private DNS", 873 to "rsync", 902 to "VMware",
        989 to "FTPS file data", 990 to "FTPS file transfer, encrypted", 993 to "IMAP mail, encrypted", 995 to "POP3 mail, encrypted",
        1080 to "SOCKS proxy", 1194 to "OpenVPN", 1433 to "Microsoft SQL Server", 1521 to "Oracle database",
        1701 to "L2TP VPN", 1723 to "PPTP VPN, broken encryption", 1812 to "RADIUS login", 1883 to "MQTT smart home, not encrypted",
        1900 to "SSDP / UPnP device discovery", 2049 to "NFS file sharing", 2375 to "Docker control, no login",
        2376 to "Docker control, encrypted", 3000 to "Web apps in development, Grafana", 3128 to "Squid web proxy",
        3268 to "Active Directory catalogue", 3306 to "MySQL / MariaDB database", 3389 to "RDP Windows remote desktop",
        3478 to "STUN / TURN for calls", 4444 to "Metasploit default listener", 4500 to "IPsec VPN through NAT",
        5000 to "Web apps in development, UPnP, AirPlay", 5060 to "SIP calls", 5061 to "SIP calls, encrypted",
        5222 to "XMPP chat", 5353 to "mDNS local names (Bonjour)", 5432 to "PostgreSQL database",
        5555 to "ADB, Android debugging over the network", 5601 to "Kibana", 5672 to "RabbitMQ messages",
        5683 to "CoAP smart devices", 5900 to "VNC remote desktop", 5985 to "WinRM Windows remote control",
        5986 to "WinRM Windows remote control, encrypted", 6379 to "Redis database", 6443 to "Kubernetes control",
        6667 to "IRC chat", 6881 to "BitTorrent", 7547 to "TR-069 router management", 8000 to "Web apps in development",
        8080 to "Web proxy or second web server", 8291 to "MikroTik Winbox", 8443 to "Second HTTPS web server",
        8554 to "RTSP camera video", 8883 to "MQTT smart home, encrypted", 9000 to "Portainer, SonarQube, PHP",
        9050 to "Tor SOCKS proxy", 9051 to "Tor control", 9090 to "Prometheus, Cockpit", 9100 to "Direct printing (JetDirect)",
        9150 to "Tor Browser SOCKS proxy", 9200 to "Elasticsearch", 10000 to "Webmin", 11211 to "Memcached",
        11434 to "Ollama local AI", 25565 to "Minecraft", 27017 to "MongoDB database", 32400 to "Plex",
        47808 to "BACnet building control", 51820 to "WireGuard VPN",
    )

    fun describe(port: Int): String = "$port  " + (USES[port] ?: when {
        port >= 49152 -> "temporary port, picked by programs for outgoing connections"
        else -> "no well-known use in this list"
    })
}
