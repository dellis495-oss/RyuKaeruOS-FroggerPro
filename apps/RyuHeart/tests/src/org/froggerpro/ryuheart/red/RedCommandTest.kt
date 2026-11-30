// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart.red

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.froggerpro.ryuheart.Chroot
import org.froggerpro.ryuheart.Role
import org.froggerpro.ryuheart.Root
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RedCommandTest {
    private val t = Target("t1", "192.168.1.20", TargetType.IP)
    private val p = EngPaths("/mnt/sdcard/Download/RyuHeart/engagements/Lab", "/data/media/0/Download/RyuHeart/engagements/Lab", true)
    private val nmap = Role.NETWORK.tools.first { it.exe == "nmap" }

    @Test fun safeNameIsOneSegment() {
        for (s in listOf("../../etc", "a/b", "  Home Lab ", "ラボ", "", "."))
            RedPaths.safeName(s).let { assertFalse(it, it.contains('/') || it == "." || it == ".." || it.isEmpty()) }
    }

    @Test fun nmapGetsXmlOutput() {
        val b = RedCommand.build(Chroot.KALI, nmap, t, p, "20261130-010203")
        assertTrue(b.command.contains("-oX"))
        assertEquals("/mnt/sdcard/Download/RyuHeart/engagements/Lab/192.168.1.20/nmap-20261130-010203.xml", b.nmapXml)
    }

    @Test fun outputIsTeed() = assertTrue(RedCommand.build(Chroot.KALI, nmap, t, p, "x").command.contains("| tee "))

    @Test fun targetStaysQuoted() {
        val evil = Target("t2", "a.com'\$(id)", TargetType.DOMAIN) // bypasses detect on purpose
        assertTrue(RedCommand.build(Chroot.KALI, nmap, evil, p, "x").command.contains(Root.q("a.com'\$(id)")))
    }

    @Test fun commandIsValidShell() {
        for (c in Chroot.values()) {
            val cmd = RedCommand.build(c, nmap, t, p, "x").command
            assertEquals(0, ProcessBuilder("/system/bin/sh", "-n", "-c", cmd).start().waitFor())
        }
    }

    @Test fun noTracePathsAreEphemeral() {
        val e = EngagementOps.create("Lab", emptyList(), "", 0)
        val ep = RedPaths.forEngagement(e, root = true, noTrace = true, prootRootfs = "/x")
        assertTrue(ep.chrootDir.startsWith(RedPaths.EPHEMERAL_CHROOT)); assertNull(ep.hostDir)
    }

    @Test fun prootPathsAreReadableWithoutRoot() {
        val e = EngagementOps.create("Lab", emptyList(), "", 0)
        val seg = "Lab-" + e.id.take(8)
        val ep = RedPaths.forEngagement(e, root = false, noTrace = false, prootRootfs = "/data/user/0/x/files/proot/kali")
        assertEquals("/root/engagements/$seg", ep.chrootDir)
        assertEquals("/data/user/0/x/files/proot/kali/root/engagements/$seg", ep.hostDir)
        assertFalse(ep.viaRoot)
    }

    @Test fun rootPathsUseIdSuffix() {
        val e = EngagementOps.create("Lab", emptyList(), "", 0)
        val seg = "Lab-" + e.id.take(8)
        val ep = RedPaths.forEngagement(e, root = true, noTrace = false, prootRootfs = "/x")
        assertEquals("${RedPaths.ROOT_CHROOT}/$seg", ep.chrootDir)
        assertEquals("${RedPaths.ROOT_HOST}/$seg", ep.hostDir)
    }

    @Test fun differentEngagementsGetDifferentFolders() {
        fun dir(n: String) = RedPaths.forEngagement(EngagementOps.create(n, emptyList(), "", 0), true, false, "/x").chrootDir
        assertTrue(dir("ラボ") != dir("テスト"))
        assertTrue(dir("Home Lab") != dir("Home/Lab"))
    }

    @Test fun ipv6UrlIsBracketed() {
        val b = RedCommand.build(Chroot.KALI, nmap, Target("t3", "::1", TargetType.IP), p, "x")
        assertTrue(b.command, b.command.contains("URL=" + Root.q("http://[::1]")))
    }

    @Test fun evilTargetIsValidShell() {
        val v = "a'\$(id)`id`\nb"
        val evil = Target("t4", v, TargetType.DOMAIN)
        for (c in Chroot.values()) {
            val cmd = RedCommand.build(c, nmap, evil, p, "x").command
            assertTrue(cmd.contains(Root.q(v)))
            assertEquals(0, ProcessBuilder("/system/bin/sh", "-n", "-c", cmd).start().waitFor())
        }
    }

    @Test fun urlTargetDerivesHost() {
        val v = "http://user@[::1]:8080/x"
        val cmd = RedCommand.build(Chroot.KALI, nmap, Target("t5", v, TargetType.URL), p, "x").command
        assertTrue(cmd.contains("TARGET=" + Root.q("::1")))
        assertTrue(cmd.contains("URL=" + Root.q(v)))
    }
}
