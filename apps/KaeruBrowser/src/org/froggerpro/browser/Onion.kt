// SPDX-FileCopyrightText: 2027 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.browser

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

/** The screens that only Kaeru Onion has. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnionHome(activity: MainActivity) {
    val accent = when {
        activity.engineLeaks -> KaeruTokens.Crimson
        activity.tor -> KaeruTokens.EmeraldGlow
        else -> KaeruTokens.Amber
    }
    val emblemIcon = when {
        activity.engineLeaks -> Icons.Filled.Warning
        activity.tor -> Icons.Filled.EnhancedEncryption
        else -> Icons.Filled.VpnLock
    }
    val haloBrush = remember(accent) {
        Brush.radialGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.04f)))
    }
    val ringBorder = remember(accent) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.72f), accent.copy(alpha = 0.18f)))
    }
    val bridgesOn = activity.bridgeText().isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(haloBrush)
                .border(1.5.dp, ringBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = emblemIcon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(36.dp),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Kaeru Onion",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StatusPill("Tor Only", KaeruTokens.Emerald)
                StatusPill("Safety: ${activity.safety.label}", KaeruTokens.Cyan)
                if (bridgesOn) StatusPill("Bridges On", KaeruTokens.EmeraldGlow)
            }
        }

        KaeruCard(accent = accent) {
            when {
                activity.engineLeaks -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = KaeruTokens.Crimson,
                            modifier = Modifier.size(20.dp),
                        )
                        StatusPill("Engine Blocked", KaeruTokens.Crimson)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "This phone's web engine can show sites your real address, so nothing opens here.",
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                activity.tor -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(KaeruTokens.Emerald.copy(alpha = 0.18f))
                                .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VerifiedUser,
                                contentDescription = null,
                                tint = KaeruTokens.EmeraldGlow,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Connected to Tor",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = KaeruTokens.EmeraldGlow,
                            )
                            Text(
                                text = "All traffic is isolated inside the built-in Tor circuit.",
                                fontSize = 12.5.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                        }
                        StatusPill("Ready", KaeruTokens.Emerald)
                    }
                }
                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Connecting to Tor",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = KaeruTokens.TextPrimary,
                        )
                        StatusPill("${activity.ownTor.percent}%", KaeruTokens.Amber)
                    }
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { activity.ownTor.percent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = KaeruTokens.Amber,
                        trackColor = KaeruTokens.SurfaceHighest,
                    )
                    activity.ownTor.problem?.let { err ->
                        Spacer(Modifier.height(10.dp))
                        val errShape = remember { RoundedCornerShape(10.dp) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(errShape)
                                .background(KaeruTokens.Crimson.copy(alpha = 0.14f))
                                .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.42f), errShape)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = KaeruTokens.Crimson,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = err,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "If this takes minutes, your network may block Tor. Try a bridge in the menu.",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                }
            }
        }

        if (activity.tor) HomeLink(activity)

        if (activity.clockShows) {
            KaeruCard(accent = KaeruTokens.Amber) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = KaeruTokens.Amber,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "On this phone, sites can see your time zone.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = KaeruTokens.TextPrimary,
                    )
                }
            }
        }

        Text(
            text = "Sites don't see your address. They can still notice that this is not the official Tor Browser, and may recognise this phone " +
                "on a later visit. If your safety depends on not being recognised, use Tor Browser.",
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = KaeruTokens.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnionSettings(activity: MainActivity, onClose: () -> Unit) {
    var bridges by remember { mutableStateOf(false) }
    val bridgesConfigured = activity.bridgeText().isNotEmpty()
    val bridgeRowShape = remember { RoundedCornerShape(12.dp) }
    val iconShape = remember { RoundedCornerShape(9.dp) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Safety level",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = KaeruTokens.TextPrimary,
            )
            Text(
                text = "Changing safety closes all open pages",
                fontSize = 11.5.sp,
                color = KaeruTokens.TextMuted,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Safety.entries.forEach { s ->
                FilterChip(
                    selected = activity.safety == s,
                    onClick = { if (activity.safety != s) { activity.useSafety(s); onClose() } },
                    label = { Text(s.label, fontWeight = if (activity.safety == s) FontWeight.Bold else FontWeight.Medium) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = KaeruTokens.SurfaceElevated,
                        labelColor = KaeruTokens.TextSecondary,
                        selectedContainerColor = KaeruTokens.ActivePill,
                        selectedLabelColor = KaeruTokens.EmeraldGlow,
                    ),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(KaeruTokens.Surface)
                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(
                text = activity.safety.about,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = KaeruTokens.TextSecondary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(bridgeRowShape)
                .background(KaeruTokens.Surface)
                .border(
                    1.dp,
                    if (bridgesConfigured) KaeruTokens.Emerald.copy(alpha = 0.45f) else KaeruTokens.BorderSubtle,
                    bridgeRowShape,
                )
                .clickable(role = Role.Button) { bridges = true }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(iconShape)
                    .background(KaeruTokens.Cyan.copy(alpha = if (bridgesConfigured) 0.18f else 0.08f))
                    .border(1.dp, KaeruTokens.Cyan.copy(alpha = if (bridgesConfigured) 0.36f else 0.18f), iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Hub,
                    contentDescription = null,
                    tint = if (bridgesConfigured) KaeruTokens.Cyan else KaeruTokens.TextSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = if (bridgesConfigured) "Bridges are on" else "Use a bridge",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = KaeruTokens.TextPrimary,
                )
                Text(
                    text = "Obfuscate Tor traffic on restricted networks",
                    fontSize = 11.5.sp,
                    color = KaeruTokens.TextSecondary,
                )
            }
            StatusPill(
                text = if (bridgesConfigured) "On" else "Off",
                color = if (bridgesConfigured) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
            )
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = KaeruTokens.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
    if (bridges) BridgeDialog(activity) { bridges = false; onClose() }
}

@Composable
private fun BridgeDialog(activity: MainActivity, onClose: () -> Unit) {
    var text by remember { mutableStateOf(activity.bridgeText()) }
    var wrong by remember { mutableStateOf(false) }
    KaeruAlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Hub, contentDescription = null, tint = KaeruTokens.Emerald) },
        title = { Text("Tor Bridges", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "A bridge hides from your network that you use Tor. One per line. Empty means no bridge. You get private ones at bridges.torproject.org.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = KaeruTokens.TextSecondary,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; wrong = false },
                    modifier = Modifier.fillMaxWidth(),
                    isError = wrong,
                    minLines = 3,
                    maxLines = 8,
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    placeholder = { Text("obfs4 ...", fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                    supportingText = if (wrong) {
                        { Text("At least one line is not an obfs4 or plain bridge.") }
                    } else {
                        null
                    },
                )
                OutlinedButton(
                    onClick = { text = activity.builtInBridges(); wrong = false },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Fill in the well-known ones", fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            TextButton({ if (activity.useBridges(text)) onClose() else wrong = true }) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
