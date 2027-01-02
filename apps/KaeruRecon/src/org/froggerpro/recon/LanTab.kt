// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// LAN Interface Picker, Port Scan Profiles, Deep HTTP/TLS Service Prober,
// ARP Spoofing / Duplicate-MAC Detector, and Passive mDNS / SSDP Service Discovery UI.
package org.froggerpro.recon

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.EmptyStateCard
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruIntents
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.LanAccessCard
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SavedTargetChip
import org.froggerpro.common.ScanPipeline
import org.froggerpro.common.ScanStep
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.StepState
import org.froggerpro.common.SuiteSendChip

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LanTab(incomingTarget: String? = null, onConsumeTarget: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var ifaces by remember { mutableStateOf<List<ReconEngine.NetIface>>(emptyList()) }
    var selectedIfaceName by remember { mutableStateOf<String?>(null) }
    var prefix by remember { mutableStateOf<String?>(null) }
    var arp by remember { mutableStateOf<List<ReconEngine.ArpEntry>>(emptyList()) }
    var gatewayMacHistory by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var arpAudit by remember { mutableStateOf(ReconAnalyzers.ArpAuditReport(emptyList(), emptyMap())) }
    var hosts by remember { mutableStateOf<List<String>>(emptyList()) }
    var lanServices by remember { mutableStateOf<List<ReconAnalyzers.LanService>>(emptyList()) }
    var targetIp by remember { mutableStateOf("") }
    var portProfile by remember { mutableStateOf(ReconAnalyzers.PortScanProfile.QUICK_8) }
    var customPortsText by remember { mutableStateOf("22, 80, 443, 8080, 8443") }
    var banners by remember { mutableStateOf<List<ReconEngine.BannerHit>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var scanningSubnet by remember { mutableStateOf(false) }
    var scanningServices by remember { mutableStateOf(false) }
    var scanningBanners by remember { mutableStateOf(false) }

    LaunchedEffect(incomingTarget) {
        if (incomingTarget != null) {
            targetIp = incomingTarget
            banners = emptyList()
            onConsumeTarget()
        }
    }

    fun updateArp(entries: List<ReconEngine.ArpEntry>) {
        arp = entries
        val audit = ReconAnalyzers.analyzeArpTable(entries, gatewayMacHistory)
        arpAudit = audit
        gatewayMacHistory = audit.gatewayMacs
    }

    fun selectInterface(iface: ReconEngine.NetIface) {
        val oldPrefix = prefix
        selectedIfaceName = iface.name
        val newPfx = ReconEngine.ipv4PrefixForInterface(iface)
        prefix = newPfx
        if (newPfx != null && (targetIp.isBlank() || (oldPrefix != null && targetIp == "$oldPrefix.1"))) {
            targetIp = "$newPfx.1"
        }
    }

    LaunchedEffect(Unit) {
        val (ifs, pfx) = withContext(Dispatchers.IO) { ReconEngine.listInterfaces() }
        ifaces = ifs
        val defaultIface = ifs.firstOrNull { ReconEngine.ipv4PrefixForInterface(it) == pfx } ?: ifs.firstOrNull()
        selectedIfaceName = defaultIface?.name
        prefix = pfx ?: defaultIface?.let { ReconEngine.ipv4PrefixForInterface(it) }
        updateArp(ReconEngine.readArpTable())
        if (targetIp.isBlank() && prefix != null) targetIp = "$prefix.1"
    }

    val activePorts = remember(portProfile, customPortsText) {
        if (portProfile == ReconAnalyzers.PortScanProfile.CUSTOM) {
            ReconAnalyzers.parseCustomPorts(customPortsText)
        } else {
            portProfile.ports
        }
    }
    val flaggedArpMacs = remember(arpAudit) { arpAudit.alerts.map { it.mac.uppercase() }.toSet() }

    // Target Interface Picker (when multiple active non-loopback interfaces exist)
    val v4Ifaces = remember(ifaces) { ifaces.filter { ReconEngine.ipv4PrefixForInterface(it) != null } }
    if (v4Ifaces.size > 1) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Iface:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            v4Ifaces.forEach { ni ->
                val pfx = ReconEngine.ipv4PrefixForInterface(ni)
                FilterChip(
                    selected = selectedIfaceName == ni.name,
                    onClick = { selectInterface(ni) },
                    label = { Text("${ni.name} (${pfx ?: "?"}.*)", fontSize = 13.sp) },
                )
            }
        }
    }

    LanAccessCard("Without it, port scans and device discovery on your own network find nothing.")

    OutlinedTextField(
        value = targetIp,
        onValueChange = { targetIp = it },
        label = { Text(stringResource(R.string.target_ip_host_for_tcp_port_banner_grab)) },
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    // Port Scan Profile Selector
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Ports:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReconAnalyzers.PortScanProfile.entries.forEach { profile ->
            FilterChip(
                selected = portProfile == profile,
                onClick = { portProfile = profile },
                label = { Text(profile.label, fontSize = 13.sp) },
            )
        }
    }
    if (portProfile == ReconAnalyzers.PortScanProfile.CUSTOM) {
        OutlinedTextField(
            value = customPortsText,
            onValueChange = { customPortsText = it },
            label = { Text("Custom ports / ranges (${activePorts.size} valid, max 64)", fontSize = 13.sp) },
            placeholder = { Text("22, 80, 443, 8000-8010", fontSize = 13.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    Spacer(Modifier.height(4.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !busy && targetIp.isNotBlank() && activePorts.isNotEmpty(),
            onClick = {
                scope.launch {
                    busy = true
                    scanningBanners = true
                    banners = emptyList()
                    try {
                        banners = ReconEngine.scanAndGrabBanners(targetIp, activePorts)
                    } finally {
                        scanningBanners = false
                        busy = false
                    }
                }
            },
        ) { Text("${stringResource(R.string.port_banner)} (${activePorts.size})") }
        OutlinedButton(
            enabled = !busy && prefix != null,
            onClick = {
                scope.launch {
                    busy = true
                    scanningSubnet = true
                    try {
                        hosts = ReconEngine.discoverLanHosts(prefix!!)
                        updateArp(ReconEngine.readArpTable(askAccess = true))
                    } finally {
                        scanningSubnet = false
                        busy = false
                    }
                }
            },
        ) { Text("Discover ${prefix ?: "LAN"}.0/24") }
        OutlinedButton(
            enabled = !busy,
            onClick = {
                scope.launch {
                    busy = true
                    scanningServices = true
                    try {
                        lanServices = ReconEngine.discoverLanServices()
                    } finally {
                        scanningServices = false
                        busy = false
                    }
                }
            },
        ) { Text("mDNS / SSDP", fontSize = 13.sp) }
        OutlinedButton(onClick = {
            scope.launch {
                val (ifs, pfx) = withContext(Dispatchers.IO) { ReconEngine.listInterfaces() }
                ifaces = ifs
                val current = ifs.firstOrNull { it.name == selectedIfaceName }
                if (current != null) {
                    prefix = ReconEngine.ipv4PrefixForInterface(current) ?: pfx
                } else {
                    selectedIfaceName = ifs.firstOrNull()?.name
                    prefix = pfx
                }
                updateArp(ReconEngine.readArpTable())
            }
        }) { Text(stringResource(R.string.refresh)) }
        SavedTargetChip(hostOnly = true) { targetIp = it }
        if (targetIp.isNotBlank()) {
            SuiteSendChip(text = { targetIp.trim() }, subject = "LAN target")
        }
    }

    if (busy) {
        Spacer(Modifier.height(6.dp))
        ScanPipeline(
            listOf(
                ScanStep("Ifaces", if (ifaces.isNotEmpty()) StepState.DONE else StepState.PENDING),
                ScanStep(
                    "Subnet /24",
                    when {
                        scanningSubnet -> StepState.RUNNING
                        hosts.isNotEmpty() -> StepState.DONE
                        else -> StepState.PENDING
                    },
                ),
                ScanStep(
                    "mDNS/SSDP",
                    when {
                        scanningServices -> StepState.RUNNING
                        lanServices.isNotEmpty() -> StepState.DONE
                        else -> StepState.PENDING
                    },
                ),
                ScanStep(
                    "Probes",
                    when {
                        scanningBanners -> StepState.RUNNING
                        banners.isNotEmpty() -> StepState.DONE
                        else -> StepState.PENDING
                    },
                ),
            )
        )
    }

    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        MetricTile("Hosts", "${hosts.size}", KaeruTokens.Cyan, Icons.Filled.Devices, modifier = Modifier.weight(1f))
        MetricTile("ARP", "${arp.size}", if (arpAudit.alerts.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Violet, Icons.Filled.Router, modifier = Modifier.weight(1f))
        MetricTile("Ports", "${banners.size}", KaeruTokens.Emerald, Icons.Filled.Security, modifier = Modifier.weight(1f))
        MetricTile("Services", "${lanServices.size}", KaeruTokens.Amber, Icons.Filled.Lan, modifier = Modifier.weight(1f))
    }

    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            // ARP Spoofing / Duplicate-MAC Alerts
            if (arpAudit.alerts.isNotEmpty()) {
                item(key = "arp_spoof_alerts") {
                    LanArpAlertCard(alerts = arpAudit.alerts)
                }
            }

            if (hosts.isEmpty() && banners.isEmpty() && lanServices.isEmpty() && !busy) {
                item(key = "lan_empty_idle") {
                    EmptyStateCard(
                        icon = Icons.Filled.Lan,
                        title = "LAN Reconnaissance Ready",
                        subtitle = "Run Port/Banner probe against a target host, discover live /24 neighbors, or listen for passive mDNS & SSDP advertisements on your active interface.",
                    )
                }
            }

            // Deep Service Probe Results (HTTP + TLS cert + Banner)
            if (banners.isNotEmpty()) {
                item(key = "lan_banners") {
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        SectionHeader("Deep Service Probe ($targetIp)", count = banners.size, accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        banners.forEach { b ->
                            val line = "${b.port}/tcp (${b.service})${if (b.banner.isNotBlank()) " — ${b.banner}" else ""}"
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF1C1C23))
                                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        StatusPill("${b.port}/tcp", KaeruTokens.Emerald)
                                        StatusPill(b.service, KaeruTokens.Cyan)
                                        if (b.tlsInfo != null) StatusPill("TLS", KaeruTokens.Violet)
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        b.banner.ifBlank { "open" },
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        color = if (b.tlsInfo != null) KaeruTokens.Cyan else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                AssistChip(
                                    onClick = { copyText(ctx, "Service Probe", "$targetIp $line") },
                                    label = { Text("Copy", fontSize = 13.sp) },
                                )
                            }
                        }
                    }
                }
            }

            // Passive mDNS / DNS-SD & SSDP / UPnP Services
            if (lanServices.isNotEmpty()) {
                item(key = "lan_services") {
                    LanServicesCard(services = lanServices, onPickIp = { targetIp = it })
                }
            }

            // Discovered LAN Hosts
            if (hosts.isNotEmpty()) {
                item(key = "lan_hosts") {
                    KaeruCard(accent = KaeruTokens.Cyan) {
                        SectionHeader("Discovered LAN Hosts", count = hosts.size, accent = KaeruTokens.Cyan) {
                            Text("Tap to target", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            hosts.forEach { h ->
                                AssistChip(onClick = { targetIp = h }, label = { Text(h, fontFamily = FontFamily.Monospace, fontSize = 11.sp) })
                            }
                        }
                    }
                }
            }

            // ARP Neighbors
            if (arp.isNotEmpty()) {
                item(key = "lan_arp") {
                    KaeruCard(accent = if (arpAudit.alerts.isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Violet) {
                        SectionHeader("ARP Neighbors", count = arp.size, accent = KaeruTokens.Violet) {
                            StatusPill(
                                if (arpAudit.alerts.isEmpty()) "ARP Clean" else "${arpAudit.alerts.size} Alert(s)",
                                if (arpAudit.alerts.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        arp.forEach { a ->
                            val isFlagged = a.mac.uppercase() in flaggedArpMacs
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Use as target", role = Role.Button) { targetIp = a.ip }.padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        a.ip,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp,
                                        color = if (isFlagged) KaeruTokens.Crimson else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        "${a.mac} · ${a.vendor}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = if (isFlagged) KaeruTokens.Amber else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isFlagged) {
                                    StatusPill("DUP MAC", KaeruTokens.Crimson)
                                } else {
                                    StatusPill(a.iface, KaeruTokens.SlateMuted)
                                }
                            }
                        }
                    }
                }
            }

            // Local Network Interfaces
            item(key = "lan_ifaces") {
                KaeruCard {
                    SectionHeader("Local Network Interfaces", count = ifaces.size, accent = KaeruTokens.Emerald)
                    Spacer(Modifier.height(6.dp))
                    ifaces.forEach { ni ->
                        val selected = selectedIfaceName == ni.name
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    if (ReconEngine.ipv4PrefixForInterface(ni) != null) selectInterface(ni)
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${ni.name}: ${ni.ips.joinToString(", ")}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = when {
                                    selected -> KaeruTokens.Cyan
                                    ni.isVpn -> KaeruTokens.Emerald
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) StatusPill("ACTIVE", KaeruTokens.Cyan)
                            else if (ni.isVpn) StatusPill("VPN/TUN", KaeruTokens.Emerald)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanArpAlertCard(alerts: List<ReconAnalyzers.ArpAlert>) {
    val hasHigh = alerts.any { it.severity == ReconAnalyzers.Severity.HIGH }
    val accent = if (hasHigh) KaeruTokens.Crimson else KaeruTokens.Amber
    KaeruCard(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, null, tint = accent, modifier = Modifier.size(18.dp))
            Text(
                "ARP SPOOFING / DUPLICATE-MAC DETECTOR (${alerts.size})",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                color = accent,
            )
        }
        alerts.forEach { a ->
            val col = if (a.severity == ReconAnalyzers.Severity.HIGH) KaeruTokens.Crimson else KaeruTokens.Amber
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusPill(a.severity.name, col)
                StatusPill(a.title, col)
            }
            Text(a.detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanServicesCard(
    services: List<ReconAnalyzers.LanService>,
    onPickIp: (String) -> Unit,
) {
    KaeruCard(accent = KaeruTokens.Cyan) {
        SectionHeader("mDNS / DNS-SD & SSDP Services", count = services.size, accent = KaeruTokens.Cyan) {
            Text("Tap to target", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        services.forEach { s ->
            Column(
                modifier = Modifier.fillMaxWidth().clickable { onPickIp(s.ip) }.padding(vertical = 4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(s.protocol, if (s.protocol == "mDNS") KaeruTokens.Emerald else KaeruTokens.Violet)
                    Text(
                        s.name,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (s.port != null) "${s.ip}:${s.port}" else s.ip,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = KaeruTokens.Cyan,
                    )
                }
                Text(
                    s.serviceType,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.secondary,
                )
                if (s.detail.isNotBlank()) {
                    Text(
                        s.detail,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
