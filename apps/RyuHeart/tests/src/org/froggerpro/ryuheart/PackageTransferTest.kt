// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import org.junit.Assert.*
import org.junit.Test

class PackageTransferTest {
    @Test fun mapsSharedPathsAndSpaces() {
        for (root in listOf("/mnt/sdcard/", "/sdcard/", "/storage/emulated/0/")) {
            assertEquals("/mnt/sdcard/Download/Test file.zip", transferPath(root + "Download/Test file.zip", Transfer.OTA))
        }
    }

    @Test fun rejectIncorrectTypeAndParentPaths() {
        assertNull(transferPath("/sdcard/Download/test.apk", Transfer.OTA))
        assertNull(transferPath("/sdcard/Download/../test.apk", Transfer.UPDATE))
        assertNull(transferPath("/data/test.zip", Transfer.OTA))
    }

    @Test fun separateInstallModes() {
        val file = "/sdcard/Download/Test.apk"
        assertTrue(transferCommand(Transfer.INSTALL, file, "", "").contains("adb -d install '"))
        val update = transferCommand(Transfer.UPDATE, file, "phone", "")
        assertTrue(update.contains("adb -s 'phone' install -r '"))
        assertFalse(update.contains("install -r -d"))
    }

    @Test fun checkDigestBeforeSideload() {
        val cmd = transferCommand(Transfer.OTA, "/sdcard/Download/ROM.zip", "", "a".repeat(64))
        assertTrue(cmd.indexOf("sha256sum") in 0 until cmd.indexOf("adb -d sideload"))
        assertTrue(runCatching { transferCommand(Transfer.OTA, "/sdcard/a.zip", "", "123") }.isFailure)
    }
}
