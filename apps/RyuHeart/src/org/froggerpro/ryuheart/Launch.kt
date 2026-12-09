// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.security.MessageDigest

/** Launcher shortcuts (long-press the icon, or pinned to the home screen) and their intents. */
object Launch {
    const val ACTION_SHELL = "org.froggerpro.ryuheart.action.SHELL"
    const val ACTION_FAVORITE = "org.froggerpro.ryuheart.action.FAVORITE"
    const val ACTION_ROLE = "org.froggerpro.ryuheart.action.ROLE"
    const val ACTION_TOOL = "org.froggerpro.ryuheart.action.TOOL"
    const val ACTION_OS_MODE = "org.froggerpro.ryuheart.action.OS_MODE"
    const val ACTION_MOBILE_ADB = "org.froggerpro.ryuheart.action.MOBILE_ADB"
    const val EXTRA_CHROOT = "chroot"
    const val EXTRA_ROLE = "role"
    const val EXTRA_OS_MODE = "os_mode"
    const val EXTRA_ID = "id"
    const val EXTRA_TOKEN = "token"

    /** Dynamic shortcuts shown next to the two static shell shortcuts. */
    private const val DYNAMIC = 3

    /** Per-install secret token attached to intents created by this app (QS tiles & dynamic shortcuts). */
    fun token(ctx: Context): String = Store.secret(ctx)

    fun shellIntent(ctx: Context, c: Chroot): Intent = Intent(ACTION_SHELL)
        .setClass(ctx, MainActivity::class.java)
        .putExtra(EXTRA_CHROOT, c.id)
        .putExtra(EXTRA_TOKEN, token(ctx))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun roleIntent(ctx: Context, r: Role): Intent = Intent(ACTION_ROLE)
        .setClass(ctx, MainActivity::class.java)
        .putExtra(EXTRA_ROLE, r.name)
        .putExtra(EXTRA_TOKEN, token(ctx))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun osModeIntent(ctx: Context, m: OsMode): Intent = Intent(ACTION_OS_MODE)
        .setClass(ctx, MainActivity::class.java)
        .putExtra(EXTRA_OS_MODE, m.id)
        .putExtra(EXTRA_TOKEN, token(ctx))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pinMobileAdbShortcut(ctx: Context): Boolean {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported) return false
        val intent = Intent(ACTION_MOBILE_ADB)
            .setClass(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val info = ShortcutInfo.Builder(ctx, "pin-mobile-adb")
            .setShortLabel("Mobile ADB")
            .setLongLabel("Mobile ADB workbench")
            .setIcon(Icon.createWithResource(ctx, R.mipmap.ic_mobile))
            .setIntent(intent)
            .build()
        return sm.requestPinShortcut(info, null)
    }

    /** Opens the tool browser with its search set to [name]; carries the per-install token. */
    fun toolIntent(ctx: Context, name: String): Intent = Intent(ACTION_TOOL)
        .setClass(ctx, MainActivity::class.java)
        .putExtra(EXTRA_ID, name)
        .putExtra(EXTRA_TOKEN, token(ctx))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    internal fun favoriteIntent(ctx: Context, f: Fav): Intent = Intent(ACTION_FAVORITE)
        .setClass(ctx, MainActivity::class.java)
        .putExtra(EXTRA_ID, f.id)
        .putExtra(EXTRA_TOKEN, token(ctx))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** True only for intents this app created (the per-install token is never shown to other apps). */
    fun trusted(ctx: Context, i: Intent): Boolean {
        val tok = i.getStringExtra(EXTRA_TOKEN) ?: return false
        return MessageDigest.isEqual(tok.toByteArray(), token(ctx).toByteArray())
    }

    private fun shortcut(ctx: Context, f: Fav): ShortcutInfo =
        ShortcutInfo.Builder(ctx, "fav-${f.id}")
            .setShortLabel(f.title.take(25).ifBlank { "Command" })
            .setLongLabel("${f.title} (${f.chroot.label})".take(80))
            .setIcon(Icon.createWithResource(ctx, R.drawable.ic_launcher))
            .setIntent(favoriteIntent(ctx, f))
            .build()

    /** Keep dynamic shortcuts = first favorites; disable pinned ones whose favorite is gone. */
    fun sync(ctx: Context, favorites: List<Fav>, removedIds: List<String> = emptyList()) {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
        try {
            sm.dynamicShortcuts = favorites.take(DYNAMIC).map { shortcut(ctx, it) }
            sm.updateShortcuts(favorites.map { shortcut(ctx, it) })
            if (removedIds.isNotEmpty()) sm.disableShortcuts(removedIds.map { "fav-$it" }, "Favorite deleted")
        } catch (e: Exception) {
            // Rate limits or launcher quirks: shortcuts are a convenience, never fail the app.
        }
    }

    /** Ask the launcher to pin [f] to the home screen. False if the launcher cannot. */
    fun pin(ctx: Context, f: Fav): Boolean {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        return sm.isRequestPinShortcutSupported && sm.requestPinShortcut(shortcut(ctx, f), null)
    }
}

/** Quick Settings tile: opens a root shell in the last-used chroot (after unlocking). */
class ShellTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.label = "Chroot shell"
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = Store.lastChroot(this).label
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        // Never open a root shell over the lock screen.
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val i = Launch.shellIntent(this, Store.lastChroot(this))
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

/** Quick Settings tile that unlocks and opens Chroots directly to a specific Quick role. */
abstract class RoleTileService(
    private val role: Role,
    private val labelText: String,
    private val subText: String,
) : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.label = labelText
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = subText
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val i = Launch.roleIntent(this, role)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, role.ordinal + 10, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

class BlueTileService : RoleTileService(Role.BLUE, "Blue Team", "Defense & check")
class OsintTileService : RoleTileService(Role.OSINT, "OSINT", "Recon & OSINT")
class MobileTileService : RoleTileService(Role.MOBILE, "Mobile Analyst", "APK, proxy & ADB")
class DarkTileService : RoleTileService(Role.DARK, "Dark / Ghost", "Tor & anonymity")
class WirelessTileService : RoleTileService(Role.WIRELESS, "Wireless / RF", "Adapters & RF")

/** Quick Settings tile that unlocks and activates a system-wide Ryū KaeruOS security posture. */
abstract class OsModeTileService(
    private val mode: OsMode,
    private val labelText: String,
    private val subText: String,
) : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.label = labelText
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = subText
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val i = Launch.osModeIntent(this, mode)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, mode.ordinal + 40, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

class HardenedTileService : OsModeTileService(OsMode.HARDENED, "Hardened", "Travel lockdown")
