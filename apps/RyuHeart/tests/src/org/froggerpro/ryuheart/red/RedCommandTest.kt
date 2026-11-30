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
        val ep = RedPaths.forEngagement(EngagementOps.create("Lab", emptyList(), "", 0), root = false, noTrace = false, prootRootfs = "/data/user/0/x/files/proot/kali")
        assertEquals("/root/engagements/Lab", ep.chrootDir)
        assertEquals("/data/user/0/x/files/proot/kali/root/engagements/Lab", ep.hostDir)
        assertFalse(ep.viaRoot)
    }
}
