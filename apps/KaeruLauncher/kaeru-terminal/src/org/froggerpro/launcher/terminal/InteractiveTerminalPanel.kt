// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.view.TerminalView
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.core.PrefsCodec
import org.froggerpro.launcher.settings.Prefs

@Composable
internal fun TerminalPanel(close: () -> Unit) {
    val context = LocalContext.current
    val bridge = remember(context) { RyuBridge(context) }
    // Termux no longer ships with the ROM; its tab is only shown to people who installed it.
    val hasTermux = remember(context) { TermuxBridge.installed(context) }
    var mode by remember {
        mutableStateOf(
            if (TerminalSession.pendingCommand != null) TerminalMode.LAUNCHER_ACTIONS
            else modeFromPref(Prefs.get(context).terminalDefaultTab, hasTermux),
        )
    }
    val pending = TerminalSession.pendingCommand
    LaunchedEffect(pending) {
        if (pending != null) mode = TerminalMode.LAUNCHER_ACTIONS
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(mode == TerminalMode.ANDROID, { mode = TerminalMode.ANDROID },
                { Text(stringResource(R.string.kaeru_terminal_shell)) })
            if (hasTermux) {
                FilterChip(mode == TerminalMode.TERMUX_COMMANDS, { mode = TerminalMode.TERMUX_COMMANDS },
                    { Text(stringResource(R.string.kaeru_terminal_commands)) })
            }
            FilterChip(mode == TerminalMode.LAUNCHER_ACTIONS, { mode = TerminalMode.LAUNCHER_ACTIONS },
                { Text(stringResource(R.string.kaeru_terminal_launcher_actions)) })
            TextButton(onClick = {
                if (bridge.send("shell")) close()
                else Toast.makeText(context, R.string.kaeru_terminal_ryuheart_unavailable, Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.kaeru_terminal_ryuheart)) }
        }
        when (mode) {
            TerminalMode.ANDROID -> LocalShellPanel(HomeShell)
            TerminalMode.TERMUX_COMMANDS -> TermuxPanel(close)
            TerminalMode.LAUNCHER_ACTIONS -> LauncherCommandPanel(close)
        }
    }
}

private enum class TerminalMode { ANDROID, TERMUX_COMMANDS, LAUNCHER_ACTIONS }

private enum class ExtraKeyProfile(val label: String) {
    SHELL("Shell"),
    SYMBOLS("Symbols"),
    CTRL_NAV("Ctrl/Nav"),
}

private fun modeFromPref(pref: String, hasTermux: Boolean): TerminalMode = when (pref) {
    "termux" -> if (hasTermux) TerminalMode.TERMUX_COMMANDS else TerminalMode.ANDROID
    "cli" -> TerminalMode.LAUNCHER_ACTIONS
    else -> TerminalMode.ANDROID
}

@Composable
private fun TermuxPanel(close: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var installed by remember(context) { mutableStateOf(TermuxBridge.installed(context)) }
    var permitted by remember(context) { mutableStateOf(TermuxBridge.permitted(context)) }
    DisposableEffect(view, context) {
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                installed = TermuxBridge.installed(context)
                permitted = TermuxBridge.permitted(context)
            }
        }
        observer.addOnWindowFocusChangeListener(listener)
        onDispose {
            if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener)
        }
    }
    if (installed && permitted) {
        var live by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(live, { live = true }, { Text(stringResource(R.string.kaeru_terminal_termux_live)) })
                FilterChip(!live, { live = false }, { Text(stringResource(R.string.kaeru_terminal_termux_quick)) })
            }
            if (live) LocalShellPanel(TermuxShell) else TermuxInlinePanel()
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(stringResource(if (installed) R.string.kaeru_terminal_termux_grant
            else R.string.kaeru_terminal_termux_setup))
        if (installed) {
            TextButton(onClick = {
                (context as? Activity)?.requestPermissions(arrayOf(TermuxBridge.PERMISSION), 0x7e4)
            }) { Text(stringResource(R.string.kaeru_terminal_termux_allow)) }
        }
        TextButton(onClick = {
            val termux = context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)
            val packagePage = Intent(Intent.ACTION_VIEW, Uri.parse(TERMUX_FDROID_PAGE))
            val intents = if (termux != null) listOf(termux) else
                listOf(Intent(packagePage).setPackage("org.fdroid.fdroid"), packagePage)
            val opened = intents.any { intent ->
                try {
                    context.startActivity(intent)
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            if (opened) close()
            else Toast.makeText(context, R.string.kaeru_terminal_termux_unavailable, Toast.LENGTH_SHORT).show()
        }) {
            Text(stringResource(if (installed) R.string.kaeru_terminal_open_termux
                else R.string.kaeru_terminal_install_termux))
        }
    }
}

