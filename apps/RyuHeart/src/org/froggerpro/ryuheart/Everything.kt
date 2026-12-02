// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import android.widget.Toast

/** "Everything" install: the full tool set for a chroot, behind two confirmations. */
object Everything {
    val FALLBACK_GB: Map<Chroot, Int> = mapOf(Chroot.KALI to 40, Chroot.BLACKARCH to 30, Chroot.PARROT to 15, Chroot.ALPINE to 2)
    val FALLBACK_MINUTES: Map<Chroot, Int> = mapOf(Chroot.KALI to 240, Chroot.BLACKARCH to 180, Chroot.PARROT to 90, Chroot.ALPINE to 10)

    /** A shell command that prints the estimated download size in bytes (0/empty on failure). */
    fun sizeQuery(c: Chroot): String {
        val pkg = Pkg.everything(c).substringAfterLast("-- ").substringBefore(" &&").trim()
        return when {
            c.usesPacman -> "pacman -Sp --print-format %s -- blackarch 2>/dev/null | awk '{s+=\$1} END{print s}'"
            c.usesApk -> "apk -s add -- $pkg 2>/dev/null | awk '/Installing|installed size/{n++} END{print n}'"
            else -> "apt-get --print-uris -qq install -- $pkg 2>/dev/null | awk '{s+=\$3} END{print s}'"
        }
    }

    /** Parses the byte count printed by [sizeQuery]; null when empty or not a positive number. */
    fun parseBytes(c: Chroot, output: String): Long? {
        val n = output.trim().lines().lastOrNull { it.trim().matches(Regex("\\d+")) }?.trim()?.toLongOrNull()
        return if (n != null && n > 0) n else null
    }

    /** A reason string-resource id to disable the Everything button, or null when it is allowed. */
    fun gate(c: Chroot, status: ChrootStatus?, rootOk: Boolean?): Int? = when {
        c.rootOnly && rootOk != true -> R.string.parrot_needs_root
        status == null || !status.exists -> R.string.everything_need_create
        !status.mounted -> R.string.everything_need_mount
        else -> null
    }
}

@Composable
fun EverythingButton(model: AppModel, c: Chroot) {
    val ctx = LocalContext.current
    val status = model.status[c]
    val reason = Everything.gate(c, status, model.rootOk.value)
    var step by remember { mutableStateOf(0) } // 0 none, 1 first confirm, 2 second confirm

    val gb = Everything.FALLBACK_GB[c] ?: 10
    val mins = Everything.FALLBACK_MINUTES[c] ?: 60
    val detail = stringResource(R.string.everything_detail, gb, mins)

    Button(
        enabled = reason == null,
        onClick = { step = 1 },
        modifier = Modifier.padding(vertical = 4.dp),
    ) { Text(stringResource(R.string.everything_install, c.label)) }
    reason?.let { Text(stringResource(it), modifier = Modifier.padding(start = 8.dp)) }

    if (step == 1) AlertDialog(
        onDismissRequest = { step = 0 },
        title = { Text(stringResource(R.string.everything_sure1)) },
        text = { Text(detail) },
        confirmButton = { TextButton(onClick = { step = 2 }) { Text(stringResource(R.string.everything_continue)) } },
        dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.cancel)) } },
    )
    if (step == 2) AlertDialog(
        onDismissRequest = { step = 0 },
        title = { Text(stringResource(R.string.everything_sure2)) },
        text = { Text(detail) },
        confirmButton = {
            TextButton(onClick = {
                step = 0
                Toast.makeText(ctx, R.string.everything_toast, Toast.LENGTH_LONG).show()
                model.run(c, ctx.getString(R.string.everything_install, c.label), Pkg.everything(c))
            }) { Text(stringResource(R.string.everything_yes)) }
        },
        dismissButton = { TextButton(onClick = { step = 0 }) { Text(stringResource(R.string.cancel)) } },
    )
}
