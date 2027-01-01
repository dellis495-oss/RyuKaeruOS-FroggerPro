// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.veil

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.LanAccess
import org.froggerpro.veil.core.Endpoint
import org.froggerpro.veil.core.Mode
import org.froggerpro.veil.core.Server
import org.froggerpro.veil.core.Stage
import org.froggerpro.veil.core.amount

class MainActivity : ComponentActivity() {
    private var wanted = Mode.TOR
    private var hasServer by mutableStateOf(false)
    private var offer by mutableStateOf<Pair<String, Server>?>(null)
    private var problem by mutableStateOf<String?>(null)
    private var removing by mutableStateOf(false)

    private val allow = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) VeilService.switch(this, wanted)
        else problem = "Veil can only work when Android lets it make a VPN. If another VPN is set to always on, turn that off first."
    }
    private val notes = registerForActivityResult(ActivityResultContracts.RequestPermission()) { go() }
    private val lan = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start() else problem = "Your server is inside your home network, and Android only lets Veil reach it when you allow that. " +
            "You can change it in Android's settings, under Apps, Kaeru Veil, Permissions."
    }
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { contentResolver.openInputStream(uri)!!.use { String(it.readNBytes(40_000)) } }.getOrNull()
            }
            if (text == null) problem = "That file could not be read." else look(text)
        }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        hasServer = Profile(this).exists
        if (saved == null) shared(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { VeilService.askTraffic(); delay(2_000) }
            }
        }
        setContent { KaeruTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared(intent)
    }

    private fun shared(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT)?.let(::look)
    }

    private fun look(text: String) {
        lifecycleScope.launch {
            val r = withContext(Dispatchers.IO) { Profile.check(this@MainActivity, text) }
            val s = r.getOrNull()
            if (s == null) problem = r.exceptionOrNull()?.message ?: "This is not a server file."
            else if (s.problem != null) problem = s.problem
            else offer = text to s
        }
    }

    private fun choose(m: Mode) {
        wanted = m
        when {
            m == Mode.OFF -> VeilService.switch(this, m)
            m.needsServer && !hasServer -> problem = "This needs your own server. Add its file or code below first."
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                shouldAsk() -> notes.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> go()
        }
    }

    /** Asked once; Veil works without it. */
    private fun shouldAsk(): Boolean {
        val p = getSharedPreferences("ui", MODE_PRIVATE)
        return !p.getBoolean("asked", false).also { p.edit().putBoolean("asked", true).apply() }
    }

    private fun go() {
        if (!wanted.needsServer || LanAccess.granted(this)) return start()
        lifecycleScope.launch {
            val home = withContext(Dispatchers.IO) { Profile(this@MainActivity).atHome() }
            if (home) lan.launch(LanAccess.PERMISSION) else start()
        }
    }

    private fun start() {
        val ask = VpnService.prepare(this)
        if (ask != null) allow.launch(ask) else VeilService.switch(this, wanted)
    }

    @Composable
    private fun Screen() {
        val status by VeilService.status.collectAsState()
        val message by VeilService.message.collectAsState()
        val traffic by VeilService.traffic.collectAsState()
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(status.headline, style = MaterialTheme.typography.headlineMedium)
            when {
                status.blocking -> {
                    if (status.progress > 0) LinearProgressIndicator({ status.progress / 100f }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Apps have no internet until this works, so nothing gets out unprotected.")
                }
                status.stage == Stage.ON -> Text("Received ${amount(traffic.first)}, sent ${amount(traffic.second)}")
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Mode.entries.forEach { ModeCard(it, status.mode == it) }
            if (status.mode.usesTor && status.stage == Stage.ON) NewPath()
            Text("Your server", style = MaterialTheme.typography.titleMedium)
            Text(if (hasServer) "Saved on this phone, encrypted." else "None yet. Scan its code with Kaeru QR and share it to Veil, or add the file.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ pick.launch(arrayOf("*/*")) }) { Text("Add file") }
                OutlinedButton({
                    val clip = getSystemService(ClipboardManager::class.java).primaryClip
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)
                    if (text.isNullOrBlank()) problem = "Nothing has been copied." else look(text.toString())
                }) { Text("Paste") }
                if (hasServer) TextButton({ removing = true }) { Text("Remove") }
            }
            Text("Always protected", style = MaterialTheme.typography.titleMedium)
            Text("In Android's VPN settings, tap the gear next to Kaeru Veil and turn on both switches. Veil then starts with the phone, and nothing gets out without it.")
            OutlinedButton({ startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }) { Text("Open VPN settings") }
        }
        problem?.let { p ->
            AlertDialog({ problem = null }, { TextButton({ problem = null }) { Text("OK") } }, text = { Text(p) })
        }
        offer?.let { (text, s) ->
            AlertDialog({ offer = null }, {
                TextButton({
                    offer = null
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { Profile(this@MainActivity).save(text) }.isSuccess }
                        if (!ok) problem = "The server could not be saved."
                        hasServer = Profile(this@MainActivity).exists
                        val now = VeilService.status.value.mode
                        if (ok && now.needsServer) VeilService.switch(this@MainActivity, now)
                    }
                }) { Text("Use this server") }
            }, dismissButton = { TextButton({ offer = null }) { Text("Cancel") } },
                title = { Text(if (hasServer) "Replace your server?" else "Add this server?") },
                text = { Text("Your internet traffic will go to ${s.endpoints.joinToString { Endpoint.hostOf(it) }}. Only add a server that is yours.") })
        }
        if (removing) AlertDialog({ removing = false }, {
            TextButton({
                removing = false
                if (VeilService.status.value.mode.needsServer) VeilService.switch(this@MainActivity, Mode.OFF)
                Profile(this@MainActivity).delete()
                hasServer = false
            }) { Text("Remove") }
        }, dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
            text = { Text("Remove your server from this phone? You need its file or code to add it again." +
                if (VeilService.status.value.mode.needsServer) " Veil will also turn off, and your traffic will no longer be protected." else "") })
    }

    @Composable
    private fun NewPath() {
        var done by remember { mutableStateOf(false) }
        LaunchedEffect(done) { if (done) { delay(10_000); done = false } }
        OutlinedButton({ VeilService.newIdentity(); done = true }, enabled = !done) {
            Text(if (done) "New connections take a new path" else "New path through Tor")
        }
    }

    @Composable
    private fun ModeCard(m: Mode, on: Boolean) {
        Card(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { if (!on) choose(m) },
            border = if (on) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null) {
            Row(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                RadioButton(on, null)
                Column {
                    Text(m.title, style = MaterialTheme.typography.titleMedium)
                    Text(m.about, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
