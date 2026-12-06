// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ParrotChrootTest {
    @Test fun parrotEnumBasics() {
        assertEquals("parrot", Chroot.PARROT.id)
        assertEquals("Parrot", Chroot.PARROT.label)
        assertFalse(Chroot.PARROT.usesPacman)
        assertFalse(Chroot.PARROT.usesApk)
    }

    @Test fun aptChrootsAreKaliAndParrot() {
        assertTrue(Chroot.KALI.usesApt)
        assertTrue(Chroot.PARROT.usesApt)
        assertFalse(Chroot.BLACKARCH.usesApt)
        assertFalse(Chroot.ALPINE.usesApt)
    }

    @Test fun storeResolvesParrotId() {
        assertEquals(Chroot.PARROT, Store.chroot("parrot"))
    }

    @Test fun parrotUsesApt() {
        assertTrue(Pkg.install(Chroot.PARROT, "nmap").startsWith("apt install -- "))
        assertTrue(Pkg.everything(Chroot.PARROT).contains("parrot-tools-full"))
        assertTrue(Pkg.everything(Chroot.KALI).contains("kali-linux-everything"))
    }

    @Test fun aptToolPrefixesMatchDistro() {
        assertTrue(Chroot.PARROT.aptToolPrefixes.contains("parrot-tools-"))
        assertEquals(listOf("kali-tools-"), Chroot.KALI.aptToolPrefixes)
        assertTrue(Chroot.BLACKARCH.aptToolPrefixes.isEmpty())
        assertTrue(Chroot.ALPINE.aptToolPrefixes.isEmpty())
    }

    @Test fun parrotIndexUsesParrotPrefixesAndRecommends() = kotlinx.coroutines.runBlocking {
        var captured = ""
        val res = ChrootTools.indexTools(Chroot.PARROT) { script ->
            captured = script
            Root.Result(0, "G\tweb\tffuf\nD\tffuf\tFast web fuzzer\nB\tffuf\tffuf\n", "")
        }
        assertTrue(captured.contains("parrot-tools-"))
        assertFalse(captured.contains("--no-recommends"))
        assertTrue(captured.contains("Recommends"))
        val tools = res.getOrThrow()
        assertEquals(1, tools.size)
        assertEquals("ffuf", tools[0].pkg)
        assertTrue("web" in tools[0].categories)
    }

    @Test fun trimStorageSyncsAndTrimsEveryChroot() {
        for (c in Chroot.values()) {
            val cmd = Pkg.trimStorage(c)
            assertTrue(c.id, cmd.contains("sync"))
            assertTrue(c.id, cmd.contains("fstrim -v /"))
        }
        assertTrue(Pkg.trimStorage(Chroot.PARROT).contains("apt-get clean"))
        assertTrue(Pkg.trimStorage(Chroot.KALI).contains("apt-get clean"))
        assertTrue(Pkg.trimStorage(Chroot.BLACKARCH).contains("pacman -Scc"))
        assertTrue(Pkg.trimStorage(Chroot.ALPINE).contains("apk cache clean"))
    }
}
