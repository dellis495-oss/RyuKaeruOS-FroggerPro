// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Vault session manager for KaeruNotes supporting KNV1, KNV2 (YubiKey), dual-slot Duress KNV2,
// covert panic trigger on decoy unlock, and deterministic ryu-shared sync with 0600 backup.
package org.froggerpro.notes

import android.content.Context
import android.hardware.usb.UsbManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.froggerpro.common.CovertPanic
import org.froggerpro.common.VaultFiles
import org.froggerpro.notes.core.NoteEntry
import org.froggerpro.notes.core.NotesSync
import org.froggerpro.notes.core.NotesVault
import org.froggerpro.notes.core.NotesVaultCodec
import org.froggerpro.notes.core.NotesVaultOpenResult
import org.froggerpro.notes.core.NotesYubiKey

private const val YUBICO_VID = 0x1050

/** Detects an attached USB-C YubiKey (VID 0x1050), or returns null if absent. */
internal fun detectUsbYubiKey(ctx: Context): String? = runCatching {
    val mgr = ctx.getSystemService(UsbManager::class.java) ?: return@runCatching null
    val dev = mgr.deviceList.values.firstOrNull { it.vendorId == YUBICO_VID } ?: return@runCatching null
    val label = dev.productName?.takeIf { it.isNotBlank() } ?: "YubiKey"
    "$label (1050:${"%04x".format(dev.productId)})"
}.getOrNull()

private fun ensureOwnerOnly(file: File) {
    runCatching {
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
    }
}

private fun writeNotesAtomic0600(file: File, bytes: ByteArray) {
    if (Files.isSymbolicLink(file.toPath())) throw IOException("Refusing symlink notes vault path")
    VaultFiles.writeAtomic(file, bytes)
    ensureOwnerOnly(file)
}

