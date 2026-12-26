// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Identity & IOC OSINT tab: 50 selectable Social Media, Fediverse, Dev & Gaming username platforms
// with JSON + OpenGraph metadata extraction, Social Media direct-profile & dork pivot matrix,
// custom Fediverse instance, deep multi-source email intelligence (DNS auth, Gravatar, OpenPGP/
// Ubuntu keyservers, GitHub, EmailRep), offline & opt-in online IOC enrichment (CVE, IP, ASN,
// BTC, MAC), bulk IOC extractor, and offline RFC 5322 email header analyzer.
package org.froggerpro.osint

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.froggerpro.common.BarSegment
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruSuite
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.SegmentedBar
import org.froggerpro.common.StatusPill
import org.froggerpro.common.SuiteSendChip

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IdentityTab(
    target: String,
    onTargetChange: (String) -> Unit,
    useTor: Boolean,
    torUp: Boolean?,
    dohProvider: DohProvider,
    onPivotInfra: (String) -> Unit,
    onPivotUrl: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf<List<OsintEngine.ProfileHit>>(emptyList()) }
    var emailIntel by remember { mutableStateOf<OsintEngine.EmailIntel?>(null) }
    var iocInfo by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var onlineIoc by remember { mutableStateOf<OsintEngine.OnlineIocReport?>(null) }
    var bulkIocs by remember { mutableStateOf<OsintAnalyzers.ExtractedIocs?>(null) }
    var headerReport by remember { mutableStateOf<OsintAnalyzers.EmailHeaderReport?>(null) }
    var showWorkbenchPanel by remember { mutableStateOf<String?>(null) } // null | "bulk" | "headers"
    var workbenchText by remember { mutableStateOf("") }
    var showSocialPivots by remember { mutableStateOf(false) }
    var onlyFound by remember { mutableStateOf(false) }
    var categoryFilter by remember { mutableStateOf<PlatformCategory?>(null) }
    val kind = remember(target) { detectTargetKind(target) }

    // Selectable OSINT sources (v2 key auto-enables new Social Media platforms on existing installs)
    val allPlatformNames = remember { OsintEngine.PLATFORMS.map { it.name }.toSet() }
    val socialPlatformNames = remember {
        OsintEngine.PLATFORMS.filter { it.category == PlatformCategory.MAINSTREAM_SOCIAL }.map { it.name }.toSet()
    }
    var selectedPlatforms by tabSetPreference("id_platforms_v2", allPlatformNames)
    var dorkEngineId by tabStringPreference("dorks_engine", SearchEngine.DUCKDUCKGO.id)
    val searchEngine = remember(dorkEngineId) { SearchEngine.fromId(dorkEngineId) }
    var customFediverse by remember { mutableStateOf("") }
    var emailSourceIds by tabSetPreference("id_email_sources", EmailSource.DEFAULT_IDS)
    val emailSources = remember(emailSourceIds) { EmailSource.fromIds(emailSourceIds) }
    var iocSourceIds by tabSetPreference("id_ioc_sources", IocOnlineSource.DEFAULT_IDS)
    val iocSources = remember(iocSourceIds) { IocOnlineSource.fromIds(iocSourceIds) }

    // Privacy & display preferences
    var maskEntry by tabPreference("maskEntry", false)
    var localOnly by tabPreference("localOnly", false)
    var hideResults by tabPreference("hideResults", false)

    val activePlatformCount = remember(selectedPlatforms, customFediverse) {
        OsintEngine.PLATFORMS.count { it.name in selectedPlatforms } + if (customFediverse.isNotBlank()) 1 else 0
    }
    val hasResults = iocInfo.isNotEmpty() || emailIntel != null || profiles.isNotEmpty() || onlineIoc != null || bulkIocs != null || headerReport != null || showSocialPivots

    fun toggleSet(current: Set<String>, id: String): Set<String> =
        if (id in current && current.size > 1) current - id else current + id

    TabOptions("Identity", "$activePlatformCount sites · ${emailSources.size} email · ${iocSources.size} IOC") {
        OptionSection("Username & Social Media Platforms ($activePlatformCount / ${OsintEngine.PLATFORMS.size} selected)", "Public Social Media, Fediverse, Dev & Gaming endpoints with metadata extraction")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { selectedPlatforms = allPlatformNames }) { Text("All (${OsintEngine.PLATFORMS.size})") }
            for (cat in PlatformCategory.values()) {
                val catNames = OsintEngine.PLATFORMS.filter { it.category == cat }.map { it.name }.toSet()
                TextButton(onClick = { selectedPlatforms = catNames }) { Text(cat.label) }
            }
        }
        OptionMultiChips(
            OsintEngine.PLATFORMS.map { it.name to it.name },
            selectedPlatforms,
        ) { name -> selectedPlatforms = toggleSet(selectedPlatforms, name) }
        OutlinedTextField(
            value = customFediverse,
            onValueChange = { customFediverse = it.take(80) },
            label = { Text("Custom Mastodon / Fediverse host (session only)") },
            placeholder = { Text("e.g. chaos.social") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OptionSection("Email OSINT Sources", "DNS auth, Gravatar profile, PGP keyservers, GitHub & EmailRep")
        OptionMultiChips(EmailSource.values().map { it.id to it.label }, emailSourceIds) { id ->
            emailSourceIds = toggleSet(emailSourceIds, id)
        }

        OptionSection("Online IOC Enrichment Sources", "Used by Online IOC for CVE, IP, ASN, BTC & MAC lookups")
        OptionMultiChips(IocOnlineSource.values().map { it.id to it.label }, iocSourceIds) { id ->
            iocSourceIds = toggleSet(iocSourceIds, id)
        }

        OptionSection("Privacy & Display", "These choices affect this tab. Already started requests can finish.")
        OptionSwitch("Mask text while typing", maskEntry) { maskEntry = it }
        OptionSwitch("Hide results", hideResults) { hideResults = it }
        OptionSwitch("Disable online actions", localOnly) { localOnly = it }
        OutlinedButton(enabled = !busy, onClick = {
            onTargetChange("")
            profiles = emptyList()
            iocInfo = emptyList()
            emailIntel = null
            onlineIoc = null
            bulkIocs = null
            headerReport = null
            onlyFound = false
        }) { Text("Clear input and results") }
    }

    fun work(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Lookup failed", Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        visualTransformation = if (maskEntry) PasswordVisualTransformation() else VisualTransformation.None,
        label = { Text("Username, email, CVE, IP/CIDR, ASN, BTC, MAC, UUID, hash, or JWT") },
        shape = RoundedCornerShape(14.dp),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (kind != null) {
        Spacer(Modifier.height(6.dp))
        StatusPill(stringResource(R.string.detected_as, stringResource(kind.labelRes)), KaeruTokens.Violet)
    }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val emailFirst = kind == TargetKind.EMAIL
        val onlineIocFirst = kind == TargetKind.CVE || kind == TargetKind.CRYPTO
        val offlineFirst = kind == TargetKind.HASH || kind == TargetKind.JWT || kind == TargetKind.IPV4 || kind == TargetKind.IPV6 || kind == TargetKind.CIDR || kind == TargetKind.ASN
        val usernameAction = {
            work {
                profiles = OsintEngine.checkUsername(
                    rawHandle = target,
                    useTor = useTor,
                    selectedPlatformNames = selectedPlatforms,
                    customFediverseHost = customFediverse.takeIf { it.isNotBlank() },
                )
            }
        }
        val socialScanAction = {
            work {
                categoryFilter = PlatformCategory.MAINSTREAM_SOCIAL
                profiles = OsintEngine.checkUsername(
                    rawHandle = target,
                    useTor = useTor,
                    selectedPlatformNames = socialPlatformNames,
                    customFediverseHost = null,
                )
            }
        }
        val emailAction = { work { emailIntel = OsintEngine.inspectEmail(target, useTor, emailSources, dohProvider) } }
        val iocAction = { iocInfo = OsintEngine.classifyIoc(target) }
        val onlineIocAction = { work { onlineIoc = OsintEngine.lookupOnlineIoc(target, useTor, iocSources) } }

        if (emailFirst) Button(enabled = !localOnly && !busy, onClick = emailAction) { Text(stringResource(R.string.email_intel)) }
        if (onlineIocFirst) Button(enabled = !localOnly && !busy && target.isNotBlank(), onClick = onlineIocAction) { Text("Online IOC") }
        if (offlineFirst) Button(enabled = target.isNotBlank(), onClick = iocAction) { Text(stringResource(R.string.offline_ioc_jwt)) }
        if (!emailFirst && !offlineFirst && !onlineIocFirst) {
            Button(enabled = !localOnly && !busy && target.isNotBlank(), onClick = usernameAction) { Text("Username ($activePlatformCount)") }
        } else {
            OutlinedButton(enabled = !localOnly && !busy && target.isNotBlank(), onClick = usernameAction) { Text("Username ($activePlatformCount)") }
        }
        OutlinedButton(enabled = !localOnly && !busy && target.isNotBlank(), onClick = socialScanAction) { Text("Social (${socialPlatformNames.size})") }
        if (!emailFirst) OutlinedButton(enabled = !localOnly && !busy && target.contains('@'), onClick = emailAction) { Text(stringResource(R.string.email_intel)) }
        if (!offlineFirst) OutlinedButton(enabled = target.isNotBlank(), onClick = iocAction) { Text(stringResource(R.string.offline_ioc_jwt)) }
        if (!onlineIocFirst) OutlinedButton(enabled = !localOnly && !busy && target.isNotBlank(), onClick = onlineIocAction) { Text("Online IOC") }
        FilterChip(
            selected = showSocialPivots,
            onClick = { showSocialPivots = !showSocialPivots },
            label = { Text("Social Pivots", fontSize = 11.sp) },
        )
        AssistChip(
            onClick = { showWorkbenchPanel = if (showWorkbenchPanel == "bulk") null else "bulk" },
            label = { Text("Bulk Extract", fontSize = 11.sp) },
        )
        AssistChip(
            onClick = { showWorkbenchPanel = if (showWorkbenchPanel == "headers") null else "headers" },
            label = { Text("Email Headers", fontSize = 11.sp) },
        )
        if (hasResults && !hideResults) {
            AssistChip(
                onClick = {
                    val md = buildIdentityMarkdownDossier(target.ifBlank { "identity" }, emailIntel, profiles, iocInfo, onlineIoc)
                    copyText(ctx, "Identity Markdown Dossier", md)
                },
                label = { Text("Export MD", fontSize = 11.sp) },
                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
            )
            AssistChip(
                onClick = {
                    val md = buildIdentityMarkdownDossier(target.ifBlank { "identity" }, emailIntel, profiles, iocInfo, onlineIoc)
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { Casebook.append(ctx, md) }.isSuccess }
                        Toast.makeText(ctx, if (ok) "Saved to Casebook" else "Unable to save to Casebook", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Save Case", fontSize = 11.sp) },
                leadingIcon = { Icon(Icons.Filled.Bookmark, null) },
            )
            if (target.isNotBlank()) {
                SuiteSendChip(text = { target.trim() }, subject = "OSINT identity")
            }
            AssistChip(
                onClick = {
                    val md = buildIdentityMarkdownDossier(target.ifBlank { "identity" }, emailIntel, profiles, iocInfo, onlineIoc)
                    if (!KaeruSuite.sendTextToApp(ctx, KaeruSuite.PKG_FILES, md, subject = "identity_${target.trim().take(40)}")) {
                        Toast.makeText(ctx, "KaeruFiles not installed", Toast.LENGTH_SHORT).show()
                    }
                },
                label = { Text("Encrypt (.kaeru)", fontSize = 11.sp) },
            )
        }
    }
    if (showWorkbenchPanel != null) {
        Spacer(Modifier.height(6.dp))
        KaeruCard(accent = KaeruTokens.Cyan) {
            Text(
                if (showWorkbenchPanel == "bulk") "Offline Bulk IOC Extractor" else "Offline RFC 5322 Email Header Analyzer",
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = KaeruTokens.Cyan,
            )
            OutlinedTextField(
                value = workbenchText,
                onValueChange = { workbenchText = it.take(32000) },
                label = {
                    Text(
                        if (showWorkbenchPanel == "bulk") "Paste logs, threat report, or raw text (supports defanged IOCs)"
                        else "Paste raw email headers (Received, Authentication-Results, From, DKIM...)"
                    )
                },
                minLines = 3,
                maxLines = 7,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = workbenchText.isNotBlank(),
                    onClick = {
                        if (showWorkbenchPanel == "bulk") {
                            bulkIocs = OsintAnalyzers.extractIocs(workbenchText)
                        } else {
                            headerReport = OsintAnalyzers.analyzeEmailHeaders(workbenchText)
                        }
                    },
                ) { Text(if (showWorkbenchPanel == "bulk") "Extract All IOCs" else "Analyze Headers") }
                TextButton(onClick = { workbenchText = "" }) { Text("Clear") }
                TextButton(onClick = { showWorkbenchPanel = null }) { Text("Hide") }
            }
        }
    }
    if (busy) {
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = KaeruTokens.Violet)
    }
    Spacer(Modifier.height(8.dp))
    if (hideResults) {
        OutlinedButton(onClick = { hideResults = false }) { Text("Show results") }
        return
    }
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (!hasResults && !busy) {
                item(key = "hero") {
                    HeroPanel(
                        eyebrow = stringResource(R.string.identity),
                        title = stringResource(R.string.identity_hero_title),
                        body = "Probe $activePlatformCount selectable Social Media, Fediverse, Dev & Gaming platforms (YouTube, X, Instagram, TikTok, Facebook, LinkedIn, Telegram, Twitch, Kick, Linktree & more) with metadata extraction, 1-tap Social Pivots & dorks, email DNS/PGP/Gravatar intel, CVE/IP/BTC/MAC enrichment, or offline IOC extraction & header forensics.",
                        accent = KaeruTokens.Violet,
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            when {
                                useTor && torUp == false -> StatusPill(stringResource(R.string.route_tor_down), KaeruTokens.Crimson)
                                useTor -> StatusPill(stringResource(R.string.route_tor), KaeruTokens.Emerald)
                                else -> StatusPill(stringResource(R.string.route_direct), KaeruTokens.Amber)
                            }
                            StatusPill("${socialPlatformNames.size} social media", KaeruTokens.Cyan)
                            StatusPill("$activePlatformCount total sites", KaeruTokens.Violet)
                            StatusPill("${emailSources.size} email sources", KaeruTokens.Emerald)
                        }
                    }
                }
            }
            if (showSocialPivots) {
                val cleanHandle = target.trim().removePrefix("@")
                item(key = "social_pivots") {
                    SectionCard("Social Media Direct Lookup & Dork Matrix (${SOCIAL_PIVOTS.size})") {
                        if (cleanHandle.isBlank()) {
                            Text(
                                "Enter a username, handle, or name above to generate 1-tap profile links & search dorks for X, Instagram, TikTok, YouTube, Facebook, LinkedIn, Threads, Snapchat, Telegram & more.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                "Auth-walled networks (Instagram, X, LinkedIn, Facebook, TikTok) often block anonymous checks. Tap Open to inspect the profile directly or Search to run a ${searchEngine.label} dork.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            OptionList(SearchEngine.values().filter { it != SearchEngine.GITHUB_CODE }.map { it.label }, searchEngine.label) { picked ->
                                SearchEngine.values().firstOrNull { it.label == picked }?.let { dorkEngineId = it.id }
                            }
                            Spacer(Modifier.height(4.dp))
                            SOCIAL_PIVOTS.forEach { pivot ->
                                val profUrl = pivot.profileUrl(cleanHandle)
                                val dorkQ = pivot.dorkQuery(cleanHandle)
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pivot.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            profUrl,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    IconButton(onClick = { copyText(ctx, pivot.name, profUrl) }) {
                                        Icon(Icons.Filled.ContentCopy, "Copy profile URL")
                                    }
                                    IconButton(onClick = { openHttpUrl(ctx, searchEngine.searchUrl(dorkQ)) }) {
                                        Icon(Icons.Filled.Search, "Search dork on ${searchEngine.label}", tint = KaeruTokens.Cyan)
                                    }
                                    IconButton(onClick = { openHttpUrl(ctx, profUrl) }) {
                                        Icon(Icons.Filled.OpenInBrowser, "Open profile", tint = KaeruTokens.Violet)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            headerReport?.let { hr ->
                item(key = "header_report") {
                    SectionCard("Email Header Forensics (${hr.hops.size} hops)") {
                        if (hr.warnings.isNotEmpty()) {
                            hr.warnings.forEach { w ->
                                Text("⚠ $w", fontSize = 12.sp, color = KaeruTokens.Amber, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                        if (hr.authVerdicts.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                hr.authVerdicts.forEach { (k, v) ->
                                    val c = when {
                                        v.contains("pass", true) -> KaeruTokens.Emerald
                                        v.contains("fail", true) -> KaeruTokens.Crimson
                                        else -> KaeruTokens.Cyan
                                    }
                                    StatusPill("$k: $v", c)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        hr.summary.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        if (hr.originatingIps.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("Relay / Originating IPs (tap to pivot to Infra)", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Cyan)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                hr.originatingIps.forEach { ip ->
                                    AssistChip(onClick = { onPivotInfra(ip) }, label = { Text(ip, fontFamily = FontFamily.Monospace, fontSize = 11.sp) })
                                }
                            }
                        }
                        hr.hops.forEach { hop ->
                            KvRow(
                                "Hop ${hop.index}${if (hop.timestamp.isNotBlank()) " · ${hop.timestamp.take(26)}" else ""}",
                                "From: ${hop.from}\nBy: ${hop.by}" + if (hop.ips.isNotEmpty()) "\nIPs: ${hop.ips.joinToString(", ")}" else "",
                            )
                        }
                    }
                }
            }
            bulkIocs?.let { bi ->
                item(key = "bulk_iocs") {
                    SectionCard("Extracted IOCs (${bi.totalCount} unique)") {
                        if (bi.isEmpty()) {
                            Text("No recognized indicators found in the pasted text.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                AssistChip(onClick = { copyText(ctx, "Extracted IOCs", bi.toPlainList(false)) }, label = { Text("Copy Plain", fontSize = 11.sp) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) })
                                AssistChip(onClick = { copyText(ctx, "Defanged IOCs", bi.toPlainList(true)) }, label = { Text("Copy Defanged", fontSize = 11.sp) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) })
                            }
                            IocChipGroup("IPv4", bi.ipv4s, onPivotInfra)
                            IocChipGroup("IPv6", bi.ipv6s, onPivotInfra)
                            IocChipGroup("Domains", bi.domains, onPivotInfra)
                            IocChipGroup("ASNs", bi.asns, onPivotInfra)
                            IocChipGroup("URLs", bi.urls, onPivotUrl)
                            IocChipGroup("Emails", bi.emails) { onTargetChange(it) }
                            IocChipGroup("CVEs", bi.cves) { onTargetChange(it) }
                            IocChipGroup("Hashes", bi.hashes.map { it.second }) { onTargetChange(it) }
                            IocChipGroup("Crypto", bi.crypto.map { it.second }) { onTargetChange(it) }
                            IocChipGroup("AWS Keys", bi.awsKeys) { onTargetChange(it) }
                            IocChipGroup("MACs", bi.macs) { onTargetChange(it) }
                            IocChipGroup("JWTs", bi.jwts) { onTargetChange(it) }
                        }
                    }
                }
            }
            onlineIoc?.let { o ->
                item(key = "online_ioc") {
                    SectionCard("Online IOC Enrichment · ${o.kind} (${o.target})") {
                        if (o.error != null) Text(o.error, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                        o.fields.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        if (o.warnings.isNotEmpty()) {
                            Text(o.warnings.joinToString(" · "), fontSize = 11.sp, color = KaeruTokens.Amber)
                        }
                    }
                }
            }
            if (iocInfo.isNotEmpty()) {
                item(key = "offline_ioc") {
                    SectionCard("Offline IOC / Artifact Analysis") {
                        iocInfo.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                    }
                }
            }
            emailIntel?.let { e ->
                item(key = "email_intel") {
                    KaeruCard(accent = if (e.validSyntax) KaeruTokens.Emerald else KaeruTokens.Crimson) {
                        SectionHeader("Email Intelligence", accent = KaeruTokens.Emerald) {
                            StatusPill(if (e.validSyntax) "SYNTAX OK" else "BAD SYNTAX", if (e.validSyntax) KaeruTokens.Emerald else KaeruTokens.Crimson)
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusPill(if (e.disposableHint) "DISPOSABLE" else "NOT DISPOSABLE", if (e.disposableHint) KaeruTokens.Amber else KaeruTokens.Emerald)
                            if (e.isRoleAccount) StatusPill("ROLE ACCOUNT", KaeruTokens.Amber)
                            e.plusTag?.let { StatusPill("+$it TAG", KaeruTokens.Cyan) }
                            e.providerHint?.let { StatusPill(it, KaeruTokens.Cyan) }
                            StatusPill(if (e.gravatarFound) "GRAVATAR" else "NO GRAVATAR", if (e.gravatarFound) KaeruTokens.Violet else KaeruTokens.SlateMuted)
                            StatusPill(if (e.pgpKeys.isNotEmpty()) "PGP KEY" else "NO PGP", if (e.pgpKeys.isNotEmpty()) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                            StatusPill(if (e.spfRecords.isNotEmpty()) "SPF" else "NO SPF", if (e.spfRecords.isNotEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson)
                            StatusPill(if (e.dmarcRecords.isNotEmpty()) "DMARC" else "NO DMARC", if (e.dmarcRecords.isNotEmpty()) KaeruTokens.Emerald else KaeruTokens.Crimson)
                        }
                        Spacer(Modifier.height(6.dp))
                        KvRow("Gravatar SHA-256", e.gravatarHash, onCopy = { copyText(ctx, "gravatar sha256", e.gravatarHash) })
                        if (e.md5Hash.isNotBlank()) KvRow("Gravatar MD5", e.md5Hash, onCopy = { copyText(ctx, "gravatar md5", e.md5Hash) })
                        if (e.gravatarProfile.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("Gravatar Public Profile", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Violet)
                            e.gravatarProfile.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        }
                        if (e.pgpKeys.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("PGP Keyserver Hits", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Emerald)
                            e.pgpKeys.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        }
                        if (e.githubMatches.isNotEmpty()) {
                            KvRow("GitHub Email Matches", e.githubMatches.joinToString("\n"), onCopy = { copyText(ctx, "GitHub matches", e.githubMatches.joinToString("\n")) })
                        }
                        if (e.emailRep.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("EmailRep.io Signals", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Cyan)
                            e.emailRep.forEach { (k, v) -> KvRow(k, v) }
                        }
                        KvRow("MX records", e.mxRecords.ifEmpty { listOf("None") }.joinToString("\n"))
                        KvRow("SPF", e.spfRecords.ifEmpty { listOf("None") }.joinToString("\n"))
                        KvRow("DMARC", e.dmarcRecords.ifEmpty { listOf("None") }.joinToString("\n"))
                        if (e.dkimSelectorsFound.isNotEmpty()) KvRow("DKIM Selectors Found", e.dkimSelectorsFound.joinToString(", "))
                        if (e.mtaSts.isNotEmpty()) KvRow("MTA-STS", e.mtaSts.joinToString("\n"))
                        if (e.bimi.isNotEmpty()) KvRow("BIMI", e.bimi.joinToString("\n"))
                        if (e.warnings.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(e.warnings.joinToString(" · "), fontSize = 11.sp, color = KaeruTokens.Amber)
                        }
                    }
                }
            }
            if (profiles.isNotEmpty()) {
                val hits = profiles.count { it.found }
                val unknown = profiles.count { !it.found && it.unknown }
                val absent = profiles.size - hits - unknown
                item(key = "footprint") {
                    KaeruCard(accent = KaeruTokens.Violet) {
                        SectionHeader(stringResource(R.string.footprint), count = hits, accent = KaeruTokens.Violet) {
                            Text(stringResource(R.string.only_found), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Switch(checked = onlyFound, onCheckedChange = { onlyFound = it })
                        }
                        Spacer(Modifier.height(8.dp))
                        SegmentedBar(
                            listOf(
                                BarSegment(stringResource(R.string.found), hits.toFloat(), KaeruTokens.Violet, "$hits"),
                                BarSegment(stringResource(R.string.unknown), unknown.toFloat(), KaeruTokens.Amber, "$unknown"),
                                BarSegment(stringResource(R.string.absent), absent.toFloat(), MaterialTheme.colorScheme.surfaceContainerHighest, "$absent"),
                            )
                        )
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FilterChip(selected = categoryFilter == null, onClick = { categoryFilter = null }, label = { Text("All", fontSize = 11.sp) })
                            for (cat in PlatformCategory.values()) {
                                FilterChip(selected = categoryFilter == cat, onClick = { categoryFilter = if (categoryFilter == cat) null else cat }, label = { Text(cat.label, fontSize = 11.sp) })
                            }
                            if (hits > 0) {
                                AssistChip(
                                    onClick = { copyText(ctx, "profile URLs", profiles.filter { it.found }.joinToString("\n") { it.url }) },
                                    label = { Text(stringResource(R.string.copy_found_urls), fontSize = 11.sp) },
                                    leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                                )
                            }
                        }
                    }
                }
                val shown = profiles
                    .filter { (!onlyFound || it.found) && (categoryFilter == null || it.category == categoryFilter) }
                    .sortedWith(compareBy({ !it.found }, { !it.unknown }, { it.platform.lowercase() }))
                items(shown, key = { "p_" + it.platform }) { p ->
                    val color = when {
                        p.found -> KaeruTokens.Violet
                        p.unknown -> KaeruTokens.Amber
                        else -> KaeruTokens.SlateMuted
                    }
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF121A24))
                            .border(1.dp, if (p.found) KaeruTokens.Violet.copy(alpha = 0.45f) else KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(
                                when {
                                    p.found -> "FOUND"
                                    p.unknown -> "  ?  "
                                    else -> "  -  "
                                },
                                color,
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    p.platform + (p.displayName?.let { " · $it" }.orEmpty()),
                                    fontSize = 13.sp,
                                    fontWeight = if (p.found) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Text(
                                    if (p.found) p.url else p.status,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            if (p.found || p.unknown) {
                                val dorkQ = remember(p.platform, target) { socialDorkQueryFor(p.platform, target) }
                                if (p.found) {
                                    IconButton(onClick = { copyText(ctx, p.platform, p.url) }) {
                                        Icon(Icons.Filled.ContentCopy, "Copy URL")
                                    }
                                }
                                if (dorkQ != null) {
                                    IconButton(onClick = { openHttpUrl(ctx, searchEngine.searchUrl(dorkQ)) }) {
                                        Icon(Icons.Filled.Search, "Search dork via ${searchEngine.label}", tint = KaeruTokens.Cyan)
                                    }
                                }
                                if (p.url.startsWith("https://")) {
                                    IconButton(onClick = { openHttpUrl(ctx, p.url) }) {
                                        Icon(
                                            Icons.Filled.OpenInBrowser,
                                            "Open profile",
                                            tint = if (p.found) KaeruTokens.Violet else KaeruTokens.Amber,
                                        )
                                    }
                                }
                            }
                        }
                        if (p.found && p.details.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF161F2A))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                p.details.forEach { (k, v) ->
                                    Text("$k: $v", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IocChipGroup(title: String, items: List<String>, onTap: (String) -> Unit) {
    if (items.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    Text("$title (${items.size})", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Cyan)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items.take(25).forEach { v ->
            AssistChip(
                onClick = { onTap(v) },
                label = { Text(v.take(44), fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
            )
        }
    }
}
