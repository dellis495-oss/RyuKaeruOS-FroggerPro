// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.panel

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.froggerpro.common.bridge.StatusSnapshot
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.api.SessionWipe
import org.froggerpro.launcher.bridge.RyuBridge
import org.froggerpro.launcher.bridge.RyuFavorite
import org.froggerpro.launcher.core.Shortcut

private data class SuiteApp(val label: String, val pkg: String, val action: String? = null)

private val SUITE = listOf(
    SuiteApp("RyuHeart", "org.froggerpro.ryuheart"),
    SuiteApp("OSINT", "org.froggerpro.osint"),
    SuiteApp("Recon", "org.froggerpro.recon"),
    SuiteApp("Dolphy", "org.froggerpro.dolphy"),
    SuiteApp("Files", "org.froggerpro.files"),
    SuiteApp("Privacy", "org.froggerpro.privacyaudit"),
    SuiteApp("Keyboard", "org.froggerpro.keyboard"),
    SuiteApp("Security", "org.froggerpro.ryuheart", "org.froggerpro.ryuheart.action.SECURITY_SETTINGS"),
)

/** Label → RyuHeart Role name. */
private val ROLES = listOf("Red" to "RED", "Blue" to "BLUE", "DarkTor" to "DARK", "RF" to "WIRELESS", "Lab" to "LAB")

private val POSTURES = listOf("ops", "dark", "hardened", "lab", "rf")

private const val STATUS_REFRESH_MS = 3000L

/** The swipe-left Kaeru panel (mockup v3). Composed only while visible, so status polls only then. */
@Composable
fun KaeruPanel(close: () -> Unit) {
    val ctx = LocalContext.current
    val bridge = remember { RyuBridge(ctx) }
    val store = remember { ShortcutStore(ctx) }
    var status by remember { mutableStateOf<StatusSnapshot?>(null) }
    var shortcuts by remember { mutableStateOf(store.load()) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            status = bridge.status()
            delay(STATUS_REFRESH_MS)
        }
    }
    fun run(action: String) {
        val ok = if (action.startsWith("app:")) KaeruLauncherHost.apps.launch(action.removePrefix("app:")) else bridge.send(action)
        if (ok) close() else Toast.makeText(ctx, "RyuHeart bridge unavailable", Toast.LENGTH_SHORT).show()
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Card("Status") { StatusLines(status) }
        Card("Kaeru suite") {
            Chips(SUITE.filter { installed(ctx, it.pkg) }.map { it.label to { if (launchSuite(ctx, it)) close() } })
        }
        Card("Role boards") { Chips(ROLES.map { (label, role) -> label to { run("role:$role") } }) }
        Card("Shortcuts") {
            ShortcutChips(
                shortcuts,
                onRun = { run(it.action) },
                onRemove = { s -> shortcuts = shortcuts - s; store.save(shortcuts) },
                onAdd = { adding = true },
            )
        }
        Spacer(Modifier.height(8.dp))
        BurnTile(onBurn = {
            val sent = bridge.sendBurn()
            SessionWipe.wipe()
            close()
            if (!sent) Toast.makeText(ctx, "Burn failed: RyuHeart bridge unavailable", Toast.LENGTH_LONG).show()
        })
    }
    if (adding) AddShortcutDialog(bridge, onPick = { s -> shortcuts = shortcuts + s; store.save(shortcuts); adding = false }, onDismiss = { adding = false })
}

@Composable
private fun Card(title: String, body: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        body()
    }
}

@Composable
private fun StatusLines(s: StatusSnapshot?) {
    val mono = FontFamily.Monospace
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    if (s == null) { Text("reading…", fontFamily = mono, color = dim, fontSize = 12.sp); return }
    val chroots = if (s.chroots.isEmpty()) "chroots unknown" else s.chroots.entries.joinToString(" · ") { (id, st) -> "$id ${dot(st)} $st" }
    Text(chroots, fontFamily = mono, color = dim, fontSize = 12.sp)
    Text(
        "posture ${s.posture.uppercase()} · tor ${when (s.tor) { true -> "on"; false -> "off"; null -> "unknown" }}",
        fontFamily = mono, color = MaterialTheme.colorScheme.secondary, fontSize = 12.sp,
    )
}

private fun dot(state: String) = if (state == "up") "●" else "○"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(items: List<Pair<String, () -> Unit>>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((label, onClick) in items) AssistChip(onClick = onClick, label = { Text(label) })
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ShortcutChips(list: List<Shortcut>, onRun: (Shortcut) -> Unit, onRemove: (Shortcut) -> Unit, onAdd: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (s in list) {
            Text(
                s.label,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp))
                    .combinedClickable(onClick = { onRun(s) }, onLongClick = { onRemove(s) })
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        AssistChip(onClick = onAdd, label = { Text("+ add") })
    }
    Text("Long-press a shortcut to remove it.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
}

@Composable
private fun AddShortcutDialog(bridge: RyuBridge, onPick: (Shortcut) -> Unit, onDismiss: () -> Unit) {
    var favs by remember { mutableStateOf<List<RyuFavorite>>(emptyList()) }
    var apps by remember { mutableStateOf<List<org.froggerpro.launcher.core.AppEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        favs = bridge.favorites()
        apps = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            KaeruLauncherHost.apps.apps().sortedBy { it.label.lowercase() }
        }
    }
    val options = buildList {
        add(Shortcut("$ parrot", "shell:parrot"))
        for (p in POSTURES) add(Shortcut("posture $p", "osmode:$p"))
        for (f in favs) add(Shortcut("★ ${f.title}", "fav:${f.id}"))
        for (app in apps) add(Shortcut(app.label, "app:${app.key}"))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Add shortcut") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (o in options) TextButton(onClick = { onPick(o) }) { Text(o.label, color = Color.Unspecified) }
            }
        },
    )
}

private fun installed(ctx: Context, pkg: String) =
    runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

private fun launchSuite(ctx: Context, app: SuiteApp): Boolean = runCatching {
    val i = if (app.action != null) Intent(app.action).setPackage(app.pkg) else ctx.packageManager.getLaunchIntentForPackage(app.pkg)
    ctx.startActivity((i ?: return false).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)
