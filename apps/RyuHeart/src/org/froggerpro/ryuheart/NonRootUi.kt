// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Non-Root Mode UI (Shizuku ADB-level bridge + USB OTG Host hardware inspector & Serial Console)
// for standalone RyuHeart users on unrooted Android devices (and USB OTG on rooted devices).
package org.froggerpro.ryuheart


import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill

@Composable
private fun CapabilityRow(label: String, detail: String, unlocked: Boolean) {
    val accent = if (unlocked) KaeruTokens.Emerald else KaeruTokens.SlateMuted
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, if (unlocked) KaeruTokens.Emerald.copy(alpha = 0.22f) else KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (unlocked) Icons.Default.CheckCircle else Icons.Default.Lock,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusPill(if (unlocked) "READY" else "LOCKED", accent)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NonRootShizukuCard(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rev = ShizukuBridge.revision.value
    var st by remember { mutableStateOf(ShizukuBridge.cachedStatus(ctx)) }
    var prootMap by remember { mutableStateOf<Map<Chroot, String>>(emptyMap()) }
    var busyMsg by remember { mutableStateOf<String?>(null) }
    var showShellDialog by remember { mutableStateOf(false) }

    LaunchedEffect(rev) {
        st = ShizukuBridge.statusAsync(ctx)
    }

    LaunchedEffect(st.state) {
        if (st.state == ShizukuState.READY) {
            prootMap = ShizukuBridge.listProotChroots()
        }
    }

    val (badgeLabel, badgeAccent) = when (st.state) {
        ShizukuState.READY -> "CONNECTED" to KaeruTokens.Emerald
        ShizukuState.NEED_PERMISSION -> "AUTH NEEDED" to KaeruTokens.Amber
        ShizukuState.STOPPED -> "STOPPED" to KaeruTokens.Cyan
        ShizukuState.NOT_INSTALLED -> "OPTIONAL" to KaeruTokens.SlateMuted
    }
    val prootReady = ProotRuntime.hasBinary(ctx)
    val rootReady = model.rootOk.value == true

    Panel(
        stringResource(R.string.shizuku_bridge),
        stringResource(R.string.non_root_mode_shizuku_usb),
        icon = Icons.Default.VerifiedUser,
        tone = when (st.state) {
            ShizukuState.READY -> Tone.GOOD
            ShizukuState.NEED_PERMISSION -> Tone.WARN
            else -> Tone.INFO
        },
        action = { StatusPill(badgeLabel, badgeAccent) },
    ) {
        Text(
            when (st.state) {
                ShizukuState.READY -> "Version ${st.version}, running as uid ${st.uid}. Commands such as pm, dumpsys and settings run with ADB rights. The Linux environments below do not need it."
                ShizukuState.NEED_PERMISSION -> "Shizuku is running. Authorize it to run commands on this phone with ADB rights. The Linux environments below work without it."
                ShizukuState.STOPPED -> "Start Shizuku through wireless debugging or USB to run commands on this phone with ADB rights. The Linux environments below work without it."
                ShizukuState.NOT_INSTALLED -> "Linux environments, Recon and USB devices work without root. Shizuku is optional and adds commands with ADB rights."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Capability checklist
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CapabilityRow("PRoot Linux Environments", if (prootMap.isNotEmpty()) "${prootMap.size} detected" else "No root required", prootReady)
            CapabilityRow("Shizuku ADB Bridge", if (st.state == ShizukuState.READY) "uid=${st.uid} · pm, settings, netstat" else "Authorize Shizuku for ADB shell", st.state == ShizukuState.READY)
            CapabilityRow("KernelSU / Root Postures", if (rootReady) "Full OS hardening & LUKS2 vaults" else "Requires rooted device", rootReady)
        }

        busyMsg?.let { msg ->
            Text(msg, style = MaterialTheme.typography.bodySmall, color = KaeruTokens.Emerald)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (st.state) {
                ShizukuState.READY -> {
                    Button(enabled = busyMsg == null, onClick = { showShellDialog = true }) {
                        Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.shizuku_shell))
                    }
                }
                ShizukuState.NEED_PERMISSION -> {
                    Button(onClick = { scope.launch(Dispatchers.IO) { ShizukuBridge.requestPermission() } }) {
                        Text(stringResource(R.string.authorize_shizuku))
                    }
                }
                else -> {
                    Button(onClick = { ShizukuBridge.openManager(ctx) }) {
                        Text(if (st.state == ShizukuState.STOPPED) "Open Shizuku" else "Get Shizuku")
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    org.froggerpro.common.copyText(ctx, "Shizuku USB ADB", ShizukuBridge.USB_ADB_START_CMD)
                    model.message.value = "Copied USB ADB start command:\n${ShizukuBridge.USB_ADB_START_CMD}"
                },
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.copy_usb_adb_cmd))
            }
            TextButton(onClick = { ShizukuBridge.refresh() }) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.check))
            }
        }
    }

    if (showShellDialog) {
        ShizukuShellDialog(onDismiss = { showShellDialog = false })
    }
}

