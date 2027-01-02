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

    // Same flavour as this launcher: only that RyuHeart defines the permission this app holds.
    private val pkg = if (ctx.packageName.endsWith(".standalone")) "$RYUHEART.standalone" else RYUHEART
    private val bridge = ComponentName(pkg, "$RYUHEART.KaeruBridgeActivity")
    private val statusUri = Uri.parse("content://$pkg.status/status")
    private val favoritesUri = Uri.parse("content://$pkg.favorites/favorites")

    /** Sends a non-destructive action (see [BridgeSyntax.isSendable]); "burn" is refused here. */
    fun send(action: String): Boolean = BridgeSyntax.isSendable(action) && start(action)

    /** Burn/Panic. Only the hold-to-burn tile calls this. */
    fun sendBurn(): Boolean = start(BURN)

    private fun start(action: String): Boolean = runCatching {
        ctx.startActivity(
            Intent().setComponent(bridge).putExtra("action", action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)

    /** Live status; any failure (RyuHeart missing, permission, timeout) → all unknown. */
    suspend fun status(): StatusSnapshot = withContext(Dispatchers.IO) {
        val signal = CancellationSignal()
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) signal.cancel() }
        try {
            ctx.contentResolver.query(statusUri, null, null, null, null, signal)?.use { c ->
                val k = c.getColumnIndexOrThrow("key")
                val v = c.getColumnIndexOrThrow("value")
                val rows = ArrayList<Pair<String, String>>()
                while (c.moveToNext()) rows += c.getString(k).orEmpty() to c.getString(v).orEmpty()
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
            ctx.contentResolver.query(favoritesUri, null, null, null, null, signal)?.use { c ->
                val id = c.getColumnIndexOrThrow("id")
                val title = c.getColumnIndexOrThrow("title")
                buildList { while (c.moveToNext()) add(RyuFavorite(c.getString(id).orEmpty(), c.getString(title).orEmpty())) }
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
        private const val RYUHEART = "org.froggerpro.ryuheart"
    }
}
