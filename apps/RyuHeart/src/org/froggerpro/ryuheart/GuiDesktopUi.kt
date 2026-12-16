// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Polished GUI desktop display ergonomics card and display log viewer for RyuHeart.
package org.froggerpro.ryuheart

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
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

    Card(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, KaeruTokens.Cyan.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Default.DesktopWindows, contentDescription = null, tint = KaeruTokens.Cyan)
                Column(Modifier.weight(1f)) {
                    Text(
                        "GUI Desktop Preferences",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "${backend.label} · ${touch.label} · ${if (extMon) "1080p DP" else "Scale ${scale.label}"} · ${if (clipSync) "Clip ON" else "Clip OFF"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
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
                    Row(
                        Modifier.fillMaxWidth().clickable { model.setGuiClipboardSync(!clipSync) }.padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Sync Android ↔ X11 clipboard", style = MaterialTheme.typography.bodySmall)
                            Text("Share copy/paste seamlessly between Android apps and XFCE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = clipSync, onCheckedChange = null)
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { model.setGuiExternalMonitor(!extMon) }.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("External Monitor / USB-C DP (1920×1080 @ 100%)", style = MaterialTheme.typography.bodySmall)
                            Text("Forces exact 1080p landscape desktop for external display + mouse/keyboard", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = extMon, onCheckedChange = null)
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { model.setGuiShowExtraKeys(!extraKeys) }.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Show Termux:X11 extra keys bar", style = MaterialTheme.typography.bodySmall)
                            Text("Quick Ctrl, Alt, Esc, Tab and arrow keys over the desktop", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = extraKeys, onCheckedChange = null)
                    }
                }
                Spacer(Modifier.height(4.dp))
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
        title = { Text("${chroot.label} GUI Display Logs") },
        text = {
            SelectionContainer {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        logText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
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
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Text(" Copy")
            }
        },
    )
}
