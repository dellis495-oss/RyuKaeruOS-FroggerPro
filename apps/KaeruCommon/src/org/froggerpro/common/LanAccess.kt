// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.common

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Android 17 blocks sockets and service discovery on the local network until the user allows it,
 * for apps that target it. Loopback and the internet are not affected. An app that uses this must
 * declare [PERMISSION] in its own manifest, so the offline apps never pick it up from here.
 */
object LanAccess {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    private const val FIRST_SDK = 37

    fun granted(ctx: Context): Boolean = Build.VERSION.SDK_INT < FIRST_SDK ||
        ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
}

/** Asks for local network access while it is missing; shows nothing once it is allowed. */
@Composable
fun LanAccessCard(reason: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(LanAccess.granted(ctx)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = LanAccess.granted(ctx)
        refused = !granted
    }
    val openSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        granted = LanAccess.granted(ctx)
    }
    if (granted) return
    KaeruCard(modifier = modifier, accent = KaeruTokens.Amber) {
        Text("Local network access is off", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Text(reason, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Button(onClick = {
            if (refused) {
                val details = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", ctx.packageName, null),
                )
                runCatching { openSettings.launch(details) }
            } else {
                ask.launch(LanAccess.PERMISSION)
            }
        }) { Text(if (refused) "Open settings" else "Allow") }
    }
}
