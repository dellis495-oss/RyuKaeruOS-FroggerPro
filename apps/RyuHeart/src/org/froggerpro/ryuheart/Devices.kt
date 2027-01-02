// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The Devices tab: who may debug this phone, the devices it debugs, and attached USB hardware.
package org.froggerpro.ryuheart

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.AppShortcut
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.AdbPicker
import org.froggerpro.common.ConsoleChoices
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText
import java.net.Inet4Address
import java.net.NetworkInterface

// ---------------------------------------------------------------- this phone

/** This phone's Wi-Fi (or hotspot) address, for the "connect to" hint. */
private fun wifiAddress(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("swlan") || it.name.startsWith("ap")) 1 else 2 }
        .takeWhile { it.name.startsWith("wlan") || it.name.startsWith("swlan") || it.name.startsWith("ap") }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address }?.hostAddress
}.getOrNull()

@Composable
fun ThisPhoneScreen(model: AppModel) = PageColumn {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val shizukuRev = ShizukuBridge.revision.value
    val isRoot = model.rootOk.value == true
    val canChange = isRoot || ShizukuBridge.cachedStatus(ctx).state == ShizukuState.READY
    var state by remember { mutableStateOf<Blue.DeviceState?>(null) }
    var address by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var listenerDialog by remember { mutableStateOf(false) }

    suspend fun reload() {
        state = Blue.readDeviceState(ctx)
        address = withContext(Dispatchers.IO) { wifiAddress() }
    }

    fun apply(action: suspend () -> Root.Result) {
        scope.launch {
            busy = true
            val r = action()
            reload()
            busy = false
            if (!r.ok) model.message.value = (r.err + "\n" + r.out).trim().ifBlank { "The setting did not change (exit ${r.code})." }
        }
    }

    LaunchedEffect(model.rootOk.value, shizukuRev) { if (model.rootOk.value != null) reload() }

    if (model.rootOk.value == false && !canChange) Notice(
        "View only", "Changing these needs root or App access. You can change most of them in Developer options.", Tone.INFO,
        actionLabel = "Open",
        onAction = {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                .onFailure { model.message.value = "Turn on Developer options first: tap Build number seven times in About phone." }
        },
    )
    val st = state
    if (st == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return@PageColumn
    }
    val listener = st.adbListener
    if (listener != null && !listener.loopbackOnly) Notice(
        "Open to your network",
        "Unencrypted debugging is reachable on port ${listener.port} by every device on this network. New computers still need your approval.",
        Tone.WARN,
        actionLabel = if (isRoot) "Close" else null,
        onAction = { apply { Blue.setAdbListener(null) } },
    )
    Panel(
        "Ways in",
        "How other devices can debug this phone",
        icon = Icons.Default.PhoneAndroid,
        action = {
            val active = st.adbUsb || st.adbWifi || listener != null
            StatusPill(
                if (active) "Active" else "Off",
                if (listener != null && !listener.loopbackOnly) KaeruTokens.Amber
                else if (active) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
            )
        },
    ) {
        SettingSwitchRow(
            "USB debugging", if (st.adbUsb) "On. Computers you approve can connect by cable" else "Off",
            st.adbUsb, enabled = canChange && !busy,
        ) { on -> apply { Blue.setAdbUsb(on) } }
        val wifiTarget = address?.let { a -> st.adbWifiPort?.let { "$a:$it" } }
        SettingSwitchRow(
            "Wireless debugging",
            when {
                !st.adbWifi -> "Off"
                wifiTarget != null -> "On, encrypted. Connect to $wifiTarget"
                else -> "On, encrypted. Waiting for Wi-Fi"
            },
            st.adbWifi, enabled = canChange && !busy,
        ) { on -> apply { Blue.setAdbWifi(on) } }
        if (st.adbWifi) ButtonFlow {
            if (wifiTarget != null) TextButton(onClick = { copyText(ctx, "ADB address", wifiTarget) }) {
                Icon(Icons.Default.ContentCopy, null, Modifier.padding(end = 8.dp))
                Text("Copy address")
            }
            TextButton(onClick = {
                runCatching { ctx.startActivity(Intent("android.settings.ADB_WIFI_SETTINGS")) }
                    .recoverCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    .onFailure { model.message.value = "Open Wireless debugging in Developer options to get a pairing code." }
            }) { Text("Show pairing code") }
        }
        if (isRoot) SettingSwitchRow(
            "ADB over TCP",
            when {
                listener == null -> "Off. Lets Linux on this phone use adb on it"
                listener.loopbackOnly -> "On at 127.0.0.1:${listener.port}, for this phone only"
                else -> "On at ${address ?: "any address"}:${listener.port}, not encrypted"
            },
            listener != null, enabled = !busy,
        ) { on -> if (on) listenerDialog = true else apply { Blue.setAdbListener(null) } }
        if (listener != null && !st.adbUsb && !st.adbWifi) Hint("It starts listening once USB or wireless debugging is on.")
    }
    AuthorizedPanel(model, canChange, st) { ms -> apply { Blue.setAdbTimeout(ms) } }
    Panel("While debugging", icon = Icons.Default.Security) {
        SettingSwitchRow(
            "Verify apps installed over ADB", if (st.verifyAdb) "Android checks them for harmful behaviour" else "Installed without a check",
            st.verifyAdb, enabled = canChange && !busy,
        ) { on -> apply { Blue.setVerifyAdb(on) } }
        SettingSwitchRow(
            "Stay awake while charging", if (st.stayAwake) "The screen never sleeps when plugged in" else "The screen sleeps as usual",
            st.stayAwake, enabled = canChange && !busy,
        ) { on -> apply { Blue.setStayAwake(on) } }
        val proxy = model.vars["PROXY"].orEmpty().trim().ifBlank { "127.0.0.1:8080" }
        SettingSwitchRow(
            "HTTP proxy for all apps", if (st.proxyActive) "On: ${st.httpProxy}" else "Off. Turning it on uses $proxy",
            st.proxyActive, enabled = canChange && !busy,
        ) { on -> apply { Blue.setHttpProxy(if (on) proxy else null) } }
    }
    Panel {
        ActionRow("Add ADB to the home screen", "Opens Connected devices directly", Icons.Default.AppShortcut) {
            if (!Launch.pinMobileAdbShortcut(ctx)) model.message.value = "This launcher does not support pinned shortcuts."
        }
    }
    KaeruAddonsSection(model)
    if (listenerDialog) ListenerDialog(
        address, debuggingOn = st.adbUsb || st.adbWifi, onDismiss = { listenerDialog = false },
    ) { listenerDialog = false; apply { Blue.setAdbListener(it) } }
}

