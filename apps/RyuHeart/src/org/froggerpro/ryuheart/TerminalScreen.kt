// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.PersistableBundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

/** Selectable extra-key bar profiles for different terminal workflows. */
enum class KeyBarProfile(val label: String, val keys: List<Pair<String, String>>) {
    SHELL(
        "Shell",
        listOf(
            "ESC" to "\u001b", "TAB" to "\t", "←" to "\u001b[D", "↓" to "\u001b[B", "↑" to "\u001b[A",
            "→" to "\u001b[C", "HOME" to "\u001b[H", "END" to "\u001b[F", "-" to "-", "/" to "/", "|" to "|", "~" to "~",
        ),
    ),
    PENTEST_TMUX(
        "Pentest / Tmux",
        listOf(
            "^D" to "\u0004", "^Z" to "\u001a", "^L" to "\u000c", "^R" to "\u0012",
            "^A" to "\u0001", "^B" to "\u0002", "|" to "|", ">" to ">", "&" to "&", ";" to ";",
            "grep " to "grep ", "sudo " to "sudo ",
        ),
    ),
    VIM_NAV(
        "Vim / Nav",
        listOf(
            "ESC" to "\u001b", ":w" to ":w\r", ":q!" to ":q!\r", ":wq" to ":wq\r", "/" to "/",
            "gg" to "gg", "G" to "G", "u" to "u", "^R" to "\u0012", "dd" to "dd", "yy" to "yy", "p" to "p",
            "←" to "\u001b[D", "↓" to "\u001b[B", "↑" to "\u001b[A", "→" to "\u001b[C",
            "PGUP" to "\u001b[5~", "PGDN" to "\u001b[6~",
        ),
    ),
}

/** What TalkBack should say for a key whose label is a symbol; null when the label reads well. */
private fun keyName(label: String): String? = when (label) {
    "←" -> "Left"
    "↓" -> "Down"
    "↑" -> "Up"
    "→" -> "Right"
    "ESC" -> "Escape"
    "PGUP" -> "Page up"
    "PGDN" -> "Page down"
    "|" -> "Pipe"
    "~" -> "Tilde"
    "/" -> "Slash"
    "-" -> "Dash"
    else -> if (label.startsWith("^")) "Control ${label.drop(1)}" else null
}

data class TerminalMatch(val lineNumber: Int, val line: String, val occurrences: Int)

object TerminalSearch {
    /** Case-insensitive line search over terminal scrollback transcript text. */
    fun findMatches(transcript: String, query: String): List<TerminalMatch> {
        val q = query.trim()
        if (q.isEmpty() || transcript.isEmpty()) return emptyList()
        val ql = q.lowercase()
        val out = mutableListOf<TerminalMatch>()
        transcript.lines().forEachIndexed { idx, line ->
            val ll = line.lowercase()
            var count = 0
            var pos = 0
            while (true) {
                val found = ll.indexOf(ql, pos)
                if (found < 0) break
                count++
                pos = found + ql.length
            }
            if (count > 0) out += TerminalMatch(idx + 1, line, count)
        }
        return out
    }
}

private fun readTranscript(session: TerminalSession): String =
    runCatching { session.emulator?.screen?.transcriptText.orEmpty() }.getOrDefault("")

private fun copySensitive(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cm.setPrimaryClip(clip)
}

/** Modifier keys toggled from the extra-keys row; consumed by the next typed key. */
private class Modifiers {
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)
}

