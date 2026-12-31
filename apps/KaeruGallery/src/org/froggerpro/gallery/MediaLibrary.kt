// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.gallery

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import org.froggerpro.gallery.core.JpegCleaner
import org.froggerpro.gallery.core.Media

internal val Media.uri: Uri
    get() = ContentUris.withAppendedId(
        if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id,
    )

internal object MediaLibrary {
    private val COLUMNS = arrayOf(
        MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_TAKEN,
        MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.BUCKET_ID,
        MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.IS_FAVORITE,
    )

    fun load(context: Context, trashed: Boolean): List<Media> {
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val query = Bundle().apply {
            putString(
                android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                "$type IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})",
            )
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
        }
        val out = ArrayList<Media>()
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), COLUMNS, query, null)?.use { c ->
            while (c.moveToNext()) {
                out += Media(
                    id = c.getLong(0),
                    video = c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                    name = c.getString(2).orEmpty(),
                    mime = c.getString(3) ?: "application/octet-stream",
                    size = c.getLong(4),
                    takenMs = c.getLong(5).takeIf { it > 0 } ?: (c.getLong(6) * 1000),
                    durationMs = c.getLong(7),
                    albumId = c.getLong(8),
                    album = c.getString(9).orEmpty(),
                    favorite = c.getInt(10) == 1,
                    trashed = trashed,
                )
            }
        }
        return out.sortedByDescending { it.takenMs }
    }

    private val thumbs = object : LruCache<Uri, Bitmap>((Runtime.getRuntime().maxMemory() / 6).toInt()) {
        override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
    }

    fun cachedThumb(uri: Uri): Bitmap? = thumbs.get(uri)

    fun thumb(context: Context, uri: Uri): Bitmap? =
        thumbs.get(uri) ?: runCatching { context.contentResolver.loadThumbnail(uri, Size(384, 384), null) }.getOrNull()
            ?.also { thumbs.put(uri, it) }

    fun picture(context: Context, uri: Uri): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 4096) decoder.setTargetSampleSize((longest + 4095) / 4096)
        }
}

/** Copies for sharing, without location, camera details or dates inside the file. */
internal object CleanShare {
    private const val MAX_JPEG = 128L * 1024 * 1024

    private fun dir(context: Context) = File(context.cacheDir, "share")

    /** Shared copies are removed the next time something is shared or the app starts, after a day. */
    fun sweep(context: Context) {
        val old = System.currentTimeMillis() - 24 * 3600 * 1000L
        dir(context).listFiles()?.filter { it.lastModified() < old }?.forEach { it.deleteRecursively() }
    }

    fun make(context: Context, item: Media): Uri {
        // The name often holds the date, so the copy gets a plain one.
        val folder = File(dir(context), System.nanoTime().toString()).apply { if (!mkdirs()) throw IOException("No space") }
        try {
            val file = if (item.video) cleanVideo(context, item, File(folder, "video.mp4")) else cleanPicture(context, item, folder)
            return FileProvider.getUriForFile(context, context.packageName + ".share", file)
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        }
    }

    private fun cleanPicture(context: Context, item: Media, folder: File): File {
        if (item.mime == "image/jpeg" && item.size <= MAX_JPEG) {
            val raw = context.contentResolver.openInputStream(item.uri)?.use { it.readBytes() } ?: throw IOException("Cannot read it")
            JpegCleaner.clean(raw)?.let { clean -> return File(folder, "photo.jpg").apply { writeBytes(clean) } }
        }
        // Any other kind is drawn again, which leaves everything but the picture behind.
        val png = item.mime == "image/png" || item.mime == "image/gif" || item.mime == "image/webp"
        val bitmap = MediaLibrary.picture(context, item.uri)
        return File(folder, if (png) "photo.png" else "photo.jpg").apply {
            outputStream().use {
                if (!bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("Cannot save it")
            }
        }
    }

    /** Copies only the picture and sound tracks into a new file; the location is stored outside them. */
    private fun cleanVideo(context: Context, item: Media, target: File): File {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(context, item.uri, null)
            val out = MediaMuxer(target.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val rotation = MediaMetadataRetriever().use { r ->
                r.setDataSource(context, item.uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            }
            out.setOrientationHint(rotation)
            val tracks = HashMap<Int, Int>()
            var room = 4 * 1024 * 1024
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    room = minOf(maxOf(room, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)), 32 * 1024 * 1024)
                }
                tracks[i] = out.addTrack(format)
                extractor.selectTrack(i)
            }
            if (tracks.isEmpty()) throw IOException("There is no video in it")
            out.start()
            val buffer = ByteBuffer.allocateDirect(room)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) break
                val key = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, n, extractor.sampleTime, key)
                out.writeSampleData(tracks.getValue(extractor.sampleTrackIndex), buffer, info)
                extractor.advance()
            }
            out.stop()
            return target
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }
}
