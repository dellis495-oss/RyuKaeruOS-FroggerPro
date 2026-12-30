// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Cross-slot deterministic vault sync for KaeruPass (Shared Contract #27 §3).
// Entries carry (id, updatedAt epoch ms, deleted tombstone, deviceId). Merge is deterministic
// by (updatedAt, deviceId); always writes an encrypted pre-sync backup (0600, symlink-refused).
package org.froggerpro.pass.core

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant

data class SyncRecord(
    val id: String,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val deviceId: String,
    val entry: PassEntry? = null,
)

data class SyncMergeResult(
    val merged: List<SyncRecord>,
    val vault: PassVault,
    val added: Int,
    val updated: Int,
    val deleted: Int,
)

object VaultSyncEngine {
    const val SHARED_SYNC_REL = "ryu-shared/sync/pass"

    /** Deterministic LWW comparison by `(updatedAt, deviceId)`. */
    fun compareRecords(a: SyncRecord, b: SyncRecord): Int {
        val byTime = a.updatedAt.compareTo(b.updatedAt)
        if (byTime != 0) return byTime
        return a.deviceId.compareTo(b.deviceId)
    }

    /** Merges local and remote [SyncRecord] lists deterministically, preserving tombstones. */
    fun mergeRecords(
        local: List<SyncRecord>,
        remote: List<SyncRecord>,
        vaultName: String = "Field Vault",
    ): SyncMergeResult {
        val localMap = local.associateBy { it.id }
        val all = LinkedHashMap<String, SyncRecord>()
        for (rec in local) {
            val prev = all[rec.id]
            if (prev == null || compareRecords(rec, prev) >= 0) all[rec.id] = rec
        }
        var added = 0
        var updated = 0
        var deleted = 0
        for (rec in remote) {
            val prev = all[rec.id]
            if (prev == null) {
                all[rec.id] = rec
                if (rec.deleted) deleted++ else added++
            } else if (compareRecords(rec, prev) > 0) {
                all[rec.id] = rec
                if (rec.deleted && !prev.deleted) deleted++
                else if (!rec.deleted && localMap[rec.id]?.deleted == true) added++
                else updated++
            }
        }
        val merged = all.values.sortedBy { it.id }
        val liveEntries = merged.mapNotNull { if (!it.deleted) it.entry else null }
        val nowIso = PassVaultCodec.utcNow()
        return SyncMergeResult(
            merged = merged,
            vault = PassVault(name = vaultName, entries = liveEntries, updatedUtc = nowIso),
            added = added,
            updated = updated,
            deleted = deleted,
        )
    }

    /** Builds [SyncRecord]s from a [PassVault], preserving any existing tombstones. */
    fun toSyncRecords(vault: PassVault, deviceId: String, tombstones: List<SyncRecord> = emptyList()): List<SyncRecord> {
        val out = LinkedHashMap<String, SyncRecord>()
        for (e in vault.entries) {
            val ts = parseIsoEpochMs(e.updatedUtc)
            out[e.id] = SyncRecord(id = e.id, updatedAt = ts, deleted = false, deviceId = deviceId, entry = e)
        }
        for (t in tombstones) {
            if (!t.deleted) continue
            val prev = out[t.id]
            if (prev == null || compareRecords(t, prev) > 0) out[t.id] = t
        }
        return out.values.sortedBy { it.id }
    }

    /** Contract backup filename: `<baseName>.pre-sync-<epoch_s>.bak`. */
    fun preSyncBackupName(baseName: String, epochSec: Long = Instant.now().epochSecond): String {
        val clean = baseName.replace('/', '_').replace('\\', '_').ifBlank { "vault" }
        return "$clean.pre-sync-$epochSec.bak"
    }

    /** Writes encrypted vault bytes to `<vaultDir>/<name>.pre-sync-<epoch_s>.bak` with 0600 perms, refusing symlinks. */
    fun writePreSyncBackup(vaultFile: File, encryptedBytes: ByteArray, epochSec: Long = Instant.now().epochSecond): File {
        val vaultPath = vaultFile.toPath()
        if (Files.isSymbolicLink(vaultPath)) throw IOException("Refusing to back up symlink: ${vaultFile.name}")
        val dir = vaultFile.absoluteFile.parentFile ?: throw IOException("No parent directory for ${vaultFile.name}")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.name}")
        val backup = File(dir, preSyncBackupName(vaultFile.name, epochSec))
        val backupPath = backup.toPath()
        if (Files.isSymbolicLink(backupPath)) throw IOException("Refusing to overwrite symlink: ${backup.name}")
        val tmp = File.createTempFile(".${backup.name}.", ".tmp", dir)
        try {
            Files.write(tmp.toPath(), encryptedBytes)
            setOwnerOnlyPerms(tmp)
            Files.move(tmp.toPath(), backupPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            setOwnerOnlyPerms(backup)
            return backup
        } finally {
            tmp.delete()
        }
    }

