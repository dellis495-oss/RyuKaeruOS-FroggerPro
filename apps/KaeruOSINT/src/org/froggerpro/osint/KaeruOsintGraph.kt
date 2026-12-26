// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Interactive Entity Relationship Graph, clickable pivot chips, and Markdown dossier builders for KaeruOSINT.
package org.froggerpro.osint

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class EntityNode(
    val value: String,
    val kind: String, // IP, ASN, MX, NS, SUB, CNAME, PTR
    val color: Color,
)

internal fun extractEntityNodes(
    dns: OsintEngine.DnsReport?,
    crt: OsintEngine.CrtReport?,
    ipIntel: OsintEngine.IpIntelReport? = null,
): List<EntityNode> {
    val out = linkedMapOf<String, EntityNode>()
    ipIntel?.asn?.let { asn ->
        out.putIfAbsent(asn, EntityNode(asn, "ASN", KaeruTokens.Crimson))
    }
    ipIntel?.resolvedIp?.let { ip ->
        out.putIfAbsent(ip, EntityNode(ip, "IP", KaeruTokens.Cyan))
    }
    ipIntel?.hostnames?.take(4)?.forEach { host ->
        val clean = host.trim().trimEnd('.')
        if (clean.isNotEmpty()) out.putIfAbsent(clean, EntityNode(clean, "HOST", KaeruTokens.Amber))
    }
    dns?.localIps?.forEach { ip ->
        val clean = ip.trim()
        if (clean.isNotEmpty()) out.putIfAbsent(clean, EntityNode(clean, "IP", KaeruTokens.Cyan))
    }
    dns?.records?.forEach { (type, recs) ->
        val color = when (type) {
            "A", "AAAA" -> KaeruTokens.Cyan
            "MX" -> KaeruTokens.Violet
            "NS" -> KaeruTokens.Emerald
            "CNAME", "PTR" -> KaeruTokens.Amber
            else -> null
        } ?: return@forEach
        recs.take(6).forEach { r ->
            val v = r.data.trim().trimEnd('.').substringAfterLast(' ')
            if (v.isNotEmpty() && !v.contains('"')) {
                out.putIfAbsent(v, EntityNode(v, type, color))
            }
        }
    }
    crt?.subdomains?.take(10)?.forEach { sub ->
        val clean = sub.trim().removePrefix("*.")
        if (clean.isNotEmpty()) out.putIfAbsent(clean, EntityNode(clean, "SUB", KaeruTokens.Amber))
    }
    return out.values.take(20).toList()
}

