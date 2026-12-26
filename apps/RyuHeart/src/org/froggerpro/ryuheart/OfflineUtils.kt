// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Zero-chroot offline utilities accessible from Workspace and Recon:
// IPv4 CIDR subnet calculator, Base64/URL/Hex/ROT13 codec, MD5/SHA-1/SHA-256/SHA-512 hasher,
// and indicator Defang/Refang.
package org.froggerpro.ryuheart

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.KvRow
import org.froggerpro.common.StatusPill
import org.froggerpro.common.StrengthMeter
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

object OfflineUtils {
    data class CidrInfo(
        val input: String,
        val cidr: String,
        val ip: String,
        val prefix: Int,
        val network: String,
        val broadcast: String,
        val netmask: String,
        val wildcard: String,
        val firstHost: String,
        val lastHost: String,
        val totalAddresses: Long,
        val usableHosts: Long,
        val scope: String,
    )

    enum class CodecMode(val label: String) {
        BASE64("Base64"),
        BASE64_URL("Base64URL"),
        URL("URL"),
        HEX("Hex"),
        ROT13("ROT13"),
    }

    data class HashSet(
        val md5: String,
        val sha1: String,
        val sha256: String,
        val sha512: String,
        val byteLength: Int,
    )

    private fun parseIpv4ToLong(ip: String): Long? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        var acc = 0L
        for (p in parts) {
            if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
            val v = p.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            acc = (acc shl 8) or v.toLong()
        }
        return acc
    }

    private fun longToIpv4(v: Long): String =
        "${(v ushr 24) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 8) and 0xFF}.${v and 0xFF}"

    private fun ipv4Scope(net: Long): String {
        val b0 = ((net ushr 24) and 0xFF).toInt()
        val b1 = ((net ushr 16) and 0xFF).toInt()
        return when {
            b0 == 10 -> "Private (RFC 1918 · 10.0.0.0/8)"
            b0 == 172 && b1 in 16..31 -> "Private (RFC 1918 · 172.16.0.0/12)"
            b0 == 192 && b1 == 168 -> "Private (RFC 1918 · 192.168.0.0/16)"
            b0 == 127 -> "Loopback (127.0.0.0/8)"
            b0 == 169 && b1 == 254 -> "Link-Local (169.254.0.0/16)"
            b0 == 100 && b1 in 64..127 -> "CGNAT / Shared (RFC 6598 · 100.64.0.0/10)"
            b0 in 224..239 -> "Multicast (224.0.0.0/4)"
            b0 >= 240 -> "Reserved (240.0.0.0/4)"
            b0 == 0 -> "This Network (0.0.0.0/8)"
            else -> "Public / Global Routable"
        }
    }

    /** Calculates IPv4 CIDR subnet boundaries. Accepts `a.b.c.d/p` or bare `a.b.c.d` (treated as /32). */
    fun calculateCidr(input: String): Result<CidrInfo> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Enter an IPv4 address or CIDR (e.g. 192.168.1.42/24)."))
        val slash = trimmed.indexOf('/')
        val ipPart = if (slash >= 0) trimmed.substring(0, slash) else trimmed
        val prefix = if (slash >= 0) {
            val p = trimmed.substring(slash + 1).trim().toIntOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid prefix length."))
            if (p !in 0..32) return Result.failure(IllegalArgumentException("Prefix must be between 0 and 32."))
            p
        } else 32

        val ipVal = parseIpv4ToLong(ipPart)
            ?: return Result.failure(IllegalArgumentException("Invalid IPv4 address: $ipPart"))
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val wildcard = mask.inv() and 0xFFFFFFFFL
        val network = ipVal and mask
        val broadcast = network or wildcard
        val total = 1L shl (32 - prefix)
        val (first, last, usable) = when (prefix) {
            32 -> Triple(network, network, 1L)
            31 -> Triple(network, broadcast, 2L) // RFC 3021 point-to-point
            else -> Triple(network + 1L, broadcast - 1L, (total - 2L).coerceAtLeast(0L))
        }
        return Result.success(
            CidrInfo(
                input = trimmed,
                cidr = "${longToIpv4(network)}/$prefix",
                ip = longToIpv4(ipVal),
                prefix = prefix,
                network = longToIpv4(network),
                broadcast = longToIpv4(broadcast),
                netmask = longToIpv4(mask),
                wildcard = longToIpv4(wildcard),
                firstHost = longToIpv4(first),
                lastHost = longToIpv4(last),
                totalAddresses = total,
                usableHosts = usable,
                scope = ipv4Scope(network),
            ),
        )
    }

    /** Encode or decode text using Base64, Base64URL, URL, Hex, or ROT13. */
    fun codec(mode: CodecMode, input: String, decode: Boolean): Result<String> = runCatching {
        when (mode) {
            CodecMode.BASE64 -> if (!decode) {
                Base64.getEncoder().encodeToString(input.toByteArray(Charsets.UTF_8))
            } else {
                val cleaned = input.trim().filter { !it.isWhitespace() }
                String(Base64.getDecoder().decode(cleaned), Charsets.UTF_8)
            }
            CodecMode.BASE64_URL -> if (!decode) {
                Base64.getUrlEncoder().withoutPadding().encodeToString(input.toByteArray(Charsets.UTF_8))
            } else {
                val cleaned = input.trim().filter { !it.isWhitespace() }
                val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
                String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
            }
            CodecMode.URL -> if (!decode) {
                URLEncoder.encode(input, "UTF-8").replace("+", "%20")
            } else {
                URLDecoder.decode(input, "UTF-8")
            }
            CodecMode.HEX -> if (!decode) {
                toHex(input.toByteArray(Charsets.UTF_8))
            } else {
                val cleaned = input.trim().replace("0x", "", ignoreCase = true)
                    .filter { !it.isWhitespace() && it != ':' && it != '-' }
                if (cleaned.length % 2 != 0) throw IllegalArgumentException("Hex string must have an even number of digits.")
                val out = ByteArray(cleaned.length / 2)
                for (i in out.indices) {
                    val hi = Character.digit(cleaned[i * 2], 16)
                    val lo = Character.digit(cleaned[i * 2 + 1], 16)
                    if (hi < 0 || lo < 0) throw IllegalArgumentException("Invalid hex digit at index ${i * 2}.")
                    out[i] = ((hi shl 4) or lo).toByte()
                }
                String(out, Charsets.UTF_8)
            }
            CodecMode.ROT13 -> rot13(input)
        }
    }

    fun rot13(input: String): String = buildString(input.length) {
        for (ch in input) {
            append(
                when (ch) {
                    in 'a'..'z' -> ('a'.code + (ch.code - 'a'.code + 13) % 26).toChar()
                    in 'A'..'Z' -> ('A'.code + (ch.code - 'A'.code + 13) % 26).toChar()
                    else -> ch
                },
            )
        }
    }

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        val hexChars = "0123456789abcdef"
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(hexChars[v ushr 4])
            append(hexChars[v and 0x0F])
        }
    }

    fun digest(algorithm: String, bytes: ByteArray): String =
        toHex(MessageDigest.getInstance(algorithm).digest(bytes))

    fun hashes(input: String): HashSet {
        val bytes = input.toByteArray(Charsets.UTF_8)
        return HashSet(
            md5 = digest("MD5", bytes),
            sha1 = digest("SHA-1", bytes),
            sha256 = digest("SHA-256", bytes),
            sha512 = digest("SHA-512", bytes),
            byteLength = bytes.size,
        )
    }

    /** Quick hint when the user pastes an existing hex digest into the Hash tab. */
    fun identifyHashFormat(input: String): String? {
        val t = input.trim()
        if (t.isEmpty() || !t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return when (t.length) {
            32 -> "Looks like a 128-bit hex digest (MD5 / NTLM)"
            40 -> "Looks like a 160-bit hex digest (SHA-1)"
            56 -> "Looks like a 224-bit hex digest (SHA-224)"
            64 -> "Looks like a 256-bit hex digest (SHA-256)"
            96 -> "Looks like a 384-bit hex digest (SHA-384)"
            128 -> "Looks like a 512-bit hex digest (SHA-512)"
            else -> null
        }
    }

    /** Defangs URLs, domains, IPs and emails for safe sharing in notes/reports. */
    fun defang(input: String): String {
        var s = input
        s = s.replace(Regex("(?i)\\bhttps://"), "hxxps://")
        s = s.replace(Regex("(?i)\\bhttp://"), "hxxp://")
        s = s.replace(Regex("(?i)\\bftp://"), "fxp://")
        s = s.replace(".", "[.]")
        s = s.replace("@", "[@]")
        return s
    }

    /** Restores defanged URLs, domains, IPs and emails to standard form. */
    fun refang(input: String): String {
        var s = input
        s = s.replace(Regex("(?i)hxxps://"), "https://")
        s = s.replace(Regex("(?i)hxxp://"), "http://")
        s = s.replace(Regex("(?i)fxp://"), "ftp://")
        s = s.replace("[.]", ".")
        s = s.replace("(.)", ".")
        s = s.replace("[dot]", ".", ignoreCase = true)
        s = s.replace("[@]", "@")
        s = s.replace("(@)", "@")
        s = s.replace("[:]", ":")
        return s
    }
}

