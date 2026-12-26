// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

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
    val accent = when (state) {
        AnonState.ACTIVE -> KaeruTokens.Emerald
        AnonState.UNKNOWN -> KaeruTokens.Amber
        AnonState.INACTIVE -> KaeruTokens.Violet
    }
    val stateLabel = when (state) {
        AnonState.ACTIVE -> "TOR ACTIVE"
        AnonState.INACTIVE -> "INACTIVE"
        AnonState.UNKNOWN -> "UNKNOWN"
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (state == AnonState.ACTIVE) KaeruTokens.Emerald.copy(alpha = 0.45f) else KaeruTokens.BorderSubtle,
        ),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.VpnLock, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.parrot_privacy),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.asHeading(),
                    )
                    Text(
                        stringResource(R.string.parrot_tor_state, state.name.lowercase()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusPill(stateLabel, accent)
            }

            Text(
                stringResource(R.string.parrot_privacy_blurb),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )

            reason?.let {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(KaeruTokens.Crimson.copy(alpha = 0.12f))
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = KaeruTokens.Crimson, modifier = Modifier.size(16.dp))
                    Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Crimson, modifier = Modifier.weight(1f))
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = reason == null && state != AnonState.ACTIVE,
                    onClick = { model.parrotTor(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Emerald, contentColor = MaterialTheme.colorScheme.onPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.parrot_start), maxLines = 1)
                }
                OutlinedButton(
                    enabled = state != AnonState.INACTIVE,
                    onClick = { model.parrotTor(false) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = KaeruTokens.Crimson),
                    border = BorderStroke(1.dp, if (state != AnonState.INACTIVE) KaeruTokens.Crimson.copy(alpha = 0.5f) else KaeruTokens.BorderSubtle),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.parrot_stop), maxLines = 1)
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { model.parrotTorStatus() }) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.parrot_status))
                }
                OutlinedButton(onClick = {
                    model.run(Chroot.PARROT, "Check Tor IP", "curl -s --socks5-hostname 127.0.0.1:9050 https://check.torproject.org/api/ip")
                }) {
                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.parrot_check_tor))
                }
            }
        }
    }
}
