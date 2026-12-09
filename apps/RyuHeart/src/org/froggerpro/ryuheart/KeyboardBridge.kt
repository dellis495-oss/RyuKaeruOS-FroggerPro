// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Signature-guarded bridge allowing KaeruKeyboard (signed with the same release key) to launch
// RyuHeart shell/roles/postures and read saved favorite commands without exposing Launch.token.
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
import org.froggerpro.common.bridge.BridgeAction

class KeyboardBridgeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent?.getStringExtra("action")
        val roles = Role.values().map { it.name }.toSet()
        val modes = OsMode.values().map { it.id }.toSet()
        val chroots = Chroot.values().map { it.id }.toSet()
        val parsed = BridgeAction.Parser.parse(raw, roles, modes, chroots)
        if (parsed == null) {
            finish()
            return
        }

        val target: Intent? = when (parsed) {
            BridgeAction.Shell -> Launch.shellIntent(this, Store.lastChroot(this))
            is BridgeAction.Role -> Role.values().firstOrNull { it.name == parsed.name }?.let { Launch.roleIntent(this, it) }
            is BridgeAction.OsMode -> OsMode.values().firstOrNull { it.id == parsed.id }?.let { Launch.osModeIntent(this, it) }
            // Task 2 implements Tool/Fav/Burn/ShellIn; until then they are ignored.
            is BridgeAction.Tool, is BridgeAction.Fav, BridgeAction.Burn, is BridgeAction.ShellIn -> null
        }
        if (target == null) {
            finish()
            return
        }

        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked) {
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
}

class FavoritesProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val cursor = MatrixCursor(arrayOf("id", "title", "command", "chroot"))
        if (uri.path != "/favorites") return cursor
        val ctx = context ?: return cursor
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
