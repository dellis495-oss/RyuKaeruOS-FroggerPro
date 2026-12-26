// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill

// ---------------------------------------------------------------- Tools

/**
 * Tools matching [query] by package, description or command, grouped by category. A tool whose
 * package or command is exactly the query comes first, under "best match".
 */
internal fun searchTools(list: List<Tool>, query: String): Map<String, List<Tool>> {
    val q = query.trim()
    val filtered = if (q.isEmpty()) list else list.filter { t ->
        t.pkg.contains(q, true) || t.description.contains(q, true) || t.commands.any { it.contains(q, true) }
    }
    val grouped = sortedMapOf<String, MutableList<Tool>>()
    for (t in filtered) for (c in t.categories) grouped.getOrPut(c) { mutableListOf() }.add(t)
    val exact = if (q.isEmpty()) emptyList() else filtered.filter { t ->
        t.pkg.equals(q, true) || t.commands.any { it.equals(q, true) }
    }
    if (exact.isEmpty()) return grouped
    return linkedMapOf<String, List<Tool>>("best match" to exact).apply { putAll(grouped) }
}

/**
 * Picker state that starts on BlackArch but, until the user picks one, follows the first mounted
 * chroot once statuses load, so Tools/Pkgs don't open on an empty, stopped chroot.
 */
@Composable
private fun rememberActiveChroot(model: AppModel): androidx.compose.runtime.MutableState<Chroot> {
    val chroot = rememberSaveable { mutableStateOf(Chroot.BLACKARCH) }
    var userPicked by rememberSaveable { mutableStateOf(false) }
    val mounted = Chroot.values().filter { model.status[it]?.mounted == true }
    androidx.compose.runtime.LaunchedEffect(mounted) {
        if (!userPicked && mounted.isNotEmpty() && chroot.value !in mounted) chroot.value = mounted.first()
    }
    return remember {
        object : androidx.compose.runtime.MutableState<Chroot> by chroot {
            override var value: Chroot
                get() = chroot.value
                set(v) { userPicked = true; chroot.value = v }
        }
    }
}

