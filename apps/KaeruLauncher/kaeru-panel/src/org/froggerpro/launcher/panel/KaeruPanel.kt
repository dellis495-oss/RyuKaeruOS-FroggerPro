// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.froggerpro.common.DevicePulse
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruMark
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.bridge.StatusSnapshot
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SessionWipe
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.bridge.RyuFavorite
import org.froggerpro.launcher.core.AppEntry
import org.froggerpro.launcher.core.Shortcut
import org.froggerpro.launcher.settings.NotesStore
import org.froggerpro.launcher.settings.Prefs

private val ObsidianSheenTop = Color(0xFF191922)
private val ObsidianSheenBottom = Color(0xFF121218)
private val ObsidianBorder = Color(0xFF2A2B36)
private val ObsidianBorderSpecular = Color(0xFF3A3D4D)
private val EmeraldGlow = Color(0xFF2CE896)
private val PanelCardSheenBrush = Brush.verticalGradient(
    listOf(Color(0xFF1C2324), ObsidianSheenTop, ObsidianSheenBottom),
)
private val PanelCardBorderBrush = Brush.verticalGradient(
    listOf(ObsidianBorderSpecular, ObsidianBorder, Color(0xFF20212B)),
)
private val PanelTileSheenBrush = Brush.verticalGradient(
    listOf(Color(0xFF1A1A23), Color(0xFF0E0E13)),
)
private val PanelTileBorderBrush = Brush.verticalGradient(
    listOf(ObsidianBorderSpecular, ObsidianBorder),
)
private val PanelNoteRowBrush = Brush.verticalGradient(
    listOf(Color(0xFF14141B), Color(0xFF0D0D12)),
)
private val PanelAccentBarBrush = Brush.verticalGradient(
    listOf(EmeraldGlow, KaeruTokens.Emerald),
)

private data class SuiteApp(
    val label: String,
    val pkg: String,
    val mark: String,
    val action: String? = null,
    val icon: ImageVector? = null,
)

private val SUITE = listOf(
    SuiteApp("Crybaby", "org.froggerpro.assistant", "assistant"),
    SuiteApp("RyuHeart", "org.froggerpro.ryuheart", "frog"),
    SuiteApp("OSINT", "org.froggerpro.osint", "osint"),
    SuiteApp("Recon", "org.froggerpro.recon", "recon"),
    SuiteApp("Dolphy", "org.froggerpro.dolphy", "dolphy"),
    SuiteApp("Files", "org.froggerpro.files", "files"),
    SuiteApp("Privacy", "org.froggerpro.privacyaudit", "privacyaudit"),
    SuiteApp("Glyph", "org.froggerpro.glyph", "glyph"),
    SuiteApp("Camera", "org.froggerpro.camera", "camera"),
    SuiteApp("QR", "org.froggerpro.qr", "qr"),
    SuiteApp("Keyboard", "org.froggerpro.keyboard", "keyboard"),
    SuiteApp("Browser", "org.froggerpro.browser", "browser", icon = Icons.Filled.Public),
    SuiteApp("Onion", "org.froggerpro.onion", "onion", icon = Icons.Filled.Security),
    SuiteApp("Veil", "org.froggerpro.veil", "veil", icon = Icons.Filled.VpnLock),
    SuiteApp("Gallery", "org.froggerpro.gallery", "gallery", icon = Icons.Filled.PhotoLibrary),
    SuiteApp("Calculator", "org.froggerpro.calculator", "calculator", icon = Icons.Filled.Calculate),
    SuiteApp("Messages", "org.froggerpro.messages", "messages", icon = Icons.Filled.Sms),
    SuiteApp("Contacts", "org.froggerpro.contacts", "contacts", icon = Icons.Filled.Contacts),
    SuiteApp("Phone", "org.froggerpro.phone", "phone", icon = Icons.Filled.Call),
    SuiteApp("Clock", "org.froggerpro.clock", "clock", icon = Icons.Filled.Alarm),
    SuiteApp("Pass", "org.froggerpro.pass", "pass", icon = Icons.Filled.Key),
    SuiteApp("Notes", "org.froggerpro.notes", "notes", icon = Icons.Filled.Description),
    SuiteApp("Net", "org.froggerpro.net", "net", icon = Icons.Filled.Lan),
    SuiteApp("Drop", "org.froggerpro.drop", "drop", icon = Icons.Filled.Share),
    SuiteApp("Voice", "org.froggerpro.voice", "voice", icon = Icons.Filled.Mic),
    SuiteApp("SDR", "org.froggerpro.sdr", "sdr", icon = Icons.Filled.Sensors),
    SuiteApp("Security", "org.froggerpro.ryuheart", "privacyaudit", "org.froggerpro.ryuheart.action.SECURITY_SETTINGS"),
)

