// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.ui.res.stringResource
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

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
    val current = Sessions.current.value
    val mods = remember { Modifiers() }
    var viewRef by remember { mutableStateOf<TerminalView?>(null) }
    var fontSize by remember { mutableIntStateOf(28) }
    var newMenu by remember { mutableStateOf(false) }
    var confirmStopAll by remember { mutableStateOf(false) }
    if (confirmStopAll) {
        AlertDialog(
            onDismissRequest = { confirmStopAll = false },
            title = { Text("Stop all sessions?") },
            text = { Text("Closes RyuHeart terminal tabs and stops its Linux displays. Running commands will be interrupted.") },
            confirmButton = {
                TextButton(onClick = { confirmStopAll = false; model.stopAllSessions() }) { Text("Kill all") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStopAll = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    DisposableEffect(Unit) {
        Sessions.onScreenUpdate = { viewRef?.post { viewRef?.onScreenUpdated() } }
        onDispose { Sessions.onScreenUpdate = null }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF05080B))) {
        // Session tabs + "+" new shell menu.
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (t in Sessions.sessions) {
                    val label = t.title + when {
                        !t.finished.value -> ""
                        else -> " [${t.exitCode.value ?: "done"}]"
                    }
                    FilterChip(
                        selected = t === current,
                        onClick = { Sessions.current.value = t },
                        label = { Text(label, maxLines = 1, fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                        trailingIcon = {
                            IconButton(onClick = { Sessions.close(t) }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Close", modifier = Modifier.size(16.dp))
                            }
                        },
                        modifier = Modifier.padding(end = 6.dp),
                    )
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
                            else Sessions.openLocal("Android shell", "exec /system/bin/sh")
                        },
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
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Terminal, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(10.dp))
                        Text(stringResource(R.string.no_terminal_session_open), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.launch_a_root_shell_directly_or_run_any),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        // "Arch" opened BlackArch and Parrot had no button; label each with its chroot.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                            for (c in Chroot.values()) Button(onClick = { model.shell(c) }) { Text(c.label) }
                            OutlinedButton(onClick = {
                                if (model.rootOk.value == true) Sessions.open("Android root", "exec /system/bin/sh")
                                else Sessions.openLocal("Android shell", "exec /system/bin/sh")
                            }) { Text(stringResource(R.string.host)) }
                        }
                    }
                }
            }
            return@Column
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
                v.requestFocus()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        ExtraKeys(
            mods = mods,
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
private fun ExtraKeys(
    mods: Modifiers,
    onPaste: () -> Unit,
    onFontDelta: (Int) -> Unit,
    send: (String) -> Unit,
) {
    val keys = listOf(
        "ESC" to "\u001b", "TAB" to "\t", "←" to "\u001b[D", "↓" to "\u001b[B", "↑" to "\u001b[A",
        "→" to "\u001b[C", "HOME" to "\u001b[H", "END" to "\u001b[F", "-" to "-", "/" to "/", "|" to "|", "~" to "~",
    )
    Column {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModKey("CTRL", mods.ctrl) { mods.ctrl = !mods.ctrl }
            ModKey("ALT", mods.alt) { mods.alt = !mods.alt }
            TextButton(
                onClick = { mods.ctrl = false; mods.alt = false; send("\u0003") },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(stringResource(R.string.c), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
            }
            IconButton(onClick = onPaste, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.ContentPaste, "Paste", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for ((label, seq) in keys) {
                TextButton(
                    onClick = {
                        val out = when {
                            mods.alt -> "\u001b$seq"
                            mods.ctrl && seq.length == 1 && seq[0].isLetter() -> (seq[0].uppercaseChar().code - 64).toChar().toString()
                            else -> seq
                        }
                        mods.ctrl = false; mods.alt = false
                        send(out)
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) { Text(label, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            TextButton(onClick = { onFontDelta(-3) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Text(stringResource(R.string.a), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { onFontDelta(3) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                Text(stringResource(R.string.a_2), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ModKey(label: String, active: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        modifier = if (active) Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primaryContainer) else Modifier,
    ) {
        Text(
            label,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
