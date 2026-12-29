// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The Takeover page: what RyuHeart runs on this phone, with a switch for each part.
package org.froggerpro.ryuheart

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

enum class TakeoverPart { TOOLS, MONITOR, BOOT, USB, MODE }

/** SWITCH can be changed here, OPEN leads to where it is changed, NONE only shows the state. */
enum class TakeoverControl { NONE, SWITCH, OPEN }

data class TakeoverRow(
    val part: TakeoverPart,
    val title: String,
    val detail: String,
    val on: Boolean,
    val control: TakeoverControl,
)

object Takeover {
    /** One line for the button on the home screen. */
    fun summary(s: RootTakeoverStatus): String {
        val monitor = if (s.idsRunning) "monitor on" else "monitor off"
        return when {
            !s.rootAvailable -> "Needs root"
            s.isKaeruRom -> "Built in, $monitor"
            s.takeoverEnabled -> "On, $monitor"
            else -> "Off"
        }
    }

    /** The parts of Takeover on this phone. Empty without root: none of them can work then. */
    fun rows(s: RootTakeoverStatus, mode: OsModeStatus): List<TakeoverRow> {
        if (!s.rootAvailable) return emptyList()
        val ready = s.isKaeruRom || s.takeoverEnabled
        val first = "Turn on the security tools first."
        fun control(ok: Boolean, kind: TakeoverControl) = if (ok) kind else TakeoverControl.NONE

        val tools = TakeoverRow(
            TakeoverPart.TOOLS, "Security tools",
            when {
                s.isKaeruRom -> "Part of Ryū KaeruOS: security modes, vaults and hidden profiles."
                s.takeoverEnabled -> "Installed on this phone, using ${s.rootManager}."
                else -> "Installs the security modes, vaults and hidden profiles on this phone, using ${s.rootManager}."
            },
            on = ready, control = control(!s.isKaeruRom, TakeoverControl.SWITCH),
        )
        val alerts = mode.intrusionEvents.size
        val monitor = TakeoverRow(
            TakeoverPart.MONITOR, "Security monitor",
            when {
                !ready -> first
                !s.idsRunning -> "Off. Nothing warns you about tampering or open debugging."
                else -> "Watches for tampering and open debugging. " + when (alerts) {
                    0 -> "No alerts since the last restart."
                    1 -> "1 alert since the last restart."
                    else -> "$alerts alerts since the last restart."
                }
            },
            on = ready && s.idsRunning, control = control(ready, TakeoverControl.SWITCH),
        )
        val boot = TakeoverRow(
            TakeoverPart.BOOT, "Start with the phone",
            when {
                !s.bootModuleSupported -> "${s.rootManager} has no modules folder here, so Takeover stops when the phone restarts."
                !ready -> first
                s.bootModuleInstalled -> "The monitor and your security mode come back after a restart."
                else -> "Off. The monitor stops when the phone restarts."
            },
            on = ready && s.bootModuleInstalled, control = control(ready && s.bootModuleSupported, TakeoverControl.SWITCH),
        )
        val strict = mode.mode == OsMode.HARDENED || mode.mode == OsMode.DARK
        val usb = TakeoverRow(
            TakeoverPart.USB, "USB adapter drivers",
            when {
                mode.usbAutoloadActive -> "Drivers load when you plug in a Wi-Fi, Bluetooth, serial or Ethernet adapter."
                !mode.available -> "Unknown. The security tools did not answer."
                strict -> "Off in ${mode.mode.label} mode. Leave that mode to use adapters."
                else -> "Off. Plugged-in adapters stay without a driver."
            },
            on = mode.usbAutoloadActive,
            control = control(mode.usbAutoloadActive || (mode.available && !strict), TakeoverControl.SWITCH),
        )
        val posture = TakeoverRow(
            TakeoverPart.MODE, "Security mode",
            when {
                !ready -> first
                !mode.available -> "Unknown. The security tools did not answer."
                else -> "${mode.mode.label}: ${mode.mode.blurb}"
            },
            on = ready && mode.available, control = control(ready, TakeoverControl.OPEN),
        )
        return if (s.isKaeruRom) listOf(tools, monitor, usb, posture) else listOf(tools, monitor, boot, posture)
    }
}

