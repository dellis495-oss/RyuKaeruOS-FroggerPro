// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Polished GUI desktop display ergonomics card and display log viewer for RyuHeart.
package org.froggerpro.ryuheart

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText

/**
 * Collapsible GUI desktop ergonomics card: backend (Termux:X11 / VNC), touch input mode,
 * DPI/panel scale preset, orientation lock, and Termux:X11 extra keys bar toggle.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuiDisplaySettingsCard(model: AppModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val backend = model.displayBackend
    val touch = model.guiTouchMode.value
    val scale = model.guiScale.value
    val orient = model.guiOrientation.value
    val extraKeys = model.guiShowExtraKeys.value
    val clipSync = model.guiClipboardSync.value
    val extMon = model.guiExternalMonitor.value

    Panel() {
        Row(
            Modifier.expander(expanded) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.30f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "GUI Desktop Preferences",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    StatusPill(backend.label, KaeruTokens.Cyan)
                    StatusPill(if (extMon) "1080p DP" else scale.label, KaeruTokens.Violet)
                    StatusPill(if (clipSync) "Clip ON" else "Clip OFF", if (clipSync) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                }
            }
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column {
                Spacer(Modifier.height(10.dp))
                ThinDivider()
                Spacer(Modifier.height(10.dp))
                Text("Display Backend", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Cyan)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (b in GuiBackend.values()) {
                        FilterChip(
                            selected = b == backend,
                            enabled = !model.useProot || b.usesVncServer,
                            onClick = { if (!model.useProot || b.usesVncServer) model.setGuiBackend(b) },
                            label = { Text(b.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Touch Input (Termux:X11)", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Cyan)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in GuiTouchMode.values()) {
                        FilterChip(
                            selected = m == touch,
                            enabled = backend == GuiBackend.X11,
                            onClick = { model.setGuiTouchMode(m) },
                            label = { Text(m.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Desktop Scale (Panels, Icons & Fonts)", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Cyan)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (s in GuiScalePreset.values()) {
                        FilterChip(
                            selected = s == scale,
                            onClick = { model.setGuiScale(s) },
                            label = { Text(s.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("Screen Orientation (Termux:X11)", style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Cyan)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (o in GuiOrientation.values()) {
                        FilterChip(
                            selected = o == orient,
                            enabled = backend == GuiBackend.X11,
                            onClick = { model.setGuiOrientation(o) },
                            label = { Text(o.label) },
                        )
                    }
                }
                if (backend == GuiBackend.X11) {
                    Spacer(Modifier.height(4.dp))
                    SettingSwitchRow(
                        "Sync Android ↔ X11 clipboard",
                        "Share copy/paste seamlessly between Android apps and XFCE",
                        clipSync,
                    ) { model.setGuiClipboardSync(it) }
                    SettingSwitchRow(
                        "External Monitor / USB-C DP (1920×1080 @ 100%)",
                        "Forces exact 1080p landscape desktop for external display + mouse/keyboard",
                        extMon,
                    ) { model.setGuiExternalMonitor(it) }
                    SettingSwitchRow(
                        "Show Termux:X11 extra keys bar",
                        "Quick Ctrl, Alt, Esc, Tab and arrow keys over the desktop",
                        extraKeys,
                    ) { model.setGuiShowExtraKeys(it) }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Changes apply on the next Start in GUI or Re-apply ISO Look.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Scrollable monospace viewer for Termux:X11 & XFCE desktop session logs. */
@Composable
fun GuiLogDialog(model: AppModel, chroot: Chroot, logText: String) {
    val ctx = LocalContext.current
    val dismiss = { model.guiLogOutput.value = null }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text("${chroot.label} GUI Display Logs", fontWeight = FontWeight.SemiBold) },
        text = {
            val boxShape = RoundedCornerShape(12.dp)
            SelectionContainer(
                Modifier
                    .fillMaxWidth()
                    .clip(boxShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, boxShape),
            ) {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
                    Text(
                        logText,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = dismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(onClick = {
                copyText(ctx, "${chroot.label} GUI log", logText)
                Toast.makeText(ctx, "GUI log copied", Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy")
            }
        },
    )
}
