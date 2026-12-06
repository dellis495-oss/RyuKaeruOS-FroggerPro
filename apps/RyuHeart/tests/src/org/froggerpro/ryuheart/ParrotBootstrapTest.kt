// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ParrotBootstrapTest {
    @Test fun parrotCreateCmdRemovesStagingEvenOnFailure() {
        val cmd = StandaloneBootstrap.parrotCreateCmd("/system_ext/bin/parrot-create.sh", "/system_ext/bin")
        assertTrue(cmd, cmd.startsWith("sh '/system_ext/bin/parrot-create.sh' '/data/local/chroots/parrot-oci' 32G; rc=\$?; rm -rf '/data/local/chroots/parrot-oci'; [ \$rc -eq 0 ] && "))
        assertTrue(cmd.contains("CHROOT=parrot sh /system_ext/bin/ba-enter.sh /bin/bash -lc "))
        assertTrue(cmd.contains("apt-get install -y --no-install-recommends curl git nmap tcpdump netcat-openbsd python3 ca-certificates openbox xterm fonts-dejavu-core xkb-data"))
    }

    @Test fun chooseParrotCreatePicksAScriptWithLayerSupport() {
        val rom = "/system_ext/bin/parrot-create.sh"
        assertEquals(rom, StandaloneBootstrap.chooseParrotCreate(rom, romHasMarker = true, localHasMarker = true))
        assertEquals("/data/local/chroots/parrot-create.sh", StandaloneBootstrap.chooseParrotCreate(rom, romHasMarker = false, localHasMarker = true))
        assertNull(StandaloneBootstrap.chooseParrotCreate(rom, romHasMarker = false, localHasMarker = false))
    }

    @Test fun standaloneInstallsParrotScripts() {
        assertTrue("parrot-create.sh" in StandaloneBootstrap.CHROOT_ASSETS)
        assertTrue("oci-apply-layers.sh" in StandaloneBootstrap.CHROOT_ASSETS)
    }

    @Test fun parrotExtractCmdRenamesOnlyAfterApt() {
        val cmd = ProotRuntime.parrotExtractCmd(
            "/h/oci-apply-layers.sh", File("/c/parrot-oci"),
            listOf(File("/c/parrot-oci/a.tar.gz"), File("/c/parrot-oci/b.tar.gz")), File("/f/proot/parrot"),
        )
        assertTrue(cmd, cmd.startsWith("(") && cmd.endsWith(")"))
        assertTrue(cmd, cmd.contains("sh '/h/oci-apply-layers.sh' '/f/proot/parrot.partial' '/c/parrot-oci/a.tar.gz' '/c/parrot-oci/b.tar.gz'"))
        assertTrue(cmd, cmd.indexOf("rm -rf '/c/parrot-oci'") in 0 until cmd.indexOf("[ -x '/f/proot/parrot.partial/usr/bin/apt' ]"))
        assertTrue(cmd, cmd.removeSuffix(")").trimEnd().endsWith("mv '/f/proot/parrot.partial' '/f/proot/parrot'"))
    }
}
