// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.BarSegment
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import org.froggerpro.ryuheart.red.EngagementOps
import org.froggerpro.ryuheart.red.Finding
import org.froggerpro.ryuheart.red.RedSteps
import org.froggerpro.ryuheart.red.Scope
import org.froggerpro.ryuheart.red.Severity
import org.froggerpro.ryuheart.red.Step
import org.froggerpro.ryuheart.red.Target
import org.froggerpro.ryuheart.red.TargetType

private fun severityColor(sev: Severity): Color = when (sev) {
    Severity.CRITICAL -> KaeruTokens.Crimson
    Severity.HIGH -> KaeruTokens.Amber
    Severity.MEDIUM -> KaeruTokens.Cyan
    Severity.LOW -> KaeruTokens.Emerald
    Severity.INFO -> KaeruTokens.SlateMuted
}

private fun targetIcon(type: TargetType): ImageVector = when (type) {
    TargetType.IP -> Icons.Default.Computer
    TargetType.CIDR -> Icons.Default.Hub
    TargetType.URL -> Icons.Default.Language
    TargetType.DOMAIN -> Icons.Default.Public
}

private fun targetAccent(type: TargetType): Color = when (type) {
    TargetType.IP -> KaeruTokens.Crimson
    TargetType.CIDR -> KaeruTokens.Amber
    TargetType.URL -> KaeruTokens.Cyan
    TargetType.DOMAIN -> KaeruTokens.Violet
}

private fun stepIcon(step: Step): ImageVector = when (step) {
    Step.RECON -> Icons.Default.TravelExplore
    Step.DISCOVER -> Icons.Default.Radar
    Step.SCAN -> Icons.Default.Hub
    Step.WEB -> Icons.Default.Language
    Step.ACCESS -> Icons.Default.Security
    Step.CRACK -> Icons.Default.Key
}

@Composable
private fun PhaseProgressBar(done: Int, total: Int, accent: Color = KaeruTokens.Crimson, label: String = "Phase Progress") {
    val safeTotal = total.coerceAtLeast(1)
    val frac = (done.toFloat() / safeTotal).coerceIn(0f, 1f)
    val pct = (frac * 100).toInt()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            StatusPill("$done/$total · $pct%", if (done >= total && total > 0) KaeruTokens.Emerald else accent)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(7.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(frac)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(if (done >= total && total > 0) KaeruTokens.Emerald else accent),
            )
        }
    }
}

