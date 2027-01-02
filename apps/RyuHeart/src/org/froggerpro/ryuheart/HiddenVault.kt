// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import org.froggerpro.common.KaeruSuite

/** The calculator itself never mentions its vault, so this is the only way in to set it up. Needs no root. */
@Composable
internal fun HiddenVaultButton() {
    val ctx = LocalContext.current
    val calculator = remember { KaeruSuite.resolvePackage(ctx, KaeruSuite.PKG_CALCULATOR) } ?: return
    FilledTonalButton(
        onClick = {
            runCatching { ctx.startActivity(Intent().setClassName(calculator, "org.froggerpro.calculator.SetupActivity")) }
                .onFailure { Toast.makeText(ctx, "The vault setup could not be opened", Toast.LENGTH_LONG).show() }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Hidden vault setup") }
}
