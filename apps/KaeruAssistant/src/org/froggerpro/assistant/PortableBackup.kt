// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.net.Uri
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

/** Export visible chat, non-sensitive preferences and optional Kaeru/ROM config. Never copy account or lock state. */
internal object PortableBackup {
    private const val MAGIC_V1 = 0x4b415531 // KAU1
    private const val MAGIC_V2 = 0x4b415532 // KAU2
    private const val MAGIC_V3 = 0x4b415533 // KAU3
    private const val LIMIT = 32 * 1024 * 1024
    data class Data(
        val model: String,
        val profile: String,
        val messages: List<ChatMessage>,
        val fpsOverrides: String = "",
        val suiteRomConfigs: Map<String, String> = emptyMap(),
        val otherChats: List<List<ChatMessage>>? = null,
    )

    private fun cipher(password: String, salt: ByteArray, nonce: ByteArray, aad: String, mode: Int): Cipher {
        require(password.length in 12..256)
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                updateAAD(aad.toByteArray())
            }
        } finally { key.fill(0) }
    }

    fun write(ctx: Context, uri: Uri, password: String, data: Data) {
        require(uri.scheme == "content")
        val salt = ByteArray(16)
        val nonce = ByteArray(12)
        val random = SecureRandom()
        random.nextBytes(salt)
        random.nextBytes(nonce)
        fun encode(thread: List<ChatMessage>): JSONArray {
            require(thread.size <= 40)
            val rows = JSONArray()
            thread.forEach {
                rows.put(JSONArray().put(it.author).put(it.text).put(it.isError))
            }
            return rows
        }
        val rows = encode(data.messages)
        val plain = JSONObject()
            .put("model", data.model)
            .put("profile", data.profile)
            .put("chat", rows)
            .put("fpsOverrides", data.fpsOverrides)
            .put("romConfigs", JSONObject(data.suiteRomConfigs))
        data.otherChats?.let { others ->
            require(others.size <= 5)
            val list = JSONArray()
            others.forEach { list.put(encode(it)) }
            plain.put("otherChats", list)
        }
        val encrypted = cipher(password, salt, nonce, "KAU3", Cipher.ENCRYPT_MODE).doFinal(plain.toString().toByteArray())
        require(encrypted.size <= LIMIT)
        DataOutputStream(requireNotNull(ctx.contentResolver.openOutputStream(uri, "wt"))).use {
            it.writeInt(MAGIC_V3)
            it.write(salt)
            it.write(nonce)
            it.writeInt(encrypted.size)
            it.write(encrypted)
        }
    }

    fun read(ctx: Context, uri: Uri, password: String): Data {
        require(uri.scheme == "content")
        val plain = DataInputStream(requireNotNull(ctx.contentResolver.openInputStream(uri))).use { input ->
            val magic = input.readInt()
            val aad = when (magic) {
                MAGIC_V1 -> "KAU1"
                MAGIC_V2 -> "KAU2"
                MAGIC_V3 -> "KAU3"
                else -> throw IllegalArgumentException("Unsupported backup format")
            }
            val salt = ByteArray(16).also { input.readFully(it) }
            val nonce = ByteArray(12).also { input.readFully(it) }
            val length = input.readInt()
            require(length in 16..LIMIT)
            val payload = ByteArray(length).also { input.readFully(it) }
            require(input.read() == -1)
            cipher(password, salt, nonce, aad, Cipher.DECRYPT_MODE).doFinal(payload)
        }
        val doc = JSONObject(String(plain, Charsets.UTF_8))
        val model = doc.getString("model")
        val profile = doc.getString("profile")
        require(model in listOf("default", "sonnet", "opus", "haiku"))
        require(profile == "Auto" || Profile.entries.any { it.name == profile })
        fun decode(rows: JSONArray): List<ChatMessage> {
            require(rows.length() <= 40)
            return List(rows.length()) { i ->
                val row = rows.getJSONArray(i)
                val body = row.getString(1)
                require(body.length <= 32000)
                ChatMessage(row.getString(0).take(60), body, row.getBoolean(2))
            }
        }
        val others = doc.optJSONArray("otherChats")?.let { list ->
            require(list.length() <= 5)
            List(list.length()) { i -> decode(list.getJSONArray(i)) }
        }
        val romConfigs = LinkedHashMap<String, String>()
        doc.optJSONObject("romConfigs")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.length <= 128 && v.length <= 512) romConfigs[k] = v
            }
        }
        return Data(
            model = model,
            profile = profile,
            messages = decode(doc.getJSONArray("chat")),
            otherChats = others,
            fpsOverrides = doc.optString("fpsOverrides", "").take(2048),
            suiteRomConfigs = romConfigs,
        )
    }
}
