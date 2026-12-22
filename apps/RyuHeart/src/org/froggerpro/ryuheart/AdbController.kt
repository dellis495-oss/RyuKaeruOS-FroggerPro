// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.ryuheart

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What the last ADB action reported, shown in place instead of opening a terminal tab for it. */
data class AdbOutcome(val title: String, val text: String, val ok: Boolean)

/**
 * ADB from this phone to other devices. adb runs inside a Linux environment. Short commands run
 * quietly and report on the page; interactive or long ones open a terminal tab.
 *
 * Nothing here is added to Recent: pairing codes and typed text are not worth keeping.
 */
class AdbController(private val model: AppModel) {
    private val ctx: Context get() = model.appCtx

    /** The Linux environment that provides adb. */
    val host = mutableStateOf(Chroot.KALI)
    private var hostPicked = false

    /** Null until the first successful listing. */
    val devices = mutableStateOf<List<AdbCore.Device>?>(null)
    val busy = mutableStateOf<String?>(null)
    val outcome = mutableStateOf<AdbOutcome?>(null)
    /** adb is not installed in [host]. */
    val missing = mutableStateOf(false)
    private var job: Job? = null
    /** Rootless Linux ends its adb server after every command, so these are connected again each time. */
    private val network = linkedSetOf<String>()

    val target: String get() = model.vars["ADB_TARGET"].orEmpty().trim()
    val selected: AdbCore.Device? get() = devices.value?.firstOrNull { it.serial == target }

    /** The first usable environment, until the user picks one. */
    fun settleHost() {
        if (hostPicked || hostReady(host.value)) return
        Chroot.values().firstOrNull { hostReady(it) }?.let { host.value = it }
    }

    fun hostReady(c: Chroot = host.value): Boolean = model.status[c]?.let { it.exists && it.error == null } == true

    fun pickHost(c: Chroot) {
        if (c == host.value) return
        hostPicked = true
        host.value = c
        devices.value = null
        missing.value = false
        outcome.value = null
        refresh()
    }

    fun select(serial: String) {
        model.setVar("ADB_TARGET", serial)
        outcome.value = null
    }

    fun reset() {
        job?.cancel()
        job = null
        network.clear()
        devices.value = null
        outcome.value = null
        busy.value = null
    }

    private suspend fun exec(command: String, timeoutSec: Long): Root.Result {
        val c = host.value
        val guarded = "command -v adb >/dev/null 2>&1 || { echo KAERU_NO_ADB; exit 127; }; "
        val r = if (model.useProot) {
            // PRoot waits for every child, so a server left running would block it. A private port
            // keeps this one apart from a server that a terminal tab may be using.
            val reconnect = network.joinToString("") { "adb connect ${Root.q(it)} >/dev/null 2>&1; " }
            ProotRuntime.runInProot(
                ctx, c,
                guarded + "export ANDROID_ADB_SERVER_PORT=5038; $reconnect( $command ); rc=\$?; " +
                    "adb kill-server >/dev/null 2>&1; exit \$rc",
                timeoutSec,
            )
        } else {
            val dir = model.toolsDir.value ?: return Root.Result(127, "", "Linux tools were not found. Is root granted to RyuHeart?")
            Root.run(ChrootTools.enter(dir, c, guarded + command), timeoutSec)
        }
        missing.value = "KAERU_NO_ADB" in r.out
        return r
    }

    private fun work(label: String, block: suspend () -> Unit) {
        if (busy.value != null) return
        if (!hostReady()) {
            outcome.value = AdbOutcome(label, "${host.value.label} is not installed yet. Install it under Linux first.", false)
            return
        }
        busy.value = label
        job = model.viewModelScope.launch {
            try {
                block()
            } finally {
                busy.value = null
            }
        }
    }

    private fun report(title: String, r: Root.Result, ok: Boolean = r.ok, done: String = "Done.") {
        if (missing.value) {
            outcome.value = null
            return
        }
        val text = AdbCore.clean(listOf(r.out, r.err).filter { it.isNotBlank() }.joinToString("\n"))
        outcome.value = AdbOutcome(title, text.ifBlank { if (ok) done else "Failed (exit ${r.code})." }.take(20_000), ok)
    }

