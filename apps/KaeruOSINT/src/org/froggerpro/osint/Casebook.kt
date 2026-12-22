// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Casebook storage: notes are encrypted with an AES-256-GCM key that lives in the Android
// Keystore (hardware-backed where available, never exportable), so a copy of the app's
// files directory alone does not reveal them.
package org.froggerpro.osint

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object Casebook {
    private const val ALIAS = "kaeru_osint_casebook"
    private const val FILE = "casebook.enc"
    private const val LEGACY_FILE = "casebook.txt"
    private const val IV_LEN = 12
    private val lock = Any()
    private val seqGen = AtomicLong(0L)
    private var lastSeq = 0L

    /** Allocates a monotonically increasing revision token to keep async saves/wipes ordered. */
    fun nextSeq(): Long = seqGen.incrementAndGet()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    /** Loads the notes; migrates (and removes) a plaintext casebook.txt from older versions. */
    fun load(ctx: Context): String = synchronized(lock) {
        loadLocked(ctx.applicationContext)
    }

    private fun loadLocked(appCtx: Context): String {
        val f = File(appCtx.filesDir, FILE)
        val legacy = File(appCtx.filesDir, LEGACY_FILE)
        if (!f.exists() && legacy.exists()) {
            val text = legacy.readText()
            saveLocked(appCtx, text)
            if (legacy.exists()) check(legacy.delete())
            return text
        }
        if (!f.exists()) return ""
        return run {
            val bytes = f.readBytes()
            require(bytes.size >= IV_LEN + 16)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LEN))
            String(c.doFinal(bytes, IV_LEN, bytes.size - IV_LEN), Charsets.UTF_8)
        }
    }

    /** Encrypts and atomically replaces the casebook file. */
    fun save(ctx: Context, text: String) = synchronized(lock) {
        lastSeq = seqGen.incrementAndGet()
        saveLocked(ctx.applicationContext, text)
    }

    /**
     * Revision-guarded save: drops stale writes if a newer save, append, or wipe already committed.
     */
    fun saveRevision(ctx: Context, text: String, seq: Long): Boolean = synchronized(lock) {
        if (seq < lastSeq) return false
        lastSeq = seq
        saveLocked(ctx.applicationContext, text)
        true
    }

    private fun saveLocked(appCtx: Context, text: String) {
        val f = File(appCtx.filesDir, FILE)
        if (text.isEmpty()) {
            wipeLocked(appCtx)
            return
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(text.toByteArray(Charsets.UTF_8))
        val tmp = File(appCtx.filesDir, "$FILE.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(out)
            check(tmp.renameTo(f)) { "casebook save failed" }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /** Appends an entry cleanly to the encrypted casebook. */
    fun append(ctx: Context, entry: String) = synchronized(lock) {
        val appCtx = ctx.applicationContext
        val existing = loadLocked(appCtx).trimEnd()
        val combined = if (existing.isEmpty()) entry else "$existing\n\n---\n\n$entry"
        lastSeq = seqGen.incrementAndGet()
        saveLocked(appCtx, combined)
    }

    fun wipe(ctx: Context) = synchronized(lock) {
        lastSeq = seqGen.incrementAndGet()
        wipeLocked(ctx.applicationContext)
    }

    fun wipeRevision(ctx: Context, seq: Long): Boolean = synchronized(lock) {
        if (seq < lastSeq) return false
        lastSeq = seq
        wipeLocked(ctx.applicationContext)
        true
    }

    private fun wipeLocked(appCtx: Context) {
        val files = requireNotNull(appCtx.filesDir.listFiles())
        for (candidate in files) {
            if (candidate.name == FILE || candidate.name == LEGACY_FILE ||
                (candidate.name.startsWith("$FILE.") && candidate.name.endsWith(".tmp"))) {
                check(candidate.delete() || !candidate.exists())
            }
        }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
    }
}
