// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Signature-guarded bridge allowing KaeruKeyboard (signed with the same release key) to launch
// RyuHeart shell/roles/postures/tools/favorites/burn and read saved favorite commands without exposing Launch.token.
package org.froggerpro.ryuheart

import android.app.Activity
import android.app.KeyguardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.CovertPanic
import org.froggerpro.common.bridge.BridgeAction

/** Process-wide scope for bridge work that must outlive the (NoDisplay) activity, e.g. Burn. */
object BridgeScope : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.IO)

object KaeruBridge {
    /** Pure gate: Burn is never run over the lock screen; everything else is gated elsewhere. */
    fun shouldRun(action: BridgeAction, locked: Boolean): Boolean =
        !(action == BridgeAction.Burn && locked)
}

class KaeruBridgeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent?.getStringExtra("action")
        val roles = Role.values().map { it.name }.toSet()
        val modes = OsMode.values().map { it.id }.toSet()
        val chroots = Chroot.values().map { it.id }.toSet()
        val parsed = BridgeAction.Parser.parse(raw, roles, modes, chroots)
        val km = getSystemService(KeyguardManager::class.java)
        val locked = km != null && km.isKeyguardLocked
        if (parsed == null || !KaeruBridge.shouldRun(parsed, locked)) {
            finish()
            return
        }

        if (parsed == BridgeAction.Burn) {
            burn()
            finish()
            return
        }

        val target: Intent? = when (parsed) {
            BridgeAction.Shell -> Launch.shellIntent(this, Store.lastChroot(this))
            is BridgeAction.Role -> Role.values().firstOrNull { it.name == parsed.name }?.let { Launch.roleIntent(this, it) }
            is BridgeAction.OsMode -> OsMode.values().firstOrNull { it.id == parsed.id }?.let { Launch.osModeIntent(this, it) }
            is BridgeAction.Tool -> Launch.toolIntent(this, parsed.name)
            is BridgeAction.Fav -> Store.favorites(this).firstOrNull { it.id == parsed.id }?.let { Launch.favoriteIntent(this, it) }
            is BridgeAction.ShellIn -> Chroot.values().firstOrNull { it.id == parsed.chroot }?.let { Launch.shellIntent(this, it) }
            BridgeAction.Burn -> null
        }
        if (target == null) {
            finish()
            return
        }

        if (locked && km != null) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        runCatching { startActivity(target) }
                        finish()
                    }

                    override fun onDismissCancelled() { finish() }
                    override fun onDismissError() { finish() }
                },
            )
        } else {
            runCatching { startActivity(target) }
            finish()
        }
    }

    /** Wipe RyuHeart traces and burn the dark session without needing an AppModel or this activity. */
    private fun burn() {
        val app = applicationContext
        BridgeScope.launch {
            val text = runCatching {
                burnSession(app, root = Root.available())
            }.getOrElse { "Burn failed: ${it.message ?: it.javaClass.simpleName}" }
            withContext(Dispatchers.Main) { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }
        }
    }
}

class FavoritesProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    /** A decoy vault was opened in KaeruPass or KaeruNotes: run kaeru-panic as root, without a trace on screen. */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (method != CovertPanic.METHOD) return null
        // The system checks the provider's permission for query(), but leaves call() to us. The
        // name differs between the ROM and standalone builds, so take it from the manifest.
        ctx.enforceCallingPermission(readPermission ?: return null, "KAERU_BRIDGE")
        BridgeScope.launch {
            runCatching { Root.run("for p in /system_ext/bin /system/bin; do [ -f \$p/kaeru-panic ] && exec sh \$p/kaeru-panic --covert; done", 60) }
        }
        return Bundle()
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val ctx = context ?: return MatrixCursor(arrayOf("id", "title", "command", "chroot"))
        if (uri.path == "/vars") {
            val cursor = MatrixCursor(arrayOf("key", "value"))
            val priority = listOf("TARGET", "DOMAIN", "URL", "IFACE", "ADB_TARGET", "PKG")
            val vars = Store.vars(ctx)
            val orderedKeys = (priority.filter { it in vars } + vars.keys.filter { it !in priority }.sorted())
            for (k in orderedKeys) {
                val v = vars[k]?.trim().orEmpty()
                if (v.isNotEmpty()) cursor.addRow(arrayOf(k, v))
            }
            return cursor
        }
        val cursor = MatrixCursor(arrayOf("id", "title", "command", "chroot"))
        if (uri.path != "/favorites") return cursor
        for (fav in Store.favorites(ctx)) {
            cursor.addRow(arrayOf(fav.id, fav.title, fav.command, fav.chroot.id))
        }
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.org.froggerpro.ryuheart.favorites"

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        throw UnsupportedOperationException("FavoritesProvider is read-only")
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("FavoritesProvider is read-only")
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        throw UnsupportedOperationException("FavoritesProvider is read-only")
    }
}
