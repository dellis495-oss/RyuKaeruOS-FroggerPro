// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.core.AppEntry
import org.froggerpro.launcher.core.FuzzyMatcher

/** Hidden-app filter; Task 10 settings replace this with the user's set. */
object DrawerFilter {
    var hidden: () -> Set<String> = { emptySet() }
}

/** All-apps drawer (swipe right): A–Z grid with search. Tap launches; long-press pins to home. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KaeruDrawer(close: () -> Unit) {
    val catalog = KaeruLauncherHost.apps
    var apps by remember { mutableStateOf(load()) }
    DisposableEffect(Unit) {
        val l = { apps = load() }
        catalog.addListener(l)
        onDispose { catalog.removeListener(l) }
    }
    var query by remember { mutableStateOf("") }
    val shown = if (query.isBlank()) apps else FuzzyMatcher.rank(query, apps, limit = apps.size)
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().padding(12.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search apps") },
            modifier = Modifier.fillMaxWidth(),
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxSize().padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(shown, key = { it.key }) { app ->
                AppCell(
                    app,
                    onClick = { if (catalog.launch(app.key)) close() },
                    onLongClick = { KaeruLauncherHost.layout.pinToHome(app.key); close() },
                )
            }
        }
    }
}

private fun load(): List<AppEntry> {
    val hidden = DrawerFilter.hidden()
    return KaeruLauncherHost.apps.apps().filter { it.key !in hidden }.sortedWith(compareBy({ it.label.lowercase() }, { it.key }))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(app: AppEntry, onClick: () -> Unit, onLongClick: () -> Unit) {
    val icon = remember(app.key) { KaeruLauncherHost.apps.icon(app.key)?.toBitmap(144, 144)?.asImageBitmap() }
    Column(
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Image(icon, contentDescription = null, modifier = Modifier.size(48.dp))
        } else {
            Column(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))) {}
        }
        Text(app.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
