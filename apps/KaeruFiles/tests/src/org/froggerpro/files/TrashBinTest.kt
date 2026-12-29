// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrashBinTest {
    private fun <T> temp(block: suspend (File, TrashBin) -> T) {
        val dir = Files.createTempDirectory("trash").toFile()
        try { runBlocking { block(dir, TrashBin(File(dir, TrashBin.FOLDER))) } } finally { dir.deleteRecursively() }
    }

    @Test
    fun deletedFileComesBackWhereItWas() = temp { dir, bin ->
        val f = File(dir, "docs/a b.txt").apply { parentFile!!.mkdirs(); writeText("hello") }
        bin.put(f, 1000L).getOrThrow()
        assertFalse(f.exists())
        val item = bin.list().single()
        assertEquals("a b.txt", item.name)
        assertEquals(f.absolutePath, item.origin.path)
        assertEquals(1000L, item.deletedAtMs)
        assertEquals(f.absolutePath, bin.restore(item).getOrThrow().path)
        assertEquals("hello", f.readText())
        assertTrue(bin.list().isEmpty())
    }

    @Test
    fun restoreNeverOverwritesANewerFile() = temp { dir, bin ->
        val f = File(dir, "a.txt").apply { writeText("old") }
        bin.put(f, 1L).getOrThrow()
        f.writeText("new")
        val back = bin.restore(bin.list().single()).getOrThrow()
        assertEquals("new", f.readText())
        assertEquals("old", back.readText())
        assertEquals("a_1.txt", back.name)
    }

    @Test
    fun restoreMakesTheMissingFolderAgain() = temp { dir, bin ->
        val f = File(dir, "x/y/a.txt").apply { parentFile!!.mkdirs(); writeText("1") }
        bin.put(f, 1L).getOrThrow()
        File(dir, "x").deleteRecursively()
        bin.restore(bin.list().single()).getOrThrow()
        assertEquals("1", f.readText())
    }

    @Test
    fun foldersAndSameNamesAreKeptApart() = temp { dir, bin ->
        repeat(2) { n ->
            File(dir, "box/in.txt").apply { parentFile!!.mkdirs(); writeText("$n") }
            bin.put(File(dir, "box"), 5L).getOrThrow()
        }
        assertEquals(2, bin.list().size)
        assertEquals(setOf("0", "1"), bin.list().map { File(it.stored, "in.txt").readText() }.toSet())
    }

    @Test
    fun onlyOldItemsAreRemoved() = temp { dir, bin ->
        val day = 86_400_000L
        for ((n, t) in listOf("old" to 0L, "new" to 5 * day)) bin.put(File(dir, n).apply { writeText(n) }, t).getOrThrow()
        assertEquals(1, bin.removeOlderThan(30 * day, now = 31 * day))
        assertEquals("new", bin.list().single().name)
        assertEquals(0, bin.removeOlderThan(30 * day, now = 0L))
    }

    @Test
    fun trashItselfAndItsParentsCannotGoIntoTheTrash() = temp { dir, bin ->
        bin.put(File(dir, "a").apply { writeText("a") }, 1L).getOrThrow()
        assertTrue(bin.contains(bin.list().single().stored))
        assertTrue(bin.put(bin.list().single().stored, 2L).isFailure)
        assertTrue(bin.put(dir, 2L).isFailure)
        assertEquals(1, bin.list().size)
    }

    @Test
    fun aBrokenEntryIsSkippedAndEmptyClearsAll() = temp { dir, bin ->
        bin.put(File(dir, "a").apply { writeText("a") }, 1L).getOrThrow()
        File(dir, TrashBin.FOLDER + "/junk").mkdirs()
        assertEquals("a", bin.list().single().name)
        bin.remove(bin.list().single()).getOrThrow()
        assertTrue(bin.list().isEmpty())
        bin.put(File(dir, "b").apply { writeText("b") }, 1L).getOrThrow()
        bin.empty().getOrThrow()
        assertTrue(bin.list().isEmpty())
        assertNull(File(dir, TrashBin.FOLDER).listFiles()?.firstOrNull { it.isDirectory })
    }
}
