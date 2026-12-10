// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
package org.froggerpro.launcher.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.froggerpro.launcher.settings.IconPacks
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import org.froggerpro.launcher.api.KaeruLauncherHost
import org.froggerpro.launcher.core.AppEntry
import org.froggerpro.launcher.core.FuzzyMatcher
import org.froggerpro.launcher.settings.Prefs

/** All-apps drawer (swipe right): A–Z grid with search. Tap launches; long-press pins to home. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KaeruDrawer(close: () -> Unit) {
    val ctx = LocalContext.current
    val catalog = KaeruLauncherHost.apps
    val settings = remember { Prefs.get(ctx) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(reload) { apps = withContext(Dispatchers.IO) { load(ctx) } }
    var folder by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        val l: () -> Unit = { reload++ }
        catalog.addListener(l)
        onDispose { catalog.removeListener(l) }
    }
    var query by remember { mutableStateOf("") }
    val open = folder
    val inFolders = settings.drawerFolders.values.flatten().toSet()
    val shown = when {
        query.isNotBlank() -> FuzzyMatcher.rank(query, apps, limit = apps.size)
        open != null -> settings.drawerFolders[open].orEmpty().let { keys -> apps.filter { it.key in keys } }
        else -> apps.filter { it.key !in inFolders }
    }
    val folderNames = if (query.isBlank() && open == null) settings.drawerFolders.keys.sorted() else emptyList()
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
        if (query.isNotBlank() && shown.isEmpty()) {
            Text(
                stringResource(R.string.kaeru_drawer_empty_search),
                modifier = Modifier.padding(top = 16.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxSize().padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (open != null) {
                item(key = "folder:back") { FolderCell("← $open", onClick = { folder = null }) }
            }
            items(folderNames, key = { "folder:$it" }) { name -> FolderCell(name, onClick = { folder = name }) }
            items(shown, key = { it.key }) { app ->
                AppCell(
                    app,
                    onClick = { if (catalog.launch(app.key)) { Prefs.recordLaunch(ctx, app.key); close() } },
                    onLongClick = { KaeruLauncherHost.layout.pinToHome(app.key); close() },
                )
            }
        }
    }
}

private fun load(ctx: Context): List<AppEntry> {
    val s = Prefs.get(ctx)
    val az = KaeruLauncherHost.apps.apps().filter { it.key !in s.hiddenApps }
        .sortedWith(compareBy({ it.label.lowercase() }, { it.key }))
    if (s.drawerSort != "usage") return az
    val counts = Prefs.launchCounts(ctx)
    return az.sortedByDescending { counts[it.key] ?: 0 } // stable: ties stay A–Z
}

@Composable
private fun FolderCell(name: String, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.size(48.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(14.dp))) {}
        Text(name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.secondary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppCell(app: AppEntry, onClick: () -> Unit, onLongClick: () -> Unit) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, app.key) {
        value = withContext(Dispatchers.IO) {
            val d = ComponentName.unflattenFromString(app.key)
                ?.let { IconPacks.iconFor(ctx, it, ctx.resources.displayMetrics.densityDpi) }
                ?: KaeruLauncherHost.apps.icon(app.key)
            d?.toBitmap(144, 144)?.asImageBitmap()
        }
    }
    Column(
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bmp = icon
        if (bmp != null) {
            Image(bmp, contentDescription = null, modifier = Modifier.size(48.dp))
        } else {
            Column(Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))) {}
        }
        Text(app.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
