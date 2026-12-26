// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.HeroPanel
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader
import org.froggerpro.common.StatusPill

enum class Mask(val label: String, val pattern: Regex, val replacement: String) {
    LINKS("Links (HTTP/S)", Regex("""(?i)https?://[^\s]+"""), "[link]"),
    EMAIL("Email addresses", Regex("""(?i)[a-z0-9._%+-]{1,128}@[a-z0-9.-]{1,255}"""), "[email]"),
    SECRETS("JWTs & AWS keys", Regex("""\b(?:eyJ[A-Za-z0-9_-]{6,}\.eyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}|(?:AKIA|ASIA|AGPA|AIDA|AROA)[A-Z0-9]{16})\b"""), "[secret]"),
    MAC("MAC addresses", Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b"""), "[mac]"),
    IPV6("IPv6 addresses", Regex("""(?i)(?<![0-9a-f:])(?:(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){1,6}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,5})?|::[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})(?![0-9a-f:])"""), "[ipv6]"),
    ADDRESS("IPv4 addresses", Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b"""), "[address]"),
    HANDLES("@handles", Regex("""(?<![A-Za-z0-9._%+-])@[A-Za-z0-9_.-]{2,32}\b"""), "[handle]"),
    PHONE("Phone numbers", Regex("""(?<!\d)\+?\d[\d ().-]{5,24}\d(?!\d)"""), "[phone]"),
    DIGITS("All digits", Regex("""\d+"""), "[number]")
}

private val defaults = Mask.values().toSet() - setOf(Mask.DIGITS, Mask.HANDLES)

fun reviewText(source: String, masks: Set<Mask>, literal: String): String {
    var value = if (literal.isBlank()) source else source.replace(literal, "[hidden]", ignoreCase = true)
    for (mask in Mask.values()) if (mask in masks) value = mask.pattern.replace(value, mask.replacement)
    return value
}

fun formatReviewOutput(
    lines: List<String>,
    chosen: Set<Int>,
    masks: Set<Mask>,
    literal: String,
    format: String,
    defangOutput: Boolean = false,
): String {
    val selectedLines = chosen.sorted().mapNotNull { idx -> lines.getOrNull(idx) }
    if (selectedLines.isEmpty()) return ""
    if (format == "IOCs only") {
        val maskedJoined = selectedLines.joinToString("\n") { reviewText(it, masks, literal) }
        val iocs = OsintAnalyzers.extractIocs(maskedJoined)
        return if (iocs.isEmpty()) "(no unmasked IOCs found in selected lines)" else iocs.toPlainList(defanged = defangOutput)
    }
    return selectedLines.mapIndexed { n, line ->
        val masked = reviewText(line, masks, literal)
        val body = if (defangOutput || format == "Defanged") OsintAnalyzers.defang(masked) else masked
        when (format) {
            "Bullets" -> "• $body"
            "Numbered" -> "${n + 1}. $body"
            "Quote" -> "> $body"
            else -> body
        }
    }.joinToString("\n")
}

