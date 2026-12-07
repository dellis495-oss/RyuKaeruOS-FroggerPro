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
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object Casebook {
    private const val ALIAS = "kaeru_osint_casebook"
    private const val FILE = "casebook.enc"
    private const val LEGACY_FILE = "casebook.txt"
    private const val IV_LEN = 12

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
    fun load(ctx: Context): String {
        val f = File(ctx.filesDir, FILE)
        val legacy = File(ctx.filesDir, LEGACY_FILE)
        if (!f.exists() && legacy.exists()) {
            val text = runCatching { legacy.readText() }.getOrDefault("")
            if (runCatching { save(ctx, text) }.isSuccess) legacy.delete()
            return text
        }
        if (!f.exists()) return ""
        return runCatching {
            val bytes = f.readBytes()
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LEN))
            String(c.doFinal(bytes, IV_LEN, bytes.size - IV_LEN), Charsets.UTF_8)
        }.getOrDefault("")
    }

    /** Encrypts and atomically replaces the casebook file. */
    fun save(ctx: Context, text: String) {
        val f = File(ctx.filesDir, FILE)
        if (text.isEmpty()) { wipe(ctx); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(text.toByteArray(Charsets.UTF_8))
        val tmp = File(ctx.filesDir, "$FILE.tmp")
        tmp.writeBytes(out)
        check(tmp.renameTo(f)) { "casebook save failed" }
    }

    /** Appends an entry cleanly to the encrypted casebook. */
    fun append(ctx: Context, entry: String) {
        val existing = load(ctx).trimEnd()
        val combined = if (existing.isEmpty()) entry else "$existing\n\n---\n\n$entry"
        save(ctx, combined)
    }

    fun wipe(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
        File(ctx.filesDir, "$FILE.tmp").delete()
        File(ctx.filesDir, LEGACY_FILE).delete()
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        }
    }
}