/** Termux's bash running in-place on the home screen via RUN_COMMAND. */
@Composable
private fun TermuxInlinePanel() {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val history = remember { mutableStateListOf<String>() }
    var historyIndex by remember { mutableStateOf(-1) }
    LaunchedEffect(TermuxBridge.lines.size) {
        if (TermuxBridge.lines.isNotEmpty()) listState.scrollToItem(TermuxBridge.lines.size - 1)
    }
    fun submit() {
        val cmd = input.trim()
        if (cmd.isEmpty()) return
        history.add(cmd); historyIndex = -1; input = ""
        if (cmd == "clear") TermuxBridge.clear() else TermuxBridge.run(context, cmd)
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 8.dp)) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
            items(TermuxBridge.lines) { line ->
                Text(line, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(TermuxBridge.prompt(), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { submit() }) { Text(stringResource(R.string.kaeru_terminal_run)) }
            TextButton(enabled = history.isNotEmpty(), onClick = {
                historyIndex = if (historyIndex < 0) history.lastIndex else (historyIndex - 1).coerceAtLeast(0)
                input = history[historyIndex]
            }) { Text("↑") }
            TextButton(onClick = { TermuxBridge.clear() }) { Text(stringResource(R.string.kaeru_terminal_clear)) }
            if (TermuxBridge.running > 0) {
                Text(stringResource(R.string.kaeru_terminal_running, TermuxBridge.running),
                    Modifier.align(Alignment.CenterVertically))
            }
        }
    }
}

private const val TERMUX_PACKAGE = "com.termux"
private const val TERMUX_FDROID_PAGE = "https://f-droid.org/packages/com.termux/"

