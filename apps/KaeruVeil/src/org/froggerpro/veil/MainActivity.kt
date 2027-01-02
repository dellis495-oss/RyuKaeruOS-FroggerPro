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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.KaeruAlertDialog
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.LanAccess
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.veil.core.Endpoint
import org.froggerpro.veil.core.Mode
import org.froggerpro.veil.core.Server
import org.froggerpro.veil.core.Stage
import org.froggerpro.veil.core.Status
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

        val stateAccent by animateColorAsState(
            targetValue = when {
                status.stage == Stage.ON -> KaeruTokens.Emerald
                status.stage == Stage.EXPOSED -> KaeruTokens.Crimson
                status.blocking -> KaeruTokens.Amber
                else -> KaeruTokens.SlateMuted
            },
            animationSpec = tween(260),
            label = "veilAccent",
        )
        val topBarAccent = if (status.stage == Stage.OFF) KaeruTokens.Emerald else stateAccent
        val topBarSubtitle = when {
            status.stage == Stage.ON -> "${status.mode.title} tunnel active"
            status.stage == Stage.EXPOSED -> "Tunnel unavailable"
            status.blocking -> "Negotiating ${status.mode.title.lowercase()} tunnel"
            else -> "Encrypted VPN & Tor tunnel"
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(KaeruTokens.Obsidian),
        ) {
            KaeruTopBar(
                title = "Kaeru Veil",
                subtitle = topBarSubtitle,
                icon = Icons.Filled.VpnLock,
                accent = topBarAccent,
                subtitleColor = if (status.stage == Stage.EXPOSED) KaeruTokens.Crimson else KaeruTokens.TextSecondary,
                liveDot = status.stage == Stage.ON,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ProtectionHeroCard(
                    status = status,
                    traffic = traffic,
                    accent = stateAccent,
                    message = message,
                )

                SectionHeader(title = "Tunnel Mode", accent = KaeruTokens.Emerald)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Mode.entries.forEach { ModeCard(it, status.mode == it) }
                }

                SectionCard(
                    title = "Your Server",
                    icon = Icons.Filled.Dns,
                    accent = if (hasServer) KaeruTokens.Emerald else KaeruTokens.Amber,
                    trailing = {
                        StatusPill(
                            text = if (hasServer) "Encrypted" else "Not set",
                            color = if (hasServer) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                        )
                    },
                ) {
                    Text(
                        text = if (hasServer) {
                            "Saved on this phone, encrypted."
                        } else {
                            "None yet. Scan its code with Kaeru QR and share it to Veil, or add the file."
                        },
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { pick.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add file", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = {
                                val clip = getSystemService(ClipboardManager::class.java).primaryClip
                                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)
                                if (text.isNullOrBlank()) problem = "Nothing has been copied." else look(text.toString())
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, KaeruTokens.BorderSubtle),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Paste", fontWeight = FontWeight.SemiBold)
                        }
                        if (hasServer) {
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { removing = true },
                                colors = ButtonDefaults.textButtonColors(contentColor = KaeruTokens.Crimson),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Remove", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                SectionCard(
                    title = "Always Protected",
                    icon = Icons.Filled.Security,
                    accent = KaeruTokens.Emerald,
                    trailing = { StatusPill("Kill-Switch", KaeruTokens.Emerald) },
                ) {
                    Text(
                        text = "In Android's VPN settings, tap the gear next to Kaeru Veil and turn on both switches. Veil then starts with the phone, and nothing gets out without it.",
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, KaeruTokens.Emerald.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(vertical = 11.dp),
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open VPN settings", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        problem?.let { p ->
            KaeruAlertDialog(
                onDismissRequest = { problem = null },
                icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = KaeruTokens.Amber) },
                title = { Text("Notice", fontWeight = FontWeight.Bold) },
                text = { Text(p, color = KaeruTokens.TextSecondary) },
                confirmButton = { TextButton({ problem = null }) { Text("OK", fontWeight = FontWeight.Bold) } },
            )
        }
        offer?.let { (text, s) ->
            KaeruAlertDialog(
                onDismissRequest = { offer = null },
                icon = { Icon(Icons.Filled.Dns, contentDescription = null, tint = KaeruTokens.Emerald) },
                title = { Text(if (hasServer) "Replace your server?" else "Add this server?", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Your internet traffic will go to ${s.endpoints.joinToString { Endpoint.hostOf(it) }}. Only add a server that is yours.",
                        color = KaeruTokens.TextSecondary,
                    )
                },
                confirmButton = {
                    TextButton({
                        offer = null
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) { runCatching { Profile(this@MainActivity).save(text) }.isSuccess }
                            if (!ok) problem = "The server could not be saved."
                            hasServer = Profile(this@MainActivity).exists
                            val now = VeilService.status.value.mode
                            if (ok && now.needsServer) VeilService.switch(this@MainActivity, now)
                        }
                    }) { Text("Use this server", fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton({ offer = null }) { Text("Cancel") } },
            )
        }
        if (removing) {
            KaeruAlertDialog(
                onDismissRequest = { removing = false },
                icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = KaeruTokens.Crimson) },
                title = { Text("Remove server?", fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "Remove your server from this phone? You need its file or code to add it again." +
                            if (VeilService.status.value.mode.needsServer) " Veil will also turn off, and your traffic will no longer be protected." else "",
                        color = KaeruTokens.TextSecondary,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            removing = false
                            if (VeilService.status.value.mode.needsServer) VeilService.switch(this@MainActivity, Mode.OFF)
                            Profile(this@MainActivity).delete()
                            hasServer = false
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = KaeruTokens.Crimson),
                    ) { Text("Remove", fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
            )
        }
    }

    @Composable
    private fun ProtectionHeroCard(
        status: Status,
        traffic: Pair<Long, Long>,
        accent: Color,
        message: String?,
    ) {
        val pillLabel = when (status.stage) {
            Stage.ON -> "Protected"
            Stage.CONNECTING -> "Connecting"
            Stage.WAITING -> "Waiting"
            Stage.RETRYING -> "Connecting"
            Stage.EXPOSED -> "Error"
            Stage.OFF -> "Off"
        }
        val emblemIcon = when {
            status.stage == Stage.ON && status.mode == Mode.BOTH -> Icons.Filled.EnhancedEncryption
            status.stage == Stage.ON && status.mode == Mode.TOR -> Icons.Filled.VpnLock
            status.stage == Stage.ON -> Icons.Filled.VerifiedUser
            status.stage == Stage.EXPOSED -> Icons.Filled.Warning
            status.blocking -> Icons.Filled.Shield
            else -> Icons.Filled.LockOpen
        }
        val detailLine = when {
            status.blocking -> "Apps have no internet until this works, so nothing gets out unprotected."
            status.stage == Stage.ON -> status.mode.about
            status.stage == Stage.EXPOSED -> "Veil could not start. Traffic is using the normal connection."
            else -> "Choose a tunnel mode below to route and shield device traffic."
        }
        val emblemHalo = remember(accent) {
            Brush.radialGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.05f)))
        }
        val emblemBorder = remember(accent) {
            Brush.verticalGradient(listOf(accent.copy(alpha = 0.72f), accent.copy(alpha = 0.20f)))
        }

        KaeruCard(accent = if (status.stage == Stage.OFF) null else accent) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(emblemHalo)
                        .border(1.5.dp, emblemBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = emblemIcon,
                        contentDescription = null,
                        tint = if (status.stage == Stage.ON) KaeruTokens.EmeraldGlow else accent,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusPill(text = pillLabel, color = accent)
                        if (status.mode != Mode.OFF) {
                            StatusPill(text = status.mode.title, color = KaeruTokens.Cyan)
                        }
                    }
                    Text(
                        text = status.headline,
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.TextPrimary,
                    )
                    Text(
                        text = detailLine,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                }
            }

            if (status.blocking) {
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (status.progress > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (status.mode.usesTor) "Tor circuit bootstrap" else "Establishing tunnel",
                                fontSize = 12.sp,
                                color = KaeruTokens.TextSecondary,
                            )
                            Text(
                                text = "${status.progress}%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { status.progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = accent,
                            trackColor = KaeruTokens.SurfaceHighest,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = accent,
                            trackColor = KaeruTokens.SurfaceHighest,
                        )
                    }
                }
            }

            if (status.stage == Stage.ON) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MetricTile(
                        label = "Received",
                        value = amount(traffic.first),
                        accent = KaeruTokens.Emerald,
                        icon = Icons.Filled.Download,
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        label = "Sent",
                        value = amount(traffic.second),
                        accent = KaeruTokens.Cyan,
                        icon = Icons.Filled.Upload,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (status.mode.usesTor && status.stage == Stage.ON) {
                Spacer(Modifier.height(12.dp))
                NewPath()
            }

            if (!message.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                val alertShape = remember { RoundedCornerShape(10.dp) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(alertShape)
                        .background(KaeruTokens.Crimson.copy(alpha = 0.14f))
                        .border(1.dp, KaeruTokens.Crimson.copy(alpha = 0.42f), alertShape)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = KaeruTokens.Crimson,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = message,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    @Composable
    private fun NewPath() {
        var done by remember { mutableStateOf(false) }
        LaunchedEffect(done) { if (done) { delay(10_000); done = false } }
        val pillShape = remember { RoundedCornerShape(999.dp) }
        val accent = if (done) KaeruTokens.Cyan else KaeruTokens.EmeraldGlow
        val bgBrush = remember(done) {
            Brush.horizontalGradient(
                listOf(
                    (if (done) KaeruTokens.Cyan else KaeruTokens.Emerald).copy(alpha = 0.22f),
                    (if (done) KaeruTokens.Cyan else KaeruTokens.Emerald).copy(alpha = 0.10f),
                ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(pillShape)
                .background(bgBrush)
                .border(1.dp, accent.copy(alpha = if (done) 0.30f else 0.55f), pillShape)
                .clickable(enabled = !done, role = Role.Button) {
                    VeilService.newIdentity()
                    done = true
                }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (done) "New connections take a new path" else "New Tor Path",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    @Composable
    private fun ModeCard(m: Mode, on: Boolean) {
        val shape = MaterialTheme.shapes.large
        val icon: ImageVector
        val wellAccent: Color
        when (m) {
            Mode.OFF -> {
                icon = Icons.Filled.PowerSettingsNew
                wellAccent = if (on) KaeruTokens.Emerald else KaeruTokens.SlateMuted
            }
            Mode.VPN -> {
                icon = Icons.Filled.VpnKey
                wellAccent = KaeruTokens.Emerald
            }
            Mode.TOR -> {
                icon = Icons.Filled.Public
                wellAccent = KaeruTokens.Cyan
            }
            Mode.BOTH -> {
                icon = Icons.Filled.EnhancedEncryption
                wellAccent = KaeruTokens.EmeraldGlow
            }
        }
        val borderBrush = remember(on) {
            if (on) KaeruTokens.specularBorderBrush(KaeruTokens.Emerald)
            else KaeruTokens.DefaultSpecularBorderBrush
        }
        val topHairline = remember {
            Brush.horizontalGradient(
                0f to Color.Transparent,
                0.35f to KaeruTokens.Emerald.copy(alpha = 0.72f),
                0.65f to KaeruTokens.EmeraldGlow.copy(alpha = 0.48f),
                1f to Color.Transparent,
            )
        }
        val activeTint = remember {
            Brush.verticalGradient(0f to KaeruTokens.Emerald.copy(alpha = 0.12f), 1f to Color.Transparent)
        }
        val iconWellBg = remember(wellAccent, on) {
            Brush.radialGradient(
                listOf(
                    wellAccent.copy(alpha = if (on) 0.28f else 0.16f),
                    wellAccent.copy(alpha = if (on) 0.10f else 0.05f),
                ),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(KaeruTokens.CardSheenBrush)
                .then(if (on) Modifier.background(activeTint) else Modifier)
                .border(if (on) 1.5.dp else 1.dp, borderBrush, shape)
                .selectable(selected = on, role = Role.RadioButton) { if (!on) choose(m) },
        ) {
            if (on) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(topHairline),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(iconWellBg)
                        .border(1.dp, wellAccent.copy(alpha = if (on) 0.55f else 0.28f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = wellAccent,
                        modifier = Modifier.size(21.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = m.title,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (on) KaeruTokens.EmeraldGlow else KaeruTokens.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (m.needsServer && !hasServer) {
                            StatusPill("Needs server", KaeruTokens.Amber)
                        }
                    }
                    Text(
                        text = m.about,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        color = KaeruTokens.TextSecondary,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(
                            width = if (on) 2.dp else 1.5.dp,
                            color = if (on) KaeruTokens.Emerald else KaeruTokens.BorderSubtle,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (on) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(KaeruTokens.EmeraldGlow),
                        )
                    }
                }
            }
        }
    }
}
