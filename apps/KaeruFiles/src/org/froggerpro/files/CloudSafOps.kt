// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline-safe Cloud & External Drive bridge via Android Storage Access Framework (DocumentsContract).
// Works with Nextcloud, OwnCloud, Syncthing, Google Drive, OneDrive, WebDAV/rclone SAF providers,
// USB OTG drives, and SD cards while keeping ZERO INTERNET permission inside KaeruFiles.
package org.froggerpro.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object CloudSafOps {
    private const val PREFS = "kaeru_saf_mounts"
    private const val KEY_URIS = "tree_uris"

    data class SafMount(val treeUri: Uri, val label: String, val authority: String)

    data class SafItem(
        val docId: String,
        val uri: Uri,
        val name: String,
        val mimeType: String,
        val isDir: Boolean,
        val sizeBytes: Long,
    )

    fun listMounts(ctx: Context): List<SafMount> {
        val persisted = ctx.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }
            .toSet()
        val saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_URIS, emptySet()).orEmpty()
            .mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
            .filter { it in persisted }
        val all = (saved + persisted).distinctBy { it.toString() }
        return all.map { uri ->
            val auth = uri.authority ?: "storage"
            val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: uri.lastPathSegment.orEmpty()
            val friendlyAuth = when {
                auth.contains("nextcloud", true) -> "Nextcloud"
                auth.contains("owncloud", true) -> "ownCloud"
                auth.contains("google.android.apps.docs", true) -> "Google Drive"
                auth.contains("onedrive", true) || auth.contains("skydrive", true) -> "OneDrive"
                auth.contains("dropbox", true) -> "Dropbox"
                auth.contains("rclone", true) || auth.contains("webdav", true) || auth.contains("sftp", true) -> "Remote SAF"
                auth.contains("externalstorage", true) -> "External / USB Drive"
                else -> auth.substringAfterLast('.')
            }
            val cleanLeaf = docId.substringAfter(':').ifBlank { docId }.ifBlank { "Root" }
            SafMount(uri, "$friendlyAuth · $cleanLeaf", auth)
        }.sortedBy { it.label.lowercase() }
    }

    fun persistMount(ctx: Context, treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.takePersistableUriPermission(treeUri, flags) }
            .onFailure {
                runCatching { ctx.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cur = sp.getStringSet(KEY_URIS, emptySet()).orEmpty().toMutableSet()
        cur += treeUri.toString()
        sp.edit().putStringSet(KEY_URIS, cur).apply()
    }

    fun releaseMount(ctx: Context, treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.releasePersistableUriPermission(treeUri, flags) }
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cur = sp.getStringSet(KEY_URIS, emptySet()).orEmpty().toMutableSet()
        cur.remove(treeUri.toString())
        sp.edit().putStringSet(KEY_URIS, cur).apply()
    }

    suspend fun listChildren(ctx: Context, treeUri: Uri, parentDocId: String? = null): Result<List<SafItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val docId = parentDocId ?: DocumentsContract.getTreeDocumentId(treeUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                val cols = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                )
                val items = mutableListOf<SafItem>()
                ctx.contentResolver.query(childrenUri, cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: id
                        val mime = c.getString(2) ?: "application/octet-stream"
                        val size = if (c.isNull(3)) 0L else c.getLong(3)
                        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                        items += SafItem(id, uri, name, mime, isDir, size)
                    }
                }
                items.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
            }
        }

    suspend fun downloadToLocal(ctx: Context, docUri: Uri, displayName: String, destDir: File): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                destDir.mkdirs()
                val safeName = displayName.replace('/', '_').ifBlank { "cloud_file" }
                val dst = FileOps.uniqueTarget(destDir, safeName)
                ctx.contentResolver.openInputStream(docUri)?.use { ins ->
                    FileOutputStream(dst).use { out -> ins.copyTo(out, 65536) }
                } ?: error("Cloud provider returned unreadable stream")
                dst
            }
        }

    suspend fun uploadLocalFile(ctx: Context, treeUri: Uri, parentDocId: String, localFile: File): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(localFile.isFile) { "Select a regular file to upload" }
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                val mime = FileOps.mimeTypeFor(localFile)
                val created = DocumentsContract.createDocument(ctx.contentResolver, parentUri, mime, localFile.name)
                    ?: error("Provider refused creating ${localFile.name} (read-only mount?)")
                ctx.contentResolver.openOutputStream(created, "w")?.use { out ->
                    FileInputStream(localFile).use { ins -> ins.copyTo(out, 65536) }
                } ?: error("Provider returned unwritable output stream")
                localFile.name
            }
        }

    suspend fun createFolder(ctx: Context, treeUri: Uri, parentDocId: String, name: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = name.trim()
                require(FileOps.validFileName(clean)) { "Invalid folder name" }
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                DocumentsContract.createDocument(
                    ctx.contentResolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    clean,
                ) ?: error("Provider refused creating folder '$clean'")
                clean
            }
        }

    suspend fun deleteDocument(ctx: Context, docUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            check(DocumentsContract.deleteDocument(ctx.contentResolver, docUri)) { "Delete rejected by provider" }
        }
    }
}
