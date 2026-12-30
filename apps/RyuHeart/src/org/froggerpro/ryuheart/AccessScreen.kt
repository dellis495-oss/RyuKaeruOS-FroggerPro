// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The App access page, and the question shown when another app asks for access.
package org.froggerpro.ryuheart

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.copyText

internal fun appLabel(ctx: Context, pkg: String): String = runCatching {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

private fun openWirelessDebugging(ctx: Context): Boolean = runCatching {
    ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}.isSuccess

@Composable
fun AccessScreen(model: AppModel) = PageColumn {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rev = ShizukuBridge.revision.value
    val root = model.rootOk.value == true
    var st by remember { mutableStateOf(ShizukuBridge.cachedStatus(ctx)) }
    var apps by remember { mutableStateOf<List<AccessApp>>(emptyList()) }
    var tick by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var boot by remember { mutableStateOf(PhoneAccess.startsAtBoot(ctx)) }
    var shell by remember { mutableStateOf(false) }
    var allow by remember { mutableStateOf<AccessApp?>(null) }
    LaunchedEffect(rev, tick) {
        st = ShizukuBridge.statusAsync(ctx)
        apps = if (ShizukuBridge.isOwn()) PhoneAccess.apps().sortedBy { appLabel(ctx, it.pkg).lowercase() } else emptyList()
    }
    val own = ShizukuBridge.isOwn()
    val ready = st.state == ShizukuState.READY
    val progress = PhoneAccess.progress.value

    var afterPermission by remember { mutableStateOf<String?>(null) }
    fun begin(action: String) {
        AccessSetupService.run(ctx, action)
        if (action == AccessSetupService.PAIR && !openWirelessDebugging(ctx)) {
            model.message.value = "Turn on Developer options first: open About phone and tap Build number seven times."
        }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        val action = afterPermission
        afterPermission = null
        if (action != null) {
            if (got.values.all { it }) begin(action)
            else model.message.value = "Pairing needs notifications, where you type the code, and on Android 17 the local network, where Android announces Wireless debugging."
        }
    }
    fun request(action: String) {
        val missing = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (!LanAccess.granted(ctx)) add(LanAccess.PERMISSION)
        }.filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) begin(action) else {
            afterPermission = action
            permissions.launch(missing.toTypedArray())
        }
    }

    Panel(
        "App access",
        "Commands with ADB rights, for RyuHeart and the apps you allow",
        icon = Icons.Default.AdminPanelSettings,
        tone = if (ready) Tone.GOOD else Tone.INFO,
        action = { StatusPill(if (ready) "On" else "Off", if (ready) KaeruTokens.Emerald else KaeruTokens.SlateMuted) },
    ) {
        Hint(
            when {
                own -> "Built into RyuHeart. Apps made for Shizuku work with it. No root is handed out."
                ready -> "Running through the separate Shizuku app. Turn on RyuHeart's own to no longer need it."
                else -> "Does Shizuku's job without another app. It stays on until you turn it off or restart the phone."
            },
        )
        progress?.let {
            Text(it)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (progress == null) PhoneAccess.problem.value?.let { Notice("Access did not start", it, Tone.WARN) }
        ButtonFlow {
            if (own) {
                Button(onClick = { Sessions.openAdb(); model.go(Page.TERMINAL) }) { Text(stringResource(R.string.adb_shell)) }
                OutlinedButton(onClick = { shell = true }) { Text("Run a command") }
                OutlinedButton(enabled = !busy, onClick = {
                    scope.launch { busy = true; PhoneAccess.stop(); busy = false }
                }) { Text("Turn off") }
            } else if (root) {
                Button(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        PhoneAccess.problem.value = null
                        val r = PhoneAccess.startWithRoot(ctx)
                        if (!PhoneAccess.awaitRunning()) {
                            PhoneAccess.problem.value = (r.out + "\n" + r.err).trim().takeLast(300).ifBlank { "The phone gave no reason." }
                        }
                        busy = false
                    }
                }) { Text("Turn on") }
            } else if (PhoneAccess.wirelessSupported) {
                if (BuiltInAdb.paired(ctx)) {
                    Button(enabled = progress == null, onClick = { request(AccessSetupService.START) }) { Text("Turn on") }
                    TextButton(enabled = progress == null, onClick = { request(AccessSetupService.PAIR) }) { Text("Pair again") }
                } else {
                    Button(enabled = progress == null, onClick = { request(AccessSetupService.PAIR) }) { Text("Pair and turn on") }
                }
            }
        }
        if (!own && !root && PhoneAccess.wirelessSupported) Hint(
            if (BuiltInAdb.paired(ctx)) "Wireless debugging must be on, in Developer options. You can turn it off again afterwards."
            else "Needs Wi-Fi. Android opens Developer options: turn on Wireless debugging, tap its name, then \"Pair device with pairing code\". " +
                "Pull down the notifications and type the code into RyuHeart's.",
        )
    }

    if (own) {
        Panel("After a restart", icon = Icons.Default.AdminPanelSettings) {
            SettingSwitchRow(
                "Turn on by itself",
                if (root) "Uses root."
                else "Waits for Wi-Fi and switches Wireless debugging on for a moment. RyuHeart gets the permission to change secure settings for this.",
                boot, enabled = !busy && (root || BuiltInAdb.paired(ctx)),
            ) { on ->
                scope.launch {
                    busy = true
                    if (PhoneAccess.setStartsAtBoot(ctx, on, root)) boot = on
                    else model.message.value = "Android did not give RyuHeart the permission, so this stays off."
                    busy = false
                }
            }
        }
        Panel(
            "Apps", "An allowed app can do what a computer with ADB can: install apps, change settings, read logs.",
            icon = Icons.Default.Apps, action = { TextButton(onClick = { tick++ }) { Text("Refresh") } },
        ) {
            if (apps.isEmpty()) Hint("No installed app asks for this kind of access. Apps made for Shizuku show up here.")
            for (a in apps) SettingSwitchRow(
                appLabel(ctx, a.pkg),
                when (a.state) {
                    AccessApp.State.ALLOWED -> "Allowed"
                    AccessApp.State.THIS_TIME -> "Allowed until it closes"
                    AccessApp.State.DENIED -> "Not allowed"
                    AccessApp.State.NOT_ASKED -> "Has not asked yet"
                },
                a.state == AccessApp.State.ALLOWED || a.state == AccessApp.State.THIS_TIME, enabled = !busy,
            ) { on ->
                if (on) allow = a else scope.launch { busy = true; PhoneAccess.set(a.uid, false); busy = false; tick++ }
            }
            if (apps.isNotEmpty()) Hint("Taking access back also closes the app.")
        }
        Panel("Other terminals", "The rish command, for Termux and similar apps", icon = Icons.Default.Terminal) {
            Hint("Copy this, paste it once into the other terminal, then type rish. RyuHeart asks before that app gets a shell.")
            ButtonFlow {
                OutlinedButton(onClick = { copyText(ctx, "rish", AccessCommand.installRish(ctx.packageName)) }) { Text("Copy the setup") }
            }
        }
    } else if (!root) {
        Panel("With a computer", "Works on every phone, without Wi-Fi", icon = Icons.Default.Usb) {
            Hint("Turn on USB debugging, connect the cable and run this command on the computer:")
            OutputBox(PhoneAccess.computerCommand(ctx))
            ButtonFlow {
                OutlinedButton(onClick = { copyText(ctx, "RyuHeart access", PhoneAccess.computerCommand(ctx)) }) { Text("Copy") }
            }
        }
    }

    if (shell) ShizukuShellDialog(onDismiss = { shell = false })
    allow?.let { a ->
        ConfirmDialog(
            "Allow ${appLabel(ctx, a.pkg)}?", stringResource(R.string.access_ask_body, a.pkg), "Allow",
            onDismiss = { allow = null },
        ) { scope.launch { busy = true; PhoneAccess.set(a.uid, true); busy = false; tick++ } }
    }
}

