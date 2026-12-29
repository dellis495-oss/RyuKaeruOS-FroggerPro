// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// "Send to Linux" and files from Linux (dual boot). Files wait in the shared encrypted vault; ryu-shared.sh
// refuses to write while it is locked, so nothing sent is ever stored unencrypted on the way.
package org.froggerpro.ryuheart

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext

object LinuxInbox {
    data class Item(val name: String, val size: Long)

    /** A plain file name that ryu-shared.sh and Linux accept, whatever another app calls its file. */
    fun safeName(display: String?): String {
        val clean = display.orEmpty().map { if (it == '/' || it == '\u0000' || it.isISOControl()) '_' else it }
            .joinToString("").trim().trimStart('.', ' ')
        if (clean.isEmpty()) return "Shared file"
        // 255 bytes is the limit of the file system; leave room for " (12)".
        val dot = clean.lastIndexOf('.')
        val ext = if (dot > 0 && clean.length - dot <= 12) clean.substring(dot) else ""
        var base = clean.removeSuffix(ext)
        while ((base + ext).toByteArray().size > 200) base = base.dropLast(if (base.last().isLowSurrogate()) 2 else 1)
        return base + ext
    }

    /** The "SIZE NAME" lines of `ryu-shared.sh inbox`. */
    fun parse(out: String): List<Item> = out.lines().mapNotNull { line ->
        val size = line.substringBefore(' ').toLongOrNull() ?: return@mapNotNull null
        line.substringAfter(' ', "").takeIf { it.isNotEmpty() }?.let { Item(it, size) }
    }

    private suspend fun script(args: String): String {
        val dir = ChrootTools.sharedDir() ?: throw IOException("Chroot tools not found")
        return "sh $dir/ryu-shared.sh $args"
    }

    private suspend fun run(args: String): String {
        val r = Root.run(script(args), 60)
        if (!r.ok) throw IOException(reason(r.err.ifBlank { r.out }))
        return r.out
    }

    private fun reason(text: String) =
        text.trim().lines().last().removePrefix("[ryu-shared] ERROR: ").take(200).ifBlank { "The shared vault did not answer" }

    suspend fun list(): List<Item> = parse(run("inbox"))

    suspend fun drop(item: Item) { run("drop ${Root.q(item.name)}") }

    /** Copies between a stream and a root command, and returns the bytes copied. Cancelling kills the command. */
    private suspend fun pipe(args: String, copy: suspend (InputStream, OutputStream) -> Long): Long {
        val command = script(args)
        return withContext(Dispatchers.IO) {
            val process = ProcessBuilder("su", "-c", Root.global(command)).start()
            val errors = StringBuilder()
            val reader = Thread {
                runCatching { process.errorStream.bufferedReader().forEachLine { if (errors.length < 4000) errors.appendLine(it) } }
            }.apply { isDaemon = true; start() }
            try {
                val copied = try {
                    copy(process.inputStream, process.outputStream).also { process.outputStream.close() }
                } catch (e: IOException) {
                    // The command stopped early: its own message says why, a broken pipe does not.
                    process.outputStream.runCatching { close() }
                    reader.join(2000)
                    throw if (errors.isNotEmpty()) IOException(reason(errors.toString())) else e
                }
                val code = runInterruptible { process.waitFor() }
                reader.join(2000)
                if (code != 0) throw IOException(reason(errors.toString()))
                copied
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }
    }

    private suspend fun copy(from: InputStream, to: OutputStream, progress: (Long) -> Unit = {}): Long {
        val buffer = ByteArray(256 * 1024)
        var total = 0L
        while (true) {
            coroutineContext.ensureActive()
            val n = from.read(buffer)
            if (n < 0) break
            to.write(buffer, 0, n)
            total += n
            progress(total)
        }
        to.flush()
        return total
    }

    /** Puts [open]'s content into the vault for Linux and returns the name it got there. */
    suspend fun send(name: String, open: () -> InputStream?, progress: (Long) -> Unit): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        val size = pipe("put $id") { _, out ->
            (open() ?: throw IOException("That file can't be read")).use { copy(it, out, progress) }
        }
        return run("commit $id $size ${Root.q(safeName(name))}").trim().removePrefix("sent=")
    }

