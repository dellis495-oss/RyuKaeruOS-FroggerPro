// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import org.froggerpro.common.bridge.StatusSnapshot
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.core.FuzzyMatcher
import org.froggerpro.launcher.panel.BurnTile

private val COMMAND_NAMES = listOf("ryu status", "ryu shell", "ryu role", "ryu mode", "ryu tool", "ryu fav",
    "alias", "unalias", "aliases", "settings", "wifi", "bt", "torch", "clear", "help", "burn")

/** The swipe-up T-UI-style terminal: status header, scrollback, suggestion chips, prompt. */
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
    val listState = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val mono = FontFamily.Monospace

    var appList by remember { mutableStateOf<List<org.froggerpro.launcher.core.AppEntry>>(emptyList()) }
    var aliasNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(Unit) { appList = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { KaeruLauncherHost.apps.apps() } }
    LaunchedEffect(TerminalSession.log.size) { aliasNames = aliases.all().keys }
    LaunchedEffect(Unit) { status = bridge.status() }
    LaunchedEffect(TerminalSession.log.size) {
        if (TerminalSession.log.isNotEmpty()) listState.scrollToItem(TerminalSession.log.size - 1)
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
        Modifier.fillMaxSize().background(colors.background).statusBarsPadding().imePadding().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(statusLine(status), fontFamily = mono, fontSize = 12.sp, color = colors.secondary)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
            items(TerminalSession.log) { line ->
                if (line.kind == LineKind.BURN) {
                    BurnTile(onBurn = runner::burn, modifier = Modifier.padding(vertical = 6.dp))
                } else {
                    Text(
                        line.text,
                        fontFamily = mono,
                        fontSize = 13.sp,
                        color = when (line.kind) {
                            LineKind.INPUT -> colors.primary
                            LineKind.ERROR -> colors.error
                            else -> colors.onSurfaceVariant
                        },
                    )
                }
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(suggestions) { s ->
                AssistChip(onClick = { field?.setText(s); field?.setSelection(s.length) }, label = { Text(s, fontFamily = mono) })
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text("$ ", fontFamily = mono, fontSize = 15.sp, color = colors.primary, modifier = Modifier.padding(top = 10.dp))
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
                        hint = "help"
                        background = null
                        isSingleLine = true
                        doAfterTextChanged { text = it?.toString().orEmpty() }
                        setOnEditorActionListener { v, id, ev ->
                            val go = id == EditorInfo.IME_ACTION_GO ||
                                (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)
                            if (go) { val line = v.text.toString(); v.text = null; runner.submit(line) }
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
        }
    }
}

private fun statusLine(s: StatusSnapshot?): String {
    if (s == null) return "kaeru · reading status…"
    val up = s.chroots.filterValues { it == "up" }.keys.joinToString(",").ifEmpty { "none" }
    return "kaeru · chroots up: $up · ${s.posture.uppercase()} · tor ${when (s.tor) { true -> "on"; false -> "off"; null -> "?" }}"
}
