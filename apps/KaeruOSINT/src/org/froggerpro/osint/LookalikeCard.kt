// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.osint

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.froggerpro.common.KaeruCard
import org.froggerpro.common.KaeruTokens
import org.froggerpro.common.SectionHeader

private const val AT_ONCE = 6

/** Finds registered names that could pass for the target domain. Asks only the chosen DNS service, never the sites. */
@Composable
internal fun LookalikeCard(target: String, useTor: Boolean, torUp: Boolean?, provider: DohProvider) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val names = remember(target) { Lookalikes.generate(target) }
    var results by remember(target) { mutableStateOf<List<Lookalikes.Result>>(emptyList()) }
    var job by remember(target) { mutableStateOf<Job?>(null) }
    androidx.compose.runtime.DisposableEffect(target) { onDispose { job?.cancel() } }

    KaeruCard {
        SectionHeader("Lookalike domains", count = names.size.takeIf { it > 0 })
        Text(
            if (names.isEmpty()) "Enter a domain above to find names that could be mistaken for it."
            else "Likely typos and lookalikes of this domain. The check asks ${provider.label} ${if (useTor) "over Tor" else "directly, so it sees your IP address"}. The sites themselves are not opened.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (names.isEmpty()) return@KaeruCard
        val running = job?.isActive == true && results.size < names.size
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running) {
                OutlinedButton(onClick = { job?.cancel(); job = null }) { Text("Stop") }
            } else {
                Button(enabled = !(useTor && torUp == false), onClick = {
                    results = emptyList()
                    job = scope.launch {
                        for (part in names.chunked(AT_ONCE)) {
                            results = results + coroutineScope {
                                part.map { c ->
                                    async { Lookalikes.Result(c.domain, c.kind, Lookalikes.stateOf(OsintEngine.dnsStatus(c.domain, useTor, provider))) }
                                }.awaitAll()
                            }
                        }
                    }
                }) { Text("Check which exist") }
            }
            if (results.isNotEmpty()) {
                OutlinedButton(onClick = { copyText(ctx, "Lookalike domains", Lookalikes.csv(results)) }) { Text("Copy as CSV") }
            }
        }
        if (running) LinearProgressIndicator(progress = { results.size.toFloat() / names.size }, modifier = Modifier.fillMaxWidth())
        if (results.isNotEmpty()) {
            val found = results.filter { it.state == Lookalikes.State.REGISTERED }
            val silent = results.count { it.state == Lookalikes.State.UNKNOWN }
            Text(
                "${found.size} registered, ${results.size} of ${names.size} checked" + if (silent > 0) ", $silent gave no answer" else "",
                fontWeight = FontWeight.Bold,
            )
            for (r in found) {
                KaeruCard(flat = true) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.domain, fontWeight = FontWeight.Bold)
                            Text(r.kind, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("Registered", color = KaeruTokens.Amber)
                    }
                }
            }
            Text(
                "Registered does not mean hostile: the owner often buys these names too.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
