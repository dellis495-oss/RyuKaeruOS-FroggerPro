// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Typeface
import android.os.PersistableBundle
import android.text.InputType
import android.util.TypedValue
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.bridge.StatusSnapshot
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.core.AppEntry
import org.froggerpro.launcher.core.FuzzyMatcher
import org.froggerpro.launcher.panel.BurnTile

private val COMMAND_NAMES = listOf(
    "calc", "cidr", "b64 enc", "b64 dec", "url enc", "url dec", "hex enc", "hex dec",
    "sha256", "md5", "uuid", "pass", "defang", "refang", "clip", "clip copy", "clip clear",
    "glyph torch", "glyph frog", "glyph shield", "glyph off", "note", "note list", "note clear",
    "sys", "info", "search",
    "ryu status", "ryu shell", "ryu role", "ryu mode", "ryu tool", "ryu fav",
    "alias", "unalias", "aliases", "settings", "wifi", "bt", "torch", "clear", "help", "burn",
)

private val ObsidianSheenTop = Color(0xFF191922)
private val ObsidianSheenBottom = Color(0xFF121218)
private val ObsidianBorder = Color(0xFF2A2B36)
private val ObsidianBorderSpecular = Color(0xFF3A3D4D)
private val EmeraldGlow = Color(0xFF2CE896)
private val TerminalHeaderBrush = Brush.verticalGradient(listOf(Color(0xFF15151E), Color(0xFF0D0D11)))
private val TerminalPromptBrush = Brush.verticalGradient(listOf(ObsidianSheenTop, ObsidianSheenBottom))
private val TerminalBorderBrush = Brush.verticalGradient(listOf(ObsidianBorderSpecular, ObsidianBorder))

private data class QuickPreset(val label: String, val command: String, val executeNow: Boolean)

private val QUICK_PRESETS = listOf(
    QuickPreset("sys", "sys", true),
    QuickPreset("calc", "calc ", false),
    QuickPreset("cidr", "cidr ", false),
    QuickPreset("uuid", "uuid", true),
    QuickPreset("pass", "pass", true),
    QuickPreset("glyph torch", "glyph torch", true),
    QuickPreset("note", "note", true),
    QuickPreset("help", "help", true),
)