    /** Serializes sync records as JSON for encrypted storage under `ryu-shared/sync/pass/`. */
    fun serializeRecords(records: List<SyncRecord>, deviceId: String): String {
        val map = linkedMapOf(
            "v" to 1,
            "deviceId" to deviceId,
            "records" to records.map { r ->
                linkedMapOf(
                    "id" to r.id,
                    "updatedAt" to r.updatedAt,
                    "deleted" to r.deleted,
                    "deviceId" to r.deviceId,
                    "entry" to r.entry?.let { e ->
                        linkedMapOf(
                            "id" to e.id,
                            "title" to e.title,
                            "username" to e.username,
                            "password" to e.password,
                            "url" to e.url,
                            "totp_uri" to e.totpUri,
                            "ssh_key" to e.sshKey,
                            "notes" to e.notes,
                            "group" to e.group,
                            "tags" to e.tags,
                            "created_utc" to e.createdUtc,
                            "updated_utc" to e.updatedUtc,
                        )
                    },
                )
            },
        )
        return MiniJson.stringify(map)
    }

    @Suppress("UNCHECKED_CAST")
    fun parseRecords(json: String): List<SyncRecord> {
        val root = MiniJson.parse(json) as? Map<String, Any?> ?: error("Malformed sync envelope")
        val raw = root["records"] as? List<*> ?: return emptyList()
        return raw.mapNotNull { item ->
            val m = item as? Map<String, Any?> ?: return@mapNotNull null
            val id = (m["id"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val updatedAt = (m["updatedAt"] as? Number)?.toLong() ?: 0L
            val deleted = m["deleted"] as? Boolean ?: false
            val deviceId = (m["deviceId"] as? String)?.ifBlank { "unknown" } ?: "unknown"
            val entryMap = m["entry"] as? Map<String, Any?>
            val entry = if (!deleted && entryMap != null) {
                val rawTags = entryMap["tags"]
                val tags = when (rawTags) {
                    is List<*> -> rawTags.mapNotNull { it?.toString()?.trim() }.filter { it.isNotEmpty() }
                    else -> emptyList()
                }
                PassEntry(
                    id = id,
                    title = (entryMap["title"] as? String)?.takeIf { it.isNotEmpty() } ?: "Untitled",
                    username = entryMap["username"] as? String ?: "",
                    password = entryMap["password"] as? String ?: "",
                    url = entryMap["url"] as? String ?: "",
                    totpUri = entryMap["totp_uri"] as? String ?: "",
                    sshKey = entryMap["ssh_key"] as? String ?: "",
                    notes = entryMap["notes"] as? String ?: "",
                    group = (entryMap["group"] as? String)?.takeIf { it.isNotEmpty() } ?: "General",
                    tags = tags,
                    createdUtc = (entryMap["created_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: PassVaultCodec.utcNow(),
                    updatedUtc = (entryMap["updated_utc"] as? String)?.takeIf { it.isNotEmpty() } ?: PassVaultCodec.utcNow(),
                )
            } else null
            SyncRecord(id = id, updatedAt = updatedAt, deleted = deleted, deviceId = deviceId, entry = entry)
        }
    }

    /** Reads all non-symlink encrypted `.sync.kpv` blobs from [syncDir] (excluding [ownFileName]). */
    fun listRemoteSyncFiles(syncDir: File, ownFileName: String): List<File> {
        if (!syncDir.isDirectory || Files.isSymbolicLink(syncDir.toPath())) return emptyList()
        return syncDir.listFiles().orEmpty().filter { f ->
            !Files.isSymbolicLink(f.toPath()) &&
                Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                f.name.endsWith(".kpv") &&
                f.name != ownFileName
        }.sortedBy { it.name }
    }

    /** Writes an encrypted sync blob safely (0600 perms, atomic rename, symlink refusal). */
    fun writeEncryptedSyncFile(target: File, encryptedBytes: ByteArray) {
        val targetPath = target.toPath()
        if (Files.isSymbolicLink(targetPath)) throw IOException("Refusing to write symlink: ${target.name}")
        val dir = target.absoluteFile.parentFile ?: throw IOException("No directory for ${target.name}")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create ${dir.name}")
        val tmp = File.createTempFile(".${target.name}.", ".tmp", dir)
        try {
            Files.write(tmp.toPath(), encryptedBytes)
            setOwnerOnlyPerms(tmp)
            Files.move(tmp.toPath(), targetPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            setOwnerOnlyPerms(target)
        } finally {
            tmp.delete()
        }
    }

    private fun setOwnerOnlyPerms(file: File) {
        runCatching {
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
    }

    private fun parseIsoEpochMs(iso: String): Long =
        runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
}
