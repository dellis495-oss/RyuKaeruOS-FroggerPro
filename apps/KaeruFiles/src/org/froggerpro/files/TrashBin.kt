// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.files

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Deleted files, kept so they can be put back. Each one has its own folder in [root]: `data/<name>`
 * is the file or folder itself and `origin` says where it was. The files are only moved, not erased,
 * so Shred must be used for anything that has to be gone.
 */
class TrashBin(private val root: File) {
    data class Item(val id: String, val stored: File, val origin: File, val deletedAtMs: Long) {
        val name: String get() = stored.name
    }

    fun contains(file: File): Boolean {
        val path = file.canonicalPath
        val base = root.canonicalPath
        return path == base || path.startsWith(base + File.separator)
    }

    suspend fun put(file: File, now: Long = System.currentTimeMillis()): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(!contains(file)) { "Already in the trash" }
            require(!root.canonicalPath.startsWith(file.canonicalPath + File.separator)) { "This folder holds the trash" }
            check(root.isDirectory || root.mkdirs()) { "Could not make the trash folder" }
            File(root, ".nomedia").createNewFile() // keeps deleted pictures out of galleries
            val entry = generateSequence(0) { it + 1 }.map { File(root, "$now-$it") }.first { !it.exists() }
            val data = File(entry, DATA)
            check(data.mkdirs()) { "Could not make the trash folder" }
            try {
                File(entry, ORIGIN).writeText(file.absolutePath)
                FileOps.copyOrMove(file, data, move = true).getOrThrow()
            } catch (e: Exception) {
                // A finished copy whose original is only partly removed must stay: it may be the only whole one.
                if (e.message?.startsWith("Copied to") != true) entry.deleteRecursively()
                throw e
            }
            Unit
        }
    }

    /** Newest first. Folders that are not a whole entry are left out. */
    fun list(): List<Item> = root.listFiles().orEmpty().mapNotNull { entry ->
        val time = entry.name.substringBefore('-').toLongOrNull() ?: return@mapNotNull null
        val stored = File(entry, DATA).listFiles()?.singleOrNull() ?: return@mapNotNull null
        val origin = runCatching { File(entry, ORIGIN).readText() }.getOrNull()?.takeIf { it.startsWith("/") } ?: return@mapNotNull null
        Item(entry.name, stored, File(origin), time)
    }.sortedByDescending { it.deletedAtMs }

    /** Puts it back where it was. Takes a new name if that place is in use again. */
    suspend fun restore(item: Item): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = item.origin.parentFile ?: error("No folder to restore to")
            check(dir.isDirectory || dir.mkdirs()) { "Could not make ${dir.path}" }
            val back = FileOps.copyOrMove(item.stored, dir, move = true).getOrThrow()
            File(root, item.id).deleteRecursively()
            back
        }
    }

    suspend fun remove(item: Item): Result<Unit> = FileOps.deletePath(File(root, item.id))

    suspend fun empty(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            root.listFiles().orEmpty().filter { it.isDirectory }.forEach { FileOps.deletePath(it).getOrThrow() }
        }
    }

    suspend fun removeOlderThan(ageMs: Long, now: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        list().filter { now - it.deletedAtMs > ageMs }.count { remove(it).isSuccess }
    }

    companion object {
        const val FOLDER = ".KaeruTrash"
        const val KEEP_MS = 30L * 86_400_000L
        private const val DATA = "data"
        private const val ORIGIN = "origin"
    }
}