/** The button on the home screen. */
@Composable
internal fun TakeoverPanel(model: AppModel) {
    var status by remember { mutableStateOf<RootTakeoverStatus?>(null) }
    LaunchedEffect(model.rootOk.value) { status = RootTakeover.probe() }
    Panel {
        ActionRow("Takeover", status?.let(Takeover::summary) ?: "Checking", Icons.Default.AdminPanelSettings, leads = true) {
            model.go(Page.TAKEOVER)
        }
    }
}

@Composable
fun TakeoverScreen(model: AppModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<RootTakeoverStatus?>(null) }
    var mode by remember { mutableStateOf(model.osModeStatus.value) }
    var busy by remember { mutableStateOf(false) }
    // The switch waiting for a yes, and what it should become.
    var ask by remember { mutableStateOf<Pair<TakeoverPart, Boolean>?>(null) }

    suspend fun load() {
        val s = RootTakeover.probe()
        if (s.isKaeruRom || s.takeoverEnabled) {
            mode = KaeruMode.readStatus()
            model.osModeStatus.value = mode
        }
        status = s
    }

    fun change(part: TakeoverPart, on: Boolean) {
        busy = true
        // In the model's scope, so leaving the page does not stop a change half way.
        model.background {
            val r = when (part) {
                TakeoverPart.TOOLS -> if (on) RootTakeover.enable(ctx.applicationContext, installBootModule = false) else RootTakeover.disable()
                TakeoverPart.MONITOR -> RootTakeover.setMonitor(on)
                TakeoverPart.BOOT -> RootTakeover.setBootModule(on)
                TakeoverPart.USB -> KaeruMode.usbAutoloadSet(if (on) "auto" else "off")
                TakeoverPart.MODE -> Root.Result(0, "", "")
            }
            if (!r.ok) model.message.value = (r.err + "\n" + r.out).trim().ifBlank { "That did not work (code ${r.code})." }
            load()
            busy = false
        }
    }

    LaunchedEffect(Unit) { load() }

    PageColumn {
        val s = status
        when {
            s == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            !s.rootAvailable -> {
                Notice(
                    "Takeover needs root",
                    "Allow RyuHeart in KernelSU, Magisk or APatch, then check again.",
                    Tone.INFO, actionLabel = "Check again",
                ) { status = null; scope.launch { load() } }
                Panel(title = "What works without root") {
                    Hint("Linux environments, Recon and the role boards. The security monitor, security modes, vaults and Wi-Fi monitor mode do not.")
                    TextButton(onClick = { model.go(Page.ENVIRONMENTS) }) { Text("Open environments") }
                }
            }
            else -> {
                Panel(
                    title = "Takeover",
                    subtitle = if (s.isKaeruRom) "Everything here is part of this phone's system." else "Uses this phone's root to add RyuHeart's security tools.",
                    icon = Icons.Default.AdminPanelSettings,
                ) {
                    for ((i, row) in Takeover.rows(s, mode).withIndex()) {
                        if (i > 0) ThinDivider()
                        if (row.control == TakeoverControl.OPEN) {
                            ActionRow(row.title, row.detail, leads = true, enabled = !busy) { model.go(Page.HOME) }
                        } else {
                            SettingSwitchRow(row.title, row.detail, row.on, enabled = !busy && row.control == TakeoverControl.SWITCH) { on ->
                                if (needsYes(row.part, on)) ask = row.part to on else change(row.part, on)
                            }
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }

    ask?.let { (part, on) ->
        val rom = status?.isKaeruRom == true
        val (title, text, yes) = when {
            part == TakeoverPart.TOOLS && on -> Triple(
                "Turn on Takeover?",
                "RyuHeart puts its security tools in /data/local/kaeru and starts the security monitor. " +
                    "It changes no system files. You can turn it off again here.",
                "Turn on",
            )
            part == TakeoverPart.TOOLS -> Triple(
                "Turn off Takeover?",
                "The phone goes back to Ops mode, the monitor stops and nothing starts with the phone any more. " +
                    "Your Linux environments and vaults stay.",
                "Turn off",
            )
            else -> Triple(
                "Turn off the security monitor?",
                "You get no warnings, and firewall rules or SELinux are not restored if something removes them." +
                    if (rom) " It starts again when the phone restarts." else "",
                "Turn off",
            )
        }
        ConfirmDialog(title, text, yes, danger = !on, onDismiss = { ask = null }) { ask = null; change(part, on) }
    }
}

private fun needsYes(part: TakeoverPart, on: Boolean) =
    part == TakeoverPart.TOOLS || (part == TakeoverPart.MONITOR && !on)
