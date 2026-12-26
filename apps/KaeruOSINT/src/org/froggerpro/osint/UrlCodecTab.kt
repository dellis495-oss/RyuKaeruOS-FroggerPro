// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// URL & Text OSINT tab: configurable redirect tracer (HEAD/GET + HTML meta + hop limit),
// passive URL intelligence (Wayback availability + URLScan.io), offline URL forensics &
// homograph/IDN checker, SafeLinks/Proofpoint/Google redirect unwrapper, defang/refang,
// standard/aggressive tracker stripping, and 12-tool offline CyberChef-style codec & hasher.
package org.froggerpro.osint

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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.SectionCard
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UrlCodecTab(
    target: String,
    onTargetChange: (String) -> Unit,
    useTor: Boolean,
    onPivotInfra: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var trace by remember { mutableStateOf<OsintEngine.UrlTrace?>(null) }
    var urlIntel by remember { mutableStateOf<OsintEngine.UrlIntelReport?>(null) }
    var anatomy by remember { mutableStateOf<OsintAnalyzers.UrlAnatomy?>(null) }
    var codecTitle by remember { mutableStateOf("Codec / Cleaner Output") }
    var codecOut by remember { mutableStateOf("") }

    // Selectable URL OSINT tool & source options
    var useGetTrace by tabPreference("url_use_get", false)
    var maxHopsStr by tabStringPreference("url_max_hops", "12")
    val maxHops = maxHopsStr.toIntOrNull() ?: 12
    var aggressiveStrip by tabPreference("url_aggressive_strip", false)
    var intelWayback by tabPreference("url_intel_wayback", true)
    var intelUrlScan by tabPreference("url_intel_urlscan", true)

    // Existing privacy / display options
    var removeQuery by tabPreference("removeQuery", true)
    var removeFragment by tabPreference("removeFragment", true)
    var originOnly by tabPreference("originOnly", false)
    var disableOnline by tabPreference("disableOnline", false)
    var largeOutput by tabPreference("largeOutput", false)

    TabOptions("URL & text", "${if (useGetTrace) "GET+Meta" else "HEAD"} · $maxHops hops · ${if (aggressiveStrip) "Aggressive" else "Standard"}") {
        OptionSection("Redirect Tracer Settings", "GET mode parses <title>, canonical, OG tags & meta-refresh (no JS)")
        OptionSwitch("Use GET + HTML metadata (instead of HEAD)", useGetTrace) { useGetTrace = it }
        Text("Maximum redirect hops", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OptionList(listOf("5", "12", "20"), maxHopsStr) { maxHopsStr = it }
        OptionSwitch("Aggressive tracker parameter stripping", aggressiveStrip) { aggressiveStrip = it }

        OptionSection("Passive URL Intel Sources", "Checks external archives/scans without contacting the target")
        OptionSwitch("Wayback Machine availability", intelWayback) { intelWayback = it }
        OptionSwitch("URLScan.io existing scans", intelUrlScan) { intelUrlScan = it }

        OptionSection("Privacy & Display")
        OptionSwitch("Disable online redirects & URL intel", disableOnline) { disableOnline = it }
        OptionSwitch("Large output text", largeOutput) { largeOutput = it }
        HorizontalDivider()
        Text("Private link copy · credentials are always removed", fontSize = 12.sp)
        OptionSwitch("Keep only scheme, host and port", originOnly) { originOnly = it }
        if (!originOnly) {
            OptionSwitch("Remove query parameters", removeQuery) { removeQuery = it }
            OptionSwitch("Remove fragment", removeFragment) { removeFragment = it }
        }
        val preview = privateLink(target, removeQuery, removeFragment, originOnly)
        Text(preview ?: "Enter an HTTP or HTTPS link for a preview.", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        OutlinedButton(enabled = preview != null, onClick = {
            if (preview != null) copyText(ctx, "private link", preview)
        }) { Text("Copy preview") }
        OutlinedButton(enabled = !busy, onClick = {
            onTargetChange(""); codecOut = ""; trace = null; urlIntel = null; anatomy = null
        }) { Text("Clear input and results") }
    }

    OutlinedTextField(
        value = target,
        onValueChange = onTargetChange,
        label = { Text("URL (live or defanged), SafeLink, or payload to inspect/decode") },
        shape = RoundedCornerShape(14.dp),
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    // Primary URL Forensics & Online Actions
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(
            enabled = !disableOnline && !busy && target.isNotBlank(),
            onClick = {
                scope.launch {
                    busy = true
                    try {
                        trace = OsintEngine.traceUrl(target, useTor, useGetTrace, maxHops, aggressiveStrip)
                    } finally {
                        busy = false
                    }
                }
            },
        ) { Text(stringResource(R.string.trace_redirects)) }
        OutlinedButton(
            enabled = !disableOnline && !busy && target.isNotBlank() && (intelWayback || intelUrlScan),
            onClick = {
                scope.launch {
                    busy = true
                    try {
                        urlIntel = OsintEngine.lookupUrlIntel(target, useTor, intelWayback, intelUrlScan)
                    } finally {
                        busy = false
                    }
                }
            },
        ) { Text("URL Intel") }
        OutlinedButton(
            enabled = target.isNotBlank(),
            onClick = {
                anatomy = OsintAnalyzers.inspectUrl(target)
                if (anatomy == null) {
                    codecTitle = "URL Anatomy"
                    codecOut = "Enter an http:// or https:// URL (defanged hxxps[://] is accepted)."
                }
            },
        ) { Text("URL Anatomy") }
        OutlinedButton(
            enabled = target.isNotBlank(),
            onClick = {
                val (clean, removed) = OsintEngine.stripTrackingParams(target, aggressiveStrip)
                codecTitle = "Tracker Stripper (${if (aggressiveStrip) "Aggressive" else "Standard"})"
                codecOut = "Cleaned URL:\n$clean\n\nRemoved params: ${if (removed.isEmpty()) "none" else removed.joinToString(", ")}"
            },
        ) { Text(stringResource(R.string.strip_trackers)) }
        OutlinedButton(
            enabled = target.isNotBlank(),
            onClick = {
                val unwrapped = OsintAnalyzers.unwrapRedirectUrl(target)
                codecTitle = "Redirect / SafeLink Unwrapper"
                codecOut = unwrapped ?: "No SafeLinks / Proofpoint / redirect wrapper parameter detected."
            },
        ) { Text("Unwrap Link") }
        OutlinedButton(enabled = target.isNotBlank(), onClick = { codecTitle = "Defanged"; codecOut = OsintAnalyzers.defang(target) }) { Text("Defang") }
        OutlinedButton(enabled = target.isNotBlank(), onClick = { codecTitle = "Refanged"; codecOut = OsintAnalyzers.refang(target) }) { Text("Refang") }
    }
    Spacer(Modifier.height(4.dp))
    // Compact Offline CyberChef-Style Codec & Hash Toolbelt
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "Base64 Encode"; codecOut = OsintEngine.b64Encode(target) }, label = { Text(stringResource(R.string.b64_enc), fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "Base64 Decode"; codecOut = OsintEngine.b64Decode(target) }, label = { Text(stringResource(R.string.b64_dec), fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "URL Encode"; codecOut = OsintEngine.urlEncode(target) }, label = { Text(stringResource(R.string.url_enc), fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "URL Decode"; codecOut = OsintEngine.urlDecode(target) }, label = { Text(stringResource(R.string.url_dec), fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "Hex Encode"; codecOut = OsintAnalyzers.hexEncode(target) }, label = { Text("Hex Enc", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "Hex Decode"; codecOut = OsintAnalyzers.hexDecode(target) }, label = { Text("Hex Dec", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "HTML Decode"; codecOut = OsintAnalyzers.htmlDecode(target) }, label = { Text("HTML Dec", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "ROT13"; codecOut = OsintAnalyzers.rot13(target) }, label = { Text("ROT13", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "Unicode Unescape"; codecOut = OsintAnalyzers.unicodeUnescape(target) }, label = { Text("\\u Dec", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = {
            val asc = OsintAnalyzers.punycodeEncode(target)
            val uni = OsintAnalyzers.punycodeDecode(target)
            codecTitle = "IDN / Punycode"
            codecOut = "ASCII (Punycode): $asc\nUnicode (IDN):    $uni"
        }, label = { Text("Punycode", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = { codecTitle = "Hash Suite"; codecOut = OsintAnalyzers.hashSuite(target) }, label = { Text("Hashes", fontSize = 11.sp) })
        AssistChip(enabled = target.isNotBlank(), onClick = {
            val iocs = OsintAnalyzers.extractIocs(target)
            codecTitle = "Extracted IOCs (${iocs.totalCount})"
            codecOut = if (iocs.isEmpty()) "No IOCs found in input." else iocs.toPlainList(false)
        }, label = { Text("Extract IOCs", fontSize = 11.sp) })
    }
    if (busy) {
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    Spacer(Modifier.height(8.dp))
    SelectionContainer {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            if (trace == null && urlIntel == null && anatomy == null && codecOut.isEmpty() && !busy) {
                item(key = "url_hero") {
                    HeroPanel(
                        eyebrow = "URL FORENSICS, ARCHIVES & OFFLINE CODEC",
                        title = "Unshorten, Inspect, Defang & Decode",
                        body = "Follow redirects with HEAD or GET+Meta, check Wayback & URLScan passively, dissect IDN homographs & query params, unwrap SafeLinks/Proofpoint wrappers, defang/refang indicators, and chain 12 offline codecs.",
                        accent = KaeruTokens.Cyan,
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusPill(if (useTor) "TOR ROUTE" else "DIRECT ROUTE", if (useTor) KaeruTokens.Emerald else KaeruTokens.Amber)
                            StatusPill(if (useGetTrace) "GET + META" else "HEAD ONLY", KaeruTokens.Cyan)
                            StatusPill("NO JS EXEC", KaeruTokens.Emerald)
                        }
                    }
                }
            }
            anatomy?.let { a ->
                item(key = "url_anatomy") {
                    SectionCard("Offline URL Anatomy & Forensics") {
                        if (a.warnings.isNotEmpty()) {
                            a.warnings.forEach { w ->
                                Text("⚠ $w", fontSize = 12.sp, color = KaeruTokens.Amber, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        a.fields.forEach { (k, v) -> KvRow(k, v, onCopy = { copyText(ctx, k, v) }) }
                        a.unwrappedTarget?.let { unwrapped ->
                            Spacer(Modifier.height(4.dp))
                            KvRow("Unwrapped Destination", unwrapped, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "unwrapped URL", unwrapped) })
                            AssistChip(onClick = { onTargetChange(unwrapped) }, label = { Text("Load unwrapped URL", fontSize = 11.sp) })
                        }
                        if (a.queryParams.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("Decoded Query Parameters (${a.queryParams.size})", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Cyan)
                            a.queryParams.forEach { (k, v, hint) ->
                                val tag = if (hint != null) " [$hint]" else ""
                                KvRow("$k$tag", v.ifEmpty { "(empty)" }, valueColor = if (hint == "TRACKER") KaeruTokens.Amber else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        val host = OsintEngine.extractHost(a.normalized)
                        if (host.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            AssistChip(onClick = { onPivotInfra(host) }, label = { Text("Pivot host ($host) to Infra", fontSize = 11.sp) })
                        }
                    }
                }
            }
            urlIntel?.let { ui ->
                item(key = "url_intel") {
                    SectionCard("Passive URL Intelligence (Wayback & URLScan)") {
                        if (ui.waybackAvailable != null) {
                            KvRow("Wayback Snapshot (${ui.waybackTimestamp ?: "available"})", ui.waybackAvailable, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "Wayback URL", ui.waybackAvailable) })
                            AssistChip(
                                onClick = { openHttpUrl(ctx, ui.waybackAvailable) },
                                label = { Text("Open Wayback Copy", fontSize = 11.sp) },
                                leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null) },
                            )
                        } else {
                            KvRow("Wayback Machine", "No archived snapshot found")
                        }
                        if (ui.urlScanHits.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text("URLScan.io Indexed Scans (${ui.urlScanHits.size})", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Cyan)
                            ui.urlScanHits.forEach { (u, meta, report) ->
                                KvRow(meta.ifBlank { "Scan" }, u, onCopy = { copyText(ctx, "scan URL", if (report.isNotBlank()) report else u) })
                            }
                        } else {
                            KvRow("URLScan.io", "No recent public scans returned")
                        }
                        if (ui.warnings.isNotEmpty()) {
                            Text(ui.warnings.joinToString(" · "), fontSize = 11.sp, color = KaeruTokens.Amber)
                        }
                    }
                }
            }
            trace?.let { t ->
                item(key = "trace") {
                    KaeruCard(accent = if (t.error != null) KaeruTokens.Crimson else KaeruTokens.Cyan) {
                        SectionHeader("Redirect Chain", count = t.hops.size, accent = KaeruTokens.Cyan) {
                            if (t.removedParams.isNotEmpty()) {
                                StatusPill("${t.removedParams.size} STRIPPED", KaeruTokens.Amber)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        if (t.error != null) Text(t.error, color = KaeruTokens.Crimson, fontSize = 12.sp)
                        t.hops.forEachIndexed { i, h ->
                            val codeColor = when {
                                h.code in 200..299 -> KaeruTokens.Emerald
                                h.code in 300..399 -> KaeruTokens.Cyan
                                else -> KaeruTokens.Crimson
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusPill("HOP ${i + 1}", KaeruTokens.SlateMuted)
                                StatusPill("HTTP ${h.code}", codeColor)
                            }
                            KvRow(
                                key = if (h.location != null) "URL → Redirect" else "Final URL",
                                value = h.url + (h.location?.let { "\n-> $it" } ?: ""),
                                onCopy = { copyText(ctx, "Hop ${i + 1}", h.url) },
                            )
                        }
                        if (t.pageMeta.isNotEmpty()) {
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            Text("HTML Metadata (passive GET)", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = KaeruTokens.Violet)
                            t.pageMeta.forEach { (k, v) -> KvRow(k, v) }
                        }
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        KvRow("Cleaned Destination", t.cleanedUrl, valueColor = KaeruTokens.Emerald, onCopy = { copyText(ctx, "cleaned URL", t.cleanedUrl) })
                        if (t.removedParams.isNotEmpty()) {
                            KvRow("Stripped Trackers", t.removedParams.joinToString(", "), valueColor = KaeruTokens.Amber)
                        }
                        Spacer(Modifier.height(4.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AssistChip(
                                onClick = { copyText(ctx, "cleaned URL", t.cleanedUrl) },
                                label = { Text(stringResource(R.string.copy_clean)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            AssistChip(
                                onClick = { copyText(ctx, "defanged URL", OsintAnalyzers.defang(t.cleanedUrl)) },
                                label = { Text("Copy Defanged") },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            AssistChip(
                                onClick = { openHttpUrl(ctx, t.cleanedUrl) },
                                label = { Text(stringResource(R.string.open)) },
                                leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null) },
                            )
                        }
                    }
                }
            }
            if (codecOut.isNotEmpty()) {
                item(key = "codec_out") {
                    KaeruCard(accent = KaeruTokens.Emerald) {
                        SectionHeader(codecTitle, accent = KaeruTokens.Emerald)
                        Spacer(Modifier.height(6.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF161F2A))
                                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                        ) {
                            Text(codecOut, fontFamily = FontFamily.Monospace, fontSize = if (largeOutput) 18.sp else 12.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(
                                onClick = { copyText(ctx, "output", codecOut) },
                                label = { Text(stringResource(R.string.copy)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                            )
                            AssistChip(
                                onClick = { onTargetChange(codecOut) },
                                label = { Text("Use as Input") },
                                leadingIcon = { Icon(Icons.Filled.SwapVert, null) },
                            )
                        }
                    }
                }
            }
        }
    }
}
