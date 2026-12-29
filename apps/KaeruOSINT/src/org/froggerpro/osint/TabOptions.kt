// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens

@Composable internal fun TabOptions(
    title: String,
    summary: String? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    val buttonText = if (summary.isNullOrBlank()) "$title sources & options  ▾" else "$title · $summary  ▾"
    OutlinedButton(
        onClick = { visible = true },
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, KaeruTokens.BorderSubtle),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color(0xFF16161C)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(buttonText, fontSize = 14.sp, color = KaeruTokens.Cyan) }
    if (visible) AlertDialog(
        onDismissRequest = { visible = false },
        containerColor = Color(0xFF16161C),
        shape = RoundedCornerShape(14.dp),
        title = { Text("$title · Sources & Options", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = body,
            )
        },
        confirmButton = { TextButton(onClick = { visible = false }) { Text("Done", color = KaeruTokens.Emerald) } },
    )
}

@Composable internal fun OptionSection(title: String, subtitle: String? = null) {
    Spacer(Modifier.height(4.dp))
    HorizontalDivider(color = KaeruTokens.BorderSubtle)
    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = KaeruTokens.Cyan)
    if (!subtitle.isNullOrBlank()) {
        Text(subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun OptionSwitch(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = change).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp)
        Switch(value, onCheckedChange = null)
    }
}

@Composable internal fun OptionList(labels: List<String>, selected: String, pick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (label in labels) FilterChip(label == selected, { pick(label) }, { Text(label, fontSize = 14.sp) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun OptionMultiChips(
    items: List<Pair<String, String>>,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((id, label) in items) {
            FilterChip(
                selected = id in selectedIds,
                onClick = { onToggle(id) },
                label = { Text(label, fontSize = 13.sp) },
            )
        }
    }
}

fun privateLink(raw: String, dropQuery: Boolean, dropFragment: Boolean, hostOnly: Boolean): String? {
    val uri = Uri.parse(raw.trim())
    if (uri.scheme?.lowercase() !in listOf("http", "https") || uri.host.isNullOrBlank() ||
        raw.any { it.isISOControl() || it == '\\' }) return null
    return uri.buildUpon().apply {
        encodedAuthority(uri.encodedAuthority?.substringAfterLast('@'))
        if (hostOnly) encodedPath("")
        if (dropQuery || hostOnly) clearQuery()
        if (dropFragment || hostOnly) fragment(null)
    }.build().toString()
}

/** Only display and source-selection choices are persisted. No drafts or identifiers enter this file. */
@Composable internal fun tabPreference(name: String, fallback: Boolean = false): MutableState<Boolean> {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("tab_options", 0) }
    val state = remember(name) { mutableStateOf(prefs.getBoolean(name, fallback)) }
    val current = state.value
    SideEffect {
        if (prefs.getBoolean(name, fallback) != current) prefs.edit().putBoolean(name, current).apply()
    }
    return state
}

@Composable internal fun tabStringPreference(name: String, fallback: String): MutableState<String> {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("tab_options", 0) }
    val state = remember(name) { mutableStateOf(prefs.getString(name, fallback) ?: fallback) }
    val current = state.value
    SideEffect {
        if (prefs.getString(name, fallback) != current) prefs.edit().putString(name, current).apply()
    }
    return state
}

@Composable internal fun tabSetPreference(name: String, fallback: Set<String>): MutableState<Set<String>> {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("tab_options", 0) }
    val sentinel = "__unset__"
    val state = remember(name) {
        val raw = prefs.getString(name, sentinel)
        val initial = if (raw == null || raw == sentinel) fallback else raw.split('\n').filter { it.isNotBlank() }.toSet()
        mutableStateOf(initial)
    }
    val current = state.value
    SideEffect {
        val encoded = current.sorted().joinToString("\n")
        if (prefs.getString(name, sentinel) != encoded) prefs.edit().putString(name, encoded).apply()
    }
    return state
}