@Composable private fun Choices(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Ephemeral copy only. Leave the tab to discard the full draft. */
@Composable internal fun ReviewTab(initial: String) {
    val ctx = LocalContext.current
    var source by remember { mutableStateOf(initial) }
    var masks by remember { mutableStateOf(defaults) }
    var literal by remember { mutableStateOf("") }
    var caseSensitive by remember { mutableStateOf(false) }
    var find by remember { mutableStateOf("") }
    var format by remember { mutableStateOf("Plain") }
    var defangOutput by remember { mutableStateOf(false) }
    var larger by remember { mutableStateOf(false) }
    var mono by remember { mutableStateOf(false) }
    var compact by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf("Draft") }
    var chosen by remember { mutableStateOf(emptySet<Int>()) }
    val lines = remember(source) { source.lines() }
    val matching = remember(lines, find, caseSensitive) {
        lines.indices.filter { lines[it].isNotBlank() && lines[it].contains(find, !caseSensitive) }
    }
    val output = remember(lines, chosen, format, literal, masks, defangOutput) {
        formatReviewOutput(lines, chosen, masks, literal, format, defangOutput)
    }
    val style = MaterialTheme.typography.bodyMedium.copy(
        fontSize = if (larger) 18.sp else 14.sp,
        lineHeight = if (larger) 26.sp else 20.sp,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
    )
    fun update(value: String) {
        if (value.length > 24000 || value.count { it == '\n' || it == '\r' } > 999) {
            Toast.makeText(ctx, "Use a smaller excerpt (24,000 characters and 999 line breaks maximum).", Toast.LENGTH_SHORT).show()
            return
        }
        source = value
        chosen = emptySet()
        find = ""
    }
    Column(Modifier.fillMaxSize()) {
        Choices {
            listOf("Draft", "Select", "Mask", "Preview").forEach { name ->
                FilterChip(selected = page == name, onClick = { page = name }, label = { Text(name) })
            }
        }
        Text("${chosen.size} selected · ${output.length} output characters", style = MaterialTheme.typography.labelSmall)
        key(page) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (page) {
                    "Draft" -> item {
                        HeroPanel(
                            eyebrow = "PRIVATE REVIEW & SANITIZER",
                            title = "Redact Before Sharing",
                            body = "Paste text or start from Casebook. Redact identifiers, extract IOCs, or defang indicators offline before sharing. Leaving Review discards this draft.",
                            accent = KaeruTokens.Emerald,
                        ) {
                            OutlinedTextField(
                                source,
                                ::update,
                                Modifier.fillMaxWidth(),
                                minLines = 5,
                                maxLines = 10,
                                shape = RoundedCornerShape(14.dp),
                                textStyle = style,
                                label = { Text("Local draft") },
                            )
                            Spacer(Modifier.height(6.dp))
                            Choices {
                                TextButton(onClick = { update(""); literal = ""; masks = defaults }) { Text("Clear draft") }
                                Button(enabled = source.isNotBlank(), onClick = { page = "Select" }) { Text("Select lines") }
                            }
                        }
                    }
                    "Select" -> {
                        item {
                            OutlinedTextField(
                                find,
                                { find = it.take(128) },
                                Modifier.fillMaxWidth(),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("Filter lines · ${matching.size} matches") },
                            )
                            Choices {
                                FilterChip(caseSensitive, { caseSensitive = !caseSensitive }, { Text("Match case") })
                                TextButton(onClick = { chosen = chosen + matching }) { Text("Select matches") }
                                TextButton(onClick = { chosen = chosen - matching.toSet() }) { Text("Remove matches") }
                                TextButton(onClick = {
                                    chosen = lines.indices.filter { lines[it].isNotBlank() && it !in chosen }.toSet()
                                }) { Text("Invert all") }
                                TextButton(onClick = { chosen = emptySet() }) { Text("None") }
                            }
                            Text("Filtering keeps other selected lines. Preview includes every selection.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (matching.isEmpty()) Text("No matching lines. Check your draft or filter.", fontSize = 12.sp, color = KaeruTokens.Amber)
                        }
                        items(matching, key = { it }) { i ->
                            val selected = i in chosen
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) Color(0xFF143524).copy(alpha = 0.55f) else Color(0xFF121A24))
                                    .border(1.dp, if (selected) KaeruTokens.Emerald.copy(alpha = 0.45f) else KaeruTokens.BorderSubtle, RoundedCornerShape(10.dp))
                                    .toggleable(selected, role = Role.Checkbox) {
                                        chosen = if (selected) chosen - i else chosen + i
                                    }.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(selected, onCheckedChange = null)
                                StatusPill("${i + 1}", if (selected) KaeruTokens.Emerald else KaeruTokens.SlateMuted)
                                Spacer(Modifier.width(8.dp))
                                Text(lines[i], style = style, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    "Mask" -> item {
                        KaeruCard(accent = KaeruTokens.Cyan) {
                            SectionHeader("Redact in Output", count = masks.size, accent = KaeruTokens.Cyan)
                            Spacer(Modifier.height(4.dp))
                            Text("Select OSINT redaction rules. Automatic masks are heuristic — always inspect Preview before sharing.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Choices {
                                TextButton(onClick = { masks = defaults }) { Text("Standard") }
                                TextButton(onClick = { masks = Mask.values().toSet() }) { Text("All masks") }
                                TextButton(onClick = { masks = emptySet() }) { Text("None (keep IOCs)") }
                            }
                            for (mask in Mask.values()) {
                                val on = mask in masks
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (on) Color(0xFF161F2A) else Color.Transparent)
                                        .toggleable(on, role = Role.Checkbox) {
                                            masks = if (on) masks - mask else masks + mask
                                        }.padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(on, onCheckedChange = null)
                                    Text("   " + mask.label, fontSize = 13.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                literal,
                                { literal = it.take(128) },
                                Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                label = { Text("Also hide this literal phrase") },
                                singleLine = true,
                            )
                            TextButton(onClick = { masks = defaults; literal = "" }) { Text("Restore default masks") }
                        }
                    }
                    else -> item {
                        KaeruCard(accent = KaeruTokens.Emerald) {
                            SectionHeader("Sanitized Preview", accent = KaeruTokens.Emerald) {
                                StatusPill(format.uppercase(), KaeruTokens.Cyan)
                            }
                            Spacer(Modifier.height(6.dp))
                            Choices {
                                for (option in listOf("Plain", "Bullets", "Numbered", "Defanged", "Quote", "IOCs only")) {
                                    FilterChip(format == option, { format = option }, { Text(option) })
                                }
                            }
                            Choices {
                                FilterChip(defangOutput || format == "Defanged", { defangOutput = !defangOutput }, { Text("Defang IOCs") })
                                FilterChip(larger, { larger = !larger }, { Text("Large text") })
                                FilterChip(mono, { mono = !mono }, { Text("Monospace") })
                                FilterChip(compact, { compact = !compact }, { Text("Hide preview") })
                            }
                            Spacer(Modifier.height(6.dp))
                            if (chosen.isEmpty()) Text("Choose lines in Select before copying.", fontSize = 12.sp, color = KaeruTokens.Amber)
                            else if (!compact) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF161F2A))
                                        .border(1.dp, KaeruTokens.BorderSubtle, RoundedCornerShape(12.dp))
                                        .padding(12.dp),
                                ) {
                                    SelectionContainer { Text(output, style = style) }
                                }
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = {
                                    org.froggerpro.common.copyText(ctx, "Reviewed text", output)
                                    Toast.makeText(ctx, "Preview copied", Toast.LENGTH_SHORT).show()
                                }) { Text("Copy reviewed text") }
                            }
                        }
                    }
                }
            }
        }
    }
}
