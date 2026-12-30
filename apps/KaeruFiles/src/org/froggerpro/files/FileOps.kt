// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Full local file operations, ZIP/TAR.GZ compression & extraction, recursive search,
// APK installation, Open/Share via FileProvider, and root-backed LUKS2 vault file browsing.
package org.froggerpro.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileOps {
    private const val KAERU_VAULT = "sh /system_ext/bin/kaeru-vault"
    private const val MAX_EXTRACT_BYTES = 2L * 1024L * 1024L * 1024L // 2 GiB safety cap

    data class StorageStats(val totalBytes: Long, val freeBytes: Long) {
        val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
        val usedFraction: Float get() = if (totalBytes > 0L) (usedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
    }

    data class SearchHit(val file: File, val relPath: String, val isDir: Boolean, val sizeBytes: Long)

    data class VaultEntry(val name: String, val relPath: String, val isDir: Boolean, val sizeBytes: Long, val mtimeSec: Long)

    fun storageStats(path: File = Environment.getExternalStorageDirectory()): StorageStats = runCatching {
        val sf = StatFs(path.absolutePath)
        StorageStats(sf.totalBytes, sf.availableBytes)
    }.getOrDefault(StorageStats(0L, 0L))

    fun isArchive(file: File): Boolean {
        val n = file.name.lowercase()
        return n.endsWith(".zip") || n.endsWith(".apk") || n.endsWith(".jar") ||
            n.endsWith(".tar.gz") || n.endsWith(".tgz") || n.endsWith(".tar")
    }

    fun isTextPreviewable(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext in setOf(
            "txt", "md", "log", "json", "xml", "yaml", "yml", "ini", "conf", "cfg",
            "properties", "sh", "bash", "py", "kt", "java", "c", "cpp", "h", "rs",
            "js", "ts", "html", "css", "csv", "tsv", "sql", "rc", "bp", "mk", "gradle",
        )
    }

    fun uniqueTarget(dir: File, name: String): File {
        require(validFileName(name)) { "Invalid destination name" }
        var f = File(dir, name)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            f = File(dir, "${stem}_$i$ext")
            i++
        }
        return f
    }

    fun validFileName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\u0000')

    suspend fun createFolder(parent: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = name.trim()
            require(validFileName(clean)) { "Invalid folder name" }
            val dst = File(parent, clean)
            require(!dst.exists()) { "'$clean' already exists" }
            check(dst.mkdir()) { "Could not create folder '$clean'" }
            dst
        }
    }

    suspend fun renameFile(file: File, newName: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = newName.trim()
            require(validFileName(clean)) { "Invalid file name" }
            val parent = file.parentFile ?: error("No parent directory")
            val dst = File(parent, clean)
            Files.move(file.toPath(), dst.toPath())
            dst
        }
    }

    suspend fun deletePath(target: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { deleteTree(target) }
    }

    private fun deleteTree(target: File) {
        Files.walkFileTree(target.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    suspend fun copyOrMove(src: File, destDir: File, move: Boolean): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(src.exists()) { "Source no longer exists" }
            require(destDir.isDirectory) { "Destination is not a directory" }
            val srcCanon = src.canonicalPath
            val dstDirCanon = destDir.canonicalPath
            require(!(src.isDirectory && (dstDirCanon == srcCanon || dstDirCanon.startsWith(srcCanon + File.separator)))) {
                "Cannot copy or move a folder into itself"
            }
            val dst = uniqueTarget(destDir, src.name)
            if (move) {
                try {
                    Files.move(src.toPath(), dst.toPath())
                    return@runCatching dst
                } catch (_: IOException) {
                    // A directory move across filesystems may need a recursive copy.
                }
            }
            copyRecursive(src, dst)
            if (move) {
                try {
                    deleteTree(src)
                } catch (e: IOException) {
                    throw IOException("Copied to ${dst.name}, but could not remove original", e)
                }
            }
            dst
        }
    }

    private fun copyRecursive(src: File, dst: File) {
        if (Files.isDirectory(src.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            val children = src.listFiles() ?: error("Could not list ${src.name}")
            check(dst.mkdir()) { "Failed to create ${dst.name}" }
            children.forEach { child ->
                copyRecursive(child, File(dst, child.name))
            }
        } else {
            Files.copy(src.toPath(), dst.toPath(), LinkOption.NOFOLLOW_LINKS)
        }
    }

    suspend fun readTextPreview(file: File, maxBytes: Int = 131_072): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val buf = ByteArray(maxBytes)
            val n = FileInputStream(file).use { it.read(buf) }
            if (n <= 0) "(empty file)" else {
                val text = String(buf, 0, n, StandardCharsets.UTF_8)
                if (file.length() > maxBytes) "$text\n\n… (truncated at ${maxBytes / 1024} KB)" else text
            }
        }
    }

    /** Atomically saves edited UTF-8 text to [file] via a synced sibling temp file. */
    suspend fun writeTextFileAtomic(file: File, content: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(file.exists() && file.isFile) { "Not a regular file: ${file.name}" }
            val parent = file.parentFile ?: error("No parent directory")
            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            val tmp = uniqueTarget(parent, ".${file.name}.edit.tmp")
            try {
                FileOutputStream(tmp).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                if (!tmp.renameTo(file)) {
                    // Fallback for FUSE mounts that refuse overwriting rename
                    FileOutputStream(file, false).use { fos ->
                        fos.write(bytes)
                        fos.fd.sync()
                    }
                    tmp.delete()
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }
    }

    // ----------------------------- Open / Share / Install APK -----------------------------

    fun uriForFile(ctx: Context, file: File): Uri =
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.provider", file)

    fun mimeTypeFor(file: File): String {
        val ext = file.extension.lowercase()
        if (ext == "apk") return "application/vnd.android.package-archive"
        if (ext == "kaeru") return "application/octet-stream"
        if (ext == "tgz") return "application/gzip"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    fun openOrInstallFile(ctx: Context, file: File): Result<Unit> = runCatching {
        if (file.extension.equals("apk", ignoreCase = true)) {
            if (!ctx.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(permIntent)
                error("Enable 'Install unknown apps' for Kaeru Files, then tap Install APK again.")
            }
            val uri = uriForFile(ctx, file)
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(install)
        } else {
            val uri = uriForFile(ctx, file)
            val mime = mimeTypeFor(file)
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(Intent.createChooser(view, "Open ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun shareFile(ctx: Context, file: File): Result<Unit> = runCatching {
        val uri = uriForFile(ctx, file)
        val mime = mimeTypeFor(file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ----------------------------- Shared Image EXIF Copy -----------------------------

    suspend fun stripSharedImageToDir(ctx: Context, uri: Uri, destDir: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(uri.scheme == "content") { "Choose a shared image" }
            val displayName = queryDisplayName(ctx, uri)?.takeIf { validFileName(it) && it.length <= 128 }
                ?: "shared_image.jpg"
            val ext = displayName.substringAfterLast('.', "jpg").lowercase()
            val safeExt = if (ext in setOf("jpg", "jpeg", "png", "webp")) ext else "jpg"
            val tmpIn = File.createTempFile("kaeru_exif_in_", ".$safeExt", ctx.cacheDir)
            try {
                ctx.contentResolver.openInputStream(uri)?.use { ins ->
                    FileOutputStream(tmpIn).use { out ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while (true) {
                            val count = ins.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 128L * 1024 * 1024) { "Shared image exceeds 128 MiB" }
                            out.write(buffer, 0, count)
                        }
                    }
                } ?: error("Cannot read shared image")
                val cleaned = CryptoOps.stripImageMetadata(tmpIn, overwrite = false).getOrThrow()
                try {
                    destDir.mkdirs()
                    val stem = displayName.substringBeforeLast('.', displayName)
                    val outExt = cleaned.extension.ifBlank { safeExt }
                    val finalDst = uniqueTarget(destDir, "${stem}_clean.$outExt")
                    // Create exclusively so a concurrent writer cannot redirect the copy.
                    val stream = Files.newOutputStream(finalDst.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW)
                    try {
                        stream.use { out -> FileInputStream(cleaned).use { ins -> ins.copyTo(out, 65536) } }
                    } catch (e: Exception) {
                        finalDst.delete()
                        throw e
                    }
                    finalDst
                } finally {
                    cleaned.delete()
                }
            } finally {
                tmpIn.delete()
            }
        }
    }

    fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    // ----------------------------- Recursive Search -----------------------------

    suspend fun searchRecursive(
        root: File,
        query: String,
        includeHidden: Boolean,
        maxResults: Int = 250,
    ): List<SearchHit> = withContext(Dispatchers.IO) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return@withContext emptyList()
        val results = mutableListOf<SearchHit>()
        val rootPath = root.absolutePath.trimEnd('/')
        val visited = HashSet<String>()
        val queue = ArrayDeque<File>()
        queue.add(root)

        while (queue.isNotEmpty() && results.size < maxResults) {
            currentCoroutineContext().ensureActive()
            val dir = queue.removeFirst()
            val canon = runCatching { dir.canonicalPath }.getOrNull() ?: continue
            if (!visited.add(canon)) continue
            val children = dir.listFiles() ?: continue
            for (f in children) {
                if (results.size >= maxResults) break
                val name = f.name
                if (!includeHidden && name.startsWith(".")) continue
                val isDir = f.isDirectory
                if (name.lowercase().contains(needle)) {
                    val rel = f.absolutePath.removePrefix(rootPath).trimStart('/')
                    results += SearchHit(f, rel, isDir, if (isDir) 0L else f.length())
                }
                if (isDir) queue.addLast(f)
            }
        }
        results.sortedWith(compareBy({ !it.isDir }, { it.relPath.lowercase() }))
    }

    // ----------------------------- ZIP & TAR.GZ Archives -----------------------------

    suspend fun createZip(source: File, destDir: File = source.parentFile!!): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val outZip = createArchiveTarget(source, destDir, ".zip")
            try {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                    addToZip(zos, source, source.name)
                }
                outZip
            } catch (t: Throwable) {
                outZip.delete()
                throw t
            }
        }
    }

    private fun addToZip(zos: ZipOutputStream, file: File, entryPath: String) {
        val children = archiveChildren(file)
        if (children != null) {
            val dirEntry = if (entryPath.endsWith("/")) entryPath else "$entryPath/"
            zos.putNextEntry(ZipEntry(dirEntry))
            zos.closeEntry()
            children.forEach { child ->
                addToZip(zos, child, "$dirEntry${child.name}")
            }
        } else {
            zos.putNextEntry(ZipEntry(entryPath))
            FileInputStream(file).use { ins -> ins.copyTo(zos, 65536) }
            zos.closeEntry()
        }
    }

    suspend fun createTarGz(source: File, destDir: File = source.parentFile!!): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val outTgz = createArchiveTarget(source, destDir, ".tar.gz")
            try {
                GZIPOutputStream(BufferedOutputStream(FileOutputStream(outTgz))).use { gzos ->
                    addToTar(gzos, source, source.name)
                    // Two 512-byte zero blocks terminate a POSIX tar archive.
                    gzos.write(ByteArray(1024))
                }
                outTgz
            } catch (t: Throwable) {
                outTgz.delete()
                throw t
            }
        }
    }

    internal suspend fun createTarGzToFile(source: File, targetFile: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val destDir = targetFile.parentFile ?: error("No parent directory")
            require(!source.isDirectory || !destDir.canonicalFile.toPath().startsWith(source.canonicalFile.toPath())) {
                "Cannot create an archive inside the folder being archived"
            }
            try {
                GZIPOutputStream(BufferedOutputStream(FileOutputStream(targetFile))).use { gzos ->
                    addToTar(gzos, source, source.name)
                    gzos.write(ByteArray(1024))
                }
                targetFile
            } catch (t: Throwable) {
                targetFile.delete()
                throw t
            }
        }
    }

    /** Creates ONE combined ZIP archive containing all [sources]. */
    suspend fun createCombinedZip(
        sources: List<File>,
        destDir: File,
        archiveName: String = "bundle",
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = sources.filter { it.exists() }
            require(valid.isNotEmpty()) { "No items selected" }
            val destCanon = destDir.canonicalFile.toPath()
            for (s in valid) {
                require(!s.isDirectory || !destCanon.startsWith(s.canonicalFile.toPath())) {
                    "Cannot create archive inside selected folder '${s.name}'"
                }
            }
            val cleanBase = archiveName.trim().removeSuffix(".zip").ifBlank { "bundle" }
            val outZip = uniqueTarget(destDir, "$cleanBase.zip")
            Files.createFile(outZip.toPath())
            try {
                ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                    val usedNames = HashSet<String>()
                    for (src in valid) {
                        currentCoroutineContext().ensureActive()
                        var entryName = src.name
                        var idx = 1
                        while (!usedNames.add(entryName)) {
                            entryName = "${src.nameWithoutExtension}_$idx" +
                                if (src.extension.isNotEmpty()) ".${src.extension}" else ""
                            idx++
                        }
                        addToZip(zos, src, entryName)
                    }
                }
                outZip
            } catch (t: Throwable) {
                outZip.delete()
                throw t
            }
        }
    }

    /** Creates ONE combined TAR.GZ archive containing all [sources]. */
    suspend fun createCombinedTarGz(
        sources: List<File>,
        destDir: File,
        archiveName: String = "bundle",
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = sources.filter { it.exists() }
            require(valid.isNotEmpty()) { "No items selected" }
            val destCanon = destDir.canonicalFile.toPath()
            for (s in valid) {
                require(!s.isDirectory || !destCanon.startsWith(s.canonicalFile.toPath())) {
                    "Cannot create archive inside selected folder '${s.name}'"
                }
            }
            val cleanBase = archiveName.trim().removeSuffix(".tar.gz").removeSuffix(".tgz").ifBlank { "bundle" }
            val outTgz = uniqueTarget(destDir, "$cleanBase.tar.gz")
            Files.createFile(outTgz.toPath())
            try {
                GZIPOutputStream(BufferedOutputStream(FileOutputStream(outTgz))).use { gzos ->
                    val usedNames = HashSet<String>()
                    for (src in valid) {
                        currentCoroutineContext().ensureActive()
                        var entryName = src.name
                        var idx = 1
                        while (!usedNames.add(entryName)) {
                            entryName = "${src.nameWithoutExtension}_$idx" +
                                if (src.extension.isNotEmpty()) ".${src.extension}" else ""
                            idx++
                        }
                        addToTar(gzos, src, entryName)
                    }
                    gzos.write(ByteArray(1024))
                }
                outTgz
            } catch (t: Throwable) {
                outTgz.delete()
                throw t
            }
        }
    }

    private fun createArchiveTarget(source: File, destDir: File, suffix: String): File {
        require(!source.isDirectory || !destDir.canonicalFile.toPath().startsWith(source.canonicalFile.toPath())) {
            "Cannot create an archive inside the folder being archived"
        }
        val target = uniqueTarget(destDir, source.name + suffix)
        Files.createFile(target.toPath())
        return target
    }

    private fun archiveChildren(file: File): Array<File>? {
        val path = file.toPath()
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            return file.listFiles() ?: throw IOException("Cannot list ${file.name}")
        }
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            "Cannot archive symbolic link or special file: ${file.name}"
        }
        return null
    }

    private fun addToTar(out: OutputStream, file: File, entryPath: String) {
        val children = archiveChildren(file)
        val isDirectory = children != null
        val cleanName = if (isDirectory && !entryPath.endsWith("/")) "$entryPath/" else entryPath
        val nameBytes = cleanName.toByteArray(StandardCharsets.UTF_8)
        require(nameBytes.size <= 100) { "Path too long for ustar header (>100 bytes): $cleanName" }
        val size = if (isDirectory) 0L else file.length()
        val header = ByteArray(512)
        System.arraycopy(nameBytes, 0, header, 0, nameBytes.size)
        writeOctal(header, 100, 8, if (isDirectory) 0x1EDL else 0x1A4L) // 0755 / 0644
        writeOctal(header, 108, 8, 0L)
        writeOctal(header, 116, 8, 0L)
        writeOctal(header, 124, 12, size)
        writeOctal(header, 136, 12, (file.lastModified() / 1000L).coerceAtLeast(0L))
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = if (isDirectory) '5'.code.toByte() else '0'.code.toByte()
        "ustar\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
        "00".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 263)
        var sum = 0L
        for (b in header) sum += (b.toInt() and 0xFF)
        writeOctal(header, 148, 8, sum)
        out.write(header)

        if (children == null) {
            FileInputStream(file).use { ins ->
                val buffer = ByteArray(65536)
                var remaining = size
                while (remaining > 0) {
                    val count = ins.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    if (count < 0) throw IOException("${file.name} shrank while being archived")
                    out.write(buffer, 0, count)
                    remaining -= count
                }
                if (ins.read() != -1) throw IOException("${file.name} grew while being archived")
            }
            val pad = ((512 - (size % 512)) % 512).toInt()
            if (pad > 0) out.write(ByteArray(pad))
        } else {
            children.forEach { child ->
                addToTar(out, child, "$cleanName${child.name}")
            }
        }
    }

    private fun writeOctal(buf: ByteArray, off: Int, len: Int, value: Long) {
        val oct = java.lang.Long.toOctalString(value)
        require(value >= 0 && oct.length < len) { "Value exceeds the ustar header field: $value" }
        val s = oct.padStart(len - 1, '0')
        for (i in s.indices) buf[off + i] = s[i].code.toByte()
        buf[off + len - 1] = 0
    }

    suspend fun listArchiveEntries(archive: File, maxEntries: Int = 200): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val lower = archive.name.lowercase()
            when {
                lower.endsWith(".zip") || lower.endsWith(".apk") || lower.endsWith(".jar") -> {
                    ZipFile(archive).use { zf ->
                        val out = mutableListOf<String>()
                        val en = zf.entries()
                        while (en.hasMoreElements() && out.size < maxEntries) {
                            val e = en.nextElement()
                            out += if (e.isDirectory) "${e.name} (dir)" else "${e.name} (${formatBytes(e.size)})"
                        }
                        out
                    }
                }
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar") -> {
                    withTarInput(archive, compressed = !lower.endsWith(".tar")) { stream ->
                        val out = mutableListOf<String>()
                        while (out.size < maxEntries) {
                            val hdr = readExactOrNull(stream, 512) ?: break
                            if (hdr.all { it == 0.toByte() }) break
                            val name = parseTarName(hdr)
                            val size = parseTarOctal(hdr, 124, 12)
                            val typeFlag = hdr[156].toInt().toChar()
                            if (name.isNotBlank()) {
                                out += if (typeFlag == '5') "$name (dir)" else "$name (${formatBytes(size)})"
                            }
                            val skipBytes = size + ((512 - (size % 512)) % 512)
                            skipFully(stream, skipBytes)
                        }
                        out
                    }
                }
                else -> error("Unsupported archive format")
            }
        }
    }

    suspend fun extractArchive(archive: File, destParent: File = archive.parentFile!!): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val lower = archive.name.lowercase()
            val folderName = when {
                lower.endsWith(".tar.gz") -> archive.name.dropLast(7)
                else -> archive.nameWithoutExtension
            }.ifBlank { "extracted" }
            val outDir = uniqueTarget(destParent, folderName)
            check(outDir.mkdirs()) { "Cannot create ${outDir.name}" }
            val destCanon = outDir.canonicalPath
            var totalBytes = 0L

            try {
            when {
                lower.endsWith(".zip") || lower.endsWith(".apk") || lower.endsWith(".jar") -> {
                    ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zis ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val entry = zis.nextEntry ?: break
                            val outFile = File(outDir, entry.name)
                            val canon = outFile.canonicalPath
                            require(canon == destCanon || canon.startsWith(destCanon + File.separator)) {
                                "Blocked Zip Slip entry: ${entry.name}"
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    val buf = ByteArray(65536)
                                    while (true) {
                                        val n = zis.read(buf)
                                        if (n <= 0) break
                                        totalBytes += n
                                        require(totalBytes <= MAX_EXTRACT_BYTES) { "Archive exceeds 2 GiB safety limit" }
                                        fos.write(buf, 0, n)
                                    }
                                }
                            }
                            zis.closeEntry()
                        }
                    }
                }
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar") -> {
                    withTarInput(archive, compressed = !lower.endsWith(".tar")) { stream ->
                        var pendingLongName: String? = null
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val hdr = readExactOrNull(stream, 512) ?: break
                            if (hdr.all { it == 0.toByte() }) break
                            val size = parseTarOctal(hdr, 124, 12)
                            val typeFlag = hdr[156].toInt().toChar()
                            if (typeFlag == 'L') {
                                // Keep the first 8 KiB of the name, but always consume the whole
                                // entry plus padding, or every later header is read off-alignment.
                                val keep = size.coerceIn(0L, 8192L).toInt()
                                val nb = ByteArray(keep)
                                readExact(stream, nb)
                                skipFully(stream, (size - keep) + ((512 - (size % 512)) % 512))
                                pendingLongName = String(nb, StandardCharsets.UTF_8).trimEnd('\u0000')
                                continue
                            }
                            val entryName = (pendingLongName ?: parseTarName(hdr)).trimStart('/')
                            pendingLongName = null
                            val pad = ((512 - (size % 512)) % 512)
                            if (entryName.isBlank() || typeFlag !in setOf('0', '\u0000', '5')) {
                                skipFully(stream, size + pad)
                                continue
                            }
                            val outFile = File(outDir, entryName)
                            val canon = outFile.canonicalPath
                            require(canon == destCanon || canon.startsWith(destCanon + File.separator)) {
                                "Blocked Tar Slip entry: $entryName"
                            }
                            if (typeFlag == '5') {
                                outFile.mkdirs()
                                skipFully(stream, size + pad)
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    var rem = size
                                    val buf = ByteArray(65536)
                                    while (rem > 0L) {
                                        val n = stream.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                                        if (n <= 0) error("Unexpected EOF in tar archive")
                                        totalBytes += n
                                        require(totalBytes <= MAX_EXTRACT_BYTES) { "Archive exceeds 2 GiB safety limit" }
                                        fos.write(buf, 0, n)
                                        rem -= n
                                    }
                                }
                                skipFully(stream, pad)
                            }
                        }
                    }
                }
                else -> error("Unsupported archive format")
            }
            outDir
            } catch (t: Throwable) {
                runCatching { deleteTree(outDir) }
                throw t
            }
        }
    }

    private inline fun <T> withTarInput(file: File, compressed: Boolean, read: (InputStream) -> T): T =
        BufferedInputStream(FileInputStream(file)).use { raw ->
            if (compressed) GZIPInputStream(raw).use(read) else read(raw)
        }

    private fun readExactOrNull(ins: InputStream, len: Int): ByteArray? {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = ins.read(buf, off, len - off)
            if (n < 0) {
                if (off == 0) return null
                throw IOException("Unexpected EOF in TAR header")
            }
            off += n
        }
        return buf
    }

    private fun readExact(ins: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) error("Unexpected EOF")
            off += n
        }
    }

    private fun skipFully(ins: InputStream, bytes: Long) {
        var rem = bytes
        val buf = ByteArray(8192)
        while (rem > 0L) {
            val n = ins.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
            if (n < 0) throw IOException("Unexpected EOF in TAR entry or padding")
            rem -= n
        }
    }

    private fun parseTarName(hdr: ByteArray): String {
        val name = parseCString(hdr, 0, 100)
        val prefix = parseCString(hdr, 345, 155)
        return if (prefix.isNotEmpty()) "$prefix/$name" else name
    }

    private fun parseCString(buf: ByteArray, off: Int, len: Int): String {
        val out = ByteArrayOutputStream()
        for (i in off until off + len) {
            if (buf[i] == 0.toByte()) break
            out.write(buf[i].toInt())
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun parseTarOctal(buf: ByteArray, off: Int, len: Int): Long {
        val s = parseCString(buf, off, len).trim()
        if (s.isEmpty()) return 0L
        val v = s.toLongOrNull(8)
        require(v != null && v >= 0L) { "Invalid TAR octal field" }
        return v
    }

    // ----------------------------- Root-Backed Vault File Browser -----------------------------

    suspend fun listVaultDir(vaultName: String, relPath: String = ""): Result<List<VaultEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            require(CryptoOps.validVaultName(vaultName)) { "Invalid vault name" }
            val arg = if (relPath.isBlank()) "" else " ${CryptoOps.shq(relPath)}"
            val (rc, out) = CryptoOps.runRoot("$KAERU_VAULT ls ${CryptoOps.shq(vaultName)}$arg", 25)
            check(rc == 0) { out.ifBlank { "Could not read vault directory" } }
            val prefix = relPath.trim('/')
            out.lines().mapNotNull { line ->
                val p = line.split('\t', limit = 4)
                if (p.size < 4) return@mapNotNull null
                val name = p[3]
                val childRel = if (prefix.isEmpty()) name else "$prefix/$name"
                VaultEntry(
                    name = name,
                    relPath = childRel,
                    isDir = p[0] == "D",
                    sizeBytes = p[1].toLongOrNull() ?: 0L,
                    mtimeSec = p[2].toLongOrNull() ?: 0L,
                )
            }.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
        }
    }

    suspend fun vaultMkdir(vaultName: String, relPath: String): Pair<Int, String> =
        CryptoOps.runRoot("$KAERU_VAULT mkdir ${CryptoOps.shq(vaultName)} ${CryptoOps.shq(relPath)}", 20)

    suspend fun vaultImport(vaultName: String, hostSrc: File, relDir: String = ""): Pair<Int, String> {
        val relArg = if (relDir.isBlank()) "" else " ${CryptoOps.shq(relDir)}"
        return CryptoOps.runRoot(
            "$KAERU_VAULT import ${CryptoOps.shq(vaultName)} ${CryptoOps.shq(hostSrc.absolutePath)}$relArg",
            120,
        )
    }

    suspend fun vaultExport(vaultName: String, relPath: String, hostDestDir: File): Pair<Int, String> =
        CryptoOps.runRoot(
            "$KAERU_VAULT export ${CryptoOps.shq(vaultName)} ${CryptoOps.shq(relPath)} ${CryptoOps.shq(hostDestDir.absolutePath)}",
            120,
        )

    suspend fun vaultRemove(vaultName: String, relPath: String): Pair<Int, String> =
        CryptoOps.runRoot("$KAERU_VAULT rm ${CryptoOps.shq(vaultName)} ${CryptoOps.shq(relPath)}", 60)

    fun formatBytes(b: Long): String = when {
        b < 1024L -> "$b B"
        b < 1024L * 1024L -> "${b / 1024L} KB"
        b < 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
        else -> String.format(java.util.Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
    }
}
