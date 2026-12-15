// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Non-Root Mode UI (Shizuku ADB-level bridge + USB OTG Host hardware inspector & Serial Console)
// for standalone RyuHeart users on unrooted Android devices (and USB OTG on rooted devices).
package org.froggerpro.ryuheart


import androidx.compose.ui.res.stringResource
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    Card(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (st.state == ShizukuState.READY) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.non_root_mode_shizuku_usb),
                        fontSize = 11.sp,
                        letterSpacing = 1.1.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(stringResource(R.string.shizuku_bridge), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                val (badgeText, badgeFg, badgeBg) = when (st.state) {
                    ShizukuState.READY -> Triple("UID ${st.uid}", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                    ShizukuState.NEED_PERMISSION -> Triple("GRANT", MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.tertiaryContainer)
                    ShizukuState.STOPPED -> Triple("STOPPED", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHigh)
                    ShizukuState.NOT_INSTALLED -> Triple("NOT INSTALLED", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHigh)
                }
                Text(
                    badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = badgeFg,
                    modifier = Modifier.background(badgeBg, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            Text(
                when (st.state) {
                    ShizukuState.READY -> "Connected to Shizuku v${st.version} (uid=${st.uid}). Use Shizuku Shell for ADB-level host commands (pm, dumpsys, logcat, ip, settings). Your Alpine, Kali, and BlackArch PRoot shells run directly on the chroot cards below!"
                    ShizukuState.NEED_PERMISSION -> "Shizuku is running! Tap Authorize Shizuku to unlock ADB-level host shell commands. PRoot Linux chroots below work even without Shizuku."
                    ShizukuState.STOPPED -> "PRoot Linux chroots below work without Shizuku! Start Shizuku via Wireless Debugging or USB ADB if you also want ADB-level host shell access."
                    ShizukuState.NOT_INSTALLED -> "Rootless PRoot chroots (Alpine, Kali Minimal, BlackArch), Recon, and USB OTG work right now without root. Optionally install Shizuku for ADB-level host shell access."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            busyMsg?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (st.state) {
                    ShizukuState.READY -> {
                        Button(enabled = busyMsg == null, onClick = { showShellDialog = true }) {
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
                        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                            ClipData.newPlainText("Shizuku USB ADB", ShizukuBridge.USB_ADB_START_CMD)
                        )
                        model.message.value = "Copied USB ADB start command:\n${ShizukuBridge.USB_ADB_START_CMD}"
                    },
                ) { Text(stringResource(R.string.copy_usb_adb_cmd)) }
                TextButton(onClick = { ShizukuBridge.refresh() }) { Text(stringResource(R.string.check)) }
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
        title = { Text(stringResource(R.string.shizuku_shell_non_root)) },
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
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 320.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(8.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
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
        devices = UsbOtgBridge.scan(ctx)
    }

    Card(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.usb_otg_host_no_root_required), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.detects_wi_fi_adapters_sdr_dongles_flipp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { tick++ }) { Text(stringResource(R.string.scan_usb)) }
            }

            if (devices.isEmpty()) {
                Text(stringResource(R.string.no_usb_otg_devices_attached_connect_an_a),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                for (d in devices) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(d.title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(
                                d.category,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f), RoundedCornerShape(50))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            "VID:PID ${d.vidPid} · ${d.path} · ${if (d.hasPermission) "Permitted" else "Permission needed"}",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                ) { Text(stringResource(R.string.grant_usb)) }
                            } else if (d.serialCapable) {
                                Button(onClick = { serialDevice = d }) { Text("Serial console") }
                            }
                            if (d.isAdbTarget) {
                                AssistChip(
                                    onClick = {
                                        model.message.value = "ADB target detected on ${d.path}. Use Shizuku or a rooted/Termux adb host to connect."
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
        title = { Text(stringResource(R.string.usb_serial_1_s, info.title)) },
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
                    fontSize = 11.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp, max = 300.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(8.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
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
