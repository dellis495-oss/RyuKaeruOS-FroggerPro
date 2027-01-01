// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.messages

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import java.io.ByteArrayOutputStream
import kotlin.math.max
import org.froggerpro.messages.core.MmsPart

/** Something to send. Photos are kept as pixels only, so nothing of the original file can slip through. */
class Attachment(val type: String, val name: String, val picture: Bitmap? = null, val data: ByteArray? = null)

object Attachments {
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun decode(source: ImageDecoder.Source, longest: Int): Bitmap = ImageDecoder.decodeBitmap(source) { d, info, _ ->
        val big = max(info.size.width, info.size.height)
        if (big > longest) d.setTargetSize(max(1, info.size.width * longest / big), max(1, info.size.height * longest / big))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    fun thumb(c: Context, part: PartRow): Bitmap? = thumbs.get("${part.id}") ?: runCatching { decode(ImageDecoder.createSource(c.contentResolver, part.uri), 900) }
        .getOrNull()?.also { thumbs.put("${part.id}", it) }

    fun full(c: Context, part: PartRow): Bitmap? = runCatching { decode(ImageDecoder.createSource(c.contentResolver, part.uri), 3000) }.getOrNull()

    /** Reads a file another app or the picker gave us. [limit] is the most the network takes. */
    fun read(c: Context, uri: Uri, limit: Int, own: Boolean = false): Attachment {
        // Other apps must not make us send our own files or stored messages.
        val place = uri.authority.orEmpty().substringAfterLast('@')
        require(uri.scheme == "content" && !place.startsWith(c.packageName) && (own || place !in setOf("mms", "sms", "mms-sms"))) { "This file can't be sent" }
        val type = c.contentResolver.getType(uri)?.lowercase() ?: "application/octet-stream"
        if (type.startsWith("image/") && type != "image/gif") return Attachment("image/jpeg", "Photo", picture = decode(ImageDecoder.createSource(c.contentResolver, uri), 2048))
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "File"
        val data = c.contentResolver.openInputStream(uri)?.use { it.readNBytes(limit + 1) } ?: error("This file can't be read")
        require(data.size <= limit) { "\"$name\" is too large. Your network takes ${limit / 1024} KB per message." }
        return Attachment(if (type == "text/x-vcard" || type == "text/vcard") "text/x-vCard" else type, name, data = data)
    }

    /** Shares the room the network gives among the photos. */
    fun parts(text: String, list: List<Attachment>, limit: Int): List<MmsPart> {
        val words = if (text.isBlank()) emptyList() else listOf(MmsPart("text/plain", text.toByteArray()))
        val fixed = words.sumOf { it.data.size } + list.sumOf { it.data?.size ?: 0 } + 3000 + 500 * list.size
        val photos = list.count { it.picture != null }
        require(fixed + photos * 15_000 <= limit) { "This is too much for one message. Your network takes ${limit / 1024} KB." }
        val room = if (photos == 0) 0 else (limit - fixed) / photos
        return list.map { a -> MmsPart(a.type, a.data ?: jpeg(a.picture!!, room), a.name) } + words
    }

    private fun jpeg(original: Bitmap, room: Int): ByteArray {
        var b = original
        while (true) {
            for (quality in intArrayOf(90, 80, 70, 55)) {
                val out = ByteArrayOutputStream()
                b.compress(Bitmap.CompressFormat.JPEG, quality, out)
                if (out.size() <= room) return out.toByteArray()
            }
            check(max(b.width, b.height) > 64) { "This photo does not fit into a message" }
            b = Bitmap.createScaledBitmap(b, max(1, b.width * 3 / 4), max(1, b.height * 3 / 4), true)
        }
    }
}
