// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.terminal

import org.froggerpro.launcher.core.PortBook
import android.text.format.DateUtils
import android.provider.AlarmClock
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.StatFs
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SessionWipe
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.core.CliTools
import org.froggerpro.launcher.core.Command
import org.froggerpro.launcher.core.CommandParser
import org.froggerpro.launcher.panel.BurnCleanup
import org.froggerpro.launcher.panel.GlyphBridge
import org.froggerpro.launcher.settings.NotesStore
import org.froggerpro.launcher.settings.Prefs
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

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
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return
        TerminalSession.log.removeAll { it.kind == LineKind.BURN } // a burn tile lives only until the next command
        TerminalSession.recordHistory(trimmed)
        TerminalSession.append(LogLine("$ $trimmed", LineKind.INPUT))
        run(CommandParser(aliases.all()).parse(trimmed, KaeruLauncherHost.apps.apps()))
    }

    fun run(cmd: Command) {
        when (cmd) {
            is Command.Launch ->
                if (KaeruLauncherHost.apps.launch(cmd.app.key)) {
                    Prefs.recordLaunch(ctx, cmd.app.key)
                    close()
                } else {
                    err("can't launch ${cmd.app.label}")
                }
            is Command.Bridge ->
                if (bridge.send(cmd.action)) emit("→ ryu ${cmd.action}") else err("RyuHeart bridge unavailable")
            Command.ShowBurnButton -> TerminalSession.append(LogLine("hold to erase Android and Linux", LineKind.BURN))
            is Command.AliasSet -> {
                aliases.set(cmd.name, cmd.target)
                emit("${cmd.name} = ${cmd.target}")
            }
            is Command.AliasRemove ->
                if (aliases.remove(cmd.name)) emit("removed ${cmd.name}") else err("no alias ${cmd.name}")
            Command.AliasList -> {
                val sorted = aliases.all().toSortedMap()
                if (sorted.isEmpty()) emit("no aliases")
                else emitLines(sorted.entries.map { (k, v) -> "$k = $v" })
            }
            is Command.Settings -> settings(cmd.panel)
            Command.Torch -> torch()
            Command.Clear -> TerminalSession.clear()
            Command.Help -> emitLines(CommandParser.HELP_LINES)
            Command.Status -> scope.launch {
                val rows = bridge.status().toRows()
                if (rows.isEmpty()) err("status unavailable")
                else emitLines(rows.map { (k, v) -> "$k  $v" })
            }
            is Command.Calc -> CliTools.calc(cmd.expr)
                .onSuccess { emit(it.format()) }
                .onFailure { err("calc: ${it.message ?: "invalid expression"}") }
            is Command.Encode -> runEncode(cmd)
            is Command.Hash -> {
                val h = if (cmd.algo == "sha256") CliTools.sha256(cmd.text) else CliTools.md5(cmd.text)
                emit(h)
            }
            Command.Uuid -> emit(CliTools.uuid())
            is Command.Pass -> emit(CliTools.password(cmd.length))
            is Command.Defang -> emit(CliTools.defang(cmd.text))
            is Command.Refang -> emit(CliTools.refang(cmd.text))
            is Command.Cidr -> CliTools.cidr(cmd.spec)
                .onSuccess { emitLines(it.formatLines()) }
                .onFailure { err("cidr: ${it.message ?: "invalid CIDR"}") }
            is Command.Clip -> runClip(cmd.action)
            is Command.Glyph -> {
                if (GlyphBridge.send(ctx, cmd.cue)) emit("glyph → ${cmd.cue}")
                else err("KaeruGlyph unavailable")
            }
            is Command.Note -> runNote(cmd)
            is Command.Timer -> timer(cmd.seconds)
            is Command.Port -> emit(PortBook.describe(cmd.number))
            Command.Sys -> scope.launch {
                val lines = withContext(Dispatchers.IO) { collectSysSummary() }
                emitLines(lines)
            }
            is Command.AppInfo -> runAppInfo(cmd)
            is Command.AppSearch -> runAppSearch(cmd)
            is Command.Unknown -> err("unknown: ${cmd.text}  (try help)")
        }
    }

    /** Hold-to-burn fired from a "burn" line: RyuHeart wipe + notes + clipboard + glyph + launcher traces, then close. */
    fun burn() {
        TerminalSession.log.removeAll { it.kind == LineKind.BURN }
        val sent = bridge.sendBurn()
        BurnCleanup.wipeLocalTraces(ctx)
        if (!sent) err("local traces burned (RyuHeart bridge unavailable)")
        close()
    }

    private fun runEncode(cmd: Command.Encode) {
        when (cmd.codec) {
            "b64" -> if (cmd.mode == "enc") emit(CliTools.base64Encode(cmd.text))
            else CliTools.base64Decode(cmd.text).onSuccess(::emit).onFailure { err("b64: ${it.message}") }
            "url" -> if (cmd.mode == "enc") emit(CliTools.urlEncode(cmd.text))
            else CliTools.urlDecode(cmd.text).onSuccess(::emit).onFailure { err("url: ${it.message}") }
            "hex" -> if (cmd.mode == "enc") emit(CliTools.hexEncode(cmd.text))
            else CliTools.hexDecode(cmd.text).onSuccess(::emit).onFailure { err("hex: ${it.message}") }
            else -> err("unsupported codec ${cmd.codec}")
        }
    }

    /** Hands the timer to the clock app, which rings even when the launcher is closed. */
    private fun timer(seconds: Int) {
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Kaeru terminal")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }
            .onSuccess { emit("timer sent to the clock: " + DateUtils.formatElapsedTime(seconds.toLong())) }
            .onFailure { err("no clock app took the timer") }
    }

    private fun runClip(action: String) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
            ?: return err("clipboard unavailable")
        when (action) {
            "clear" -> {
                runCatching { cm.clearPrimaryClip() }
                    .onSuccess { emit("clipboard cleared") }
                    .onFailure { err("could not clear clipboard") }
            }
            "copy" -> {
                val payload = TerminalSession.lastOutput
                if (payload.isEmpty()) {
                    err("nothing to copy")
                } else {
                    if (runCatching { copySensitive(cm, payload) }.isSuccess) {
                        out("copied ${payload.length} chars to clipboard")
                    } else {
                        err("could not copy to clipboard")
                    }
                }
            }
            else -> {
                val clip = cm.primaryClip
                if (clip == null || clip.itemCount == 0) {
                    emit("clipboard empty")
                } else {
                    val text = clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty()
                    if (text.isEmpty()) emit("clipboard empty")
                    else {
                        val preview = if (text.length > 240) text.take(240) + "… (${text.length} chars)" else text
                        emit(preview)
                    }
                }
            }
        }
    }

    private fun runNote(cmd: Command.Note) {
        when (cmd.action) {
            "clear" -> {
                NotesStore.clear(ctx)
                emit("notes cleared")
            }
            "add" -> {
                val all = NotesStore.add(ctx, cmd.text)
                emit("saved note #${all.size}: ${cmd.text}")
            }
            else -> {
                val all = NotesStore.load(ctx)
                if (all.isEmpty()) emit("no notes  (add with: note <text>)")
                else emitLines(all.mapIndexed { i, n -> "${i + 1}. $n" })
            }
        }
    }

    private fun runAppInfo(cmd: Command.AppInfo) {
        val app = cmd.app ?: return err("no app matching '${cmd.query}'")
        val pkg = ComponentName.unflattenFromString(app.key)?.packageName ?: app.key.substringBefore('/')
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onSuccess {
            emit("info → ${app.label} ($pkg)")
            close()
        }.onFailure {
            err("can't open app info for ${app.label}")
        }
    }

    private fun runAppSearch(cmd: Command.AppSearch) {
        if (cmd.matches.isEmpty()) {
            err("no apps matching '${cmd.query}'")
            return
        }
        val lines = cmd.matches.map { app ->
            val pkg = ComponentName.unflattenFromString(app.key)?.packageName ?: app.key.substringBefore('/')
            "${app.label}  [$pkg]"
        }
        emitLines(lines)
    }

    private fun collectSysSummary(): List<String> {
        val out = ArrayList<String>(4)
        // Battery
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val battIntent = runCatching { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val status = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val battStr = if (pct != null) "$pct% (${if (charging) "charging" else "discharging"})" else "unknown"
        out += "battery  $battStr"

        // RAM
        val am = ctx.getSystemService(ActivityManager::class.java)
        if (am != null) {
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            out += "ram      ${formatBytes(mi.availMem)} free / ${formatBytes(mi.totalMem)} total"
        }

        // Internal storage
        runCatching {
            val sf = StatFs(Environment.getDataDirectory().path)
            out += "storage  ${formatBytes(sf.availableBytes)} free / ${formatBytes(sf.totalBytes)} total"
        }

        // Local interfaces & VPN (pure local kernel inspection, zero network I/O)
        val ips = ArrayList<String>()
        var vpnIf: String? = null
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.orEmpty()
                if (name.startsWith("tun") || name.startsWith("wg") || name.startsWith("ppp")) {
                    vpnIf = name
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        ips += "$name:${addr.hostAddress}"
                    }
                }
            }
        }
        val ipStr = if (ips.isEmpty()) "offline" else ips.joinToString(", ")
        val vpnStr = if (vpnIf != null) "up ($vpnIf)" else "off"
        out += "net      $ipStr  ·  vpn $vpnStr"
        return out
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format(Locale.US, "%.1f GB", gb)
        else String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024.0))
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
        val id = runCatching {
            cm?.cameraIdList?.firstOrNull {
                runCatching { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                    .getOrDefault(false)
            }
        }.getOrNull() ?: return err("no flashlight")
        if (watching.compareAndSet(false, true)) {
            runCatching {
                cm!!.registerTorchCallback(object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { torch[cameraId] = enabled }
                }, Handler(Looper.getMainLooper()))
            }.onFailure { watching.set(false) }
        }
        val on = !(torch[id] ?: false)
        runCatching { cm!!.setTorchMode(id, on) }
            .onSuccess { torch[id] = on; emit("torch ${if (on) "on" else "off"}") }
            .onFailure { err("torch unavailable") }
    }

    private fun emit(s: String) {
        TerminalSession.lastOutput = s
        out(s)
    }

    private fun emitLines(lines: List<String>) {
        TerminalSession.lastOutput = lines.joinToString("\n")
        for (l in lines) out(l)
    }

    private fun out(s: String) = TerminalSession.append(LogLine(s))
    private fun err(s: String) = TerminalSession.append(LogLine(s, LineKind.ERROR))

    private fun copySensitive(cm: ClipboardManager, text: String) {
        val clip = ClipData.newPlainText("Kaeru CLI", text)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        cm.setPrimaryClip(clip)
    }

    private companion object {
        /** Torch state per camera id, kept current by a callback registered once per process. */
        val torch = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        val watching = AtomicBoolean(false)
    }
}
