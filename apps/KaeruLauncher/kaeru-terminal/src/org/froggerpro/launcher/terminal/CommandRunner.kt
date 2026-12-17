// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.core.Command
import org.froggerpro.launcher.core.CommandParser

/** Executes parsed terminal commands and writes their output to [TerminalSession]. */
class CommandRunner(
    context: Context,
    private val aliases: AliasStore,
    private val scope: CoroutineScope,
    private val close: () -> Unit,
) {
    private val ctx = context.applicationContext
    private val bridge = RyuBridge(ctx)

    fun submit(line: String) {
        if (line.isBlank()) return
        TerminalSession.log.removeAll { it.kind == LineKind.BURN } // a burn tile lives only until the next command
        TerminalSession.append(LogLine("$ $line", LineKind.INPUT))
        run(CommandParser(aliases.all()).parse(line, KaeruLauncherHost.apps.apps()))
    }

    fun run(cmd: Command) {
        when (cmd) {
            is Command.Launch ->
                if (KaeruLauncherHost.apps.launch(cmd.app.key)) { org.froggerpro.launcher.settings.Prefs.recordLaunch(ctx, cmd.app.key); close() } else err("can't launch ${cmd.app.label}")
            is Command.Bridge ->
                if (bridge.send(cmd.action)) out("→ ryu ${cmd.action}") else err("RyuHeart bridge unavailable")
            Command.ShowBurnButton -> TerminalSession.append(LogLine("hold to burn", LineKind.BURN))
            is Command.AliasSet -> { aliases.set(cmd.name, cmd.target); out("${cmd.name} = ${cmd.target}") }
            is Command.AliasRemove -> if (aliases.remove(cmd.name)) out("removed ${cmd.name}") else err("no alias ${cmd.name}")
            Command.AliasList -> aliases.all().toSortedMap().ifEmpty { null }
                ?.forEach { (k, v) -> out("$k = $v") } ?: out("no aliases")
            is Command.Settings -> settings(cmd.panel)
            Command.Torch -> torch()
            Command.Clear -> TerminalSession.clear()
            Command.Help -> CommandParser.HELP_LINES.forEach { out(it) }
            Command.Status -> scope.launch {
                val rows = bridge.status().toRows()
                if (rows.isEmpty()) err("status unavailable") else rows.forEach { (k, v) -> out("$k  $v") }
            }
            is Command.Unknown -> err("unknown: ${cmd.text}  (try help)")
        }
    }

    /** Hold-to-burn fired from a "burn" line: RyuHeart wipe + launcher traces, then close. */
    fun burn() {
        TerminalSession.log.removeAll { it.kind == LineKind.BURN }
        val sent = bridge.sendBurn()
        org.froggerpro.launcher.api.SessionWipe.wipe()
        if (!sent) err("burn failed: RyuHeart bridge unavailable")
        close()
    }

    private fun settings(panel: String) {
        val action = when (panel) {
            "wifi" -> Settings.Panel.ACTION_WIFI
            "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onSuccess { close() }.onFailure { err("can't open $panel") }
    }

    private fun torch() {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm?.cameraIdList?.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return err("no flashlight")
        if (!watching) {
            watching = true
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { torch[cameraId] = enabled }
            }, null)
        }
        val on = !(torch[id] ?: false)
        runCatching { cm.setTorchMode(id, on) }
            .onSuccess { torch[id] = on; out("torch ${if (on) "on" else "off"}") }
            .onFailure { err("torch unavailable") }
    }

    private fun out(s: String) = TerminalSession.append(LogLine(s))
    private fun err(s: String) = TerminalSession.append(LogLine(s, LineKind.ERROR))

    private companion object {
        /** Torch state per camera id, kept current by a callback registered once per process. */
        val torch = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        @Volatile var watching = false
    }
}