    private suspend fun list(): Root.Result {
        val r = exec("adb devices -l", 30)
        if (r.ok) {
            val found = AdbCore.parseDevices(r.out)
            devices.value = found
            // One usable device and no choice made yet: it is the obvious target.
            if (target.isEmpty()) found.singleOrNull { it.link == AdbCore.Link.READY }?.let { model.setVar("ADB_TARGET", it.serial) }
        }
        return r
    }

    fun refresh() = work("Looking for devices") {
        val r = list()
        if (!r.ok) report("Could not list devices", r)
    }

    fun connect(address: AdbCore.Address) = work("Connecting to $address") {
        val r = exec("adb connect ${Root.q(address.toString())}", 30)
        val ok = AdbCore.connected(r.out)
        if (ok) {
            network += address.toString()
            model.setVar("ADB_TARGET", address.toString())
        }
        if (!missing.value) list()
        report(if (ok) "Connected to $address" else "Could not connect to $address", r, ok)
    }

    fun pair(address: AdbCore.Address, code: String) = work("Pairing with $address") {
        val r = exec("adb pair ${Root.q(address.toString())} ${Root.q(code)}", 45)
        val ok = AdbCore.paired(r.out)
        if (!missing.value) list()
        report(
            if (ok) "Paired with $address" else "Pairing failed",
            if (ok) r.copy(out = r.out.trim() + "\nNow connect to the address on the Wireless debugging page. Its port differs from the pairing port.") else r,
            ok,
        )
    }

    fun disconnect(serial: String) = work("Disconnecting $serial") {
        network -= serial
        val r = exec("adb disconnect ${Root.q(serial)}", 20)
        if (target == serial) model.setVar("ADB_TARGET", "")
        list()
        report("Disconnected $serial", r)
    }

    /** Runs [command] quietly and shows what it prints. */
    fun quiet(title: String, command: String, timeoutSec: Long = 60, done: String = "Done.") = work(title) {
        report(title, exec(command, timeoutSec), done = done)
    }

    /** Runs [command] in a terminal tab. */
    fun terminal(title: String, command: String) {
        val reconnect = if (model.useProot && target in network) "adb connect ${Root.q(target)}; " else ""
        val tool = Blue.Tool(title, title, "adb", "adb", "android-tools", reconnect + command)
        model.terminal(host.value, title, Blue.wrapped(host.value, tool))
    }

    fun install() = terminal("Install adb", "adb version")

    // ---------------------------------------------------------------- this phone

    /** Computers allowed to debug this phone. Failure carries a message meant for the user. */
    suspend fun authorizedKeys(): Result<List<AdbCore.AuthorizedKey>> {
        val r = keyTool("list")
        val keys = AdbCore.parseKeys(r.out)
        return if (keys != null) Result.success(keys) else Result.failure(IllegalStateException(reason(r)))
    }

    suspend fun revoke(fingerprint: String): Root.Result = keyTool("revoke", fingerprint)
    suspend fun revokeAll(): Root.Result = keyTool("revoke-all")

    private fun reason(r: Root.Result) =
        r.err.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: "Android did not return the list (exit ${r.code})."

    private suspend fun keyTool(vararg args: String): Root.Result {
        val apk = ctx.applicationInfo.sourceDir
        val call = "CLASSPATH=${Root.q(apk)} app_process /system/bin ${AdbKeysMain::class.java.name} " +
            args.joinToString(" ") { Root.q(it) }
        // Same rule as Root.findTool: a release-hardened ROM never runs anything from /data as root.
        val guard = if (apk.startsWith("/data/") && Root.isRootCached()) {
            "[ \"\$(getprop ro.kaeru.release_hardened)\" = 1 ] && " +
                "{ echo 'This ROM only runs its built-in RyuHeart for this. Use Developer options instead.' >&2; exit 126; }; "
        } else ""
        return Root.runHost(guard + call, 20)
    }
}
