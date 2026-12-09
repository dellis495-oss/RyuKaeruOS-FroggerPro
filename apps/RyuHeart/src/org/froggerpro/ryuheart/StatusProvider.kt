// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Read-only status feed for the KaeruLauncher panel (signature permission KAERU_BRIDGE).
package org.froggerpro.ryuheart

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.froggerpro.common.bridge.StatusSnapshot

class StatusProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        if (uri.path != "/status") return MatrixCursor(COLUMNS)
        return cursorFor(snapshot())
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.org.froggerpro.ryuheart.status"

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        throw UnsupportedOperationException("StatusProvider is read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("StatusProvider is read-only")
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("StatusProvider is read-only")
    }

    companion object {
        private val COLUMNS = arrayOf("key", "value")
        private const val CACHE_MS = 5_000L
        private const val TIMEOUT_MS = 4_000L

        private val lock = Any()
        private var cached: StatusSnapshot? = null
        private var cachedAt = 0L

        /** Test seam: the provider's cursor for a given snapshot. */
        fun cursorFor(snapshot: StatusSnapshot): Cursor {
            val c = MatrixCursor(COLUMNS)
            for ((k, v) in snapshot.toRows()) c.addRow(arrayOf<Any>(k, v))
            return c
        }

        private fun snapshot(): StatusSnapshot {
            synchronized(lock) {
                val now = SystemClock.elapsedRealtime()
                cached?.let { if (now - cachedAt < CACHE_MS) return it }
                // Held under the lock so concurrent queries share one read (at most ~4 s).
                val fresh = read()
                cached = fresh
                cachedAt = SystemClock.elapsedRealtime()
                return fresh
            }
        }

        /** Reads in parallel; whatever misses the overall timeout is simply omitted (unknown). */
        private fun read(): StatusSnapshot = runBlocking {
            val chroots = java.util.concurrent.ConcurrentHashMap<String, String>()
            var posture = "unknown"
            var tor: Boolean? = null
            val modeLock = Any()
            withTimeoutOrNull(TIMEOUT_MS) {
                coroutineScope {
                    launch {
                        val it = runCatching { KaeruMode.readStatus() }.getOrNull()
                        if (it != null && it.available) synchronized(modeLock) { posture = it.mode.id; tor = it.torRunning }
                    }
                    for (c in Chroot.values()) launch {
                        val st = runCatching { ChrootTools.status(c) }.getOrNull() ?: return@launch
                        chroots[c.id] = when {
                            !st.exists -> "missing"
                            st.mounted -> "up"
                            else -> "idle"
                        }
                    }
                }
            }
            // Chroot order stays stable for readers; unfinished ones are omitted.
            val ordered = LinkedHashMap<String, String>()
            for (c in Chroot.values()) chroots[c.id]?.let { ordered[c.id] = it }
            synchronized(modeLock) { StatusSnapshot(ordered, posture, tor) }
        }
    }
}
