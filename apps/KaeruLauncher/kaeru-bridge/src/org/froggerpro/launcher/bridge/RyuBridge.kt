// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.bridge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.froggerpro.common.bridge.StatusSnapshot
import org.froggerpro.launcher.core.BridgeSyntax

/** A RyuHeart saved favorite as the launcher sees it. */
data class RyuFavorite(val id: String, val title: String)

/** Client for RyuHeart's signature-guarded bridge (KaeruBridgeActivity, status and favorites providers). */
class RyuBridge(context: Context) {
    private val ctx = context.applicationContext

    /** Sends a non-destructive action (see [BridgeSyntax.isSendable]); "burn" is refused here. */
    fun send(action: String): Boolean = BridgeSyntax.isSendable(action) && start(action)

    /** Burn/Panic. Only the hold-to-burn tile calls this. */
    fun sendBurn(): Boolean = start(BURN)

    private fun start(action: String): Boolean = runCatching {
        ctx.startActivity(
            Intent().setComponent(BRIDGE).putExtra("action", action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    /** Live status; any failure (RyuHeart missing, permission, timeout) → all unknown. */
    suspend fun status(): StatusSnapshot = withContext(Dispatchers.IO) {
        val signal = CancellationSignal()
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) signal.cancel() }
        try {
            ctx.contentResolver.query(STATUS, null, null, null, null, signal)?.use { c ->
                val k = c.getColumnIndexOrThrow("key")
                val v = c.getColumnIndexOrThrow("value")
                val rows = ArrayList<Pair<String, String>>()
                while (c.moveToNext()) rows += c.getString(k) to c.getString(v)
                StatusSnapshot.fromRows(rows)
            } ?: StatusSnapshot.fromRows(emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            StatusSnapshot.fromRows(emptyList())
        } finally {
            handle?.dispose()
        }
    }

    suspend fun favorites(): List<RyuFavorite> = withContext(Dispatchers.IO) {
        val signal = CancellationSignal()
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) signal.cancel() }
        try {
            ctx.contentResolver.query(FAVORITES, null, null, null, null, signal)?.use { c ->
                val id = c.getColumnIndexOrThrow("id")
                val title = c.getColumnIndexOrThrow("title")
                buildList { while (c.moveToNext()) add(RyuFavorite(c.getString(id), c.getString(title))) }
            }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        } finally {
            handle?.dispose()
        }
    }

    companion object {
        private const val BURN = "burn"
        private val BRIDGE = ComponentName("org.froggerpro.ryuheart", "org.froggerpro.ryuheart.KaeruBridgeActivity")
        private val STATUS = Uri.parse("content://org.froggerpro.ryuheart.status/status")
        private val FAVORITES = Uri.parse("content://org.froggerpro.ryuheart.favorites/favorites")
    }
}