@Composable
private fun ListenerDialog(address: String?, debuggingOn: Boolean, onDismiss: () -> Unit, onStart: (AdbCore.Listener) -> Unit) {
    var local by remember { mutableStateOf(true) }
    var portText by remember { mutableStateOf(AdbCore.DEFAULT_PORT.toString()) }
    val port = AdbCore.port(portText)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Terminal, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text("Start ADB over TCP", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                ChoiceRow("This phone only", "Only apps and Linux on this phone can reach it", local) { local = true }
                ChoiceRow(
                    "Whole network", "Anyone on the network can reach ${address ?: "this phone"}. Traffic is not encrypted", !local,
                ) { local = false }
                OutlinedTextField(
                    portText, { portText = it.filter(Char::isDigit).take(5) }, singleLine = true, label = { Text("Port") },
                    isError = port == null, supportingText = { if (port == null) Text("Use a port from 1024 to 65535") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                if (debuggingOn) Hint("Debugging restarts, so current ADB connections drop.")
            }
        },
        confirmButton = {
            Button(enabled = port != null, onClick = { port?.let { onStart(AdbCore.Listener(it, local)) } }) {
                Text(if (local) "Start" else "Open to network")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Computers that can debug this phone without asking again. */
@Composable
private fun AuthorizedPanel(model: AppModel, canChange: Boolean, st: Blue.DeviceState, onTimeout: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    var keys by remember { mutableStateOf<Result<List<AdbCore.AuthorizedKey>>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var revoke by remember { mutableStateOf<AdbCore.AuthorizedKey?>(null) }
    var revokeAll by remember { mutableStateOf(false) }

    fun change(action: suspend () -> Root.Result) {
        scope.launch {
            busy = true
            val r = action()
            keys = model.adb.authorizedKeys()
            busy = false
            if (!r.ok) model.message.value = r.err.trim().ifBlank { "Access was not revoked (exit ${r.code})." }
        }
    }

    // Approving a computer happens in a system window over this page, so read the list again after it.
    val front = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(canChange, st.adbUsb, st.adbWifi, front) { if (canChange && front) keys = model.adb.authorizedKeys() }

    val list = keys?.getOrNull()
    Panel(
        "Authorised computers", "They can debug this phone without asking again", icon = Icons.Default.Computer,
        action = if (list.isNullOrEmpty()) null else {
            { TextButton(enabled = !busy, onClick = { revokeAll = true }) { Text("Revoke all") } }
        },
    ) {
        when {
            !canChange -> Hint("Seeing the list needs root or App access.")
            keys == null || busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
            list == null -> Hint(keys?.exceptionOrNull()?.message.orEmpty())
            list.isEmpty() -> Hint("None. A computer appears here after you approve it.")
        }
        for (key in list.orEmpty()) Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, if (key.connected) KaeruTokens.Emerald.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .heightIn(min = TOUCH)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background((if (key.connected) KaeruTokens.Emerald else KaeruTokens.SlateMuted).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Computer, null, tint = if (key.connected) KaeruTokens.Emerald else KaeruTokens.SlateMuted, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(key.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                StatusPill(if (key.connected) "Connected" else "Saved", if (key.connected) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
            }
            TextButton(enabled = !busy, onClick = { revoke = key }) { Text("Revoke") }
        }
        ThinDivider()
        Text("Forget unused computers after", style = MaterialTheme.typography.bodyMedium)
        ChoiceChips(
            AdbCore.TIMEOUTS.map { it.first }.let { if (st.adbTimeoutMs in it) it else it + st.adbTimeoutMs },
            st.adbTimeoutMs, AdbCore::timeoutLabel, enabled = canChange && !busy, onSelect = onTimeout,
        )
    }
    revoke?.let { key ->
        ConfirmDialog(
            "Revoke ${key.name}?", "It has to ask for approval, or pair again, before it can debug this phone.", "Revoke",
            danger = true, onDismiss = { revoke = null },
        ) { change { model.adb.revoke(key.fingerprint) } }
    }
    if (revokeAll) ConfirmDialog(
        "Revoke every computer?", "All of them have to ask for approval again, including any that is connected now.", "Revoke all",
        danger = true, onDismiss = { revokeAll = false },
    ) { change { model.adb.revokeAll() } }
}

// ---------------------------------------------------------------- connected devices

@Composable
fun TargetsScreen(model: AppModel) = PageColumn {
    val adb = model.adb
    val hostStatus = model.status[adb.host.value]
    val anyReady = Chroot.values().any { adb.hostReady(it) }
    var packageMode by remember { mutableStateOf<Transfer?>(null) }
    LaunchedEffect(model.transferRequested.value) {
        if (model.transferRequested.value) {
            model.transferRequested.value = false
            packageMode = Transfer.OTA
        }
    }
    LaunchedEffect(hostStatus, anyReady) {
        adb.settleHost()
        if (adb.hostReady() && adb.devices.value == null) adb.refresh()
    }

    if (model.status.size == Chroot.values().size && !anyReady) {
        Notice(
            "Linux is needed first", "adb runs inside one of the Linux environments. Alpine is the smallest at 4 MB.", Tone.INFO,
            actionLabel = "Install", onAction = { model.go(Page.ENVIRONMENTS) },
        )
        return@PageColumn
    }
    LanAccessNotice("Without it, RyuHeart cannot find or reach phones over Wi-Fi.")
    if (adb.missing.value) Notice(
        "adb is not installed", "${adb.host.value.label} needs the adb package.", Tone.WARN,
        actionLabel = "Install", onAction = { adb.install() },
    )
    DeviceListPanel(model)
    adb.outcome.value?.let { OutcomePanel(it) { adb.outcome.value = null } }
    AddWirelessPanel(model)
    val selected = adb.selected
    if (selected != null) TargetActions(model, selected) { packageMode = it }
    Panel("Run adb in", "Saved keys belong to each environment, so a phone paired in one is unknown to the others.") {
        ChrootChips(adb.host.value) { adb.pickHost(it) }
        OutlinedButton(onClick = {
            model.terminal(
                adb.host.value, "Fastboot info",
                Blue.wrapped(
                    adb.host.value,
                    Blue.Tool(
                        "Fastboot info", "Fastboot devices and slots", "fastboot", "fastboot", "android-tools",
                        "fastboot devices -l && fastboot getvar current-slot 2>&1; fastboot flashing get_unlock_ability 2>&1",
                    ),
                ),
            )
        }) { Text("Check for a fastboot device") }
    }
    packageMode?.let { mode ->
        PackageTransfer(
            adb.target, if (mode == Transfer.OTA) "" else model.vars["APK"].orEmpty(), mode,
            close = { packageMode = null }, execute = { title, cmd -> adb.terminal(title, cmd) },
        )
    }
}

@Composable
private fun DeviceListPanel(model: AppModel) {
    val adb = model.adb
    val busy = adb.busy.value
    val devices = adb.devices.value
    Panel(
        "Connected devices", icon = Icons.Default.Android,
        action = { TextButton(enabled = busy == null, onClick = { adb.refresh() }) { Text(stringResource(R.string.refresh)) } },
    ) {
        if (busy != null) {
            Hint(busy, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (devices != null && devices.isEmpty()) Hint(
            if (model.useProot) "None yet. Add a phone over Wi-Fi below. USB devices need root."
            else "None yet. Attach a phone by USB with debugging on, or add one over Wi-Fi below.",
        )
        for (d in devices.orEmpty()) {
            val linkColor = when (d.link) {
                AdbCore.Link.READY -> KaeruTokens.Emerald
                AdbCore.Link.RECOVERY, AdbCore.Link.SIDELOAD -> KaeruTokens.Cyan
                else -> KaeruTokens.Amber
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(
                        1.dp,
                        if (d.serial == adb.target) linkColor.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(linkColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (d.isNetwork) Icons.Default.Wifi else Icons.Default.Usb, null, tint = linkColor, modifier = Modifier.size(16.dp))
                }
                Column(Modifier.weight(1f)) {
                    ChoiceRow(
                        d.title,
                        d.serial.takeIf { it != d.title }.orEmpty(),
                        selected = d.serial == adb.target,
                    ) { adb.select(d.serial) }
                }
                StatusPill(d.link.label, linkColor)
                if (d.isNetwork) TextButton(enabled = busy == null, onClick = { adb.disconnect(d.serial) }) { Text("Disconnect") }
            }
            if (d.link.hint.isNotEmpty()) Hint(d.link.hint, Modifier.padding(start = 42.dp))
        }
        if (devices != null && adb.target.isNotEmpty() && devices.none { it.serial == adb.target }) {
            Hint("The selected target, ${adb.target}, is not connected.")
        }
    }
}

@Composable
private fun OutcomePanel(o: AdbOutcome, onClose: () -> Unit) = Panel(tone = if (o.ok) Tone.GOOD else Tone.BAD) {
    Notice(o.title, "", if (o.ok) Tone.GOOD else Tone.BAD, actionLabel = "Close", onAction = onClose)
    OutputBox(o.text)
}

@Composable
private fun AddWirelessPanel(model: AppModel) {
    val ctx = LocalContext.current
    val adb = model.adb
    var open by rememberSaveable { mutableStateOf(false) }
    var pairing by rememberSaveable { mutableStateOf(false) }
    var addressText by rememberSaveable { mutableStateOf("") }
    // Not saved: a pairing code works once and should not outlive the screen.
    var codeText by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<AdbDiscovery.Found>>(emptyList()) }
    if (open && LanAccess.granted(ctx)) LaunchedEffect(Unit) { AdbDiscovery.watch(ctx).collect { found = it } }

    val address = AdbCore.parseAddress(addressText, if (pairing) null else AdbCore.DEFAULT_PORT)
    val code = AdbCore.pairingCode(codeText)
    val ready = adb.busy.value == null && address != null && (!pairing || code != null)
    fun submit() {
        val a = address ?: return
        if (!ready) return
        if (pairing) code?.let { adb.pair(a, it); codeText = "" } else adb.connect(a)
    }

    FoldPanel("Add over Wi-Fi", "Connect to an address, or pair with a code", open, { open = !open }, icon = Icons.Default.AddLink) {
        ChoiceChips(listOf(false, true), pairing, { if (it) "Pair with a code" else "Connect" }) { pairing = it }
        Hint(
            if (pairing) "On the other phone, open Developer options, Wireless debugging, then Pair device with pairing code."
            else "Use the address shown on the other phone's Wireless debugging page. Pair first if it is new.",
        )
        OutlinedTextField(
            addressText, { addressText = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(if (pairing) "Pairing address and port" else "Address and port") },
            placeholder = { Text("192.168.1.20:37123") },
            isError = addressText.isNotEmpty() && address == null,
            supportingText = {
                if (addressText.isNotEmpty() && address == null) Text(if (pairing) "Enter an address with its port" else "Enter an address, such as 192.168.1.20:37123")
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = if (pairing) ImeAction.Next else ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
        if (pairing) OutlinedTextField(
            codeText, { codeText = it.filter { c -> c.isDigit() || c == ' ' }.take(7) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Six-digit code") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { submit() }),
        )
        ButtonFlow {
            Button(enabled = ready, onClick = { submit() }) { Text(if (pairing) "Pair" else "Connect") }
            if (!pairing) TextButton(onClick = { addressText = "127.0.0.1:${AdbCore.DEFAULT_PORT}" }) { Text("Use this phone") }
        }
        val others = found.filterNot { it.isThisPhone }
        if (others.isNotEmpty()) {
            ThinDivider()
            Text("Found nearby", style = MaterialTheme.typography.bodyMedium)
            for (f in others) ActionRow(
                f.address.toString(), "${f.kind.label}, ${f.name}", Icons.Default.WifiFind, enabled = adb.busy.value == null,
            ) {
                addressText = f.address.toString()
                pairing = f.kind == AdbDiscovery.Kind.PAIRING
                if (!pairing) adb.connect(f.address)
            }
        } else if (LanAccess.granted(ctx)) Hint("Looking for phones with wireless debugging on this network.")
    }
}

private enum class Restart(val label: String, val detail: String, val args: String) {
    SYSTEM("Android", "A normal restart", "reboot"),
    RECOVERY("Recovery", "", "reboot recovery"),
    SIDELOAD("Sideload", "Recovery, waiting for a package", "reboot sideload"),
    BOOTLOADER("Bootloader", "Fastboot, for flashing partitions", "reboot bootloader"),
    FASTBOOTD("Fastbootd", "Fastboot in userspace, for logical partitions", "reboot fastboot"),
}

@Composable
private fun TargetActions(model: AppModel, d: AdbCore.Device, onTransfer: (Transfer) -> Unit) {
    val adb = model.adb
    val idle = adb.busy.value == null
    val ready = d.link == AdbCore.Link.READY
    val shell = ready || d.link == AdbCore.Link.RECOVERY
    val base = AdbCore.base(d.serial)
    var text by remember { mutableStateOf("") }
    var restart by remember { mutableStateOf(false) }

    Panel(d.title, "Actions for the selected device") {
        ActionRow("Shell", "Opens in the terminal", Icons.Default.Terminal, enabled = shell) { adb.terminal("ADB shell", "$base shell") }
        ActionRow("Take a screenshot", "Saves to Download", Icons.Default.CameraAlt, enabled = ready && idle) {
            adb.quiet(
                "Screenshot",
                "d=/mnt/sdcard/Download; [ -w \"\$d\" ] || d=/mnt/shared; f=\"\$d/adb-\$(date +%Y%m%d-%H%M%S).png\"; " +
                    "$base exec-out screencap -p > \"\$f\" && [ -s \"\$f\" ] && echo \"Saved \$f\" || { rm -f \"\$f\"; echo 'The device returned no image.'; exit 1; }",
            )
        }
        ActionRow("Install an app", "From an APK file", Icons.Default.InstallMobile, enabled = ready) { onTransfer(Transfer.INSTALL) }
        ActionRow("Sideload a ZIP", "For a device waiting in recovery", Icons.Default.SystemUpdate, enabled = shell || d.link == AdbCore.Link.SIDELOAD) {
            onTransfer(Transfer.OTA)
        }
        ActionRow("Read crashes", "Recent crashes and apps that stopped responding", Icons.Default.BugReport, enabled = ready && idle) {
            adb.quiet(
                "Crashes",
                "$base logcat -d -b crash -v time 2>&1 | tail -n 120; echo; echo 'Not responding:'; " +
                    "$base logcat -d -v time 2>/dev/null | grep -E 'ANR in' | tail -n 30; true",
                done = "No crashes logged.",
            )
        }
        val port = model.vars["PROXY"].orEmpty().substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: 8080
        ActionRow("Send its port $port here", "Lets the device use a proxy on this phone", Icons.Default.SwapHoriz, enabled = ready && idle) {
            adb.quiet("Reverse port $port", "$base reverse tcp:$port tcp:$port && $base reverse --list")
        }
        ActionRow("Restart", "Android, recovery or bootloader", Icons.Default.RestartAlt, enabled = shell) { restart = true }
        ThinDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val bad = text.isNotEmpty() && !AdbCore.canType(text)
            OutlinedTextField(
                text, { text = it }, singleLine = true, enabled = ready, modifier = Modifier.weight(1f),
                label = { Text("Type on the device") }, isError = bad,
                supportingText = { Text(if (bad) "Only plain letters, digits and symbols work" else "Goes into the field that has focus there") },
            )
            TextButton(enabled = ready && idle && text.isNotEmpty() && !bad, onClick = {
                adb.quiet("Type text", AdbCore.typeText(d.serial, text), 30, "Sent.")
                text = ""
            }) { Text(stringResource(R.string.send)) }
        }
    }
    if (ready) Panel {
        val preset = model.diagnosticChoice.value
        AdbPicker(preset.first, preset.second, "Run") { name, seconds ->
            model.diagnosticChoice.value = name to seconds
            val command = "$base ${ConsoleChoices.diagnostics.getValue(name)}"
            val script = if (seconds == 0) command else "$command && sleep $seconds && $command && sleep $seconds && $command"
            adb.quiet(name, script)
        }
    }

    if (restart) RestartDialog(d.title, onDismiss = { restart = false }) { choice ->
        restart = false
        adb.quiet("Restart ${d.title}", "$base ${choice.args}", 30, "Restarting. It leaves the list until it is back.")
    }
}

@Composable
private fun RestartDialog(device: String, onDismiss: () -> Unit, onRestart: (Restart) -> Unit) {
    var choice by remember { mutableStateOf(Restart.SYSTEM) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Amber.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.RestartAlt, null, tint = KaeruTokens.Amber, modifier = Modifier.size(20.dp))
            }
        },
        title = { Text("Restart $device into", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                for (r in Restart.values()) ChoiceRow(r.label, r.detail, r == choice) { choice = r }
                Hint("Unsaved work on the device is lost and the connection drops.", Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { Button(onClick = { onRestart(choice) }) { Text("Restart") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------------------------------------------------------- USB

private const val HARDWARE_SCRIPT =
    "echo '##wifi'; ls /sys/class/net 2>/dev/null | grep -E '^(wlan|wlx|ra|ath)' | tr '\\n' ' '; echo; " +
        "echo '##serial'; ls /dev/ttyUSB* /dev/ttyACM* 2>/dev/null | tr '\\n' ' '; echo; " +
        "echo '##gadget'; ls /config/usb_gadget/g1/configs/b.1 2>/dev/null | grep -v '^strings$' | tr '\\n' ' '; echo; " +
        "echo '##hid'; ls /dev/hidg* 2>/dev/null | tr '\\n' ' '; echo"

@Composable
fun UsbScreen(model: AppModel) = PageColumn {
    var facts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick, model.rootOk.value) {
        if (model.rootOk.value != true) return@LaunchedEffect
        val found = mutableMapOf<String, String>()
        var key = ""
        for (line in Root.run(HARDWARE_SCRIPT, 10).out.lines()) {
            if (line.startsWith("##")) key = line.drop(2)
            else if (key.isNotEmpty() && line.isNotBlank()) found[key] = line.trim()
        }
        facts = found
    }
    UsbOtgHostCard(model)
    if (model.rootOk.value == true) Panel(
        "Seen by the kernel", icon = Icons.Default.Usb,
        action = { TextButton(onClick = { tick++ }) { Text(stringResource(R.string.refresh)) } },
    ) {
        KvRow("Wi-Fi", facts["wifi"] ?: "None", if (facts["wifi"] != null) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
        KvRow("Serial", facts["serial"] ?: "None attached", if (facts["serial"] != null) KaeruTokens.Cyan else KaeruTokens.SlateMuted)
        KvRow("Phone acts as", facts["gadget"] ?: "Nothing")
        KvRow("Keyboard mode", if (facts["hid"] != null) "On" else "Off", if (facts["hid"] != null) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
    }
}
