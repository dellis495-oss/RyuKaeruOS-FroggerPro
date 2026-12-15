// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.assistant

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*

internal object ModelLibrary {
    private const val LENGTH = 1117320736L
    private const val SHA = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e"
    fun file(ctx: Context) = File(ctx.noBackupFilesDir, "qwen-1.5b.gguf")
    fun installed(ctx: Context) = file(ctx).length() == LENGTH
    fun selected(ctx: Context) = ctx.getSharedPreferences("assistant", 0).getBoolean("large", false) && installed(ctx)
    suspend fun install(ctx: Context, uri: Uri, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val dest = file(ctx)
        require(ctx.noBackupFilesDir.usableSpace > LENGTH + 268435456L)
        val part = File.createTempFile("model", ".part", ctx.noBackupFilesDir)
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
                        size += n
                        require(size <= LENGTH)
                        if (size >= next) {
                            withContext(Dispatchers.Main) { progress(size.toFloat() / LENGTH) }
                            next = size + 8L * 1024 * 1024
                        }
                        sha.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                    output.fd.sync()
                }
            }
            require(size == LENGTH && sha.digest().joinToString("") { "%02x".format(it) } == SHA)
            ensureActive()
            check(part.renameTo(dest))
        } finally {
            part.delete()
        }
    }
}