@Composable
private fun ShizukuShellDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var cmd by remember { mutableStateOf("id && uname -a && ls -la ${ShizukuBridge.PROOT_ROOT}") }
    var output by remember { mutableStateOf("Ready. Commands execute via Shizuku (uid=2000 shell).") }
    var running by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = KaeruTokens.Emerald, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.shizuku_shell_non_root))
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = cmd,
                    onValueChange = { cmd = it },
                    label = { Text(stringResource(R.string.shell_command)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    output,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 320.dp)
                        .background(Color(0xFF070B0F), RoundedCornerShape(10.dp))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !running && cmd.isNotBlank(),
                onClick = {
                    scope.launch {
                        running = true
                        val r = ShizukuBridge.run(cmd, 60)
                        output = buildString {
                            if (r.out.isNotBlank()) append(r.out)
                            if (r.err.isNotBlank()) append("\n[stderr]\n").append(r.err)
                            append("\n[exit ${r.code}]")
                        }.trim()
                        running = false
                    }
                },
            ) { Text(stringResource(R.string.run)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UsbOtgHostCard(model: AppModel) {
    val ctx = LocalContext.current
    var devices by remember { mutableStateOf<List<UsbOtgInfo>>(emptyList()) }
    var tick by remember { mutableStateOf(0) }
    var serialDevice by remember { mutableStateOf<UsbOtgInfo?>(null) }
    val permCancels = remember { mutableListOf<() -> Unit>() }

    DisposableEffect(Unit) {
        onDispose {
            permCancels.forEach { it() }
            permCancels.clear()
        }
    }

    LaunchedEffect(tick) {
        devices = withContext(Dispatchers.IO) { UsbOtgBridge.scan(ctx) }
    }

    Panel(
        stringResource(R.string.usb_otg_host_no_root_required), stringResource(R.string.detects_wi_fi_adapters_sdr_dongles_flipp),
        icon = Icons.Default.Usb,
        tone = Tone.INFO,
        action = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (devices.isNotEmpty()) StatusPill("${devices.size}", KaeruTokens.Cyan)
                TextButton(onClick = { tick++ }) { Text(stringResource(R.string.scan_usb)) }
            }
        },
    ) {
        if (devices.isEmpty()) {
            EmptyStateCard(
                icon = Icons.Default.Usb,
                title = "No USB OTG devices",
                subtitle = stringResource(R.string.no_usb_otg_devices_attached_connect_an_a),
                actionLabel = stringResource(R.string.scan_usb),
                onAction = { tick++ },
            )
        } else {
            for (d in devices) {
                val permColor = if (d.hasPermission) KaeruTokens.Emerald else KaeruTokens.Amber
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, permColor.copy(alpha = 0.28f)),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Usb, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(18.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(d.title, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                                StatusPill(d.category, KaeruTokens.Cyan)
                            }
                            StatusPill(if (d.hasPermission) "PERMITTED" else "LOCKED", permColor)
                        }
                        KvRow("VID:PID / Path", "${d.vidPid} · ${d.path}")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!d.hasPermission) {
                                OutlinedButton(
                                    onClick = {
                                        permCancels += UsbOtgBridge.requestPermission(ctx, d.device) { granted ->
                                            tick++
                                            model.message.value =
                                                if (granted) "USB permission granted for ${d.title}"
                                                else "USB permission denied for ${d.title}"
                                        }
                                    },
                                ) {
                                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(stringResource(R.string.grant_usb))
                                }
                            } else if (d.serialCapable) {
                                Button(onClick = { serialDevice = d }) {
                                    Icon(Icons.Default.Terminal, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Serial console")
                                }
                            }
                            if (d.isAdbTarget) {
                                AssistChip(
                                    onClick = {
                                        model.adb.refresh()
                                        model.go(Page.TARGETS)
                                    },
                                    label = { Text(stringResource(R.string.adb_target)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    serialDevice?.let { info ->
        UsbSerialDialog(info = info, onDismiss = { serialDevice = null })
    }
}

@Composable
private fun UsbSerialDialog(info: UsbOtgInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<UsbOtgBridge.SerialSession?>(null) }
    var log by remember { mutableStateOf("Select a speed, then connect.") }
    var input by remember { mutableStateOf("") }
    var baud by remember { mutableStateOf(115200) }
    var ending by remember { mutableStateOf("CRLF") }
    var connected by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    LaunchedEffect(info.device.deviceId, connected) {
        if (!connected) return@LaunchedEffect
        var port: UsbOtgBridge.SerialSession? = null
        try {
            log = "Opening at $baud baud · 8N1…"
            withContext(Dispatchers.IO) {
                port = UsbOtgBridge.openSerial(ctx, info.device, baud).getOrThrow()
            }
            val current = checkNotNull(port)
            session = current
            log = if (current.speedAcknowledged) "Connected · $baud baud requested and acknowledged.\n"
                else "Speed unconfirmed. For vendor-specific adapters try Dolphy UART.\n"
            current.readLoop { chunk ->
                withContext(Dispatchers.Main) { log = (log + chunk).takeLast(12000) }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            log = "Could not use this adapter. Check USB permission and reconnect."
            connected = false
        } finally {
            port?.close()
            session = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Usb, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.usb_serial_1_s, info.title))
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                org.froggerpro.common.BaudPicker(baud, !connected && session == null) { baud = it }
                OutlinedButton(enabled = !sending, onClick = { connected = !connected }) {
                    Text(if (connected) "Disconnect" else "Connect")
                }
                org.froggerpro.common.LinePicker(ending, { ending = it }, input, { input = it })
                Text(
                    log,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 300.dp)
                        .background(Color(0xFF070B0F), RoundedCornerShape(10.dp))
                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Serial command · $ending") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = connected && session != null && !sending && input.isNotBlank(),
                onClick = {
                    val line = input
                    val suffix = ending
                    val current = session
                    sending = true
                    scope.launch {
                        try {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { (current?.writeLine(line, suffix) ?: -1) > 0 }.getOrDefault(false)
                            }
                            if (ok && input == line) input = ""
                            log = (log + if (ok) "> $line\n" else "Write incomplete. Check adapter.\n").takeLast(12000)
                        } finally { sending = false }
                    }
                },
            ) { Text(stringResource(R.string.send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
