// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The screens that only Kaeru Onion has. */
@Composable
internal fun OnionHome(activity: MainActivity) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        Text("Kaeru Onion", style = MaterialTheme.typography.headlineMedium)
        when {
            activity.engineLeaks -> Text("This phone's web engine can show sites your real address, so nothing opens here.", color = MaterialTheme.colorScheme.error)
            activity.tor -> Text("Connected to Tor")
            else -> {
                Text("Connecting to Tor: ${activity.ownTor.percent}%")
                LinearProgressIndicator({ activity.ownTor.percent / 100f }, Modifier.fillMaxWidth())
                activity.ownTor.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Text("If this takes minutes, your network may block Tor. Try a bridge in the menu.", color = quiet)
            }
        }
        if (activity.tor) HomeLink(activity)
        Text("Safety: ${activity.safety.label}", color = quiet)
        if (activity.clockShows) Text("On this phone, sites can see your time zone.", color = MaterialTheme.colorScheme.error)
        Text("Sites don't see your address. They can still notice that this is not the official Tor Browser, and may recognise this phone " +
            "on a later visit. If your safety depends on not being recognised, use Tor Browser.", color = quiet, style = MaterialTheme.typography.bodySmall)
    }

@Composable
internal fun OnionSettings(activity: MainActivity, onClose: () -> Unit) {
    var bridges by remember { mutableStateOf(false) }
    Text("Safety (a change closes all pages)")
    Safety.entries.forEach { s -> FilterChip(activity.safety == s, { if (activity.safety != s) { activity.useSafety(s); onClose() } }, { Text(s.label) }) }
    Text(activity.safety.about, style = MaterialTheme.typography.bodySmall)
    TextButton({ bridges = true }) { Text(if (activity.bridgeText().isEmpty()) "Use a bridge" else "Bridges are on") }
    if (bridges) BridgeDialog(activity) { bridges = false; onClose() }
}

@Composable
private fun BridgeDialog(activity: MainActivity, onClose: () -> Unit) {
    var text by remember { mutableStateOf(activity.bridgeText()) }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Bridges") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text("A bridge hides from your network that you use Tor. One per line. Empty means no bridge. You get private ones at bridges.torproject.org.")
                OutlinedTextField(text, { text = it; wrong = false }, Modifier.fillMaxWidth(), isError = wrong, minLines = 3, maxLines = 8,
                    supportingText = if (wrong) ({ Text("At least one line is not an obfs4 or plain bridge.") }) else null)
                TextButton({ text = activity.builtInBridges(); wrong = false }) { Text("Fill in the well-known ones") }
            }
        },
        confirmButton = { TextButton({ if (activity.useBridges(text)) onClose() else wrong = true }) { Text("Save") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
