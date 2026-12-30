// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Vault session manager for KaeruPass supporting KPV1, single-slot KPV2, dual-slot Duress KPV2,
// covert panic trigger on decoy unlock, and deterministic ryu-shared sync with 0600 backup.
package org.froggerpro.pass

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.froggerpro.common.VaultFiles
import org.froggerpro.pass.core.PassEntry
import org.froggerpro.pass.core.PassVault
import org.froggerpro.pass.core.PassVaultCodec
import org.froggerpro.pass.core.PassVaultOpenResult
import org.froggerpro.pass.core.VaultSyncEngine

/** Best-effort covert panic cleanup invoked silently when a decoy vault is unlocked. */
internal fun triggerCovertPanic(context: Context) {
    runCatching {
        val clip = context.getSystemService(ClipboardManager::class.java)
        if (clip != null) {
            if (Build.VERSION.SDK_INT >= 28) clip.clearPrimaryClip()
            else clip.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
    for (path in listOf("/system_ext/bin/kaeru-panic", "/system/bin/kaeru-panic")) {
        val bin = File(path)
        if (!Files.isSymbolicLink(bin.toPath()) && bin.isFile && bin.canExecute()) {
            runCatching {
                ProcessBuilder(bin.absolutePath, "--covert")
                    .redirectErrorStream(true)
                    .start()
            }
            return
        }
    }
}

private fun ensureOwnerOnly(file: File) {
    runCatching {
        Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
    }
}

private fun writeVaultAtomic0600(file: File, bytes: ByteArray) {
    if (Files.isSymbolicLink(file.toPath())) throw IOException("Refusing symlink vault path")
    VaultFiles.writeAtomic(file, bytes)
    ensureOwnerOnly(file)
}

class PassVaultSession(
    val file: File,
    private val context: Context,
) {
    var value: PassVault? by mutableStateOf(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    var exists by mutableStateOf(file.isFile)
        private set
    var hasDualSlots by mutableStateOf(false)
        private set

    // Internal only — never surfaced directly in UI copy or notifications.
    private var openResult: PassVaultOpenResult? = null
    private var rawSnapshot: ByteArray? = null
    private var passphrase: String = ""
    private var lockGen = 0L
    private var writeSeq = 0L
    private var committedSeq = 0L

    /** True only when unlocked with the decoy slot (used strictly to suppress duress setup UI). */
    val isDecoySession: Boolean
        get() = openResult?.isDuress == true

    fun unlock(pass: String, repeat: String, onOpen: (PassVault) -> Unit = {}) {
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
                        throw IOException("Refusing symlink vault file")
                    }
                    if (creating) {
                        val fresh = PassVault()
                        val bytes = PassVaultCodec.encrypt(fresh, pass)
                        writeVaultAtomic0600(file, bytes)
                        val res = PassVaultOpenResult(fresh, isDuress = false, hasDualSlots = false, format = "KPV1")
                        Triple(res, bytes, false)
                    } else {
                        val bytes = file.readBytes()
                        val res = PassVaultCodec.decryptOpen(bytes, pass, hmacResponse = null)
                        if (res.isDuress) triggerCovertPanic(context)
                        Triple(res, bytes, res.isDuress)
                    }
                }
            }
            busy = false
            exists = file.isFile
            if (gen != lockGen) return@launch
            outcome.onSuccess { (res, bytes, _) ->
                passphrase = pass
                openResult = res
                rawSnapshot = bytes
                hasDualSlots = res.hasDualSlots
                value = res.vault
                error = ""
                onOpen(res.vault)
            }.onFailure { err ->
                // Uniform failure message — never leak whether a decoy slot exists.
                val msg = err.message ?: ""
                error = if (msg.contains("YubiKey", ignoreCase = true)) {
                    "Wrong passphrase, wrong YubiKey, or tampered vault"
                } else if (creating) {
                    msg.ifBlank { "Could not create vault" }
                } else {
                    "Wrong passphrase or tampered vault"
                }
            }
        }
    }

    fun update(change: (PassVault) -> PassVault, done: (String?) -> Unit = {}) {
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
                            PassVaultCodec.updateDualSlot(prevRaw, activeOpen, next, pass)
                        } else {
                            PassVaultCodec.encrypt(next, pass)
                        }
                        writeVaultAtomic0600(file, newBytes)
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

    /** Configures or replaces the dual-slot decoy vault (only permitted from the primary session). */
    fun configureDuress(
        decoyPassphrase: String,
        decoyRepeat: String,
        decoyVaultName: String,
        decoyEntryTitle: String,
        decoyEntryUser: String,
        decoyEntryPassword: String,
        done: (String?) -> Unit,
    ) {
        val activeVault = value ?: return done("Unlock vault first")
        if (isDecoySession) return done("Operation unavailable")
        val problem = VaultFiles.newPassphraseProblem(decoyPassphrase, decoyRepeat)
        if (problem != null) return done(problem)
        if (decoyPassphrase == passphrase) return done("Secondary passphrase must differ from primary passphrase")

        val primaryPass = passphrase
        val cleanName = decoyVaultName.trim().ifBlank { "Personal Vault" }
        val entries = if (decoyEntryTitle.isNotBlank()) {
            listOf(
                PassEntry(
                    title = decoyEntryTitle.trim(),
                    username = decoyEntryUser.trim(),
                    password = decoyEntryPassword,
                    group = "General",
                ),
            )
        } else {
            emptyList()
        }
        val decoyVault = PassVault(name = cleanName, entries = entries)
        busy = true
        SCOPE.launch {
            val failure = WRITES.withLock {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val blob = PassVaultCodec.encryptWithDuress(activeVault, primaryPass, decoyVault, decoyPassphrase)
                        writeVaultAtomic0600(file, blob)
                        val reopened = PassVaultCodec.decryptOpen(blob, primaryPass)
                        rawSnapshot = blob
                        openResult = reopened
                        hasDualSlots = reopened.hasDualSlots
                    }.exceptionOrNull()
                }
            }
            busy = false
            done(failure?.let { "Failed: ${it.message ?: it.javaClass.simpleName}" })
        }
    }

    /** Deterministic cross-slot sync with `ryu-shared/sync/pass` and encrypted 0600 pre-sync backup. */
    fun syncWithShared(syncDir: File, deviceId: String = "android", done: (String) -> Unit) {
        val current = value ?: return done("Unlock vault first")
        val pass = passphrase
        val gen = lockGen
        if (isDecoySession) {
            // Never export or merge the real sync stream during a decoy session.
            done("Sync complete · no remote changes.")
            return
        }
        SCOPE.launch {
            val msg = WRITES.withLock {
                if (gen != lockGen) return@withLock "Session locked."
                val activeOpen = openResult
                val prevRaw = rawSnapshot
                withContext(Dispatchers.IO) {
                    runCatching {
                        val backup = if (file.isFile) {
                            VaultSyncEngine.writePreSyncBackup(file, file.readBytes())
                        } else null
                        val ownName = "$deviceId.sync.kpv"
                        val remotes = VaultSyncEngine.listRemoteSyncFiles(syncDir, ownName)
                        var mergedRecords = VaultSyncEngine.toSyncRecords(current, deviceId)
                        var totalAdded = 0
                        var totalUpdated = 0
                        var totalDeleted = 0
                        var readableRemotes = 0
                        for (rf in remotes) {
                            val remoteVault = runCatching { PassVaultCodec.decrypt(rf.readBytes(), pass) }.getOrNull()
                                ?: continue
                            readableRemotes++
                            val remoteRecs = VaultSyncEngine.toSyncRecords(remoteVault, rf.nameWithoutExtension)
                            val res = VaultSyncEngine.mergeRecords(mergedRecords, remoteRecs, vaultName = current.name)
                            mergedRecords = res.merged
                            totalAdded += res.added
                            totalUpdated += res.updated
                            totalDeleted += res.deleted
                        }
                        val mergedVault = PassVault(
                            name = current.name,
                            entries = mergedRecords.mapNotNull { if (!it.deleted) it.entry else null },
                        )
                        if (readableRemotes > 0) {
                            val updatedBytes = if (activeOpen != null && activeOpen.hasDualSlots && prevRaw != null) {
                                PassVaultCodec.updateDualSlot(prevRaw, activeOpen, mergedVault, pass)
                            } else {
                                PassVaultCodec.encrypt(mergedVault, pass)
                            }
                            writeVaultAtomic0600(file, updatedBytes)
                            if (gen == lockGen) rawSnapshot = updatedBytes
                            withContext(Dispatchers.Main) {
                                if (gen == lockGen) value = mergedVault
                            }
                        }
                        if (syncDir.isDirectory || syncDir.mkdirs()) {
                            if (!Files.isSymbolicLink(syncDir.toPath())) {
                                val syncBlob = PassVaultCodec.encrypt(mergedVault, pass)
                                VaultSyncEngine.writeEncryptedSyncFile(File(syncDir, ownName), syncBlob)
                            }
                        }
                        val bakNote = backup?.let { "Backup: ${it.name}" } ?: "No existing vault file"
                        if (remotes.isEmpty()) "$bakNote · No remote sync blobs in ryu-shared."
                        else "$bakNote · Merged $readableRemotes/${remotes.size} (+$totalAdded ~$totalUpdated -$totalDeleted)."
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
