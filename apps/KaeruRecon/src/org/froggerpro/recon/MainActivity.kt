// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Ryū KaeruOS Wireless, RF, BLE Tracker Radar, Cellular/GNSS & LAN Recon UI.
package org.froggerpro.recon

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruShortcuts
import org.froggerpro.common.KaeruTheme
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KaeruTopBar
import org.froggerpro.common.KaeruWindow
import org.froggerpro.common.LanAccess
import org.froggerpro.common.StatusPill
import org.froggerpro.common.SuiteRoutes
import org.froggerpro.common.TabRequest

private enum class ReconTab { WIFI, BLE, CELL_GNSS, LAN }

class MainActivity : ComponentActivity() {
    private val secureFlag: MutableState<Boolean> = mutableStateOf(true)
    private val incomingHost: MutableState<String?> = mutableStateOf(null)
    private val tabRequest = TabRequest()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        KaeruWindow.harden(this)
        applyFlagSecure(true)
        handleIntent(intent)
        KaeruShortcuts.publish(
            this,
            listOf(
                KaeruShortcuts.Entry(ReconTab.WIFI.name, "Wi-Fi scan"),
                KaeruShortcuts.Entry(ReconTab.BLE.name, "Tracker radar", "Bluetooth tracker radar"),
                KaeruShortcuts.Entry(ReconTab.LAN.name, "LAN scan"),
                KaeruShortcuts.Entry(ReconTab.CELL_GNSS.name, "Cell & GNSS", "Cell and satellite check"),
            ),
        )
        setContent {
            KaeruTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    ReconApp(
                        lifecycle = this@MainActivity.lifecycle,
                        incomingHost = incomingHost.value,
                        onConsumeHost = { incomingHost.value = null },
                        tabRequest = tabRequest,
                        flagSecure = secureFlag.value,
                        onToggleFlagSecure = { next ->
                            secureFlag.value = next
                            applyFlagSecure(next)
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Fill in the LAN target from shared text. A scan still needs a tap. */
    private fun handleIntent(intent: Intent?) {
        tabRequest.read(intent)
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = runCatching { intent.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull()?.take(SuiteRoutes.MAX_TEXT) ?: return
        val host = SuiteRoutes.hostOf(text)
        if (host != null) incomingHost.value = host
        else Toast.makeText(this, "No address or host name in the shared text", Toast.LENGTH_SHORT).show()
    }

    override fun onStop() {
        applyFlagSecure(true)
        secureFlag.value = true
        super.onStop()
    }

    private fun applyFlagSecure(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
}

internal fun copyText(ctx: Context, label: String, text: String) {
    val rows = text.count { it == '\n' } + 1
    android.app.AlertDialog.Builder(ctx)
        .setTitle("Copy $label?")
        .setMessage("$rows line(s) · ${text.length} characters\n\nThis may include nearby device identifiers or location information. Other apps may be able to read the clipboard.")
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Copy") { _, _ ->
            org.froggerpro.common.copyText(ctx, label, text)
            Toast.makeText(ctx, "Copied with sensitive flag", Toast.LENGTH_SHORT).show()
        }.create().apply {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            show()
        }
}

internal fun hasPerm(ctx: Context, perm: String): Boolean =
    ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

/**
 * Wi-Fi scanning is permitted when FINE_LOCATION is held, or (Android 13+) when NEARBY_WIFI_DEVICES
 * is held. The latter is declared neverForLocation, so it also frees Wi-Fi scans from the location
 * toggle — see [ReconEngine.wifiBlocker].
 */
internal fun hasWifiScanPerm(ctx: Context): Boolean =
    hasPerm(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ||
        (Build.VERSION.SDK_INT >= 33 && hasPerm(ctx, Manifest.permission.NEARBY_WIFI_DEVICES))

@Composable
private fun ReconApp(
    lifecycle: Lifecycle,
    incomingHost: String?,
    onConsumeHost: () -> Unit,
    tabRequest: TabRequest,
    flagSecure: Boolean,
    onToggleFlagSecure: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(ReconTab.WIFI) }
    var lanTarget by remember { mutableStateOf<String?>(null) }
    var privacyInfo by remember { mutableStateOf(false) }
    var permVersion by remember { mutableStateOf(0) }
    var covered by remember { mutableStateOf(false) }
    var glyphAlerts by remember { mutableStateOf(true) }

    tabRequest.Handle { name -> ReconTab.entries.firstOrNull { it.name == name }?.let { covered = false; tab = it } }
    // Back returns to the first tab before it leaves the app. A hidden view stays hidden.
    BackHandler(enabled = tab != ReconTab.WIFI && !covered) { tab = ReconTab.WIFI }
    LaunchedEffect(incomingHost) {
        if (incomingHost != null) {
            lanTarget = incomingHost
            covered = false
            tab = ReconTab.LAN
            onConsumeHost()
        }
    }

    val neededPerms = remember(tab) {
        buildList {
            if (tab != ReconTab.LAN) {
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (tab == ReconTab.LAN && Build.VERSION.SDK_INT >= 37) add(LanAccess.PERMISSION)
            if (tab == ReconTab.CELL_GNSS) add(Manifest.permission.READ_PHONE_STATE)
            if (tab == ReconTab.BLE && Build.VERSION.SDK_INT >= 31) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (tab == ReconTab.WIFI && Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.toTypedArray()
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permVersion++ }

    if (privacyInfo) {
        AlertDialog(
            onDismissRequest = { privacyInfo = false },
            containerColor = Color(0xFF121A24),
            shape = RoundedCornerShape(20.dp),
            icon = {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(KaeruTokens.Emerald.copy(alpha = 0.14f))
                        .border(1.dp, KaeruTokens.Emerald.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Shield, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(22.dp))
                }
            },
            title = { Text("Device privacy", fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Capture guard", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        StatusPill(
                            if (flagSecure) "BLOCKED" else "ALLOWED",
                            if (flagSecure) KaeruTokens.Emerald else KaeruTokens.Amber,
                        )
                    }
                    HorizontalDivider(color = KaeruTokens.BorderSubtle)
                    Text("Permissions for this tab", style = MaterialTheme.typography.titleSmall, color = KaeruTokens.Cyan)
                    if (neededPerms.isEmpty()) {
                        Text("No runtime permission requested here.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            neededPerms.forEach { permission ->
                                val name = permission.substringAfterLast('.').lowercase().replace('_', ' ')
                                val granted = hasPerm(ctx, permission)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF161F2A))
                                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        name.replaceFirstChar { it.uppercase() },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    StatusPill(
                                        if (granted) "ALLOWED" else "OFF",
                                        if (granted) KaeruTokens.Emerald else KaeruTokens.SlateMuted,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        "Nearby devices and location can reveal sensitive information.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF161F2A))
                            .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Glyph threat alerts", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Pulse Glyph Matrix once per session on Evil-Twin, following BLE tracker, or 2G downgrade.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = glyphAlerts,
                            onCheckedChange = { glyphAlerts = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF041D10),
                                checkedTrackColor = KaeruTokens.Emerald,
                            ),
                        )
                    }
                    OutlinedButton(
                        onClick = { covered = true; privacyInfo = false },
                        border = BorderStroke(1.dp, KaeruTokens.Amber.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Hide and clear this view", color = KaeruTokens.Amber) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    privacyInfo = false
                    ctx.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${ctx.packageName}"),
                        )
                    )
                }) { Text("App settings", color = KaeruTokens.Emerald) }
            },
            dismissButton = { TextButton(onClick = { privacyInfo = false }) { Text("Close") } },
        )
    }

    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = KaeruTokens.Emerald,
        selectedTextColor = KaeruTokens.Emerald,
        indicatorColor = Color(0xFF143524),
        unselectedIconColor = KaeruTokens.SlateMuted,
        unselectedTextColor = KaeruTokens.SlateMuted,
    )