@Composable
fun ToolsScreen(model: AppModel) {
    var chroot by rememberActiveChroot(model)
    var query by model.toolQuery // KAERU bridge: hoisted so ACTION_TOOL can preset it
    var runTool by remember { mutableStateOf<Tool?>(null) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val list = model.tools[chroot].orEmpty()

    Column(Modifier.fillMaxSize()) {
        ChrootChips(chroot, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { chroot = it }
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                shape = RoundedCornerShape(24.dp),
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text(stringResource(R.string.search_1_s_tools, list.size)) },
                singleLine = true, modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { model.indexTools(chroot) },
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
            ) {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = stringResource(if (list.isEmpty()) R.string.tools_index else R.string.tools_reindex),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        model.busy[chroot]?.let {
            Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
        }
        model.toolsError[chroot]?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (list.isEmpty() && model.busy[chroot] == null) {
            // A stopped chroot can't be indexed: offer Mount first instead of a dead-end Index.
            val mounted = model.status[chroot]?.mounted == true
            val needsBootstrap = model.useProot && !mounted
            org.froggerpro.common.EmptyStateCard(
                icon = if (mounted) Icons.Default.Search else Icons.Default.Storage,
                title = if (needsBootstrap) "${chroot.label} is not installed"
                        else stringResource(if (mounted) R.string.tools_empty_title else R.string.tools_not_mounted_title, chroot.label),
                subtitle = if (mounted) stringResource(R.string.no_tool_index_yet_tap_index_to_read_the, chroot.label)
                           else if (needsBootstrap) "Bootstrap the environment from Chroots to index its tools."
                           else stringResource(R.string.tools_not_mounted_body, chroot.label),
                actionLabel = stringResource(if (mounted) R.string.tools_index else if (needsBootstrap) R.string.page_environments else R.string.mount),
                onAction = {
                    when {
                        mounted -> model.indexTools(chroot)
                        needsBootstrap -> model.go(Page.ENVIRONMENTS)
                        else -> model.mount(chroot)
                    }
                },
                modifier = Modifier.padding(16.dp),
            )
        }

        // Thousands of tools: search off the main thread, and only when the list or the query changes.
        val searching = query.isNotBlank()
        val byCat by produceState(emptyMap<String, List<Tool>>(), list, query) {
            value = withContext(Dispatchers.Default) { searchTools(list, query) }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for ((cat, tools) in byCat) {
                val open = expanded[cat] ?: searching
                item(key = "cat-$cat") {
                    val headerShape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(headerShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, headerShape)
                            .heightIn(min = TOUCH)
                            .clickable(role = SemanticsRole.Button) { expanded[cat] = !open }
                            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(KaeruTokens.Emerald.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(16.dp))
                        }
                        Text(cat, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        StatusPill("${tools.size}", KaeruTokens.Cyan)
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (open) {
                    items(tools, key = { "$cat/${it.pkg}" }) { t ->
                        val itemShape = RoundedCornerShape(14.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(itemShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, itemShape)
                                .clickable(role = SemanticsRole.Button, onClickLabel = "Open") { runTool = t }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(15.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(t.pkg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                if (t.description.isNotEmpty()) {
                                    Text(
                                        t.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (t.commands.isNotEmpty()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        t.commands.take(6).joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = KaeruTokens.Cyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    runTool?.let { t ->
        RunDialog(
            chroot, t, model.vars,
            onDismiss = { runTool = null },
            onFavorite = { cmd, gui -> model.addFavorite(chroot, t.pkg, cmd, gui) },
            onGui = { cmd -> runTool = null; model.launchGui(chroot, t.pkg, cmd) },
        ) { cmd ->
            runTool = null
            model.run(chroot, t.pkg, cmd)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RunDialog(
    chroot: Chroot,
    t: Tool,
    vars: Map<String, String>,
    onDismiss: () -> Unit,
    onFavorite: (String, Boolean) -> Unit,
    onGui: (String) -> Unit,
    onRun: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val names = t.commands.ifEmpty { listOf(t.pkg) }
    var pages by remember(t) { mutableStateOf<List<TldrPage>?>(null) }
    var sel by remember(t) { mutableStateOf(names.first()) }
    var cmd by remember(t) { mutableStateOf(if (t.commands.isNotEmpty()) "${names.first()} --help" else "") }
    val help = remember(t) { mutableStateMapOf<String, String>() }
    var helpFor by remember(t) { mutableStateOf<String?>(null) }

    LaunchedEffect(t) {
        val p = Tldr.forTool(ctx, t)
        pages = p
        // Start on a command that has examples, if the main one has none.
        if (p.none { it.name == sel }) p.firstOrNull { it.name in names }?.let { sel = it.name }
    }
    val page = pages?.firstOrNull { it.name == sel }
    // No examples for this command: show its own usage text instead.
    LaunchedEffect(sel, pages) {
        if (pages != null && page == null && sel in t.commands && sel !in help) helpFor = sel
    }
    LaunchedEffect(helpFor) {
        val h = helpFor ?: return@LaunchedEffect
        if (h !in help) help[h] = ToolHelp.get(chroot, h, ctx)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Emerald.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text(t.pkg, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                if (t.description.isNotEmpty()) Text(t.description, style = MaterialTheme.typography.bodyMedium)
                if (t.commands.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.no_command_found_in_usr_bin_for_this_pac), style = MaterialTheme.typography.bodySmall)
                } else {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.commands), style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in t.commands.take(24)) {
                            val hasPage = pages?.any { it.name == c } == true
                            FilterChip(
                                selected = c == sel,
                                onClick = { sel = c; cmd = "$c --help" },
                                label = { Text(if (hasPage) "$c \u2022" else c) },
                            )
                        }
                    }
                    // tldr subcommand pages (nxc-smb -> "nxc smb").
                    val subs = pages.orEmpty().filter { it.name !in t.commands }
                    if (subs.isNotEmpty()) {
                        Text(stringResource(R.string.more_examples), style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (p in subs) {
                                val inv = Tldr.invocation(p.name, t.commands)
                                FilterChip(selected = p.name == sel, onClick = { sel = p.name; cmd = "$inv --help" }, label = { Text(inv) })
                            }
                        }
                    }
                }

                if (pages == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                } else if (page != null) {
                    Spacer(Modifier.height(8.dp))
                    for (line in page.summary) {
                        Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.examples_tap_to_use), style = MaterialTheme.typography.labelMedium)
                    for (ex in page.examples) ExampleRow(ex) { cmd = Tldr.toShell(ex.command) }
                    Text(Tldr.CREDIT, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }

                if (sel in t.commands && pages != null) {
                    val h = help[sel]
                    Spacer(Modifier.height(8.dp))
                    if (h == null) {
                        if (helpFor == sel) {
                            Text("Reading $sel --help\u2026", style = MaterialTheme.typography.labelMedium)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                        } else {
                            TextButton(onClick = { helpFor = sel }) { Text(stringResource(R.string.show_1_s_help, sel)) }
                        }
                    } else {
                        Text(stringResource(R.string.s_1_s_help, sel), style = MaterialTheme.typography.labelMedium)
                        Text(
                            h, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, softWrap = false,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .horizontalScroll(rememberScrollState())
                                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = cmd, onValueChange = { cmd = it }, label = { Text(stringResource(R.string.run_in_1_s_as_root, chroot.label)) },
                    supportingText = { if ('<' in cmd && '>' in cmd) Text(stringResource(R.string.replace_the_placeholders_before_running)) },
                    trailingIcon = {
                        IconButton(enabled = cmd.isNotBlank(), onClick = { onFavorite(cmd, false) }) {
                            Icon(Icons.Default.StarBorder, "Add to favorites")
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onRun(cmd) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (Vars.canFill(cmd, vars)) {
                        TextButton(onClick = { cmd = Vars.fill(cmd, vars) }) { Text(stringResource(R.string.fill_from_variables)) }
                    }
                    TextButton(enabled = cmd.isNotBlank(), onClick = { onGui(cmd) }) { Text(stringResource(R.string.run_on_display)) }
                }
            }
        },
        confirmButton = { Button(onClick = { onRun(cmd) }) { Text(stringResource(R.string.run)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ExampleRow(ex: TldrExample, onPick: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val shown = remember(ex) {
        buildAnnotatedString {
            var i = 0
            for (m in Tldr.PLACEHOLDER.findAll(ex.command)) {
                append(ex.command.substring(i, m.range.first))
                withStyle(SpanStyle(color = accent, fontStyle = FontStyle.Italic)) { append(Tldr.display(m.value)) }
                i = m.range.last + 1
            }
            append(ex.command.substring(i))
        }
    }
    Column(Modifier.listAction("Use this example", onPick).padding(vertical = 6.dp)) {
        if (ex.description.isNotEmpty()) Text(ex.description, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(3.dp))
        Text(
            shown, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

// ---------------------------------------------------------------- Packages

@Composable
fun PackagesScreen(model: AppModel) = PageColumn {
    var chroot by rememberActiveChroot(model)
    var names by rememberSaveable { mutableStateOf("") }
    var pickCategory by remember { mutableStateOf(false) }
    val installed = model.status[chroot]?.exists == true

    /** Runs [command] on the typed names, or explains why they are not package names. */
    fun onNames(title: String, command: (String) -> String) {
        val typed = names.trim()
        if (Pkg.quotePackages(typed) == null) {
            model.message.value = "Those are not valid package names. Separate names with spaces."
        } else {
            model.terminal(chroot, title, command(typed))
        }
    }

    ChrootChips(chroot) { chroot = it }
    if (model.status[chroot]?.exists == false) {
        Notice(
            "${chroot.label} is not installed", "Install it before adding packages.", Tone.INFO,
            actionLabel = "Install", onAction = { model.go(Page.ENVIRONMENTS) },
        )
        return@PageColumn
    }
    Hint(stringResource(R.string.everything_runs_as_root_inside_1_s_in_a, chroot.label))
    Panel(stringResource(R.string.update), icon = Icons.Default.SystemUpdate) {
        ButtonFlow {
            Button(enabled = installed, onClick = { model.terminal(chroot, "${chroot.label} update", Pkg.update(chroot)) }) {
                Text("Update everything")
            }
            if (chroot.usesPacman) {
                OutlinedButton(enabled = installed, onClick = { model.terminal(chroot, "Rate Mirrors", Pkg.rateMirrors()) }) {
                    Text(stringResource(R.string.rate_mirrors))
                }
            }
        }
        Hint(
            when {
                chroot.usesPacman -> "Runs pacman -Syu"
                chroot.usesApk -> "Runs apk update and apk upgrade"
                else -> "Runs apt update and apt full-upgrade"
            },
        )
    }
    Panel(stringResource(R.string.install_or_remove_by_name), icon = Icons.Default.Terminal) {
        OutlinedTextField(
            value = names, onValueChange = { names = it }, singleLine = true,
            label = { Text(stringResource(R.string.package_names_space_separated)) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        ButtonFlow {
            Button(enabled = installed && names.isNotBlank(), onClick = { onNames("install") { Pkg.install(chroot, it) } }) {
                Text(stringResource(R.string.install))
            }
            OutlinedButton(enabled = installed && names.isNotBlank(), onClick = { onNames("remove") { Pkg.remove(chroot, it) } }) {
                Text(stringResource(R.string.remove))
            }
        }
    }
    Panel(
        stringResource(R.string.install_a_whole_category),
        when (chroot) {
            Chroot.BLACKARCH -> "BlackArch groups. Tools that are not built for this phone are skipped."
            Chroot.ALPINE -> "Bundles for networking, recon, privacy, development and auditing."
            Chroot.PARROT -> "Parrot's own tool collections."
            Chroot.KALI -> "Kali's own tool collections."
        },
        icon = Icons.Default.Category,
    ) {
        OutlinedButton(enabled = installed, onClick = { pickCategory = true; model.loadCategories(chroot) }) {
            Text(stringResource(R.string.choose_category))
        }
    }
    Panel(stringResource(R.string.problems), icon = Icons.Default.Healing) {
        ButtonFlow {
            OutlinedButton(enabled = installed, onClick = { model.terminal(chroot, "repair", Pkg.repair(chroot)) }) {
                Text(if (chroot.usesPacman) "Remove stale lock" else "Repair packages")
            }
            if (chroot.usesPacman) {
                OutlinedButton(enabled = installed, onClick = { model.terminal(chroot, "Fix Keys", Pkg.fixPacmanKeys()) }) {
                    Text(stringResource(R.string.fix_keys))
                }
            }
            OutlinedButton(enabled = installed, onClick = { model.terminal(chroot, "failed", Pkg.showFailed(chroot)) }) {
                Text("Show broken packages")
            }
            OutlinedButton(enabled = installed && model.busy[chroot] == null, onClick = { model.indexTools(chroot) }) {
                Text("Update the tool list")
            }
        }
    }

    if (pickCategory) {
        val cats = model.categories[chroot]
        AlertDialog(
            onDismissRequest = { pickCategory = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(20.dp),
            icon = {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                        .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Category, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
                }
            },
            title = { Text(stringResource(R.string.s_1_s_categories, chroot.label), fontWeight = FontWeight.SemiBold) },
            text = {
                if (cats == null || model.busy[chroot] != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (cats.isEmpty()) {
                    Text(stringResource(R.string.none_found_run_an_update_first))
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(cats) { cat ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                    .clickable(role = SemanticsRole.Button, onClickLabel = "Install") {
                                        pickCategory = false
                                        model.terminal(chroot, cat, Pkg.installCategory(chroot, cat))
                                    }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(cat, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                Icon(Icons.Default.PlayArrow, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickCategory = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}