private fun copyToClipboard(ctx: Context, label: String, text: String) {
    org.froggerpro.common.copyText(ctx, label, text)
}

@Composable
fun OfflineUtilityDialog(model: AppModel, onDismiss: () -> Unit) {
    val tabs = listOf("CIDR", "Codec", "Hash", "Defang")
    var selected by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val defaultTarget = model.vars["TARGET"].orEmpty()
        .ifBlank { model.reconTarget.value }
        .ifBlank { model.vars["DOMAIN"].orEmpty() }
    val defaultUrl = model.vars["URL"].orEmpty()
        .ifBlank { defaultTarget }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaeruTokens.Cyan.copy(alpha = 0.14f))
                    .border(1.dp, KaeruTokens.Cyan.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Build, contentDescription = null, tint = KaeruTokens.Cyan, modifier = Modifier.size(20.dp))
            }
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Offline Utilities", fontWeight = FontWeight.Bold)
                Text(
                    "Local Android crypto, subnet & codec tools",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 500.dp)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    tabs.forEachIndexed { i, title ->
                        FilterChip(
                            selected = selected == i,
                            onClick = { selected = i },
                            label = { Text(title) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    when (selected) {
                        0 -> CidrUtilityTab(defaultTarget) { label, text ->
                            copyToClipboard(ctx, label, text)
                            model.message.value = "Copied $label to clipboard."
                        }
                        1 -> CodecUtilityTab(defaultUrl) { label, text ->
                            copyToClipboard(ctx, label, text)
                            model.message.value = "Copied $label to clipboard."
                        }
                        2 -> HashUtilityTab(defaultTarget) { label, text ->
                            copyToClipboard(ctx, label, text)
                            model.message.value = "Copied $label to clipboard."
                        }
                        else -> DefangUtilityTab(defaultUrl) { label, text ->
                            copyToClipboard(ctx, label, text)
                            model.message.value = "Copied $label to clipboard."
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CidrUtilityTab(seed: String, onCopy: (String, String) -> Unit) {
    var input by remember { mutableStateOf(if (seed.contains('.') && seed.firstOrNull()?.isDigit() == true) seed else "192.168.1.42/24") }
    val res = remember(input) { OfflineUtils.calculateCidr(input) }

    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        singleLine = true,
        label = { Text("IPv4 / CIDR (e.g. 10.10.0.5/24)") },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
        listOf("/24", "/28", "/30", "/16").forEach { suffix ->
            AssistChip(
                onClick = {
                    val base = input.substringBefore('/').ifBlank { "192.168.1.0" }
                    input = "$base$suffix"
                },
                label = { Text(suffix) },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    res.onFailure { err ->
        Text(err.message ?: "Invalid CIDR", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }.onSuccess { info ->
        val summary = buildString {
            appendLine("CIDR:       ${info.cidr}")
            appendLine("Network:    ${info.network}")
            appendLine("Broadcast:  ${info.broadcast}")
            appendLine("Netmask:    ${info.netmask}")
            appendLine("Wildcard:   ${info.wildcard}")
            appendLine("Usable:     ${info.firstHost} - ${info.lastHost}")
            appendLine("Hosts:      ${info.usableHosts} usable (${info.totalAddresses} total)")
            append("Scope:      ${info.scope}")
        }
        Panel("Subnet details", action = { StatusPill(info.scope.substringBefore(' '), KaeruTokens.Cyan) }) {
            KvRow("CIDR", info.cidr, KaeruTokens.Emerald) { onCopy("CIDR", info.cidr) }
            KvRow("Network", info.network) { onCopy("Network", info.network) }
            KvRow("Broadcast", info.broadcast) { onCopy("Broadcast", info.broadcast) }
            KvRow("Netmask", info.netmask) { onCopy("Netmask", info.netmask) }
            KvRow("Wildcard", info.wildcard) { onCopy("Wildcard", info.wildcard) }
            KvRow("Usable range", "${info.firstHost} – ${info.lastHost}") { onCopy("Range", "${info.firstHost} - ${info.lastHost}") }
            KvRow("Host capacity", "${info.usableHosts} usable (${info.totalAddresses} total)", KaeruTokens.Cyan)
            KvRow("Scope", info.scope)
            TextButton(onClick = { onCopy("CIDR summary", summary) }) {
                Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Copy full summary")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodecUtilityTab(seed: String, onCopy: (String, String) -> Unit) {
    var mode by remember { mutableStateOf(OfflineUtils.CodecMode.BASE64) }
    var decode by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf(seed) }
    val res = remember(mode, decode, input) {
        if (input.isEmpty()) Result.success("") else OfflineUtils.codec(mode, input, decode)
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (m in OfflineUtils.CodecMode.values()) {
            FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(m.label) })
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
        FilterChip(selected = !decode, onClick = { decode = false }, label = { Text("Encode") })
        FilterChip(selected = decode, onClick = { decode = true }, label = { Text("Decode") })
    }
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        label = { Text(if (decode) "Encoded text" else "Plain text") },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        maxLines = 4,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    Spacer(Modifier.height(8.dp))
    res.onFailure { err ->
        Text(err.message ?: "Decode error", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }.onSuccess { out ->
        if (out.isNotEmpty()) {
            UtilityOutputCard("${mode.label} ${if (decode) "Decoded" else "Encoded"}", out) {
                onCopy(mode.label, out)
            }
        }
    }
}

@Composable
private fun HashUtilityTab(seed: String, onCopy: (String, String) -> Unit) {
    var input by remember { mutableStateOf(seed) }
    val hs = remember(input) { OfflineUtils.hashes(input) }
    val hint = remember(input) { OfflineUtils.identifyHashFormat(input) }

    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        label = { Text("Text to hash (UTF-8) or paste hex digest") },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        maxLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    if (hint != null) {
        Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
    }
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val strengthSpecs = listOf(
            Triple("MD5", hs.md5, 32.0 to "Legacy · 128-bit (weak)"),
            Triple("SHA-1", hs.sha1, 50.0 to "Deprecated · 160-bit"),
            Triple("SHA-256", hs.sha256, 128.0 to "Strong · 256-bit"),
            Triple("SHA-512", hs.sha512, 128.0 to "Strong · 512-bit"),
        )
        for ((alg, digest, meter) in strengthSpecs) {
            Panel(title = "$alg (${hs.byteLength} B)") {
                StrengthMeter(bits = meter.first, label = meter.second)
                SelectionContainer {
                    Text(
                        digest,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .padding(8.dp),
                    )
                }
                TextButton(onClick = { onCopy(alg, digest) }) {
                    Icon(Icons.Default.ContentCopy, null, Modifier.size(14.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Copy $alg")
                }
            }
        }
    }
}

@Composable
private fun DefangUtilityTab(seed: String, onCopy: (String, String) -> Unit) {
    var input by remember { mutableStateOf(seed.ifBlank { "https://suspicious.example.com/login?u=test@example.com" }) }
    var refangMode by remember { mutableStateOf(false) }
    val out = remember(input, refangMode) {
        if (refangMode) OfflineUtils.refang(input) else OfflineUtils.defang(input)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !refangMode, onClick = { refangMode = false }, label = { Text("Defang") })
        FilterChip(selected = refangMode, onClick = { refangMode = true }, label = { Text("Refang") })
    }
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        label = { Text(if (refangMode) "Defanged indicator(s)" else "URL, domain, IP or email") },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        maxLines = 4,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
    Spacer(Modifier.height(8.dp))
    if (out.isNotEmpty()) {
        UtilityOutputCard(if (refangMode) "Refanged" else "Defanged", out) {
            onCopy(if (refangMode) "refanged indicator" else "defanged indicator", out)
        }
    }
}

@Composable
private fun UtilityOutputCard(title: String, value: String, onCopy: () -> Unit) {
    Panel() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = KaeruTokens.Emerald, modifier = Modifier.weight(1f))
            IconButton(onClick = onCopy) {
                Icon(Icons.Default.ContentCopy, "Copy $title", tint = KaeruTokens.Emerald, modifier = Modifier.size(18.dp))
            }
        }
        SelectionContainer {
            Text(
                value,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            )
        }
    }
}