private data class RoleTileSpec(val label: String, val role: String, val icon: ImageVector, val accent: Color)

private val ROLES = listOf(
    RoleTileSpec("Red", "RED", Icons.Filled.BugReport, KaeruTokens.Crimson),
    RoleTileSpec("Blue", "BLUE", Icons.Filled.Shield, KaeruTokens.Cyan),
    RoleTileSpec("DarkTor", "DARK", Icons.Filled.VpnLock, KaeruTokens.Violet),
    RoleTileSpec("RF", "WIRELESS", Icons.Filled.Radar, KaeruTokens.Amber),
    RoleTileSpec("Lab", "LAB", Icons.Filled.Science, KaeruTokens.Emerald),
)

private val POSTURES = listOf("ops", "dark", "hardened", "lab", "rf")

private data class GlyphControlSpec(val label: String, val cue: String, val icon: ImageVector, val accent: Color)

private val GLYPH_CONTROLS = listOf(
    GlyphControlSpec("Frog", "frog", Icons.Filled.AutoAwesome, KaeruTokens.Emerald),
    GlyphControlSpec("Shield", "shield", Icons.Filled.Security, KaeruTokens.Cyan),
    GlyphControlSpec("Torch", "torch", Icons.Filled.FlashlightOn, KaeruTokens.Amber),
    GlyphControlSpec("Off", "off", Icons.Filled.FlashlightOff, KaeruTokens.SlateMuted),
)

private val PANEL_WIDGETS = listOf(
    "Clock", "Health", "Assistant", "Status", "Posture", "Glyph", "Notes", "Suite", "Roles", "Shortcuts",
)

private val QUICK_CMD_SHORTCUTS = listOf(
    Shortcut("> sys", "cmd:sys"),
    Shortcut("> uuid", "cmd:uuid"),
    Shortcut("> pass", "cmd:pass"),
    Shortcut("> glyph torch", "cmd:glyph torch"),
    Shortcut("> glyph off", "cmd:glyph off"),
    Shortcut("> ryu status", "cmd:ryu status"),
)

