// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Infra OSINT tab: multi-provider DoH DNS (with reverse PTR, DKIM/MTA-STS/BIMI/TLSA/DNSSEC),
// selectable RDAP/RIR/ASN, BGP/InternetDB/RIPEstat/PeeringDB IP intel, multi-source subdomain
// discovery (crt.sh, HackerTarget, Wayback CDX, URLScan), HTTP/TLS & web surface audit, and Wayback.
package org.froggerpro.osint

import org.froggerpro.common.HeroArt
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.FeatureTile
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.MetricTile
import org.froggerpro.common.SavedTargetChip
import org.froggerpro.common.ScanPipeline
import org.froggerpro.common.ScanStep
import org.froggerpro.common.ScoreRing
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill
import org.froggerpro.common.StepState
import org.froggerpro.common.SuiteSendChip

private const val STEP_DNS = "dns"
private const val STEP_RDAP = "rdap"
private const val STEP_IP = "ip_bgp"
private const val STEP_SUB = "subdomains"
private const val STEP_HTTP = "http"
private const val STEP_SURFACE = "surface"
private const val STEP_WAYBACK = "wayback"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DomainTab(
    target: String,
    onTargetChange: (String) -> Unit,
    useTor: Boolean,
    torUp: Boolean?,
    dohProviderId: String,
    onDohProviderChange: (String) -> Unit,
    onSwitchTab: (OsintTab) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val histPrefs = remember { ctx.getSharedPreferences("kaeru_osint_hist", Context.MODE_PRIVATE) }
    var keepHistory by remember { mutableStateOf(histPrefs.getBoolean("keep_history", false)) }
    var showHistory by remember { mutableStateOf(keepHistory && histPrefs.getBoolean("show_recent", true)) }
    var hideDetails by tabPreference("infra_hide")
    var showHints by tabPreference("infra_hints", true)

    // Selectable OSINT sources & tool configs
    val dohProvider = remember(dohProviderId) { DohProvider.fromId(dohProviderId) }
    var dnsProfileId by tabStringPreference("infra_dns_profile", DnsProfile.STANDARD.id)
    val dnsProfile = remember(dnsProfileId) { DnsProfile.fromId(dnsProfileId) }
    var rdapServerId by tabStringPreference("infra_rdap_server", RdapServer.AUTO.id)
    val rdapServer = remember(rdapServerId) { RdapServer.fromId(rdapServerId) }
    var subSourceIds by tabSetPreference("infra_sub_sources", SubdomainSource.DEFAULT_IDS)
    val subSources = remember(subSourceIds) { SubdomainSource.fromIds(subSourceIds) }
    var ipSourceIds by tabSetPreference("infra_ip_sources", IpIntelSource.DEFAULT_IDS)
    val ipSources = remember(ipSourceIds) { IpIntelSource.fromIds(ipSourceIds) }
    var webProbeIds by tabSetPreference("infra_web_probes", WebProbe.DEFAULT_IDS)
    val webProbes = remember(webProbeIds) { WebProbe.fromIds(webProbeIds) }
    var pipelineIds by tabSetPreference("infra_pipeline", InfraPipelineModule.DEFAULT_IDS)
    var httpUseGet by tabPreference("infra_http_get", false)

    var history by remember {
        mutableStateOf((histPrefs.getString("targets", "") ?: "").split("\n").filter { it.isNotBlank() })
    }
    var running by remember { mutableIntStateOf(0) }
    val busy = running > 0
    var dns by remember { mutableStateOf<OsintEngine.DnsReport?>(null) }
    var rdap by remember { mutableStateOf<OsintEngine.RdapReport?>(null) }
    var ipIntel by remember { mutableStateOf<OsintEngine.IpIntelReport?>(null) }
    var crt by remember { mutableStateOf<OsintEngine.CrtReport?>(null) }
    var http by remember { mutableStateOf<OsintEngine.HttpAudit?>(null) }
    var footprint by remember { mutableStateOf<OsintEngine.WebFootprintReport?>(null) }
    var wayback by remember { mutableStateOf<OsintEngine.WaybackReport?>(null) }
    var subFilter by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf<Map<String, StepState>>(emptyMap()) }
    val kind = remember(target) { detectTargetKind(target) }
    val hasResults = dns != null || rdap != null || ipIntel != null || http != null || crt != null || footprint != null || wayback != null

    fun recordTarget(t: String) {
        val clean = t.trim()
        if (!keepHistory || clean.isEmpty()) return
        val next = (listOf(clean) + history.filterNot { it.equals(clean, ignoreCase = true) }).take(8)
        history = next
        histPrefs.edit().putString("targets", next.joinToString("\n")).apply()
    }

    fun clearResults() {
        dns = null; rdap = null; ipIntel = null; crt = null; http = null; footprint = null; wayback = null
        subFilter = ""; steps = emptyMap()
    }

    suspend fun <T> runStep(key: String, block: suspend () -> T, failed: (T) -> Boolean): T? {
        steps = steps + (key to StepState.RUNNING)
        running++
        return try {
            val r = block()
            steps = steps + (key to if (failed(r)) StepState.FAILED else StepState.DONE)
            r
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            steps = steps + (key to StepState.FAILED)
            null
        } finally {
            running = (running - 1).coerceAtLeast(0)
        }
    }

    fun launchDns(t: String) = scope.launch {
        dns = runStep(STEP_DNS, { OsintEngine.lookupDns(t, useTor, dohProvider, dnsProfile) }) { it.error != null }
    }
    fun launchRdap(t: String) = scope.launch {
        rdap = runStep(STEP_RDAP, { OsintEngine.lookupRdap(t, useTor, rdapServer) }) { it.error != null }
    }
    fun launchIpIntel(t: String) = scope.launch {
        ipIntel = runStep(STEP_IP, { OsintEngine.lookupIpIntel(t, useTor, ipSources, dohProvider) }) { it.error != null }
    }
    fun launchSubdomains(t: String) = scope.launch {
        crt = runStep(STEP_SUB, { OsintEngine.lookupSubdomains(t, useTor, subSources) }) { it.error != null }
    }
    fun launchHttp(t: String) = scope.launch {
        http = runStep(STEP_HTTP, { OsintEngine.auditHttpTls(t, useTor, httpUseGet) }) { it.error != null }
    }
    fun launchSurface(t: String) = scope.launch {
        footprint = runStep(STEP_SURFACE, { OsintEngine.auditWebFootprint(t, useTor, webProbes) }) { it.error != null }
    }
    fun launchWayback(t: String) = scope.launch {
        wayback = runStep(STEP_WAYBACK, { OsintEngine.lookupWayback(t, useTor) }) { it.error != null }
    }

    fun runFullPassive(t: String) {
        val clean = t.trim()
        if (clean.isEmpty()) return
        recordTarget(clean)
        clearResults()
        val chosen = pipelineIds.ifEmpty { InfraPipelineModule.DEFAULT_IDS }
        val pending = linkedMapOf<String, StepState>()
        val isAsn = parseAsn(clean) != null
        val isIp = OsintEngine.isIpAddress(OsintEngine.extractHost(clean))
        if (InfraPipelineModule.DNS.id in chosen && !isAsn) pending[STEP_DNS] = StepState.PENDING
        if (InfraPipelineModule.RDAP.id in chosen) pending[STEP_RDAP] = StepState.PENDING
        if (InfraPipelineModule.IP_BGP.id in chosen) pending[STEP_IP] = StepState.PENDING
        if (InfraPipelineModule.SUBDOMAINS.id in chosen && !isAsn && !isIp) pending[STEP_SUB] = StepState.PENDING
        if (InfraPipelineModule.HTTP_TLS.id in chosen && !isAsn) pending[STEP_HTTP] = StepState.PENDING
        if (InfraPipelineModule.WEB_SURFACE.id in chosen && !isAsn) pending[STEP_SURFACE] = StepState.PENDING
        if (InfraPipelineModule.WAYBACK.id in chosen && !isAsn) pending[STEP_WAYBACK] = StepState.PENDING
        steps = pending
        if (STEP_DNS in pending) launchDns(clean)
        if (STEP_RDAP in pending) launchRdap(clean)
        if (STEP_IP in pending) launchIpIntel(clean)
        if (STEP_SUB in pending) launchSubdomains(clean)
        if (STEP_HTTP in pending) launchHttp(clean)
        if (STEP_SURFACE in pending) launchSurface(clean)
        if (STEP_WAYBACK in pending) launchWayback(clean)
    }

    fun toggleId(current: Set<String>, id: String): Set<String> =
        if (id in current && current.size > 1) current - id else current + id

    TabOptions("Infra", "${dohProvider.label} · ${dnsProfile.label} · ${subSources.size} sub") {
        OptionSection("DoH Resolver", dohProvider.subtitle)
        OptionList(DohProvider.values().map { it.label }, dohProvider.label) { picked ->
            DohProvider.values().firstOrNull { it.label == picked }?.let { onDohProviderChange(it.id) }
        }
        OptionSection("DNS Query Profile", "Record types + reverse PTR for IPs + DKIM/MTA-STS/BIMI/TLSA")
        OptionList(DnsProfile.values().map { it.label }, dnsProfile.label) { picked ->
            DnsProfile.values().firstOrNull { it.label == picked }?.let { dnsProfileId = it.id }
        }
        OptionSection("RDAP / WHOIS Registry", "Supports domains, IPs, and ASNs (e.g. AS13335)")
        OptionList(RdapServer.values().map { it.label }, rdapServer.label) { picked ->
            RdapServer.values().firstOrNull { it.label == picked }?.let { rdapServerId = it.id }
        }
        OptionSection("Subdomain Discovery Sources", "Aggregated & deduplicated across selected feeds")
        OptionMultiChips(SubdomainSource.values().map { it.id to it.label }, subSourceIds) { id ->
            subSourceIds = toggleId(subSourceIds, id)
        }
        OptionSection("BGP / ASN & IP Intel Sources", "Ports/CVEs (InternetDB), BGP/Geo/Abuse (RIPEstat), PeeringDB")
        OptionMultiChips(IpIntelSource.values().map { it.id to it.label }, ipSourceIds) { id ->
            ipSourceIds = toggleId(ipSourceIds, id)
        }
        OptionSection("Web Surface & HTTP Probes", "Passive text fetch only — zero JavaScript execution")
        OptionMultiChips(WebProbe.values().map { it.id to it.label }, webProbeIds) { id ->
            webProbeIds = toggleId(webProbeIds, id)
        }
        OptionSwitch("Use GET instead of HEAD for HTTP/TLS", httpUseGet) { httpUseGet = it }
        OptionSection("Full Passive Pipeline Modules", "Choose which tools run when tapping Full Passive")
        OptionMultiChips(InfraPipelineModule.values().map { it.id to it.label }, pipelineIds) { id ->
            pipelineIds = toggleId(pipelineIds, id)
        }
        OptionSection("Privacy & History", "Recent entries stay on device. Selecting one only fills the field.")
        OptionSwitch("Remember future entries", keepHistory) {
            keepHistory = it
            showHistory = it
            histPrefs.edit().putBoolean("keep_history", it).apply()
        }
        OptionSwitch("Show recent entries", showHistory) {
            showHistory = it
            histPrefs.edit().putBoolean("show_recent", it).apply()
        }
        OptionSwitch("Show input suggestions", showHints) { showHints = it }
        OptionSwitch("Hide results", hideDetails) { hideDetails = it }
        OutlinedButton(enabled = history.isNotEmpty(), onClick = {
            history = emptyList()
            histPrefs.edit().remove("targets").apply()
        }) { Text("Clear saved history (${history.size})") }
        OutlinedButton(enabled = !busy, onClick = { onTargetChange(""); clearResults() }) { Text("Clear current view") }
    }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text("Domain, host, IP, or ASN (e.g. AS13335)") },
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    SavedTargetChip(hostOnly = true) {
        if (it != target) clearResults()
        onTargetChange(it)
    }
    if (showHints && kind != null) {
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusPill(stringResource(R.string.detected_as, stringResource(kind.labelRes)), KaeruTokens.Cyan)
            val suggestion = when (kind) {
                TargetKind.EMAIL, TargetKind.HANDLE, TargetKind.HASH, TargetKind.JWT, TargetKind.CVE, TargetKind.CRYPTO -> R.string.suggest_identity to OsintTab.IDENTITY
                TargetKind.URL -> R.string.suggest_url to OsintTab.URL_CODEC
                else -> null
            }
            if (suggestion != null) {
                Text(
                    stringResource(suggestion.first),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                AssistChip(onClick = { onSwitchTab(suggestion.second) }, label = { Text(stringResource(R.string.go), fontSize = 13.sp) })
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !busy && target.isNotBlank(),
            onClick = { runFullPassive(target) },
        ) { Text(stringResource(R.string.full_passive)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchDns(target.trim()) },
        ) { Text(stringResource(R.string.doh_dns)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchRdap(target.trim()) },
        ) { Text(stringResource(R.string.rdap)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchIpIntel(target.trim()) },
        ) { Text("BGP / Ports") }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchSubdomains(target.trim()) },
        ) { Text("Subdomains (${subSources.size})") }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchHttp(target.trim()) },
        ) { Text(stringResource(R.string.http_tls)) }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchSurface(target.trim()) },
        ) { Text("Web Surface") }
        OutlinedButton(
            enabled = !busy && target.isNotBlank(),
            onClick = { recordTarget(target); launchWayback(target.trim()) },
        ) { Text("Wayback") }
        if (hasResults && !hideDetails) {
            AssistChip(
                onClick = {
                    val md = buildMarkdownDossier(target.ifBlank { "target" }, dns, rdap, http, crt, ipIntel, footprint, wayback)
                    copyText(ctx, "OSINT Markdown Dossier", md)
                },
                label = { Text("Export MD", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
            )
            AssistChip(
                onClick = {
                    val md = buildMarkdownDossier(target.ifBlank { "target" }, dns, rdap, http, crt, ipIntel, footprint, wayback)
                    val note = "[${target.trim()}]\n$md"
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { runCatching { Casebook.append(ctx, note) }.isSuccess }
                        Toast.makeText(ctx, if (saved) "Saved to Casebook" else "Unable to save to Casebook", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Save Case", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.Bookmark, null) },
            )
            SuiteSendChip(text = { target.trim() }, subject = "OSINT target", enabled = target.isNotBlank())
            AssistChip(
                onClick = {
                    val md = buildMarkdownDossier(target.ifBlank { "target" }, dns, rdap, http, crt, ipIntel, footprint, wayback)
                    if (!KaeruSuite.sendTextToApp(ctx, KaeruSuite.PKG_FILES, md, subject = "osint_${target.trim().take(40)}")) {
                        Toast.makeText(ctx, "KaeruFiles not installed", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Encrypt (.kaeru)", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.Lock, null) },
            )
            AssistChip(
                enabled = !busy,
                onClick = { clearResults() },
                label = { Text(stringResource(R.string.clear_results), fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
            )
        }
        if (target.isNotBlank()) {
            AssistChip(
                onClick = { shareTarget(ctx, target) },
                label = { Text(stringResource(R.string.share)) },
                leadingIcon = { Icon(Icons.Filled.Share, null) },
            )
        }
    }
    if (steps.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        val labels = mapOf(
            STEP_DNS to stringResource(R.string.step_dns),
            STEP_RDAP to stringResource(R.string.step_rdap),
            STEP_IP to "BGP/IP",
            STEP_SUB to "Subs",
            STEP_HTTP to stringResource(R.string.step_http),
            STEP_SURFACE to "Surface",
            STEP_WAYBACK to "Wayback",
        )
        val order = listOf(STEP_DNS, STEP_RDAP, STEP_IP, STEP_SUB, STEP_HTTP, STEP_SURFACE, STEP_WAYBACK)
        ScanPipeline(order.mapNotNull { k -> steps[k]?.let { ScanStep(labels.getValue(k), it) } })
    }
    Spacer(Modifier.height(8.dp))
    if (hideDetails) {
        OutlinedButton(onClick = { hideDetails = false }) { Text("Show results") }
        return
    }
    val graphNodes = remember(dns, crt, ipIntel) { extractEntityNodes(dns, crt, ipIntel) }
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (!hasResults && !busy) {
                item(key = "hero") {
                    HeroPanel(
                        eyebrow = "",
                        title = "Who is behind it?",
                        body = "Enter a domain, IP address or network above. DNS, registration, open ports, subdomains, web headers and archived pages come from public sources.",
                        art = HeroArt.STANCE,
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when {
                                useTor && torUp == false -> StatusPill(stringResource(R.string.route_tor_down), KaeruTokens.Crimson)
                                useTor -> StatusPill(stringResource(R.string.route_tor), KaeruTokens.Emerald)
                                else -> StatusPill(stringResource(R.string.route_direct), KaeruTokens.Amber)
                            }
                            StatusPill("DoH · ${dohProvider.label}", KaeruTokens.Cyan)
                            StatusPill("RDAP · ${rdapServer.label}", KaeruTokens.Violet)
                        }
                    }
                }
                if (showHistory && history.isNotEmpty()) {
                    item(key = "recent_h") { SectionHeader(stringResource(R.string.recent_targets), count = history.size) }
                    item(key = "recent") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            history.forEach { h ->
                                AssistChip(
                                    onClick = { clearResults(); onTargetChange(h) },
                                    label = { Text(h, fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                                )
                            }
                        }
                    }
                }
                item(key = "lookalikes_idle") { LookalikeCard(target, useTor, torUp, dohProvider) }
                item(key = "modules_h") { SectionHeader(stringResource(R.string.modules)) }
                item(key = "modules") {
                    val tiles = listOf(
                        Triple(Icons.Filled.Dns, "Multi-DoH DNS", "${dohProvider.label} · ${dnsProfile.label} + PTR/DKIM"),
                        Triple(Icons.Filled.Hub, "BGP / Ports / CVEs", "InternetDB, RIPEstat RPKI/Abuse, PeeringDB"),
                        Triple(Icons.Filled.VerifiedUser, "Multi-Source Subs", "crt.sh, HackerTarget, Wayback, URLScan"),
                        Triple(Icons.Filled.Public, "Web Surface & TLS", "Headers, cert chain, robots/security.txt, stack"),
                        Triple(Icons.Filled.History, "Wayback Timeline", "Historical snapshots & archive links"),
                        Triple(Icons.Filled.Badge, "RDAP / WHOIS / ASN", "${rdapServer.label} domains, IPs & ASNs"),
                        Triple(Icons.Filled.PersonSearch, "Identity & IOCs", "${OsintEngine.PLATFORMS.size} social & dev sites, PGP/email, CVE/BTC"),
                        Triple(Icons.Filled.Link, "URL & CyberChef", "Anatomy, unwrapper, defang, 12 codecs"),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tiles.chunked(2).forEachIndexed { row, pair ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEachIndexed { col, (icon, title, sub) ->
                                    val idx = row * 2 + col
                                    FeatureTile(
                                        icon = icon,
                                        title = title,
                                        subtitle = sub,
                                        accent = if (idx >= 6) KaeruTokens.Violet else KaeruTokens.Emerald,
                                        modifier = Modifier.weight(1f),
                                        onClick = when (idx) {
                                            6 -> { { onSwitchTab(OsintTab.IDENTITY) } }
                                            7 -> { { onSwitchTab(OsintTab.URL_CODEC) } }
                                            else -> null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (hasResults) {
                item(key = "summary") {
                    val recCount = dns?.records?.values?.sumOf { it.size } ?: 0
                    val ipCount = (dns?.records?.get("A").orEmpty() + dns?.records?.get("AAAA").orEmpty()).size
                    val hdr = http?.securityAudit.orEmpty()
                    val hdrScore = if (hdr.isEmpty()) null else hdr.count { it.second } * 100 / hdr.size
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        SectionHeader(stringResource(R.string.summary))
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (hdrScore != null) {
                                ScoreRing(score = hdrScore, label = "HEADERS", subtitle = "${hdr.count { it.second }}/${hdr.size}", size = 88.dp)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MetricTile(stringResource(R.string.m_records), "$recCount", KaeruTokens.Emerald, Icons.Filled.Dns, Modifier.weight(1f))
                                    MetricTile(stringResource(R.string.m_ips), if (ipCount > 0) "$ipCount" else (ipIntel?.resolvedIp?.let { "1" } ?: "0"), KaeruTokens.Cyan, Icons.Filled.Language, Modifier.weight(1f))
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MetricTile(stringResource(R.string.m_subdomains), crt?.subdomains?.size?.toString() ?: "–", KaeruTokens.Violet, Icons.Filled.VerifiedUser, Modifier.weight(1f))
                                    val portCount = ipIntel?.ports?.size
                                    if (portCount != null && portCount > 0) {
                                        MetricTile("Open Ports", "$portCount", if (ipIntel?.vulns.orEmpty().isNotEmpty()) KaeruTokens.Crimson else KaeruTokens.Amber, Icons.Filled.Hub, Modifier.weight(1f))
                                    } else {
                                        val code = http?.statusCode
                                        MetricTile(
                                            stringResource(R.string.m_http),
                                            if (code == null || code <= 0) "–" else "$code",
                                            when {
                                                code == null || code <= 0 -> KaeruTokens.SlateMuted
                                                code < 400 -> KaeruTokens.Emerald
                                                else -> KaeruTokens.Amber
                                            },
                                            Icons.Filled.Lock,
                                            Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (graphNodes.isNotEmpty()) {
                item(key = "entity_graph") {
                    EntityGraphCard(
                        rootTarget = target.ifBlank { dns?.domain ?: ipIntel?.target ?: "target" },
                        nodes = graphNodes,
                        onPivot = { pivot ->
                            onTargetChange(pivot)
                            runFullPassive(pivot)
                        },
                    )
                }
            }
            ipIntel?.let { ip ->
                item(key = "ip_intel") {
                    KaeruCard(accent = if (ip.error != null) KaeruTokens.Crimson else if (ip.vulns.isNotEmpty()) KaeruTokens.Amber else KaeruTokens.Cyan) {
                        SectionHeader("BGP / ASN & IP Intelligence", accent = KaeruTokens.Cyan) {
                            StatusPill(ip.target, KaeruTokens.Cyan)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (ip.error != null) Text(ip.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ip.asn?.let { StatusPill(it, KaeruTokens.Cyan) }
                            ip.rpkiStatus?.let { st ->
                                val c = when (st.lowercase()) {
                                    "valid" -> KaeruTokens.Emerald
                                    "invalid" -> KaeruTokens.Crimson
                                    else -> KaeruTokens.Amber
                                }
                                StatusPill("RPKI: ${st.uppercase()}", c)
                            }
                            ip.tags.forEach { StatusPill(it.uppercase(), KaeruTokens.Violet) }
                        }
                        if (ip.ports.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("Open Ports (Shodan InternetDB)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Amber)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                ip.ports.forEach { p -> StatusPill(":$p", KaeruTokens.Amber) }
                            }
                        }
                        if (ip.vulns.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("Known CVEs (tap to look up in Identity)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Crimson)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                ip.vulns.take(20).forEach { cve ->
                                    AssistChip(
                                        onClick = { onTargetChange(cve); onSwitchTab(OsintTab.IDENTITY) },
                                        label = { Text(cve, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = KaeruTokens.Crimson) },
                                    )
                                }
                            }
                        }
                        ip.fields.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        if (ip.hostnames.isNotEmpty()) KvRow("Hostnames", ip.hostnames.joinToString("\n"), onCopy = { copyText(ctx, "hostnames", ip.hostnames.joinToString("\n")) })
                        if (ip.cpes.isNotEmpty()) KvRow("CPEs", ip.cpes.joinToString("\n"), onCopy = { copyText(ctx, "CPEs", ip.cpes.joinToString("\n")) })
                        if (ip.warnings.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(ip.warnings.joinToString(" · "), fontSize = 13.sp, color = KaeruTokens.Amber)
                        }
                    }
                }
            }
            dns?.let { d ->
                item(key = "dns") {
                    KaeruCard(accent = if (d.error != null) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                        SectionHeader("DNS over HTTPS", count = d.records.values.sumOf { it.size }, accent = KaeruTokens.Emerald) {
                            StatusPill("${d.provider} · ${d.profile}", KaeruTokens.Emerald)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (d.error != null) Text(d.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        if (d.services.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                d.services.forEach { svc -> StatusPill(svc, KaeruTokens.Violet) }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        if (d.localIps.isNotEmpty()) KvRow("System Resolver", d.localIps.joinToString(", "))
                        if (d.records.isEmpty() && d.error == null) Text(stringResource(R.string.no_records_returned), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        d.records.forEach { (type, recs) ->
                            KvRow(
                                key = "$type · ${recs.size}",
                                value = recs.joinToString("\n") { "${it.data} (TTL ${it.ttl})" },
                                onCopy = { copyText(ctx, "$type records", recs.joinToString("\n") { it.data }) },
                            )
                        }
                    }
                }
            }
            if (hasResults) item(key = "lookalikes") { LookalikeCard(target, useTor, torUp, dohProvider) }
            rdap?.let { r ->
                item(key = "rdap") {
                    KaeruCard(accent = if (r.error != null) KaeruTokens.Crimson else KaeruTokens.Violet) {
                        SectionHeader("RDAP / WHOIS", accent = KaeruTokens.Violet) {
                            StatusPill(r.server, KaeruTokens.Violet)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (r.error != null) Text(r.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        r.fields.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                    }
                }
            }
            http?.let { h ->
                item(key = "http") {
                    val httpAccent = when {
                        h.error != null -> KaeruTokens.Crimson
                        h.statusCode in 200..299 -> KaeruTokens.Emerald
                        else -> KaeruTokens.Amber
                    }
                    KaeruCard(accent = httpAccent) {
                        SectionHeader("HTTP & TLS Audit", accent = httpAccent) {
                            StatusPill("${h.statusCode} ${h.statusMsg}".trim(), httpAccent)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (h.error != null) Text(h.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        KvRow("Final URL", h.finalUrl, onCopy = { copyText(ctx, "final URL", h.finalUrl) })
                        if (h.techHints.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                h.techHints.forEach { StatusPill(it, KaeruTokens.Cyan) }
                            }
                        }
                        if (h.securityAudit.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.security_headers), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                h.securityAudit.forEach { (name, ok) ->
                                    StatusPill((if (ok) "✓ " else "✗ ") + name, if (ok) KaeruTokens.Emerald else KaeruTokens.Crimson)
                                }
                            }
                        }
                        if (h.interestingHeaders.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("Server & Exposure Headers", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                            h.interestingHeaders.forEach { (k, v) -> KvRow(k, v) }
                        }
                        if (h.tls.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.tls_certificate_chain), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
                            h.tls.forEach { (k, v) -> KvRow(k, v) }
                        }
                    }
                }
            }
            footprint?.let { f ->
                item(key = "footprint") {
                    KaeruCard(accent = if (f.error != null) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                        SectionHeader("Web Surface & Well-Known", accent = KaeruTokens.Cyan) {
                            StatusPill(f.origin.removePrefix("https://").removePrefix("http://"), KaeruTokens.Cyan)
                        }
                        Spacer(Modifier.height(6.dp))
                        if (f.error != null) Text(f.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        if (f.probeStatuses.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                f.probeStatuses.forEach { (lbl, st) ->
                                    val ok = st.startsWith("HTTP 2")
                                    StatusPill("$lbl: $st", if (ok) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        if (f.techStack.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                f.techStack.forEach { StatusPill(it, KaeruTokens.Cyan) }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        f.pageMeta.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        if (f.securityTxt.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("security.txt", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = KaeruTokens.Emerald)
                            f.securityTxt.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        }
                        if (f.mtaSts.isNotEmpty()) {
                            KvRow("mta-sts.txt", f.mtaSts.joinToString("\n"))
                        }
                        if (f.robotsEntries.isNotEmpty()) {
                            KvRow("robots.txt (${f.robotsEntries.size})", f.robotsEntries.joinToString("\n"), onCopy = { copyText(ctx, "robots.txt", f.robotsEntries.joinToString("\n")) })
                        }
                        if (f.sitemapUrls.isNotEmpty()) {
                            KvRow("sitemap.xml (${f.sitemapUrls.size} sample)", f.sitemapUrls.joinToString("\n"), onCopy = { copyText(ctx, "sitemap URLs", f.sitemapUrls.joinToString("\n")) })
                        }
                    }
                }
            }
            crt?.let { c ->
                item(key = "subdomains") {
                    KaeruCard(accent = if (c.error != null) KaeruTokens.Crimson else KaeruTokens.Violet) {
                        SectionHeader("Subdomain Discovery", count = c.subdomains.size, accent = KaeruTokens.Violet)
                        Spacer(Modifier.height(6.dp))
                        if (c.error != null) Text(c.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        if (c.bySource.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                c.bySource.forEach { (src, cnt) -> StatusPill("$src: $cnt", KaeruTokens.Violet) }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        if (c.warnings.isNotEmpty()) {
                            Text(c.warnings.joinToString(" · "), fontSize = 13.sp, color = KaeruTokens.Amber)
                            Spacer(Modifier.height(4.dp))
                        }
                        if (c.subdomains.isNotEmpty()) {
                            val filtered = if (subFilter.isBlank()) c.subdomains else c.subdomains.filter { it.contains(subFilter, ignoreCase = true) }
                            OutlinedTextField(
                                value = subFilter,
                                onValueChange = { subFilter = it },
                                label = { Text("Filter ${c.subdomains.size} subdomains (${filtered.size} shown)") },
                                shape = RoundedCornerShape(14.dp),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(4.dp))
                            AssistChip(
                                onClick = { copyText(ctx, "subdomains", filtered.joinToString("\n")) },
                                label = { Text(stringResource(R.string.copy_1_s_subdomains, filtered.size)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF1C1C23))
                                    .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                                    .padding(10.dp),
                            ) {
                                Text(
                                    filtered.take(200).joinToString("\n") { sub ->
                                        val tags = c.hostSources[sub]?.joinToString("+").orEmpty()
                                        if (tags.isNotBlank() && c.bySource.size > 1) "$sub  [$tags]" else sub
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
            wayback?.let { w ->
                item(key = "wayback") {
                    KaeruCard(accent = if (w.error != null) KaeruTokens.Crimson else KaeruTokens.Emerald) {
                        SectionHeader("Wayback Archive Timeline", count = w.snapshots.size, accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        if (w.error != null) Text(w.error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                        if (w.snapshots.isEmpty() && w.error == null) {
                            Text("No archived snapshots returned by Wayback CDX.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (w.snapshots.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill("First: ${w.snapshots.first().dateLabel}", KaeruTokens.Cyan)
                                StatusPill("Latest: ${w.snapshots.last().dateLabel}", KaeruTokens.Emerald)
                            }
                            Spacer(Modifier.height(6.dp))
                            w.snapshots.reversed().take(20).forEach { snap ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${snap.dateLabel} · HTTP ${snap.statusCode} · ${snap.mimeType}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(snap.originalUrl, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                    }
                                    IconButton(onClick = { copyText(ctx, "Wayback URL", snap.archiveUrl) }) {
                                        Icon(Icons.Filled.ContentCopy, "Copy archive URL")
                                    }
                                    IconButton(onClick = { openHttpUrl(ctx, snap.archiveUrl) }) {
                                        Icon(Icons.Filled.OpenInBrowser, "Open archive", tint = KaeruTokens.Cyan)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