private class ViewClient(
    private val context: Context,
    private val view: () -> TerminalView?,
    private val mods: Modifiers,
    private val onTextSizeChange: (Int) -> Unit,
) : TerminalViewClient {
    var textSize = 28

    override fun onScale(scale: Float): Float {
        if (scale < 0.9f || scale > 1.1f) {
            textSize = (textSize * scale).toInt().coerceIn(14, 72)
            view()?.setTextSize(textSize)
            onTextSizeChange(textSize)
            return 1.0f
        }
        return scale
    }

    override fun onSingleTapUp(e: MotionEvent?) {
        val v = view() ?: return
        v.requestFocus()
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(v, 0)
    }

    override fun shouldBackButtonBeMappedToEscape() = false
    override fun shouldEnforceCharBasedInput() = true
    override fun shouldUseCtrlSpaceWorkaround() = false
    override fun isTerminalViewSelected() = true
    override fun copyModeChanged(copyMode: Boolean) {}
    override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?) = false
    override fun onKeyUp(keyCode: Int, e: KeyEvent?) = false
    override fun onLongPress(event: MotionEvent?) = false
    override fun readControlKey() = mods.ctrl
    override fun readAltKey() = mods.alt
    override fun readShiftKey() = false
    override fun readFnKey() = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession?): Boolean {
        // The modifier applies to one key, like a sticky key.
        mods.ctrl = false
        mods.alt = false
        return false
    }

    override fun onEmulatorSet() {}
    override fun logError(tag: String?, message: String?) {}
    override fun logWarn(tag: String?, message: String?) {}
    override fun logInfo(tag: String?, message: String?) {}
    override fun logDebug(tag: String?, message: String?) {}
    override fun logVerbose(tag: String?, message: String?) {}
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
    override fun logStackTrace(tag: String?, e: Exception?) {}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TerminalScreen(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = Sessions.current.value
    val ownAccess = ShizukuBridge.revision.value.let { ShizukuBridge.isOwn() }
    val mods = remember { Modifiers() }
    var viewRef by remember { mutableStateOf<TerminalView?>(null) }
    var fontSize by remember { mutableIntStateOf(28) }
    var newMenu by remember { mutableStateOf(false) }
    var actionsMenu by remember { mutableStateOf(false) }
    var confirmStopAll by remember { mutableStateOf(false) }
    var keyProfile by rememberSaveable { mutableStateOf(KeyBarProfile.SHELL) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchTick by remember { mutableIntStateOf(0) }
    var selectedMatchIdx by remember { mutableIntStateOf(0) }
    var renamingSession by remember { mutableStateOf<TermSession?>(null) }
    var pendingExportText by remember { mutableStateOf<String?>(null) }

    val exportTranscript = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val txt = pendingExportText
        pendingExportText = null
        if (uri != null && txt != null) {
            scope.launch(Dispatchers.IO) {
                val res = runCatching {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(txt.toByteArray(Charsets.UTF_8)) }
                        ?: throw IllegalStateException("Could not open export file.")
                }
                withContext(Dispatchers.Main) {
                    model.message.value = res.fold(
                        onSuccess = { "Exported terminal transcript (${txt.lines().size} lines)." },
                        onFailure = { "Export failed: ${it.message}" },
                    )
                }
            }
        }
    }

    if (confirmStopAll) {
        KaeruAlertDialog(
            onDismissRequest = { confirmStopAll = false },
            title = { Text("Stop all sessions?", fontWeight = FontWeight.SemiBold) },
            text = { Text("Closes RyuHeart terminal tabs and stops its Linux displays. Running commands will be interrupted.") },
            confirmButton = {
                TextButton(onClick = { confirmStopAll = false; model.stopAllSessions() }) { Text("Stop all", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmStopAll = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    renamingSession?.let { targetSession ->
        RenameSessionDialog(
            currentTitle = targetSession.title,
            onDismiss = { renamingSession = null },
            onSave = { newName ->
                targetSession.rename(newName)
                renamingSession = null
            },
        )
    }

    DisposableEffect(Unit) {
        Sessions.onScreenUpdate = { viewRef?.post { viewRef?.onScreenUpdated() } }
        onDispose { Sessions.onScreenUpdate = null }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        // Session tabs + search / session actions / "+" new shell menu.
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (t in Sessions.sessions) {
                    val active = t === current
                    val done = t.finished.value
                    val ok = t.exitCode.value == 0
                    val pillColor = when {
                        !done -> KaeruTokens.Emerald
                        ok -> KaeruTokens.Cyan
                        else -> KaeruTokens.Crimson
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                            .border(
                                1.dp,
                                if (active) KaeruTokens.Emerald.copy(alpha = 0.50f) else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                if (active) renamingSession = t
                                else Sessions.current.value = t
                            }
                            .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(pillColor))
                        Text(
                            t.title,
                            maxLines = 1,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (done) {
                            StatusPill("${t.exitCode.value ?: "done"}", pillColor)
                        }
                        IconButton(onClick = { Sessions.close(t) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Close ${t.title}", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (current != null) {
                IconButton(
                    onClick = {
                        searchOpen = !searchOpen
                        if (searchOpen) searchTick++
                    },
                    modifier = Modifier.size(TOUCH),
                ) {
                    Icon(
                        Icons.Default.Search,
                        contentDescription = "Search scrollback",
                        tint = if (searchOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = { renamingSession = current },
                    modifier = Modifier.size(TOUCH),
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = "Rename session",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box {
                    IconButton(onClick = { actionsMenu = true }, modifier = Modifier.size(TOUCH)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Session actions", modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = actionsMenu, onDismissRequest = { actionsMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Rename session") },
                            onClick = {
                                actionsMenu = false
                                renamingSession = current
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Copy transcript") },
                            onClick = {
                                actionsMenu = false
                                val txt = readTranscript(current.session)
                                if (txt.isBlank()) {
                                    model.message.value = "Session transcript is empty."
                                } else {
                                    copySensitive(ctx, "Terminal transcript", txt)
                                    model.message.value = "Copied transcript (${txt.lines().size} lines)."
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Export transcript (.txt)") },
                            onClick = {
                                actionsMenu = false
                                val txt = readTranscript(current.session)
                                if (txt.isBlank()) {
                                    model.message.value = "Session transcript is empty."
                                } else {
                                    pendingExportText = txt
                                    val slug = current.title.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "session" }
                                    exportTranscript.launch("ryuheart-${slug}.txt")
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Append transcript to Red Board") },
                            onClick = {
                                actionsMenu = false
                                val txt = readTranscript(current.session)
                                val eng = model.red.active()
                                val target = eng?.targets?.firstOrNull { it.id == model.red.openTargetId.value }
                                    ?: eng?.targets?.firstOrNull()
                                when {
                                    txt.isBlank() -> model.message.value = "Session transcript is empty."
                                    eng == null -> model.message.value = "No active Red Board engagement. Create one under Tools > Workspace > Red Teamer first."
                                    target == null -> model.message.value = "Add a target to ${eng.name} on Red Board before appending notes."
                                    else -> {
                                        val excerpt = txt.lines().takeLast(80).joinToString("\n")
                                        model.red.addFinding(
                                            target.id,
                                            org.froggerpro.ryuheart.red.Severity.INFO,
                                            "Terminal · ${current.title}",
                                            excerpt,
                                            null,
                                        )
                                        model.message.value = "Appended last ${excerpt.lines().size} lines to ${target.value} (${eng.name})."
                                    }
                                }
                            },
                        )
                    }
                }
            }
            Box {
                IconButton(onClick = { newMenu = true }) {
                    Icon(Icons.Default.Add, contentDescription = "New shell", tint = MaterialTheme.colorScheme.primary)
                }
                DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                    // Built from Chroot so every label names the chroot it opens (Parrot was missing).
                    for (c in Chroot.values()) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chroot_shell, c.label)) }, onClick = { newMenu = false; model.shell(c) })
                    }
                    DropdownMenuItem(
                        text = { Text(if (model.rootOk.value == true) stringResource(R.string.android_root_shell) else "Android shell") },
                        onClick = {
                            newMenu = false
                            if (model.rootOk.value == true) Sessions.open("Android root", "exec /system/bin/sh")
                            else Sessions.openAndroid()
                        },
                    )
                    if (ownAccess) DropdownMenuItem(
                        text = { Text(stringResource(R.string.adb_shell)) },
                        onClick = { newMenu = false; Sessions.openAdb() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (model.stoppingSessions.value) "Stopping sessions…" else "Kill all sessions") },
                        enabled = !model.stoppingSessions.value,
                        onClick = { newMenu = false; confirmStopAll = true },
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        if (current == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Terminal, null, Modifier.size(28.dp), tint = KaeruTokens.Emerald)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.no_terminal_session_open), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.launch_a_root_shell_directly_or_run_any),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(18.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (c in Chroot.values()) Button(onClick = { model.shell(c) }) { Text(c.label) }
                            OutlinedButton(onClick = {
                                if (model.rootOk.value == true) Sessions.open("Android root", "exec /system/bin/sh")
                                else Sessions.openAndroid()
                            }) { Text(stringResource(R.string.host)) }
                            if (ownAccess) OutlinedButton(onClick = { Sessions.openAdb() }) { Text(stringResource(R.string.adb_shell)) }
                        }
                    }
                }
            }
            return@Column
        }

        if (searchOpen) {
            val transcript = remember(current, searchTick, searchQuery) { readTranscript(current.session) }
            val matches = remember(transcript, searchQuery) { TerminalSearch.findMatches(transcript, searchQuery) }
            val clampedIdx = if (matches.isEmpty()) 0 else selectedMatchIdx.coerceIn(0, matches.lastIndex)
            ScrollbackSearchPanel(
                query = searchQuery,
                matches = matches,
                selectedIndex = clampedIdx,
                onQueryChange = { searchQuery = it; selectedMatchIdx = 0; searchTick++ },
                onPrev = { if (matches.isNotEmpty()) selectedMatchIdx = (clampedIdx - 1 + matches.size) % matches.size },
                onNext = { if (matches.isNotEmpty()) selectedMatchIdx = (clampedIdx + 1) % matches.size },
                onRefresh = { searchTick++ },
                onCopyLine = { line ->
                    copySensitive(ctx, "Terminal line", line)
                    model.message.value = "Copied matching line."
                },
                onClose = { searchOpen = false },
            )
        }

        AndroidView(
            factory = { c ->
                TerminalView(c, null).apply {
                    val client = ViewClient(c, { viewRef }, mods) { fontSize = it }
                    client.textSize = fontSize
                    setTerminalViewClient(client)
                    setTextSize(fontSize)
                    setTypeface(Typeface.MONOSPACE)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    viewRef = this
                }
            },
            update = { v ->
                if (v.currentSession !== current.session) {
                    v.attachSession(current.session)
                }
                v.setTextSize(fontSize)
                if (!searchOpen) v.requestFocus()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        ExtraKeys(
            mods = mods,
            profile = keyProfile,
            onProfileChange = { keyProfile = it },
            onPaste = {
                val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
                val txt = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                if (!txt.isNullOrEmpty()) current.session.write(txt)
            },
            onFontDelta = { d ->
                fontSize = (fontSize + d).coerceIn(14, 72)
                viewRef?.setTextSize(fontSize)
            },
        ) { seq -> current.session.write(seq) }
    }
}

@Composable
private fun RenameSessionDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember(currentTitle) { mutableStateOf(currentTitle) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        title = { Text("Rename Session", fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(48) },
                singleLine = true,
                label = { Text("Session tab title") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = { onSave(name) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun ScrollbackSearchPanel(
    query: String,
    matches: List<TerminalMatch>,
    selectedIndex: Int,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onRefresh: () -> Unit,
    onCopyLine: (String) -> Unit,
    onClose: () -> Unit,
) {
    val totalHits = remember(matches) { matches.sumOf { it.occurrences } }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text("Search scrollback…") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onPrev, enabled = matches.isNotEmpty(), modifier = Modifier.size(TOUCH)) {
                Icon(Icons.Default.KeyboardArrowUp, "Previous match", Modifier.size(18.dp))
            }
            IconButton(onClick = onNext, enabled = matches.isNotEmpty(), modifier = Modifier.size(TOUCH)) {
                Icon(Icons.Default.KeyboardArrowDown, "Next match", Modifier.size(18.dp))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(TOUCH)) {
                Icon(Icons.Default.Close, "Close search", Modifier.size(18.dp))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val status = when {
                query.isBlank() -> "Type to search session transcript"
                matches.isEmpty() -> "0 matches"
                else -> "${selectedIndex + 1}/${matches.size} lines ($totalHits hits) · tap line to copy"
            }
            Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                Text("Refresh", fontSize = 14.sp)
            }
        }
        if (matches.isNotEmpty()) {
            val hlBg = MaterialTheme.colorScheme.primaryContainer
            val hlFg = MaterialTheme.colorScheme.primary
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(matches) { idx, m ->
                    val isSelected = idx == selectedIndex
                    val annotated = remember(m.line, query) {
                        highlightMatches(m.line, query, hlBg, hlFg)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable(onClickLabel = "Copy line") { onCopyLine(m.line) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "L${m.lineNumber}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            annotated,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            maxLines = 2,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private fun highlightMatches(line: String, query: String, bg: Color, fg: Color) = buildAnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) {
        append(line)
        return@buildAnnotatedString
    }
    val lower = line.lowercase()
    val ql = q.lowercase()
    var pos = 0
    while (pos < line.length) {
        val hit = lower.indexOf(ql, pos)
        if (hit < 0) {
            append(line.substring(pos))
            break
        }
        if (hit > pos) append(line.substring(pos, hit))
        withStyle(SpanStyle(background = bg, color = fg, fontWeight = FontWeight.Bold)) {
            append(line.substring(hit, (hit + q.length).coerceAtMost(line.length)))
        }
        pos = hit + q.length
    }
}

@Composable
private fun ExtraKeys(
    mods: Modifiers,
    profile: KeyBarProfile,
    onProfileChange: (KeyBarProfile) -> Unit,
    onPaste: () -> Unit,
    onFontDelta: (Int) -> Unit,
    send: (String) -> Unit,
) {
    var profileMenu by remember { mutableStateOf(false) }
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.40f), RoundedCornerShape(8.dp))
                        .clickable { profileMenu = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${profile.label} ▾",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                DropdownMenu(expanded = profileMenu, onDismissRequest = { profileMenu = false }) {
                    for (p in KeyBarProfile.values()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    p.label,
                                    fontWeight = if (p == profile) FontWeight.Bold else FontWeight.Normal,
                                    color = if (p == profile) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                )
                            },
                            onClick = {
                                profileMenu = false
                                onProfileChange(p)
                            },
                        )
                    }
                }
            }
            if (profile != KeyBarProfile.VIM_NAV) {
                ModKey("CTRL", mods.ctrl) { mods.ctrl = !mods.ctrl }
                ModKey("ALT", mods.alt) { mods.alt = !mods.alt }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(KaeruTokens.Crimson.copy(alpha = 0.14f))
                        .clickable { mods.ctrl = false; mods.alt = false; send("\u0003") }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(R.string.c), fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .clickable(onClick = onPaste)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.ContentPaste, "Paste", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for ((label, seq) in profile.keys) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                        .clickable {
                            val out = when {
                                mods.alt -> "\u001b$seq"
                                mods.ctrl && seq.length == 1 && seq[0].isLetter() -> (seq[0].uppercaseChar().code - 64).toChar().toString()
                                else -> seq
                            }
                            mods.ctrl = false; mods.alt = false
                            send(out)
                        }
                        .semantics { keyName(label)?.let { contentDescription = it } }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface) }
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .clickable { onFontDelta(-3) }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            ) { Text(stringResource(R.string.a), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                    .clickable { onFontDelta(3) }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            ) { Text(stringResource(R.string.a_2), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun ModKey(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
            .border(
                1.dp,
                if (active) KaeruTokens.Emerald.copy(alpha = 0.50f) else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
