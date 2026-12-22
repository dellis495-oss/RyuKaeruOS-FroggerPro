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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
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
        private const val TIMEOUT_MS = 4_000L

        private val lock = Any()
        private var cached: StatusSnapshot? = null
        private var cachedAt = 0L
        private var inflight: Inflight? = null

        /** One refresh's reads; they run on [BridgeScope], never as children of a binder call. */
        private class Inflight(
            val mode: Deferred<OsModeStatus?>,
            val chroots: Deferred<Map<Chroot, ChrootStatus>?>,
        ) {
            fun all(): List<Deferred<*>> = listOf<Deferred<*>>(mode, chroots)

            fun snapshot(fallback: StatusSnapshot? = null): StatusSnapshot {
                val m = completedOrNull(mode)
                val c = completedOrNull(chroots)
                val fresh = toSnapshot(m, c ?: emptyMap())
                if (fallback == null) return fresh
                return StatusSnapshot(
                    chroots = if (fresh.chroots.isNotEmpty()) fresh.chroots else fallback.chroots,
                    posture = if (fresh.posture != "unknown") fresh.posture else fallback.posture,
                    tor = fresh.tor ?: fallback.tor,
                )
            }
        }

        /** Test seam: the provider's cursor for a given snapshot. */
        fun cursorFor(snapshot: StatusSnapshot): Cursor {
            val c = MatrixCursor(COLUMNS)
            for ((k, v) in snapshot.toRows()) c.addRow(arrayOf<Any>(k, v))
            return c
        }

        /** Waits up to [timeoutMs] for [jobs]; blocking reads are not cancellable, so none is cancelled. */
        internal suspend fun waitWithin(jobs: Collection<Deferred<*>>, timeoutMs: Long) {
            withTimeoutOrNull(timeoutMs) { jobs.joinAll() }
        }

        /** The value if [d] completed normally with one, else null (still running, failed or cancelled). */
        @OptIn(ExperimentalCoroutinesApi::class)
        internal fun <V : Any> completedOrNull(d: Deferred<V?>): V? =
            if (d.isCompleted && !d.isCancelled) d.getCompleted() else null

        /** Pure "collect what finished within a deadline" used by the provider (and its tests). */
        internal suspend fun <K, V : Any> completedWithin(jobs: Map<K, Deferred<V?>>, timeoutMs: Long): Map<K, V> {
            waitWithin(jobs.values, timeoutMs)
            val out = LinkedHashMap<K, V>()
            for ((k, d) in jobs) completedOrNull(d)?.let { out[k] = it }
            return out
        }

        private suspend fun <T> safe(block: suspend () -> T): T? = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }

        private fun toSnapshot(mode: OsModeStatus?, chroots: Map<Chroot, ChrootStatus>): StatusSnapshot {
            val ordered = LinkedHashMap<String, String>()
            for (c in Chroot.values()) {
                val st = chroots[c] ?: continue
                ordered[c.id] = when {
                    !st.exists -> "missing"
                    st.mounted -> "up"
                    else -> "idle"
                }
            }
            val ok = mode?.takeIf { it.available }
            return StatusSnapshot(ordered, ok?.mode?.id ?: "unknown", ok?.torRunning)
        }

        private fun snapshot(): StatusSnapshot {
            val job: Inflight
            val prev: StatusSnapshot?
            synchronized(lock) {
                val now = SystemClock.elapsedRealtime()
                cached?.let { if (now - cachedAt < StatusSnapshot.CACHE_MS) return it }
                prev = cached
                job = inflight ?: startRefresh().also { inflight = it }
            }
            // Wait outside the lock; a timed-out caller merges what finished onto the last good cache,
            // while the single in-flight refresh finishes in BridgeScope and updates the cache.
            runBlocking { waitWithin(job.all(), TIMEOUT_MS) }
            return job.snapshot(prev)
        }

        private fun startRefresh(): Inflight {
            val job = Inflight(
                BridgeScope.async { safe { KaeruMode.readStatus() } },
                BridgeScope.async { safe { ChrootTools.quickStatusAll() } },
            )
            BridgeScope.launch {
                try {
                    job.all().joinAll()
                    synchronized(lock) {
                        val snap = job.snapshot(cached)
                        cached = snap
                        cachedAt = SystemClock.elapsedRealtime()
                    }
                } finally {
                    synchronized(lock) {
                        if (inflight === job) inflight = null
                    }
                }
            }
            return job
        }
    }
}
