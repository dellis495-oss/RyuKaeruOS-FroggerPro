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

    @Test fun onlyParrotIsRootOnly() {
        assertTrue(Chroot.PARROT.rootOnly)
        for (c in listOf(Chroot.KALI, Chroot.BLACKARCH, Chroot.ALPINE)) assertFalse(c.rootOnly)
    }

    @Test fun storeResolvesParrotId() {
        assertEquals(Chroot.PARROT, Store.chroot("parrot"))
    }

    @Test fun parrotUsesApt() {
        assertTrue(Pkg.install(Chroot.PARROT, "nmap").startsWith("apt install -- "))
        assertTrue(Pkg.everything(Chroot.PARROT).contains("parrot-tools-full"))
        assertTrue(Pkg.everything(Chroot.KALI).contains("kali-linux-everything"))
    }
}