class NotesVaultSession(
    val file: File,
    private val context: Context,
) {
    var value: NotesVault? by mutableStateOf(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    var exists by mutableStateOf(file.isFile)
        private set
    /** What the UI shows: always false in a decoy session, where "dual slot" would give the real one away. */
    var hasDualSlots by mutableStateOf(false)
        private set

    // Internal only — never surfaced directly in UI copy or notifications.
    private var openResult: NotesVaultOpenResult? = null
    private var rawSnapshot: ByteArray? = null
    private var passphrase: String = ""
    private var lockGen = 0L
    private var writeSeq = 0L
    private var committedSeq = 0L

    /** True only when unlocked with the decoy slot (never sealed again or synced: that would reach the real slot). */
    val isDecoySession: Boolean
        get() = openResult?.isDuress == true

    fun unlock(pass: String, repeat: String, onOpen: (NotesVault) -> Unit = {}) {
        if (busy) return
        val creating = !file.isFile
        error = (if (creating) VaultFiles.newPassphraseProblem(pass, repeat) else null).orEmpty()
        if (error.isNotEmpty()) return
        val gen = lockGen
        busy = true
        SCOPE.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    if (Files.isSymbolicLink(file.toPath())) {
                        throw IOException("Refusing symlink notes vault file")
                    }
                    if (creating) {
                        val fresh = NotesVault()
                        val bytes = NotesVaultCodec.encrypt(fresh, pass)
                        writeNotesAtomic0600(file, bytes)
                        val res = NotesVaultOpenResult(fresh, isDuress = false, hasDualSlots = false, format = "KNV1")
                        Pair(res, bytes)
                    } else {
                        val bytes = file.readBytes()
                        val res = NotesYubiKey.decryptOpen(bytes, pass, hmacResponse = null)
                        if (res.isDuress) CovertPanic.trigger(context)
                        Pair(res, bytes)
                    }
                }
            }
            busy = false
            exists = file.isFile
            if (gen != lockGen) return@launch
            outcome.onSuccess { (res, bytes) ->
                passphrase = pass
                openResult = res
                rawSnapshot = bytes
                hasDualSlots = res.hasDualSlots && !res.isDuress
                value = res.vault
                error = ""
                onOpen(res.vault)
            }.onFailure { err ->
                val msg = err.message ?: ""
                error = if (msg.contains("YubiKey", ignoreCase = true)) {
                    "Wrong passphrase, wrong YubiKey, or tampered vault"
                } else if (creating) {
                    msg.ifBlank { "Could not create notebook" }
                } else {
                    "Wrong passphrase or tampered vault"
                }
            }
        }
    }

    fun update(change: (NotesVault) -> NotesVault, done: (String?) -> Unit = {}) {
        val current = value ?: return
        val next = change(current)
        val pass = passphrase
        val gen = lockGen
        val seq = ++writeSeq
        value = next
        SCOPE.launch {
            val failure = WRITES.withLock {
                if (seq < committedSeq || gen != lockGen) return@withLock null
                val activeOpen = openResult
                val prevRaw = rawSnapshot
                withContext(Dispatchers.IO) {
                    runCatching {
                        val newBytes = if (activeOpen != null && activeOpen.hasDualSlots && prevRaw != null) {
                            NotesYubiKey.updateDualSlot(prevRaw, activeOpen, next, pass)
                        } else {
                            NotesVaultCodec.encrypt(next, pass)
                        }
                        writeNotesAtomic0600(file, newBytes)
                        newBytes
                    }
                }.onSuccess { newBytes ->
                    if (gen == lockGen) rawSnapshot = newBytes
                    if (seq > committedSeq) committedSeq = seq
                }.exceptionOrNull()
            }
            done(failure?.let { "Not saved: ${it.message ?: it.javaClass.simpleName}" })
        }
    }

    /** Configures or replaces the dual-slot decoy notebook (only permitted from the primary session). */
    fun configureDuress(
        decoyPassphrase: String,
        decoyRepeat: String,
        decoyName: String,
        decoyNoteTitle: String,
        decoyNoteBody: String,
        done: (String?) -> Unit,
    ) {
        val activeVault = value ?: return done("Unlock notebook first")
        val problem = VaultFiles.newPassphraseProblem(decoyPassphrase, decoyRepeat)
        if (problem != null) return done(problem)
        if (decoyPassphrase == passphrase) return done("Secondary passphrase must differ from primary passphrase")
        if (isDecoySession) {
            // Sealing again would destroy the real slot. Say only what an ordinary write error says.
            return done("Failed: could not write the notebook file")
        }

        val primaryPass = passphrase
        val cleanName = decoyName.trim().ifBlank { "Personal Notes" }
        val notes = if (decoyNoteTitle.isNotBlank()) {
            listOf(NoteEntry(title = decoyNoteTitle.trim(), body = decoyNoteBody, template = "quick", tags = listOf("personal")))
        } else {
            emptyList()
        }
        val decoyVault = NotesVault(name = cleanName, notes = notes)
        val gen = lockGen
        busy = true
        SCOPE.launch {
            val failure = WRITES.withLock {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val blob = NotesYubiKey.encryptWithDuress(activeVault, primaryPass, decoyVault, decoyPassphrase)
                        writeNotesAtomic0600(file, blob)
                        val reopened = NotesYubiKey.decryptOpen(blob, primaryPass)
                        withContext(Dispatchers.Main) {
                            if (gen == lockGen) { // a lock meanwhile must not get the opened vault back
                                rawSnapshot = blob
                                openResult = reopened
                                hasDualSlots = reopened.hasDualSlots
                            }
                        }
                    }.exceptionOrNull()
                }
            }
            busy = false
            done(failure?.let { "Failed: ${it.message ?: it.javaClass.simpleName}" })
        }
    }

    /** Deterministic cross-slot sync with `ryu_shared/sync/notes` and encrypted 0600 pre-sync backup. */
    fun syncWithShared(syncDir: File, deviceId: String = "android", done: (String) -> Unit) {
        if (value == null) return done("Unlock notebook first")
        val pass = passphrase
        val gen = lockGen
        val decoy = isDecoySession
        SCOPE.launch {
            val msg = WRITES.withLock {
                if (gen != lockGen) return@withLock "Session locked."
                val current = value ?: return@withLock "Session locked."
                val seenSeq = writeSeq
                val activeOpen = openResult
                val prevRaw = rawSnapshot
                withContext(Dispatchers.IO) {
                    runCatching {
                        val backup = if (file.isFile) {
                            NotesSync.writeEncryptedPreSyncBackup(file)
                        } else null
                        val ownName = "$deviceId.sync.knv"
                        val remotes = if (syncDir.isDirectory && !Files.isSymbolicLink(syncDir.toPath())) {
                            syncDir.listFiles().orEmpty().filter { f ->
                                !Files.isSymbolicLink(f.toPath()) &&
                                    Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS) &&
                                    f.name.endsWith(".knv") &&
                                    f.name != ownName
                            }.sortedBy { it.name }
                        } else {
                            emptyList()
                        }
                        val bakNote = backup?.let { "Backup: ${it.name}" } ?: "No existing notebook file"
                        if (decoy) {
                            // Never merge or export from a decoy session, but answer like a sync that found nothing readable.
                            return@runCatching if (remotes.isEmpty()) "$bakNote · No remote sync blobs in ryu-shared."
                            else "$bakNote · Merged 0/${remotes.size} (+0, 0 conflicts)."
                        }
                        var mergedRecords = NotesSync.toRecords(current, deviceId)
                        var updatedFromRemote = 0
                        var conflictsResolved = 0
                        var readableRemotes = 0
                        for (rf in remotes) {
                            val remoteVault = runCatching { NotesYubiKey.decryptAuto(rf.readBytes(), pass) }.getOrNull()
                                ?: continue
                            readableRemotes++
                            val remoteRecs = NotesSync.toRecords(remoteVault, rf.nameWithoutExtension)
                            val res = NotesSync.mergeRecords(mergedRecords, remoteRecs, vaultName = current.name)
                            mergedRecords = res.mergedRecords
                            updatedFromRemote += res.updatedFromRemote
                            conflictsResolved += res.conflictsResolved
                        }
                        val mergedVault = NotesVault(
                            name = current.name,
                            notes = mergedRecords.mapNotNull { if (!it.deleted) it.entry else null },
                        )
                        if (readableRemotes > 0) {
                            // Before the write, so an edit made from here on starts from the merged notebook.
                            withContext(Dispatchers.Main) {
                                if (gen != lockGen) throw IOException("session locked")
                                if (writeSeq != seenSeq) throw IOException("the notebook was edited meanwhile, sync again")
                                value = mergedVault
                            }
                            val updatedBytes = if (activeOpen != null && activeOpen.hasDualSlots && prevRaw != null) {
                                NotesYubiKey.updateDualSlot(prevRaw, activeOpen, mergedVault, pass)
                            } else {
                                NotesVaultCodec.encrypt(mergedVault, pass)
                            }
                            writeNotesAtomic0600(file, updatedBytes)
                            if (gen == lockGen) rawSnapshot = updatedBytes
                        }
                        if (syncDir.isDirectory || syncDir.mkdirs()) {
                            if (!Files.isSymbolicLink(syncDir.toPath())) {
                                val syncBlob = NotesVaultCodec.encrypt(mergedVault, pass)
                                writeNotesAtomic0600(File(syncDir, ownName), syncBlob)
                            }
                        }
                        if (remotes.isEmpty()) "$bakNote · No remote sync blobs in ryu-shared."
                        else "$bakNote · Merged $readableRemotes/${remotes.size} (+$updatedFromRemote, $conflictsResolved conflicts)."
                    }.getOrElse { "Sync failed: ${it.message ?: it.javaClass.simpleName}" }
                }
            }
            done(msg)
        }
    }

    fun lock() {
        lockGen++
        value = null
        openResult = null
        rawSnapshot?.fill(0)
        rawSnapshot = null
        passphrase = ""
        hasDualSlots = false
        error = ""
    }

    private companion object {
        val SCOPE = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val WRITES = Mutex()
    }
}