@Composable
private fun FindingCard(f: Finding) {
    val sevColor = severityColor(f.severity)
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = sevColor.copy(alpha = 0.08f)),
        border = BorderStroke(1.dp, sevColor.copy(alpha = 0.42f)),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(sevColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (f.severity == Severity.CRITICAL || f.severity == Severity.HIGH) Icons.Default.Warning else Icons.Default.BugReport,
                    contentDescription = null,
                    tint = sevColor,
                    modifier = Modifier.size(17.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(f.severity.name, sevColor)
                    Text(f.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                }
                if (f.note.isNotBlank()) {
                    Text(f.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                f.evidence?.takeIf { it.isNotBlank() }?.let { ev ->
                    StatusPill("Evidence: ${ev.substringAfterLast('/')}", KaeruTokens.SlateMuted)
                }
            }
        }
    }
}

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
    HeroPanel(
        eyebrow = "RED TEAM COMMAND BOARD",
        title = stringResource(R.string.red_new_engagement),
        body = "Define target scope, rules of engagement, and track structured findings across recon, scanning, and access phases.",
        accent = KaeruTokens.Crimson,
        modifier = Modifier.padding(vertical = 8.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.red_name)) },
            )
            OutlinedTextField(
                scope, { scope = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.red_scope_hint)) },
            )
            OutlinedTextField(
                roe, { roe = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.red_roe)) },
            )
            Button(
                onClick = { model.red.createEngagement(name.trim(), scope.lines().map { it.trim() }.filter { it.isNotEmpty() }, roe.trim()) },
                enabled = name.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = KaeruTokens.Crimson, contentColor = Color.White),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Flag, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.red_create))
            }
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

    val totalSteps = eng.targets.sumOf { RedSteps.steps(it.type).size }
    val doneSteps = eng.targets.sumOf { t -> RedSteps.steps(t.type).count { it in t.completed } }
    val critCount = eng.findings.count { it.severity == Severity.CRITICAL }
    val highCount = eng.findings.count { it.severity == Severity.HIGH }
    val medCount = eng.findings.count { it.severity == Severity.MEDIUM }
    val lowCount = eng.findings.count { it.severity == Severity.LOW }
    val infoCount = eng.findings.count { it.severity == Severity.INFO }
    val serviceCount = eng.targets.sumOf { it.services.size }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
        // Engagement Command Hero
        KaeruCard(accent = KaeruTokens.Crimson) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Crimson.copy(alpha = 0.14f))
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = KaeruTokens.Crimson, modifier = Modifier.size(21.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("ACTIVE ENGAGEMENT", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.9.sp, color = KaeruTokens.Crimson)
                    Text(eng.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.red_menu)) }
                    DropdownMenu(
                        expanded = menu,
                        onDismissRequest = { menu = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        for (e in red.engagements) {
                            DropdownMenuItem(text = { Text(e.name) }, onClick = { menu = false; red.select(e.id) })
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.red_new_engagement)) }, onClick = { menu = false; newEng = true })
                        DropdownMenuItem(text = { Text(stringResource(R.string.red_edit_scope)) }, onClick = { menu = false; editScope = true })
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            if (eng.scope.isEmpty()) {
                StatusPill(stringResource(R.string.red_no_scope), KaeruTokens.Crimson)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    eng.scope.forEach { entry -> StatusPill(entry, KaeruTokens.Emerald) }
                }
            }
            if (eng.roe.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(eng.roe, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (totalSteps > 0) {
                Spacer(Modifier.height(10.dp))
                PhaseProgressBar(done = doneSteps, total = totalSteps, accent = KaeruTokens.Crimson, label = "Engagement Phase Progress")
            }
        }

        // KPI Row
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("Targets", "${eng.targets.size}", KaeruTokens.Cyan, Icons.Default.Radar, Modifier.weight(1f))
            MetricTile("Findings", "${eng.findings.size}", if (eng.findings.isNotEmpty()) KaeruTokens.Amber else KaeruTokens.SlateMuted, Icons.Default.BugReport, Modifier.weight(1f))
            MetricTile("Crit/High", "${critCount + highCount}", if (critCount + highCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald, Icons.Default.Warning, Modifier.weight(1f))
            MetricTile("Services", "$serviceCount", KaeruTokens.Violet, Icons.Default.Hub, Modifier.weight(1f))
        }

        // Severity Breakdown Bar
        if (eng.findings.isNotEmpty()) {
            KaeruCard {
                SectionHeader("Severity Breakdown", count = eng.findings.size, accent = KaeruTokens.Crimson)
                Spacer(Modifier.height(8.dp))
                SegmentedBar(
                    segments = listOf(
                        BarSegment("Critical", critCount.toFloat(), KaeruTokens.Crimson, "$critCount"),
                        BarSegment("High", highCount.toFloat(), KaeruTokens.Amber, "$highCount"),
                        BarSegment("Medium", medCount.toFloat(), KaeruTokens.Cyan, "$medCount"),
                        BarSegment("Low", lowCount.toFloat(), KaeruTokens.Emerald, "$lowCount"),
                        BarSegment("Info", infoCount.toFloat(), KaeruTokens.SlateMuted, "$infoCount"),
                    ),
                )
            }
        }

        // Add Target & Export Report
        KaeruCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    targetInput, { targetInput = it; targetErr = null }, singleLine = true, isError = targetErr != null,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text(stringResource(R.string.red_add_target)) },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = targetInput.isNotBlank(),
                    onClick = {
                        targetErr = red.addTarget(targetInput.trim())
                        if (targetErr == null) targetInput = ""
                    },
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.add))
                }
            }
            targetErr?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Crimson, modifier = Modifier.padding(top = 4.dp)) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    red.writeReport { uri, path ->
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/markdown"
                            if (uri != null) putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.red_report_saved, path))
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.red_report)))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.red_report))
            }
        }

        // Targets list
        SectionHeader("Targets", count = eng.targets.size, accent = KaeruTokens.Crimson)
        if (eng.targets.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.Radar,
                title = "No targets added",
                subtitle = stringResource(R.string.red_no_targets),
            )
        }
        for (t in eng.targets) TargetCard(model, t)

        Spacer(Modifier.height(16.dp))
    }

    if (editScope) ScopeDialog(eng.scope, eng.roe, onDismiss = { editScope = false }) { _, s, r ->
        editScope = false; red.editEngagement(eng.id, s, r)
    }
    if (newEng) ScopeDialog(emptyList(), "", isNew = true, onDismiss = { newEng = false }) { n, s, r ->
        newEng = false; red.createEngagement(n, s, r)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TargetCard(model: AppModel, t: Target) {
    val red = model.red
    val eng = red.active() ?: return
    val inScope = Scope.inScope(t.value, t.type, eng.scope)
    var confirmDelete by remember { mutableStateOf(false) }
    val targetFindings = eng.findings.filter { it.targetId == t.id }
    val findings = targetFindings.size
    val accent = targetAccent(t.type)
    val steps = RedSteps.steps(t.type)
    val doneCount = steps.count { it in t.completed }
    val summary = when {
        t.services.isEmpty() && findings == 0 -> stringResource(R.string.red_not_scanned)
        else -> (t.services.take(4).joinToString(" · ") { "${it.port} ${it.name.ifBlank { it.proto }}" } +
            (if (findings > 0) " · " + stringResource(R.string.red_n_findings, findings) else "")).trim(' ', '·')
    }
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, if (inScope) accent.copy(alpha = 0.28f) else KaeruTokens.Crimson.copy(alpha = 0.45f)),
    ) {
        Column(
            Modifier.fillMaxWidth().combinedClickable(
                onClick = { red.openTargetId.value = t.id },
                onClickLabel = "Open",
                onLongClickLabel = stringResource(R.string.red_delete),
                onLongClick = { confirmDelete = true },
            ).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(targetIcon(t.type), contentDescription = null, tint = accent, modifier = Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(t.value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(
                    if (inScope) stringResource(R.string.red_in_scope) else stringResource(R.string.red_out_scope),
                    if (inScope) KaeruTokens.Emerald else KaeruTokens.Crimson,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                StatusPill(RedSteps.targetTypeLabel(t.type), accent)
                if (t.services.isNotEmpty()) StatusPill("${t.services.size} SVC", KaeruTokens.Cyan)
                if (findings > 0) {
                    val maxSev = targetFindings.maxByOrNull { it.severity.ordinal }?.severity ?: Severity.INFO
                    StatusPill(stringResource(R.string.red_n_findings, findings), severityColor(maxSev))
                }
            }
            if (steps.isNotEmpty()) {
                PhaseProgressBar(done = doneCount, total = steps.size, accent = accent, label = "Steps")
            }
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
    val steps = RedSteps.steps(t.type)
    var step by rememberSaveable(t.id) { mutableStateOf(steps.firstOrNull() ?: Step.RECON) }
    var addFinding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val cur = red.active()?.targets?.firstOrNull { it.id == t.id } ?: t
    val doneSteps = steps.count { it in cur.completed }
    val accent = targetAccent(t.type)
    val targetFindings = eng.findings.filter { it.targetId == t.id }

    LaunchedEffect(t.id) { red.refreshResults(t) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Target Hero Header
        KaeruCard(accent = if (inScope) accent else KaeruTokens.Crimson) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(onClick = { red.openTargetId.value = null }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                }
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(targetIcon(t.type), contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(t.value, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(RedSteps.targetTypeLabel(t.type), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accent, letterSpacing = 0.8.sp)
                }
                StatusPill(
                    if (inScope) stringResource(R.string.red_in_scope) else stringResource(R.string.red_out_scope),
                    if (inScope) KaeruTokens.Emerald else KaeruTokens.Crimson,
                )
            }
            if (steps.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                PhaseProgressBar(done = doneSteps, total = steps.size, accent = accent, label = "Target Playbook Progress")
            }
        }

        RoleChrootRow(red.chroot.value) { red.chroot.value = it }

        // Phase chips with icons & completion state
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in steps) {
                val done = s in cur.completed
                FilterChip(
                    selected = s == step,
                    onClick = { step = s },
                    leadingIcon = {
                        Icon(
                            if (done) Icons.Default.CheckCircle else stepIcon(s),
                            contentDescription = null,
                            tint = if (done) KaeruTokens.Emerald else if (s == step) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(RedSteps.stepLabel(s)) },
                )
            }
        }

        // Active Step Banner + Tools
        KaeruCard(accent = if (step in cur.completed) KaeruTokens.Emerald else accent) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(stepIcon(step), contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(RedSteps.stepLabel(step), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(RedSteps.stepSummary(step), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(if (step in cur.completed) "DONE" else "ACTIVE", if (step in cur.completed) KaeruTokens.Emerald else accent)
            }
            Spacer(Modifier.height(8.dp))
            for (tool in RedSteps.tools(t.type, step)) {
                RoleToolCard(tool) { red.runTool(t, step, tool) }
            }
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
                onClick = { red.markStep(t.id, step, step !in cur.completed) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = if (step in cur.completed) KaeruTokens.SlateMuted else KaeruTokens.Emerald)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (step in cur.completed) R.string.red_mark_undone else R.string.red_mark_done))
            }
        }

        // Discovered Services
        SectionHeader(stringResource(R.string.red_found), count = cur.services.size, accent = KaeruTokens.Cyan)
        if (cur.services.isEmpty() && cur.suggested.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.Hub,
                title = "No services parsed",
                subtitle = stringResource(R.string.red_nothing_yet),
            )
        } else {
            for (s in cur.services) {
                KaeruCard(accent = KaeruTokens.Cyan) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill("${s.port}/${s.proto.uppercase()}", KaeruTokens.Cyan)
                        Column(Modifier.weight(1f)) {
                            Text(s.name.ifBlank { "unknown" }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            val detail = listOf(s.product, s.version).filter { it.isNotBlank() }.joinToString(" ")
                            if (detail.isNotBlank()) Text(detail, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        val adds = (EngagementOps.webTargetsFor(cur) + cur.suggested).distinct()
        if (adds.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (h in adds) {
                    AssistChip(
                        onClick = { red.addTarget(h) },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(15.dp)) },
                        label = { Text(stringResource(R.string.red_add_as_target, h)) },
                    )
                }
            }
        }

        // Findings
        SectionHeader(stringResource(R.string.red_findings), count = targetFindings.size, accent = KaeruTokens.Amber) {
            TextButton(onClick = { addFinding = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.add))
            }
        }
        if (targetFindings.isEmpty()) {
            Text("No findings logged for this target yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            for (f in targetFindings) FindingCard(f)
        }

        OutlinedButton(
            onClick = { confirmDelete = true },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = KaeruTokens.Crimson),
            border = BorderStroke(1.dp, KaeruTokens.Crimson.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.red_delete_this_target))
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
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = severityColor(sev), modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.red_add_finding))
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (s in Severity.values()) {
                        val c = severityColor(s)
                        FilterChip(
                            selected = s == sev,
                            onClick = { sev = s },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = c.copy(alpha = 0.22f),
                                selectedLabelColor = c,
                            ),
                            label = { Text(s.name) },
                        )
                    }
                }
                OutlinedTextField(title, { title = it }, singleLine = true, label = { Text(stringResource(R.string.red_title)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.red_note)) }, modifier = Modifier.fillMaxWidth())
                if (outputs.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (o in outputs) FilterChip(selected = o == evidence, onClick = { evidence = if (evidence == o) null else o }, label = { Text(o.substringAfterLast('/')) })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = severityColor(sev)),
                onClick = {
                    model.red.addFinding(t.id, sev, title.trim(), note.trim(), evidence); onDismiss()
                },
            ) { Text(stringResource(R.string.add)) }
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
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = KaeruTokens.Crimson, modifier = Modifier.size(20.dp))
                Text(stringResource(if (isNew) R.string.red_new_engagement else R.string.red_edit_scope))
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isNew) OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.red_name)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(s, { s = it }, label = { Text(stringResource(R.string.red_scope_hint)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(r, { r = it }, label = { Text(stringResource(R.string.red_roe)) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = !isNew || name.isNotBlank(), onClick = { onSave(name.trim(), s.lines().map { it.trim() }.filter { it.isNotEmpty() }, r.trim()) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
