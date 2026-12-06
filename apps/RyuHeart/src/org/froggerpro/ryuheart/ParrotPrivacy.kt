// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** State of the Parrot "our own AnonSurf" Tor routing (kaeru-mode anonsurf-status). */
enum class AnonState { ACTIVE, INACTIVE, UNKNOWN }

/**
 * Pure rules keeping AnonSurf and Dark mode mutually exclusive. AnonSurf may only start in a
 * known OS mode other than Dark and when its own state is known; entering Dark requires stopping
 * it first.
 */
object PrivacyGate {
    fun parseStatus(out: String, exit: Int): AnonState = when {
        exit == 0 || out.trim().equals("active", true) -> AnonState.ACTIVE
        exit == 1 || out.trim().equals("inactive", true) -> AnonState.INACTIVE
        else -> AnonState.UNKNOWN
    }

    fun canStartAnonSurf(osMode: OsMode?, state: AnonState): Boolean =
        osMode != null && osMode != OsMode.DARK && state != AnonState.UNKNOWN

    /** String-resource id explaining why Start is blocked, or null when it is allowed. */
    fun startBlockedReason(osMode: OsMode?, state: AnonState): Int? = when {
        osMode == OsMode.DARK -> R.string.parrot_dark_blocked
        osMode == null -> R.string.parrot_mode_unknown
        state == AnonState.UNKNOWN -> R.string.parrot_state_unknown
        else -> null
    }

    fun needsStopBeforeDark(state: AnonState): Boolean = state == AnonState.ACTIVE
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ParrotPrivacyCard(model: AppModel) {
    val st = model.osModeStatus.value
    val osMode = if (st.available) st.mode else null
    val state = model.anonState.value
    LaunchedEffect(model.rootOk.value) { model.refreshAnonState() }
    val reason = PrivacyGate.startBlockedReason(osMode, state)
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.parrot_privacy), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.parrot_privacy_blurb), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.parrot_tor_state, state.name.lowercase()), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = reason == null && state != AnonState.ACTIVE, onClick = { model.parrotTor(true) }) { Text(stringResource(R.string.parrot_start)) }
                OutlinedButton(enabled = state != AnonState.INACTIVE, onClick = { model.parrotTor(false) }) { Text(stringResource(R.string.parrot_stop)) }
                OutlinedButton(onClick = { model.parrotTorStatus() }) { Text(stringResource(R.string.parrot_status)) }
                OutlinedButton(onClick = {
                    model.run(Chroot.PARROT, "Check Tor IP", "curl -s --socks5-hostname 127.0.0.1:9050 https://check.torproject.org/api/ip")
                }) { Text(stringResource(R.string.parrot_check_tor)) }
            }
            reason?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}