@Composable
private fun LocalShellPanel(pool: ShellPool) {
    val context = LocalContext.current
    var keyProfile by remember { mutableStateOf(ExtraKeyProfile.SHELL) }
    LaunchedEffect(pool) {
        if (pool.active == null) pool.add(context)
    }
    val shell = pool.active
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (session in pool.sessions) {
                FilterChip(
                    session === shell, { pool.select(session) },
                    { Text(stringResource(R.string.kaeru_terminal_shell_tab, session.id)) },
                )
            }
            TextButton(enabled = pool.canAdd, onClick = { pool.add(context) }) {
                Text(stringResource(R.string.kaeru_terminal_restart))
            }
            if (shell != null) {
                TextButton(onClick = { pool.close(shell) }) {
                    Text(stringResource(R.string.kaeru_terminal_close_shell))
                }
                TextButton(
                    enabled = shell.fontSp > PrefsCodec.TERM_FONT_RANGE.first,
                    onClick = { shell.adjustFontSize(-1) },
                ) { Text("A−", fontFamily = FontFamily.Monospace) }
                Text("${shell.fontSp}sp", fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                TextButton(
                    enabled = shell.fontSp < PrefsCodec.TERM_FONT_RANGE.last,
                    onClick = { shell.adjustFontSize(1) },
                ) { Text("A+", fontFamily = FontFamily.Monospace) }
            }
        }
        if (shell == null) return@Column
        key(shell) {
            AndroidView(
                factory = { ctx ->
                    TerminalView(ctx, null).apply {
                        isFocusable = true
                        isFocusableInTouchMode = true
                        shell.attach(this)
                    }
                },
                onRelease = shell::detach,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
        if (shell.exitStatus != null) {
            Text(stringResource(R.string.kaeru_terminal_exit_status, shell.exitStatus ?: 0))
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (p in ExtraKeyProfile.entries) {
                FilterChip(
                    selected = keyProfile == p,
                    onClick = { keyProfile = p },
                    label = { Text(p.label, fontSize = 13.sp) },
                )
            }
            TextButton(onClick = shell::showKeyboard) { Text(stringResource(R.string.kaeru_terminal_keyboard), fontSize = 14.sp) }
            TextButton(onClick = { shell.onPasteTextFromClipboard(shell.session) }) {
                Text(stringResource(R.string.kaeru_terminal_paste), fontSize = 14.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (keyProfile) {
                ExtraKeyProfile.SHELL -> {
                    TextButton(onClick = { shell.session.writeCodePoint(false, 3) }) {
                        Text(stringResource(R.string.kaeru_terminal_interrupt))
                    }
                    FilterChip(shell.controlActive, shell::toggleControl, { Text("Ctrl") })
                    for ((label, code) in SHELL_KEYS) {
                        TextButton(onClick = { shell.sendKey(code) }) { Text(label, fontFamily = FontFamily.Monospace) }
                    }
                    for (sym in SHELL_SYMBOLS) {
                        TextButton(onClick = { shell.sendText(sym) }) { Text(sym, fontFamily = FontFamily.Monospace) }
                    }
                }
                ExtraKeyProfile.SYMBOLS -> {
                    for (sym in ALL_SYMBOLS) {
                        TextButton(onClick = { shell.sendText(sym) }) { Text(sym, fontFamily = FontFamily.Monospace) }
                    }
                }
                ExtraKeyProfile.CTRL_NAV -> {
                    FilterChip(shell.controlActive, shell::toggleControl, { Text("Ctrl") })
                    FilterChip(shell.altActive, shell::toggleAlt, { Text("Alt") })
                    for ((label, code) in CTRL_NAV_KEYS) {
                        TextButton(onClick = { shell.sendKey(code) }) { Text(label, fontFamily = FontFamily.Monospace) }
                    }
                }
            }
        }
    }
}

private val SHELL_KEYS = listOf(
    "Esc" to KeyEvent.KEYCODE_ESCAPE,
    "Tab" to KeyEvent.KEYCODE_TAB,
    "↑" to KeyEvent.KEYCODE_DPAD_UP,
    "↓" to KeyEvent.KEYCODE_DPAD_DOWN,
    "←" to KeyEvent.KEYCODE_DPAD_LEFT,
    "→" to KeyEvent.KEYCODE_DPAD_RIGHT,
)

private val SHELL_SYMBOLS = listOf("|", "/", "-", "~")

private val ALL_SYMBOLS = listOf(
    "|", "&", ";", "$", "\"", "'", "/", "\\", "-", "_", "~",
    "(", ")", "[", "]", "{", "}", "<", ">", "*", "=",
)

private val CTRL_NAV_KEYS = listOf(
    "Esc" to KeyEvent.KEYCODE_ESCAPE,
    "Tab" to KeyEvent.KEYCODE_TAB,
    "Home" to KeyEvent.KEYCODE_MOVE_HOME,
    "End" to KeyEvent.KEYCODE_MOVE_END,
    "PgUp" to KeyEvent.KEYCODE_PAGE_UP,
    "PgDn" to KeyEvent.KEYCODE_PAGE_DOWN,
    "↑" to KeyEvent.KEYCODE_DPAD_UP,
    "↓" to KeyEvent.KEYCODE_DPAD_DOWN,
    "←" to KeyEvent.KEYCODE_DPAD_LEFT,
    "→" to KeyEvent.KEYCODE_DPAD_RIGHT,
)
