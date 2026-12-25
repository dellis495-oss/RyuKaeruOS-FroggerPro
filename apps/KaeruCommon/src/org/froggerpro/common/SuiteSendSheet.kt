// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// One "Send to" entry point for every Kaeru app: shows what the text is, exactly what will be
// handed over, and only the installed apps that can use it. Nothing leaves the app until a tap.
package org.froggerpro.common

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Chip that opens [SuiteSendDialog]. [text] runs only on tap, so building a long report costs
 * nothing until it is wanted.
 */
@Composable
fun SuiteSendChip(
    text: () -> String,
    subject: String? = null,
    label: String = "Send to…",
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var pending by remember { mutableStateOf<String?>(null) }
    AssistChip(
        enabled = enabled,
        onClick = { pending = text() },
        label = { Text(label) },
        leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp)) },
        modifier = modifier,
    )
    pending?.let { SuiteSendDialog(it, subject) { pending = null } }
}

@Composable
fun SuiteSendDialog(text: String, subject: String? = null, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val kind = remember(text) { SuiteRoutes.classify(text) }
    var routes by remember(text) { mutableStateOf<List<SuiteRoute>?>(null) }
    LaunchedEffect(text) {
        routes = withContext(Dispatchers.IO) {
            val installed = KaeruSuite.installedApps(ctx).toSet()
            SuiteRoutes.routesFor(text, KaeruSuite.self(ctx), hasRecon = SuiteApp.RECON in installed)
                .filter { it.app in installed }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send to a Kaeru app") },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(kind.label, KaeruTokens.Cyan)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (text.length > SuiteRoutes.MAX_TEXT) {
                            "First ${SuiteRoutes.MAX_TEXT} of ${text.length} characters"
                        } else {
                            "${text.trim().length} characters"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    text.trim().take(400).ifEmpty { "Nothing to send yet." },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val found = routes
                when {
                    found == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    found.isEmpty() && text.isNotBlank() -> Text("No installed Kaeru app can use this.")
                    else -> found.forEach { route ->
                        RouteRow(route) {
                            if (KaeruSuite.sendTextToApp(ctx, route.app.pkg, route.payload, subject, tab = route.tab)) {
                                onDismiss()
                            } else {
                                Toast.makeText(ctx, "${route.app.label} could not open this", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RouteRow(route: SuiteRoute, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KaeruMark(symbol = route.app.mark)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(route.app.label, fontWeight = FontWeight.SemiBold)
            Text(
                route.action,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