/** The swipe-up T-UI-style terminal: status header, scrollback, presets/suggestions, history nav, prompt. */
@Composable
internal fun LauncherCommandPanel(close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val aliases = remember { AliasStore(ctx) }
    val runner = remember { CommandRunner(ctx, aliases, scope, close) }
    val bridge = remember { RyuBridge(ctx) }
    var status by remember { mutableStateOf<StatusSnapshot?>(null) }
    var text by remember { mutableStateOf("") }
    var field by remember { mutableStateOf<EditText?>(null) }
    var historyIndex by remember { mutableIntStateOf(-1) }
    var savedDraft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val mono = FontFamily.Monospace

    var appList by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var aliasNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) {
        appList = withContext(Dispatchers.IO) { KaeruLauncherHost.apps.apps() }
    }
    LaunchedEffect(TerminalSession.log.size) { aliasNames = aliases.all().keys }
    LaunchedEffect(Unit) { status = bridge.status() }
    LaunchedEffect(TerminalSession.log.size) {
        if (TerminalSession.log.isNotEmpty()) listState.scrollToItem(TerminalSession.log.size - 1)
    }

    val pending = TerminalSession.pendingCommand
    LaunchedEffect(pending) {
        if (pending != null) {
            TerminalSession.pendingCommand = null
            runner.submit(pending)
        }
    }

    fun setPromptText(value: String) {
        field?.let { et ->
            et.setText(value)
            et.setSelection(value.length)
            et.requestFocus()
        }
        text = value
    }

    fun submitLine(raw: String) {
        historyIndex = -1
        savedDraft = ""
        field?.text = null
        text = ""
        runner.submit(raw)
    }

    val suggestions = remember(text, appList, aliasNames) {
        val q = text.trim()
        if (q.isEmpty()) emptyList() else {
            val apps = FuzzyMatcher.rank(q, appList).map { it.label }
            val al = aliasNames.filter { it.startsWith(q, ignoreCase = true) }
            val cmds = COMMAND_NAMES.filter { it.startsWith(q, ignoreCase = true) && it != q }
            (cmds + al + apps).distinct().take(8)
        }
    }

    Column(
        Modifier.fillMaxSize().background(colors.background).imePadding().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Obsidian terminal header bar with live dot, posture pill, and copy action.
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(TerminalHeaderBrush)
                .border(1.dp, TerminalBorderBrush, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (status != null) EmeraldGlow else Color(0xFF6E7774)),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    "KAERU CLI",
                    fontFamily = mono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.onSurface,
                    letterSpacing = 0.8.sp,
                )
                Text(
                    statusLine(status),
                    fontFamily = mono,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (status != null) {
                StatusPill(status!!.posture.uppercase(), KaeruTokens.Emerald)
            }
            if (TerminalSession.lastOutput.isNotEmpty()) {
                AssistChip(
                    onClick = {
                        val cm = ctx.getSystemService(ClipboardManager::class.java)
                        if (cm != null) {
                            val clip = ClipData.newPlainText("Kaeru CLI", TerminalSession.lastOutput)
                            clip.description.extras = PersistableBundle().apply {
                                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                            }
                            cm.setPrimaryClip(clip)
                            Toast.makeText(ctx, "Copied last output", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = KaeruTokens.ActivePill,
                        labelColor = KaeruTokens.Emerald,
                    ),
                    border = AssistChipDefaults.assistChipBorder(
                        enabled = true,
                        borderColor = KaeruTokens.Emerald.copy(alpha = 0.40f),
                    ),
                    label = { Text("Copy", fontFamily = mono, fontSize = 13.sp) },
                )
            }
        }

        // Scrollback output surface (#050507).
        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF050507))
                .border(1.dp, TerminalBorderBrush, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(TerminalSession.log) { line ->
                if (line.kind == LineKind.BURN) {
                    BurnTile(onBurn = runner::burn, modifier = Modifier.padding(vertical = 6.dp))
                } else {
                    Text(
                        line.text,
                        fontFamily = mono,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        color = when (line.kind) {
                            LineKind.INPUT -> KaeruTokens.Emerald
                            LineKind.ERROR -> colors.error
                            else -> colors.onSurfaceVariant
                        },
                    )
                }
            }
        }

        val chipColors = AssistChipDefaults.assistChipColors(
            containerColor = Color(0xFF14141A),
            labelColor = colors.onSurface,
        )
        val chipBorder = AssistChipDefaults.assistChipBorder(
            enabled = true,
            borderColor = ObsidianBorder,
        )
        if (suggestions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(suggestions) { s ->
                    AssistChip(
                        onClick = { setPromptText(s) },
                        shape = RoundedCornerShape(999.dp),
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = KaeruTokens.ActivePill,
                            labelColor = KaeruTokens.Emerald,
                        ),
                        border = AssistChipDefaults.assistChipBorder(
                            enabled = true,
                            borderColor = KaeruTokens.Emerald.copy(alpha = 0.40f),
                        ),
                        label = { Text(s, fontFamily = mono, fontSize = 13.sp) },
                    )
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(QUICK_PRESETS) { preset ->
                    AssistChip(
                        onClick = {
                            if (preset.executeNow) submitLine(preset.command)
                            else setPromptText(preset.command)
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = chipColors,
                        border = chipBorder,
                        label = { Text(preset.label, fontFamily = mono, fontSize = 13.sp) },
                    )
                }
            }
        }

        // Elevated prompt bar.
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(TerminalPromptBrush)
                .border(1.dp, TerminalBorderBrush, RoundedCornerShape(14.dp))
                .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$ ", fontFamily = mono, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = EmeraldGlow)
            AndroidView(
                modifier = Modifier.weight(1f),
                factory = { c ->
                    EditText(c).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        typeface = Typeface.MONOSPACE
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setTextColor(colors.onSurface.toArgb())
                        setHintTextColor(colors.onSurfaceVariant.toArgb())
                        hint = "help | calc | cidr | sys"
                        background = null
                        isSingleLine = true
                        doAfterTextChanged { text = it?.toString().orEmpty() }
                        setOnEditorActionListener { v, id, ev ->
                            val go = id == EditorInfo.IME_ACTION_GO ||
                                (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)
                            if (go) submitLine(v.text.toString())
                            go
                        }
                        field = this
                        post {
                            requestFocus()
                            c.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
                        }
                    }
                },
            )
            val hasHistory = TerminalSession.history.isNotEmpty()
            TextButton(
                enabled = hasHistory,
                onClick = {
                    val hist = TerminalSession.history
                    if (hist.isEmpty()) return@TextButton
                    if (historyIndex < 0) {
                        savedDraft = text
                        historyIndex = hist.lastIndex
                    } else if (historyIndex > 0) {
                        historyIndex--
                    }
                    setPromptText(hist[historyIndex])
                },
            ) { Text("↑", fontFamily = mono, fontWeight = FontWeight.Bold) }
            TextButton(
                enabled = historyIndex >= 0,
                onClick = {
                    val hist = TerminalSession.history
                    if (historyIndex < 0) return@TextButton
                    if (historyIndex < hist.lastIndex) {
                        historyIndex++
                        setPromptText(hist[historyIndex])
                    } else {
                        historyIndex = -1
                        setPromptText(savedDraft)
                    }
                },
            ) { Text("↓", fontFamily = mono, fontWeight = FontWeight.Bold) }
        }
    }
}

private fun statusLine(s: StatusSnapshot?): String {
    if (s == null) return "kaeru · reading status…"
    val up = s.chroots.filterValues { it == "up" }.keys.joinToString(",").ifEmpty { "none" }
    return "kaeru · chroots up: $up · ${s.posture.uppercase()} · tor ${when (s.tor) { true -> "on"; false -> "off"; null -> "?" }}"
}
