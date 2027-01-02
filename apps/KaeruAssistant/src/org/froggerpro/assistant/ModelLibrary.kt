// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*
import org.froggerpro.assistant.core.ChatTemplate
import org.froggerpro.assistant.core.GgufInspector

internal enum class ModelSlot(val id: String) {
    BUNDLED_05B("05b"),
    PINNED_15B("15b"),
    CUSTOM_GGUF("custom"),
    ;
    companion object {
        fun fromId(id: String?): ModelSlot = entries.firstOrNull { it.id == id } ?: BUNDLED_05B
    }
}

/** Models we vouch for: one exact file each, from Qwen's own repository. */
internal enum class PinnedModel(val fileName: String, val length: Long, val sha256: String, val url: String) {
    SMALL(
        "qwen-0.5b.gguf", 491400032L, "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
        "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf",
    ),
    LARGE(
        "qwen-1.5b.gguf", 1117320736L, "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
        "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf",
    ),
}

internal data class CustomModelInfo(
    val name: String,
    val sizeBytes: Long,
    val sha256Short: String,
    val template: ChatTemplate,
)

internal object ModelLibrary {
    private const val MAX_CUSTOM_BYTES = 4L * 1024L * 1024L * 1024L
    private const val MIN_CUSTOM_BYTES = 16L * 1024L * 1024L

    fun file(ctx: Context, model: PinnedModel) = File(ctx.noBackupFilesDir, model.fileName)
    fun customFile(ctx: Context) = File(ctx.noBackupFilesDir, "custom-user.gguf")
    fun installed(ctx: Context, model: PinnedModel = PinnedModel.LARGE) = file(ctx, model).length() == model.length

    /** The small model is part of the ROM; the standalone app downloads it. */
    fun smallReady(ctx: Context) = !ctx.standalone || installed(ctx, PinnedModel.SMALL)
    fun customInstalled(ctx: Context): Boolean = customFile(ctx).let { it.isFile && it.length() >= MIN_CUSTOM_BYTES }

    fun selectedSlot(ctx: Context): ModelSlot {
        val p = ctx.getSharedPreferences("assistant", 0)
        val raw = p.getString("model_slot", null)
        val candidate = if (raw != null) ModelSlot.fromId(raw)
        else if (p.getBoolean("large", false)) ModelSlot.PINNED_15B else ModelSlot.BUNDLED_05B
        return when (candidate) {
            ModelSlot.PINNED_15B -> if (installed(ctx)) ModelSlot.PINNED_15B else ModelSlot.BUNDLED_05B
            ModelSlot.CUSTOM_GGUF -> if (customInstalled(ctx)) ModelSlot.CUSTOM_GGUF else ModelSlot.BUNDLED_05B
            ModelSlot.BUNDLED_05B -> ModelSlot.BUNDLED_05B
        }
    }

    fun selectSlot(ctx: Context, slot: ModelSlot) {
        ctx.getSharedPreferences("assistant", 0).edit()
            .putString("model_slot", slot.id)
            .putBoolean("large", slot == ModelSlot.PINNED_15B)
            .apply()
    }

    fun selected(ctx: Context) = selectedSlot(ctx) == ModelSlot.PINNED_15B

    fun customInfo(ctx: Context): CustomModelInfo? {
        val f = customFile(ctx)
        if (!f.isFile || f.length() < MIN_CUSTOM_BYTES) return null
        val p = ctx.getSharedPreferences("assistant", 0)
        return CustomModelInfo(
            name = p.getString("custom_name", null)?.ifBlank { null } ?: "custom.gguf",
            sizeBytes = f.length(),
            sha256Short = p.getString("custom_sha", null)?.take(16).orEmpty(),
            template = ChatTemplate.fromId(p.getString("custom_template", null)),
        )
    }

    fun setCustomTemplate(ctx: Context, template: ChatTemplate) {
        ctx.getSharedPreferences("assistant", 0).edit()
            .putString("custom_template", template.id)
            .apply()
    }

    fun activeTemplate(ctx: Context): ChatTemplate = when (selectedSlot(ctx)) {
        ModelSlot.CUSTOM_GGUF -> customInfo(ctx)?.template ?: ChatTemplate.CHATML
        ModelSlot.BUNDLED_05B, ModelSlot.PINNED_15B -> ChatTemplate.CHATML
    }

    fun removeCustom(ctx: Context): Boolean {
        val ok = customFile(ctx).delete() || !customInstalled(ctx)
        if (ok) {
            val p = ctx.getSharedPreferences("assistant", 0)
            p.edit()
                .remove("custom_name")
                .remove("custom_sha")
                .apply()
            if (p.getString("model_slot", null) == ModelSlot.CUSTOM_GGUF.id) {
                selectSlot(ctx, ModelSlot.BUNDLED_05B)
            }
        }
        return ok
    }

