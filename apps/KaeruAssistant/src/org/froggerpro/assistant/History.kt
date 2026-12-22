// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal data class ChatMessage(val author: String, val text: String, val isError: Boolean = false)

/** Bounded local history. Attachment payloads, voice recordings and login links are excluded. */
internal object History {
    private const val ALIAS = "kaeru.chat.v1"
    private fun file(ctx: Context) = AtomicFile(File(ctx.noBackupFilesDir, "conversation.gcm"))
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    // Main and floating activities share one file, but may have different open chats.
    @Volatile private var revision = 0L
    class Window {
        @Volatile private var seen = revision
        fun stale() = seen != revision
        fun load(ctx: Context) = synchronized(History) {
            read(ctx).also { seen = revision }
        }
        fun persist(ctx: Context, items: List<List<ChatMessage>>, erase: Boolean = false) = synchronized(History) {
            check(erase || !stale())
            save(ctx, items)
            revision++
            seen = revision
        }
    }

    private fun read(ctx: Context): List<List<ChatMessage>> {
        val input = file(ctx)
        if (!input.baseFile.exists()) return emptyList()
        require(input.baseFile.length() in 28L..33_554_432L)
        val bytes = input.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOf(12)))
        val rows = JSONArray(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        // Legacy files contain one flat list. New files store the current thread first.
        val threads = if (rows.optJSONObject(0) != null) JSONArray().put(rows) else rows
        require(threads.length() <= 6)
        return List(threads.length()) { index ->
            val thread = threads.getJSONArray(index)
            require(thread.length() <= 40)
            List(thread.length()) { i ->
                val row = thread.getJSONObject(i)
                ChatMessage(row.getString("author"), row.getString("text"), row.getBoolean("error"))
            }
        }
    }

    private fun save(ctx: Context, items: List<List<ChatMessage>>) {
        val out = file(ctx)
        if (items.all { it.isEmpty() }) {
            out.delete()
            check(!out.baseFile.exists())
            return
        }
        require(items.size <= 6)
        val rows = JSONArray()
        items.forEach { thread ->
            val data = JSONArray()
            thread.takeLast(40).forEach {
                data.put(JSONObject().put("author", it.author).put("text", it.text).put("error", it.isError))
            }
            rows.put(data)
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(rows.toString().toByteArray())
        require(encrypted.size + cipher.iv.size <= 33_554_432)
        val stream = out.startWrite()
        try {
            stream.write(cipher.iv)
            stream.write(encrypted)
            out.finishWrite(stream)
        } catch (e: Exception) {
            out.failWrite(stream)
            throw e
        }
    }
}
