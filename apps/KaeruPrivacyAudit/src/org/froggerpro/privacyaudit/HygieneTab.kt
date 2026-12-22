// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline Privacy Hygiene Studio:
// 1. Offline URL Tracker Scrubber & Redirect Unwrapper (SafeLinks/Google/Meta/YouTube/Proofpoint + Punycode/IDN)
// 2. Expanded CSPRNG Secret & Passphrase Studio (Password, Diceware, Hex 128/256, Base64URL, UUIDv4)
// 3. Offline Password Strength & Pattern Auditor (masked input, effective entropy, crack-time tier, walks/dates/repeats)
// 4. Deep Unicode Confusable, Trojan-Source (U+202E) & Tag-Stego Inspector
package org.froggerpro.privacyaudit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.StatusPill
import org.froggerpro.common.StrengthMeter
import org.froggerpro.common.SuiteKind
import org.froggerpro.common.SuiteRoutes
import org.froggerpro.common.entropyTier

private enum class HygieneSection(val title: String) {
    ALL("All Tools"),
    URL_SCRUB("URL Scrubber"),
    SECRETS("Secret Studio"),
    PW_AUDIT("Password Audit"),
    UNICODE("Unicode Stego"),
}

@Composable
internal fun HygieneTab(incomingText: String? = null, onConsumeText: () -> Unit = {}) {
    var activeSection by remember { mutableStateOf(HygieneSection.ALL) }
    // Held here, not in the cards: a lazy list forgets a card's input once it scrolls away.
    val urlInput = remember { mutableStateOf("") }
    val urlResult = remember { mutableStateOf<PrivacyTools.UrlCleanResult?>(null) }
    val unicodeInput = remember { mutableStateOf("") }
    val unicodeReport = remember { mutableStateOf<PrivacyTools.DeepUnicodeReport?>(null) }

    LaunchedEffect(incomingText) {
        if (incomingText != null) {
            if (SuiteRoutes.classify(incomingText) == SuiteKind.URL) {
                urlInput.value = incomingText
                urlResult.value = null
                activeSection = HygieneSection.URL_SCRUB
            } else {
                unicodeInput.value = incomingText
                unicodeReport.value = PrivacyTools.inspectUnicodeDeep(incomingText)
                activeSection = HygieneSection.UNICODE
            }
            onConsumeText()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            HygieneSection.entries.forEach { sec ->
                FilterChip(
                    selected = activeSection == sec,
                    onClick = { activeSection = sec },
                    label = { Text(sec.title, fontSize = 11.sp) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            if (activeSection == HygieneSection.ALL || activeSection == HygieneSection.URL_SCRUB) {
                item(key = "url_scrubber") { UrlScrubberCard(urlInput, urlResult) }
            }
            if (activeSection == HygieneSection.ALL || activeSection == HygieneSection.SECRETS) {
                item(key = "secret_studio") { SecretStudioCard() }
            }
            if (activeSection == HygieneSection.ALL || activeSection == HygieneSection.PW_AUDIT) {
                item(key = "password_auditor") { PasswordAuditorCard() }
            }
            if (activeSection == HygieneSection.ALL || activeSection == HygieneSection.UNICODE) {
                item(key = "unicode_inspector") { UnicodeInspectorCard(unicodeInput, unicodeReport) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UrlScrubberCard(input: MutableState<String>, output: MutableState<PrivacyTools.UrlCleanResult?>) {
    val ctx = LocalContext.current
    var rawUrl by input
    var cleanMode by remember { mutableStateOf(PrivacyTools.UrlCleanMode.STANDARD) }
    var result by output

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.url_tracker_scrubber),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = rawUrl,
                onValueChange = { rawUrl = it },
                label = { Text(stringResource(R.string.paste_url_to_scrub)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PrivacyTools.UrlCleanMode.entries.forEach { m ->
                    FilterChip(
                        selected = cleanMode == m,
                        onClick = {
                            cleanMode = m
                            if (rawUrl.isNotBlank()) result = PrivacyTools.cleanUrl(rawUrl, m)
                        },
                        label = { Text(m.title, fontSize = 11.sp) },
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    enabled = rawUrl.isNotBlank(),
                    onClick = { result = PrivacyTools.cleanUrl(rawUrl, cleanMode) },
                ) { Text(stringResource(R.string.scrub_url)) }
                AssistChip(
                    onClick = {
                        val pasted = readClipboardText(ctx)
                        if (pasted.isNotBlank()) {
                            rawUrl = pasted
                            result = PrivacyTools.cleanUrl(pasted, cleanMode)
                        }
                    },
                    leadingIcon = { Icon(Icons.Filled.ContentPaste, null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Paste", fontSize = 11.sp) },
                )
                if (rawUrl.isNotEmpty()) {
                    AssistChip(
                        onClick = { rawUrl = ""; result = null },
                        leadingIcon = { Icon(Icons.Filled.Delete, null, modifier = Modifier.size(14.dp)) },
                        label = { Text("Clear", fontSize = 11.sp) },
                    )
                }
            }
            result?.let { r ->
                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (r.unwrappedFrom != null) {
                        StatusPill("UNWRAPPED: ${r.unwrappedFrom}", KaeruTokens.Cyan)
                    }
                    StatusPill(
                        if (r.removedParams.isEmpty()) "0 TRACKERS STRIPPED" else "${r.removedParams.size} PARAM(S) STRIPPED",
                        if (r.removedParams.isEmpty()) KaeruTokens.Emerald else KaeruTokens.Amber,
                    )
                    if (r.punycodeWarning) StatusPill("PUNYCODE (xn--)", KaeruTokens.Crimson)
                    if (r.homographWarning) StatusPill("IDN HOMOGRAPH RISK", KaeruTokens.Crimson)
                    if (r.isCleartextHttp) StatusPill("CLEARTEXT HTTP", KaeruTokens.Amber)
                }
                if (r.hostDecoded != null) {
                    Text(
                        "Decoded IDN host: ${r.hostDecoded}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = KaeruTokens.Crimson,
                    )
                }
                if (r.removedParams.isNotEmpty()) {
                    Text(
                        "Removed: ${r.removedParams.joinToString(", ")}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = KaeruTokens.Amber,
                    )
                }
                SelectionContainer {
                    Text(r.cleaned, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                }
                AssistChip(
                    onClick = { copySecret(ctx, "clean URL", r.cleaned, sensitive = false) },
                    label = { Text(stringResource(R.string.copy_clean)) },
                    leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecretStudioCard() {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(PrivacyTools.SecretMode.PASSWORD) }
    var secret by remember { mutableStateOf("") }
    var entropy by remember { mutableStateOf(0.0) }

    // Password options
    var pwLen by remember { mutableStateOf(24f) }
    var useUpper by remember { mutableStateOf(true) }
    var useLower by remember { mutableStateOf(true) }
    var useDigits by remember { mutableStateOf(true) }
    var useSymbols by remember { mutableStateOf(true) }
    var excludeAmbig by remember { mutableStateOf(false) }

    // Diceware options
    var wordCount by remember { mutableStateOf(6f) }
    var separator by remember { mutableStateOf("-") }
    var capitalize by remember { mutableStateOf(false) }
    var appendDigit by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.offline_csprng_password_passphrase),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PrivacyTools.SecretMode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { mode = m },
                        label = { Text(m.title, fontSize = 11.sp) },
                    )
                }
            }

            when (mode) {
                PrivacyTools.SecretMode.PASSWORD -> {
                    Text(stringResource(R.string.length_1_s, pwLen.toInt()), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = pwLen,
                        onValueChange = { pwLen = it },
                        valueRange = 12f..64f,
                        steps = 51,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(selected = useUpper, onClick = { useUpper = !useUpper }, label = { Text("A-Z", fontSize = 11.sp) })
                        FilterChip(selected = useLower, onClick = { useLower = !useLower }, label = { Text("a-z", fontSize = 11.sp) })
                        FilterChip(selected = useDigits, onClick = { useDigits = !useDigits }, label = { Text("0-9", fontSize = 11.sp) })
                        FilterChip(selected = useSymbols, onClick = { useSymbols = !useSymbols }, label = { Text(stringResource(R.string.symbols), fontSize = 11.sp) })
                        FilterChip(selected = excludeAmbig, onClick = { excludeAmbig = !excludeAmbig }, label = { Text("No 0O1lI", fontSize = 11.sp) })
                    }
                }
                PrivacyTools.SecretMode.PASSPHRASE -> {
                    Text("Words: ${wordCount.toInt()}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = wordCount,
                        onValueChange = { wordCount = it },
                        valueRange = 4f..10f,
                        steps = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("-" to "-", "_" to "_", "." to ".", " " to "Space").forEach { (sep, lbl) ->
                            FilterChip(
                                selected = separator == sep,
                                onClick = { separator = sep },
                                label = { Text("Sep: $lbl", fontSize = 11.sp) },
                            )
                        }
                        FilterChip(selected = capitalize, onClick = { capitalize = !capitalize }, label = { Text("Capitalize", fontSize = 11.sp) })
                        FilterChip(selected = appendDigit, onClick = { appendDigit = !appendDigit }, label = { Text("+ Digit", fontSize = 11.sp) })
                    }
                }
                else -> {
                    Text(
                        "CSPRNG ${mode.title} via java.security.SecureRandom (100% offline).",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    val pair = when (mode) {
                        PrivacyTools.SecretMode.PASSWORD -> PrivacyTools.generateCustomPassword(
                            PrivacyTools.PasswordOptions(
                                length = pwLen.toInt(),
                                useLower = useLower,
                                useUpper = useUpper,
                                useDigits = useDigits,
                                useSymbols = useSymbols,
                                excludeAmbiguous = excludeAmbig,
                            ),
                        )
                        PrivacyTools.SecretMode.PASSPHRASE -> PrivacyTools.generateCustomPassphrase(
                            PrivacyTools.PassphraseOptions(
                                words = wordCount.toInt(),
                                separator = separator,
                                capitalize = capitalize,
                                appendDigit = appendDigit,
                            ),
                            PrivacyAuditEngine.wordlist(ctx),
                        )
                        PrivacyTools.SecretMode.HEX_128 -> PrivacyTools.generateHexToken(128)
                        PrivacyTools.SecretMode.HEX_256 -> PrivacyTools.generateHexToken(256)
                        PrivacyTools.SecretMode.BASE64URL -> PrivacyTools.generateBase64UrlSecret(32)
                        PrivacyTools.SecretMode.UUID_V4 -> PrivacyTools.generateUuidV4()
                    }
                    secret = pair.first
                    entropy = pair.second
                }) { Text(stringResource(R.string.generate)) }

                OutlinedButton(onClick = {
                    val (p, e) = PrivacyAuditEngine.generateStrongPassphrase(ctx)
                    secret = p
                    entropy = e
                }) { Text(stringResource(R.string.passphrase_77_bits)) }
            }

            if (secret.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                SelectionContainer {
                    Text(secret, fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                }
                StrengthMeter(
                    bits = entropy,
                    label = stringResource(
                        R.string.strength_1_s_2_s_bits,
                        stringResource(listOf(R.string.tier_0, R.string.tier_1, R.string.tier_2, R.string.tier_3, R.string.tier_4)[entropyTier(entropy)]),
                        "%.0f".format(entropy),
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { copySecret(ctx, "secret", secret, sensitive = true) },
                        label = { Text(stringResource(R.string.copy)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                    )
                    AssistChip(
                        onClick = { secret = ""; wipeClipboard(ctx) },
                        label = { Text(stringResource(R.string.clear_wipe_clipboard)) },
                        leadingIcon = { Icon(Icons.Filled.CleaningServices, null) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasswordAuditorCard() {
    var candidate by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    val audit = remember(candidate) { PrivacyTools.auditPassword(candidate) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.password_auditor_title),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = candidate,
                onValueChange = { candidate = it },
                label = { Text(stringResource(R.string.enter_password_to_audit)) },
                singleLine = true,
                visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { reveal = !reveal }) {
                        Icon(
                            if (reveal) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (reveal) "Hide" else "Show",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (candidate.isNotEmpty()) {
                val tierLabel = stringResource(
                    listOf(R.string.tier_0, R.string.tier_1, R.string.tier_2, R.string.tier_3, R.string.tier_4)[audit.tierIndex],
                )
                StrengthMeter(
                    bits = audit.effectiveEntropyBits,
                    label = "$tierLabel · ${"%.0f".format(audit.effectiveEntropyBits)} effective bits (raw ${"%.0f".format(audit.rawEntropyBits)})",
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(
                        audit.crackTimeTier,
                        when {
                            audit.tierIndex <= 1 -> KaeruTokens.Crimson
                            audit.tierIndex == 2 -> KaeruTokens.Amber
                            else -> KaeruTokens.Emerald
                        },
                    )
                    StatusPill("Len ${audit.length}", KaeruTokens.Cyan)
                    if (audit.hasLower) StatusPill("a-z", KaeruTokens.Emerald)
                    if (audit.hasUpper) StatusPill("A-Z", KaeruTokens.Emerald)
                    if (audit.hasDigits) StatusPill("0-9", KaeruTokens.Emerald)
                    if (audit.hasSymbols) StatusPill("!@#", KaeruTokens.Emerald)
                    if (audit.hasUnicode) StatusPill("Unicode", KaeruTokens.Violet)
                }
                if (audit.warnings.isEmpty()) {
                    Text("No keyboard walks, sequences, repeats, dates, or common weak patterns detected.", fontSize = 11.sp, color = KaeruTokens.Emerald)
                } else {
                    audit.warnings.forEach { w ->
                        Text("⚠ $w", fontSize = 11.sp, color = KaeruTokens.Amber)
                    }
                }
                AssistChip(
                    onClick = { candidate = ""; reveal = false },
                    leadingIcon = { Icon(Icons.Filled.Delete, null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Clear Input", fontSize = 11.sp) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnicodeInspectorCard(input: MutableState<String>, output: MutableState<PrivacyTools.DeepUnicodeReport?>) {
    val ctx = LocalContext.current
    var rawText by input
    var report by output

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.invisible_unicode_homoglyph_sanitizer),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            OutlinedTextField(
                value = rawText,
                onValueChange = { rawText = it },
                label = { Text(stringResource(R.string.paste_text_or_domain_to_inspect_sanitize)) },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = rawText.isNotEmpty(),
                    onClick = { report = PrivacyTools.inspectUnicodeDeep(rawText) },
                ) { Text(stringResource(R.string.sanitize_inspect)) }
                AssistChip(
                    onClick = {
                        val pasted = readClipboardText(ctx)
                        if (pasted.isNotEmpty()) {
                            rawText = pasted
                            report = PrivacyTools.inspectUnicodeDeep(pasted)
                        }
                    },
                    leadingIcon = { Icon(Icons.Filled.ContentPaste, null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Paste", fontSize = 11.sp) },
                )
                if (rawText.isNotEmpty()) {
                    AssistChip(
                        onClick = { rawText = ""; report = null },
                        leadingIcon = { Icon(Icons.Filled.Delete, null, modifier = Modifier.size(14.dp)) },
                        label = { Text("Clear", fontSize = 11.sp) },
                    )
                }
            }
            report?.let { r ->
                HorizontalDivider()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(
                        "BiDi/Trojan: ${r.trojanBidiCount}",
                        if (r.trojanBidiCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                    )
                    StatusPill(
                        "Tag Stego: ${r.tagStegoCount}",
                        if (r.tagStegoCount > 0) KaeruTokens.Crimson else KaeruTokens.Emerald,
                    )
                    StatusPill(
                        "Zero-Width: ${r.zeroWidthCount}",
                        if (r.zeroWidthCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald,
                    )
                    StatusPill(
                        "Homoglyphs: ${r.homoglyphCount}",
                        if (r.homoglyphCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald,
                    )
                }
                if (r.scriptsFound.isNotEmpty()) {
                    Text(
                        "Scripts: ${r.scriptsFound.joinToString(", ")}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(R.string.removed_1_s_invisible_zero_width_char_s, r.removedCount),
                    fontSize = 12.sp,
                    color = if (r.removedCount > 0) KaeruTokens.Amber else KaeruTokens.Emerald,
                )
                if (r.mixedScriptWarning) {
                    Text(
                        stringResource(R.string.warning_mixed_latin_cyrillic_greek_chara),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.Crimson,
                    )
                }
                if (r.hiddenTagPayload.isNotEmpty()) {
                    Text(
                        "DECODED HIDDEN TAG PAYLOAD: \"${r.hiddenTagPayload}\"",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = KaeruTokens.Crimson,
                    )
                }
                if (r.findings.isNotEmpty()) {
                    Text("Per-Codepoint Findings (${r.findings.size}):", fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                    r.findings.take(30).forEach { f ->
                        val color = when (f.kind) {
                            PrivacyTools.UnicodeFindingKind.TROJAN_BIDI,
                            PrivacyTools.UnicodeFindingKind.TAG_STEGO,
                            -> KaeruTokens.Crimson
                            else -> KaeruTokens.Amber
                        }
                        Text(
                            "#${f.index} · ${f.hex} [${f.script}] ${f.kind.label}: ${f.name}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = color,
                        )
                    }
                    if (r.findings.size > 30) {
                        Text("…and ${r.findings.size - 30} more codepoints", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                SelectionContainer {
                    Text(r.cleaned, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { copySecret(ctx, "sanitized text", r.cleaned, sensitive = false) },
                        label = { Text(stringResource(R.string.copy_clean)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                    )
                    if (r.homoglyphCount > 0 && r.deconfusable != r.cleaned) {
                        AssistChip(
                            onClick = { copySecret(ctx, "ASCII de-homoglyphed text", r.deconfusable, sensitive = false) },
                            label = { Text("Copy ASCII Normalized") },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                        )
                    }
                }
            }
        }
    }
}
