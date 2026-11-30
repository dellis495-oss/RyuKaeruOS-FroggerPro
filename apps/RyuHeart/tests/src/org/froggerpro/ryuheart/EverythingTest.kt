// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EverythingTest {
    @Test fun parseBytesTakesTrailingNumber() {
        assertEquals(12345L, Everything.parseBytes(Chroot.PARROT, "warning: foo\n12345\n"))
        assertEquals(500L, Everything.parseBytes(Chroot.KALI, "500"))
    }

    @Test fun parseBytesRejectsEmptyOrZeroOrGarbage() {
        assertNull(Everything.parseBytes(Chroot.PARROT, ""))
        assertNull(Everything.parseBytes(Chroot.PARROT, "0"))
        assertNull(Everything.parseBytes(Chroot.PARROT, "not a number"))
    }

    @Test fun gateBlocksParrotWithoutRoot() {
        assertEquals(R.string.parrot_needs_root, Everything.gate(Chroot.PARROT, ChrootStatus(exists = true, mounted = true), rootOk = false))
        assertEquals(R.string.parrot_needs_root, Everything.gate(Chroot.PARROT, ChrootStatus(exists = true, mounted = true), rootOk = null))
    }

    @Test fun gateRequiresCreateThenMount() {
        assertEquals(R.string.everything_need_create, Everything.gate(Chroot.KALI, null, rootOk = true))
        assertEquals(R.string.everything_need_create, Everything.gate(Chroot.KALI, ChrootStatus(exists = false), rootOk = true))
        assertEquals(R.string.everything_need_mount, Everything.gate(Chroot.KALI, ChrootStatus(exists = true, mounted = false), rootOk = true))
    }

    @Test fun gateAllowsWhenMounted() {
        assertNull(Everything.gate(Chroot.KALI, ChrootStatus(exists = true, mounted = true), rootOk = true))
        assertNull(Everything.gate(Chroot.PARROT, ChrootStatus(exists = true, mounted = true), rootOk = true))
    }

    @Test fun fallbackEstimatesExistForEveryChroot() {
        for (c in Chroot.values()) {
            assertNotNull(Everything.FALLBACK_GB[c])
            assertNotNull(Everything.FALLBACK_MINUTES[c])
        }
    }

    @Test fun sizeQueryMatchesPackageManager() {
        assertTrue(Everything.sizeQuery(Chroot.PARROT).contains("apt-get --print-uris"))
        assertTrue(Everything.sizeQuery(Chroot.BLACKARCH).contains("pacman -Sp"))
        assertTrue(Everything.sizeQuery(Chroot.ALPINE).contains("apk -s add"))
    }
}
