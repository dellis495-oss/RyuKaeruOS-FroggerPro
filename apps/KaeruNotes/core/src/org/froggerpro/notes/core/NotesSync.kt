// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Conflict-safe cross-slot vault sync for KaeruNotes (Shared Contract #27).
package org.froggerpro.notes.core

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant

data class SyncNoteRecord(
    val id: String,
    val updatedAt: Long,     // epoch ms
    val deleted: Boolean,
    val deviceId: String,
    val entry: NoteEntry? = null,
)

data class SyncMergeResult(
    val mergedRecords: List<SyncNoteRecord>,
    val mergedVault: NotesVault,
    val updatedFromRemote: Int,
    val conflictsResolved: Int,
)

object NotesSync {
    const val SHARED_SYNC_REL = "ryu_shared/sync/notes"

    fun parseUpdatedAtMs(entry: NoteEntry): Long =
        runCatching { Instant.parse(entry.updatedUtc).toEpochMilli() }.getOrDefault(0L)

    fun toRecords(vault: NotesVault, deviceId: String, tombstones: Map<String, Pair<Long, String>> = emptyMap()): List<SyncNoteRecord> {
        val out = LinkedHashMap<String, SyncNoteRecord>()
        for (n in vault.notes) {
            out[n.id] = SyncNoteRecord(n.id, parseUpdatedAtMs(n), deleted = false, deviceId = deviceId, entry = n)
        }
        for ((id, info) in tombstones) {
            val (ts, dev) = info
            val existing = out[id]
            if (existing == null || compareVersion(ts, dev, existing.updatedAt, existing.deviceId) > 0) {
                out[id] = SyncNoteRecord(id, ts, deleted = true, deviceId = dev, entry = null)
            }
        }
        return out.values.toList()
    }

    /** Deterministic ordering by `(updatedAt, deviceId)`. */
    fun compareVersion(aTime: Long, aDev: String, bTime: Long, bDev: String): Int {
        val t = aTime.compareTo(bTime)
        return if (t != 0) t else aDev.compareTo(bDev)
    }

    fun mergeRecords(
        local: List<SyncNoteRecord>,
        remote: List<SyncNoteRecord>,
        vaultName: String = "Field Notebook",
    ): SyncMergeResult {
        val byId = LinkedHashMap<String, SyncNoteRecord>()
        for (r in local) {
            val prev = byId[r.id]
            if (prev == null || compareVersion(r.updatedAt, r.deviceId, prev.updatedAt, prev.deviceId) > 0) {
                byId[r.id] = r
            }
        }
        var updatedFromRemote = 0
        var conflicts = 0
        for (r in remote) {
            val prev = byId[r.id]
            if (prev == null) {
                byId[r.id] = r
                updatedFromRemote++
            } else {
                val cmp = compareVersion(r.updatedAt, r.deviceId, prev.updatedAt, prev.deviceId)
                if (prev.updatedAt != r.updatedAt || prev.deleted != r.deleted || prev.entry != r.entry) {
                    if (prev.deviceId != r.deviceId) conflicts++
                }
                if (cmp > 0) {
                    byId[r.id] = r
                    updatedFromRemote++
                }
            }
        }
        val mergedList = byId.values.sortedBy { it.id }
        val liveNotes = mergedList.mapNotNull { rec -> if (!rec.deleted) rec.entry else null }
        val vault = NotesVault(name = vaultName, notes = liveNotes, updatedUtc = NotesVaultCodec.utcNow())
        return SyncMergeResult(mergedList, vault, updatedFromRemote, conflicts)
    }

    /**
     * Writes an encrypted pre-merge backup (`<name>.pre-sync-<ts>.bak`, mode `0600`) before overwriting
     * an existing vault file. Refuses symlinks on both source and destination directory/file.
     */
    fun writeEncryptedPreSyncBackup(
        encryptedVaultFile: File,
        backupDir: File = encryptedVaultFile.parentFile ?: File("."),
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): File {
        require(!Files.isSymbolicLink(encryptedVaultFile.toPath())) { "Refusing symlink vault file" }
        require(encryptedVaultFile.isFile) { "Vault file does not exist: ${encryptedVaultFile.name}" }
        if (!backupDir.exists()) backupDir.mkdirs()
        require(!Files.isSymbolicLink(backupDir.toPath())) { "Refusing symlink backup directory" }

        val target = File(backupDir, "${encryptedVaultFile.name}.pre-sync-$nowEpochSec.bak")
        require(!Files.isSymbolicLink(target.toPath())) { "Refusing symlink backup target" }
        val bytes = encryptedVaultFile.readBytes()
        require(bytes.size >= 4 && (bytes.copyOfRange(0, 4).contentEquals(NotesVaultCodec.MAGIC) || NotesYubiKey.isKnv2(bytes))) {
            "Refusing to back up unrecognized non-encrypted vault file"
        }
        FileOutputStream(target).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }
        runCatching {
            Files.setPosixFilePermissions(target.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
        return target
    }
}
