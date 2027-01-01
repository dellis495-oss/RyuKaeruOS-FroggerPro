// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.froggerpro.veil.core.Endpoint
import org.froggerpro.veil.core.Server
import org.json.JSONObject

/** The server file holds a private key, so it is stored encrypted with a key that cannot leave this phone. */
class Profile(private val ctx: Context) {
    private val file = AtomicFile(File(ctx.noBackupFilesDir, "server"))

    val exists get() = file.baseFile.exists()

    fun save(text: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        val sealed = cipher.iv + cipher.doFinal(text.toByteArray())
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    /** Null when there is none or it cannot be opened any more. */
    fun load(): String? = runCatching {
        val sealed = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, sealed, 0, 12))
        String(cipher.doFinal(sealed, 12, sealed.size - 12))
    }.getOrNull()

    /** Whether the saved server is inside the home network, by address or by what its name leads to. */
    fun atHome(): Boolean = load()?.let { check(ctx, it).getOrNull() }?.endpoints.orEmpty().any { e ->
        val host = Endpoint.hostOf(e)
        Endpoint.isHome(host) || runCatching { InetAddress.getAllByName(host).any { Endpoint.isHome(it.hostAddress!!) } }.getOrDefault(false)
    }

    fun delete() {
        file.delete()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
        check(create) { "no key" }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setKeySize(256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    companion object {
        private const val ALIAS = "veil-server"

        /** The engine reads the file, so there is only one place that decides what is valid. */
        fun check(ctx: Context, text: String): Result<Server> = runCatching {
            require(text.length <= 32_000) { "This is not a server file." }
            val p = ProcessBuilder(Engine.program(ctx, "veil"), "check")
                .redirectError(File("/dev/null")).start()
            try {
                p.outputStream.use { it.write(text.toByteArray()) }
                val textOut = p.inputStream.bufferedReader().readText()
                if (!p.waitFor(5, TimeUnit.SECONDS)) {
                    p.destroyForcibly()
                    error("check timed out")
                }
                val r = JSONObject(textOut)
                r.optString("error").takeIf { it.isNotEmpty() }?.let { error("This file cannot be used: $it.") }
                fun list(name: String) = r.optJSONArray(name)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
                Server(list("addresses"), list("dns"), list("endpoints"), r.getBoolean("allV4"), r.getBoolean("allV6"))
            } finally {
                p.destroyForcibly()
            }
        }
    }
}
