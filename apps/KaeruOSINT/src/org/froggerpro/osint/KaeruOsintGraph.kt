// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Interactive Entity Relationship Graph, clickable pivot chips, and Markdown dossier builder for KaeruOSINT.
package org.froggerpro.osint

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
    val kind: String, // IP, MX, NS, SUB, CNAME
    val color: Color,
)

internal fun extractEntityNodes(
    dns: OsintEngine.DnsReport?,
    crt: OsintEngine.CrtReport?,
): List<EntityNode> {
    val out = linkedMapOf<String, EntityNode>()
    dns?.localIps?.forEach { ip ->
        val clean = ip.trim()
        if (clean.isNotEmpty()) out.putIfAbsent(clean, EntityNode(clean, "IP", KaeruTokens.Cyan))
    }
    dns?.records?.forEach { (type, recs) ->
        val color = when (type) {
            "A", "AAAA" -> KaeruTokens.Cyan
            "MX" -> KaeruTokens.Violet
            "NS" -> KaeruTokens.Emerald
            "CNAME" -> KaeruTokens.Amber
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
    return out.values.take(18).toList()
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
            Text("Entity Graph ($rootTarget)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = KaeruTokens.Cyan)
            StatusPill("${nodes.size} PIVOTS", KaeruTokens.Emerald)
        }
        Spacer(Modifier.height(6.dp))
        Canvas(modifier = Modifier.fillMaxWidth().height(150.dp)) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val rx = (size.width * 0.40f).coerceAtMost(140.dp.toPx())
            val ry = (size.height * 0.39f).coerceAtMost(58.dp.toPx())

            nodes.forEachIndexed { idx, node ->
                val angle = (2.0 * PI * idx / nodes.size) - PI / 2.0
                val nx = cx + (rx * cos(angle)).toFloat()
                val ny = cy + (ry * sin(angle)).toFloat()
                drawLine(
                    color = node.color.copy(alpha = 0.42f),
                    start = Offset(cx, cy),
                    end = Offset(nx, ny),
                    strokeWidth = 1.5.dp.toPx(),
                )
                drawCircle(node.color.copy(alpha = 0.25f), radius = 10.dp.toPx(), center = Offset(nx, ny))
                drawCircle(node.color, radius = 5.dp.toPx(), center = Offset(nx, ny))
            }
            // Central target node
            drawCircle(KaeruTokens.Emerald.copy(alpha = 0.25f), radius = 16.dp.toPx(), center = Offset(cx, cy))
            drawCircle(KaeruTokens.Emerald, radius = 9.dp.toPx(), center = Offset(cx, cy))
        }
        Text(
            "Tap any discovered entity to pivot lookup (IP=Cyan · MX=Violet · NS=Green · Sub=Amber):",
            fontSize = 10.sp,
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
                            fontSize = 10.sp,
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
): String = buildString {
    appendLine("# KaeruOSINT Passive Dossier: $target")
    appendLine()
    dns?.let { d ->
        appendLine("## DNS over HTTPS (${d.domain})")
        if (d.localIps.isNotEmpty()) appendLine("- System IPs: ${d.localIps.joinToString(", ")}")
        d.records.forEach { (t, recs) ->
            appendLine("- **$t**: ${recs.joinToString("; ") { "${it.data} (TTL ${it.ttl})" }}")
        }
        appendLine()
    }
    rdap?.let { r ->
        appendLine("## RDAP / WHOIS (${r.target})")
        r.fields.forEach { (k, v) -> appendLine("- **$k**: $v") }
        appendLine()
    }
    http?.let { h ->
        appendLine("## HTTP & TLS Audit (${h.statusCode} ${h.statusMsg})")
        appendLine("- Final URL: ${h.finalUrl}")
        if (h.securityAudit.isNotEmpty()) {
            val present = h.securityAudit.count { it.second }
            appendLine("- Security Headers: $present / ${h.securityAudit.size}")
            h.securityAudit.forEach { (k, ok) -> appendLine("  - [${if (ok) "x" else " "}] $k") }
        }
        h.tls.forEach { (k, v) -> appendLine("- **$k**: $v") }
        appendLine()
    }
    crt?.let { c ->
        appendLine("## Certificate Transparency (${c.subdomains.size} hosts)")
        c.subdomains.take(100).forEach { appendLine("- $it") }
    }
}