/** Radial entity relationship graph + clickable pivot chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EntityGraphCard(
    rootTarget: String,
    nodes: List<EntityNode>,
    onPivot: (String) -> Unit,
) {
    if (nodes.isEmpty()) return
    KaeruCard(accent = KaeruTokens.Cyan) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                        .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.30f), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Hub, null, tint = KaeruTokens.Cyan, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text("Entity Graph ($rootTarget)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Cyan)
            }
            StatusPill("${nodes.size} PIVOTS", KaeruTokens.Emerald)
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.radialGradient(
                        listOf(Color(0xFF161F2A), Color(0xFF0A0F14)),
                    ),
                )
                .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(14.dp))
                .padding(6.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(164.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val rx = (size.width * 0.40f).coerceAtMost(144.dp.toPx())
                val ry = (size.height * 0.39f).coerceAtMost(62.dp.toPx())

                // Subtle Obsidian orbit rings
                drawCircle(
                    color = Color(0xFF1F2D3E),
                    radius = ry,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawCircle(
                    color = KaeruTokens.Cyan.copy(alpha = 0.12f),
                    radius = (rx + ry) * 0.32f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.dp.toPx()),
                )

                nodes.forEachIndexed { idx, node ->
                    val angle = (2.0 * PI * idx / nodes.size) - PI / 2.0
                    val nx = cx + (rx * cos(angle)).toFloat()
                    val ny = cy + (ry * sin(angle)).toFloat()
                    drawLine(
                        color = node.color.copy(alpha = 0.45f),
                        start = Offset(cx, cy),
                        end = Offset(nx, ny),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                    drawCircle(node.color.copy(alpha = 0.22f), radius = 11.dp.toPx(), center = Offset(nx, ny))
                    drawCircle(Color(0xFF0A0F14), radius = 6.5.dp.toPx(), center = Offset(nx, ny))
                    drawCircle(node.color, radius = 5.dp.toPx(), center = Offset(nx, ny))
                }
                // Central target node
                drawCircle(KaeruTokens.Emerald.copy(alpha = 0.18f), radius = 20.dp.toPx(), center = Offset(cx, cy))
                drawCircle(KaeruTokens.Emerald.copy(alpha = 0.35f), radius = 13.dp.toPx(), center = Offset(cx, cy))
                drawCircle(KaeruTokens.Emerald, radius = 8.dp.toPx(), center = Offset(cx, cy))
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusPill("IP", KaeruTokens.Cyan)
            StatusPill("ASN", KaeruTokens.Crimson)
            StatusPill("MX", KaeruTokens.Violet)
            StatusPill("NS", KaeruTokens.Emerald)
            StatusPill("SUB", KaeruTokens.Amber)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Tap any discovered entity to pivot lookup:",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            nodes.forEach { n ->
                AssistChip(
                    onClick = { onPivot(n.value) },
                    label = {
                        Text(
                            "${n.kind}: ${n.value}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = n.color,
                        )
                    },
                )
            }
        }
    }
}

internal fun buildMarkdownDossier(
    target: String,
    dns: OsintEngine.DnsReport?,
    rdap: OsintEngine.RdapReport?,
    http: OsintEngine.HttpAudit?,
    crt: OsintEngine.CrtReport?,
    ipIntel: OsintEngine.IpIntelReport? = null,
    footprint: OsintEngine.WebFootprintReport? = null,
    wayback: OsintEngine.WaybackReport? = null,
): String = buildString {
    appendLine("# KaeruOSINT Passive Dossier: $target")
    appendLine()
    dns?.let { d ->
        appendLine("## DNS over HTTPS (${d.domain} · ${d.provider} / ${d.profile})")
        if (d.localIps.isNotEmpty()) appendLine("- System IPs: ${d.localIps.joinToString(", ")}")
        if (d.services.isNotEmpty()) appendLine("- Fingerprinted Services: ${d.services.joinToString(", ")}")
        d.records.forEach { (t, recs) ->
            appendLine("- **$t**: ${recs.joinToString("; ") { "${it.data} (TTL ${it.ttl})" }}")
        }
        appendLine()
    }
    rdap?.let { r ->
        appendLine("## RDAP / WHOIS (${r.target} · ${r.server})")
        r.fields.forEach { (k, v) -> appendLine("- **$k**: $v") }
        appendLine()
    }
    ipIntel?.let { ip ->
        appendLine("## BGP / ASN & IP Intelligence (${ip.target})")
        ip.fields.forEach { (k, v) -> appendLine("- **$k**: $v") }
        if (ip.ports.isNotEmpty()) appendLine("- **Open Ports (InternetDB)**: ${ip.ports.joinToString(", ")}")
        if (ip.vulns.isNotEmpty()) appendLine("- **Known CVEs**: ${ip.vulns.joinToString(", ")}")
        if (ip.tags.isNotEmpty()) appendLine("- **Tags**: ${ip.tags.joinToString(", ")}")
        if (ip.cpes.isNotEmpty()) appendLine("- **CPEs**: ${ip.cpes.joinToString(", ")}")
        if (ip.hostnames.isNotEmpty()) appendLine("- **Hostnames**: ${ip.hostnames.joinToString(", ")}")
        appendLine()
    }
    http?.let { h ->
        appendLine("## HTTP & TLS Audit (${h.statusCode} ${h.statusMsg})")
        appendLine("- Final URL: ${h.finalUrl}")
        if (h.techHints.isNotEmpty()) appendLine("- Tech Hints: ${h.techHints.joinToString(", ")}")
        if (h.securityAudit.isNotEmpty()) {
            val present = h.securityAudit.count { it.second }
            appendLine("- Security Headers: $present / ${h.securityAudit.size}")
            h.securityAudit.forEach { (k, ok) -> appendLine("  - [${if (ok) "x" else " "}] $k") }
        }
        h.tls.forEach { (k, v) -> appendLine("- **$k**: $v") }
        appendLine()
    }
    footprint?.let { f ->
        appendLine("## Web Surface & Well-Known (${f.origin})")
        if (f.techStack.isNotEmpty()) appendLine("- Stack: ${f.techStack.joinToString(", ")}")
        f.pageMeta.forEach { (k, v) -> appendLine("- **$k**: $v") }
        if (f.securityTxt.isNotEmpty()) {
            appendLine("- security.txt:")
            f.securityTxt.forEach { (k, v) -> appendLine("  - $k: $v") }
        }
        if (f.robotsEntries.isNotEmpty()) {
            appendLine("- robots.txt (${f.robotsEntries.size} rules):")
            f.robotsEntries.take(20).forEach { appendLine("  - $it") }
        }
        if (f.sitemapUrls.isNotEmpty()) appendLine("- sitemap.xml URLs: ${f.sitemapUrls.size} sampled")
        appendLine()
    }
    crt?.let { c ->
        val srcSummary = c.bySource.entries.joinToString(", ") { "${it.key}: ${it.value}" }
        appendLine("## Subdomain Discovery (${c.subdomains.size} hosts${if (srcSummary.isNotBlank()) " · $srcSummary" else ""})")
        c.subdomains.take(120).forEach { sub ->
            val srcs = c.hostSources[sub]?.joinToString("+").orEmpty()
            appendLine(if (srcs.isNotBlank()) "- $sub ($srcs)" else "- $sub")
        }
        appendLine()
    }
    wayback?.let { w ->
        if (w.snapshots.isNotEmpty()) {
            appendLine("## Wayback Archive Timeline (${w.snapshots.size} snapshots)")
            appendLine("- First seen: ${w.snapshots.first().dateLabel} · Latest: ${w.snapshots.last().dateLabel}")
            w.snapshots.take(15).forEach { s -> appendLine("- ${s.dateLabel} [${s.statusCode}] ${s.archiveUrl}") }
        }
    }
}

internal fun buildIdentityMarkdownDossier(
    target: String,
    emailIntel: OsintEngine.EmailIntel?,
    profiles: List<OsintEngine.ProfileHit>,
    iocInfo: List<Pair<String, String>>,
    onlineIoc: OsintEngine.OnlineIocReport?,
): String = buildString {
    appendLine("# KaeruOSINT Identity / IOC Dossier: $target")
    appendLine()
    emailIntel?.let { e ->
        appendLine("## Email Intelligence (${e.email})")
        e.providerHint?.let { appendLine("- **Provider**: $it") }
        appendLine("- **Disposable**: ${e.disposableHint} · **Role Account**: ${e.isRoleAccount} · **Gravatar**: ${e.gravatarFound}")
        if (e.mxRecords.isNotEmpty()) appendLine("- **MX**: ${e.mxRecords.joinToString("; ")}")
        if (e.spfRecords.isNotEmpty()) appendLine("- **SPF**: ${e.spfRecords.joinToString("; ")}")
        if (e.dmarcRecords.isNotEmpty()) appendLine("- **DMARC**: ${e.dmarcRecords.joinToString("; ")}")
        if (e.dkimSelectorsFound.isNotEmpty()) appendLine("- **DKIM Selectors**: ${e.dkimSelectorsFound.joinToString(", ")}")
        e.gravatarProfile.forEach { (k, v) -> appendLine("- **Gravatar $k**: $v") }
        e.pgpKeys.forEach { (k, v) -> appendLine("- **$k**: $v") }
        if (e.githubMatches.isNotEmpty()) appendLine("- **GitHub Matches**: ${e.githubMatches.joinToString(", ")}")
        e.emailRep.forEach { (k, v) -> appendLine("- **EmailRep $k**: $v") }
        appendLine()
    }
    val foundProfiles = profiles.filter { it.found }
    if (foundProfiles.isNotEmpty()) {
        appendLine("## Username Footprint (${foundProfiles.size} found / ${profiles.size} checked)")
        foundProfiles.forEach { p ->
            val dn = p.displayName?.let { " ($it)" }.orEmpty()
            appendLine("- **${p.platform}**$dn: ${p.url}")
            p.details.forEach { (k, v) -> appendLine("  - $k: $v") }
        }
        appendLine()
    }
    if (iocInfo.isNotEmpty()) {
        appendLine("## Offline IOC Analysis")
        iocInfo.forEach { (k, v) -> appendLine("- **$k**: $v") }
        appendLine()
    }
    onlineIoc?.let { o ->
        if (o.fields.isNotEmpty()) {
            appendLine("## Online IOC Enrichment (${o.kind})")
            o.fields.forEach { (k, v) -> appendLine("- **$k**: $v") }
        }
    }
}