/**
 * Shown when an app asks for access. Only the shell user and the system can open it (see the
 * manifest), and it shows nothing unless the access service confirms that the app really asked.
 */
class AccessRequestActivity : Activity() {
    private var dialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dialog?.setOnCancelListener(null)
        dialog?.dismiss()
        show()
    }

    private fun show() {
        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val code = intent.getIntExtra("code", -1)
        val asked = intent
        BridgeScope.launch {
            PhoneAccess.awaitRunning(5)
            val pkg = PhoneAccess.pending(uid, pid, code)
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed || asked !== intent) return@withContext
                if (pkg == null) return@withContext finish()
                fun answer(allowed: Boolean, remember: Boolean) {
                    BridgeScope.launch { PhoneAccess.answer(uid, pid, code, allowed, remember) }
                    finish()
                }
                dialog = AlertDialog.Builder(this@AccessRequestActivity)
                    .setTitle(getString(R.string.access_ask_title, appLabel(this@AccessRequestActivity, pkg)))
                    .setMessage(getString(R.string.access_ask_body, pkg))
                    .setPositiveButton(R.string.access_allow) { _, _ -> answer(allowed = true, remember = true) }
                    .setNeutralButton(R.string.access_allow_once) { _, _ -> answer(allowed = true, remember = false) }
                    .setNegativeButton(R.string.access_deny) { _, _ -> answer(allowed = false, remember = true) }
                    .setOnCancelListener { answer(allowed = false, remember = false) }
                    .show().also { d ->
                        // A tap through something drawn on top must not count.
                        for (b in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL)) d.getButton(b).filterTouchesWhenObscured = true
                    }
            }
        }
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }
}
