// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RootFsTest {
    @Test fun normalizesPaths() {
        assertEquals("/", RootFs.normalize("/"))
        assertEquals("/", RootFs.normalize("/.."))
        assertEquals("/data", RootFs.normalize("/data/local/../"))
        assertEquals("/system/bin", RootFs.normalize("//system/./bin/"))
        assertEquals("/", RootFs.parent("/data"))
        assertEquals("/data/local", RootFs.child("/data", "local"))
    }

    @Test fun protectsCriticalPathsEvenWhenDisguised() {
        assertTrue(RootFs.isProtected("/"))
        assertTrue(RootFs.isProtected("/data/"))
        assertTrue(RootFs.isProtected("/data/local/../data"))
        assertTrue(RootFs.isProtected("/system/../system"))
        assertTrue(RootFs.isProtected("/data/adb"))
        assertFalse(RootFs.isProtected("/data/local/tmp"))
        assertFalse(RootFs.isProtected("/data/data/com.example"))
    }

    @Test fun rejectsUnsafeNames() {
        assertTrue(RootFs.validName("notes.txt"))
        assertFalse(RootFs.validName(""))
        assertFalse(RootFs.validName(".."))
        assertFalse(RootFs.validName("a/b"))
        assertFalse(RootFs.validName("line\nbreak"))
        assertTrue(RootFs.validMode("644"))
        assertTrue(RootFs.validMode("0755"))
        assertFalse(RootFs.validMode("999"))
        assertFalse(RootFs.validMode("644; reboot"))
    }

    @Test fun mapsSharedStorageToInitView() {
        assertEquals("/data/media/0/Download/a.txt", RootFs.fromAppStorage(File("/storage/emulated/0/Download/a.txt")))
        assertEquals("/data/media/0", RootFs.fromAppStorage(File("/sdcard")))
        assertTrue(RootFs.isProtected("/storage/emulated/0/Android/data/"))
        assertFalse(RootFs.isProtected("/storage/emulated/0/Android/data/x.y"))
        assertEquals("/data/local/tmp/x", RootFs.fromAppStorage(File("/data/local/tmp/x")))
        assertEquals("/storage/emulated/01/x", RootFs.fromAppStorage(File("/storage/emulated/01/x")))
    }

    @Test fun listingMarkerInsideFilenameDoesNotEndTheListing() {
        val output = """
            regular file|5|10|-rw-r--r--|root|root|before@@KAERU_LINKS@@after
            regular file|8|11|-rw-r--r--|root|root|second
            symbolic link|6|12|lrwxrwxrwx|root|root|shortcut
            @@KAERU_LINKS@@
            1|shortcut
            folder
        """.trimIndent()
        val entries = RootFs.parseListing("/tmp", output).associateBy { it.name }
        assertEquals(setOf("before@@KAERU_LINKS@@after", "second", "shortcut"), entries.keys)
        assertEquals("/tmp/before@@KAERU_LINKS@@after", entries["before@@KAERU_LINKS@@after"]?.path)
        assertEquals("folder", entries["shortcut"]?.linkTarget)
        assertTrue(entries.getValue("shortcut").opensAsDir)
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsListingWithoutSectionBoundary() {
        RootFs.parseListing("/tmp", "regular file|5|10|-rw-r--r--|root|root|partial")
    }
}