    /** Saves a file from Linux to Downloads. It leaves the vault only after the whole file has arrived. */
    suspend fun receive(ctx: Context, item: Item) {
        if (Build.VERSION.SDK_INT < 29) throw IOException("This needs Android 10 or newer")
        val resolver = ctx.contentResolver
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.name.substringAfterLast('.', "").lowercase())
        val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
            put(MediaStore.MediaColumns.MIME_TYPE, type ?: "application/octet-stream")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Downloads is not available")
        try {
            val size = pipe("fetch ${Root.q(item.name)}") { input, _ ->
                (resolver.openOutputStream(target, "w") ?: throw IOException("Downloads is not writable")).use { copy(input, it) }
            }
            if (size != item.size) throw IOException("${item.name} did not arrive complete")
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(target, done, null, null) != 1) throw IOException("${item.name} could not be saved")
        } catch (e: Exception) {
            runCatching { resolver.delete(target, null, null) }
            throw e
        }
        drop(item)
    }
}

/** "Send to Linux" in the share sheet. Asks first, because any app can open it. */
class SendToLinuxActivity : Activity() {
    private class Source(val name: String, val open: () -> InputStream?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!LinuxSlot.ownerOnly(this)) return finish()
        val request = intent
        scope.launch {
            val sources = withContext(Dispatchers.IO) { sources(request) }
            if (sources.isEmpty()) return@launch leave("There is nothing here that can be sent")
            val vault = ChrootTools.sharedStatus()
            when {
                vault.unlocked -> ask(sources)
                vault.locked -> locked()
                vault.uninitialized -> leave("Set up the shared vault first: RyuHeart, then Linux")
                else -> leave(vault.error ?: "This phone has no shared vault with Linux")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun sources(i: Intent): List<Source> {
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> emptyList()
        }
        if (uris.isNotEmpty()) return uris.filter(::allowed).map { uri -> Source(displayName(uri)) { contentResolver.openInputStream(uri) } }
        val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        return if (text.isBlank()) emptyList() else listOf(Source("Shared text.txt") { text.byteInputStream() })
    }

    /** Only what the other app shares: no file paths, and none of RyuHeart's own data. */
    private fun allowed(uri: Uri): Boolean {
        if (uri.scheme != "content") return false
        val authority = uri.authority.orEmpty().substringAfterLast('@')
        return packageManager.resolveContentProvider(authority, 0)?.packageName != packageName
    }

    private fun displayName(uri: Uri): String = LinuxInbox.safeName(runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull())

    private fun ask(sources: List<Source>) {
        val names = sources.take(5).joinToString("\n") { it.name } +
            if (sources.size > 5) "\nand ${sources.size - 5} more" else ""
        show(AlertDialog.Builder(this)
            .setTitle(R.string.send_linux_title)
            .setMessage(getString(R.string.send_linux_body, names))
            .setPositiveButton(R.string.send_linux_confirm) { _, _ -> send(sources) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() })
    }

    private fun locked() = show(AlertDialog.Builder(this)
        .setTitle(R.string.send_linux_locked)
        .setMessage(R.string.send_linux_locked_body)
        .setPositiveButton(R.string.send_linux_open) { _, _ ->
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        .setNegativeButton(android.R.string.cancel) { _, _ -> finish() })

    private fun show(builder: AlertDialog.Builder) {
        dialog?.dismiss()
        dialog = builder.setOnCancelListener { finish() }.show()
    }

    private fun send(sources: List<Source>) {
        // The right to read a shared file ends with this activity, so it stays open until all are copied.
        val waiting = AlertDialog.Builder(this).setTitle(R.string.send_linux_working).setMessage(sources[0].name)
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }.setCancelable(false).show()
        dialog = waiting
        scope.launch {
            var sent = 0
            try {
                for (s in sources) {
                    var shown = 0L
                    LinuxInbox.send(s.name, s.open) { bytes ->
                        if (bytes - shown >= 8L * 1024 * 1024) {
                            shown = bytes
                            runOnUiThread { waiting.setMessage("${s.name}\n${bytes / (1024 * 1024)} MB") }
                        }
                    }
                    sent++
                }
                leave(if (sent == 1) "Ready in Linux: Kaeru Files, From Android" else "$sent files ready in Linux: Kaeru Files, From Android")
            } catch (e: IOException) {
                leave("Sent $sent of ${sources.size}. ${e.message}")
            } catch (e: SecurityException) {
                leave("Sent $sent of ${sources.size}. The other app does not allow reading that file")
            }
        }
    }

    private fun leave(text: String) {
        Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onDestroy() {
        scope.cancel()
        dialog?.dismiss()
        super.onDestroy()
    }
}
