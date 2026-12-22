// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.froggerpro.ryuheart.red.RedSteps
import org.froggerpro.ryuheart.red.Scope
import org.froggerpro.ryuheart.red.Severity
import org.froggerpro.ryuheart.red.Step
import org.froggerpro.ryuheart.red.Target
import org.froggerpro.ryuheart.red.EngagementOps

@Composable
fun RedBoard(model: AppModel) {
    val red = model.red
    val eng = red.active()
    val openId = red.openTargetId.value
    val openTarget = eng?.targets?.firstOrNull { it.id == openId }

    when {
        openTarget != null -> {
            BackHandler { red.openTargetId.value = null }
            TargetScreen(model, openTarget)
        }
        eng == null -> CreateEngagementCard(model)
        else -> BoardScreen(model)
    }

    red.pendingOutOfScope.value?.let { (t, _, tool) ->
        AlertDialog(
            onDismissRequest = { red.cancelRun() },
            title = { Text(stringResource(R.string.red_oos_title)) },
            text = { Text(stringResource(R.string.red_oos_body, t.value, tool.title)) },
            confirmButton = { TextButton(onClick = { red.confirmRun() }) { Text(stringResource(R.string.red_oos_run)) } },
            dismissButton = { TextButton(onClick = { red.cancelRun() }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun CreateEngagementCard(model: AppModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var scope by rememberSaveable { mutableStateOf("") }
    var roe by rememberSaveable { mutableStateOf("") }
    Card(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.red_new_engagement), style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading())
            OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(stringResource(R.string.red_name)) })
            OutlinedTextField(scope, { scope = it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(stringResource(R.string.red_scope_hint)) })
            OutlinedTextField(roe, { roe = it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(stringResource(R.string.red_roe)) })
            Button(
                onClick = { model.red.createEngagement(name.trim(), scope.lines().map { it.trim() }.filter { it.isNotEmpty() }, roe.trim()) },
                enabled = name.isNotBlank(), modifier = Modifier.padding(top = 8.dp),
            ) { Text(stringResource(R.string.red_create)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoardScreen(model: AppModel) {
    val red = model.red
    val eng = red.active() ?: return
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var editScope by remember { mutableStateOf(false) }
    var newEng by remember { mutableStateOf(false) }
    var targetInput by remember { mutableStateOf("") }
    var targetErr by remember { mutableStateOf<String?>(null) }

    // Header: engagement name + menu
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(eng.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.red_menu)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (e in red.engagements) {
                DropdownMenuItem(text = { Text(e.name) }, onClick = { menu = false; red.select(e.id) })
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.red_new_engagement)) }, onClick = { menu = false; newEng = true })
            DropdownMenuItem(text = { Text(stringResource(R.string.red_edit_scope)) }, onClick = { menu = false; editScope = true })
        }
    }
    if (eng.scope.isEmpty()) {
        Text(stringResource(R.string.red_no_scope), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    } else {
        Text(eng.scope.joinToString(", "), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }

    // Add target
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            targetInput, { targetInput = it; targetErr = null }, singleLine = true, isError = targetErr != null,
            label = { Text(stringResource(R.string.red_add_target)) }, modifier = Modifier.weight(1f),
        )
        TextButton(enabled = targetInput.isNotBlank(), onClick = {
            targetErr = red.addTarget(targetInput.trim())
            if (targetErr == null) targetInput = ""
        }) { Text(stringResource(R.string.add)) }
    }
    targetErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

    OutlinedButton(onClick = {
        red.writeReport { uri, path ->
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                if (uri != null) putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.red_report_saved, path))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.red_report)))
        }
    }, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.red_report)) }

    if (eng.targets.isEmpty()) {
        Text(stringResource(R.string.red_no_targets), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
    }
    for (t in eng.targets) TargetCard(model, t)

    Spacer(Modifier.height(16.dp))

    if (editScope) ScopeDialog(eng.scope, eng.roe, onDismiss = { editScope = false }) { _, s, r ->
        editScope = false; red.editEngagement(eng.id, s, r)
    }
    if (newEng) ScopeDialog(emptyList(), "", isNew = true, onDismiss = { newEng = false }) { n, s, r ->
        newEng = false; red.createEngagement(n, s, r)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TargetCard(model: AppModel, t: Target) {
    val red = model.red
    val eng = red.active() ?: return
    val inScope = Scope.inScope(t.value, t.type, eng.scope)
    var confirmDelete by remember { mutableStateOf(false) }
    val findings = eng.findings.count { it.targetId == t.id }
    val summary = when {
        t.services.isEmpty() && findings == 0 -> stringResource(R.string.red_not_scanned)
        else -> (t.services.take(4).joinToString(" · ") { "${it.port} ${it.name.ifBlank { it.proto }}" } +
            (if (findings > 0) " · " + stringResource(R.string.red_n_findings, findings) else "")).trim(' ', '·')
    }
    Card(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = { red.openTargetId.value = t.id },
                onClickLabel = "Open",
                onLongClickLabel = stringResource(R.string.red_delete),
                onLongClick = { confirmDelete = true },
            ).padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(
                    if (inScope) stringResource(R.string.red_in_scope) else stringResource(R.string.red_out_scope),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (inScope) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            Text(summary, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (confirmDelete) DeleteTargetDialog(t, onDismiss = { confirmDelete = false }) { red.removeTarget(t.id) }
}

@Composable
private fun DeleteTargetDialog(t: Target, onDismiss: () -> Unit, onDelete: () -> Unit) = ConfirmDialog(
    title = stringResource(R.string.red_delete_target),
    text = stringResource(R.string.red_delete_target_body, t.value),
    confirm = stringResource(R.string.red_delete), danger = true, onDismiss = onDismiss,
) { onDismiss(); onDelete() }

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TargetScreen(model: AppModel, t: Target) {
    val red = model.red
    val eng = red.active() ?: return
    val inScope = Scope.inScope(t.value, t.type, eng.scope)
    var step by rememberSaveable(t.id) { mutableStateOf(RedSteps.steps(t.type).firstOrNull() ?: Step.RECON) }
    var addFinding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(t.id) { red.refreshResults(t) }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            IconButton(onClick = { red.openTargetId.value = null }) { Icon(Icons.Default.ArrowBack, stringResource(R.string.back)) }
            Text(t.value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                if (inScope) stringResource(R.string.red_in_scope) else stringResource(R.string.red_out_scope),
                style = MaterialTheme.typography.labelSmall,
                color = if (inScope) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }

        RoleChrootRow(red.chroot.value) { red.chroot.value = it }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in RedSteps.steps(t.type)) {
                val done = s in t.completed
                FilterChip(
                    selected = s == step,
                    onClick = { step = s },
                    label = { Text(if (done) "✓ ${s.name.lowercase().replaceFirstChar { it.uppercase() }}" else s.name.lowercase().replaceFirstChar { it.uppercase() }) },
                )
            }
        }

        for (tool in RedSteps.tools(t.type, step)) {
            RoleToolCard(tool) { red.runTool(t, step, tool) }
        }
        TextButton(onClick = { red.markStep(t.id, step, step !in t.completed) }) {
            Text(stringResource(if (step in t.completed) R.string.red_mark_undone else R.string.red_mark_done))
        }

        // Found
        Text(stringResource(R.string.red_found), style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading().padding(top = 12.dp))
        if (red.active()?.targets?.firstOrNull { it.id == t.id }?.let { it.services.isEmpty() && it.suggested.isEmpty() } != false) {
            Text(stringResource(R.string.red_nothing_yet), style = MaterialTheme.typography.bodySmall)
        }
        val cur = red.active()?.targets?.firstOrNull { it.id == t.id } ?: t
        for (s in cur.services) {
            Text("${s.port}/${s.proto}  ${s.name} ${s.product} ${s.version}".trim(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
        val adds = (EngagementOps.webTargetsFor(cur) + cur.suggested).distinct()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (h in adds) AssistChip(onClick = { red.addTarget(h) }, label = { Text(stringResource(R.string.red_add_as_target, h)) })
        }

        // Findings
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            Text(stringResource(R.string.red_findings), style = MaterialTheme.typography.titleMedium, modifier = Modifier.asHeading().weight(1f))
            TextButton(onClick = { addFinding = true }) { Text(stringResource(R.string.add)) }
        }
        for (f in eng.findings.filter { it.targetId == t.id }) {
            Text("• ${f.severity} — ${f.title}", style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { confirmDelete = true }, modifier = Modifier.padding(top = 12.dp)) {
            Text(stringResource(R.string.red_delete_this_target), color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) DeleteTargetDialog(t, onDismiss = { confirmDelete = false }) { red.removeTarget(t.id) }

    if (addFinding) AddFindingDialog(model, t, onDismiss = { addFinding = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddFindingDialog(model: AppModel, t: Target, onDismiss: () -> Unit) {
    var sev by remember { mutableStateOf(Severity.MEDIUM) }
    var title by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var evidence by remember { mutableStateOf<String?>(null) }
    val outputs = model.red.outputsFor(t)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.red_add_finding)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in Severity.values()) FilterChip(selected = s == sev, onClick = { sev = s }, label = { Text(s.name) })
                }
                OutlinedTextField(title, { title = it }, singleLine = true, label = { Text(stringResource(R.string.red_title)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.red_note)) }, modifier = Modifier.fillMaxWidth())
                if (outputs.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (o in outputs) FilterChip(selected = o == evidence, onClick = { evidence = if (evidence == o) null else o }, label = { Text(o.substringAfterLast('/')) })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = {
                model.red.addFinding(t.id, sev, title.trim(), note.trim(), evidence); onDismiss()
            }) { Text(stringResource(R.string.add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ScopeDialog(scope: List<String>, roe: String, isNew: Boolean = false, onDismiss: () -> Unit, onSave: (String, List<String>, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var s by rememberSaveable { mutableStateOf(scope.joinToString("\n")) }
    var r by rememberSaveable { mutableStateOf(roe) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.red_new_engagement else R.string.red_edit_scope)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (isNew) OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.red_name)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s, { s = it }, label = { Text(stringResource(R.string.red_scope_hint)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r, { r = it }, label = { Text(stringResource(R.string.red_roe)) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !isNew || name.isNotBlank(), onClick = { onSave(name.trim(), s.lines().map { it.trim() }.filter { it.isNotEmpty() }, r.trim()) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
