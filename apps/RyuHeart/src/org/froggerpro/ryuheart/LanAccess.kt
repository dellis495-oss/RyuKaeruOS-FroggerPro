// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Android 17 blocks an app's sockets and service discovery on the local network until the user
 * allows it, for apps targeting that version. Rootless PRoot tools run as this app, so it covers
 * them too. Loopback and the internet are not affected.
 */
object LanAccess {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val FIRST_SDK = 37

    fun granted(ctx: Context): Boolean = Build.VERSION.SDK_INT < FIRST_SDK ||
        ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}

/** Asks for local network access when it is missing; shows nothing once it is allowed. */
@Composable
internal fun LanAccessNotice(reason: String, modifier: Modifier = Modifier, onGranted: () -> Unit = {}) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(LanAccess.granted(ctx)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok || LanAccess.granted(ctx)
        refused = !granted
        if (granted) onGranted()
    }
    if (granted) return
    Notice(
        title = "Local network access is off",
        text = reason,
        tone = Tone.WARN,
        modifier = modifier.padding(bottom = 4.dp),
        actionLabel = if (refused) "Open settings" else "Allow",
        onAction = {
            if (LanAccess.granted(ctx)) {
                granted = true
                onGranted()
            } else if (refused) {
                runCatching {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                    )
                }
                refused = false
            } else {
                launcher.launch(LanAccess.PERMISSION)
            }
        },
    )
}