/** The swipe-left Kaeru panel: status, posture switcher, Glyph controls, notes, suite, roles, shortcuts, hold-only Burn. */
@Composable
fun KaeruPanel(close: () -> Unit) {
    val ctx = LocalContext.current
    val bridge = remember { RyuBridge(ctx) }
    val store = remember { ShortcutStore(ctx) }
    var status by remember { mutableStateOf<StatusSnapshot?>(null) }
    var suiteApps by remember { mutableStateOf<List<SuiteApp>>(emptyList()) }
    var shortcuts by remember { mutableStateOf(store.load()) }
    var hidden by remember { mutableStateOf(loadHiddenWidgets(ctx)) }
    var editing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }

    val notesVersion = NotesStore.version
    val notes = remember(notesVersion) { NotesStore.load(ctx) }

    LaunchedEffect(Unit) {
        suiteApps = withContext(Dispatchers.IO) {
            SUITE.filter { suitePackage(ctx, it.pkg) != null }
        }
    }
    LaunchedEffect(hidden) {
        if ("Status" in hidden && "Posture" in hidden) return@LaunchedEffect
        while (true) {
            status = bridge.status()
            delay(StatusSnapshot.CACHE_MS)
        }
    }

    fun run(action: String) {
        when {
            action.startsWith("app:") -> {
                if (KaeruLauncherHost.apps.launch(action.removePrefix("app:"))) close()
                else Toast.makeText(ctx, "App unavailable", Toast.LENGTH_SHORT).show()
            }
            action.startsWith("cmd:") -> {
                val cmd = action.removePrefix("cmd:").trim()
                if (!TerminalCommandBus.run(cmd)) {
                    Toast.makeText(ctx, "Terminal unavailable", Toast.LENGTH_SHORT).show()
                }
            }
            action.startsWith("glyph:") -> {
                val cue = action.removePrefix("glyph:")
                if (GlyphBridge.send(ctx, cue)) {
                    Toast.makeText(ctx, "Glyph: $cue", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(ctx, "KaeruGlyph unavailable", Toast.LENGTH_SHORT).show()
                }
            }
            else -> {
                val ok = bridge.send(action)
                if (ok) close() else Toast.makeText(ctx, "RyuHeart bridge unavailable", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card("Ryū KaeruOS") {
            if ("Clock" !in hidden) {
                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        now = System.currentTimeMillis()
                        delay(60000L - now % 60000L)
                    }
                }
                Text(
                    android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(now)),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text(
                    java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL).format(java.util.Date(now)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if ("Health" !in hidden) DevicePulse(compact = true)
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if ("Assistant" !in hidden) {
                    Button(onClick = {
                        if (launchSuite(ctx, SUITE.first { it.pkg == "org.froggerpro.assistant" })) close()
                        else Toast.makeText(ctx, "Crybaby unavailable", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Filled.SmartToy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ask Kaeru")
                    }
                } else {
                    Spacer(Modifier.height(1.dp))
                }
                TextButton(onClick = { editing = !editing }) {
                    Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (editing) "Done" else "Customize")
                }
            }
            if (editing) {
                Chips(PANEL_WIDGETS.map { name ->
                    // "Assistant" stays the saved name, so nobody's hidden panels come back.
                    val shown = if (name == "Assistant") "Crybaby" else name
                    (if (name in hidden) "+ $shown" else "✓ $shown") to {
                        val next = if (name in hidden) hidden - name else hidden + name
                        hidden = next
                        Prefs.update(ctx) { it.copy(panelHiddenWidgets = next) }
                    }
                })
            }
        }

        if ("Status" !in hidden) Card("Status") { StatusLines(status) }

        if ("Posture" !in hidden) {
            Card("OS Posture") {
                PostureSwitcher(
                    active = status?.posture,
                    onPick = { p -> run("osmode:$p") },
                )
            }
        }

        // Only phones with Glyph lights have the Glyph app.
        if ("Glyph" !in hidden && GlyphBridge.isInstalled(ctx)) {
            Card("Glyph Quick Controls") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (g in GLYPH_CONTROLS) {
                        VisualActionTile(
                            label = g.label,
                            icon = g.icon,
                            accent = g.accent,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (GlyphBridge.send(ctx, g.cue)) {
                                    Toast.makeText(ctx, "Glyph → ${g.label}", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(ctx, "KaeruGlyph unavailable", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                }
            }
        }

        if ("Notes" !in hidden) {
            Card("Scratchpad Notes") {
                ScratchpadWidget(
                    notes = notes,
                    onAdd = { text -> NotesStore.add(ctx, text) },
                    onDelete = { idx -> NotesStore.removeAt(ctx, idx) },
                    onCopy = { text ->
                        copyToClipboard(ctx, text)
                        Toast.makeText(ctx, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                    onClear = {
                        NotesStore.clear(ctx)
                        Toast.makeText(ctx, "Notes cleared", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }

        if ("Suite" !in hidden) {
            Card("Kaeru suite") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    suiteApps.chunked(3).forEach { rowApps ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (app in rowApps) {
                                val tileShape = RoundedCornerShape(14.dp)
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(tileShape)
                                        .background(PanelTileSheenBrush, tileShape)
                                        .border(1.dp, PanelTileBorderBrush, tileShape)
                                        .clickable { if (launchSuite(ctx, app)) close() }
                                        .padding(vertical = 10.dp, horizontal = 6.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (app.icon != null) {
                                        Box(
                                            Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(KaeruTokens.Emerald.copy(alpha = 0.14f))
                                                .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.30f), RoundedCornerShape(9.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(app.icon, contentDescription = null, tint = EmeraldGlow, modifier = Modifier.size(17.dp))
                                        }
                                    } else {
                                        KaeruMark(symbol = app.mark)
                                    }
                                    Text(
                                        app.label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            repeat(3 - rowApps.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        if ("Roles" !in hidden) {
            Card("Role boards") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (r in ROLES) {
                        VisualActionTile(
                            label = r.label,
                            icon = r.icon,
                            accent = r.accent,
                            modifier = Modifier.weight(1f),
                            onClick = { run("role:${r.role}") },
                        )
                    }
                }
            }
        }

        if ("Shortcuts" !in hidden) {
            Card("Shortcuts") {
                ShortcutChips(
                    shortcuts,
                    onRun = { run(it.action) },
                    onRemove = { s -> shortcuts = shortcuts - s; store.save(shortcuts) },
                    onAdd = { adding = true },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        BurnTile(onBurn = {
            val sent = bridge.sendBurn()
            BurnCleanup.wipeLocalTraces(ctx)
            close()
            if (!sent) Toast.makeText(ctx, "Burn local traces wiped (RyuHeart bridge unavailable)", Toast.LENGTH_LONG).show()
        })
    }

    if (adding) {
        AddShortcutDialog(
            bridge = bridge,
            onPick = { s -> shortcuts = shortcuts + s; store.save(shortcuts); adding = false },
            onDismiss = { adding = false },
        )
    }
}

private fun loadHiddenWidgets(ctx: Context): Set<String> {
    val fromPrefs = Prefs.get(ctx).panelHiddenWidgets
    if (fromPrefs.isNotEmpty()) return fromPrefs
    val legacyPrefs = ctx.getSharedPreferences("panel_widgets", Context.MODE_PRIVATE)
    val legacy = legacyPrefs.getStringSet("hidden", null).orEmpty().toSet()
    if (legacy.isNotEmpty()) {
        Prefs.update(ctx) { it.copy(panelHiddenWidgets = legacy) }
        legacyPrefs.edit().remove("hidden").apply()
    }
    return legacy
}

@Composable
private fun Card(title: String, body: @Composable () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(PanelCardSheenBrush, shape)
            .border(1.dp, PanelCardBorderBrush, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 3.dp, height = 13.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(PanelAccentBarBrush),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                title.uppercase(),
                color = Color(0xFFA0A9A6),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                letterSpacing = 1.0.sp,
            )
        }
        body()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PostureSwitcher(active: String?, onPick: (String) -> Unit) {
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = Color(0xFF0E0E14),
        labelColor = Color(0xFFA0A9A6),
        selectedContainerColor = KaeruTokens.ActivePill,
        selectedLabelColor = EmeraldGlow,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (p in POSTURES) {
            val selected = active != null && active.equals(p, ignoreCase = true)
            FilterChip(
                selected = selected,
                onClick = { onPick(p) },
                shape = RoundedCornerShape(999.dp),
                colors = chipColors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selected,
                    borderColor = ObsidianBorder,
                    selectedBorderColor = EmeraldGlow.copy(alpha = 0.65f),
                ),
                label = { Text(p.uppercase(), fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
            )
        }
    }
}

@Composable
private fun ScratchpadWidget(
    notes: List<String>,
    onAdd: (String) -> Unit,
    onDelete: (Int) -> Unit,
    onCopy: (String) -> Unit,
    onClear: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            placeholder = { Text("Quick note (synced with `note` CLI)", fontSize = 14.sp) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF0E0E14),
                unfocusedContainerColor = Color(0xFF0D0D11),
                focusedBorderColor = EmeraldGlow.copy(alpha = 0.72f),
                unfocusedBorderColor = ObsidianBorder,
                cursorColor = EmeraldGlow,
            ),
            modifier = Modifier.weight(1f),
        )
        TextButton(
            enabled = draft.isNotBlank(),
            onClick = {
                onAdd(draft)
                draft = ""
            },
        ) { Text("Add") }
    }
    if (notes.isEmpty()) {
        Text(
            "No pinned notes yet. Add one here or run `note <text>` in Launcher CLI.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            notes.forEachIndexed { idx, line ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(PanelNoteRowBrush)
                        .border(1.dp, ObsidianBorder, RoundedCornerShape(10.dp))
                        .clickable { onCopy(line) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${idx + 1}. $line",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "×",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable { onDelete(idx) }.padding(horizontal = 6.dp),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onCopy(notes.joinToString("\n")) }) { Text("Copy all", fontSize = 14.sp) }
            TextButton(onClick = onClear) { Text("Clear", fontSize = 14.sp) }
        }
    }
}

@Composable
private fun VisualActionTile(
    label: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val accentBorder = remember(accent) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.42f), accent.copy(alpha = 0.16f)))
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(PanelTileSheenBrush, shape)
            .border(1.dp, accentBorder, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
        }
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusLines(s: StatusSnapshot?) {
    if (s == null) {
        Text("Reading status…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusPill("POSTURE ${s.posture.uppercase()}", KaeruTokens.Emerald)
        val torText = when (s.tor) { true -> "TOR ON"; false -> "TOR OFF"; null -> "TOR ?" }
        StatusPill(torText, if (s.tor == true) KaeruTokens.Violet else KaeruTokens.SlateMuted)
        for ((id, st) in s.chroots) {
            val up = st == "up"
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (up) KaeruTokens.Emerald else KaeruTokens.SlateMuted))
                Text(id, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(items: List<Pair<String, () -> Unit>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, onClick) in items) AssistChip(onClick = onClick, label = { Text(label) })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ShortcutChips(list: List<Shortcut>, onRun: (Shortcut) -> Unit, onRemove: (Shortcut) -> Unit, onAdd: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val chipShape = RoundedCornerShape(10.dp)
        for (s in list) {
            Text(
                s.label,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(chipShape)
                    .background(MaterialTheme.colorScheme.primaryContainer, chipShape)
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f), chipShape)
                    .combinedClickable(onClick = { onRun(s) }, onLongClick = { onRemove(s) })
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
        AssistChip(onClick = onAdd, label = { Text("+ Add") })
    }
    Text("Long-press a shortcut to remove it.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
}

@Composable
private fun AddShortcutDialog(bridge: RyuBridge, onPick: (Shortcut) -> Unit, onDismiss: () -> Unit) {
    var favs by remember { mutableStateOf<List<RyuFavorite>>(emptyList()) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var cmdLabel by remember { mutableStateOf("") }
    var cmdText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        favs = bridge.favorites()
        apps = withContext(Dispatchers.IO) {
            KaeruLauncherHost.apps.apps().sortedBy { it.label.lowercase() }
        }
    }
    val options = buildList {
        addAll(QUICK_CMD_SHORTCUTS)
        add(Shortcut("$ parrot", "shell:parrot"))
        for (p in POSTURES) add(Shortcut("posture $p", "osmode:$p"))
        for (f in favs) add(Shortcut("★ ${f.title}", "fav:${f.id}"))
        for (app in apps) add(Shortcut(app.label, "app:${app.key}"))
    }
    KaeruAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Add shortcut") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Custom T-UI / RyuHeart Command", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = cmdText,
                    onValueChange = { cmdText = it },
                    singleLine = true,
                    label = { Text("Command (e.g. sys, calc 2^16, ryu tool nmap)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cmdLabel,
                    onValueChange = { cmdLabel = it.take(28) },
                    singleLine = true,
                    label = { Text("Label (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = cmdText.isNotBlank(),
                    onClick = {
                        val c = cmdText.trim()
                        val l = cmdLabel.trim().ifEmpty { "> ${c.take(18)}" }
                        onPick(Shortcut(l, "cmd:$c"))
                    },
                ) { Text("+ Add custom command") }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("Quick presets, postures, favorites & apps", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                for (o in options) {
                    TextButton(onClick = { onPick(o) }) { Text(o.label, color = Color.Unspecified) }
                }
            }
        },
    )
}

private fun copyToClipboard(ctx: Context, text: String) {
    org.froggerpro.common.copyText(ctx, "Kaeru Note", text)
}

private fun installed(ctx: Context, pkg: String) =
    runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

/** The ROM build of a suite app, else its standalone build, or null when neither is installed. */
private fun suitePackage(ctx: Context, pkg: String): String? =
    listOf(pkg, "$pkg.standalone").firstOrNull { installed(ctx, it) }

private fun launchSuite(ctx: Context, app: SuiteApp): Boolean = runCatching {
    val pkg = suitePackage(ctx, app.pkg) ?: return false
    val i = if (app.action != null) Intent(app.action).setPackage(pkg) else ctx.packageManager.getLaunchIntentForPackage(pkg)
    ctx.startActivity((i ?: return false).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)
