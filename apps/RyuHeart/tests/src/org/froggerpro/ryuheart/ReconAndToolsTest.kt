// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconAndToolsTest {
    @Test fun mobileQuickGroupsCoverAllMobileToolsWithoutStaleEntries() {
        val mobileTools = Role.MOBILE.tools
        val mobileTitles = mobileTools.map { it.title }.toSet()
        val plan = QUICK_GROUPS["mobile"]
        assertNotNull("QUICK_GROUPS[\"mobile\"] must exist", plan)
        val plannedTitles = plan!!.flatMap { it.second }
        val stale = plannedTitles.filter { it !in mobileTitles }
        assertTrue("Stale titles in QUICK_GROUPS[\"mobile\"]: $stale", stale.isEmpty())
        val groups = groupTools("mobile", mobileTools)
        assertTrue(
            "No Role.MOBILE tool should spill into More: ${groups.firstOrNull { it.first == "More" }?.second?.map { it.title }}",
            groups.none { it.first == "More" },
        )
        assertEquals(mobileTools.size, groups.sumOf { it.second.size })
        assertTrue(plannedTitles.contains("ADB connect (\$ADB_TARGET)"))
        assertFalse(plannedTitles.contains("ADB connect local"))
    }

    @Test fun roleToolFilterMatchesTitleDescAndExe() {
        val tools = Role.MOBILE.tools
        assertEquals(tools.size, filterRoleTools(tools, "").size)
        val fastboot = filterRoleTools(tools, "fastboot")
        assertTrue(fastboot.size >= 2)
        assertTrue(fastboot.all { it.exe == "fastboot" || it.title.contains("Fastboot", ignoreCase = true) })
        val frida = filterRoleTools(tools, "frida-ps")
        assertEquals(1, frida.size)
    }

    @Test fun dohUrlBuilderAndReversePtr() {
        val aUrl = Recon.buildDohUrl(Recon.DohResolver.QUAD9, "https://Example.COM/path", Recon.DnsRecordType.A)
        assertEquals("https://dns.quad9.net:5053/dns-query?name=Example.COM&type=A", aUrl)

        val dmarcUrl = Recon.buildDohUrl(Recon.DohResolver.CLOUDFLARE, "example.com", Recon.DnsRecordType.DMARC)
        assertEquals("https://cloudflare-dns.com/dns-query?name=_dmarc.example.com&type=TXT", dmarcUrl)

        assertEquals("4.3.2.1.in-addr.arpa", Recon.reversePtrName("1.2.3.4"))
        assertEquals(
            "1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.ip6.arpa",
            Recon.reversePtrName("::1"),
        )
        assertNull(Recon.reversePtrName("example.com"))

        val ptrUrl = Recon.buildDohUrl(Recon.DohResolver.CLOUDFLARE, "8.8.4.4", Recon.DnsRecordType.PTR)
        assertEquals("https://cloudflare-dns.com/dns-query?name=4.4.8.8.in-addr.arpa&type=PTR", ptrUrl)

        val parsed = Recon.parseDohJson(
            """{"Status":0,"Answer":[{"name":"example.com.","type":1,"TTL":300,"data":"93.184.216.34"}]}""",
            "A",
        )
        assertEquals(1, parsed.size)
        assertEquals("A", parsed[0].type)
        assertEquals("93.184.216.34", parsed[0].data)
        assertEquals(300, parsed[0].ttl)
    }

    @Test fun portProfilesAndCustomPortRangeParsing() {
        assertEquals(10, Recon.PortProfile.QUICK_10.ports.size)
        assertEquals(10, Recon.PortProfile.TOP_WEB_10.ports.size)
        assertEquals(14, Recon.PortProfile.INFRA_ADMIN_14.ports.size)
        assertEquals(10, Recon.PortProfile.DATABASES_10.ports.size)
        assertEquals(10, Recon.PortProfile.ANDROID_IOT_10.ports.size)
        assertEquals(28, Recon.PortProfile.COMMON_28.ports.size)

        assertEquals(listOf(22, 80, 8000, 8001, 8002), Recon.parsePorts("22,80,8000-8002"))
        assertNull(Recon.parsePorts("80-20"))
        assertNull(Recon.parsePorts("0"))
        assertNull(Recon.parsePorts("70000"))
        assertNull(Recon.parsePorts("abc"))

        assertEquals("SSH-2.0-OpenSSH_9.6", Recon.sanitizeBanner("SSH-2.0-OpenSSH_9.6\r\n"))
        val report = Recon.formatPortReport("10.0.0.1", listOf(Recon.Port(22, true, "SSH", "SSH-2.0-OpenSSH"), Recon.Port(80, false, "HTTP")))
        assertTrue(report.contains("Open: 1 / 2"))
        assertTrue(report.contains("22/tcp (SSH) — SSH-2.0-OpenSSH"))
    }

    @Test fun httpSecurityHeaderGrader() {
        val strong = listOf(
            "Strict-Transport-Security" to "max-age=31536000; includeSubDomains",
            "Content-Security-Policy" to "default-src 'self'",
            "X-Frame-Options" to "DENY",
            "X-Content-Type-Options" to "nosniff",
            "Referrer-Policy" to "strict-origin-when-cross-origin",
            "Permissions-Policy" to "geolocation=()",
        )
        val strongGrade = Recon.gradeSecurityHeaders(strong, isHttps = true)
        assertEquals("A+", strongGrade.grade)
        assertEquals(100, strongGrade.score)
        assertTrue(strongGrade.leaks.isEmpty())

        val weak = listOf(
            "Server" to "Apache/2.4.57",
            "X-Powered-By" to "PHP/8.1.2",
        )
        val weakGrade = Recon.gradeSecurityHeaders(weak, isHttps = false)
        assertEquals("F", weakGrade.grade)
        assertEquals(0, weakGrade.score)
        assertEquals(2, weakGrade.leaks.size)
    }

    @Test fun socketFiltersAndSearch() {
        val socks = listOf(
            Recon.Sock("tcp", "0.0.0.0:22", "0.0.0.0:*", "LISTEN", "123/sshd"),
            Recon.Sock("tcp6", "[::]:443", "[::]:*", "LISTEN", "456/nginx"),
            Recon.Sock("tcp", "10.0.0.2:41234", "1.1.1.1:443", "ESTABLISHED", "789/curl"),
            Recon.Sock("udp", "0.0.0.0:53", "0.0.0.0:*", "", "999/dnsmasq"),
        )
        assertEquals(4, Recon.filterSockets(socks, Recon.SocketFilter.ALL, "").size)
        assertEquals(2, Recon.filterSockets(socks, Recon.SocketFilter.LISTEN, "").size)
        assertEquals(1, Recon.filterSockets(socks, Recon.SocketFilter.ESTABLISHED, "").size)
        assertEquals(3, Recon.filterSockets(socks, Recon.SocketFilter.TCP, "").size)
        assertEquals(1, Recon.filterSockets(socks, Recon.SocketFilter.UDP, "").size)
        assertEquals(3, Recon.filterSockets(socks, Recon.SocketFilter.IPV4, "").size)
        assertEquals(1, Recon.filterSockets(socks, Recon.SocketFilter.IPV6, "").size)
        assertEquals(1, Recon.filterSockets(socks, Recon.SocketFilter.ALL, "dnsmasq").size)
    }

    @Test fun offlinePhoneIntelligence() {
        val us = Recon.analyzePhone("+1 (415) 555-0199")
        assertEquals("+14155550199", us.e164)
        assertEquals("1", us.countryCode)
        assertEquals("tel:+14155550199", us.rfc3966)
        assertTrue(us.validLength)
        assertTrue(us.category.contains("555"))

        val tollFree = Recon.analyzePhone("+1 800 225 5288")
        assertTrue(tollFree.category.contains("Toll-Free"))
        assertEquals("+1 (800) 225-5288", tollFree.internationalFormat)

        val uk = Recon.analyzePhone("0044 20 7946 0958")
        assertEquals("+442079460958", uk.e164)
        assertEquals("44", uk.countryCode)
        assertEquals("United Kingdom", uk.countryName)
        assertTrue(uk.validLength)

        val shortcode = Recon.analyzePhone("911")
        assertTrue(shortcode.category.contains("Shortcode"))
        assertTrue(shortcode.validLength)

        val tooShort = Recon.analyzePhone("+49123")
        assertFalse(tooShort.validLength)
    }

    @Test fun offlineUtilitiesCidrCodecHashAndDefang() {
        val cidr24 = OfflineUtils.calculateCidr("192.168.1.42/24").getOrThrow()
        assertEquals("192.168.1.0/24", cidr24.cidr)
        assertEquals("192.168.1.255", cidr24.broadcast)
        assertEquals("255.255.255.0", cidr24.netmask)
        assertEquals("192.168.1.1", cidr24.firstHost)
        assertEquals("192.168.1.254", cidr24.lastHost)
        assertEquals(254L, cidr24.usableHosts)

        val cidr31 = OfflineUtils.calculateCidr("10.0.0.1/31").getOrThrow()
        assertEquals(2L, cidr31.usableHosts)

        val cidr32 = OfflineUtils.calculateCidr("10.0.0.5/32").getOrThrow()
        assertEquals(1L, cidr32.usableHosts)
        assertTrue(OfflineUtils.calculateCidr("999.1.1.1/24").isFailure)

        val b64 = OfflineUtils.codec(OfflineUtils.CodecMode.BASE64, "RyuHeart", decode = false).getOrThrow()
        assertEquals("RyuHeart", OfflineUtils.codec(OfflineUtils.CodecMode.BASE64, b64, decode = true).getOrThrow())

        val hex = OfflineUtils.codec(OfflineUtils.CodecMode.HEX, "AB", decode = false).getOrThrow()
        assertEquals("4142", hex)
        assertEquals("AB", OfflineUtils.codec(OfflineUtils.CodecMode.HEX, hex, decode = true).getOrThrow())

        assertEquals("Uryyb", OfflineUtils.codec(OfflineUtils.CodecMode.ROT13, "Hello", decode = false).getOrThrow())
        assertEquals("Hello%20World", OfflineUtils.codec(OfflineUtils.CodecMode.URL, "Hello World", decode = false).getOrThrow())

        val hs = OfflineUtils.hashes("abc")
        assertEquals("900150983cd24fb0d6963f7d28e17f72", hs.md5)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", hs.sha1)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hs.sha256)
        assertNotNull(OfflineUtils.identifyHashFormat(hs.sha256))

        val defanged = OfflineUtils.defang("https://evil.example.com/a?x=user@example.com")
        assertEquals("hxxps://evil[.]example[.]com/a?x=user[@]example[.]com", defanged)
        assertEquals("https://evil.example.com/a?x=user@example.com", OfflineUtils.refang(defanged))
    }

    @Test fun targetProfileSerializationRoundTrip() {
        val list = listOf(
            TargetProfile("p1", "Lab Router", mapOf("TARGET" to "192.168.1.1", "IFACE" to "wlan0")),
            TargetProfile("p2", "Pixel Test", mapOf("ADB_TARGET" to "10.0.0.5:5555", "PKG" to "com.example.app")),
        )
        val json = TargetProfileStore.encode(list)
        val decoded = TargetProfileStore.decode(json)
        assertEquals(list, decoded)
        assertTrue(TargetProfileStore.decode("not-json").isEmpty())
    }

    @Test fun losslessJpegExifStripping() {
        // Minimal synthetic JPEG: SOI + APP0 (keep) + APP1 EXIF (strip) + COM (strip) + SOS + payload + EOI
        val app0 = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x4A, 0x46)
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, 0x06, 0x45, 0x78, 0x69, 0x66)
        val com = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x04, 0x41, 0x42)
        val sosAndBody = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x02, 0x11, 0x22, 0x33, 0xFF.toByte(), 0xD9.toByte())
        val original = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + app1 + com + sosAndBody

        val cleaned = Recon.stripJpegMetadata(original)
        assertNotNull(cleaned)
        val expected = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + app0 + sosAndBody
        assertArrayEquals(expected, cleaned)

        assertNull(Recon.stripJpegMetadata(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
    }

    @Test fun terminalScrollbackSearchAndKeyProfiles() {
        val transcript = "line one hello\nsecond line\nHELLO again hello"
        val matches = TerminalSearch.findMatches(transcript, "hello")
        assertEquals(2, matches.size)
        assertEquals(1, matches[0].lineNumber)
        assertEquals(1, matches[0].occurrences)
        assertEquals(3, matches[1].lineNumber)
        assertEquals(2, matches[1].occurrences)
        assertTrue(TerminalSearch.findMatches(transcript, "").isEmpty())
        assertEquals(3, KeyBarProfile.values().size)
    }

    @Test fun guiIsoProfileAndDisplayPrefs() {
        for (c in Chroot.values()) {
            assertTrue(c.id, Gui.isoProfilePackages(c).isNotBlank())
            assertTrue(c.id, Gui.isoProfileCheckScript(c).isNotBlank())
            val setup = Gui.setupCommand(c, GuiBackend.X11)
            assertFalse(c.id, setup.contains("--no-install-recommends"))
        }
        assertTrue(Gui.isoProfilePackages(Chroot.KALI).contains("kali-themes"))
        assertTrue(Gui.isoProfilePackages(Chroot.PARROT).contains("parrot-themes"))
        assertTrue(Gui.isoProfilePackages(Chroot.BLACKARCH).contains("blackarch-wallpaper"))

        val prefs = GuiDisplayPrefs(
            touchMode = GuiTouchMode.DIRECT,
            scale = GuiScalePreset.S150,
            orientation = GuiOrientation.LANDSCAPE,
            showExtraKeys = false,
            clipboardSync = true,
            externalMonitor1080p = false,
        )
        val x11 = Gui.x11ServerScript("/data/local/chroots", Chroot.KALI, desktop = true, prefs = prefs)
        assertTrue(x11.contains("--es touchMode 3"))
        assertTrue(x11.contains("--es showAdditionalKbd false"))
        assertTrue(x11.contains("--es forceOrientation landscape"))
        assertTrue(x11.contains("--es clipboardEnable true"))
        assertTrue(x11.contains("--es displayResolutionMode native"))

        val extPrefs = prefs.copy(clipboardSync = false, externalMonitor1080p = true)
        val x11Ext = Gui.x11ServerScript("/data/local/chroots", Chroot.KALI, desktop = true, prefs = extPrefs)
        assertTrue(x11Ext.contains("--es clipboardEnable false"))
        assertTrue(x11Ext.contains("--es displayResolutionMode exact"))
        assertTrue(x11Ext.contains("--es displayResolutionExact 1920x1080"))

        val client = Gui.clientScript(Chroot.KALI, "startxfce4", desktop = true, screen = Gui.Screen(420, 2400, 1080), prefs = prefs)
        assertTrue(client.contains("pct=150"))
        assertTrue(client.contains("find -L"))
        assertTrue(client.contains("Kali-Dark"))
        assertTrue(client.contains("use_compositing"))

        val clientExt = Gui.clientScript(Chroot.KALI, "startxfce4", desktop = true, screen = Gui.Screen(420, 2400, 1080), prefs = extPrefs)
        assertTrue(clientExt.contains("pct=100"))
        assertTrue(Gui.setupCommand(Chroot.KALI, GuiBackend.X11).contains("xclip"))

        val isoStatus = ChrootTools.parseStatus(Root.Result(0, "img=/x\nmnt=/y\nexists=1\nsize=100\ndiskk=10\nmounted=1\nbinds=3\nusedk=5\nfreek=5\npkgs=42\ndesktop=iso\n", ""))
        assertEquals("iso", isoStatus.desktopState)
        val baseStatus = ChrootTools.parseStatus(Root.Result(0, "img=/x\nmnt=/y\nexists=1\nmounted=1\ndesktop=base\n", ""))
        assertEquals("base", baseStatus.desktopState)
    }

    @Test fun serviceCheckNeverMatchesItsOwnShell() {
        val script = NetHunterCore.serviceCheckScript()
        val shell = "/bin/bash -lc $script"
        fun spec(id: String) = NetHunterCore.SERVICES.first { it.id == id }
        fun running(id: String, cmdline: String) = Regex(spec(id).pgrepPattern).containsMatchIn(cmdline)
        for (svc in NetHunterCore.SERVICES) assertFalse(svc.id, Regex(svc.pgrepPattern).containsMatchIn(shell))
        assertTrue(running("tor", "/usr/bin/tor --defaults-torrc /usr/share/tor/tor-service-defaults-torrc"))
        assertTrue(running("ssh", "sshd: /usr/sbin/sshd [listener] 0 of 10-100 startups"))
        assertTrue(running("postgresql", "/usr/lib/postgresql/17/bin/postgres -D /var/lib/postgresql/17/main"))
        assertTrue(running("nginx", "nginx: master process nginx"))
        assertTrue(running("beef-xss", "ruby ./beef"))
        assertFalse(running("tor", "/usr/bin/torsocks curl"))
        assertTrue(NetHunterCore.serviceCommand(spec("ssh"), true).contains("command -v sshd"))
        assertTrue(NetHunterCore.serviceCommand(spec("ssh"), true).contains("rc-service sshd start"))
    }

    @Test fun netHunterCoreDuckyMacAndSearchSploit() {
        val actions = NetHunterCore.compileDuckyScript("REM test\nDELAY 250\nGUI r\nSTRINGLN hi!\nENTER")
        assertTrue(actions.first().delayMs == 250)
        assertTrue(actions.any { it.modifier == 0x08 && it.keycode == 0x15 }) // GUI r
        assertTrue(actions.any { it.keycode == 0x28 }) // ENTER
        val hidCmd = NetHunterCore.buildHidg0ShellCommand(actions)
        assertTrue(hidCmd.contains("/dev/hidg0"))
        assertTrue(hidCmd.contains("sleep 0.250"))

        val mac = NetHunterCore.generateMacWithOui("F0:18:98")
        assertTrue(mac.startsWith("F0:18:98:"))
        assertTrue(NetHunterCore.isValidMac(mac))
        assertFalse(NetHunterCore.isValidMac("not-a-mac"))
        assertTrue(NetHunterCore.isValidIface("wlan0"))
        assertFalse(NetHunterCore.isValidIface("wlan0;rm -rf /"))

        val hits = NetHunterCore.parseSearchSploitOutput(
            "Exploit Title | Path\n---------------------------------\nOpenSSH 8.2 - Test | linux/remote/50123.py\n",
        )
        assertEquals(1, hits.size)
        assertEquals("OpenSSH 8.2 - Test", hits[0].title)
        assertEquals("linux/remote/50123.py", hits[0].path)
    }

    @Test fun multiChrootUsbBackupScriptBatchesAndChecksSpace() {
        val vol = UsbBackup.Volume("/mnt/kaeru-backup", "ext4", totalKb = 64_000_000, freeKb = 50_000_000)
        val batch = UsbBackup.chrootsBackupScript(
            volume = vol,
            chroots = listOf(Chroot.KALI, Chroot.BLACKARCH, Chroot.PARROT),
            toolsDir = "/system_ext/bin",
            compress = true,
            lockAfter = true,
        )
        assertTrue(batch.contains("for ID in kali blackarch parrot; do"))
        assertTrue(batch.contains("TOTAL_NEED"))
        assertTrue(batch.contains("ALL DONE (3 chroots backed up and verified)."))
        assertTrue(batch.contains("cryptsetup"))

        val single = UsbBackup.chrootsBackupScript(vol, listOf(Chroot.KALI), "/system_ext/bin", compress = true, lockAfter = false)
        assertTrue(single.contains("ID='kali'"))
    }
}