    /** Copies the 1.5B model from a file the user picked. */
    suspend fun install(ctx: Context, uri: Uri, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        store(ctx, PinnedModel.LARGE, progress) { requireNotNull(ctx.contentResolver.openInputStream(uri)) }
    }

    /** Downloads [model] from its publisher after a tap. Only the exact pinned file is kept. */
    suspend fun download(ctx: Context, model: PinnedModel, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        check(!ChatEngine.cloudBlocked()) { "Downloads are off in Dark, RF Silent, or the Lab airgap." }
        store(ctx, model, progress) {
            val conn = (URL(model.url).openConnection() as HttpsURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                throw IOException("The download server answered ${conn.responseCode}.")
            }
            conn.inputStream
        }
    }

    private suspend fun store(ctx: Context, model: PinnedModel, progress: (Float) -> Unit, open: () -> InputStream) = coroutineScope {
        require(ctx.noBackupFilesDir.usableSpace > model.length + 268435456L) { "Not enough free storage" }
        val part = File.createTempFile("model", ".part", ctx.noBackupFilesDir)
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var size = 0L
            var next = 0L
            open().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(262144)
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        require(size <= model.length) { "This is not the expected model file" }
                        if (size >= next) {
                            withContext(Dispatchers.Main) { progress(size.toFloat() / model.length) }
                            next = size + 8L * 1024 * 1024
                        }
                        sha.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    output.fd.sync()
                }
            }
            require(size == model.length && sha.digest().joinToString("") { "%02x".format(it) } == model.sha256) {
                "This is not the expected model file"
            }
            ensureActive()
            check(part.renameTo(file(ctx, model))) { "Could not save the model" }
        } finally {
            part.delete()
        }
    }

    /**
     * Imports a user-supplied GGUF file (16 MiB .. 4 GiB) into the isolated Custom GGUF slot.
     * Validates GGUF v2/v3 header via [GgufInspector], computes SHA-256 for user verification,
     * and auto-selects a matching [ChatTemplate] from the header architecture.
     */
    suspend fun installCustom(ctx: Context, uri: Uri, progress: (Float) -> Unit): CustomModelInfo = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        var displayName = "custom.gguf"
        var declaredSize = -1L
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it.take(80) }
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) declaredSize = c.getLong(sizeIdx)
                }
            }
        }
        val expectedBytes = declaredSize.takeIf { it in MIN_CUSTOM_BYTES..MAX_CUSTOM_BYTES } ?: 0L
        require(declaredSize <= 0L || declaredSize <= MAX_CUSTOM_BYTES) { "GGUF exceeds 4 GiB mobile limit" }
        val reserve = (if (expectedBytes > 0L) expectedBytes else 512L * 1024L * 1024L) + 268435456L
        require(ctx.noBackupFilesDir.usableSpace > reserve) { "Not enough free storage" }

        val dest = customFile(ctx)
        val part = File.createTempFile("custom_gguf", ".part", ctx.noBackupFilesDir)
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var size = 0L
            var next = 0L
            requireNotNull(ctx.contentResolver.openInputStream(uri)).use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(262144)
                    while (true) {
                        ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (size == 0L) {
                            require(n >= 4 && buffer[0] == 'G'.code.toByte() && buffer[1] == 'G'.code.toByte() &&
                                buffer[2] == 'U'.code.toByte() && buffer[3] == 'F'.code.toByte()) {
                                "Not a valid GGUF file"
                            }
                        }
                        size += n
                        require(size <= MAX_CUSTOM_BYTES) { "GGUF exceeds 4 GiB mobile limit" }
                        if (size >= next) {
                            val frac = if (expectedBytes > 0L) (size.toFloat() / expectedBytes).coerceIn(0f, 0.99f) else 0.5f
                            withContext(Dispatchers.Main) { progress(frac) }
                            next = size + 8L * 1024 * 1024
                        }
                        sha.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    output.fd.sync()
                }
            }
            require(size >= MIN_CUSTOM_BYTES) { "File is too small to be a GGUF model" }
            val meta = GgufInspector.inspectFile(part) ?: error("Unreadable GGUF header")
            val digestHex = sha.digest().joinToString("") { "%02x".format(it) }
            val detectedTemplate = ChatTemplate.detectFromArchitecture(meta.architecture)
            ensureActive()
            if (dest.exists()) dest.delete()
            check(part.renameTo(dest)) { "Could not save custom model" }
            ctx.getSharedPreferences("assistant", 0).edit()
                .putString("custom_name", displayName)
                .putString("custom_sha", digestHex)
                .putString("custom_template", detectedTemplate.id)
                .apply()
            CustomModelInfo(displayName, size, digestHex.take(16), detectedTemplate)
        } finally {
            part.delete()
        }
    }
}