    Scaffold(
        containerColor = Color(0xFF0A0F14),
        topBar = {
            KaeruTopBar(
                title = stringResource(R.string.kaeru_recon),
                subtitle = stringResource(R.string.wi_fi_ble_tracker_radar_cell_gnss_lan),
                icon = Icons.Filled.Radar,
                accent = KaeruTokens.Emerald,
                flagSecure = flagSecure,
                onToggleFlagSecure = onToggleFlagSecure,
                actions = {
                    OutlinedButton(
                        onClick = { privacyInfo = true },
                        border = BorderStroke(1.dp, KaeruTokens.BorderSubtle),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.Filled.Shield, null, tint = KaeruTokens.Emerald, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Privacy", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                },
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = Color(0xFF1F2D3E), thickness = 1.dp)
                NavigationBar(
                    containerColor = Color(0xFF0E141C),
                    tonalElevation = 0.dp,
                ) {
                    NavigationBarItem(
                        selected = tab == ReconTab.WIFI,
                        onClick = { tab = ReconTab.WIFI },
                        icon = { Icon(Icons.Filled.Wifi, null) },
                        label = { Text(stringResource(R.string.wi_fi)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == ReconTab.BLE,
                        onClick = { tab = ReconTab.BLE },
                        icon = { Icon(Icons.Filled.BluetoothSearching, null) },
                        label = { Text(stringResource(R.string.ble_tags)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == ReconTab.CELL_GNSS,
                        onClick = { tab = ReconTab.CELL_GNSS },
                        icon = { Icon(Icons.Filled.CellTower, null) },
                        label = { Text(stringResource(R.string.cell_gnss)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = tab == ReconTab.LAN,
                        onClick = { tab = ReconTab.LAN },
                        icon = { Icon(Icons.Filled.Lan, null) },
                        label = { Text(stringResource(R.string.lan)) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { pad ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (covered) {
                HeroPanel(
                    "PRIVACY",
                    "Results hidden",
                    "The previous tab was closed. Return to a fresh view when ready.",
                ) {
                    OutlinedButton(onClick = { covered = false }) { Text("Return") }
                }
            } else when (tab) {
                ReconTab.WIFI -> WifiTab(ctx, permVersion, glyphAlerts) { permLauncher.launch(neededPerms) }
                ReconTab.BLE -> BleRadarTab(ctx, lifecycle, permVersion, glyphAlerts) { permLauncher.launch(neededPerms) }
                ReconTab.CELL_GNSS -> CellGnssTab(ctx, lifecycle, permVersion, glyphAlerts) { permLauncher.launch(neededPerms) }
                ReconTab.LAN -> LanTab(lanTarget) { lanTarget = null }
            }
        }
    }
}
